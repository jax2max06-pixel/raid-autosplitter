/*
 * Copyright (c) 2026, Raid Auto Splitter contributors
 * SPDX-License-Identifier: BSD-2-Clause (see LICENSE)
 */
package com.raidautosplitter.livesplit;

import java.util.Locale;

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

	private LiveSplitCommands()
	{
	}

	/** {@code setgametime} with LiveSplit's invariant {@code h:mm:ss.fff} format. */
	public static String setGameTime(long millis)
	{
		return "setgametime " + formatTime(millis);
	}

	static String formatTime(long millis)
	{
		long value = Math.max(0, millis);
		return String.format(Locale.ROOT, "%d:%02d:%02d.%03d",
			value / 3_600_000L, value / 60_000L % 60, value / 1000L % 60, value % 1000L);
	}
}
