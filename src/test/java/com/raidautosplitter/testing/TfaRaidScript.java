/*
 * Copyright (c) 2026, Raid Auto Splitter contributors
 * SPDX-License-Identifier: BSD-2-Clause (see LICENSE)
 */
package com.raidautosplitter.testing;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import net.runelite.api.ChatMessageType;
import net.runelite.api.events.ChatMessage;

/**
 * Builds the server game messages of one simulated Fractured Archive raid, in the formats
 * captured from real raids (colour tags and both personal-best suffixes).
 */
public final class TfaRaidScript
{
	public static final String GUARDIAN = "Archive Guardian";
	public static final String EZEKIEL = "Ezekiel";
	public static final String BORK = "Bork";
	public static final String MOIA = "Moia";
	public static final String DREADNOTH = "Dreadnoth the Jellied";
	public static final String DAGONHAI = "Dagon'hai Trio";
	public static final String XARTH = "Xarth";
	public static final String OCELLUS = "Ocellus";
	public static final String FAILED = "You failed to survive the Fractured Archive.";
	public static final String ABANDONED = "You abandon the raid and leave the Fractured Archive.";

	/** Encounter durations and gaps between encounters, all multiples of a 600 ms game tick. */
	private static final long[] DURATIONS = {129_600L, 171_600L, 167_400L, 212_400L, 838_200L};
	private static final long[] GAPS = {14_400L, 25_200L, 72_000L, 54_000L};

	public static final class Line
	{
		public final long timestampMillis;
		public final String message;

		Line(long timestampMillis, String message)
		{
			this.timestampMillis = timestampMillis;
			this.message = message;
		}

		public ChatMessage toChatMessage()
		{
			return gameMessage(message, timestampMillis);
		}

		@Override
		public String toString()
		{
			return timestampMillis + " " + message;
		}
	}

	private final List<Line> lines;
	private final long[] cumulativeMillis;
	private final String[] rooms;

	private TfaRaidScript(List<Line> lines, long[] cumulativeMillis, String[] rooms)
	{
		this.lines = Collections.unmodifiableList(lines);
		this.cumulativeMillis = cumulativeMillis;
		this.rooms = rooms;
	}

	/** A full raid through the given middle encounters, starting at {@code startMillis}. */
	public static TfaRaidScript route(long startMillis, String stage2, String stage3, String stage4)
	{
		String[] rooms = {GUARDIAN, stage2, stage3, stage4, OCELLUS};
		List<Line> lines = new ArrayList<>();
		long[] cumulative = new long[rooms.length];
		long roomStart = 0;
		for (int stage = 0; stage < rooms.length; stage++)
		{
			lines.add(new Line(chatTime(startMillis + roomStart), "Challenge started: " + rooms[stage] + "."));
			long roomEnd = roomStart + DURATIONS[stage];
			cumulative[stage] = roomEnd;
			String suffix = stage % 2 == 0 ? " (new personal best)" : ". Personal best: " + time(DURATIONS[stage] - 6_000L);
			lines.add(new Line(chatTime(startMillis + roomEnd), "Challenge complete: " + rooms[stage]
				+ ". Duration: <col=ef1020>" + time(DURATIONS[stage]) + "</col>. Total: <col=ef1020>"
				+ time(roomEnd) + "</col>" + suffix));
			if (stage < GAPS.length)
			{
				roomStart = roomEnd + GAPS[stage];
			}
		}
		long total = cumulative[rooms.length - 1];
		lines.add(new Line(chatTime(startMillis + total),
			"The Fractured Archive: Total completion time: <col=ef1020>" + time(total) + "</col> (new personal best)"));
		return new TfaRaidScript(lines, cumulative, rooms);
	}

	public List<Line> lines()
	{
		return lines;
	}

	/** Lines up to (excluding) the first one containing {@code text}. */
	public List<Line> linesBefore(String text)
	{
		List<Line> before = new ArrayList<>();
		for (Line line : lines)
		{
			if (line.message.contains(text))
			{
				break;
			}
			before.add(line);
		}
		return before;
	}

	/** The line containing {@code text}. */
	public Line line(String text)
	{
		for (Line line : lines)
		{
			if (line.message.contains(text))
			{
				return line;
			}
		}
		throw new IllegalArgumentException("No line contains " + text);
	}

	public long cumulativeMillis(int stageIndex)
	{
		return cumulativeMillis[stageIndex];
	}

	public long totalMillis()
	{
		return cumulativeMillis[cumulativeMillis.length - 1];
	}

	public String room(int stageIndex)
	{
		return rooms[stageIndex];
	}

	public long startMillis()
	{
		return lines.get(0).timestampMillis;
	}

	public long endMillis()
	{
		return lines.get(lines.size() - 1).timestampMillis;
	}

	public static ChatMessage gameMessage(String message, long timestampMillis)
	{
		return new ChatMessage(null, ChatMessageType.GAMEMESSAGE, "", message, null, (int) (timestampMillis / 1000L));
	}

	/** Server times as the game prints them: {@code m:ss.hh}. */
	public static String time(long millis)
	{
		return String.format(Locale.ROOT, "%d:%02d.%02d", millis / 60_000L, millis / 1000L % 60, millis / 10L % 100);
	}

	/** Chat message timestamps have one-second resolution. */
	private static long chatTime(long millis)
	{
		return millis / 1000L * 1000L;
	}
}
