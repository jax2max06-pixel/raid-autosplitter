/*
 * Copyright (c) 2026, Raid Auto Splitter contributors
 * SPDX-License-Identifier: BSD-2-Clause (see LICENSE)
 */
package com.raidautosplitter.detection.tfa;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import org.junit.Test;

public class TfaChatParserTest
{
	@Test
	public void parsesRecordedCompletionWithPersonalBestSuffix()
	{
		TfaChatEvent event = TfaChatParser.parse("Challenge complete: Archive Guardian. Duration: <col=ef1020>2:09.60</col>."
			+ " Total: <col=ef1020>2:09.60</col>. Personal best: 1:54.60");

		assertNotNull(event);
		assertEquals(TfaChatEvent.Kind.CHALLENGE_COMPLETED, event.kind);
		assertSame(TfaRoom.GUARDIAN, event.room);
		assertEquals(129_600L, event.durationMillis);
		assertEquals(129_600L, event.totalMillis);
	}

	@Test
	public void parsesRecordedCompletionWithNewPersonalBest()
	{
		TfaChatEvent event = TfaChatParser.parse("Challenge complete: Ocellus. Duration: <col=ef1020>13:58.20</col>."
			+ " Total: <col=ef1020>28:04.80</col> (new personal best)");

		assertNotNull(event);
		assertSame(TfaRoom.OCELLUS, event.room);
		assertEquals(838_200L, event.durationMillis);
		assertEquals(1_684_800L, event.totalMillis);
	}

	@Test
	public void parsesTotalCompletionTimeInBothFormats()
	{
		TfaChatEvent pb = TfaChatParser.parse("The Fractured Archive: Total completion time: <col=ef1020>28:04.80</col> (new personal best)");
		TfaChatEvent notPb = TfaChatParser.parse("The Fractured Archive: Total completion time: <col=ef1020>25:34.20</col>. Personal best: 24:10.00");

		assertEquals(TfaChatEvent.Kind.RAID_COMPLETED, pb.kind);
		assertEquals(1_684_800L, pb.totalMillis);
		assertEquals(1_534_200L, notPb.totalMillis);
	}

	@Test
	public void parsesStartsFailuresAndAbandonment()
	{
		TfaChatEvent start = TfaChatParser.parse("Challenge started: Archive Guardian.");
		assertEquals(TfaChatEvent.Kind.CHALLENGE_STARTED, start.kind);
		assertSame(TfaRoom.GUARDIAN, start.room);

		assertEquals(TfaChatEvent.Kind.RAID_FAILED, TfaChatParser.parse("You failed to survive the Fractured Archive.").kind);
		assertEquals(TfaChatEvent.Kind.RAID_ABANDONED,
			TfaChatParser.parse("You abandon the raid and leave the Fractured Archive.").kind);
	}

	@Test
	public void recognisesEveryEncounterAndAlias()
	{
		assertStage(1, TfaRoom.GUARDIAN, "Archive Guardian");
		assertStage(2, TfaRoom.EZEKIEL, "Ezekiel");
		assertStage(2, TfaRoom.BORK, "Bork");
		assertStage(2, TfaRoom.BORK, "Bork & the Smorks");
		assertStage(2, TfaRoom.BORK, "Bork and the Smorks");
		assertStage(3, TfaRoom.MOIA, "Moia");
		assertStage(3, TfaRoom.DREADNOTH, "Dreadnoth the Jellied");
		assertStage(4, TfaRoom.DAGONHAI, "Dagon'hai Trio");
		assertStage(4, TfaRoom.DAGONHAI, "Dagon’hai Elder & monks");
		assertStage(4, TfaRoom.DAGONHAI, "The Dagon'hai");
		assertStage(4, TfaRoom.DAGONHAI, "Dagon'hai Elder and monks");
		assertStage(4, TfaRoom.DAGONHAI, "dagon'hai elder");
		assertStage(4, TfaRoom.XARTH, "Xarth");
		assertStage(5, TfaRoom.OCELLUS, "Ocellus");
	}

	@Test
	public void keepsUnknownEncounterNamesForStageFallback()
	{
		TfaChatEvent event = TfaChatParser.parse("Challenge complete: Some New Boss. Duration: 1:00.00. Total: 9:00.00");
		assertEquals(TfaChatEvent.Kind.CHALLENGE_COMPLETED, event.kind);
		assertNull(event.room);
		assertEquals("Some New Boss", event.roomName);
	}

	@Test
	public void handlesHoursAndNonBreakingSpaces()
	{
		TfaChatEvent event = TfaChatParser.parse("Challenge complete: Ocellus. Duration: 21:00.60. Total: 1:02:03.40");
		assertEquals(3_723_400L, event.totalMillis);
		assertEquals(1_260_600L, event.durationMillis);
		assertEquals(3_723_400L, TfaChatParser.parseTime("1:02:03.4"));
		assertEquals(5_000L, TfaChatParser.parseTime("0:05"));
	}

	@Test
	public void ignoresUnrelatedMessages()
	{
		assertNull(TfaChatParser.parse(null));
		assertNull(TfaChatParser.parse(""));
		assertNull(TfaChatParser.parse("2/3 party members are now ready."));
		assertNull(TfaChatParser.parse("Challenge started: Archive Guardian"));
		assertNull(TfaChatParser.parse("Challenge complete: Ocellus. Duration: soon"));
		assertNull(TfaChatParser.parse("Oh dear, you are dead!"));
	}

	private static void assertStage(int stage, TfaRoom room, String name)
	{
		TfaChatEvent event = TfaChatParser.parse("Challenge complete: " + name + ". Duration: 2:00.00. Total: 5:00.00");
		assertNotNull(name, event);
		assertSame(name, room, event.room);
		assertEquals(name, stage, event.room.stage);
	}
}
