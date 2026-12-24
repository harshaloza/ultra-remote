//! What someone at this PC sees while it is controlled: a blue arrow where the other side points, and a
//! glowing border around every screen. Drawn in one click-through window that screen capture leaves out,
//! so the other side sees neither.
//!
//! It is up for the whole session, so it draws only when something changed, and then only that part.

use super::{
    server::{Ripple, EVENT_PROXY},
    Cursor, CustomEvent,
};
use hbb_common::{anyhow::anyhow, log, ResultType};
use softbuffer::{Context, Rect, Surface};
use std::{
    collections::HashMap,
    num::NonZeroU32,
    sync::Arc,
    time::{Duration, Instant},
};
use tao::{
    dpi::{PhysicalPosition, PhysicalSize},
    event::{Event, WindowEvent},
    event_loop::{ControlFlow, EventLoopBuilder},
    platform::windows::{WindowBuilderExtWindows, WindowExtWindows},
    window::{Window, WindowBuilder},
};
use tiny_skia::{
    FillRule, LineJoin, Paint, Path, PathBuilder, PixmapMut, Stroke, Transform,
};

/// How far the border's glow reaches into the screen, in pixels at 100% scaling.
const GLOW: f32 = 18.0;
const LINE: f32 = 3.0;
const BLUE: (u8, u8, u8) = (30, 136, 255);
const LIGHT: (u8, u8, u8) = (170, 222, 255);
const FRAME: Duration = Duration::from_millis(16);
/// How often to see who moved the real pointer last.
const POINTER_CHECK: Duration = Duration::from_millis(50);
/// How often to see whether the screens changed.
const SCREEN_CHECK: Duration = Duration::from_millis(1000);

mod win32 {
    #[repr(C)]
    #[derive(Default)]
    pub struct Point {
        pub x: i32,
        pub y: i32,
    }
    pub const WDA_EXCLUDEFROMCAPTURE: u32 = 0x11;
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
        pub fn GetCursorPos(point: *mut Point) -> i32;
        pub fn SetWindowDisplayAffinity(hwnd: isize, affinity: u32) -> i32;
        pub fn SetWindowPos(hwnd: isize, after: isize, x: i32, y: i32, cx: i32, cy: i32, flags: u32) -> i32;
    }
    #[link(name = "Magnification")]
    extern "system" {
        pub fn MagInitialize() -> i32;
        pub fn MagUninitialize() -> i32;
        pub fn MagShowSystemCursor(show: i32) -> i32;
    }
}

/// Hides Windows' own pointer while it is exactly under the blue arrow. Windows shows it again by itself
/// when this program ends, however it ends.
struct SystemPointer {
    usable: bool,
    hidden: bool,
}

impl SystemPointer {
    fn new() -> Self {
        Self {
            usable: unsafe { win32::MagInitialize() } != 0,
            hidden: false,
        }
    }

    fn hide(&mut self, hide: bool) {
        if self.usable && hide != self.hidden {
            if unsafe { win32::MagShowSystemCursor(!hide as i32) } != 0 {
                self.hidden = hide;
            } else {
                self.usable = false;
            }
        }
    }
}

impl Drop for SystemPointer {
    fn drop(&mut self) {
        self.hide(false);
        unsafe {
            win32::MagUninitialize();
        }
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

impl Area {
    fn around(x: f32, y: f32, left: f32, top: f32, right: f32, bottom: f32) -> Self {
        Self {
            left: (x - left).floor() as i32,
            top: (y - top).floor() as i32,
            right: (x + right).ceil() as i32,
            bottom: (y + bottom).ceil() as i32,
        }
    }

    fn within(self, width: i32, height: i32) -> Option<Self> {
        let a = Self {
            left: self.left.clamp(0, width),
            top: self.top.clamp(0, height),
            right: self.right.clamp(0, width),
            bottom: self.bottom.clamp(0, height),
        };
        (a.left < a.right && a.top < a.bottom).then_some(a)
    }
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

/// Puts the border, or nothing, in [area].
fn paint_border(buffer: &mut [u32], width: usize, area: Area, screens: &[Screen], shown: bool) {
    for y in area.top..area.bottom {
        let row = y as usize * width;
        buffer[row + area.left as usize..row + area.right as usize].fill(0);
    }
    if !shown {
        return;
    }
    for screen in screens {
        let s = screen.area;
        let reach = ((LINE + GLOW) * screen.scale).ceil() as i32;
        // The first and last colour belong to the pixels at the edges.
        let colours: Vec<u32> = (0..reach).map(|d| border(d as f32, screen.scale)).collect();
        for y in area.top.max(s.top)..area.bottom.min(s.bottom) {
            let vertical = (y - s.top).min(s.bottom - 1 - y);
            for x in area.left.max(s.left)..area.right.min(s.right) {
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
    // tiny-skia writes red first, Windows wants blue first.
    paint.set_color_rgba8(b, g, r, opacity);
    paint.anti_alias = true;
    paint
}

fn arrow_size(scale: f32) -> f32 {
    1.6 * scale
}

fn arrow_area(cursor: &Cursor, scale: f32) -> Area {
    let size = arrow_size(scale);
    let glow = 9.0 * size;
    Area::around(cursor.x, cursor.y, glow, glow, 13.0 * size + glow, 20.0 * size + glow)
}

fn draw_arrow(pixmap: &mut PixmapMut, cursor: &Cursor, scale: f32) {
    let size = arrow_size(scale);
    let Some(path) = arrow(cursor.x, cursor.y, size) else {
        return;
    };
    let mut line = Stroke {
        line_join: LineJoin::Round,
        ..Default::default()
    };
    for (wide, opacity) in [(15.0, 14), (12.0, 18), (9.0, 26), (6.5, 40), (4.0, 80)] {
        line.width = wide * size;
        pixmap.stroke_path(&path, &paint(BLUE, opacity), &line, Transform::identity(), None);
    }
    pixmap.fill_path(&path, &paint(BLUE, 255), FillRule::Winding, Transform::identity(), None);
    line.width = 1.3 * size;
    pixmap.stroke_path(&path, &paint(LIGHT, 255), &line, Transform::identity(), None);
}

fn draw_ripple(pixmap: &mut PixmapMut, ripple: &Ripple) {
    let (radius, alpha) = ripple.get_radius_alpha();
    let mut circle = PathBuilder::new();
    circle.push_circle(ripple.x, ripple.y, radius);
    if let Some(path) = circle.finish() {
        let paint = paint(BLUE, (alpha * 128.0) as u8);
        pixmap.fill_path(&path, &paint, FillRule::Winding, Transform::identity(), None);
    }
}

fn keep_on_top(window: &Window) {
    unsafe {
        win32::SetWindowPos(window.hwnd() as isize, win32::HWND_TOPMOST, 0, 0, 0, 0, win32::SWP_FLAGS);
    }
}

pub(super) fn create_event_loop() -> ResultType<()> {
    let event_loop = EventLoopBuilder::<(String, CustomEvent)>::with_user_event().build();
    let window = Arc::new(
        WindowBuilder::new()
            .with_title("Ultra Remote border")
            .with_transparent(true)
            .with_always_on_top(true)
            .with_skip_taskbar(true)
            .with_decorations(false)
            .with_focused(false)
            .with_visible(false)
            .with_inner_size(PhysicalSize::new(1, 1))
            .build::<(String, CustomEvent)>(&event_loop)?,
    );
    window.set_ignore_cursor_events(true)?;
    unsafe {
        let hwnd = window.hwnd() as isize;
        let style = win32::GetWindowLongPtrW(hwnd, win32::GWL_EXSTYLE);
        win32::SetWindowLongPtrW(hwnd, win32::GWL_EXSTYLE, style | win32::WS_EX_NOACTIVATE);
    }
    if unsafe { win32::SetWindowDisplayAffinity(window.hwnd() as isize, win32::WDA_EXCLUDEFROMCAPTURE) } == 0 {
        log::warn!("The border can't be left out of the captured picture");
    }

    let context = Context::new(window.clone()).map_err(|e| {
        log::error!("Failed to create context: {}", e);
        anyhow!(e.to_string())
    })?;
    let mut surface = Surface::new(&context, window.clone()).map_err(|e| {
        log::error!("Failed to create surface: {}", e);
        anyhow!(e.to_string())
    })?;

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

    let mut ripples: Vec<Ripple> = Vec::new();
    let mut cursors: HashMap<String, Cursor> = HashMap::new();
    let mut border_shown = false;
    let mut visible = false;
    let mut arrows_shown = true;
    // What was drawn over the border last time.
    let mut covered: Vec<Area> = Vec::new();
    let mut all_again = true;
    let mut changed = true;
    let mut pointer = SystemPointer::new();
    let mut last_draw = Instant::now() - FRAME;
    let mut last_screen_check = Instant::now();

    event_loop.run(move |event, _, control_flow| match event {
        Event::WindowEvent { event, .. } => match event {
            WindowEvent::CloseRequested => *control_flow = ControlFlow::Exit,
            WindowEvent::Resized(_) => {
                all_again = true;
                changed = true;
            }
            _ => {}
        },
        Event::UserEvent((k, evt)) => match evt {
            CustomEvent::Cursor(mut cursor) => {
                cursor.x -= layout.x as f32;
                cursor.y -= layout.y as f32;
                if cursor.btns != 0 {
                    ripples.push(Ripple {
                        x: cursor.x,
                        y: cursor.y,
                        start_time: Instant::now(),
                    });
                }
                cursors.insert(k, cursor);
                changed = true;
            }
            CustomEvent::Clear => {
                cursors.remove(&k);
                changed = true;
            }
            CustomEvent::Show { border, arrows } => {
                if (border, arrows) != (border_shown, arrows_shown) {
                    all_again = true;
                    changed = true;
                    border_shown = border;
                    arrows_shown = arrows;
                }
            }
            CustomEvent::Exit => {
                pointer.hide(false);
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
                    // Their places were on the old screens.
                    cursors.clear();
                    all_again = true;
                    changed = true;
                } else if visible {
                    keep_on_top(&window);
                }
            }

            // Someone at the PC who moves the mouse gets Windows' own pointer back.
            let mut at = win32::Point::default();
            let read = unsafe { win32::GetCursorPos(&mut at) } != 0;
            let (x, y) = ((at.x - layout.x) as f32, (at.y - layout.y) as f32);
            pointer.hide(
                read && arrows_shown
                    && cursors.values().any(|c| (c.x - x).abs() <= 3.0 && (c.y - y).abs() <= 3.0),
            );

            // With nothing to show the window goes away, so that it can't slow down a game or a film.
            let wanted = border_shown || (arrows_shown && !cursors.is_empty());
            if wanted != visible {
                visible = wanted;
                all_again = true;
                changed = true;
                let how = if wanted { win32::SW_SHOWNOACTIVATE } else { win32::SW_HIDE };
                unsafe {
                    win32::ShowWindow(window.hwnd() as isize, how);
                }
                if wanted {
                    keep_on_top(&window);
                }
            }

            changed |= !ripples.is_empty();
            if changed && last_draw.elapsed() >= FRAME {
                last_draw = Instant::now();
                changed = false;
                Ripple::retain_active(&mut ripples);
                let mut now = Vec::new();
                if arrows_shown {
                    now.extend(ripples.iter().map(|r| Area::around(r.x, r.y, 47.0, 47.0, 47.0, 47.0)));
                    now.extend(cursors.values().map(|c| arrow_area(c, layout.scale_at(c.x, c.y))));
                }
                let mut draw = || -> Result<(), String> {
                    let size = window.inner_size();
                    let (Some(width), Some(height)) = (NonZeroU32::new(size.width), NonZeroU32::new(size.height))
                    else {
                        return Ok(());
                    };
                    surface.resize(width, height).map_err(|e| e.to_string())?;
                    let mut buffer = surface.buffer_mut().map_err(|e| e.to_string())?;
                    let (w, h) = (size.width as i32, size.height as i32);
                    let areas: Vec<Area> = if all_again || buffer.age() != 1 {
                        vec![Area { left: 0, top: 0, right: w, bottom: h }]
                    } else {
                        covered.iter().chain(&now).filter_map(|a| a.within(w, h)).collect()
                    };
                    for area in &areas {
                        paint_border(&mut buffer, w as usize, *area, &layout.screens, border_shown);
                    }
                    if arrows_shown {
                        let mut pixmap =
                            PixmapMut::from_bytes(bytemuck::cast_slice_mut(&mut buffer), size.width, size.height)
                                .ok_or("no pixmap")?;
                        for ripple in &ripples {
                            draw_ripple(&mut pixmap, ripple);
                        }
                        for cursor in cursors.values() {
                            draw_arrow(&mut pixmap, cursor, layout.scale_at(cursor.x, cursor.y));
                        }
                    }
                    let damage: Vec<Rect> = areas
                        .iter()
                        .filter_map(|a| {
                            Some(Rect {
                                x: a.left as u32,
                                y: a.top as u32,
                                width: NonZeroU32::new((a.right - a.left) as u32)?,
                                height: NonZeroU32::new((a.bottom - a.top) as u32)?,
                            })
                        })
                        .collect();
                    buffer.present_with_damage(&damage).map_err(|e| e.to_string())
                };
                match draw() {
                    Ok(()) => {
                        covered = now;
                        all_again = false;
                    }
                    Err(e) => log::error!("Failed to draw the border: {}", e),
                }
            }
            let wait = if changed || !ripples.is_empty() {
                FRAME
            } else if cursors.is_empty() {
                SCREEN_CHECK
            } else {
                POINTER_CHECK
            };
            *control_flow = ControlFlow::WaitUntil(Instant::now() + wait);
        }
        Event::RedrawRequested(_) => {
            // Windows lost what was there.
            all_again = true;
            changed = true;
        }
        _ => {}
    });
}
