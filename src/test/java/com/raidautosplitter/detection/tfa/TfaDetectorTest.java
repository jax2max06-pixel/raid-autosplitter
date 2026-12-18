/*
 * Copyright (c) 2026, Raid Auto Splitter contributors
 * SPDX-License-Identifier: BSD-2-Clause (see LICENSE)
 */
package com.raidautosplitter.detection.tfa;

import com.raidautosplitter.detection.RaidEvent;
import com.raidautosplitter.detection.RaidType;
import com.raidautosplitter.testing.TfaRaidScript;
import com.raidautosplitter.testing.TfaRaidScript.Line;
import static com.raidautosplitter.testing.TfaRaidScript.BORK;
import static com.raidautosplitter.testing.TfaRaidScript.DAGONHAI;
import static com.raidautosplitter.testing.TfaRaidScript.DREADNOTH;
import static com.raidautosplitter.testing.TfaRaidScript.EZEKIEL;
import static com.raidautosplitter.testing.TfaRaidScript.MOIA;
import static com.raidautosplitter.testing.TfaRaidScript.XARTH;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import net.runelite.api.ChatMessageType;
import net.runelite.api.events.ChatMessage;
import net.runelite.client.eventbus.EventBus;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import org.junit.Before;
import org.junit.Test;

/** Drives the detector with simulated RuneLite chat events through RuneLite's own event bus. */
public class TfaDetectorTest
{
	private static final long T0 = 1_792_650_052_000L;

	private final List<RaidEvent> events = new ArrayList<>();
	private final EventBus eventBus = new EventBus();
	private long now = T0;
	private TfaDetector detector;

	@Before
	public void setUp()
	{
		detector = new TfaDetector(events::add, () -> now);
		eventBus.register(detector);
	}

	@Test
	public void everyRouteStartsSplitsAllFiveStagesAndFinishesOnce()
	{
		String[][] routes = {
			{EZEKIEL, MOIA, DAGONHAI}, {EZEKIEL, MOIA, XARTH}, {EZEKIEL, DREADNOTH, DAGONHAI}, {EZEKIEL, DREADNOTH, XARTH},
			{BORK, MOIA, DAGONHAI}, {BORK, MOIA, XARTH}, {BORK, DREADNOTH, DAGONHAI}, {BORK, DREADNOTH, XARTH},
		};
		long start = T0;
		long previousRun = 0;
		for (String[] route : routes)
		{
			events.clear();
			TfaRaidScript raid = TfaRaidScript.route(start, route[0], route[1], route[2]);
			play(raid.lines());

			assertEquals(String.join("/", route), 6, events.size());
			RaidEvent started = events.get(0);
			assertEquals(RaidEvent.Type.RUN_STARTED, started.getType());
			assertEquals(RaidType.TFA, started.getRaid());
			assertNotEquals(previousRun, started.getRunId());
			previousRun = started.getRunId();
			for (int stage = 0; stage < 5; stage++)
			{
				RaidEvent split = events.get(stage + 1);
				assertEquals(RaidEvent.Type.SPLIT, split.getType());
				assertEquals(started.getRunId(), split.getRunId());
				assertEquals(stage, split.getSegmentIndex());
				assertEquals(raid.cumulativeMillis(stage), split.getCumulativeMillis());
				assertEquals(stage == 4, split.isFinalSplit());
			}
			start = raid.endMillis() + 120_000L;
		}
	}

	@Test
	public void namesTheAlternativeEncounterInEachSplit()
	{
		play(TfaRaidScript.route(T0, BORK, DREADNOTH, DAGONHAI).lines());

		List<String> names = splits().stream().map(RaidEvent::getSegmentName).collect(Collectors.toList());
		assertEquals(List.of("Archive Guardian", "Bork & the Smorks", "Dreadnoth the Jellied", "Dagon'hai Elder & monks", "Ocellus"), names);
	}

	@Test
	public void totalCompletionMessageAfterOcellusDoesNotFinishAgain()
	{
		TfaRaidScript raid = TfaRaidScript.route(T0, EZEKIEL, MOIA, XARTH);
		play(raid.lines());

		assertEquals(1, splits().stream().filter(RaidEvent::isFinalSplit).count());
	}

	@Test
	public void totalCompletionMessageFinishesWhenOcellusCompletionIsMissing()
	{
		TfaRaidScript raid = TfaRaidScript.route(T0, EZEKIEL, MOIA, XARTH);
		for (Line line : raid.lines())
		{
			if (!line.message.startsWith("Challenge complete: Ocellus"))
			{
				play(line);
			}
		}

		RaidEvent last = events.get(events.size() - 1);
		assertTrue(last.isFinalSplit());
		assertEquals(4, last.getSegmentIndex());
		assertEquals(raid.totalMillis(), last.getCumulativeMillis());
		assertEquals(1, splits().stream().filter(RaidEvent::isFinalSplit).count());
	}

	@Test
	public void duplicateAndRepeatedMessagesSplitOnce()
	{
		TfaRaidScript raid = TfaRaidScript.route(T0, EZEKIEL, MOIA, XARTH);
		List<Line> lines = raid.lines();
		for (int i = 0; i < lines.size(); i++)
		{
			Line line = lines.get(i);
			play(line);
			play(line);
			if (line.message.startsWith("Challenge complete: Ezekiel"))
			{
				// The same completion reported again a second later is still the same stage.
				play(line.timestampMillis + 1_000L, line.message);
			}
		}

		assertEquals(1, starts().size());
		assertEquals(5, splits().size());
		assertEquals(List.of(0, 1, 2, 3, 4), splits().stream().map(RaidEvent::getSegmentIndex).collect(Collectors.toList()));
	}

	@Test
	public void completionsWithoutAStartNeverStartARun()
	{
		// e.g. the plugin was enabled half-way through a raid
		TfaRaidScript raid = TfaRaidScript.route(T0, EZEKIEL, MOIA, XARTH);
		play(raid.lines().subList(1, raid.lines().size()));

		assertTrue(events.isEmpty());
	}

	@Test
	public void staleMessagesAreIgnored()
	{
		now = T0 + TfaDetector.MAX_MESSAGE_AGE_MILLIS + 1_000L;
		post(TfaRaidScript.gameMessage("Challenge started: Archive Guardian.", T0));

		assertTrue(events.isEmpty());
	}

	@Test
	public void outOfOrderMessagesAreIgnored()
	{
		TfaRaidScript raid = TfaRaidScript.route(T0, EZEKIEL, MOIA, XARTH);
		play(raid.lines().subList(0, 4));
		Line earlier = raid.lines().get(1);
		post(TfaRaidScript.gameMessage("Challenge complete: Moia. Duration: 2:00.00. Total: 3:00.00", earlier.timestampMillis - 1_000L));

		assertEquals(2, splits().size());
	}

	@Test
	public void onlyServerGameMessagesAreUsed()
	{
		now = T0;
		post(new ChatMessage(null, ChatMessageType.PUBLICCHAT, "Someone", "Challenge started: Archive Guardian.", null, (int) (T0 / 1000)));
		post(new ChatMessage(null, ChatMessageType.CLAN_CHAT, "Someone", "Challenge started: Archive Guardian.", null, (int) (T0 / 1000)));
		post(new ChatMessage(null, ChatMessageType.CONSOLE, "", "Challenge started: Archive Guardian.", null, (int) (T0 / 1000)));

		assertTrue(events.isEmpty());
	}

	@Test
	public void failureEndsTheRunAndLaterCompletionsAreIgnored()
	{
		TfaRaidScript raid = TfaRaidScript.route(T0, EZEKIEL, MOIA, XARTH);
		List<Line> beforeMoia = raid.linesBefore("Challenge complete: Moia");
		play(beforeMoia);
		long failedAt = beforeMoia.get(beforeMoia.size() - 1).timestampMillis + 30_000L;
		play(failedAt, TfaRaidScript.FAILED);
		play(failedAt + 1_000L, TfaRaidScript.FAILED);
		play(failedAt + 2_000L, "Challenge complete: Moia. Duration: 2:00.00. Total: 9:00.00");

		assertEquals(RaidEvent.Type.RUN_FAILED, events.get(events.size() - 1).getType());
		assertEquals(starts().get(0).getRunId(), events.get(events.size() - 1).getRunId());
		assertEquals(1, events.stream().filter(e -> e.getType() == RaidEvent.Type.RUN_FAILED).count());
		assertEquals(2, splits().size());
	}

	@Test
	public void abandoningEndsTheRun()
	{
		TfaRaidScript raid = TfaRaidScript.route(T0, EZEKIEL, MOIA, XARTH);
		play(raid.lines().subList(0, 2));
		play(raid.lines().get(1).timestampMillis + 5_000L, TfaRaidScript.ABANDONED);

		assertEquals(RaidEvent.Type.RUN_ABANDONED, events.get(events.size() - 1).getType());
	}

	@Test
	public void failureOutsideARunIsIgnored()
	{
		play(T0, TfaRaidScript.FAILED);
		play(T0 + 1_000L, TfaRaidScript.ABANDONED);

		assertTrue(events.isEmpty());
	}

	@Test
	public void aNewGuardianStartBeginsANewRun()
	{
		TfaRaidScript first = TfaRaidScript.route(T0, EZEKIEL, MOIA, XARTH);
		play(first.lines().subList(0, 3));
		TfaRaidScript second = TfaRaidScript.route(first.lines().get(2).timestampMillis + 60_000L, BORK, MOIA, XARTH);
		play(second.lines());

		assertEquals(2, starts().size());
		assertNotEquals(starts().get(0).getRunId(), starts().get(1).getRunId());
		List<RaidEvent> secondSplits = splits().stream().filter(e -> e.getRunId() == starts().get(1).getRunId()).collect(Collectors.toList());
		assertEquals(5, secondSplits.size());
	}

	@Test
	public void aSecondGuardianCompletionWithoutAStartStopsTiming()
	{
		TfaRaidScript first = TfaRaidScript.route(T0, EZEKIEL, MOIA, XARTH);
		play(first.lines().subList(0, 2));
		TfaRaidScript second = TfaRaidScript.route(first.lines().get(1).timestampMillis + 60_000L, BORK, MOIA, XARTH);
		play(second.lines().subList(1, second.lines().size()));

		assertEquals(1, starts().size());
		assertEquals(1, splits().size());
	}

	@Test
	public void unknownMiddleEncounterSplitsAsTheNextStage()
	{
		TfaRaidScript raid = TfaRaidScript.route(T0, EZEKIEL, MOIA, XARTH);
		for (Line line : raid.lines())
		{
			play(line.timestampMillis, line.message.replace("Moia", "Moia the Unforeseen"));
		}

		assertEquals(5, splits().size());
		assertEquals(2, splits().get(2).getSegmentIndex());
		assertEquals("Moia the Unforeseen", splits().get(2).getSegmentName());
	}

	@Test
	public void unknownFirstOrLastEncounterIsNotGuessed()
	{
		TfaRaidScript raid = TfaRaidScript.route(T0, EZEKIEL, MOIA, XARTH);
		for (Line line : raid.lines())
		{
			if (!line.message.startsWith("The Fractured Archive"))
			{
				play(line.timestampMillis, line.message.replace("Ocellus", "Ocellus Reborn"));
			}
		}

		assertEquals(4, splits().size());
		assertFalse(splits().stream().anyMatch(RaidEvent::isFinalSplit));
	}

	@Test
	public void aMissedCompletionStillSplitsLaterStagesOnTheirOwnSegments()
	{
		TfaRaidScript raid = TfaRaidScript.route(T0, EZEKIEL, MOIA, XARTH);
		for (Line line : raid.lines())
		{
			if (!line.message.startsWith("Challenge complete: Ezekiel"))
			{
				play(line);
			}
		}

		List<Integer> indexes = splits().stream().map(RaidEvent::getSegmentIndex).collect(Collectors.toList());
		assertEquals(List.of(0, 2, 3, 4), indexes);
	}

	@Test
	public void middleStageStartsEmitNothing()
	{
		TfaRaidScript raid = TfaRaidScript.route(T0, EZEKIEL, MOIA, XARTH);
		play(raid.lines().subList(0, 3));

		assertEquals(List.of(RaidEvent.Type.RUN_STARTED, RaidEvent.Type.SPLIT),
			events.stream().map(RaidEvent::getType).collect(Collectors.toList()));
	}

	@Test
	public void resetForgetsTheRunInProgress()
	{
		TfaRaidScript raid = TfaRaidScript.route(T0, EZEKIEL, MOIA, XARTH);
		play(raid.lines().subList(0, 2));
		detector.reset();
		play(raid.lines().subList(2, raid.lines().size()));

		assertEquals(1, starts().size());
		assertEquals(1, splits().size());
	}

	@Test
	public void unregisteredDetectorReceivesNothing()
	{
		eventBus.unregister(detector);
		play(TfaRaidScript.route(T0, EZEKIEL, MOIA, XARTH).lines());

		assertTrue(events.isEmpty());
	}

	// ---- Repeated Archive Guardian messages --------------------------------------------------

	@Test
	public void aRepeatedGuardianStartDoesNotRestartTheRun()
	{
		TfaRaidScript raid = TfaRaidScript.route(T0, EZEKIEL, MOIA, XARTH);
		for (Line line : raid.lines())
		{
			play(line);
			// Repeated with a new timestamp after every message of the raid, even the last one.
			play(line.timestampMillis + 1_000L, "Challenge started: Archive Guardian.");
			play(line.timestampMillis + 4_000L, "<col=ef1020>Challenge started: Archive Guardian.</col>");
		}

		assertEquals(1, starts().size());
		assertEquals(List.of(0, 1, 2, 3, 4), splitIndexes());
	}

	@Test
	public void aRepeatedGuardianCompletionDoesNotEndTheRun()
	{
		TfaRaidScript raid = TfaRaidScript.route(T0, EZEKIEL, MOIA, XARTH);
		String guardian = raid.line("Challenge complete: Archive Guardian").message;
		for (Line line : raid.lines())
		{
			play(line);
			if (line.timestampMillis > raid.startMillis())
			{
				play(line.timestampMillis + 1_000L, guardian);
			}
		}

		assertEquals(1, starts().size());
		assertEquals(List.of(0, 1, 2, 3, 4), splitIndexes());
		assertEquals(1, splits().stream().filter(RaidEvent::isFinalSplit).count());
	}

	@Test
	public void aRetryRightAfterAFailureOrAbandonmentStartsANewRun()
	{
		play(T0, "Challenge started: Archive Guardian.");
		play(T0 + 5_000L, TfaRaidScript.FAILED);
		play(T0 + 7_000L, "Challenge started: Archive Guardian.");
		play(T0 + 9_000L, TfaRaidScript.ABANDONED);
		play(T0 + 11_000L, "Challenge started: Archive Guardian.");

		assertEquals(3, starts().size());
	}

	@Test
	public void aRetryWithoutAnEndMessageStartsANewRunOnceItIsPossible()
	{
		play(T0, "Challenge started: Archive Guardian.");
		play(T0 + TfaDetector.MIN_RESTART_MILLIS - 1_000L, "Challenge started: Archive Guardian.");
		assertEquals(1, starts().size());

		play(T0 + TfaDetector.MIN_RESTART_MILLIS, "Challenge started: Archive Guardian.");
		assertEquals(2, starts().size());
	}

	@Test
	public void messagesRepeatedFromThePreviousRaidDoNotTouchTheNewOne()
	{
		TfaRaidScript first = TfaRaidScript.route(T0, EZEKIEL, MOIA, XARTH);
		play(first.lines());
		events.clear();
		TfaRaidScript second = TfaRaidScript.route(first.endMillis() + 60_000L, BORK, DREADNOTH, XARTH);
		play(second.lines().subList(0, 2));
		long at = second.lines().get(1).timestampMillis + 1_000L;
		play(at, first.line("Challenge complete: Ezekiel").message);
		play(at, first.line("Challenge complete: Ocellus").message);
		play(at, first.line("Total completion time").message);
		play(second.lines().subList(2, second.lines().size()));

		assertEquals(1, starts().size());
		assertEquals(List.of(0, 1, 2, 3, 4), splitIndexes());
		for (int stage = 0; stage < 5; stage++)
		{
			assertEquals(second.cumulativeMillis(stage), splits().get(stage).getCumulativeMillis());
		}
	}

	// ---- Unknown encounters ------------------------------------------------------------------

	@Test
	public void aRepeatedUnknownEncounterAdvancesOnlyOneStage()
	{
		TfaRaidScript raid = TfaRaidScript.route(T0, "Newcomer", MOIA, XARTH);
		String unknown = raid.line("Challenge complete: Newcomer").message;
		for (Line line : raid.lines())
		{
			play(line);
			if (line.timestampMillis >= raid.line("Challenge complete: Newcomer").timestampMillis)
			{
				play(line.timestampMillis + 1_000L, unknown);
				play(line.timestampMillis + 3_000L, unknown);
			}
		}

		assertEquals(List.of(0, 1, 2, 3, 4), splitIndexes());
		assertEquals("Moia", splits().get(2).getSegmentName());
		assertEquals(raid.cumulativeMillis(2), splits().get(2).getCumulativeMillis());
	}

	@Test
	public void everyMiddleEncounterMayBeUnknownAsLongAsNoneIsMissed()
	{
		TfaRaidScript raid = TfaRaidScript.route(T0, "First", "Second", "Third");
		play(raid.lines());

		assertEquals(List.of(0, 1, 2, 3, 4), splitIndexes());
		assertEquals(raid.cumulativeMillis(3), splits().get(3).getCumulativeMillis());
	}

	@Test
	public void anUnknownEncounterAfterAMissedOneIsNotGuessed()
	{
		TfaRaidScript raid = TfaRaidScript.route(T0, EZEKIEL, "Newcomer", XARTH);
		for (Line line : raid.lines())
		{
			if (!line.message.startsWith("Challenge complete: Ezekiel"))
			{
				play(line);
			}
		}

		// Neither stage 2 nor stage 3 gets the wrong time, and the rest stays on its own segments.
		assertEquals(List.of(0, 3, 4), splitIndexes());
		assertEquals(raid.cumulativeMillis(3), splits().get(1).getCumulativeMillis());
	}

	@Test
	public void anotherRaidsChallengesDoNotAdvanceAnUnfinishedRun()
	{
		TfaRaidScript raid = TfaRaidScript.route(T0, EZEKIEL, MOIA, XARTH);
		play(raid.lines().subList(0, 2));
		// Left without an end message; another raid with the same message format follows. Its times
		// alone would fit right after the Archive Guardian.
		long later = T0 + 1_200_000L;
		play(later, "Challenge started: Some Other Path.");
		play(later + 160_000L, "Challenge complete: Some Other Path. Duration: 2:40.00. Total: 5:00.00");

		assertEquals(List.of(0), splitIndexes());
	}

	private List<Integer> splitIndexes()
	{
		return splits().stream().map(RaidEvent::getSegmentIndex).collect(Collectors.toList());
	}

	private void play(List<Line> lines)
	{
		for (Line line : lines)
		{
			play(line);
		}
	}

	private void play(Line line)
	{
		play(line.timestampMillis, line.message);
	}

	private void play(long timestampMillis, String message)
	{
		now = timestampMillis;
		post(TfaRaidScript.gameMessage(message, timestampMillis));
	}

	private void post(ChatMessage message)
	{
		eventBus.post(message);
	}

	private List<RaidEvent> starts()
	{
		return events.stream().filter(e -> e.getType() == RaidEvent.Type.RUN_STARTED).collect(Collectors.toList());
	}

	private List<RaidEvent> splits()
	{
		return events.stream().filter(e -> e.getType() == RaidEvent.Type.SPLIT).collect(Collectors.toList());
	}
}
