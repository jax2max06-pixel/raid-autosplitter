/*
 * Copyright (c) 2026, Raid Auto Splitter contributors
 * SPDX-License-Identifier: BSD-2-Clause (see LICENSE)
 */
package com.raidautosplitter.livesplit;

import java.util.List;

/** LiveSplit's timer state at one moment, read with a single pipelined round trip. */
public final class TimerSnapshot
{
	private final TimerPhase phase;
	private final int splitIndex;
	private final int attemptCount;
	private final String attemptMarker;

	public TimerSnapshot(TimerPhase phase, int splitIndex, int attemptCount, String attemptMarker)
	{
		this.phase = phase;
		this.splitIndex = splitIndex;
		this.attemptCount = attemptCount;
		this.attemptMarker = attemptMarker;
	}

	public static TimerSnapshot read(LiveSplitSession session) throws LiveSplitException
	{
		List<String> answers = session.query(LiveSplitCommands.GET_TIMER_PHASE, LiveSplitCommands.GET_SPLIT_INDEX,
			LiveSplitCommands.GET_ATTEMPT_COUNT, LiveSplitCommands.GET_ATTEMPT_MARKER);
		try
		{
			return new TimerSnapshot(TimerPhase.parse(answers.get(0)), Integer.parseInt(answers.get(1)),
				Integer.parseInt(answers.get(2)), answers.get(3));
		}
		catch (LiveSplitException | NumberFormatException e)
		{
			// Answers are matched by order; an unexpected one means that order can no longer be trusted.
			session.abort("unexpected answers " + answers);
			throw new LiveSplitException("Unexpected answers from LiveSplit: " + answers, e);
		}
	}

	public TimerPhase getPhase()
	{
		return phase;
	}

	/** The index of the segment being timed; -1 when not running, the segment count when ended. */
	public int getSplitIndex()
	{
		return splitIndex;
	}

	/**
	 * Increments every time a run starts. It only tells attempts of one LiveSplit apart: after
	 * reopening LiveSplit without saving, the next attempt gets the same count again.
	 */
	public int getAttemptCount()
	{
		return attemptCount;
	}

	/** The value the plugin last marked an attempt with in this LiveSplit, or {@code -} if none. */
	public String getAttemptMarker()
	{
		return attemptMarker;
	}

	@Override
	public String toString()
	{
		return phase + " at segment " + splitIndex + " (attempt " + attemptCount + ")";
	}
}
