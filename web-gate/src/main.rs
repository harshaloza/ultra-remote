//! Stands between a public address (Tailscale Funnel, which ends the TLS on this PC) and your own
//! ID and relay servers. Those accept some requests without a key, so they must never be open to
//! the internet themselves.
//!
//! A phone starts with 37 bytes: `URG1`, `i` (ID server) or `r` (relay), and the 32-byte secret from
//! the PC's setup code. With the right secret it gets one `K` back and is connected through;
//! everything else is closed without an answer. The secret is never printed.
//!
//! When the secret's file changes, the phones with the old secret are out: also those that are
//! connected at that moment.

use std::collections::HashMap;
use std::fs;
use std::io::{self, Read, Write};
use std::net::{Ipv4Addr, Shutdown, SocketAddr, TcpListener, TcpStream, ToSocketAddrs};
use std::path::{Path, PathBuf};
use std::process::exit;
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
use std::sync::{Arc, Mutex, MutexGuard, PoisonError};
use std::thread;
use std::time::{Duration, Instant};

const HELLO: usize = 37;
/// Strangers can hold only this many places, and only this long; phones that are in have their own.
const MAX_WAITING: usize = 64;
const HELLO_TIME: Duration = Duration::from_secs(5);
const MAX_INSIDE: usize = 64;
const LOOK_EVERY: Duration = Duration::from_millis(500);
/// A side that takes nothing for this long is gone.
const STUCK: Duration = Duration::from_secs(30);

type Secret = [u8; 32];

/// Who may come in, and who is. One lock for both, so nobody slips in while the secret changes.
struct Guests {
    /// None while there is no usable secret: then nobody may.
    secret: Option<Secret>,
    phones: HashMap<u64, (TcpStream, Arc<AtomicBool>)>,
    next: u64,
}

struct Gate {
    guests: Mutex<Guests>,
    id_server: SocketAddr,
    relay: SocketAddr,
    waiting: AtomicUsize,
    inside: AtomicUsize,
}

/// One of a limited number of places, given back when dropped.
struct Place<'a>(&'a AtomicUsize);

impl<'a> Place<'a> {
    fn take(count: &'a AtomicUsize, most: usize) -> Option<Self> {
        if count.fetch_add(1, Ordering::SeqCst) < most {
            Some(Place(count))
        } else {
            count.fetch_sub(1, Ordering::SeqCst);
            None
        }
    }
}

impl Drop for Place<'_> {
    fn drop(&mut self) {
        self.0.fetch_sub(1, Ordering::SeqCst);
    }
}

/// A phone that is in, until this is dropped.
struct Guest<'a> {
    gate: &'a Gate,
    number: u64,
    /// Set when the connection is over, for whatever reason.
    over: Arc<AtomicBool>,
}

impl Drop for Guest<'_> {
    fn drop(&mut self) {
        self.gate.guests().phones.remove(&self.number);
    }
}

/// Takes the same time wherever the first difference is.
fn same(a: &[u8], b: &[u8]) -> bool {
    a.len() == b.len() && a.iter().zip(b).fold(0u8, |all, (x, y)| all | (x ^ y)) == 0
}

/// The whole hello within [HELLO_TIME], however slowly its bytes come.
fn read_hello(phone: &mut TcpStream) -> io::Result<[u8; HELLO]> {
    let end = Instant::now() + HELLO_TIME;
    let mut hello = [0; HELLO];
    let mut have = 0;
    while have < HELLO {
        let left = end.saturating_duration_since(Instant::now());
        if left.is_zero() {
            return Err(io::ErrorKind::TimedOut.into());
        }
        phone.set_read_timeout(Some(left))?;
        match phone.read(&mut hello[have..])? {
            0 => return Err(io::ErrorKind::UnexpectedEof.into()),
            n => have += n,
        }
    }
    phone.set_read_timeout(None)?;
    Ok(hello)
}

impl Gate {
    fn new(secret: Secret, id_server: SocketAddr, relay: SocketAddr) -> Self {
        Gate {
            guests: Mutex::new(Guests {
                secret: Some(secret),
                phones: HashMap::new(),
                next: 0,
            }),
            id_server,
            relay,
            waiting: AtomicUsize::new(0),
            inside: AtomicUsize::new(0),
        }
    }

    fn guests(&self) -> MutexGuard<'_, Guests> {
        self.guests.lock().unwrap_or_else(PoisonError::into_inner)
    }

    fn let_in(
        &self,
        hello: &[u8; HELLO],
        phone: &TcpStream,
    ) -> io::Result<Option<(SocketAddr, Guest<'_>)>> {
        let target = match &hello[..5] {
            b"URG1i" => self.id_server,
            b"URG1r" => self.relay,
            _ => return Ok(None),
        };
        let mut guests = self.guests();
        if !guests.secret.is_some_and(|s| same(&hello[5..], &s)) {
            return Ok(None);
        }
        let number = guests.next;
        guests.next += 1;
        let over = Arc::new(AtomicBool::new(false));
        guests
            .phones
            .insert(number, (phone.try_clone()?, over.clone()));
        Ok(Some((
            target,
            Guest {
                gate: self,
                number,
                over,
            },
        )))
    }

    /// Everyone who came in with another secret is put out at once.
    fn change_secret(&self, new: Option<Secret>) {
        let mut guests = self.guests();
        if guests.secret == new {
            return;
        }
        guests.secret = new;
        for (_, (phone, over)) in guests.phones.drain() {
            over.store(true, Ordering::SeqCst);
            phone.shutdown(Shutdown::Both).ok();
        }
    }

    /// Follows the secret's file. A file that can't be read twice in a row lets nobody in; once
    /// may only mean that it is being replaced.
    fn watch(&self, file: &Path) -> ! {
        let mut failed = false;
        loop {
            thread::sleep(LOOK_EVERY);
            match read_secret(file) {
                Ok(secret) => {
                    failed = false;
                    self.change_secret(Some(secret));
                }
                Err(_) if failed => self.change_secret(None),
                Err(_) => failed = true,
            }
        }
    }

    fn serve(&self, mut phone: TcpStream) -> io::Result<()> {
        let hello = {
            let Some(_place) = Place::take(&self.waiting, MAX_WAITING) else {
                return Ok(());
            };
            read_hello(&mut phone)?
        };
        let Some((target, guest)) = self.let_in(&hello, &phone)? else {
            return Ok(());
        };
        let Some(_place) = Place::take(&self.inside, MAX_INSIDE) else {
            return Ok(());
        };
        let server = TcpStream::connect_timeout(&target, Duration::from_secs(5))?;
        server.set_nodelay(true)?;
        phone.set_nodelay(true)?;
        server.set_write_timeout(Some(STUCK))?;
        phone.set_write_timeout(Some(STUCK))?;
        phone.write_all(b"K")?;
        let (from_phone, to_server) = (phone.try_clone()?, server.try_clone()?);
        let over = guest.over.clone();
        let up = thread::spawn(move || pass_on(from_phone, to_server, &over));
        pass_on(server, phone, &guest.over);
        up.join().ok();
        Ok(())
    }
}

/// Until one side ends, or the phone is put out; then both connections end.
fn pass_on(mut from: TcpStream, mut to: TcpStream, over: &AtomicBool) {
    let mut buffer = [0; 64 * 1024];
    while wait_for_data(&from, over) {
        let Ok(n) = from.read(&mut buffer) else { break };
        if n == 0 || over.load(Ordering::SeqCst) || to.write_all(&buffer[..n]).is_err() {
            break;
        }
    }
    over.store(true, Ordering::SeqCst);
    from.shutdown(Shutdown::Both).ok();
    to.shutdown(Shutdown::Both).ok();
}

/// False when it is over. On Windows a read that waits isn't ended by a shutdown on this side, so
/// a phone that keeps its line open would hold its place; and a read with a time limit may lose
/// data there. So this waits first, and reads when there is something.
#[cfg(windows)]
fn wait_for_data(from: &TcpStream, over: &AtomicBool) -> bool {
    use std::os::windows::io::AsRawSocket;

    #[repr(C)]
    struct PollFd {
        socket: usize,
        events: i16,
        happened: i16,
    }
    #[link(name = "ws2_32")]
    extern "system" {
        fn WSAPoll(sockets: *mut PollFd, count: u32, milliseconds: i32) -> i32;
    }
    const DATA: i16 = 0x0300; // POLLIN

    while !over.load(Ordering::SeqCst) {
        let mut one = PollFd {
            socket: from.as_raw_socket() as usize,
            events: DATA,
            happened: 0,
        };
        // SAFETY: one valid entry, and the socket is open as long as `from` is.
        if unsafe { WSAPoll(&mut one, 1, 250) } != 0 {
            return true; // data, the end or a failure: the read tells
        }
    }
    false
}

/// Elsewhere a shutdown ends a read that waits.
#[cfg(not(windows))]
fn wait_for_data(_: &TcpStream, over: &AtomicBool) -> bool {
    !over.load(Ordering::SeqCst)
}

fn run(listener: TcpListener, gate: Arc<Gate>) {
    for phone in listener.incoming() {
        let Ok(phone) = phone else {
            // Such as too many open connections: don't spin.
            thread::sleep(Duration::from_millis(100));
            continue;
        };
        // More than this many threads are never useful; the places inside are counted exactly.
        if gate.waiting.load(Ordering::SeqCst) >= MAX_WAITING {
            continue;
        }
        let gate = gate.clone();
        thread::Builder::new()
            .stack_size(256 * 1024)
            .spawn(move || gate.serve(phone).ok())
            .ok();
    }
}

fn hex(bytes: &[u8]) -> String {
    bytes.iter().map(|b| format!("{b:02x}")).collect()
}

fn from_hex(text: &str) -> Option<Secret> {
    if text.len() != 64 || !text.is_ascii() {
        return None;
    }
    let mut out = [0; 32];
    for (i, b) in out.iter_mut().enumerate() {
        *b = u8::from_str_radix(&text[i * 2..i * 2 + 2], 16).ok()?;
    }
    Some(out)
}

fn read_secret(file: &Path) -> io::Result<Secret> {
    from_hex(fs::read_to_string(file)?.trim())
        .ok_or_else(|| io::Error::new(io::ErrorKind::InvalidData, "the secret's file is damaged"))
}

/// Reads the secret, or makes it the first time.
fn secret(file: &Path) -> io::Result<Secret> {
    match read_secret(file) {
        Err(e) if e.kind() == io::ErrorKind::NotFound => {
            let mut new = [0; 32];
            getrandom::getrandom(&mut new)
                .map_err(|e| io::Error::new(io::ErrorKind::Other, e.to_string()))?;
            let mut out = fs::OpenOptions::new()
                .write(true)
                .create_new(true)
                .open(file)?;
            out.write_all(hex(&new).as_bytes())?;
            Ok(new)
        }
        other => other,
    }
}

const USAGE: &str =
    "ultraremote-web-gate --server <this PC's own address> [--port 21120] [--secret <file>]";

fn main() {
    let (mut port, mut server, mut file) =
        (21120u16, String::new(), PathBuf::from("web-gate.secret"));
    let mut args = std::env::args().skip(1);
    while let Some(name) = args.next() {
        let value = args.next().unwrap_or_default();
        match name.as_str() {
            "--port" => port = value.parse().unwrap_or(0),
            "--server" => server = value,
            "--secret" => file = value.into(),
            _ => stop(USAGE),
        }
    }
    // The relay treats connections from 127.0.0.1 as commands, so it needs the PC's own address.
    let relay = (server.as_str(), 21117)
        .to_socket_addrs()
        .ok()
        .and_then(|mut all| all.next());
    let Some(relay) = relay.filter(|a| !a.ip().is_loopback() && port != 0) else {
        stop(USAGE)
    };
    let secret = secret(&file).unwrap_or_else(|e| stop(&format!("{}: {e}", file.display())));
    let id_server = SocketAddr::from((Ipv4Addr::LOCALHOST, 21116));
    // Only this PC can reach the gate; the public address leads to it.
    let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, port))
        .unwrap_or_else(|e| stop(&format!("port {port}: {e}")));
    println!("Ready on 127.0.0.1:{port}");
    let gate = Arc::new(Gate::new(secret, id_server, relay));
    let watched = gate.clone();
    thread::spawn(move || watched.watch(&file));
    run(listener, gate);
}

fn stop(why: &str) -> ! {
    eprintln!("{why}");
    exit(1)
}

#[cfg(test)]
mod tests {
    use super::*;

    const SECRET: [u8; 32] = [7; 32];

    /// A server that answers with its name and then repeats what it hears.
    fn echo(name: &'static [u8]) -> SocketAddr {
        let l = TcpListener::bind("127.0.0.1:0").unwrap();
        let addr = l.local_addr().unwrap();
        thread::spawn(move || {
            for s in l.incoming() {
                let mut s = s.unwrap();
                thread::spawn(move || {
                    s.write_all(name).ok();
                    let mut out = s.try_clone().unwrap();
                    io::copy(&mut s, &mut out).ok();
                });
            }
        });
        addr
    }

    fn gate() -> (SocketAddr, Arc<Gate>) {
        let l = TcpListener::bind("127.0.0.1:0").unwrap();
        let addr = l.local_addr().unwrap();
        let gate = Arc::new(Gate::new(SECRET, echo(b"id"), echo(b"re")));
        let g = gate.clone();
        thread::spawn(move || run(l, g));
        (addr, gate)
    }

    fn hello(kind: &[u8], secret: &[u8]) -> Vec<u8> {
        [kind, secret].concat()
    }

    fn answer(to: SocketAddr, say: &[u8], want: usize) -> Vec<u8> {
        let mut s = TcpStream::connect(to).unwrap();
        s.set_read_timeout(Some(Duration::from_secs(8))).unwrap();
        s.write_all(say).unwrap();
        let mut got = Vec::new();
        s.take(want as u64).read_to_end(&mut got).ok();
        got
    }

    #[test]
    fn the_right_secret_leads_to_the_right_server() {
        let (addr, _) = gate();
        assert_eq!(answer(addr, &hello(b"URG1i", &SECRET), 3), b"Kid");
        assert_eq!(answer(addr, &hello(b"URG1r", &SECRET), 3), b"Kre");
        // What follows the hello at once isn't lost.
        assert_eq!(
            answer(
                addr,
                &[hello(b"URG1i", &SECRET), b"more".to_vec()].concat(),
                7
            ),
            b"Kidmore"
        );
    }

    #[test]
    fn everything_else_gets_no_answer() {
        let (addr, gate) = gate();
        let mut nearly = SECRET;
        nearly[31] ^= 1;
        for say in [
            hello(b"URG1i", &nearly),
            hello(b"URG1i", &[0; 32]),
            hello(b"URG1x", &SECRET),
            hello(b"URG2i", &SECRET),
            b"GET / HTTP/1.1\r\nHost: example.com\r\nAccept: */*\r\n\r\n".to_vec(),
            vec![0; 5000],
        ] {
            assert_eq!(answer(addr, &say, 1), b"");
        }
        assert_eq!(gate.inside.load(Ordering::SeqCst), 0);
    }

    #[test]
    fn slow_strangers_are_dropped_and_free_their_places() {
        let (addr, gate) = gate();
        let crowd: Vec<_> = (0..MAX_WAITING + 20)
            .map(|_| TcpStream::connect(addr).unwrap())
            .collect();
        thread::sleep(Duration::from_millis(500));
        assert!(gate.waiting.load(Ordering::SeqCst) <= MAX_WAITING);
        thread::sleep(HELLO_TIME);
        assert_eq!(gate.waiting.load(Ordering::SeqCst), 0);
        assert_eq!(answer(addr, &hello(b"URG1i", &SECRET), 3), b"Kid");
        drop(crowd);
    }

    #[test]
    fn a_lot_of_data_arrives_whole_and_the_place_is_freed() {
        let (addr, gate) = gate();
        let data: Vec<u8> = (0..5_000_000u32).map(|i| (i * 31 >> 3) as u8).collect();
        let mut s = TcpStream::connect(addr).unwrap();
        s.write_all(&hello(b"URG1r", &SECRET)).unwrap();
        let mut up = s.try_clone().unwrap();
        let sent = data.clone();
        thread::spawn(move || up.write_all(&sent));
        let mut got = vec![0; 3 + data.len()];
        s.read_exact(&mut got).unwrap();
        assert!(got[3..] == data[..]);
        drop(s);
        assert!(gets_empty(&gate));
    }

    /// A phone that is in, and has heard the server's name.
    fn guest(addr: SocketAddr, secret: &[u8]) -> TcpStream {
        let mut s = TcpStream::connect(addr).unwrap();
        s.set_read_timeout(Some(Duration::from_secs(8))).unwrap();
        s.write_all(&hello(b"URG1r", secret)).unwrap();
        let mut got = [0; 3];
        s.read_exact(&mut got).unwrap();
        s
    }

    fn gets_empty(gate: &Gate) -> bool {
        let end = Instant::now() + Duration::from_secs(3);
        while gate.inside.load(Ordering::SeqCst) > 0 && Instant::now() < end {
            thread::sleep(Duration::from_millis(50));
        }
        gate.inside.load(Ordering::SeqCst) == 0
    }

    /// Put out, and not only silent.
    fn is_out(phone: &mut TcpStream) -> bool {
        match phone.read(&mut [0; 1]) {
            Ok(n) => n == 0,
            Err(e) => !matches!(
                e.kind(),
                io::ErrorKind::TimedOut | io::ErrorKind::WouldBlock
            ),
        }
    }

    #[test]
    fn a_new_secret_in_the_file_puts_the_old_phones_out() {
        let (addr, gate) = gate();
        let file = std::env::temp_dir().join(format!("gate-watch-{}", std::process::id()));
        fs::write(&file, hex(&SECRET)).unwrap();
        let (g, f) = (gate.clone(), file.clone());
        thread::spawn(move || g.watch(&f));

        // The same secret changes nothing.
        let mut old = guest(addr, &SECRET);
        thread::sleep(LOOK_EVERY * 3);
        old.write_all(b"x").unwrap();
        old.read_exact(&mut [0; 1]).unwrap();

        let new = [9; 32];
        fs::write(&file, hex(&new)).unwrap();
        assert!(is_out(&mut old));
        assert_eq!(answer(addr, &hello(b"URG1i", &SECRET), 1), b"");
        let mut kept = guest(addr, &new);

        // Without a usable file nobody gets in, or stays in.
        fs::remove_file(&file).unwrap();
        assert!(is_out(&mut kept));
        assert_eq!(answer(addr, &hello(b"URG1i", &new), 1), b"");

        // And it goes on when there is one again.
        fs::write(&file, hex(&new)).unwrap();
        thread::sleep(LOOK_EVERY * 3);
        drop(guest(addr, &new));

        // The ones put out kept their lines open; still they hold no place.
        assert!(gets_empty(&gate));
        assert!(gate.guests().phones.is_empty());
        drop((old, kept));
        fs::remove_file(&file).unwrap();
    }

    #[test]
    fn the_secret_is_made_once() {
        let file = std::env::temp_dir().join(format!("gate-test-{}", std::process::id()));
        let first = secret(&file).unwrap();
        assert_ne!(first, [0; 32]);
        assert_eq!(secret(&file).unwrap(), first);
        fs::write(&file, "short").unwrap();
        assert!(secret(&file).is_err());
        fs::remove_file(&file).unwrap();
    }
}
