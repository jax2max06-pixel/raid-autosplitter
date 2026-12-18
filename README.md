# Raid Auto Splitter

A RuneLite plugin that controls [LiveSplit](https://livesplit.org/) automatically during raids,
using the times the game server reports. Splits and the final time in LiveSplit's **Game Time**
match the server's cumulative raid times exactly.

**Milestone 1 status:** The Fractured Archive (TFA) only. Chambers of Xeric, Theatre of Blood,
Tombs of Amascut and individual boss phases are not implemented yet; the architecture is ready
for them (see [Adding a raid](#adding-a-raid)).

The plugin shows nothing in game except an optional "connected / lost connection" chat message.
It has no overlays, no pace or delta information and no gameplay assistance. LiveSplit is the
only place times appear.

## What it does in The Fractured Archive

| Game event | LiveSplit |
| --- | --- |
| `Challenge started: Archive Guardian.` | Start the timer and set Game Time to 0. The plugin's own previous attempt, or any finished one, is reset first; that adds it to LiveSplit's attempt history, but you still save the splits file yourself. |
| `Challenge complete: <room>. Duration: … Total: <t>` | Split the room's stage; that split's Game Time is exactly `<t>`. |
| Ocellus completed | Final split: the run ends, exactly once. |
| `The Fractured Archive: Total completion time: …` | Ignored normally; finishes the run only if Ocellus' completion message was missed. |
| `You failed to survive the Fractured Archive.` / `You abandon the raid and leave the Fractured Archive.` | Reset, only if **Reset on failure** is on (off by default). |

Each of the five stages is one segment, whichever alternative encounter you get:

| # | Segment | Encounters |
| --- | --- | --- |
| 1 | Archive Guardian | Archive Guardian |
| 2 | Ezekiel / Bork | Ezekiel, Bork & the Smorks |
| 3 | Moia / Dreadnoth | Moia, Dreadnoth the Jellied |
| 4 | Dagon'hai / Xarth | Dagon'hai Elder & monks, Xarth |
| 5 | Ocellus | Ocellus |

### Your own actions in LiveSplit win

Before acting the plugin reads LiveSplit's phase, segment, attempt count and the marker it puts on
its own attempts (see below).

| You… | The plugin… |
| --- | --- |
| reset during a raid (with or without starting again) | leaves LiveSplit alone until the next raid starts. A restart is recognised by LiveSplit's attempt count. |
| split a segment yourself | does not split that segment again; later segments continue normally. |
| undo a split | does not redo it. The next server split skips the undone segment so later rooms stay on their own rows. |
| pause the timer | sends no split while paused. |
| finish the run yourself | does not finish it again. |
| already have an attempt of your own running or paused when a raid starts | leaves it alone and does not time that raid. Reset it before the next raid. |

The plugin only controls a running or paused attempt that it started itself, so quick retries still
restart the timer. To recognise its own attempts, it gives each one a new random ID in a temporary
LiveSplit custom variable (`raid-auto-splitter-attempt`), which LiveSplit never saves to your splits
file. The ID, the address and the attempt count must all still match, also after a reconnection. If
they don't, for example because you closed LiveSplit, reopened it and started the timer yourself, the
plugin leaves the timer alone.

It forgets which attempt is its own when you restart the client or plugin, change the host or port,
close LiveSplit or open other splits, or lose the connection at the very moment the timer starts. If
the timer is still running after that, reset it once yourself.

### Reliability rules

- Only live server game messages are used (never public/clan chat, console messages or chat
  history), so enabling the plugin can never replay an old raid. RuneLite's chat-history replay
  does not post chat events, and messages more than 60 s old are ignored as a second guard.
- Each message is accepted once (timestamp + text); out-of-order messages, repeated completions
  and completions outside a timed run are ignored. A completion never starts a run late.
- Messages the server repeats with a new timestamp are recognised by the raid clock (`Total:`
  counts from the Archive Guardian's start). An Archive Guardian start within 10 s of the raid's
  last message is a repeat, unless the raid was failed or abandoned; a second Guardian completion
  ends the run only if that fight began after everything seen so far; and a raid time longer than
  the current run has lasted belongs to an earlier raid.
- An unrecognised encounter name is split as the next middle stage only if the server's times show
  it directly followed the last completed stage. Otherwise it is ignored, and later rooms still
  split on their own rows.
- Commands are never queued or replayed. If LiveSplit is not connected when something happens,
  that action is dropped; a dropped split is skipped over by the next one. If the connection
  drops in the middle of one decision, the rest of that decision is abandoned rather than sent on
  the next connection. The one exception is a Game Time pause the lost connection left behind: it is
  released on reconnecting, only in the plugin's own attempt, so the clock cannot stay frozen. It
  runs slightly behind until the next split corrects it. **Connect LiveSplit before the Archive Guardian starts**: a raid whose
  start was missed is not timed.
- Each event belongs to the connection, address and settings of the moment it happened. If the
  connection, host or port changes, or the raid or the action (**Start**, **Split**, **Reset on
  failure**) is switched off, before its commands are sent, nothing is sent for it. That includes
  the moment the plugin is waiting for LiveSplit's answers, and switching it straight back on does
  not bring the event back.
- LiveSplit answers queries in order; if it ever stops answering, the plugin drops and
  re-establishes the connection so a late answer can never be matched to a later question.

## Requirements

- LiveSplit **1.8.37** (its built-in WebSocket server; no LiveSplit Server component needed).
  Versions before 1.8.34 cannot work: they lack the custom variable command the plugin relies on.
- To build: a **JDK 11** (for example Eclipse Temurin 11). The Gradle wrapper downloads Gradle
  8.10 and the RuneLite dependencies.

## Build and test

```powershell
$env:JAVA_HOME = "C:\path\to\jdk-11"
.\gradlew.bat build
```

`build` compiles the plugin and runs the automated tests. To run only the tests:

```powershell
.\gradlew.bat test
```

The HTML test report is written to `build/reports/tests/test/index.html`. Unit tests log to the
console only; they never write to RuneLite's log folder.

### What the automated tests cover

| Test class | Covers |
| --- | --- |
| `TfaChatParserTest` | Every message format captured from real raids (colour tags, both personal-best suffixes), all encounter names and aliases, `h:mm:ss` times. |
| `TfaDetectorTest` | Simulated RuneLite `ChatMessage` events through RuneLite's own `EventBus`: all 8 routes, exactly one finish, duplicates and messages repeated later, stale/out-of-order messages, other chat types, missed starts, failure/abandon and retries, unknown encounter names. |
| `TfaRecordedRaidReplayTest` | Unaltered server messages from 8 real raids (3–6 players): every split's Game Time equals the server's `Total:`; back-to-back raids; repeated messages; replay over the real WebSocket client. |
| `SplitControllerTest` | Start/split/finish/reset decisions against a LiveSplit simulator: exact game time, manual reset/restart/split/undo/pause, attempts the plugin did not start (also in a LiveSplit reopened with the same attempt count), auto reset, endpoint changes, disconnects after every command of a split, events that went stale while waiting, settings switched off while LiveSplit is being read. |
| `LiveSplitWebSocketClientTest` | The OkHttp WebSocket client against a mock LiveSplit server: ordered answers, attempt markers, reconnection after a close or crash without replay, retrying while LiveSplit is closed, unanswered queries, stop. |
| `RaidAutoSplitterPluginTest` | The plugin wired by Guice like RuneLite does, driven end to end through the event bus against a mock LiveSplit server; config changes; shutdown. |
| `SampleSplitsFileTest` | The sample splits file has the five expected segments. |

The LiveSplit simulator (`src/test/java/.../testing/FakeLiveSplit.java`) is a port of the
relevant parts of LiveSplit 1.8.37's `CommandServer`, `TimerModel`, `LiveSplitState`,
`RunMetadata` and `TimeSpanParser`, including how game time behaves while paused.

## Set up LiveSplit

1. Open `samples/TheFracturedArchive.lss` in LiveSplit (right-click → **Open Splits → From File…**) and save it
   wherever you keep your splits. Any splits file works if it has exactly these **5 segments in
   this order**; names don't matter.
2. Right-click → **Control → Start WebSocket Server**. (If the menu shows **Stop TCP Server**,
   stop that first: LiveSplit runs only one server at a time.) To start it automatically, set
   **Settings → Startup Behavior** accordingly.
3. Keep **Settings → Server Port** at `16834`, or set the same port in the plugin.
4. The plugin switches LiveSplit to **Game Time** when a run starts (setting
   **Compare against game time**). If you turn that off, choose
   right-click → **Compare Against → Game Time** yourself to see the synced time.
   Real Time keeps running independently, measured from when the start command arrived.

## Try it in a development client

This builds a separate development RuneLite client with the plugin loaded; it does not touch
your installed RuneLite.

1. Follow RuneLite's
   [Using Jagex Accounts](https://github.com/runelite/runelite/wiki/Using-Jagex-Accounts) guide
   so the development client can log in.
2. Start LiveSplit and its WebSocket server as above.
3. Run:

   ```powershell
   .\gradlew.bat run
   ```

4. In the client, open the **Raid Auto Splitter** settings. You should see
   "Raid Auto Splitter: connected to LiveSplit." in the chat once logged in.

## Settings

| Section | Setting | Default | Meaning |
| --- | --- | --- | --- |
| LiveSplit connection | Host | `127.0.0.1` | Computer running LiveSplit. |
| | Port | `16834` | LiveSplit's server port. The URL is `ws://<host>:<port>/livesplit`. |
| | Connection messages | on | Chat message when the connection opens or is lost. |
| Timer control | Start | on | Start when a raid begins (resetting the plugin's previous attempt first). |
| | Split | on | Split on every server-reported room completion; the last one finishes the run. |
| | Reset on failure | off | Reset when the game confirms failure or abandonment. |
| | Sync game time | on | Game Time = server raid time at the start and at every split. |
| | Compare against game time | on | Switch LiveSplit to Game Time when a run starts. |
| Raids | The Fractured Archive | on | Time Fractured Archive raids. |

## Needs in-game verification

The automated tests use real recorded server messages where they exist, a LiveSplit simulator
ported from LiveSplit's source, and OkHttp's mock WebSocket server. These still need checking in
game with a real LiveSplit 1.8.37:

1. **Real LiveSplit interop**: connecting to `ws://127.0.0.1:16834/livesplit`, the start, splits,
   finish, reset and `switchto gametime` taking effect, and Game Time on each split matching the
   chat's `Total:` value.
2. **Encounters never captured in the recorded logs**: Ezekiel, Moia and Dagon'hai completions.
   Their names come from TFA Splits Tracker's aliases. An unrecognised middle-room name still
   splits as the next stage if its times fit (and logs a warning), but please confirm the real names.
3. **Failure and abandonment messages**: the exact wording comes from TFA Splits Tracker and is
   not in the recorded logs. Check with **Reset on failure** on, both by failing and by leaving.
4. **Edge cases**: dying and respawning (should not end the run); logging out or disconnecting
   mid-raid and returning; enabling the plugin mid-raid (should not start); starting LiveSplit
   after the Guardian started (that raid stays untimed); a team wipe in the Archive Guardian room.
5. **Your manual actions during a real run**: reset, split, undo and pause, as in the table above.
6. **Recognising its own attempt**: during a raid, stop and restart LiveSplit's WebSocket server; the
   next room should still split. Then close LiveSplit without saving, reopen it and start the timer
   yourself; the plugin should leave that timer alone for the rest of the raid and for the next one.
7. **The plugin in a real client**: loading, the settings panel, the connection chat message and
   reconnecting after closing and reopening LiveSplit.

## Architecture

```
com.raidautosplitter
├── RaidAutoSplitterPlugin   wiring only: detectors → controller → LiveSplit client
├── config                   RuneLite configuration, adapted to TimerSettings
├── detection                raid-agnostic API: RaidDetector, RaidEvent, RaidEventSink, RaidType
│   └── tfa                  TFA chat parsing and run state (TfaDetector, TfaChatParser, TfaRoom)
├── timing                   SplitController: the shared LiveSplit controller and its policy
└── livesplit                LiveSplit protocol and the OkHttp WebSocket client
```

- **Detection** turns RuneLite events into `RaidEvent`s (run started, split *n* with the server's
  cumulative time, run failed/abandoned). Detectors know nothing about LiveSplit.
- **Timing** (`SplitController`) is shared by all raids. It turns events into LiveSplit commands
  on one background thread, after reading LiveSplit's live state, and owns all the rules about
  manual actions, duplicates and finishing once.
- **Networking** (`LiveSplitWebSocketClient`) uses RuneLite's injected `OkHttpClient`, matches
  answers to queries in order, and reconnects without replaying.
- **Configuration** is read when an event happens and again right before its commands are sent; only
  host/port changes reconnect.

### Adding a raid

1. Add the raid to `RaidType`.
2. Write a detector in `detection/<raid>` that implements `RaidDetector`, subscribes to whatever
   RuneLite events it needs, and emits `RaidEvent`s with zero-based segment indexes and the
   server's cumulative times (or `-1` when the game reports none).
3. Add an enable toggle to `RaidAutoSplitterConfig` and register the detector in
   `RaidAutoSplitterPlugin.startUp()`; handle its toggle in `onConfigChanged`.
4. Ship a sample splits file whose segments match the detector's indexes.

The controller, networking and configuration need no changes.

## License

BSD 2-Clause; see [LICENSE](LICENSE). Code and test data adapted from
[TFA Splits Tracker](https://github.com/LogicalSoIutions/tfa-splits-tracker) (BSD 2-Clause) are
listed with their notice in [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md).
