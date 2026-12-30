//! An open terminal against the scripted core (task M2.1): attach, typing,
//! size events, reconnects, interrupt and leaving (terminal-view and
//! terminal-input specs; design.md "The size rule").

use super::*;
use crate::PasteOutcome;
use crate::keys_row::{Key, Mods};
use crate::term::{self, Cmd, TermPhase, TermSink, TermState};

const PHONE: (u16, u16) = (53, 31);

#[derive(Debug)]
enum Seen {
    Frame(Vec<u8>),
    State(TermState),
    Interrupted(String),
}

struct Sink(mpsc::UnboundedSender<Seen>);

impl TermSink for Sink {
    fn frame(&self, bytes: Vec<u8>) {
        let _ = self.0.send(Seen::Frame(bytes));
    }
    fn state(&self, state: TermState) {
        let _ = self.0.send(Seen::State(state));
    }
    fn interrupted(&self, report: String) {
        let _ = self.0.send(Seen::Interrupted(report));
    }
}

/// What the phone shows, rebuilt from the frames it was handed.
struct Screen {
    seen: mpsc::UnboundedReceiver<Seen>,
    rows: HashMap<u16, String>,
    flags: u8,
    colors: (u32, u32),
    offset: u32,
    states: Vec<TermState>,
    /// States before this index were matched already.
    consumed: usize,
    reports: Vec<String>,
}

fn u16_at(b: &[u8], i: usize) -> u16 {
    u16::from_le_bytes([b[i], b[i + 1]])
}
fn u32_at(b: &[u8], i: usize) -> u32 {
    u32::from_le_bytes([b[i], b[i + 1], b[i + 2], b[i + 3]])
}

impl Screen {
    fn apply(&mut self, f: &[u8]) {
        let cols = usize::from(u16_at(f, 0));
        let count = u16_at(f, 10);
        self.flags = f[8];
        self.colors = (u32_at(f, 12), u32_at(f, 16));
        self.offset = u32_at(f, 24);
        if f[8] & 1 != 0 {
            self.rows.clear();
        }
        let mut at = 32;
        for _ in 0..count {
            let y = u16_at(f, at);
            at += 2;
            let cells = at;
            at += cols * 16;
            let mut line = String::new();
            for x in 0..cols {
                let c = &f[cells + x * 16..cells + (x + 1) * 16];
                if c[13] >= 2 {
                    continue;
                }
                line.push(
                    char::from_u32(u32_at(c, 0))
                        .filter(|c| *c != '\0')
                        .unwrap_or(' '),
                );
                for _ in 0..c[14] {
                    line.push(char::from_u32(u32_at(f, at)).unwrap());
                    at += 4;
                }
            }
            self.rows.insert(y, line.trim_end().to_owned());
        }
    }

    fn text(&self) -> String {
        let mut ys: Vec<_> = self.rows.keys().copied().collect();
        ys.sort_unstable();
        ys.iter()
            .map(|y| self.rows[y].as_str())
            .collect::<Vec<_>>()
            .join("\n")
    }

    async fn pump(&mut self) -> bool {
        match tokio::time::timeout(WAIT, self.seen.recv()).await {
            Ok(Some(Seen::Frame(f))) => self.apply(&f),
            Ok(Some(Seen::State(s))) => self.states.push(s),
            Ok(Some(Seen::Interrupted(r))) => self.reports.push(r),
            _ => return false,
        }
        true
    }

    async fn until_text(&mut self, want: &str) {
        while !self.text().contains(want) {
            assert!(
                self.pump().await,
                "never showed {want:?}; shows:\n{}",
                self.text()
            );
        }
    }

    /// The next state, in order, that `ok` accepts.
    async fn until_state(&mut self, ok: impl Fn(&TermState) -> bool) -> TermState {
        loop {
            if let Some(i) = self.states[self.consumed..].iter().position(&ok) {
                self.consumed += i + 1;
                return self.states[self.consumed - 1].clone();
            }
            assert!(
                self.pump().await,
                "never the wanted state; saw {:?}",
                self.states
            );
        }
    }

    async fn until_report(&mut self) -> String {
        while self.reports.is_empty() {
            assert!(self.pump().await, "no interrupt report");
        }
        self.reports.remove(0)
    }
}

fn sized(address: &str, cols: u16, rows: u16) -> Value {
    let mut a = agent(address, "blocked", 1);
    a["cols"] = cols.into();
    a["rows"] = rows.into();
    a
}

impl Core {
    /// The next frame that is not CREDIT.
    async fn frame(&mut self) -> wire::Frame {
        loop {
            let f = wire::read_frame(&mut self.r).await.unwrap().expect("open");
            if f.kind != wire::CREDIT {
                return f;
            }
        }
    }

    /// The next input on `channel`, past the hub's own requests.
    async fn typed(&mut self, channel: u32) -> Vec<u8> {
        loop {
            let f = self.frame().await;
            if f.channel == channel && f.kind == wire::DATA {
                return f.payload;
            }
        }
    }

    async fn reply_to(&mut self, req: &Value, result: Value) {
        let msg = json!({"jsonrpc": "2.0", "id": req["id"], "result": result});
        self.send(0, wire::DATA, msg.to_string().as_bytes()).await;
    }

    /// Answers the next `terminal.attach` with `channel` at `size`; its params.
    async fn attach(&mut self, channel: u32, (cols, rows): (u16, u16)) -> Value {
        let req = self.request().await;
        assert_eq!(req["method"], "terminal.attach", "{req}");
        let t = json!({"address": "t3", "cols": cols, "rows": rows});
        self.reply_to(&req, json!({"channel": channel, "terminal": t}))
            .await;
        req["params"].clone()
    }

    /// Answers the observe check's `terminal.get` with `size`.
    async fn get(&mut self, (cols, rows): (u16, u16)) {
        let req = self.request().await;
        assert_eq!(req["method"], "terminal.get", "{req}");
        assert_eq!(req["params"]["terminal"], "t3");
        let t = json!({"address": "t3", "cols": cols, "rows": rows});
        self.reply_to(&req, t).await;
    }
}

struct Open {
    screen: Screen,
    cmds: term::Term,
}

fn open(rig: &Rig) -> Open {
    open_with(rig, false)
}

/// `lead`: open at the phone's size, as the app does since round 2.
fn open_with(rig: &Rig, lead: bool) -> Open {
    open_themed(rig, lead, None)
}

fn open_themed(rig: &Rig, lead: bool, theme: Option<(u32, u32, Vec<u32>)>) -> Open {
    open_at(rig, "t3", lead, theme)
}

fn open_at(rig: &Rig, address: &str, lead: bool, theme: Option<(u32, u32, Vec<u32>)>) -> Open {
    open_full(rig, address, lead, false, theme)
}

/// `observer`: a sibling watch of another pane in the open tab.
fn open_as(rig: &Rig, lead: bool, observer: bool) -> Open {
    open_full(rig, "t3", lead, observer, None)
}

fn open_full(
    rig: &Rig,
    address: &str,
    lead: bool,
    observer: bool,
    theme: Option<(u32, u32, Vec<u32>)>,
) -> Open {
    let (tx, rx) = mpsc::unbounded_channel();
    let cmds = term::spawn(
        &rig.hub,
        WS,
        address,
        PHONE,
        match (lead, observer) {
            (_, true) => term::Role::Sibling,
            (true, false) => term::Role::Lead,
            (false, false) => term::Role::Watch,
        },
        Arc::new(Sink(tx)),
        Arc::default(),
        theme.map(|(fg, bg, ansi)| crate::TerminalTheme { fg, bg, ansi }),
    );
    Open {
        screen: Screen {
            seen: rx,
            rows: HashMap::new(),
            flags: 0,
            colors: (0, 0),
            offset: 0,
            states: Vec::new(),
            consumed: 0,
            reports: Vec::new(),
        },
        cmds,
    }
}

/// Connected, the terminal open and watched at 80x24 on channel 5.
async fn watching(name: &str) -> (Rig, Core, Open) {
    watching_as(name, false).await
}

async fn watching_as(name: &str, observer: bool) -> (Rig, Core, Open) {
    let mut rig = rig(name);
    rig.add_trusted(WS, WS_KEY);
    rig.hub.resume();
    let mut core = rig.core().await;
    core.connect("0.1.15", vec![sized("t3", 80, 24)]).await;
    rig.until_state(WS, connected).await;
    let mut o = open_as(&rig, false, observer);
    let params = core.attach(5, (80, 24)).await;
    assert_eq!(params["observe"], true);
    // A sibling's picture only starts a swipe: its scrollback is never shown.
    assert_eq!(params["history"], if observer { 0 } else { 2000 });
    assert!(params.get("display").is_none());
    core.get((80, 24)).await;
    core.send(5, wire::DATA, b"desk paint").await;
    o.screen.until_text("desk paint").await;
    let s = o
        .screen
        .until_state(|s| s.phase == TermPhase::Watching)
        .await;
    assert_eq!((s.cols, s.rows), (80, 24));
    (rig, core, o)
}

fn key(o: &Open, c: char) {
    o.cmds
        .send(Cmd::Key(Key::Char(c), Mods::default()))
        .unwrap();
}

// "Opening an agent": watching draws the desk's size and sends nothing.
#[tokio::test(start_paused = true)]
async fn watching_draws_the_first_paint_at_the_desks_size() {
    let (rig, mut core, o) = watching("term-watch").await;
    // Anything the phone sends now is a marker request; no RESIZE, FOCUS,
    // FACTS or input on the attach.
    let marker = tokio::spawn({
        let hub = rig.hub.clone();
        async move {
            let conn = hub.connection(WS).borrow().clone().unwrap();
            conn.client.call("test.marker", json!({})).await
        }
    });
    loop {
        let f = core.frame().await;
        if f.channel == 0 {
            let req: Value = serde_json::from_slice(&f.payload).unwrap();
            assert_eq!(req["method"], "test.marker");
            core.reply_to(&req, json!({})).await;
            break;
        }
        assert!(
            !matches!(
                f.kind,
                wire::DATA | wire::RESIZE | wire::FOCUS | wire::FACTS
            ),
            "watching sent {f:?}"
        );
    }
    marker.await.unwrap().unwrap();
    drop(o);
}

// "Core behaviour drift": a size change on an observe attach is logged.
#[tokio::test(start_paused = true)]
async fn an_observe_attach_that_changed_the_size_is_logged() {
    let mut rig = rig("term-drift");
    rig.add_trusted(WS, WS_KEY);
    rig.hub.resume();
    let mut core = rig.core().await;
    core.connect("0.1.15", vec![sized("t3", 80, 24)]).await;
    rig.until_state(WS, connected).await;
    let _o = open(&rig);
    core.attach(5, (80, 24)).await;
    core.get((100, 30)).await;
    let log = rig.dir.join("hub.log");
    for _ in 0..100 {
        if std::fs::read_to_string(&log).is_ok_and(|l| l.contains("observe attach")) {
            break;
        }
        tokio::time::sleep(Duration::from_millis(50)).await;
    }
    let text = std::fs::read_to_string(&log).unwrap_or_default();
    assert!(
        text.contains("desk size changed on observe attach: 80x24 -> 100x30"),
        "{text}"
    );
}

#[tokio::test(start_paused = true)]
async fn an_unchanged_size_logs_nothing() {
    let (rig, _core, _o) = watching("term-nodrift").await;
    tokio::time::sleep(Duration::from_secs(1)).await;
    let text = std::fs::read_to_string(rig.dir.join("hub.log")).unwrap_or_default();
    assert!(!text.contains("observe attach"), "{text}");
}

// "Typing on the phone": the first key reattaches at the phone's size with
// null display facts, then the key reaches the program.
#[tokio::test(start_paused = true)]
async fn the_first_key_reattaches_at_the_phones_size_then_types() {
    let (_rig, mut core, mut o) = watching("term-type").await;
    key(&o, 'y');
    let close = core.frame().await;
    assert_eq!((close.channel, close.kind), (5, wire::CLOSE));
    let params = core.attach(6, PHONE).await;
    assert_eq!(params["observe"], false);
    assert_eq!(
        (params["cols"].clone(), params["rows"].clone()),
        (json!(53), json!(31))
    );
    assert_eq!(
        params["display"],
        json!({"fg": null, "bg": null, "cursor": null, "cell": null})
    );
    let typed = core.frame().await;
    assert_eq!(
        (typed.channel, typed.kind, typed.payload.as_slice()),
        (6, wire::DATA, b"y".as_slice())
    );
    let s = o.screen.until_state(|s| s.phase == TermPhase::Typing).await;
    assert_eq!((s.cols, s.rows), PHONE);
    core.send(6, wire::DATA, b"phone paint").await;
    o.screen.until_text("phone paint").await;
    assert!(!o.screen.text().contains("desk paint"), "a fresh VT");

    // The next key goes straight in.
    key(&o, 'n');
    let typed = core.frame().await;
    assert_eq!(
        (typed.channel, typed.payload.as_slice()),
        (6, b"n".as_slice())
    );
}

// Keys-row keys and the compose paste go through the same path.
#[tokio::test(start_paused = true)]
async fn keys_row_keys_and_a_paste_reach_the_program_encoded() {
    let (_rig, mut core, mut o) = watching("term-keys").await;
    o.cmds.send(Cmd::Key(Key::Down, Mods::default())).unwrap();
    assert_eq!(core.frame().await.kind, wire::CLOSE);
    core.attach(6, PHONE).await;
    assert_eq!(core.frame().await.payload, b"\x1b[B");
    o.cmds
        .send(Cmd::Key(
            Key::Char('c'),
            Mods {
                ctrl: true,
                alt: false,
            },
        ))
        .unwrap();
    assert_eq!(core.frame().await.payload, b"\x03");
    // The program asks for bracketed paste, as Claude Code and shells do.
    core.send(6, wire::DATA, b"\x1b[?2004hready").await;
    o.screen.until_text("ready").await;
    o.cmds.send(Cmd::Paste("fix it\nplease".into())).unwrap();
    assert_eq!(
        core.frame().await.payload,
        b"\x1b[200~fix it\nplease\x1b[201~"
    );
}

// Issue #22: a program that did not ask for bracketed paste takes each line
// break as Enter, so compose text with one types nothing; one line goes in.
#[tokio::test(start_paused = true)]
async fn without_bracketed_paste_a_paste_with_a_line_break_types_nothing() {
    let (_rig, mut core, o) = watching("term-plain-paste").await;
    o.cmds.send(Cmd::Key(Key::Down, Mods::default())).unwrap();
    assert_eq!(core.frame().await.kind, wire::CLOSE);
    core.attach(6, PHONE).await;
    assert_eq!(core.frame().await.payload, b"\x1b[B");
    o.cmds
        .send(Cmd::Paste("make clean\nrm -rf build".into()))
        .unwrap();
    o.cmds.send(Cmd::Paste("git status".into())).unwrap();
    assert_eq!(core.frame().await.payload, b"git status");
}

// "Desk resizes mid-stream" and "Back at the desk": a size event that is not
// the phone's own discards the VT and attaches afresh as a watcher. The shown
// pane keeps its lifecycle (live-sibling-panes): it stays Watching through
// the reattach, with no "Attaching" in between.
#[tokio::test(start_paused = true)]
async fn a_desk_size_event_reattaches_into_a_fresh_vt() {
    let (_rig, mut core, mut o) = watching("term-size").await;
    let mark = o.screen.states.len();
    core.event(1, "size", "t3", json!({"cols": 120, "rows": 40}))
        .await;
    let close = core.frame().await;
    assert_eq!((close.channel, close.kind), (5, wire::CLOSE));
    let req = core.request().await;
    assert_eq!(req["method"], "terminal.attach");
    assert_eq!(req["params"]["observe"], true);
    let terminal = json!({"address": "t3", "cols": 120, "rows": 40});
    core.reply_to(&req, json!({"channel": 7, "terminal": terminal}))
        .await;
    core.get((120, 40)).await;
    let s = o
        .screen
        .until_state(|s| s.phase == TermPhase::Watching && s.cols == 120)
        .await;
    assert_eq!(s.rows, 40);
    let between: Vec<_> = o.screen.states[mark..].iter().map(|s| &s.phase).collect();
    assert!(
        !between.contains(&&TermPhase::Attaching),
        "the shown pane left Watching on a desk resize: {between:?}"
    );
    core.send(7, wire::DATA, b"wider").await;
    o.screen.until_text("wider").await;
    assert!(!o.screen.text().contains("desk paint"));
}

// A sibling watch: while the new attach is still pending after a desk resize,
// the listener already knows the previous grid can no longer seed a swipe.
#[tokio::test(start_paused = true)]
async fn a_desk_size_event_marks_a_sibling_watch_attaching_until_it_reattaches() {
    let (_rig, mut core, mut o) = watching_as("term-size-sibling", true).await;
    assert!(!o.cmds.size_unhandled(), "the attach's size is handled");
    core.event(1, "size", "t3", json!({"cols": 120, "rows": 40}))
        .await;
    let close = core.frame().await;
    assert_eq!((close.channel, close.kind), (5, wire::CLOSE));
    let req = core.request().await;
    assert_eq!(req["method"], "terminal.attach");
    assert_eq!(req["params"]["observe"], true);
    assert_eq!(req["params"]["history"], 0, "nor on a reattach");
    assert!(o.screen.pump().await);
    assert_eq!(o.screen.states.last().unwrap().phase, TermPhase::Attaching);
    let terminal = json!({"address": "t3", "cols": 120, "rows": 40});
    core.reply_to(&req, json!({"channel": 7, "terminal": terminal}))
        .await;
    core.get((120, 40)).await;
    let s = o
        .screen
        .until_state(|s| s.phase == TermPhase::Watching && s.cols == 120)
        .await;
    assert_eq!(s.rows, 40);
    assert!(!o.cmds.size_unhandled(), "the task took the new size");
}

// Review 192 (2): the first pass compares with the grid the attach gave, not
// with the size seen when asking. Asked at 80x24, the desk answers at 120x40,
// and by then the hub shows 80x24 again: the sibling reattaches at 80x24
// instead of calling its 120x40 grid handled.
#[tokio::test(start_paused = true)]
async fn a_sibling_attach_answered_at_another_size_than_published_reattaches() {
    let mut rig = rig("term-first-pass");
    rig.add_trusted(WS, WS_KEY);
    rig.hub.resume();
    let mut core = rig.core().await;
    core.connect("0.1.15", vec![sized("t3", 80, 24)]).await;
    rig.until_state(WS, connected).await;
    let mut o = open_as(&rig, false, true);
    let req = core.request().await;
    assert_eq!(req["method"], "terminal.attach");
    let sizes = rig.hub.connection(WS).borrow().clone().unwrap().sizes;
    let until = |size: (u16, u16)| {
        let sizes = sizes.clone();
        async move {
            while sizes.borrow().get("t3") != Some(&size) {
                tokio::task::yield_now().await;
            }
        }
    };
    core.event(1, "size", "t3", json!({"cols": 120, "rows": 40}))
        .await;
    until((120, 40)).await;
    core.event(2, "size", "t3", json!({"cols": 80, "rows": 24}))
        .await;
    until((80, 24)).await;
    let terminal = json!({"address": "t3", "cols": 120, "rows": 40});
    core.reply_to(&req, json!({"channel": 5, "terminal": terminal}))
        .await;
    let closed = tokio::time::timeout(Duration::from_secs(5), async {
        loop {
            let f = core.frame().await;
            if (f.channel, f.kind) == (5, wire::CLOSE) {
                return;
            }
            if f.channel == 0 && f.kind == wire::DATA {
                let req: Value = serde_json::from_slice(&f.payload).unwrap();
                let t = json!({"address": "t3", "cols": 120, "rows": 40});
                core.reply_to(&req, t).await;
            }
        }
    })
    .await;
    assert!(closed.is_ok(), "the 120x40 grid was kept");
    let params = core.attach(7, (80, 24)).await;
    assert_eq!(params["observe"], true);
    core.get((80, 24)).await;
    let s = o
        .screen
        .until_state(|s| s.phase == TermPhase::Watching && s.cols == 80)
        .await;
    assert_eq!(s.rows, 24);
    assert!(!o.cmds.size_unhandled());
}

/// Lets every task run until it waits (paused time moves on only then).
async fn settle() {
    tokio::time::sleep(Duration::from_millis(100)).await;
}

// Review 198 B1: a replacement attach answered at another grid than the
// published size keeps that publication unhandled, so the 120x40 frame never
// seeds a swipe; a publication about another terminal does not reattach
// again; and once the hub publishes the grid the desk gave, it is handled.
#[tokio::test(start_paused = true)]
async fn a_sibling_reattach_answered_at_another_size_stays_unhandled() {
    let mut rig = rig("term-reattach-mismatch");
    rig.add_trusted(WS, WS_KEY);
    rig.hub.resume();
    let mut core = rig.core().await;
    core.connect("0.1.15", vec![sized("t3", 80, 24), sized("t4", 80, 24)])
        .await;
    rig.until_state(WS, connected).await;
    let mut o = open_as(&rig, false, true);
    core.attach(5, (80, 24)).await;
    core.get((80, 24)).await;
    o.screen
        .until_state(|s| s.phase == TermPhase::Watching)
        .await;
    core.event(1, "size", "t3", json!({"cols": 100, "rows": 30}))
        .await;
    let close = core.frame().await;
    assert_eq!((close.channel, close.kind), (5, wire::CLOSE));
    core.attach(7, (120, 40)).await;
    core.get((120, 40)).await;
    o.screen
        .until_state(|s| s.phase == TermPhase::Watching && s.cols == 120)
        .await;
    settle().await;
    assert!(
        o.cmds.size_unhandled(),
        "a 120x40 grid was handled for a published 100x30"
    );

    core.event(2, "size", "t4", json!({"cols": 90, "rows": 30}))
        .await;
    let again = tokio::time::timeout(Duration::from_secs(1), async {
        loop {
            let f = core.frame().await;
            if (f.channel, f.kind) == (7, wire::CLOSE) {
                return;
            }
            if f.channel == 0 && f.kind == wire::DATA {
                let req: Value = serde_json::from_slice(&f.payload).unwrap();
                if req["method"] == "terminal.attach" {
                    return;
                }
            }
        }
    })
    .await;
    assert!(again.is_err(), "reattached on another terminal's resize");
    assert!(o.cmds.size_unhandled(), "still not the published size");

    core.event(3, "size", "t3", json!({"cols": 120, "rows": 40}))
        .await;
    settle().await;
    assert!(!o.cmds.size_unhandled(), "the desk's grid is published now");
}

// Review 198 B2: a size published at the attach's grid and then removed is
// not handled: the grid is no longer known to be the desk's.
#[tokio::test(start_paused = true)]
async fn a_sibling_size_that_appears_and_goes_stays_unhandled() {
    let mut rig = rig("term-size-appears-goes");
    rig.add_trusted(WS, WS_KEY);
    rig.hub.resume();
    let mut core = rig.core().await;
    core.connect("0.1.15", vec![agent("t3", "blocked", 1)])
        .await;
    rig.until_state(WS, connected).await;
    let mut o = open_as(&rig, false, true);
    core.attach(5, (80, 24)).await;
    o.screen
        .until_state(|s| s.phase == TermPhase::Watching)
        .await;
    settle().await;
    assert!(
        !o.cmds.size_unhandled(),
        "no size published: nothing to handle"
    );
    core.event(1, "size", "t3", json!({"cols": 80, "rows": 24}))
        .await;
    settle().await;
    assert!(!o.cmds.size_unhandled(), "published at the attach's grid");
    core.event(2, "removed", "t3", json!({})).await;
    settle().await;
    assert!(
        o.cmds.size_unhandled(),
        "the size went missing after it was seen"
    );
}

/// Waits until the hub's published size for t3 is `size`.
async fn until_published(rig: &Rig, size: Option<(u16, u16)>) {
    let sizes = rig.hub.connection(WS).borrow().clone().unwrap().sizes;
    while sizes.borrow().get("t3").copied() != size {
        tokio::task::yield_now().await;
    }
}

// Review 208 B1: while a reattach for 100x30 is outstanding, t3 goes to
// 120x40 and back to 100x30. The reply comes at 120x40. The task reads only
// the latest publication, 100x30 again, but it is a new one for t3, so the
// sibling asks again instead of staying pending for good.
#[tokio::test(start_paused = true)]
async fn a_sibling_asks_again_when_its_terminal_went_away_and_back_meanwhile() {
    let (rig, mut core, mut o) = watching_as("term-a-b-a", true).await;
    core.event(1, "size", "t3", json!({"cols": 100, "rows": 30}))
        .await;
    let close = core.frame().await;
    assert_eq!((close.channel, close.kind), (5, wire::CLOSE));
    let req = core.request().await;
    assert_eq!(req["method"], "terminal.attach");
    core.event(2, "size", "t3", json!({"cols": 120, "rows": 40}))
        .await;
    until_published(&rig, Some((120, 40))).await;
    core.event(3, "size", "t3", json!({"cols": 100, "rows": 30}))
        .await;
    until_published(&rig, Some((100, 30))).await;
    let terminal = json!({"address": "t3", "cols": 120, "rows": 40});
    core.reply_to(&req, json!({"channel": 7, "terminal": terminal}))
        .await;
    let again = tokio::time::timeout(Duration::from_secs(5), async {
        loop {
            let f = core.frame().await;
            if (f.channel, f.kind) == (7, wire::CLOSE) {
                return;
            }
            if f.channel == 0 && f.kind == wire::DATA {
                let req: Value = serde_json::from_slice(&f.payload).unwrap();
                if req["method"] == "terminal.get" {
                    core.reply_to(&req, json!({"address": "t3", "cols": 120, "rows": 40}))
                        .await;
                }
            }
        }
    })
    .await;
    assert!(again.is_ok(), "the sibling did not ask again for 100x30");
    let params = core.attach(9, (100, 30)).await;
    assert_eq!(params["observe"], true);
    core.get((100, 30)).await;
    o.screen
        .until_state(|s| s.phase == TermPhase::Watching && s.cols == 100)
        .await;
    settle().await;
    assert!(!o.cmds.size_unhandled());
}

// Review 208 B2: the size appears and goes again before the task's first
// read (no settle between them). The task sees no size, as before the
// attach, but t3 had one meanwhile, so the attach's grid is not handled.
#[tokio::test(start_paused = true)]
async fn a_size_that_came_and_went_before_the_first_read_stays_unhandled() {
    let mut rig = rig("term-came-went");
    rig.add_trusted(WS, WS_KEY);
    rig.hub.resume();
    let mut core = rig.core().await;
    core.connect("0.1.15", vec![agent("t3", "blocked", 1)])
        .await;
    rig.until_state(WS, connected).await;
    let mut o = open_as(&rig, false, true);
    let req = core.request().await;
    assert_eq!(req["method"], "terminal.attach");
    core.event(1, "size", "t3", json!({"cols": 80, "rows": 24}))
        .await;
    until_published(&rig, Some((80, 24))).await;
    core.event(2, "removed", "t3", json!({})).await;
    until_published(&rig, None).await;
    let terminal = json!({"address": "t3", "cols": 80, "rows": 24});
    core.reply_to(&req, json!({"channel": 5, "terminal": terminal}))
        .await;
    o.screen
        .until_state(|s| s.phase == TermPhase::Watching)
        .await;
    settle().await;
    assert!(
        o.cmds.size_unhandled(),
        "a size came and went before the first read"
    );
}

// Review 153 F2 and 182 F1: a sibling watch is observe-only even through its
// exported view. No command takes over, types, clicks, resizes or interrupts,
// and after a reconnect it attaches as an observer again.
#[tokio::test(start_paused = true)]
async fn a_sibling_watch_never_takes_over_or_types() {
    let (mut rig, mut core, mut o) = watching_as("term-sibling-observe", true).await;
    // A full-screen program tracking the mouse, so a click would be sent.
    core.send(5, wire::DATA, b"\x1b[?1049h\x1b[?1000hfull screen")
        .await;
    o.screen.until_text("full screen").await;
    for cmd in [
        Cmd::Lead,
        Cmd::Watch,
        Cmd::Paste("pasted".into()),
        Cmd::Scroll(-3),
        Cmd::Click(2, 1),
        Cmd::PhoneSize(53, 45),
        Cmd::Interrupt,
    ] {
        o.cmds.send(cmd).unwrap();
    }
    key(&o, 'y');
    if let Ok(f) = tokio::time::timeout(Duration::from_secs(1), core.frame()).await {
        panic!("the sibling sent {f:?}");
    }
    // Every callback so far taken (a short pump: a long idle wait would let
    // the link time out): none is Typing, and no interrupt ran.
    while tokio::time::timeout(Duration::from_millis(100), o.screen.pump()).await == Ok(true) {}
    assert!(
        !o.screen.states.iter().any(|s| s.phase == TermPhase::Typing),
        "the sibling took over: {:?}",
        o.screen.states
    );
    assert!(o.screen.reports.is_empty(), "{:?}", o.screen.reports);
    core.exit(0, "");
    o.screen
        .until_state(|s| s.phase == TermPhase::Waiting)
        .await;
    let mut core = rig.core().await;
    core.connect("0.1.15", vec![sized("t3", 80, 24)]).await;
    let params = core.attach(5, (80, 24)).await;
    assert_eq!(params["observe"], true);
    core.get((80, 24)).await;
    o.screen
        .until_state(|s| s.phase == TermPhase::Watching)
        .await;
    o.cmds.send(Cmd::Lead).unwrap();
    key(&o, 'z');
    if let Ok(f) = tokio::time::timeout(Duration::from_secs(1), core.frame()).await {
        panic!("after the reconnect the sibling sent {f:?}");
    }
}

/// Frames drawn while the program prints 40 lines over six seconds, once the open has settled.
async fn frames_while_printing(name: &str, observer: bool) -> usize {
    let (_rig, mut core, mut o) = watching_as(name, observer).await;
    tokio::time::sleep(Duration::from_millis(1_100)).await;
    settle().await;
    while o.screen.seen.try_recv().is_ok() {}
    let mut frames = 0;
    for i in 0..40 {
        core.send(5, wire::DATA, format!("\r\nline {i}.").as_bytes())
            .await;
        tokio::time::sleep(Duration::from_millis(50)).await;
        settle().await; // 150 ms a line in all
        while let Ok(seen) = o.screen.seen.try_recv() {
            if let Seen::Frame(f) = seen {
                o.screen.apply(&f);
                frames += 1;
            }
        }
    }
    // What came last is drawn too, though nothing follows it.
    o.screen.until_text("line 39.").await;
    frames
}

// Phone measurement, 30 December: five busy panes nobody looked at kept 1.6
// cores busy drawing. A hidden pane's picture only has to be there for a swipe.
#[tokio::test(start_paused = true)]
async fn a_busy_sibling_is_drawn_about_once_a_second() {
    let frames = frames_while_printing("term-sibling-pace", true).await;
    assert!((5..=7).contains(&frames), "{frames} frames in six seconds");
}

#[tokio::test(start_paused = true)]
async fn the_shown_pane_is_still_drawn_as_output_comes() {
    let frames = frames_while_printing("term-shown-pace", false).await;
    assert!(frames >= 35, "{frames} frames in six seconds");
}

// The first paint may come in pieces, and late on a slow link: a swipe right
// after opening the tab must not find half of it.
#[tokio::test(start_paused = true)]
async fn a_siblings_first_paint_is_drawn_at_once_even_late_and_in_pieces() {
    let mut rig = rig("term-sibling-first");
    rig.add_trusted(WS, WS_KEY);
    rig.hub.resume();
    let mut core = rig.core().await;
    core.connect("0.1.15", vec![sized("t3", 80, 24)]).await;
    rig.until_state(WS, connected).await;
    let mut o = open_as(&rig, false, true);
    core.attach(5, (80, 24)).await;
    core.get((80, 24)).await;
    o.screen
        .until_state(|s| s.phase == TermPhase::Watching)
        .await;
    tokio::time::sleep(Duration::from_millis(1_100)).await;
    core.send(5, wire::DATA, b"the first rows").await;
    o.screen.until_text("the first rows").await;
    let began = tokio::time::Instant::now();
    core.send(5, wire::DATA, b" and the rest").await;
    o.screen.until_text("and the rest").await;
    assert!(began.elapsed() < Duration::from_millis(200));
}

// Hiding the keyboard while typing: RESIZE on the attach, the VT follows,
// and the phone's own size event changes nothing.
#[tokio::test(start_paused = true)]
async fn the_phones_new_size_while_typing_resizes_without_reattaching() {
    let (_rig, mut core, mut o) = watching("term-phone-size").await;
    key(&o, 'y');
    core.frame().await;
    core.attach(6, PHONE).await;
    core.frame().await;
    o.cmds.send(Cmd::PhoneSize(53, 45)).unwrap();
    let f = core.frame().await;
    assert_eq!((f.channel, f.kind), (6, wire::RESIZE));
    assert_eq!(
        f.payload,
        [53u16.to_le_bytes(), 45u16.to_le_bytes()].concat()
    );
    let s = o.screen.until_state(|s| s.rows == 45).await;
    assert_eq!((s.phase, s.cols), (TermPhase::Typing, 53));
    core.event(1, "size", "t3", json!({"cols": 53, "rows": 45}))
        .await;
    key(&o, 'z');
    let f = core.frame().await;
    assert_eq!(
        (f.channel, f.payload.as_slice()),
        (6, b"z".as_slice()),
        "no reattach"
    );
}

// "Reading while the agent works": scrolled up, output does not move the
// view; Live returns to the bottom.
#[tokio::test(start_paused = true)]
async fn scrolling_back_holds_the_view_and_live_returns() {
    let (_rig, mut core, mut o) = watching("term-scroll").await;
    let lines: String = (0..60).map(|i| format!("\r\nline {i}")).collect();
    core.send(5, wire::DATA, lines.as_bytes()).await;
    o.screen.until_text("line 59").await;
    assert_eq!(o.screen.flags & 4, 4, "live");
    o.cmds.send(Cmd::Scroll(-10)).unwrap();
    while o.screen.flags & 4 != 0 {
        assert!(o.screen.pump().await);
    }
    let held = o.screen.text();
    assert!(!held.contains("line 59"), "{held}");
    core.send(5, wire::DATA, b"\r\nline 60").await;
    tokio::time::sleep(Duration::from_millis(100)).await;
    while let Ok(seen) = o.screen.seen.try_recv() {
        if let Seen::Frame(f) = seen {
            o.screen.apply(&f);
        }
    }
    assert_eq!(o.screen.text(), held, "the view stays put");
    o.cmds.send(Cmd::Live).unwrap();
    o.screen.until_text("line 60").await;
    assert_eq!(o.screen.flags & 4, 4);
}

// "Stopping an agent".
#[tokio::test(start_paused = true)]
async fn interrupt_reports_what_the_core_says() {
    let (_rig, mut core, mut o) = watching("term-interrupt").await;
    o.cmds.send(Cmd::Interrupt).unwrap();
    let req = core.request().await;
    assert_eq!(req["method"], "terminal.interrupt");
    assert_eq!(req["params"]["terminal"], "t3");
    core.reply_to(&req, json!({"outcome": "stopped", "key": "esc"}))
        .await;
    assert_eq!(o.screen.until_report().await, "Stopped");
}

#[tokio::test(start_paused = true)]
async fn an_unanswered_interrupt_is_outcome_unknown() {
    let (_rig, mut core, mut o) = watching("term-interrupt-timeout").await;
    o.cmds.send(Cmd::Interrupt).unwrap();
    let req = core.request().await;
    assert_eq!(req["method"], "terminal.interrupt");
    assert_eq!(o.screen.until_report().await, "Outcome unknown");
}

// "Back to the list": leaving detaches the active viewer.
#[tokio::test(start_paused = true)]
async fn leaving_the_terminal_detaches() {
    let (_rig, mut core, o) = watching("term-leave").await;
    key(&o, 'y');
    core.frame().await;
    core.attach(6, PHONE).await;
    core.frame().await;
    drop(o);
    let f = core.frame().await;
    assert_eq!((f.channel, f.kind), (6, wire::CLOSE));
}

// Release a pending attach while another pane stays shown on its own stream.
#[tokio::test(start_paused = true)]
async fn releasing_a_pending_observer_closes_its_late_stream_once() {
    let mut rig = rig("term-late-observer");
    rig.add_trusted(WS, WS_KEY);
    rig.hub.resume();
    let mut core = rig.core().await;
    core.connect("0.1.15", vec![sized("t3", 80, 24), sized("t4", 100, 30)])
        .await;
    rig.until_state(WS, connected).await;
    let shown = open_with(&rig, true);
    let params = core.attach(5, PHONE).await;
    assert_ne!(params["observe"], true);
    let (tx, _rx) = mpsc::unbounded_channel();
    let observer = term::spawn(
        &rig.hub,
        WS,
        "t4",
        (1, 1),
        term::Role::Sibling,
        Arc::new(Sink(tx)),
        Arc::default(),
        None,
    );
    let req = core.request().await;
    assert_eq!(req["method"], "terminal.attach");
    assert_eq!(req["params"]["terminal"], "t4");
    assert_eq!(req["params"]["observe"], true);
    assert!(req["params"].get("display").is_none());
    drop(observer);
    let terminal = json!({"address": "t4", "cols": 100, "rows": 30});
    core.reply_to(&req, json!({"channel": 7, "terminal": terminal}))
        .await;
    let mut closes = 0;
    while closes == 0 {
        let f = tokio::time::timeout(WAIT, core.frame()).await.unwrap();
        match (f.channel, f.kind) {
            (7, wire::CLOSE) => closes += 1,
            (0, wire::DATA) => {
                let read: Value = serde_json::from_slice(&f.payload).unwrap();
                assert_eq!(read["method"], "terminal.get");
                assert_eq!(read["params"]["terminal"], "t4");
                core.reply_to(&read, terminal.clone()).await;
            }
            _ => panic!("unexpected frame {f:?}"),
        }
    }
    key(&shown, 'y');
    loop {
        let f = tokio::time::timeout(WAIT, core.frame()).await.unwrap();
        match (f.channel, f.kind) {
            (5, wire::DATA) => {
                assert_eq!(f.payload, b"y");
                break;
            }
            (0, wire::DATA) => {
                let read: Value = serde_json::from_slice(&f.payload).unwrap();
                assert_eq!(read["method"], "terminal.get");
                assert_eq!(read["params"]["terminal"], "t4");
                core.reply_to(&read, terminal.clone()).await;
            }
            _ => panic!("unexpected frame {f:?}"),
        }
    }
}

// design.md "Reconnect": the open terminal reattaches into a fresh VT.
#[tokio::test(start_paused = true)]
async fn a_reconnect_reattaches_the_open_terminal() {
    let (mut rig, core, mut o) = watching("term-reconnect").await;
    core.exit(0, "");
    o.screen
        .until_state(|s| s.phase == TermPhase::Waiting)
        .await;
    let mut core = rig.core().await;
    core.connect("0.1.15", vec![sized("t3", 80, 24)]).await;
    let params = core.attach(5, (80, 24)).await;
    assert_eq!(params["observe"], true);
    core.get((80, 24)).await;
    core.send(5, wire::DATA, b"again").await;
    o.screen.until_text("again").await;
    o.screen
        .until_state(|s| s.phase == TermPhase::Watching)
        .await;
}

#[tokio::test(start_paused = true)]
async fn a_terminal_that_ends_says_so() {
    let (_rig, mut core, mut o) = watching("term-ended").await;
    core.send(5, wire::CLOSE, br#"{"reason":"exited"}"#).await;
    let s = o
        .screen
        .until_state(|s| matches!(s.phase, TermPhase::Ended { .. }))
        .await;
    assert_eq!(
        s.phase,
        TermPhase::Ended {
            reason: "The terminal closed".into()
        }
    );
}

#[tokio::test(start_paused = true)]
async fn suspending_the_hub_closes_the_connection_under_the_open_terminal() {
    let (rig, mut core, mut o) = watching("term-suspend").await;
    rig.hub.suspend();
    o.screen
        .until_state(|s| s.phase == TermPhase::Waiting)
        .await;
    assert!(
        core.closed_by_app(WAIT).await,
        "the view's client clone is closed too"
    );
}

// Codex review: a desk resize reported while the attach is in flight must
// not be lost; the phone ends up at the new size.
#[tokio::test(start_paused = true)]
async fn a_resize_during_the_attach_is_not_lost() {
    let mut rig = rig("term-attach-race");
    rig.add_trusted(WS, WS_KEY);
    rig.hub.resume();
    let mut core = rig.core().await;
    core.connect("0.1.15", vec![sized("t3", 80, 24)]).await;
    rig.until_state(WS, connected).await;
    let mut o = open(&rig);
    let req = core.request().await;
    assert_eq!(req["method"], "terminal.attach");
    // The desk resizes, then the (older) attach reply arrives.
    core.event(1, "size", "t3", json!({"cols": 120, "rows": 40}))
        .await;
    let t = json!({"address": "t3", "cols": 80, "rows": 24});
    core.reply_to(&req, json!({"channel": 5, "terminal": t}))
        .await;
    // Whatever else the phone asks (the observe check), it reattaches at 120x40.
    loop {
        let f = core.frame().await;
        if f.channel != 0 {
            continue;
        }
        let req: Value = serde_json::from_slice(&f.payload).unwrap();
        match req["method"].as_str() {
            Some("terminal.get") => {
                let t = json!({"address": "t3", "cols": 120, "rows": 40});
                core.reply_to(&req, t).await;
            }
            Some("terminal.attach") => {
                assert_eq!(req["params"]["observe"], true);
                let t = json!({"address": "t3", "cols": 120, "rows": 40});
                core.reply_to(&req, json!({"channel": 6, "terminal": t}))
                    .await;
                break;
            }
            other => panic!("unexpected {other:?}"),
        }
    }
    let s = o.screen.until_state(|s| s.cols == 120).await;
    assert_eq!((s.phase, s.rows), (TermPhase::Watching, 40));
}

// "Scrolling a full-screen agent": the program keeps its own history, so the
// flick goes to it as wheel events; while watching it first takes over at
// the phone's size, as the first key does.
#[tokio::test(start_paused = true)]
async fn scrolling_a_full_screen_program_sends_it_the_wheel_from_the_phone() {
    let (_rig, mut core, mut o) = watching("term-scroll-full").await;
    core.send(
        5,
        wire::DATA,
        b"\x1b[?1049h\x1b[?1000h\x1b[?1006hfull screen",
    )
    .await;
    o.screen.until_text("full screen").await;
    // Peek's scroll stays local even when the program handles mouse wheel
    // input. A local repaint arrives without ending the observe stream.
    o.cmds.send(Cmd::ScrollLocal(-2)).unwrap();
    assert!(o.screen.pump().await);
    assert!(o.screen.text().contains("full screen"));
    o.cmds.send(Cmd::Scroll(-2)).unwrap();
    let close = core.frame().await;
    assert_eq!((close.channel, close.kind), (5, wire::CLOSE));
    let params = core.attach(6, PHONE).await;
    assert_eq!(params["observe"], false);
    let wheel = core.frame().await;
    assert_eq!(
        (wheel.channel, wheel.kind, wheel.payload.as_slice()),
        (6, wire::DATA, b"\x1b[<64;1;1M\x1b[<64;1;1M".as_slice())
    );
    let s = o.screen.until_state(|s| s.phase == TermPhase::Typing).await;
    assert_eq!((s.cols, s.rows), PHONE);

    // The next flick goes straight to the program, with the modes of the new paint.
    core.send(
        6,
        wire::DATA,
        b"\x1b[?1049h\x1b[?1000h\x1b[?1006hphone paint",
    )
    .await;
    o.screen.until_text("phone paint").await;
    o.cmds.send(Cmd::Scroll(1)).unwrap();
    let wheel = core.frame().await;
    assert_eq!(
        (wheel.channel, wheel.payload.as_slice()),
        (6, b"\x1b[<65;1;1M".as_slice())
    );
}

// A tap on a program that takes mouse clicks, as on the desk: only while the
// phone types at its own size (the cell watched at desk size would move).
#[tokio::test(start_paused = true)]
async fn a_tap_clicks_a_mouse_program_only_while_typing() {
    let (_rig, mut core, mut o) = watching("term-click").await;
    core.send(
        5,
        wire::DATA,
        b"\x1b[?1049h\x1b[?1000h\x1b[?1006hfull screen",
    )
    .await;
    o.screen.until_text("full screen").await;
    o.cmds.send(Cmd::Click(3, 4)).unwrap();
    key(&o, 'y');
    let close = core.frame().await;
    assert_eq!(
        (close.channel, close.kind),
        (5, wire::CLOSE),
        "the click sent nothing"
    );
    core.attach(6, PHONE).await;
    let typed = core.frame().await;
    assert_eq!(
        (typed.channel, typed.payload.as_slice()),
        (6, b"y".as_slice())
    );
    o.screen.until_state(|s| s.phase == TermPhase::Typing).await;
    core.send(
        6,
        wire::DATA,
        b"\x1b[?1049h\x1b[?1000h\x1b[?1006hphone paint",
    )
    .await;
    o.screen.until_text("phone paint").await;
    o.cmds.send(Cmd::Click(3, 4)).unwrap();
    let click = core.frame().await;
    assert_eq!(
        (click.channel, click.payload.as_slice()),
        (6, b"\x1b[<0;4;5M\x1b[<0;4;5m".as_slice())
    );
}

// A tap while watching: the phone leads at its own size without a keystroke.
#[tokio::test(start_paused = true)]
async fn leading_takes_over_at_the_phones_size_without_typing() {
    let (_rig, mut core, mut o) = watching("term-lead").await;
    o.cmds.send(Cmd::Lead).unwrap();
    let close = core.frame().await;
    assert_eq!((close.channel, close.kind), (5, wire::CLOSE));
    let params = core.attach(6, PHONE).await;
    assert_eq!(params["observe"], false);
    let s = o.screen.until_state(|s| s.phase == TermPhase::Typing).await;
    assert_eq!((s.cols, s.rows), PHONE);
    // The next frame to the core is the next key, not anything the lead typed.
    key(&o, 'k');
    let typed = core.frame().await;
    assert_eq!(
        (typed.channel, typed.kind, typed.payload.as_slice()),
        (6, wire::DATA, b"k".as_slice())
    );
}

// The chat shows over the terminal: the phone steps back to watching and the
// desk has its size again; switching to the terminal leads once more.
#[tokio::test(start_paused = true)]
async fn stepping_back_watches_at_the_desks_size_and_leading_takes_over_again() {
    let mut rig = rig("term-step-back");
    rig.add_trusted(WS, WS_KEY);
    rig.hub.resume();
    let mut core = rig.core().await;
    core.connect("0.1.15", vec![sized("t3", 80, 24)]).await;
    rig.until_state(WS, connected).await;
    let mut o = open_with(&rig, true);
    core.attach(5, PHONE).await;
    o.screen.until_state(|s| s.phase == TermPhase::Typing).await;

    o.cmds.send(Cmd::Watch).unwrap();
    let close = core.frame().await;
    assert_eq!((close.channel, close.kind), (5, wire::CLOSE));
    let params = core.attach(6, (80, 24)).await;
    assert_eq!(params["observe"], true);
    let s = o
        .screen
        .until_state(|s| s.phase == TermPhase::Watching)
        .await;
    assert_eq!((s.cols, s.rows), (80, 24));

    o.cmds.send(Cmd::Lead).unwrap();
    let close = core.frame().await;
    assert_eq!((close.channel, close.kind), (6, wire::CLOSE));
    let params = core.attach(7, PHONE).await;
    assert_eq!(params["observe"], false);
    o.screen.until_state(|s| s.phase == TermPhase::Typing).await;
}

// Opening from the list at the phone's size (phone check round 2): the first
// attach is active at the phone's size; the desk's own input still takes the
// size back, and the phone then watches.
#[tokio::test(start_paused = true)]
async fn opening_at_the_phones_size_attaches_actively_and_the_desk_can_take_it_back() {
    let mut rig = rig("term-open-phone");
    rig.add_trusted(WS, WS_KEY);
    rig.hub.resume();
    let mut core = rig.core().await;
    core.connect("0.1.15", vec![sized("t3", 80, 24)]).await;
    rig.until_state(WS, connected).await;
    let mut o = open_with(&rig, true);
    let params = core.attach(5, PHONE).await;
    assert_eq!(params["observe"], false);
    assert_eq!(
        (params["cols"].clone(), params["rows"].clone()),
        (json!(53), json!(31))
    );
    let s = o.screen.until_state(|s| s.phase == TermPhase::Typing).await;
    assert_eq!((s.cols, s.rows), PHONE);
    core.send(5, wire::DATA, b"phone paint").await;
    o.screen.until_text("phone paint").await;

    // The desk types: its size comes back and the phone watches.
    core.event(1, "size", "t3", json!({"cols": 120, "rows": 40}))
        .await;
    let close = core.frame().await;
    assert_eq!((close.channel, close.kind), (5, wire::CLOSE));
    let params = core.attach(6, (120, 40)).await;
    assert_eq!(params["observe"], true);
    o.screen
        .until_state(|s| s.phase == TermPhase::Watching)
        .await;
}

// Spaces spec, "Input during the wait is never lost": with the hub running but
// the machine not connected, the open terminal is only a handle; compose text
// is not taken (the sheet keeps it), and it never turns up after a reconnect.
#[tokio::test(start_paused = true)]
async fn compose_text_is_not_taken_while_the_machine_is_not_connected() {
    let mut rig = rig("term-paste-offline");
    rig.add_trusted(WS, WS_KEY);
    rig.hub.resume();
    let mut o = open_with(&rig, true);
    assert_eq!(
        o.cmds.paste("run the tests".into()),
        PasteOutcome::NotAttached
    );
    o.screen
        .until_state(|s| s.phase == TermPhase::Waiting)
        .await;
    assert_eq!(
        o.cmds.paste("run the tests".into()),
        PasteOutcome::NotAttached
    );

    let mut core = rig.core().await;
    core.connect("0.1.15", vec![sized("t3", 80, 24)]).await;
    core.attach(5, PHONE).await;
    o.screen.until_state(|s| s.phase == TermPhase::Typing).await;
    assert_eq!(o.cmds.paste("git status".into()), PasteOutcome::Sent);
    assert_eq!(
        core.typed(5).await,
        b"git status",
        "only the text sent while attached arrives"
    );
}

// The same once the connection goes: the open terminal waits for the next one.
#[tokio::test(start_paused = true)]
async fn compose_text_is_not_taken_after_the_connection_is_lost() {
    let (_rig, core, mut o) = watching("term-paste-lost").await;
    core.exit(0, "");
    o.screen
        .until_state(|s| s.phase == TermPhase::Waiting)
        .await;
    assert_eq!(
        o.cmds.paste("run the tests".into()),
        PasteOutcome::NotAttached
    );
}

// A failed attach is tried again after a while; text sent meanwhile would be
// dropped, so it is not taken until the retry attaches.
#[tokio::test(start_paused = true)]
async fn compose_text_is_not_taken_while_a_failed_attach_waits_to_retry() {
    let mut rig = rig("term-paste-retry");
    rig.add_trusted(WS, WS_KEY);
    rig.hub.resume();
    let mut core = rig.core().await;
    core.connect("0.1.15", vec![sized("t3", 80, 24)]).await;
    rig.until_state(WS, connected).await;
    let mut o = open_with(&rig, true);
    let req = core.request().await;
    assert_eq!(req["method"], "terminal.attach", "{req}");
    core.refuse(&req, "busy", "not now").await;
    o.screen
        .until_state(|s| matches!(s.phase, TermPhase::Failed { .. }))
        .await;
    assert_eq!(
        o.cmds.paste("run the tests".into()),
        PasteOutcome::NotAttached
    );

    core.attach(6, PHONE).await;
    o.screen.until_state(|s| s.phase == TermPhase::Typing).await;
    assert_eq!(o.cmds.paste("git status".into()), PasteOutcome::Sent);
    assert_eq!(core.typed(6).await, b"git status");
}

// "Sending the compose text during the wait": opened by the send itself, the
// terminal takes the text while it attaches and delivers it once attached.
#[tokio::test(start_paused = true)]
async fn compose_text_sent_as_the_terminal_opens_arrives_once_attached() {
    let mut rig = rig("term-paste-opening");
    rig.add_trusted(WS, WS_KEY);
    rig.hub.resume();
    let mut core = rig.core().await;
    core.connect("0.1.15", vec![sized("t3", 80, 24)]).await;
    rig.until_state(WS, connected).await;
    let o = open_with(&rig, true);
    assert_eq!(o.cmds.paste("run the tests".into()), PasteOutcome::Sent);
    core.attach(5, PHONE).await;
    assert_eq!(core.typed(5).await, b"run the tests");
}

// Issue #22 through the handle: a line break without bracketed paste is refused.
#[tokio::test(start_paused = true)]
async fn the_handle_refuses_a_line_break_without_bracketed_paste() {
    let (_rig, _core, o) = watching("term-paste-refused").await;
    assert_eq!(
        o.cmds.paste("make clean\nrm -rf build".into()),
        PasteOutcome::Refused
    );
}

fn theme_fixture(name: &str) -> (u32, u32, Vec<u32>) {
    let tokens: Value =
        serde_json::from_str(include_str!("../../../../../design-tokens.json")).unwrap();
    let t = &tokens["colors"]["themes"][name];
    let rgb =
        |v: &Value| u32::from_str_radix(v.as_str().unwrap().trim_start_matches('#'), 16).unwrap();
    (
        rgb(&t["termFg"]),
        rgb(&t["bg"]),
        t["ansi"].as_array().unwrap().iter().map(rgb).collect(),
    )
}

fn change_theme(o: &Open, (fg, bg, ansi): (u32, u32, Vec<u32>)) {
    o.cmds
        .send(Cmd::Theme(crate::TerminalTheme { fg, bg, ansi }))
        .unwrap();
}

#[tokio::test(start_paused = true)]
async fn theme_at_open_and_after_reattach_is_in_the_first_frame() {
    let mut rig = rig("term-theme-open");
    rig.add_trusted(WS, WS_KEY);
    rig.hub.resume();
    let mut core = rig.core().await;
    core.connect("0.1.15", vec![sized("t3", 80, 24)]).await;
    rig.until_state(WS, connected).await;
    let mut o = open_themed(&rig, false, Some(theme_fixture("paper")));
    let params = core.attach(5, (80, 24)).await;
    assert!(params.get("display").is_none_or(Value::is_null));
    core.get((80, 24)).await;
    core.send(5, wire::DATA, b"paper").await;
    o.screen.until_text("paper").await;
    assert_eq!(o.screen.colors, (0x25272c, 0xffffff));
    core.event(1, "size", "t3", json!({"cols": 120, "rows": 40}))
        .await;
    let close = core.frame().await;
    assert_eq!((close.channel, close.kind), (5, wire::CLOSE));
    let params = core.attach(7, (120, 40)).await;
    assert!(params.get("display").is_none_or(Value::is_null));
    core.get((120, 40)).await;
    core.send(7, wire::DATA, b"fresh").await;
    o.screen.until_text("fresh").await;
    assert_eq!(o.screen.colors, (0x25272c, 0xffffff));
}

#[tokio::test(start_paused = true)]
async fn theme_change_redraws_locally_at_the_same_offset_without_link_traffic() {
    let (rig, mut core, mut o) = watching("term-theme-change").await;
    let mut history = b"line\r\n".repeat(80);
    history.extend_from_slice(b"history-ready");
    core.send(5, wire::DATA, &history).await;
    o.screen.until_text("history-ready").await;
    o.cmds.send(Cmd::Scroll(-40)).unwrap();
    while o.screen.flags & crate::vt::FLAG_LIVE != 0 {
        assert!(o.screen.pump().await);
    }
    let offset = o.screen.offset;
    let changed = tokio::time::Instant::now();
    change_theme(&o, theme_fixture("paper"));
    while o.screen.colors != (0x25272c, 0xffffff) {
        assert!(o.screen.pump().await, "theme never reached a frame");
    }
    assert!(changed.elapsed() <= Duration::from_secs(1));
    assert_eq!(o.screen.offset, offset);
    assert_ne!(o.screen.flags & crate::vt::FLAG_FULL, 0);
    let marker = tokio::spawn({
        let hub = rig.hub.clone();
        async move {
            let conn = hub.connection(WS).borrow().clone().unwrap();
            conn.client.call("test.marker", json!({})).await
        }
    });
    let f = core.frame().await;
    assert_eq!(
        (f.channel, f.kind),
        (0, wire::DATA),
        "theme wrote to the link"
    );
    let req: Value = serde_json::from_slice(&f.payload).unwrap();
    assert_eq!(req["method"], "test.marker", "theme wrote to the link");
    core.reply_to(&req, json!({})).await;
    marker.await.unwrap().unwrap();
}

/// Holds the transport after the core receives a terminal DATA frame.
struct GatedWriter {
    inner: WriteHalf<DuplexStream>,
    reject_data: Arc<std::sync::atomic::AtomicBool>,
    arrivals: mpsc::UnboundedSender<oneshot::Sender<std::io::Result<()>>>,
    release: Option<oneshot::Receiver<std::io::Result<()>>>,
}

impl tokio::io::AsyncWrite for GatedWriter {
    fn poll_write(
        mut self: Pin<&mut Self>,
        cx: &mut std::task::Context<'_>,
        bytes: &[u8],
    ) -> std::task::Poll<std::io::Result<usize>> {
        let data = bytes[4] == wire::DATA && bytes[..4] != [0; 4];
        if data && self.reject_data.load(std::sync::atomic::Ordering::Acquire) {
            return std::task::Poll::Ready(Err(std::io::Error::other("write failed")));
        }
        let written = std::task::ready!(Pin::new(&mut self.inner).poll_write(cx, bytes))?;
        assert_eq!(written, bytes.len(), "fixture writes whole small frames");
        if data {
            let (tx, rx) = oneshot::channel();
            if self.arrivals.send(tx).is_ok() {
                self.release = Some(rx);
            }
        }
        std::task::Poll::Ready(Ok(written))
    }

    fn poll_flush(
        mut self: Pin<&mut Self>,
        cx: &mut std::task::Context<'_>,
    ) -> std::task::Poll<std::io::Result<()>> {
        if let Some(release) = &mut self.release {
            let result = std::task::ready!(Pin::new(release).poll(cx));
            self.release = None;
            if let Ok(result) = result {
                result?;
            }
        }
        std::task::Poll::Ready(Ok(()))
    }

    fn poll_shutdown(
        mut self: Pin<&mut Self>,
        cx: &mut std::task::Context<'_>,
    ) -> std::task::Poll<std::io::Result<()>> {
        Pin::new(&mut self.inner).poll_shutdown(cx)
    }
}

type Confirmations = mpsc::UnboundedReceiver<oneshot::Sender<std::io::Result<()>>>;

fn gated_connection(rig: &Rig, epoch: u64) -> (Core, Confirmations) {
    gated_connection_with_rejection(rig, epoch, Arc::default())
}

fn gated_connection_with_rejection(
    rig: &Rig,
    epoch: u64,
    reject_data: Arc<std::sync::atomic::AtomicBool>,
) -> (Core, Confirmations) {
    let (app, core) = tokio::io::duplex(8192);
    let (app_r, app_w) = tokio::io::split(app);
    let (r, w) = tokio::io::split(core);
    let (arrivals, confirmations) = mpsc::unbounded_channel();
    let client = herdr_proto::rpc::Client::start(
        app_r,
        GatedWriter {
            inner: app_w,
            reject_data,
            arrivals,
            release: None,
        },
    );
    rig.hub.publish_conn(
        WS,
        Conn {
            epoch,
            serial: next_serial(),
            client,
            sizes: tokio::sync::watch::channel(Arc::default()).1,
            git: Default::default(),
        },
    );
    (
        Core {
            host: WS.into(),
            r,
            w,
            exit: None,
            serve_start: false,
        },
        confirmations,
    )
}

/// russh's `ChannelTx` with its session queue full (review 139): a frame is
/// parked before there is room and goes out on the next poll whatever that
/// poll is given. `full` holds every write; `full_at_enter` lets frames
/// through until one carrying an Enter, which fills the queue; `room` wakes
/// the writer.
#[derive(Default)]
struct QueueState {
    full: bool,
    full_at_enter: bool,
    waker: Option<std::task::Waker>,
}

#[derive(Clone, Default)]
struct SendQueue(Arc<Mutex<QueueState>>);

impl SendQueue {
    fn full_at_enter(&self) {
        self.0.lock().unwrap().full_at_enter = true;
    }
    fn room(&self) {
        let waker = {
            let mut q = self.0.lock().unwrap();
            q.full = false;
            q.full_at_enter = false;
            q.waker.take()
        };
        if let Some(w) = waker {
            w.wake();
        }
    }
}

struct ParkingWriter {
    inner: WriteHalf<DuplexStream>,
    queue: SendQueue,
    parked: Option<Vec<u8>>,
}

impl tokio::io::AsyncWrite for ParkingWriter {
    fn poll_write(
        mut self: Pin<&mut Self>,
        cx: &mut std::task::Context<'_>,
        bytes: &[u8],
    ) -> std::task::Poll<std::io::Result<usize>> {
        let this = &mut *self;
        let parked = this.parked.get_or_insert_with(|| bytes.to_vec()).clone();
        {
            let mut q = this.queue.0.lock().unwrap();
            let enter = parked.len() == wire::HEADER + 1
                && parked[4] == wire::DATA
                && parked.ends_with(b"\r");
            if q.full_at_enter && enter {
                q.full = true;
            }
            if q.full {
                q.waker = Some(cx.waker().clone());
                return std::task::Poll::Pending;
            }
        }
        let n = std::task::ready!(Pin::new(&mut this.inner).poll_write(cx, &parked))?;
        assert_eq!(n, parked.len(), "fixture writes whole small frames");
        this.parked = None;
        std::task::Poll::Ready(Ok(n))
    }

    fn poll_flush(
        mut self: Pin<&mut Self>,
        cx: &mut std::task::Context<'_>,
    ) -> std::task::Poll<std::io::Result<()>> {
        Pin::new(&mut self.inner).poll_flush(cx)
    }

    fn poll_shutdown(
        mut self: Pin<&mut Self>,
        cx: &mut std::task::Context<'_>,
    ) -> std::task::Poll<std::io::Result<()>> {
        Pin::new(&mut self.inner).poll_shutdown(cx)
    }
}

fn parking_connection(rig: &Rig, epoch: u64) -> (Core, SendQueue) {
    let (app, core) = tokio::io::duplex(1 << 20);
    let (app_r, app_w) = tokio::io::split(app);
    let (r, w) = tokio::io::split(core);
    let queue = SendQueue::default();
    let client = herdr_proto::rpc::Client::start(
        app_r,
        ParkingWriter {
            inner: app_w,
            queue: queue.clone(),
            parked: None,
        },
    );
    rig.hub.publish_conn(
        WS,
        Conn {
            epoch,
            serial: next_serial(),
            client,
            sizes: tokio::sync::watch::channel(Arc::default()).1,
            git: Default::default(),
        },
    );
    (
        Core {
            host: WS.into(),
            r,
            w,
            exit: None,
            serve_start: false,
        },
        queue,
    )
}

/// `step` finishes within 30 s of test time, or the test says which step hung.
async fn within<T>(step: &str, fut: impl std::future::Future<Output = T>) -> T {
    tokio::time::timeout(Duration::from_secs(30), fut)
        .await
        .unwrap_or_else(|_| panic!("{step}: still waiting after 30 s"))
}

/// The terminal task got past a write: it left Typing (the link ended) or
/// finished (its view closed). False when it stayed silent for 5 s.
async fn released(screen: &mut Screen) -> bool {
    loop {
        if screen.states[screen.consumed..]
            .iter()
            .any(|s| s.phase != TermPhase::Typing)
        {
            return true;
        }
        match tokio::time::timeout(Duration::from_secs(5), screen.seen.recv()).await {
            Ok(Some(Seen::Frame(f))) => screen.apply(&f),
            Ok(Some(Seen::State(s))) => screen.states.push(s),
            Ok(Some(Seen::Interrupted(r))) => screen.reports.push(r),
            Ok(None) => return true,
            Err(_) => return false,
        }
    }
}

/// Every frame the phone sends until it closes the link or goes quiet.
async fn frames_until_quiet(core: &mut Core) -> (Vec<wire::Frame>, bool) {
    let mut seen = vec![];
    loop {
        match tokio::time::timeout(Duration::from_secs(5), wire::read_frame(&mut core.r)).await {
            Ok(Ok(Some(f))) => seen.push(f),
            Ok(_) => return (seen, true),
            Err(_) => return (seen, false),
        }
    }
}

async fn typing_plain(rig: &Rig, core: &mut Core, channel: u32) -> (crate::TerminalView, Screen) {
    let Open { cmds, mut screen } = open_with(rig, true);
    core.attach(channel, PHONE).await;
    screen.until_state(|s| s.phase == TermPhase::Typing).await;
    (
        crate::TerminalView {
            term: Mutex::new(Some(cmds)),
            keys: Mutex::default(),
            pending: Default::default(),
        },
        screen,
    )
}

async fn plain_bytes(
    core: &mut Core,
    confirmations: &mut mpsc::UnboundedReceiver<oneshot::Sender<std::io::Result<()>>>,
    channel: u32,
    expected: &str,
) {
    for ch in expected.chars() {
        assert_eq!(core.typed(channel).await, ch.to_string().as_bytes());
        confirmations.recv().await.unwrap().send(Ok(())).unwrap();
    }
}

#[tokio::test(start_paused = true)]
async fn plain_keys_deliver_once_in_order_and_clear_modifiers() {
    let rig = rig("plain-keys");
    let (mut core, mut confirmations) = gated_connection(&rig, 1);
    let (view, _screen) = typing_plain(&rig, &mut core, 5).await;
    view.tap(crate::RowKeyTap::Ctrl);
    view.tap(crate::RowKeyTap::Alt);
    assert_eq!(
        view.type_plain("/clear".into(), true),
        crate::Armed::default()
    );
    view.type_plain("git status".into(), false);
    view.type_plain("🦀".repeat(200), false);
    plain_bytes(&mut core, &mut confirmations, 5, "/clear\rgit status").await;
    plain_bytes(&mut core, &mut confirmations, 5, &"🦀".repeat(200)).await;
}

#[tokio::test(start_paused = true)]
async fn plain_keys_reject_empty_overlong_and_every_forbidden_code_point() {
    let rig = rig("plain-validation");
    let (mut core, mut confirmations) = gated_connection(&rig, 1);
    let (view, _screen) = typing_plain(&rig, &mut core, 5).await;
    for text in ["", "R", "rr", "9", "é"] {
        view.tap(crate::RowKeyTap::CtrlChar { text: text.into() });
    }
    view.type_plain(String::new(), true);
    view.type_plain("🦀".repeat(201), true);
    for point in (0..=0x1f).chain(0x7f..=0x9f).chain([0x2028, 0x2029]) {
        view.type_plain(format!("a{}b", char::from_u32(point).unwrap()), true);
    }
    view.type_plain("ok".into(), false);
    plain_bytes(&mut core, &mut confirmations, 5, "ok").await;
    assert!(confirmations.try_recv().is_err());
}

#[tokio::test(start_paused = true)]
async fn plain_keys_expire_after_prefix_and_before_dequeue() {
    let rig = rig("plain-expiry");
    let (mut core, mut confirmations) = gated_connection(&rig, 1);
    let (view, _screen) = typing_plain(&rig, &mut core, 5).await;
    view.type_plain("prefix".into(), true);
    assert_eq!(core.typed(5).await, b"p");
    let release = confirmations.recv().await.unwrap();
    view.type_plain("queued".into(), true);
    tokio::time::advance(Duration::from_secs(1)).await;
    let _ = release.send(Ok(()));
    view.type_plain("fresh".into(), false);
    plain_bytes(&mut core, &mut confirmations, 5, "fresh").await;
}

#[tokio::test(start_paused = true)]
async fn plain_keys_drop_final_enter_on_close_or_switch() {
    let rig = rig("plain-switch");
    let (mut core, mut confirmations) = gated_connection(&rig, 1);
    let (old, _screen) = typing_plain(&rig, &mut core, 5).await;
    old.type_plain("x".into(), true);
    assert_eq!(core.typed(5).await, b"x");
    let release = confirmations.recv().await.unwrap();
    old.type_plain("queued".into(), true);
    old.close();
    release.send(Ok(())).unwrap();
    let frame = core.frame().await;
    assert_eq!((frame.channel, frame.kind), (5, wire::CLOSE));

    let Open { cmds, mut screen } = open_at(&rig, "t4", true, None);
    assert_eq!(core.attach(6, PHONE).await["terminal"], "t4");
    screen.until_state(|s| s.phase == TermPhase::Typing).await;
    let new = crate::TerminalView {
        term: Mutex::new(Some(cmds)),
        keys: Mutex::default(),
        pending: Default::default(),
    };
    old.type_plain("closed".into(), true);
    new.type_plain("fresh".into(), false);
    plain_bytes(&mut core, &mut confirmations, 6, "fresh").await;
}

#[tokio::test(start_paused = true)]
async fn plain_keys_drop_pending_work_after_disconnect_or_failed_and_uncertain_writes() {
    for case in ["loss", "failed", "uncertain"] {
        let rig = rig(&format!("plain-{case}"));
        let reject = Arc::<std::sync::atomic::AtomicBool>::default();
        let (mut core, mut confirmations) =
            gated_connection_with_rejection(&rig, 1, reject.clone());
        let (view, mut screen) = typing_plain(&rig, &mut core, 5).await;
        view.type_plain("xy".into(), true);
        assert_eq!(core.typed(5).await, b"x");
        let release = confirmations.recv().await.unwrap();
        view.type_plain("queued".into(), true);
        match case {
            "uncertain" => release
                .send(Err(std::io::Error::other("flush failed")))
                .unwrap(),
            "failed" => {
                reject.store(true, std::sync::atomic::Ordering::Release);
                release.send(Ok(())).unwrap();
            }
            _ => {
                rig.hub
                    .connection(WS)
                    .borrow()
                    .as_ref()
                    .unwrap()
                    .client
                    .close();
                let _ = release.send(Ok(()));
            }
        }
        assert!(wire::read_frame(&mut core.r).await.unwrap().is_none());
        let (mut replacement, mut confirmations) = gated_connection(&rig, 2);
        replacement.attach(6, PHONE).await;
        screen.until_state(|s| s.phase == TermPhase::Typing).await;
        view.type_plain("fresh".into(), false);
        plain_bytes(&mut replacement, &mut confirmations, 6, "fresh").await;
    }
}

#[tokio::test(start_paused = true)]
async fn plain_keys_drop_while_offline_or_between_attaches() {
    let rig = rig("plain-takeover");
    let Open { cmds, mut screen } = open(&rig);
    let view = crate::TerminalView {
        term: Mutex::new(Some(cmds)),
        keys: Mutex::default(),
        pending: Default::default(),
    };
    view.type_plain("offline".into(), true);
    let (mut core, mut confirmations) = gated_connection(&rig, 1);
    core.attach(5, (80, 24)).await;
    screen.until_state(|s| s.phase == TermPhase::Watching).await;
    view.type_plain("watching".into(), true);
    view.term().as_ref().unwrap().send(Cmd::Lead).unwrap();
    let close = core.frame().await;
    assert_eq!((close.channel, close.kind), (5, wire::CLOSE));
    view.type_plain("during".into(), true);
    core.attach(6, PHONE).await;
    screen.until_state(|s| s.phase == TermPhase::Typing).await;
    view.type_plain("prefix".into(), true);
    assert_eq!(core.typed(6).await, b"p");
    let release = confirmations.recv().await.unwrap();
    view.type_plain("old attach".into(), true);
    view.term().as_ref().unwrap().send(Cmd::Watch).unwrap();
    let _ = release.send(Ok(()));
    let close = core.frame().await;
    assert_eq!((close.channel, close.kind), (6, wire::CLOSE));
    core.attach(7, (80, 24)).await;
    screen.until_state(|s| s.phase == TermPhase::Watching).await;
    view.term().as_ref().unwrap().send(Cmd::Lead).unwrap();
    let close = core.frame().await;
    assert_eq!((close.channel, close.kind), (7, wire::CLOSE));
    core.attach(8, PHONE).await;
    screen.until_state(|s| s.phase == TermPhase::Typing).await;
    view.type_plain("fresh".into(), false);
    plain_bytes(&mut core, &mut confirmations, 8, "fresh").await;
}

#[tokio::test(start_paused = true)]
async fn arrows_repeat_is_bounded_and_cancelled_before_handoff() {
    for modifier in [crate::RowKeyTap::Ctrl, crate::RowKeyTap::Alt] {
        let rig = rig("bounded-arrows");
        let (mut core, mut confirmations) = gated_connection(&rig, 1);
        let (view, _screen) = typing_plain(&rig, &mut core, 5).await;
        let drag = view.begin_arrows().unwrap();
        let wanted = if modifier == crate::RowKeyTap::Ctrl {
            b"\x1b[1;5B"
        } else {
            b"\x1b[1;3B"
        };
        view.tap(modifier);
        assert_eq!(
            view.arrow(drag, crate::ArrowDirection::Down, false),
            Some(crate::Armed::default())
        );
        assert_eq!(core.typed(5).await, wanted);
        let step = confirmations.recv().await.unwrap();

        for _ in 0..10 {
            assert!(
                view.arrow(drag, crate::ArrowDirection::Down, true)
                    .is_some()
            );
        }
        step.send(Ok(())).unwrap();
        assert_eq!(core.typed(5).await, b"\x1b[B");
        let first = confirmations.recv().await.unwrap();
        for _ in 0..10 {
            view.arrow(drag, crate::ArrowDirection::Down, true);
        }
        view.type_plain("marker".into(), false);
        first.send(Ok(())).unwrap();
        plain_bytes(&mut core, &mut confirmations, 5, "marker").await;

        view.arrow(drag, crate::ArrowDirection::Down, false);
        assert_eq!(core.typed(5).await, b"\x1b[B");
        let step = confirmations.recv().await.unwrap();
        view.arrow(drag, crate::ArrowDirection::Down, true);
        view.cancel_arrow_repeat(drag);
        view.arrow(drag, crate::ArrowDirection::Up, true); // the old slot is still held
        view.end_arrows(drag);
        assert!(
            view.arrow(drag, crate::ArrowDirection::Down, true)
                .is_none()
        );
        view.type_plain("ok".into(), false);
        step.send(Ok(())).unwrap();
        plain_bytes(&mut core, &mut confirmations, 5, "ok").await;
    }
}

// Review 139 (high and medium): a key parked by a full transport and then
// cancelled (its tap expired, the view closed) must never reach the core, and
// the terminal must not stay waiting on the write while output keeps coming.
// Review 145: the parked key is the final Enter after a delivered character,
// and after expiry the phone reconnects and types without the stale Enter.
// The fixture's sizes channel is closed from the start: the reconnected
// terminal must still go idle (it spun on the closed channel, so test time
// stood still and the final drain never ended).
#[tokio::test(start_paused = true)]
async fn a_parked_key_cancelled_by_expiry_or_close_never_goes_out_and_frees_the_terminal() {
    for case in ["expiry", "close"] {
        let rig = rig(&format!("parked-{case}"));
        let (mut core, queue) = parking_connection(&rig, 1);
        let (view, mut screen) = typing_plain(&rig, &mut core, 5).await;
        queue.full_at_enter();
        view.type_plain("x".into(), true);
        assert_eq!(
            within("x", core.typed(5)).await,
            b"x",
            "{case}: the character goes out"
        );
        tokio::time::sleep(Duration::from_millis(100)).await;
        core.send(5, wire::DATA, b"output keeps coming").await;
        match case {
            "expiry" => tokio::time::advance(Duration::from_secs(2)).await,
            _ => view.close(),
        }
        assert!(
            within("released", released(&mut screen)).await,
            "{case}: the terminal still waits on the parked Enter; saw {:?}",
            screen.states
        );
        queue.room();
        let (frames, closed) = within("drain", frames_until_quiet(&mut core)).await;
        assert!(
            !frames
                .iter()
                .any(|f| f.channel == 5 && f.kind == wire::DATA),
            "{case}: the cancelled Enter reached the core: {frames:?}"
        );
        assert!(
            closed,
            "{case}: an offered key that was cancelled ends the link"
        );
        if case == "expiry" {
            let (mut replacement, _queue) = parking_connection(&rig, 2);
            within("reattach", replacement.attach(6, PHONE)).await;
            within(
                "typing again",
                screen.until_state(|s| s.phase == TermPhase::Typing),
            )
            .await;
            view.type_plain("ok".into(), false);
            assert_eq!(within("o", replacement.typed(6)).await, b"o");
            assert_eq!(within("k", replacement.typed(6)).await, b"k");
            let (frames, _) = within("drain again", frames_until_quiet(&mut replacement)).await;
            assert!(
                !frames
                    .iter()
                    .any(|f| f.kind == wire::DATA && f.payload.contains(&b'\r')),
                "the stale Enter turned up after the reconnect: {frames:?}"
            );
        }
    }
}
