/*
 * Copyright (c) 2026, Raid Auto Splitter contributors
 * SPDX-License-Identifier: BSD-2-Clause (see LICENSE)
 */
package com.raidautosplitter.detection;

/** Receives events from raid detectors. Implementations must not block the calling thread. */
@FunctionalInterface
public interface RaidEventSink
{
	void onRaidEvent(RaidEvent event);
}
