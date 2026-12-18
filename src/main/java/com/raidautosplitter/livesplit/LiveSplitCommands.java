/*
 * Copyright (c) 2026, Raid Auto Splitter contributors
 * SPDX-License-Identifier: BSD-2-Clause (see LICENSE)
 */
package com.raidautosplitter.livesplit;

import java.util.Locale;
import java.util.UUID;

/**
 * LiveSplit 1.8 command-server commands used by the auto splitter. Only the {@code get*} and
 * {@code ping} commands produce a response.
 */
public final class LiveSplitCommands
{
	public static final String START_TIMER = "starttimer";
	public static final String SPLIT = "split";
	public static final String SKIP_SPLIT = "skipsplit";
	public static final String RESET = "reset";
	public static final String PAUSE_GAME_TIME = "pausegametime";
	public static final String UNPAUSE_GAME_TIME = "unpausegametime";
	public static final String SWITCH_TO_GAME_TIME = "switchto gametime";
	public static final String GET_TIMER_PHASE = "getcurrenttimerphase";
	public static final String GET_SPLIT_INDEX = "getsplitindex";
	public static final String GET_ATTEMPT_COUNT = "getattemptcount";
	public static final String PING = "ping";

	/**
	 * The custom variable that marks an attempt as the plugin's. LiveSplit keeps it with the loaded
	 * splits and never writes it to the splits file, so it is gone once LiveSplit is closed; a reset
	 * keeps it.
	 */
	public static final String ATTEMPT_MARKER_VARIABLE = "raid-auto-splitter-attempt";
	/** Answers {@code -} when the variable is not set. */
	public static final String GET_ATTEMPT_MARKER = "getcustomvariablevalue " + ATTEMPT_MARKER_VARIABLE;

	private LiveSplitCommands()
	{
	}

	/** {@code setgametime} with LiveSplit's invariant {@code h:mm:ss.fff} format. */
	public static String setGameTime(long millis)
	{
		return "setgametime " + formatTime(millis);
	}

	/** {@code setcustomvariable} takes a JSON array; neither the name nor a UUID needs escaping. */
	public static String setAttemptMarker(UUID marker)
	{
		return "setcustomvariable [\"" + ATTEMPT_MARKER_VARIABLE + "\",\"" + marker + "\"]";
	}

	static String formatTime(long millis)
	{
		long value = Math.max(0, millis);
		return String.format(Locale.ROOT, "%d:%02d:%02d.%03d",
			value / 3_600_000L, value / 60_000L % 60, value / 1000L % 60, value % 1000L);
	}
}
