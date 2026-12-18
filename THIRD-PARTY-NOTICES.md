# Third-party notices

## TFA Splits Tracker

Raid Auto Splitter reuses code and test data from
[TFA Splits Tracker](https://github.com/LogicalSoIutions/tfa-splits-tracker)
(plugin-hub commit `6ed81747d53369c983a41b4314a8ee5524007597` and earlier history).

| This project | Derived from |
| --- | --- |
| `src/main/java/com/raidautosplitter/detection/tfa/TfaRoom.java` | `TfaRoom.java` (encounter names, aliases and stage numbers) |
| `src/main/java/com/raidautosplitter/detection/tfa/TfaChatParser.java` | `TfaTracker.java` (chat patterns, failure/abandon messages, `parseTime`) |
| `src/test/resources/com/raidautosplitter/detection/tfa-recorded-raids.json` | `src/test/resources/com/tfasplitstracker/recorded-raids.json` (unaltered recorded server messages, removed from that repository in commit `eae496b`) |

The derived source files carry the notice below in their headers.

```
BSD 2-Clause License

Copyright (c) 2026, Zach (LogicalSoIutions)
All rights reserved.

Redistribution and use in source and binary forms, with or without
modification, are permitted provided that the following conditions are met:

1. Redistributions of source code must retain the above copyright notice, this
   list of conditions and the following disclaimer.

2. Redistributions in binary form must reproduce the above copyright notice,
   this list of conditions and the following disclaimer in the documentation
   and/or other materials provided with the distribution.

THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE LIABLE FOR
ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES
(INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES;
LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND
ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT
(INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
```

## RuneLite example plugin template

The Gradle build, wrapper and `src/test/resources/logback-test.xml` come from
[runelite/example-plugin](https://github.com/runelite/example-plugin).
`logback-test.xml` retains its original BSD 2-Clause notice
(Copyright (c) 2018, Adam).
