/*
 * Copyright (c) 2026, Raid Auto Splitter contributors
 * SPDX-License-Identifier: BSD-2-Clause (see LICENSE)
 */
package com.raidautosplitter.livesplit;

/** LiveSplit's timer phase, as answered by {@code getcurrenttimerphase}. */
public enum TimerPhase
{
	NOT_RUNNING("NotRunning"),
	RUNNING("Running"),
	ENDED("Ended"),
	PAUSED("Paused");

	private final String wireName;

	TimerPhase(String wireName)
	{
		this.wireName = wireName;
	}

	public static TimerPhase parse(String text) throws LiveSplitException
	{
		for (TimerPhase phase : values())
		{
			if (phase.wireName.equals(text))
			{
				return phase;
			}
		}
		throw new LiveSplitException("Unexpected timer phase from LiveSplit: " + text);
	}
}
