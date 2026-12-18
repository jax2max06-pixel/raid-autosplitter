/*
 * Copyright (c) 2026, Raid Auto Splitter contributors
 * SPDX-License-Identifier: BSD-2-Clause (see LICENSE)
 */
package com.raidautosplitter.detection;

import java.util.Objects;

/**
 * A timing fact reported by a raid detector. Events carry no LiveSplit knowledge: the controller
 * decides which commands, if any, they turn into.
 *
 * <p>Segment indexes are zero-based positions in the raid's splits file. Times are the
 * server-reported values in milliseconds, or {@code -1} when the server did not report them.
 */
public final class RaidEvent
{
	public enum Type
	{
		/** The raid's first timed encounter began. */
		RUN_STARTED,
		/** The server reported a completed segment. */
		SPLIT,
		/** The server confirmed the party failed the raid. */
		RUN_FAILED,
		/** The server confirmed the player abandoned the raid. */
		RUN_ABANDONED
	}

	private final Type type;
	private final RaidType raid;
	private final long runId;
	private final int segmentIndex;
	private final String segmentName;
	private final long segmentMillis;
	private final long cumulativeMillis;
	private final boolean finalSplit;

	private RaidEvent(Type type, RaidType raid, long runId, int segmentIndex, String segmentName,
		long segmentMillis, long cumulativeMillis, boolean finalSplit)
	{
		this.type = Objects.requireNonNull(type);
		this.raid = Objects.requireNonNull(raid);
		this.runId = runId;
		this.segmentIndex = segmentIndex;
		this.segmentName = segmentName;
		this.segmentMillis = segmentMillis;
		this.cumulativeMillis = cumulativeMillis;
		this.finalSplit = finalSplit;
	}

	public static RaidEvent runStarted(RaidType raid, long runId)
	{
		return new RaidEvent(Type.RUN_STARTED, raid, runId, -1, null, -1, 0, false);
	}

	public static RaidEvent split(RaidType raid, long runId, int segmentIndex, String segmentName,
		long segmentMillis, long cumulativeMillis, boolean finalSplit)
	{
		if (segmentIndex < 0)
		{
			throw new IllegalArgumentException("segmentIndex must be >= 0");
		}
		return new RaidEvent(Type.SPLIT, raid, runId, segmentIndex, segmentName, segmentMillis, cumulativeMillis, finalSplit);
	}

	public static RaidEvent failed(RaidType raid, long runId)
	{
		return new RaidEvent(Type.RUN_FAILED, raid, runId, -1, null, -1, -1, false);
	}

	public static RaidEvent abandoned(RaidType raid, long runId)
	{
		return new RaidEvent(Type.RUN_ABANDONED, raid, runId, -1, null, -1, -1, false);
	}

	public Type getType()
	{
		return type;
	}

	public RaidType getRaid()
	{
		return raid;
	}

	/** Identifies one attempt of one raid; it changes every time the raid starts again. */
	public long getRunId()
	{
		return runId;
	}

	public int getSegmentIndex()
	{
		return segmentIndex;
	}

	public String getSegmentName()
	{
		return segmentName;
	}

	public long getSegmentMillis()
	{
		return segmentMillis;
	}

	public long getCumulativeMillis()
	{
		return cumulativeMillis;
	}

	/** True for the split that completes the raid. */
	public boolean isFinalSplit()
	{
		return finalSplit;
	}

	@Override
	public boolean equals(Object o)
	{
		if (this == o)
		{
			return true;
		}
		if (!(o instanceof RaidEvent))
		{
			return false;
		}
		RaidEvent other = (RaidEvent) o;
		return type == other.type && raid == other.raid && runId == other.runId
			&& segmentIndex == other.segmentIndex && segmentMillis == other.segmentMillis
			&& cumulativeMillis == other.cumulativeMillis && finalSplit == other.finalSplit
			&& Objects.equals(segmentName, other.segmentName);
	}

	@Override
	public int hashCode()
	{
		return Objects.hash(type, raid, runId, segmentIndex, segmentName, segmentMillis, cumulativeMillis, finalSplit);
	}

	@Override
	public String toString()
	{
		StringBuilder text = new StringBuilder().append(raid).append(' ').append(type).append(" run=").append(runId);
		if (type == Type.SPLIT)
		{
			text.append(" segment=").append(segmentIndex).append(" (").append(segmentName).append(')')
				.append(" duration=").append(segmentMillis).append("ms total=").append(cumulativeMillis).append("ms");
			if (finalSplit)
			{
				text.append(" final");
			}
		}
		return text.toString();
	}
}
