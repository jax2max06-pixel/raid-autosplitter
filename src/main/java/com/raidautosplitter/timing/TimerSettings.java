/*
 * Copyright (c) 2026, Raid Auto Splitter contributors
 * SPDX-License-Identifier: BSD-2-Clause (see LICENSE)
 */
package com.raidautosplitter.timing;

/**
 * The timer behaviour the user chose. Read when an event happens and again right before its
 * commands are sent, so turning an action off applies immediately and turning one on applies from
 * the next event.
 */
public interface TimerSettings
{
	/** Start LiveSplit when a raid begins, resetting the plugin's previous attempt first. */
	boolean autoStart();

	/** Split when the server reports a completed segment. */
	boolean autoSplit();

	/** Reset LiveSplit when the server confirms the raid was failed or abandoned. */
	boolean autoReset();

	/** Set LiveSplit's game time to the server-reported raid time at the start and every split. */
	boolean syncGameTime();

	/** Switch LiveSplit to compare against game time when a run starts (only with game time sync). */
	boolean switchToGameTime();
}
