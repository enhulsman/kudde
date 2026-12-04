//! When the watcher alerts (alerts spec, "The watcher follows the shared
//! attention model" and "Alerts are neither lost nor repeated across restarts").
//!
//! Pure: fed the core's terminal list and the clock, it returns what to push.
//! Attention comes from `herdr_proto::attention`, as on the phone; the watcher
//! never looks at a terminal, so a finish stays unseen until the agent works
//! again. An alert is keyed by its state, turn and foreground process. The
//! turn counter rises each time an agent leaves `working`, and the record
//! of handled alerts survives a restart.

use std::collections::BTreeMap;

use herdr_proto::attention::{Attention, Tracker};
use herdr_proto::mute::{self, Mute};
use serde_json::{Map, Value, json};

/// The tracker's name for the one machine a watcher sees.
const HERE: &str = "here";

/// What an alert reports.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Word {
    Blocked,
    Error,
    Done,
}

impl Word {
    pub fn as_str(self) -> &'static str {
        match self {
            Word::Blocked => "blocked",
            Word::Error => "error",
            Word::Done => "done",
        }
    }

    fn parse(s: &str) -> Option<Word> {
        match s {
            "blocked" => Some(Word::Blocked),
            "error" => Some(Word::Error),
            "done" => Some(Word::Done),
            _ => None,
        }
    }

    fn needs_you(self) -> bool {
        matches!(self, Word::Blocked | Word::Error)
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Action {
    Alert {
        terminal: String,
        name: String,
        /// The desk's "space / tab" (spec agent-names), when it is placed.
        place: Option<String>,
        state: Word,
        /// The program's request kind ("permission", "question"), blocked only.
        kind: Option<String>,
    },
    /// An alerted terminal left needs-you: the phone removes its notification.
    Cleared { terminal: String },
}

pub use herdr_proto::layout::Layout;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
struct AlertKey {
    word: Word,
    turn: u64,
    process: Option<Mute>,
}

impl AlertKey {
    fn same_process(self, process: Option<Mute>) -> bool {
        // Old records have no process identity. Keep their deduplication
        // until there is an observed identity for the same alert.
        self.process
            .zip(process)
            .is_none_or(|(a, b)| a.pid == b.pid && a.start.zip(b.start).is_none_or(|(a, b)| a == b))
    }

    fn matches(self, other: Self) -> bool {
        self.word == other.word && self.turn == other.turn && self.same_process(other.process)
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
struct Alerted {
    key: AlertKey,
    cleared: bool,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
struct Pending {
    key: AlertKey,
    due_ms: u64,
}

struct Current {
    word: Option<Word>,
    turn: u64,
    process: Option<Mute>,
    muted: bool,
}

impl Current {
    fn key(&self) -> Option<AlertKey> {
        Some(AlertKey {
            word: self.word?,
            turn: self.turn,
            process: self.process,
        })
    }
}

pub struct Rules {
    grace_ms: u64,
    tracker: Tracker,
    layout: Layout,
    terminals: Vec<Value>,
    record: BTreeMap<String, Alerted>,
    record_changed: bool,
    pending: BTreeMap<String, Pending>,
    /// A process's start time, for the `kudde.mute` label (mute-session D2).
    start_of: fn(i64) -> Option<u64>,
}

impl Rules {
    /// `record` is what [`Rules::record`] saved before a restart (or null).
    pub fn new(grace_ms: u64, record: &Value) -> Rules {
        let record = record["terminals"]
            .as_object()
            .into_iter()
            .flatten()
            .filter_map(|(address, e)| {
                let alerted = Alerted {
                    key: AlertKey {
                        word: Word::parse(e["state"].as_str()?)?,
                        turn: e["turn"].as_u64()?,
                        process: e["process"].as_str().and_then(mute::parse),
                    },
                    cleared: e["cleared"] == true,
                };
                Some((address.clone(), alerted))
            })
            .collect();
        Rules {
            grace_ms,
            tracker: Tracker::default(),
            layout: Layout::Unreadable(herdr_proto::layout::NO_DOCUMENT.into()),
            terminals: Vec::new(),
            record,
            record_changed: false,
            pending: BTreeMap::new(),
            start_of: herdr_proto::mute::proc_start,
        }
    }

    /// How a process's start time is read (`/proc` on the desk; a table in tests).
    pub fn set_proc_start(&mut self, start_of: fn(i64) -> Option<u64>) {
        self.start_of = start_of;
    }

    pub fn set_layout(&mut self, layout: Layout) {
        self.layout = layout;
    }

    /// The layout's pane names by terminal address: an alert names an agent
    /// by its pane after its own name (agent-names spec).
    pub fn set_pane_titles(&mut self, titles: std::collections::HashMap<String, String>) {
        self.tracker.set_pane_titles(HERE, titles);
    }

    /// The core's full terminal list (from `EventLines`), after a snapshot,
    /// an event or a `missed`. Clears go out at once; alerts wait for [`Rules::due`].
    pub fn observe(&mut self, terminals: &[Value], now_ms: u64) -> Vec<Action> {
        self.tracker.observe(HERE, terminals, now_ms);
        self.terminals = terminals.to_vec();
        let now = self.current();
        let mut actions = Vec::new();

        // Alerted terminals that left needs-you, or went away. A muted one's
        // alert counts as cleared without a push (mute-session D2).
        self.record.retain(|address, a| {
            let here = now.get(address);
            let same = here.is_some_and(|t| a.key.same_process(t.process));
            let still = same && here.and_then(|t| t.word).is_some_and(Word::needs_you);
            let muted = here.is_some_and(|t| t.muted);
            if a.key.word.needs_you() && !a.cleared && (!still || muted) {
                a.cleared = true;
                self.record_changed = true;
                if !muted {
                    actions.push(Action::Cleared {
                        terminal: address.clone(),
                    });
                }
            }
            self.record_changed |= !same;
            same
        });

        // A state not alerted yet starts its delay; one that moved on cancels it.
        self.pending.retain(|address, p| {
            now.get(address)
                .and_then(Current::key)
                .is_some_and(|key| p.key.matches(key))
        });
        for (address, current) in &now {
            let Some(key) = current.key() else { continue };
            if let Some(a) = self.record.get_mut(address).filter(|a| a.key.matches(key)) {
                if let Some(process) = key.process
                    && a.key
                        .process
                        .is_none_or(|old| old.start.is_none() && process.start.is_some())
                {
                    a.key.process = Some(process);
                    self.record_changed = true;
                }
                continue;
            }
            if current.muted {
                self.pending.remove(address);
                self.record
                    .insert(address.clone(), Alerted { key, cleared: true });
                self.record_changed = true;
            } else {
                self.pending.entry(address.clone()).or_insert(Pending {
                    key,
                    due_ms: now_ms + self.grace_ms,
                });
            }
        }
        actions
    }

    /// Alerts whose grace delay has passed with the state unchanged.
    pub fn due(&mut self, now_ms: u64) -> Vec<Action> {
        let ready: Vec<(String, Pending)> = self
            .pending
            .iter()
            .filter(|(_, p)| p.due_ms <= now_ms)
            .map(|(a, p)| (a.clone(), *p))
            .collect();
        let rows = self.names();
        let mut actions = Vec::new();
        for (address, p) in ready {
            self.pending.remove(&address);
            if !self.placed(&address) {
                continue;
            }
            let Some((name, place)) = rows.get(&address) else {
                continue;
            };
            let muted = self.muted(&address);
            self.record.insert(
                address.clone(),
                Alerted {
                    key: p.key,
                    cleared: muted,
                },
            );
            self.record_changed = true;
            if muted {
                continue;
            }
            let kind = self.kind(&address, p.key.word);
            actions.push(Action::Alert {
                terminal: address,
                name: name.clone(),
                place: place.clone(),
                state: p.key.word,
                kind,
            });
        }
        actions
    }

    /// The needs-you alerts sent and not cleared, as they would go out now: for
    /// a phone that registers while they are open (it missed them).
    pub fn open_alerts(&self) -> Vec<Action> {
        let rows = self.names();
        self.record
            .iter()
            .filter(|(address, a)| a.key.word.needs_you() && !a.cleared && !self.muted(address))
            .filter_map(|(address, a)| {
                let (name, place) = rows.get(address)?;
                Some(Action::Alert {
                    terminal: address.clone(),
                    name: name.clone(),
                    place: place.clone(),
                    state: a.key.word,
                    kind: self.kind(address, a.key.word),
                })
            })
            .collect()
    }

    /// Each agent row's name and desk place, by address.
    fn names(&self) -> BTreeMap<String, (String, Option<String>)> {
        self.tracker
            .rows()
            .into_iter()
            .map(|r| (r.address, (r.name, r.place)))
            .collect()
    }

    fn kind(&self, address: &str, word: Word) -> Option<String> {
        (word == Word::Blocked)
            .then(|| self.terminal(address))
            .flatten()
            .and_then(|t| t.pointer("/status/kind"))
            .and_then(Value::as_str)
            .filter(|k| !k.is_empty())
            .map(str::to_owned)
    }

    /// When [`Rules::due`] next has something to say.
    pub fn next_due(&self) -> Option<u64> {
        self.pending.values().map(|p| p.due_ms).min()
    }

    pub(crate) fn record_changed(&self) -> bool {
        self.record_changed
    }

    pub(crate) fn record_saved(&mut self) {
        self.record_changed = false;
    }

    /// What to persist: state, turn, cleared and, when known, the process.
    pub fn record(&self) -> Value {
        let terminals: Map<String, Value> = self
            .record
            .iter()
            .map(|(address, a)| {
                let mut entry =
                    json!({"state": a.key.word.as_str(), "turn": a.key.turn, "cleared": a.cleared});
                if let Some(process) = a.key.process {
                    entry["process"] = json!(mute::value(process.pid, process.start));
                }
                (address.clone(), entry)
            })
            .collect();
        json!({ "terminals": terminals })
    }

    /// Every agent the tracker lists: what it would alert as, and its turn.
    fn current(&self) -> BTreeMap<String, Current> {
        self.tracker
            .rows()
            .into_iter()
            .map(|r| {
                let word = match r.attention {
                    Attention::NeedsYou => Some(Word::Blocked),
                    Attention::Error => Some(Word::Error),
                    Attention::Done => Some(Word::Done),
                    Attention::Working | Attention::Idle => None,
                };
                let terminal = self.terminal(&r.address);
                let turn = terminal.and_then(|t| t["turn"].as_u64()).unwrap_or(0);
                let process = terminal.and_then(mute::foreground_pid).map(|pid| Mute {
                    pid,
                    start: (self.start_of)(pid),
                });
                let muted =
                    terminal.is_some_and(|t| mute::matches(t, |_| process.and_then(|p| p.start)));
                (
                    r.address,
                    Current {
                        word,
                        turn,
                        process,
                        muted,
                    },
                )
            })
            .collect()
    }

    fn terminal(&self, address: &str) -> Option<&Value> {
        self.terminals.iter().find(|t| t["address"] == address)
    }

    /// Its `kudde.mute` label names the process in front (mute-session D1, D2).
    fn muted(&self, address: &str) -> bool {
        self.terminal(address)
            .is_some_and(|t| herdr_proto::mute::matches(t, self.start_of))
    }

    /// In a pane of the layout, or labelled with a space the desk will place
    /// it in once it runs (a start from the phone, start-agents D6). A parked
    /// terminal has its label emptied, so it stays quiet.
    fn placed(&self, address: &str) -> bool {
        let labelled = || {
            self.terminal(address)
                .and_then(|t| t.pointer("/labels/herdr.space"))
                .and_then(Value::as_str)
                .is_some_and(|s| !s.is_empty())
        };
        match &self.layout {
            Layout::Placed(set) => set.contains(address) || labelled(),
            Layout::Unreadable(_) => true,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::collections::BTreeSet;

    const GRACE: u64 = 30_000;

    fn agent(address: &str, state: &str, turn: u64) -> Value {
        json!({
            "address": address, "state": "live", "reported": true, "parent": null,
            "turn": turn, "name": "",
            "status": {"state": state, "kind": "permission", "msg": "Run npm test?", "app": "claude"},
        })
    }

    fn rules() -> Rules {
        Rules::new(GRACE, &Value::Null)
    }

    fn alert(terminal: &str, state: Word) -> Action {
        Action::Alert {
            terminal: terminal.into(),
            name: "Claude Code".into(),
            place: None,
            state,
            kind: (state == Word::Blocked).then(|| "permission".to_owned()),
        }
    }

    fn cleared(terminal: &str) -> Action {
        Action::Cleared {
            terminal: terminal.into(),
        }
    }

    // Codex review, M3: a phone that registers after an agent blocked gets
    // the alerts still open, so the watcher must be able to list them.
    #[test]
    fn open_alerts_are_the_alerted_needs_you_ones_not_cleared() {
        let mut r = rules();
        assert_eq!(r.open_alerts(), vec![]);
        r.observe(&[agent("t1", "blocked", 0), agent("t2", "working", 0)], 0);
        assert_eq!(r.open_alerts(), vec![], "not alerted yet");
        r.due(GRACE);
        assert_eq!(r.open_alerts(), vec![alert("t1", Word::Blocked)]);
        // A finish is a moment, not an open alert.
        r.observe(&[agent("t1", "blocked", 0), agent("t2", "idle", 0)], GRACE);
        r.due(2 * GRACE);
        assert_eq!(r.open_alerts(), vec![alert("t1", Word::Blocked)]);
        // Answered: nothing open.
        r.observe(
            &[agent("t1", "working", 1), agent("t2", "idle", 0)],
            3 * GRACE,
        );
        assert_eq!(r.open_alerts(), vec![]);
    }

    // session-names: the alert names the session; a title change while the
    // alert waits neither delays nor repeats it.
    #[test]
    fn an_alert_names_the_session_by_its_title() {
        let titled = |title: &str| {
            let mut t = agent("t1", "blocked", 0);
            t["title"] = title.into();
            t
        };
        let mut r = rules();
        r.observe(&[agent("t1", "working", 0)], 0);
        r.observe(&[titled("Pricing page copy")], 1_000);
        r.observe(&[titled("Fix login redirect")], 2_000);
        let mut want = alert("t1", Word::Blocked);
        if let Action::Alert { name, .. } = &mut want {
            *name = "Fix login redirect".into();
        }
        assert_eq!(r.due(1_000 + GRACE), vec![want.clone()]);
        assert_eq!(r.due(3 * GRACE), vec![]);
        assert_eq!(r.open_alerts(), vec![want]);
    }

    // rename-from-phone D3: an alert names the agent by its pane, after its
    // own name and before its title.
    #[test]
    fn an_alert_names_the_agent_by_its_pane() {
        let mut titled = agent("t1", "blocked", 0);
        titled["title"] = "Pricing page copy".into();
        let mut r = rules();
        r.set_pane_titles([("t1".to_owned(), "server".to_owned())].into());
        r.observe(&[titled], 0);
        let mut want = alert("t1", Word::Blocked);
        if let Action::Alert { name, .. } = &mut want {
            *name = "server".into();
        }
        assert_eq!(r.due(GRACE), vec![want]);
    }

    // notification-place: the alert says where the session sits at the desk,
    // and says nothing when it is not placed.
    #[test]
    fn an_alert_says_where_the_session_sits() {
        let mut placed = agent("t1", "blocked", 0);
        placed["labels"] = json!({"herdr.space": "sp1", "where": "website / 2"});
        let mut parked = agent("t2", "blocked", 0);
        parked["labels"] = json!({"herdr.space": "", "where": "api / 1"});
        let mut r = rules();
        r.observe(&[placed, parked], 0);
        let mut want = alert("t1", Word::Blocked);
        if let Action::Alert { place, .. } = &mut want {
            *place = Some("website / 2".into());
        }
        assert_eq!(r.due(GRACE), vec![want.clone(), alert("t2", Word::Blocked)]);
        assert_eq!(r.open_alerts(), vec![want, alert("t2", Word::Blocked)]);
    }

    #[test]
    fn blocked_past_the_grace_delay_alerts_exactly_once() {
        let mut r = rules();
        assert_eq!(r.observe(&[agent("t1", "working", 0)], 0), vec![]);
        assert_eq!(r.observe(&[agent("t1", "blocked", 0)], 1_000), vec![]);
        assert_eq!(r.next_due(), Some(1_000 + GRACE));
        assert_eq!(r.due(GRACE), vec![]);
        assert_eq!(r.due(1_000 + GRACE), vec![alert("t1", Word::Blocked)]);
        assert_eq!(r.due(2 * GRACE), vec![]);
        assert_eq!(r.next_due(), None);
        // Later events about the same blocked turn change nothing.
        assert_eq!(r.observe(&[agent("t1", "blocked", 0)], 50_000), vec![]);
        assert_eq!(r.due(200_000), vec![]);
    }

    #[test]
    fn answered_within_the_delay_sends_nothing() {
        let mut r = rules();
        r.observe(&[agent("t1", "working", 0)], 0);
        r.observe(&[agent("t1", "blocked", 0)], 1_000);
        assert_eq!(r.observe(&[agent("t1", "working", 0)], 11_000), vec![]);
        assert_eq!(r.next_due(), None);
        assert_eq!(r.due(100_000), vec![]);
    }

    #[test]
    fn leaving_needs_you_clears_the_alert_then_the_finish_alerts() {
        let mut r = rules();
        r.observe(&[agent("t1", "working", 0)], 0);
        r.observe(&[agent("t1", "blocked", 0)], 0);
        r.due(GRACE);
        // Answered at the desk; the agent finishes without working again.
        assert_eq!(
            r.observe(&[agent("t1", "idle", 0)], 40_000),
            vec![cleared("t1")]
        );
        assert_eq!(r.observe(&[agent("t1", "idle", 0)], 41_000), vec![]);
        assert_eq!(r.due(40_000 + GRACE), vec![alert("t1", Word::Done)]);
    }

    #[test]
    fn answered_and_working_again_clears_once() {
        let mut r = rules();
        r.observe(&[agent("t1", "working", 0)], 0);
        r.observe(&[agent("t1", "blocked", 0)], 0);
        r.due(GRACE);
        assert_eq!(
            r.observe(&[agent("t1", "working", 0)], 40_000),
            vec![cleared("t1")]
        );
        assert_eq!(r.observe(&[agent("t1", "working", 1)], 41_000), vec![]);
        // Blocked again on the next turn: a new alert.
        r.observe(&[agent("t1", "blocked", 1)], 50_000);
        assert_eq!(r.due(50_000 + GRACE), vec![alert("t1", Word::Blocked)]);
    }

    #[test]
    fn a_finish_alerts_after_the_delay_and_working_again_cancels_it() {
        let mut r = rules();
        r.observe(&[agent("t1", "working", 0)], 0);
        r.observe(&[agent("t1", "idle", 1)], 1_000);
        assert_eq!(r.due(1_000 + GRACE), vec![alert("t1", Word::Done)]);

        r.observe(&[agent("t1", "working", 1)], 100_000);
        r.observe(&[agent("t1", "idle", 2)], 101_000);
        // Started working again within the delay: no second finish alert.
        r.observe(&[agent("t1", "working", 2)], 110_000);
        assert_eq!(r.due(200_000), vec![]);
    }

    #[test]
    fn an_error_needs_you_too() {
        let mut r = rules();
        r.observe(&[agent("t1", "working", 0)], 0);
        r.observe(&[agent("t1", "error", 0)], 0);
        assert_eq!(r.due(GRACE), vec![alert("t1", Word::Error)]);
        assert_eq!(
            r.observe(&[agent("t1", "working", 0)], 60_000),
            vec![cleared("t1")]
        );
    }

    #[test]
    fn a_state_that_moves_on_restarts_the_delay() {
        let mut r = rules();
        r.observe(&[agent("t1", "working", 0)], 0);
        r.observe(&[agent("t1", "blocked", 0)], 0);
        r.observe(&[agent("t1", "error", 0)], 20_000);
        assert_eq!(r.due(GRACE), vec![]);
        assert_eq!(r.due(20_000 + GRACE), vec![alert("t1", Word::Error)]);
    }

    #[test]
    fn the_first_snapshot_counts_finished_agents_as_seen() {
        let mut r = rules();
        assert_eq!(r.observe(&[agent("t1", "idle", 5)], 0), vec![]);
        assert_eq!(r.due(GRACE), vec![]);
    }

    #[test]
    fn sub_agents_and_unplaced_terminals_stay_quiet() {
        let mut sub = agent("t2", "blocked", 0);
        sub["parent"] = json!("t1");
        let mut r = rules();
        r.set_layout(Layout::Placed(BTreeSet::from(["t1".to_owned()])));
        r.observe(
            &[
                agent("t1", "working", 0),
                sub.clone(),
                agent("t3", "working", 0),
            ],
            0,
        );
        r.observe(
            &[agent("t1", "blocked", 0), sub, agent("t3", "blocked", 0)],
            0,
        );
        assert_eq!(r.due(GRACE), vec![alert("t1", Word::Blocked)]);
    }

    #[test]
    fn a_terminal_labelled_with_a_space_alerts_before_the_desk_places_it() {
        // Started from the phone while the desk app is closed (start-agents D6).
        let mut labelled = agent("t7", "working", 0);
        labelled["labels"] = json!({"herdr.space": "s1"});
        let mut r = rules();
        r.set_layout(Layout::Placed(BTreeSet::from(["t1".to_owned()])));
        r.observe(&[labelled.clone()], 0);
        labelled["status"]["state"] = json!("blocked");
        r.observe(&[labelled], 0);
        assert_eq!(r.due(GRACE), vec![alert("t7", Word::Blocked)]);
    }

    #[test]
    fn a_parked_terminal_with_an_empty_space_label_stays_quiet() {
        let mut parked = agent("t8", "working", 0);
        parked["labels"] = json!({"herdr.space": ""});
        let mut r = rules();
        r.set_layout(Layout::Placed(BTreeSet::from(["t1".to_owned()])));
        r.observe(&[parked.clone()], 0);
        parked["status"]["state"] = json!("blocked");
        r.observe(&[parked], 0);
        assert_eq!(r.due(GRACE), vec![]);
    }

    #[test]
    fn an_unreadable_layout_lets_every_agent_alert() {
        let mut r = rules();
        r.set_layout(Layout::Unreadable("layout unreadable".into()));
        r.observe(&[agent("t3", "working", 0)], 0);
        r.observe(&[agent("t3", "blocked", 0)], 0);
        assert_eq!(r.due(GRACE), vec![alert("t3", Word::Blocked)]);
    }

    #[test]
    fn a_terminal_unplaced_before_its_alert_is_due_stays_quiet() {
        let mut r = rules();
        r.set_layout(Layout::Placed(BTreeSet::from(["t1".to_owned()])));
        r.observe(&[agent("t1", "working", 0)], 0);
        r.observe(&[agent("t1", "blocked", 0)], 0);
        r.set_layout(Layout::Placed(BTreeSet::new()));
        assert_eq!(r.due(GRACE), vec![]);
    }

    #[test]
    fn a_restart_alerts_only_what_was_never_alerted() {
        let mut before = rules();
        before.observe(&[agent("t1", "working", 0), agent("t3", "working", 0)], 0);
        before.observe(&[agent("t1", "blocked", 0), agent("t3", "blocked", 2)], 0);
        before.due(GRACE);
        let saved = before.record();
        // Survives a round trip through the state file.
        let saved: Value = serde_json::from_str(&saved.to_string()).unwrap();

        // During the restart t2 became blocked and t3 was answered.
        let mut after = Rules::new(GRACE, &saved);
        let now = [
            agent("t1", "blocked", 0),
            agent("t2", "blocked", 0),
            agent("t3", "working", 2),
        ];
        assert_eq!(after.observe(&now, 100_000), vec![cleared("t3")]);
        assert_eq!(after.due(100_000 + GRACE), vec![alert("t2", Word::Blocked)]);
    }

    #[test]
    fn a_missed_snapshot_is_diffed_against_the_record() {
        let mut r = rules();
        r.observe(&[agent("t1", "working", 0), agent("t2", "working", 0)], 0);
        r.observe(&[agent("t1", "blocked", 0), agent("t2", "working", 0)], 0);
        r.due(GRACE);
        // Events were missed: t1 was answered, worked, and blocked again on a
        // new turn; t2 finished a turn.
        let fresh = [agent("t1", "blocked", 1), agent("t2", "idle", 1)];
        assert_eq!(r.observe(&fresh, 100_000), vec![]);
        let mut due = r.due(100_000 + GRACE);
        due.sort_by_key(|a| format!("{a:?}"));
        assert_eq!(
            due,
            vec![alert("t1", Word::Blocked), alert("t2", Word::Done)]
        );
    }

    #[test]
    fn a_terminal_that_goes_away_clears_its_alert_and_its_record() {
        let mut r = rules();
        r.observe(&[agent("t1", "working", 0)], 0);
        r.observe(&[agent("t1", "blocked", 0)], 0);
        r.due(GRACE);
        assert_eq!(r.observe(&[], 40_000), vec![cleared("t1")]);
        assert_eq!(r.record(), json!({"terminals": {}}));
    }

    /// Issue 4: the core clears `status` when an agent quits to its shell.
    fn quit(address: &str, turn: u64) -> Value {
        let mut t = agent(address, "idle", turn);
        t["status"] = Value::Null;
        t
    }

    #[test]
    fn an_agent_that_quits_while_alerted_clears_its_alert() {
        let mut r = rules();
        r.observe(&[agent("t1", "working", 0)], 0);
        r.observe(&[agent("t1", "blocked", 0)], 0);
        r.due(GRACE);
        assert_eq!(r.observe(&[quit("t1", 0)], 40_000), vec![cleared("t1")]);
        assert_eq!(r.open_alerts(), vec![]);
    }

    #[test]
    fn an_agent_that_quits_before_its_finish_alert_is_due_sends_nothing() {
        let mut r = rules();
        r.observe(&[agent("t1", "working", 0)], 0);
        r.observe(&[agent("t1", "idle", 1)], 1_000);
        assert_eq!(r.observe(&[quit("t1", 1)], 2_000), vec![]);
        assert_eq!(r.due(1_000 + GRACE), vec![]);
    }

    // ---- mute-session: a terminal labelled `kudde.mute` for its agent's process.

    /// Process 4242 started at 9001; every other process at 1.
    fn starts(pid: i64) -> Option<u64> {
        Some(if pid == 4242 { 9001 } else { 1 })
    }

    fn muting() -> Rules {
        let mut r = rules();
        r.set_proc_start(starts);
        r
    }

    /// An agent whose foreground process is `pid`, its terminal labelled `label`.
    fn agent_in(address: &str, state: &str, turn: u64, pid: i64, label: Option<&str>) -> Value {
        let mut t = agent(address, state, turn);
        t["foreground"] = json!({"pid": pid, "name": "claude", "argv": ["claude"], "cwd": "/w"});
        if let Some(label) = label {
            t["labels"] = json!({ "kudde.mute": label });
        }
        t
    }

    const MUTED: Option<&str> = Some("4242:9001");

    #[test]
    fn a_muted_agent_sends_no_alert_and_no_cleared() {
        let mut r = muting();
        let m = |state: &str, turn| agent_in("t1", state, turn, 4242, MUTED);
        r.observe(&[m("working", 0)], 0);
        assert_eq!(r.observe(&[m("blocked", 0)], 1_000), vec![]);
        assert_eq!(r.due(1_000 + GRACE), vec![]);
        assert_eq!(
            r.open_alerts(),
            vec![],
            "a phone registering now gets nothing"
        );
        assert_eq!(r.observe(&[m("working", 0)], 50_000), vec![], "no cleared");
        r.observe(&[m("idle", 1)], 60_000);
        assert_eq!(r.due(60_000 + GRACE), vec![], "no finish");
        r.observe(&[m("error", 1)], 100_000);
        assert_eq!(r.due(100_000 + GRACE), vec![], "no error");
        assert_eq!(r.observe(&[], 200_000), vec![], "gone: no cleared");
    }

    #[test]
    fn muting_while_an_alert_is_shown_sends_no_cleared_for_it() {
        let mut r = muting();
        r.observe(&[agent_in("t1", "working", 0, 4242, None)], 0);
        r.observe(&[agent_in("t1", "blocked", 0, 4242, None)], 0);
        assert_eq!(r.due(GRACE), vec![alert("t1", Word::Blocked)]);
        let muted = agent_in("t1", "blocked", 0, 4242, MUTED);
        assert_eq!(r.observe(&[muted], 40_000), vec![], "muting pushes nothing");
        assert_eq!(r.open_alerts(), vec![]);
        let answered = agent_in("t1", "working", 0, 4242, MUTED);
        assert_eq!(r.observe(&[answered], 50_000), vec![]);
    }

    #[test]
    fn a_label_naming_another_process_alerts_as_usual() {
        // Another id; the same id started at another time.
        for label in ["4243:9001", "4242:9002", "4242:1", "4243"] {
            let mut r = muting();
            r.observe(&[agent_in("t1", "working", 0, 4242, Some(label))], 0);
            r.observe(&[agent_in("t1", "blocked", 0, 4242, Some(label))], 0);
            assert_eq!(r.due(GRACE), vec![alert("t1", Word::Blocked)], "{label}");
        }
    }

    #[test]
    fn a_malformed_label_alerts_as_usual() {
        for label in [
            "",
            "abc",
            "4242:",
            ":9001",
            "4242:9001:1",
            "-4242",
            "4242:x",
            " 4242:9001",
        ] {
            let mut r = muting();
            r.observe(&[agent_in("t1", "working", 0, 4242, Some(label))], 0);
            r.observe(&[agent_in("t1", "blocked", 0, 4242, Some(label))], 0);
            assert_eq!(r.due(GRACE), vec![alert("t1", Word::Blocked)], "{label:?}");
            let answered = agent_in("t1", "working", 0, 4242, Some(label));
            assert_eq!(
                r.observe(&[answered], 40_000),
                vec![cleared("t1")],
                "{label:?}"
            );
        }
    }

    #[test]
    fn no_label_alerts_as_usual() {
        let mut r = muting();
        r.observe(&[agent_in("t1", "working", 0, 4242, None)], 0);
        r.observe(&[agent_in("t1", "idle", 1, 4242, None)], 0);
        assert_eq!(r.due(GRACE), vec![alert("t1", Word::Done)]);
    }

    #[test]
    fn a_new_process_in_the_same_terminal_alerts() {
        let mut r = muting();
        r.observe(&[agent_in("t1", "working", 0, 4242, MUTED)], 0);
        r.observe(&[agent_in("t1", "idle", 1, 4242, MUTED)], 1_000);
        assert_eq!(r.due(1_000 + GRACE), vec![]);
        // It quits to its shell; Claude Code is started again there. The label stays.
        let mut shell = agent_in("t1", "idle", 1, 50, MUTED);
        shell["status"] = Value::Null;
        r.observe(&[shell], 100_000);
        r.observe(&[agent_in("t1", "working", 1, 4300, MUTED)], 110_000);
        r.observe(&[agent_in("t1", "blocked", 1, 4300, MUTED)], 120_000);
        assert_eq!(r.due(120_000 + GRACE), vec![alert("t1", Word::Blocked)]);
    }

    #[test]
    fn a_replacement_with_another_pid_alerts_without_a_shell_update() {
        let mut r = muting();
        r.observe(&[agent_in("t1", "blocked", 1, 4242, MUTED)], 0);
        assert!(r.due(GRACE).is_empty());
        r.observe(&[agent_in("t1", "blocked", 1, 4300, MUTED)], 2 * GRACE);
        assert_eq!(r.due(3 * GRACE), vec![alert("t1", Word::Blocked)]);
    }

    #[test]
    fn a_replacement_with_the_same_pid_and_another_start_alerts_after_restart() {
        let mut r = muting();
        r.observe(&[agent_in("t1", "blocked", 1, 4242, MUTED)], 0);
        assert!(r.due(GRACE).is_empty());

        let mut r = Rules::new(GRACE, &r.record());
        r.set_proc_start(|_| Some(9002));
        r.observe(&[agent_in("t1", "blocked", 1, 4242, MUTED)], 2 * GRACE);
        assert_eq!(r.due(3 * GRACE), vec![alert("t1", Word::Blocked)]);
    }

    #[test]
    fn after_unmuting_the_next_turns_end_alerts_not_the_muted_one() {
        let mut r = muting();
        r.observe(&[agent_in("t1", "working", 0, 4242, MUTED)], 0);
        r.observe(&[agent_in("t1", "idle", 1, 4242, MUTED)], 1_000);
        assert_eq!(r.due(1_000 + GRACE), vec![]);
        // Unmuted: the label is removed.
        r.observe(&[agent_in("t1", "idle", 1, 4242, None)], 100_000);
        assert_eq!(
            r.due(100_000 + GRACE),
            vec![],
            "the finish seen while muted"
        );
        r.observe(&[agent_in("t1", "working", 1, 4242, None)], 200_000);
        r.observe(&[agent_in("t1", "idle", 2, 4242, None)], 210_000);
        assert_eq!(r.due(210_000 + GRACE), vec![alert("t1", Word::Done)]);
    }

    #[test]
    fn unmuting_within_the_delay_keeps_the_muted_block_handled() {
        let mut r = muting();
        r.observe(&[agent_in("t1", "working", 0, 4242, MUTED)], 0);
        r.observe(&[agent_in("t1", "blocked", 0, 4242, MUTED)], 1_000);
        r.observe(&[agent_in("t1", "blocked", 0, 4242, None)], 2_000);
        assert!(r.due(1_000 + GRACE).is_empty());
        // No fresh delay starts at the Unmute either.
        assert_eq!(r.next_due(), None);
        assert!(r.due(2_000 + GRACE).is_empty());
    }

    #[test]
    fn unmuting_within_the_delay_keeps_the_muted_finish_handled() {
        let mut r = muting();
        r.observe(&[agent_in("t1", "working", 0, 4242, MUTED)], 0);
        r.observe(&[agent_in("t1", "idle", 1, 4242, MUTED)], 1_000);
        r.observe(&[agent_in("t1", "idle", 1, 4242, None)], 2_000);
        assert!(r.due(1_000 + GRACE).is_empty());
        // No fresh delay starts at the Unmute either.
        assert_eq!(r.next_due(), None);
        assert!(r.due(2_000 + GRACE).is_empty());

        r.observe(&[agent_in("t1", "working", 1, 4242, None)], 40_000);
        r.observe(&[agent_in("t1", "idle", 2, 4242, None)], 41_000);
        assert_eq!(r.due(41_000 + GRACE), vec![alert("t1", Word::Done)]);
    }

    #[test]
    fn a_label_with_the_pid_alone_mutes_that_pid() {
        let mut r = muting();
        r.observe(&[agent_in("t1", "working", 0, 4242, Some("4242"))], 0);
        r.observe(&[agent_in("t1", "blocked", 0, 4242, Some("4242"))], 0);
        assert_eq!(r.due(GRACE), vec![]);
    }

    #[test]
    fn a_start_that_cannot_be_read_mutes_nothing() {
        let mut r = rules();
        r.set_proc_start(|_| None);
        r.observe(&[agent_in("t1", "working", 0, 4242, MUTED)], 0);
        r.observe(&[agent_in("t1", "blocked", 0, 4242, MUTED)], 0);
        assert_eq!(r.due(GRACE), vec![alert("t1", Word::Blocked)]);
    }

    #[test]
    fn muting_one_agent_leaves_the_others_alerting() {
        let mut r = muting();
        r.observe(
            &[
                agent_in("t1", "working", 0, 4242, MUTED),
                agent_in("t2", "working", 0, 4300, None),
            ],
            0,
        );
        r.observe(
            &[
                agent_in("t1", "blocked", 0, 4242, MUTED),
                agent_in("t2", "blocked", 0, 4300, None),
            ],
            0,
        );
        assert_eq!(r.due(GRACE), vec![alert("t2", Word::Blocked)]);
    }

    #[test]
    fn the_record_keeps_state_turn_and_whether_it_was_cleared() {
        let mut r = rules();
        r.observe(&[agent("t1", "working", 0)], 0);
        r.observe(&[agent("t1", "blocked", 3)], 0);
        r.due(GRACE);
        assert_eq!(
            r.record(),
            json!({"terminals": {"t1": {"state": "blocked", "turn": 3, "cleared": false}}})
        );
        // A garbled record is ignored entry by entry, not fatal.
        let r = Rules::new(
            GRACE,
            &json!({"terminals": {"t1": {"state": "odd"}, "t2": 4}}),
        );
        assert_eq!(r.record(), json!({"terminals": {}}));
    }
}
