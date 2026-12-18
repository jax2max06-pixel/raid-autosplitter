# Raid Auto Splitter - Research Handoff

Prepared by ChatGPT | 18 December 2026

## 1. Read this first

This document contains completed external research for the project.
Use it to avoid repeating research and consuming unnecessary tokens.

Responsibilities:
- ChatGPT handles external research, architecture and independent reviews.
- Claude handles implementation, automated tests and debugging.
- The project owner handles actual in-game testing and product decisions.

Read AGENTS.md and the relevant sections of this document.
Only investigate external sources again if a specific technical question
remains unanswered or the underlying API has changed.

Do not implement the entire roadmap unless explicitly requested.

## 2. Project vision

One standalone RuneLite Plugin Hub plugin that automatically controls
LiveSplit across multiple OSRS raids.

Recommended development order:

1. The Fractured Archive (TFA) - existing milestone 1
2. Chambers of Xeric Challenge Mode
3. Theatre of Blood
4. Tombs of Amascut
5. Additional modes and optional individual encounter phases

Each raid should have independent detection logic sharing a single
LiveSplit connection, timing controller and configuration system.

The owner has contacted RuneLite developers and reports that the
concept is allowed. Final implementation remains subject to Hub review.

Keep the plugin focused on external timing. No gameplay automation,
combat assistance, predictive cues or unnecessary overlays.

## 3. Existing implementation

Project: this repository

Milestone 1 already exists. Do not regenerate the project.

- Java 11
- Gradle wrapper 8.10
- RuneLite latest.release
- Injected OkHttp WebSocket client
- LiveSplit 1.8.37
- BSD-2-Clause licensing

Source root: src/main/java/com/raidautosplitter/

Important files:

| File | Responsibility |
| --- | --- |
| RaidAutoSplitterPlugin.java | Lifecycle and wiring |
| detection/RaidDetector.java | Shared detector interface |
| detection/RaidEvent.java | Normalised raid events |
| detection/RaidType.java | Supported raids |
| detection/tfa/TfaDetector.java | TFA state machine |
| detection/tfa/TfaChatParser.java | Server message parsing |
| detection/tfa/TfaRoom.java | Encounter mapping |
| timing/SplitController.java | LiveSplit decisions |
| livesplit/LiveSplitWebSocketClient.java | Transport |
| livesplit/TimerSnapshot.java | Timer state queries |

The existing architecture is suitable for additional raids.

Local build commands in PowerShell:

    $env:JAVA_HOME = "$HOME\.jdks\jdk-11.0.33.1+1"
    .\gradlew.bat test
    .\gradlew.bat build

Existing saved test reports contain 79 passing tests, zero failures,
errors or skipped tests. These were inspected by ChatGPT, not rerun.
Real RuneLite and LiveSplit behaviour still requires user testing.

## 4. TFA - verified research

Primary reference:
https://github.com/LogicalSoIutions/tfa-splits-tracker/tree/6ed81747d53369c983a41b4314a8ee5524007597

Read previously:
- TfaTracker.java
- TfaRoom.java
- TfaOcellus.java
- Recorded raid fixtures from earlier repository history

Independent reference:
https://github.com/blert-io/plugin/tree/307918e840c89e97e09271c1edd04fd0f8aa81cf/src/main/java/io/blert/challenges/tfa

Important files:
- ArchiveChallenge.java
- bosses/BossDataTracker.java

### Encounter mapping

| Stage | Possible encounters |
| --- | --- |
| 1 | Archive Guardian |
| 2 | Ezekiel or Bork |
| 3 | Moia or Dreadnoth the Jellied |
| 4 | The Dagon'hai or Xarth |
| 5 | Ocellus |

Blert BossDataTracker.java lines 47-60 independently confirms all
eight encounter names, including Ezekiel, Moia and The Dagon'hai.

The current TfaRoom.java already covers these names and additional
aliases. Keep them.

There are eight possible route combinations using five segments.

Sample file: samples/TheFracturedArchive.lss

Segment order matters. Segment names are currently informational.

### Timing messages

Use live GAMEMESSAGE events.

Start:
    Challenge started: Archive Guardian.

Room completion:
    Challenge complete: <room>. Duration: <time>. Total: <time>

Final fallback:
    The Fractured Archive: Total completion time: <time>

Failure:
    You failed to survive the Fractured Archive.

Abandon:
    You abandon the raid and leave the Fractured Archive.

Both failure messages are independently corroborated by Blert
ArchiveChallenge.java lines 85-88 and TfaTracker.java lines 108-109.

Strip formatting tags, normalise apostrophes and whitespace,
accept fractional seconds, hours and personal-best suffixes.

Use integer milliseconds.

### Critical timing decision

The server's cumulative Total is authoritative for Game Time.

Example from the first real recorded raid:

- Guardian total = 2:09.60
- Bork duration = 2:51.60
- Bork total = 5:15.60

Adding room durations produces 5:01.20, losing 14.40 seconds.
Never calculate cumulative splits by simply adding room durations.

The recorded final time is 28:04.80.

### Existing fixture limitations

File:
src/test/resources/com/raidautosplitter/detection/tfa-recorded-raids.json

Eight completed real raids, two each for teams of 3, 4, 5 and 6.

All eight follow the SAME route:

Guardian -> Bork -> Dreadnoth -> Xarth -> Ocellus

The other route combinations are covered by synthetic tests.
Collect real examples of alternate encounters, wipes and abandonments.

### Additional detection research

Blert ArchiveChallenge.java provides useful reference signals:

- TFA_CLIENT_PARTYSTATUS = 16386
- TFA_PREFERRED_MODE = 16382
- TFA_CLIENT_SPECTATE_MODE = 16405
- TFA_CLIENT_SKIP_PHASE_MODE = 16407
- Raid timer client script ID 10036

Blert treats party states 0/1/2 as no party, in party and raid started.
Its timer script supplies overall ticks and whether timing is stopped.

These are candidate additional safeguards requiring live validation.
Prefer current RuneLite gameval constants.

Blert distinguishes practice, spectators and late joins.
Consider these when hardening TFA detection.

Do not start timing merely because someone enters the instance.
Preserve the Guardian start trigger.

Do not replay historical chat to LiveSplit. The upstream tracker
supports historical recovery for statistics, which is unsuitable
for issuing live timer commands.

Avoid treating loading screens, temporary HUD disappearance or
disconnects as confirmed raid abandonment.

### Future Ocellus phase timing

TfaOcellus.java demonstrates client-observed phase timing using game
ticks, NPC transitions and animations. These timings are estimates
between observed boundaries.

Keep phase timing separate from authoritative server room totals.
Defer optional phase splits until explicitly requested.

## 5. LiveSplit protocol

Verified against LiveSplit 1.8.37 source.

https://github.com/LiveSplit/LiveSplit/tree/1.8.37/src/LiveSplit.Core

Key files:
- Server/CommandServer.cs
- Server/WsConnection.cs
- Model/TimerModel.cs
- Model/LiveSplitState.cs

Default endpoint:
ws://127.0.0.1:16834/livesplit

Use LiveSplit's built-in WebSocket server.
No standalone legacy server component required.

One text frame per command. No CRLF for WebSocket commands.

Supported commands relevant to this project:

    getcurrenttimerphase
    getsplitindex
    getattemptcount
    getcurrentgametime
    getcurrentsplitname
    getcustomvariablevalue
    switchto gametime
    starttimer
    setgametime 0:00:00.000
    pausegametime
    unpausegametime
    split
    skipsplit
    reset

There is no initgametime or dedicated finish command in this version.
The last split ends the attempt.

### Start sequence

1. Query phase, segment index and attempt count.
2. Determine whether it is safe to start.
3. Reset a previous owned attempt when appropriate.
4. Optionally switchto gametime.
5. Send starttimer.
6. Set Game Time to zero.
7. Check Running state at index zero.
8. Associate the attempt count with the current raid and run ID.

Starting increments the attempt count and clears Game Time
initialisation. Set Game Time after starting.

### Accurate split sequence

    pausegametime
    setgametime H:MM:SS.fff
    split
    unpausegametime

This freezes Game Time while the split is recorded.
Game Time pausing is distinct from manually pausing the timer.

When no authoritative cumulative time exists, send a normal split
without inventing a server time.

### Reliability

- Mutation commands have no positive acknowledgement.
- Successful WebSocket send means queued for transmission.
- Query replies are ordered.
- Current query timeout is 2 seconds.
- Current reconnect delays are 1, 2 and 5 seconds.
- Bind each decision to one socket session.
- Never replay missed commands after reconnecting.
- Never use blind startorsplit for normal operation.
- Do not start late after missing the raid start.
- Ignore an already manually split segment.
- Respect manual resets, restarts and pauses.
- Use skipsplit to maintain alignment after missed segments.
- Finish at most once.

Server reset calls TimerModel.Reset(true).
This updates attempt history in memory without a save dialog.
It does not establish that the user's .lss file was saved to disk.

## 6. Recommended hardening before expanding

These are research findings and proposed priorities.
Implement only when requested.

### A. Protect unrelated LiveSplit attempts

SplitController.onRunStarted currently resets any timer whose
phase is not NOT_RUNNING.

This includes unrelated running or paused manual attempts,
even when Reset on failure is disabled.

Distinguish a previous plugin-owned attempt from an unrelated timer.
Preserve rapid retries for owned attempts.

Existing test:
startResetsAnUnfinishedAttemptEvenWithoutAutoReset

Add separate tests covering owned retries and unrelated attempts.
Do not silently change the intended retry workflow.

### B. Validate the selected splits file

Currently an incorrect segment count can end a run early or leave
it running after the final encounter.

LiveSplit 1.8.37 has no obvious segment-count query in CommandServer.
getcurrentsplitname returns "-" while idle.

Possible future solution:
Explicit raid selection or a custom metadata marker in approved
.lss templates, queried through getcustomvariablevalue.

Validate marker persistence in real LiveSplit before relying on it.

### C. Connection loss and delayed events

The four-command Game Time sequence is not atomic.
A connection loss after pausegametime could leave the clock frozen.

Test disconnection after every command boundary.
Avoid replaying commands into a different attempt.

Events enter an executor before the connectivity check.
Test delayed events crossing reconnects or configuration changes.
Consider a connection-generation identifier.

### D. Unknown encounters

TfaDetector currently permits an unknown middle encounter as the
next expected stage.

This is useful for unexpected names but can misalign a run after
a missed encounter. Add regression tests before changing behaviour.

### E. Local connection scope

The default endpoint is loopback, although host is configurable.
Keep communications local unless deliberately expanding the scope.

## 7. Chambers of Xeric Challenge Mode

The existing CoX Auto Splitter proves the detection approach is
practical. Its source code and Plugin Hub revision were inspected.

Repository:
https://github.com/SkyBouncer/cmAutoSplitter/tree/ee9c47922f770945d0136491e50e18f6f968b278

Main source:
src/main/java/sky/cmAutoSplitter/CoxCMAutoSplitter.java

Helper:
src/main/java/sky/cmAutoSplitter/CoxUtil.java

Both the installed plugin and upstream source were examined.

### Detection map

| Source lines | Mechanism |
| --- | --- |
| 69-100 | Raid clock, instance and barrier collision checks |
| 102-121 | Floor completions and Olm final stand |
| 125-167 | Room obstacles and encounter objects |
| 169-175 | Olm phase object despawn |
| 177-192 | Optional Ice Demon pop |
| 194-206 | Raid start and optional reset |
| 208-224 | Legacy timer commands and raid clock |

Relevant RuneLite VarbitID constants:

- RAIDS_CLIENT_PROGRESS = 5425
- RAIDS_CLIENT_INDUNGEON = 5432
- RAIDS_CHALLENGE_MODE = 6385
- RAIDS_TIMER = 6386

The existing splitter uses progress transition 0 -> 1 for start.
Validate CM and dungeon state before accepting events.

RuneLite core reference:
https://github.com/runelite/runelite/blob/master/runelite-client/src/main/java/net/runelite/client/plugins/raids/RaidsPlugin.java

Its FRIENDSCHATNOTIFICATION handling recognises:

- The raid has begun!
- level complete!
- Congratulations - your raid is complete!

Use stripped text and a confirmed raid context.
Deduplicate overlapping varbit and chat signals.

### Room completion

Existing splitter tracks spawned barriers, maps instance template
chunks to rooms with CoxUtil.getroom_type(), then observes when
the collision flag 0x100 clears at tracked barrier coordinates.

Reference object IDs from the existing source:

- 26209 - Shamans, Thieving, Guardians
- 29741 - Mystics
- 29749 - Tightrope
- 29753 through 29757 - Crabs
- 29876 - Ice Demon
- 30016 - Vasa
- 30017 - Tekton and Vanguards
- 30018 - Muttadiles
- 30070 - Vespula
- 29881 - Olm phase object
- 30013 - Optional Muttadile tree event
- Graphics 188 - Optional Ice Demon pop

Resolve current gameval constants before implementing.

Track only relevant objects. Guard against scene unloads,
instance changes, duplicate spawns and stale barrier locations.

### Expected CM segmentation

Existing plugin README order:

1. Tekton
2. Crabs
3. Ice Demon
4. Shamans
5. Upper floor
6. Vanguards
7. Thieving
8. Vespula
9. Rope
10. Middle floor
11. Guardians
12. Vasa
13. Mystics
14. Muttadiles
15. Lower floor
16. Olm P1
17. Olm P2
18. Olm P3
19. Done

Raid start starts the timer.
Ice pop and tree cut are optional extra splits.

Confirm event order with real CM recordings before finalising
a template. A simpler floor-only mode is also feasible.

Olm's final stand message indicates a phase transition.
Require positive raid completion evidence for the finish.
Do not treat arbitrary object despawns as victory.

### Implementation recommendation

Create detection/cox/CoxDetector.java using existing RaidDetector
and RaidEventSink interfaces.

Keep the existing WebSocket transport and SplitController.
The older plugin uses raw TCP and blind startorsplit writes.
Do not import that transport design.

Disable competing autosplitters during testing to avoid double splits.

The existing CoX source is BSD-2-Clause and credits De0's CoX Timers.
Preserve all applicable notices if adapting source.

## 8. Theatre of Blood - future research

Strongest reference:
https://github.com/blert-io/plugin/tree/307918e840c89e97e09271c1edd04fd0f8aa81cf/src/main/java/io/blert/challenges/tob

Files inspected:
- TheatreChallenge.java
- rooms/RoomDataTracker.java
- rooms/Room.java

Fixed encounter sequence:

1. The Maiden of Sugadinti
2. The Pestilent Bloat
3. The Nylocas
4. Sotetseg
5. Xarpus
6. The Final Challenge (Verzik)

Relevant signals:

- TOB_CLIENT_PARTYSTATUS = 6440
- TOB_CLIENT_WAVEPROGRESS_TYPE = 6447
- Mode-specific entry messages
- Wave completion messages with duration
- Theatre of Blood completion time
- Theatre of Blood total completion time

Blert distinguishes challenge time from overall time.
Choose the intended timing category explicitly before implementation.

Additional reference:
https://github.com/Divine-Dream/overall-timer-tob/tree/ec70b2d48794b0ecb0b6f240c029b08fdd196a92

OverallTimerTobPlugin.java detects Maiden gate crossing and
Verzik despawn. These are supplementary signals requiring guards.

Support normal, hard and entry modes through shared detection where
appropriate. Verify wipe and spectator handling independently.

## 9. Tombs of Amascut - future research

Source inspected:
https://github.com/sreilly64/TombsOfAmascutStats/tree/2dc8a8ebf350b4a09e8f98b3a58b6064f4e1abfd

File:
src/main/java/rr/raids/tombsofamascutstats/TombsOfAmascutStatsPlugin.java

Lines 108-121 and 242 onward establish game-message detection for:

- Ba-Ba
- Kephri
- Akkha
- Zebak
- The Wardens

The reference uses stripped GAMEMESSAGE text and checks that
the player is inside ToA.

It recognises challenge starts, completions and Warden transitions.

TOA_CLIENT_PARTYSTATUS = 14345 is an additional candidate signal.

Route order is variable. Decide between ordinal path segments and
route-specific templates before implementation.

Do not assume room duration equals cumulative raid time.
Collect real fixtures for puzzle rooms, deaths, retries, invocations
and final completion.

## 10. Shared architecture for future raids

For each new raid:

1. Add the RaidType.
2. Create an independent detector and parser where appropriate.
3. Emit existing normalised RaidEvents.
4. Add enable/disable configuration and lifecycle registration.
5. Provide matching sample .lss templates.
6. Add deterministic event replay fixtures.
7. Test manual overrides, duplicates, reconnects and failures.

Preserve one active timer owner.

Use raid type, unique run ID, zero-based segment index and
LiveSplit attempt count to prevent stale event interference.

Use -1 for unknown timing values.
Never fabricate authoritative cumulative times.

## 11. QuickRetry compatibility

QuickRetry is a separate project outside this repository.

QuickRetry currently observes LiveSplit over TCP and uses OBS
recording duration for video positioning.

LiveSplit 1.8.37 exposes TCP and WebSocket as alternative network
server modes. Do not assume they can both occupy the same port.

LiveSplit also implements a Windows named pipe:

    \\.\pipe\LiveSplit

CommandServer.cs lines 68-73 and 159-162 establish the separate
named-pipe implementation.

Recommended future integration:
- RuneLite autosplitter controls LiveSplit over WebSocket.
- QuickRetry observes LiveSplit through the named pipe.
- QuickRetry retains optional TCP compatibility.

Validate simultaneous operation before relying on this arrangement.

Node reference:
https://nodejs.org/api/net.html#ipc-support

Do not modify QuickRetry, Stream Deck, OBS or profiles as part
of ordinary autosplitter implementation.

## 12. RuneLite development constraints

Follow the project's existing AGENTS.md.

- Maintain Java 11 compatibility.
- Use injected OkHttp and Gson.
- Prefer gameval constants.
- Keep blocking IO off the client thread.
- Avoid reflection, JNI and JNA.
- Cancel scheduled tasks and listeners on shutdown.
- Use Filepath for plugin file operations.
- Avoid unnecessary external dependencies and telemetry.
- Avoid high-frequency INFO logging.
- Preserve LICENSE and THIRD-PARTY-NOTICES.md.
- Never automate RuneScape input.

Official references:

https://github.com/runelite/plugin-hub
https://github.com/runelite/runelite/wiki/Rejected-or-Rolled-Back-Features
https://secure.runescape.com/m=news/third-party-client-guidelines?oldschool=1

## 13. Remaining milestone 1 acceptance checks

The project owner must verify these with real RuneLite and LiveSplit:

- Connection established before Guardian starts.
- Exactly five ordered segments.
- Game Time equals each reported cumulative Total.
- Final Ocellus and total messages produce one finish.
- Alternate encounter names work.
- Guardian wipe and confirmed abandonment behave correctly.
- Reset on failure works both enabled and disabled.
- Death and respawn do not generate false resets.
- Practice and spectator behaviour is appropriate.
- Enabling mid-raid never starts late.
- Manual split, undo, pause, reset and restart are respected.
- Disconnecting never causes historical commands to replay.
- Closing and reopening LiveSplit reconnects cleanly.
- Rapid retries preserve the correct attempt history.

## 14. Working agreement

Prioritise the owner's current requested milestone.

Do not independently expand scope, repeat the external research,
rewrite working architecture or begin publishing the plugin.

If a new research dependency arises, identify the specific question
so ChatGPT can investigate it separately.

Keep responses concise and distinguish automated test results
from behaviour that still requires in-game verification.