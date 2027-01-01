# akshar-session

Platform-independent desktop typing state machine shared by Akshar's Windows (Text Services Framework), macOS (InputMethodKit), and Linux (IBus, Fcitx5) hosts.

- `#![forbid(unsafe_code)]`, only dependency is `akshar-core`.
- Pure state machine: no system calls, clocks, threads, files, logging, or global state. Calendar day and monotonic time enter as values (`SessionClock`).
- Privacy-safe diagnostics: `Debug` output never reveals typed text, suggestions, or document context.

## Host Contract

A host owns OS integration (key translation, editor text edits, candidate popup UI, and calling `AksharEngine` either in-process or over IPC). The session owns every typing rule.

### Inputs (`SessionEvent`)

| Event | When the host sends it |
| --- | --- |
| `SessionEvent::Key(KeyEvent)` | On every key press and release (`physical` position, OS layout `text`, `is_dead_key`, `modifiers`, `repeat`, `phase`, optional surrounding text). Set `modifiers.alt_gr = true` for AltGr; never let Windows' `Ctrl+Alt` synthesis masquerade as a shortcut. |
| `SessionEvent::FocusIn(FocusContext)` | Focus entered a field (`field_kind`, `private_session`, optional per-app `mode_override`, `capabilities`). |
| `SessionEvent::FocusOut` | Focus left the current field. Commits what is shown and clears all in-memory buffers. |
| `SessionEvent::CaretMoved` | User clicked or moved the cursor outside our edits. Commits what is shown and cancels Backspace-restore. |
| `SessionEvent::CandidateClicked { index }` | User clicked row `index` in the visible candidate list. |
| `SessionEvent::CandidateRemoved { index }` | User asked to remove/block a removable candidate row. |
| `SessionEvent::EngineAnswer(EngineAnswer)` | Reply from `AksharEngine::suggest` for an earlier `EngineRequest` generation. Stale generations are ignored. |
| `SessionEvent::EngineWaitTimedOut { generation }` | Bounded wait requested by `Action::WaitForEngine` expired without an answer. Resolves with the Roman letters. |
| `SessionEvent::UpdateSettings(SessionSettings)` | User changed typing mode, inline display (`Nepali` default or `Roman`), Nepali digits, learning switch, or shortcut. |
| `SessionEvent::SetClock(SessionClock)` | Updated `epoch_day` (days since 1970-01-01) and monotonic `now_ms`. |

### Outputs (`Vec<Action>`)

Apply actions strictly in the order returned:

| Action | What the host does |
| --- | --- |
| `SetPreedit { text, caret_utf16 }` | Draw `text` underlined at the caret with preedit caret at `caret_utf16` UTF-16 code units. |
| `ClearPreedit` | Remove the underlined preedit without committing it. |
| `DeleteBeforeCaret(n)` | Delete `n` UTF-16 code units immediately before the caret (always emitted with no active preedit). |
| `CommitText(text)` | Insert final `text` into the document at the caret (always emitted with no active preedit). |
| `ShowCandidates(list)` / `UpdateCandidates(list)` / `HideCandidates` | Show, update, or hide the popup with `list.rows`, `list.highlighted`, `list.roman`, and `list.entered` (show `1`..`5` badges once `entered` is `true`). |
| `RequestEngine(req)` | Call `AksharEngine::suggest(&req.request)` (in-process on macOS/Linux, or over the user pipe on Windows) and feed `SessionEvent::EngineAnswer` back with `req.generation`. |
| `WaitForEngine { generation, timeout_ms }` | Wait up to `timeout_ms` for `generation`, then feed either `EngineAnswer` or `EngineWaitTimedOut { generation }` and apply the resulting actions before finishing the key event. |
| `SwallowKey` / `PassThroughKey` | Consume the key or forward it untouched to the application. Never both. |
| `Learn(action)` | Forward `action.into_overlay_mutations()` to `AksharEngine::mutate_overlay`. Never emitted in protected fields, private sessions, or when `learning_enabled == false`. |
| `ModeChanged(mode)` | Update the tray/menu indicator (and optionally remember per-app mode for terminals/games). |

### Direct Devanagari Layouts

Attach an `akshar_core::traits::UnicodeProcessor` via `Session::with_unicode_processor(settings, unicode)` (or `EngineUnicodeAdapter::new(engine)`). Direct layouts (`TraditionalBakaman`, `PreetiHalfShift`, `UnicodePhonetic`, `NepaliAlphabet`) map by `PhysicalKey` + `modifiers.shift` (ignoring Caps Lock and OS character layout) and compose through `UnicodeProcessor::compose`.

## Worked Example (Windows-Style Async Engine + Bounded Wait)

```rust
use akshar_core::{Candidate, CandidateKind, SuggestionResponse};
use akshar_session::{
    Action, EngineAnswer, FieldKind, FocusContext, KeyEvent, Modifiers, PhysicalKey, Session,
    SessionEvent, SessionSettings,
};

let mut session = Session::new(SessionSettings::default());

// 1. Focus enters a normal text field.
let _ = session.handle(SessionEvent::FocusIn(FocusContext::of(FieldKind::Text)));

// 2. User presses 'm' and 'a' rapidly; each key gets an immediate preedit + async RequestEngine.
let actions_m = session.handle(SessionEvent::Key(KeyEvent::press(
    PhysicalKey::KeyM,
    Some("m"),
    Modifiers::NONE,
)));
// actions_m => [RequestEngine(gen=2), SetPreedit("m", 1), SwallowKey]

let actions_a = session.handle(SessionEvent::Key(KeyEvent::press(
    PhysicalKey::KeyA,
    Some("a"),
    Modifiers::NONE,
)));
// actions_a => [RequestEngine(gen=3), SetPreedit("ma", 2), SwallowKey]

let gen_a = actions_a
    .iter()
    .find_map(|a| match a {
        Action::RequestEngine(r) => Some(r.generation),
        _ => None,
    })
    .unwrap();

// 3. Space arrives before the engine process answered gen_a: session asks for a bounded wait.
let wait = session.handle(SessionEvent::Key(KeyEvent::press(
    PhysicalKey::Space,
    Some(" "),
    Modifiers::NONE,
)));
assert_eq!(
    wait,
    vec![Action::WaitForEngine {
        generation: gen_a,
        timeout_ms: 25,
    }]
);

// 4a. Engine answers within 25 ms -> commits "म ", hides list, learns, and swallows Space.
let reply = EngineAnswer {
    generation: gen_a,
    result: Ok(SuggestionResponse {
        candidates: vec![Candidate {
            text: "म".to_owned(),
            secondary_text: None,
            raw_typed_text: None,
            confidence: 0.99,
            kind: CandidateKind::Word,
            is_auto_commit: true,
            is_verbatim: false,
            is_eligible_for_user_removal: true,
        }],
        auto_commit_index: Some(0),
        smart_phrase_replace_utf16: 0,
        generation: gen_a,
    }),
};
let done = session.handle(SessionEvent::EngineAnswer(reply));
// done => [ClearPreedit, CommitText("म "), Learn(...), SwallowKey]
assert!(done.contains(&Action::CommitText("म ".to_owned())));
assert!(done.contains(&Action::SwallowKey));
```

If step 4a instead times out, the host sends `SessionEvent::EngineWaitTimedOut { generation: gen_a }`, and the session returns `[ClearPreedit, CommitText("ma "), SwallowKey]` with no learning and zero lost characters.
