//! What someone at this PC sees while it is controlled: a blue arrow as the mouse pointer, and a glowing
//! border around every screen.
//!
//! The arrow is Windows' own pointer in our look. Windows keeps its pointer out of captured pictures, so the
//! other side doesn't see a second arrow. When the arrow is only for the other side, the pointer goes away. The border is a click-through window. It does show in the other
//! side's picture: some Windows versions hide a window that is left out of captures from everyone.

use super::{server::EVENT_PROXY, CustomEvent};
use hbb_common::{log, ResultType};
use std::{
    io::Error,
    time::{Duration, Instant},
};
use tao::{
    dpi::{PhysicalPosition, PhysicalSize},
    event::{Event, WindowEvent},
    event_loop::{ControlFlow, EventLoopBuilder},
    platform::windows::{WindowBuilderExtWindows, WindowExtWindows},
    window::{Window, WindowBuilder},
};
use tiny_skia::{FillRule, LineJoin, Paint, Path, PathBuilder, Pixmap, Stroke, Transform};

/// How far the border's glow reaches into the screen, in pixels at 100% scaling.
const GLOW: f32 = 18.0;
const LINE: f32 = 3.0;
const BLUE: (u8, u8, u8) = (30, 136, 255);
const LIGHT: (u8, u8, u8) = (170, 222, 255);
/// The border is bright for half of this time and dim for the other half.
const PULSE: Duration = Duration::from_millis(2000);
/// How long it takes from one to the other, and in how many steps. Every step is also a new picture for the
/// other side, so there are few, and none in between.
const FADE: Duration = Duration::from_millis(300);
const FADE_STEPS: u32 = 5;
const DIM: u8 = 80;
/// How often to see whether the screens changed.
const SCREEN_CHECK: Duration = Duration::from_millis(1000);

mod win32 {
    #[repr(C)]
    #[derive(Default)]
    pub struct Point {
        pub x: i32,
        pub y: i32,
    }
    #[repr(C)]
    pub struct Size {
        pub width: i32,
        pub height: i32,
    }
    /// The arrow, the text bar, the link hand and the arrow with a wait sign. The others, such as those for
    /// changing a window's size, still tell something and stay.
    pub const POINTERS: [u32; 4] = [32512, 32513, 32649, 32650];
    pub const SPI_SETCURSORS: u32 = 0x57;
    /// Use the picture's own opacity, and [opacity] on top of it.
    pub fn blend(opacity: u8) -> u32 {
        0x0100_0000 | (opacity as u32) << 16
    }
    pub const ULW_ALPHA: u32 = 2;
    pub const HWND_TOPMOST: isize = -1;
    /// Keep size and place, don't activate, don't send the window to other windows' owners.
    pub const SWP_FLAGS: u32 = 0x0001 | 0x0002 | 0x0010 | 0x0200;

    pub const GWL_EXSTYLE: i32 = -20;
    pub const WS_EX_NOACTIVATE: isize = 0x0800_0000;
    pub const SW_HIDE: i32 = 0;
    pub const SW_SHOWNOACTIVATE: i32 = 4;

    #[link(name = "user32")]
    extern "system" {
        pub fn GetWindowLongPtrW(hwnd: isize, index: i32) -> isize;
        pub fn SetWindowLongPtrW(hwnd: isize, index: i32, value: isize) -> isize;
        pub fn ShowWindow(hwnd: isize, how: i32) -> i32;
        /// Shows a picture with its own opacity in a layered window.
        pub fn UpdateLayeredWindow(
            hwnd: isize, screen: isize, place: *const Point, size: *const Size, picture: isize, from: *const Point,
            key: u32, blend: *const u32, flags: u32,
        ) -> i32;
        pub fn CreateIconFromResourceEx(
            data: *const u8, size: u32, is_icon: i32, version: u32, width: i32, height: i32, flags: u32,
        ) -> isize;
        /// Takes the pointer over and destroys it.
        pub fn SetSystemCursor(pointer: isize, id: u32) -> i32;
        pub fn SystemParametersInfoW(action: u32, value: u32, data: isize, flags: u32) -> i32;
        pub fn SetWindowPos(hwnd: isize, after: isize, x: i32, y: i32, cx: i32, cy: i32, flags: u32) -> i32;
    }
    #[link(name = "magnification")]
    extern "system" {
        pub fn MagInitialize() -> i32;
        /// Takes the pointer off the screen, or back, in every program. They don't notice. It comes back by
        /// itself when this process ends, however that happens.
        pub fn MagShowSystemCursor(show: i32) -> i32;
    }
    /// BITMAPINFOHEADER
    #[repr(C)]
    #[derive(Default)]
    pub struct BitmapInfo {
        pub size: u32,
        pub width: i32,
        pub height: i32,
        pub planes: u16,
        pub bits: u16,
        pub rest: [u32; 6],
    }
    #[link(name = "gdi32")]
    extern "system" {
        pub fn CreateDIBSection(dc: isize, info: *const BitmapInfo, usage: u32, bits: *mut *mut u8, section: isize, offset: u32) -> isize;
        pub fn DeleteObject(object: isize) -> i32;
        pub fn CreateCompatibleDC(dc: isize) -> isize;
        pub fn DeleteDC(dc: isize) -> i32;
        pub fn SelectObject(dc: isize, object: isize) -> isize;
    }
}

/// Gives this PC its own pointers back, the way they are set in Windows.
pub fn restore_pointer() {
    if crate::platform::is_root() {
        return; // it would take those of the system's account
    }
    unsafe {
        win32::SystemParametersInfoW(win32::SPI_SETCURSORS, 0, 0, 0);
    }
}

/// Windows' pointer, blue or away during the whole connection, whoever moves it.
#[derive(Default)]
struct Pointer {
    blue: bool,
    away: bool,
}

impl Pointer {
    fn hide(&mut self, away: bool) {
        if away == self.away {
            return;
        }
        self.away = away;
        let done = unsafe { (!away || win32::MagInitialize() != 0) && win32::MagShowSystemCursor(!away as i32) != 0 };
        if !done {
            log::error!("Failed to hide or show the pointer: {}", Error::last_os_error());
        }
    }

    fn set(&mut self, blue: bool, scale: f32) {
        if blue == self.blue {
            return;
        }
        self.blue = blue;
        if !blue {
            restore_pointer();
        } else if let Some((file, side)) = blinking_arrow(scale) {
            for id in win32::POINTERS {
                if !set_pointer(&file, side, id) {
                    log::error!("Failed to set pointer {}: {}", id, Error::last_os_error());
                }
            }
        }
    }
}

impl Drop for Pointer {
    fn drop(&mut self) {
        self.hide(false);
        self.set(false, 1.0);
    }
}

/// A bitmap that keeps the opacity, from the top down, and its pixels.
fn new_bitmap(width: i32, height: i32) -> Option<(isize, *mut u32)> {
    let header = win32::BitmapInfo {
        size: std::mem::size_of::<win32::BitmapInfo>() as u32,
        width,
        height: -height,
        planes: 1,
        bits: 32,
        ..Default::default()
    };
    let mut bits = std::ptr::null_mut();
    let bitmap = unsafe { win32::CreateDIBSection(0, &header, 0, &mut bits, 0, 0) };
    (bitmap != 0 && !bits.is_null()).then_some((bitmap, bits as *mut u32))
}

/// How bright the border is this long after it came up, and how long it stays that way.
fn pulse(shown: Duration) -> (u8, Duration) {
    let half = PULSE / 2;
    let into = Duration::from_millis((shown.as_millis() % PULSE.as_millis()) as u64);
    let (to_dim, at) = if into < half { (false, into) } else { (true, into - half) };
    let step = FADE / FADE_STEPS;
    let steps = ((at.as_millis() / step.as_millis()) as u32 + 1).min(FADE_STEPS);
    let left = if steps < FADE_STEPS { step * steps - at } else { half - at };
    let way = (255 - DIM) as u32 * steps / FADE_STEPS;
    (if to_dim { 255 - way as u8 } else { DIM + way as u8 }, left)
}

/// Changes how bright the border is that the window already has.
fn set_brightness(window: &Window, brightness: u8) -> Result<(), Error> {
    use std::ptr::null;
    let done = unsafe {
        win32::UpdateLayeredWindow(
            window.hwnd() as isize, 0, null(), null(), 0, null(), 0, &win32::blend(brightness), win32::ULW_ALPHA,
        )
    };
    if done != 0 { Ok(()) } else { Err(Error::last_os_error()) }
}

/// Puts the border into the window. Windows keeps it there, so this is needed again only for other screens.
fn show_border(window: &Window, layout: &Layout, brightness: u8) -> Result<(), Error> {
    let (w, h) = (layout.width as i32, layout.height as i32);
    let (bitmap, bits) = new_bitmap(w, h).ok_or_else(Error::last_os_error)?;
    unsafe {
        paint_border(std::slice::from_raw_parts_mut(bits, (w * h) as usize), w as usize, &layout.screens);
        let dc = win32::CreateCompatibleDC(0);
        let before = win32::SelectObject(dc, bitmap);
        let place = win32::Point { x: layout.x, y: layout.y };
        let size = win32::Size { width: w, height: h };
        let done = win32::UpdateLayeredWindow(
            window.hwnd() as isize, 0, &place, &size, dc, &win32::Point::default(), 0, &win32::blend(brightness),
            win32::ULW_ALPHA,
        );
        let result = if done != 0 { Ok(()) } else { Err(Error::last_os_error()) };
        win32::SelectObject(dc, before);
        win32::DeleteDC(dc);
        win32::DeleteObject(bitmap);
        result
    }
}

/// The arrow with its glow going up and down like the border, as an animated pointer in the format of
/// Windows' .ani files. Windows plays it by itself, also while nothing else happens.
fn blinking_arrow(scale: f32) -> Option<(Vec<u8>, u32)> {
    fn chunk(name: &[u8], data: &[u8]) -> Vec<u8> {
        let mut c = [name, &(data.len() as u32).to_le_bytes(), data].concat();
        c.resize(c.len() + c.len() % 2, 0);
        c
    }
    fn numbers(n: &[u32]) -> Vec<u8> {
        n.iter().flat_map(|n| n.to_le_bytes()).collect()
    }
    let (mut frames, mut rates, mut at, mut side) = (b"fram".to_vec(), vec![], Duration::ZERO, 0);
    while at < PULSE {
        let (level, left) = pulse(at);
        let (image, tip) = arrow_image(scale, level)?;
        side = image.width();
        frames.extend(chunk(b"icon", &pointer_file(&image, tip)));
        // In sixtieths of a second. From start to start, so that rounding doesn't add up.
        let ticks = |t: Duration| (t.as_millis() as u32 * 60 + 500) / 1000;
        rates.push(ticks(at + left) - ticks(at));
        at += left;
    }
    let count = rates.len() as u32;
    let head = numbers(&[36, count, count, 0, 0, 0, 0, 4, 1]);
    let all = [&b"ACON"[..], &chunk(b"anih", &head), &chunk(b"rate", &numbers(&rates)), &chunk(b"LIST", &frames)];
    Some((chunk(b"RIFF", &all.concat()), side))
}

/// [image] in the format of Windows' .cur files, from the bottom up.
fn pointer_file(image: &Pixmap, tip: u32) -> Vec<u8> {
    let (w, h) = (image.width(), image.height());
    let mut data = vec![];
    for n in [40, w, h * 2, 1 | 32 << 16, 0, 0, 0, 0, 0, 0] {
        data.extend(u32::to_le_bytes(n));
    }
    for row in image.pixels().chunks(w as usize).rev() {
        // Windows wants blue first and colours that aren't multiplied by the opacity.
        data.extend(row.iter().flat_map(|p| {
            let c = p.demultiply();
            [c.blue(), c.green(), c.red(), c.alpha()]
        }));
    }
    // The older black and white part. With opacity in the colours it isn't used, but it has to be there.
    data.resize(data.len() + ((w + 31) / 32 * 4 * h) as usize, 0xff);
    let mut file = vec![0, 0, 2, 0, 1, 0, w as u8, h as u8, 0, 0, tip as u8, 0, tip as u8, 0];
    file.extend((data.len() as u32).to_le_bytes());
    file.extend(22u32.to_le_bytes());
    file.extend(data);
    file
}

fn set_pointer(file: &[u8], side: u32, id: u32) -> bool {
    unsafe {
        let pointer = win32::CreateIconFromResourceEx(
            file.as_ptr(), file.len() as u32, 0, 0x0003_0000, side as i32, side as i32, 0,
        );
        pointer != 0 && win32::SetSystemCursor(pointer, id) != 0
    }
}

/// A part of the window, in pixels from its top left corner. The right and bottom edges are outside.
#[derive(Clone, Copy, Debug, PartialEq)]
struct Area {
    left: i32,
    top: i32,
    right: i32,
    bottom: i32,
}

struct Screen {
    area: Area,
    scale: f32,
}

/// Every screen, placed within one window that covers them all, and that window's place.
struct Layout {
    x: i32,
    y: i32,
    width: u32,
    height: u32,
    screens: Vec<Screen>,
}

impl Layout {
    fn of(window: &Window) -> Self {
        let all: Vec<_> = window
            .available_monitors()
            .map(|m| (m.position(), m.size(), m.scale_factor() as f32))
            .collect();
        let x = all.iter().map(|m| m.0.x).min().unwrap_or(0);
        let y = all.iter().map(|m| m.0.y).min().unwrap_or(0);
        let screens: Vec<_> = all
            .iter()
            .map(|(at, size, scale)| Screen {
                area: Area {
                    left: at.x - x,
                    top: at.y - y,
                    right: at.x - x + size.width as i32,
                    bottom: at.y - y + size.height as i32,
                },
                scale: *scale,
            })
            .collect();
        Self {
            x,
            y,
            width: screens.iter().map(|s| s.area.right).max().unwrap_or(1).max(1) as u32,
            height: screens.iter().map(|s| s.area.bottom).max().unwrap_or(1).max(1) as u32,
            screens,
        }
    }

    fn same(&self, other: &Self) -> bool {
        self.x == other.x
            && self.y == other.y
            && self.screens.len() == other.screens.len()
            && self
                .screens
                .iter()
                .zip(&other.screens)
                .all(|(a, b)| a.area == b.area && a.scale == b.scale)
    }

    fn scale_at(&self, x: f32, y: f32) -> f32 {
        let (x, y) = (x as i32, y as i32);
        self.screens
            .iter()
            .find(|s| x >= s.area.left && x < s.area.right && y >= s.area.top && y < s.area.bottom)
            .map_or(1.0, |s| s.scale)
    }
}

/// A pixel as Windows wants it: blue in the lowest byte, colours already multiplied by the opacity.
fn pixel((r, g, b): (u8, u8, u8), opacity: f32) -> u32 {
    let a = opacity.clamp(0.0, 1.0);
    let part = |c: u8| (c as f32 * a) as u32;
    ((a * 255.0) as u32) << 24 | part(r) << 16 | part(g) << 8 | part(b)
}

/// The border at [distance] pixels from the nearest edge.
fn border(distance: f32, scale: f32) -> u32 {
    if distance < LINE * scale {
        return pixel(BLUE, 0.95);
    }
    let left = 1.0 - (distance - LINE * scale) / (GLOW * scale);
    if left <= 0.0 {
        0
    } else {
        pixel(BLUE, 0.6 * left * left)
    }
}

/// Puts the border around every screen, and nothing elsewhere.
fn paint_border(buffer: &mut [u32], width: usize, screens: &[Screen]) {
    buffer.fill(0);
    let height = (buffer.len() / width) as i32;
    for screen in screens {
        let s = screen.area;
        let reach = ((LINE + GLOW) * screen.scale).ceil() as i32;
        // The first colour belongs to the pixels at the edges.
        let colours: Vec<u32> = (0..reach).map(|d| border(d as f32, screen.scale)).collect();
        for y in s.top.max(0)..s.bottom.min(height) {
            let vertical = (y - s.top).min(s.bottom - 1 - y);
            for x in s.left.max(0)..s.right.min(width as i32) {
                let d = vertical.min(x - s.left).min(s.right - 1 - x);
                if d < reach {
                    buffer[y as usize * width + x as usize] = colours[d as usize];
                }
            }
        }
    }
}

fn arrow(x: f32, y: f32, size: f32) -> Option<Path> {
    let mut pb = PathBuilder::new();
    pb.move_to(x, y);
    for (dx, dy) in [(0.0, 17.0), (4.0, 13.2), (6.8, 19.6), (9.6, 18.4), (6.9, 12.2), (12.2, 12.2)] {
        pb.line_to(x + dx * size, y + dy * size);
    }
    pb.close();
    pb.finish()
}

fn paint((r, g, b): (u8, u8, u8), opacity: u8) -> Paint<'static> {
    let mut paint = Paint::default();
    paint.set_color_rgba8(r, g, b, opacity);
    paint.anti_alias = true;
    paint
}

/// The arrow, glowing as much as [brightness], and how far its tip is from the left and the top.
fn arrow_image(scale: f32, brightness: u8) -> Option<(Pixmap, u32)> {
    let size = 1.1 * scale;
    let tip = (8.0 * size).ceil();
    let side = (tip * 2.0 + 20.0 * size).ceil() as u32;
    let mut image = Pixmap::new(side, side)?;
    let path = arrow(tip, tip, size)?;
    // More of a change than the border has, or it wouldn't be seen on something this small.
    let share = (brightness - DIM) as f32 / (255 - DIM) as f32;
    let glow = |opacity: u8| (opacity as f32 * (0.15 + 0.85 * share)) as u8;
    let mut line = Stroke {
        line_join: LineJoin::Round,
        ..Default::default()
    };
    for (wide, opacity) in [(15.0, 18), (12.0, 26), (9.0, 38), (6.5, 60), (4.0, 110)] {
        line.width = wide * size;
        image.stroke_path(&path, &paint(BLUE, glow(opacity)), &line, Transform::identity(), None);
    }
    image.fill_path(&path, &paint(BLUE, 255), FillRule::Winding, Transform::identity(), None);
    line.width = 1.3 * size;
    image.stroke_path(&path, &paint(LIGHT, 255), &line, Transform::identity(), None);
    Some((image, tip as u32))
}

fn keep_on_top(window: &Window) {
    unsafe {
        win32::SetWindowPos(window.hwnd() as isize, win32::HWND_TOPMOST, 0, 0, 0, 0, win32::SWP_FLAGS);
    }
}

pub(super) fn create_event_loop() -> ResultType<()> {
    let event_loop = EventLoopBuilder::<(String, CustomEvent)>::with_user_event().build();
    let window = WindowBuilder::new()
        .with_title("Ultra Remote border")
        .with_always_on_top(true)
        .with_skip_taskbar(true)
        .with_decorations(false)
        .with_focused(false)
        .with_visible(false)
        .with_inner_size(PhysicalSize::new(1, 1))
        .build::<(String, CustomEvent)>(&event_loop)?;
    // Also makes it a layered window, which `UpdateLayeredWindow` needs.
    window.set_ignore_cursor_events(true)?;
    unsafe {
        let hwnd = window.hwnd() as isize;
        let style = win32::GetWindowLongPtrW(hwnd, win32::GWL_EXSTYLE);
        win32::SetWindowLongPtrW(hwnd, win32::GWL_EXSTYLE, style | win32::WS_EX_NOACTIVATE);
    }

    let proxy = event_loop.create_proxy();
    EVENT_PROXY.write().unwrap().replace(proxy);
    let _call_on_ret = crate::common::SimpleCallOnReturn {
        b: true,
        f: Box::new(move || {
            let _ = EVENT_PROXY.write().unwrap().take();
        }),
    };

    let mut layout = Layout::of(&window);
    let place = |window: &Window, layout: &Layout| {
        window.set_outer_position(PhysicalPosition::new(layout.x, layout.y));
        window.set_inner_size(PhysicalSize::new(layout.width, layout.height));
        keep_on_top(window);
    };
    place(&window, &layout);

    let mut border_shown = false;
    let mut visible = false;
    let mut arrows_shown = false;
    let mut changed = true;
    let mut shown_at = Instant::now();
    let mut brightness = 0;
    let mut pointer = Pointer::default();
    let mut last_screen_check = Instant::now();

    event_loop.run(move |event, _, control_flow| match event {
        Event::WindowEvent { event, .. } => match event {
            WindowEvent::CloseRequested => *control_flow = ControlFlow::Exit,
            _ => {}
        },
        Event::UserEvent((_, evt)) => match evt {
            CustomEvent::Cursor(cursor) => {
                if arrows_shown {
                    let (x, y) = (cursor.x - layout.x as f32, cursor.y - layout.y as f32);
                    pointer.set(true, layout.scale_at(x, y));
                }
            }
            CustomEvent::Clear => {}
            CustomEvent::Show { border, arrows, hide_pointer } => {
                changed |= border != border_shown;
                border_shown = border;
                if arrows != arrows_shown {
                    arrows_shown = arrows;
                    pointer.set(arrows, layout.screens.first().map_or(1.0, |s| s.scale));
                }
                pointer.hide(hide_pointer);
            }
            CustomEvent::Exit => {
                pointer.hide(false);
                pointer.set(false, 1.0);
                *control_flow = ControlFlow::Exit;
            }
        },
        Event::MainEventsCleared => {
            if *control_flow == ControlFlow::Exit {
                return;
            }
            if last_screen_check.elapsed() >= SCREEN_CHECK {
                last_screen_check = Instant::now();
                let now = Layout::of(&window);
                if !now.same(&layout) {
                    layout = now;
                    place(&window, &layout);
                    changed = true;
                } else if visible {
                    keep_on_top(&window);
                }
            }

            // Without a border the window goes away, so that it can't slow down a game or a film.
            if border_shown != visible {
                visible = border_shown;
                changed = true;
                shown_at = Instant::now();
                let how = if visible { win32::SW_SHOWNOACTIVATE } else { win32::SW_HIDE };
                unsafe {
                    win32::ShowWindow(window.hwnd() as isize, how);
                }
                if visible {
                    keep_on_top(&window);
                }
            }
            let mut wait = SCREEN_CHECK;
            if visible {
                let (now, left) = pulse(shown_at.elapsed());
                wait = wait.min(left);
                let done = if changed {
                    show_border(&window, &layout, now)
                } else if now != brightness {
                    set_brightness(&window, now)
                } else {
                    Ok(())
                };
                changed = false;
                brightness = now;
                if let Err(e) = done {
                    log::error!("Failed to draw the border: {}", e);
                }
            }
            *control_flow = ControlFlow::WaitUntil(Instant::now() + wait);
        }
        _ => {}
    });
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn border_pulses_with_few_steps() {
        let (mut at, mut levels) = (Duration::ZERO, vec![]);
        while at < PULSE {
            let (level, left) = pulse(at);
            assert!(left > Duration::ZERO);
            levels.push(level);
            at += left;
        }
        assert_eq!(at, PULSE);
        assert_eq!(levels, [115, 150, 185, 220, 255, 220, 185, 150, 115, 80]);
        assert_eq!(pulse(PULSE).0, 115);
    }
}
