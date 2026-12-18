/*
 * Copyright (c) 2026, Raid Auto Splitter contributors
 * SPDX-License-Identifier: BSD-2-Clause (see LICENSE)
 */
package com.raidautosplitter.detection;

/**
 * Turns RuneLite events for one raid into {@link RaidEvent}s.
 *
 * <p>Detectors are registered on RuneLite's event bus while their raid is enabled, so each one
 * subscribes to exactly the events it needs (chat, varbits, widgets, NPCs...). They must only act
 * on live events and never on chat history, so enabling the plugin can never replay an old raid.
 */
public interface RaidDetector
{
	RaidType raid();

	/** Forgets any run in progress, e.g. when the raid is disabled in the configuration. */
	void reset();
}
