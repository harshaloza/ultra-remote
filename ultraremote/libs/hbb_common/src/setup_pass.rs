//! The pass inside the "Set up a phone" code. It lets one phone in without a password, once and
//! for a short time. It lives only in the memory of the process that answers connections; there
//! is at most one, and a new one replaces the one before.

use std::{
    sync::Mutex,
    time::{Duration, Instant},
};

/// The code's window counts down the same time (`_PhoneSetupCode` in `dialog.dart`).
const LIFE: Duration = Duration::from_secs(120);

struct Pass {
    value: String,
    until: Instant,
}

static PASS: Mutex<Option<Pass>> = Mutex::new(None);

pub fn renew(value: String) {
    renew_for(value, LIFE);
}

fn renew_for(value: String, life: Duration) {
    *PASS.lock().unwrap() = Some(Pass {
        value,
        until: Instant::now() + life,
    });
}

/// Whether a phone could still use the pass. The code's window closes when it is gone early.
pub fn is_open() -> bool {
    let pass = PASS.lock().unwrap();
    pass.as_ref().map_or(false, |p| p.until > Instant::now())
}

/// Gives the pass out if it is still valid and `is_right` accepts it. After that it is gone.
pub fn take_if(is_right: impl FnOnce(&str) -> bool) -> Option<String> {
    let mut pass = PASS.lock().unwrap();
    if pass.as_ref()?.until <= Instant::now() {
        *pass = None;
        return None;
    }
    if !is_right(&pass.as_ref()?.value) {
        return None;
    }
    pass.take().map(|p| p.value)
}

#[cfg(test)]
mod test {
    use super::*;

    // One test, because there is only one pass.
    #[test]
    fn works_once_and_for_a_short_time() {
        assert_eq!(take_if(|_| true), None);
        assert!(!is_open());

        renew("a".to_owned());
        assert_eq!(take_if(|p| p == "wrong"), None);
        assert!(is_open());
        assert_eq!(take_if(|p| p == "a"), Some("a".to_owned()));
        assert!(!is_open());
        assert_eq!(take_if(|p| p == "a"), None);

        renew("a".to_owned());
        renew("b".to_owned());
        assert_eq!(take_if(|p| p == "a"), None);
        assert_eq!(take_if(|p| p == "b"), Some("b".to_owned()));

        renew_for("c".to_owned(), Duration::ZERO);
        assert!(!is_open());
        assert_eq!(take_if(|_| true), None);
        assert!(PASS.lock().unwrap().is_none());
    }
}
