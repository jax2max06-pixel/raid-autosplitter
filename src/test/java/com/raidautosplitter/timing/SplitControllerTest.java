/*
 * Copyright (c) 2026, Raid Auto Splitter contributors
 * SPDX-License-Identifier: BSD-2-Clause (see LICENSE)
 */
package com.raidautosplitter.timing;

import com.raidautosplitter.detection.RaidEvent;
import com.raidautosplitter.detection.RaidType;
import com.raidautosplitter.testing.FakeLiveSplit;
import com.raidautosplitter.testing.FakeLiveSplit.Phase;
import com.raidautosplitter.testing.InMemoryLiveSplitClient;
import com.raidautosplitter.testing.TestTimerSettings;
import java.util.List;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public class SplitControllerTest
{
	/** Server cumulative times for the five segments of a recorded raid. */
	private static final long[] TOTALS = {129_600L, 315_600L, 508_200L, 792_600L, 1_684_800L};
	private static final long RUN = 7L;

	private final FakeLiveSplit liveSplit = new FakeLiveSplit(5);
	private final InMemoryLiveSplitClient client = new InMemoryLiveSplitClient(liveSplit);
	private final TestTimerSettings settings = new TestTimerSettings();
	private SplitController controller;

	@Before
	public void setUp()
	{
		controller = new SplitController(client, settings, Runnable::run);
	}

	@After
	public void liveSplitAcceptedEveryCommand()
	{
		assertEquals(List.of(), liveSplit.errors());
	}

	@Test
	public void fullRunSyncsGameTimeExactlyAndFinishesOnce()
	{
		start();
		for (int segment = 0; segment < 5; segment++)
		{
			// Real time drifts from the server's time; game time must not.
			liveSplit.advance(TOTALS[segment] - (segment == 0 ? 0 : TOTALS[segment - 1]) + 1_234L);
			split(segment);
		}

		assertEquals(Phase.Ended, liveSplit.phase());
		for (int segment = 0; segment < 5; segment++)
		{
			assertEquals(Long.valueOf(TOTALS[segment]), liveSplit.splitGameTime(segment));
		}
		assertEquals(Long.valueOf(TOTALS[4]), liveSplit.currentGameTime());
		assertEquals(5, liveSplit.count("split"));
		assertEquals(1, liveSplit.count("starttimer"));
		assertEquals("GameTime", liveSplit.timingMethod());
		assertFalse(liveSplit.isGameTimePaused());
		assertEquals(List.of("switchto gametime", "starttimer", "setgametime 0:00:00.000",
			"pausegametime", "setgametime 0:02:09.600", "split", "unpausegametime"), liveSplit.actions().subList(0, 7));
	}

	@Test
	public void gameTimeKeepsRunningBetweenSplits()
	{
		start();
		split(0);
		liveSplit.advance(10_000L);

		assertTrue(liveSplit.currentGameTime() >= TOTALS[0] + 10_000L);
		assertFalse(liveSplit.isGameTimePaused());
	}

	@Test
	public void repeatedFinalEventFinishesOnlyOnce()
	{
		start();
		for (int segment = 0; segment < 5; segment++)
		{
			split(segment);
		}
		controller.handle(split(4, TOTALS[4]));
		liveSplit.userUndo();
		controller.handle(split(4, TOTALS[4]));

		assertEquals(5, liveSplit.count("split"));
		assertEquals(Phase.Running, liveSplit.phase());
	}

	@Test
	public void duplicateSplitEventsSplitOnce()
	{
		start();
		split(0);
		split(0);
		split(1);
		split(1);

		assertEquals(2, liveSplit.count("split"));
		assertEquals(2, liveSplit.splitIndex());
	}

	@Test
	public void startResetsAFinishedAttemptSoLiveSplitSavesIt()
	{
		start();
		for (int segment = 0; segment < 5; segment++)
		{
			split(segment);
		}
		controller.handle(RaidEvent.runStarted(RaidType.TFA, RUN + 1));

		assertEquals(Phase.Running, liveSplit.phase());
		assertEquals(2, liveSplit.attemptCount());
		assertEquals(1, liveSplit.history().size());
		assertTrue(liveSplit.history().get(0).completed);
		assertEquals(Long.valueOf(TOTALS[4]), liveSplit.history().get(0).gameTimes.get(4));
	}

	@Test
	public void startResetsAnUnfinishedAttemptEvenWithoutAutoReset()
	{
		start();
		split(0);
		controller.handle(RaidEvent.failed(RaidType.TFA, RUN));
		assertEquals(Phase.Running, liveSplit.phase());

		controller.handle(RaidEvent.runStarted(RaidType.TFA, RUN + 1));
		assertEquals(Phase.Running, liveSplit.phase());
		assertEquals(0, liveSplit.splitIndex());
		assertEquals(2, liveSplit.attemptCount());
		assertFalse(liveSplit.history().get(0).completed);
	}

	@Test
	public void autoStartDisabledLeavesLiveSplitAlone()
	{
		settings.autoStart = false;
		controller.handle(RaidEvent.runStarted(RaidType.TFA, RUN));
		split(0);

		assertEquals(List.of(), liveSplit.received());
		assertEquals(Phase.NotRunning, liveSplit.phase());
	}

	@Test
	public void autoSplitDisabledOnlyStarts()
	{
		settings.autoSplit = false;
		start();
		split(0);
		split(4);

		assertEquals(0, liveSplit.count("split"));
		assertEquals(Phase.Running, liveSplit.phase());
	}

	@Test
	public void withoutGameTimeSyncNoGameTimeCommandsAreSent()
	{
		settings.syncGameTime = false;
		start();
		split(0);

		assertEquals(List.of("starttimer", "split"), liveSplit.actions());
		assertEquals("RealTime", liveSplit.timingMethod());
	}

	@Test
	public void timingMethodIsLeftAloneWhenSwitchingIsDisabled()
	{
		settings.switchToGameTime = false;
		start();
		split(0);

		assertEquals("RealTime", liveSplit.timingMethod());
		assertEquals(Long.valueOf(TOTALS[0]), liveSplit.splitGameTime(0));
	}

	@Test
	public void manualResetLeavesTheRestOfTheRaidAlone()
	{
		start();
		split(0);
		liveSplit.userReset();
		split(1);
		split(2);
		controller.handle(RaidEvent.failed(RaidType.TFA, RUN));

		assertEquals(Phase.NotRunning, liveSplit.phase());
		assertEquals(1, liveSplit.count("split"));
		assertEquals(0, liveSplit.count("reset"));
	}

	@Test
	public void manualResetAndRestartIsDetectedByTheAttemptCount()
	{
		start();
		split(0);
		liveSplit.userReset();
		liveSplit.userStart();
		split(1);
		split(4);

		assertEquals(Phase.Running, liveSplit.phase());
		assertEquals(0, liveSplit.splitIndex());
		assertEquals(1, liveSplit.count("split"));
		assertEquals(0, liveSplit.count("skipsplit"));
	}

	@Test
	public void aSegmentTheUserAlreadySplitIsNotSplitAgain()
	{
		start();
		liveSplit.advance(5_000L);
		liveSplit.userSplit();
		split(0);
		assertEquals(0, liveSplit.count("split"));
		assertEquals(1, liveSplit.splitIndex());

		split(1);
		assertEquals(1, liveSplit.count("split"));
		assertEquals(Long.valueOf(TOTALS[1]), liveSplit.splitGameTime(1));
	}

	@Test
	public void anUndoneSplitIsNotRedoneAndLaterSegmentsStayAligned()
	{
		start();
		split(0);
		liveSplit.userUndo();
		assertEquals(0, liveSplit.splitIndex());

		split(1);
		assertNull(liveSplit.splitGameTime(0));
		assertEquals(Long.valueOf(TOTALS[1]), liveSplit.splitGameTime(1));
		assertEquals(2, liveSplit.splitIndex());
		assertEquals(1, liveSplit.count("skipsplit"));
		assertEquals(2, liveSplit.count("split"));
	}

	@Test
	public void undoingTheFinishDoesNotTriggerAnotherFinish()
	{
		start();
		for (int segment = 0; segment < 5; segment++)
		{
			split(segment);
		}
		liveSplit.userUndo();
		split(4);

		assertEquals(Phase.Running, liveSplit.phase());
		assertEquals(5, liveSplit.count("split"));
	}

	@Test
	public void noSplitIsSentWhileLiveSplitIsPaused()
	{
		start();
		liveSplit.advance(1_000L);
		liveSplit.userPause();
		split(0);

		assertEquals(Phase.Paused, liveSplit.phase());
		assertEquals(0, liveSplit.splitIndex());
		assertEquals(0, liveSplit.count("split"));
	}

	@Test
	public void finishingManuallyPreventsASecondFinish()
	{
		start();
		for (int segment = 0; segment < 4; segment++)
		{
			split(segment);
		}
		liveSplit.userSplit();
		assertEquals(Phase.Ended, liveSplit.phase());

		split(4);
		assertEquals(4, liveSplit.count("split"));
	}

	@Test
	public void autoResetResetsOnConfirmedFailure()
	{
		settings.autoReset = true;
		start();
		split(0);
		controller.handle(RaidEvent.failed(RaidType.TFA, RUN));

		assertEquals(Phase.NotRunning, liveSplit.phase());
		assertEquals(1, liveSplit.count("reset"));
	}

	@Test
	public void autoResetResetsOnAbandonment()
	{
		settings.autoReset = true;
		start();
		controller.handle(RaidEvent.abandoned(RaidType.TFA, RUN));

		assertEquals(Phase.NotRunning, liveSplit.phase());
	}

	@Test
	public void withoutAutoResetAFailedRunStaysOnScreen()
	{
		start();
		split(0);
		controller.handle(RaidEvent.failed(RaidType.TFA, RUN));
		split(1);

		assertEquals(Phase.Running, liveSplit.phase());
		assertEquals(0, liveSplit.count("reset"));
		assertEquals(1, liveSplit.count("split"));
	}

	@Test
	public void autoResetLeavesAnAttemptTheUserRestartedAlone()
	{
		settings.autoReset = true;
		start();
		liveSplit.userReset();
		liveSplit.userStart();
		controller.handle(RaidEvent.failed(RaidType.TFA, RUN));

		assertEquals(Phase.Running, liveSplit.phase());
		assertEquals(0, liveSplit.count("reset"));
	}

	@Test
	public void eventsForAnotherRunAreIgnored()
	{
		start();
		controller.handle(RaidEvent.split(RaidType.TFA, RUN - 1, 0, "old", 1, TOTALS[0], false));
		controller.handle(RaidEvent.failed(RaidType.TFA, RUN - 1));

		assertEquals(0, liveSplit.count("split"));
		assertEquals(Phase.Running, liveSplit.phase());
	}

	@Test
	public void splitsWhileDisconnectedAreDroppedAndNeverReplayed()
	{
		start();
		split(0);
		client.disconnect();
		split(1);
		client.reconnect();
		assertEquals(1, liveSplit.count("split"));
		int receivedBefore = liveSplit.received().size();

		split(2);
		List<String> after = liveSplit.received().subList(receivedBefore, liveSplit.received().size());
		assertEquals(1, after.stream().filter("skipsplit"::equals).count());
		assertEquals(1, after.stream().filter("split"::equals).count());
		assertNull(liveSplit.splitGameTime(1));
		assertEquals(Long.valueOf(TOTALS[2]), liveSplit.splitGameTime(2));
	}

	@Test
	public void aConnectionDropMidDecisionAbandonsTheRestWithoutReplay()
	{
		start();
		// The snapshot (3 queries) and "pausegametime" arrive, then the connection drops.
		client.dropAfter(4);
		split(0);
		assertEquals(0, liveSplit.count("split"));
		assertTrue(liveSplit.isGameTimePaused());

		client.reconnect();
		assertEquals(0, liveSplit.count("split"));

		split(1);
		assertEquals(1, liveSplit.count("split"));
		assertEquals(Long.valueOf(TOTALS[1]), liveSplit.splitGameTime(1));
		assertFalse(liveSplit.isGameTimePaused());
	}

	@Test
	public void aRaidThatStartedWhileDisconnectedIsNotTimed()
	{
		client.disconnect();
		controller.handle(RaidEvent.runStarted(RaidType.TFA, RUN));
		client.reconnect();
		split(0);
		split(4);

		assertEquals(List.of(), liveSplit.actions());
		assertEquals(Phase.NotRunning, liveSplit.phase());
	}

	@Test
	public void finalSplitOnALongerSplitsFileDoesNotEndOrRepeat()
	{
		FakeLiveSplit sixSegments = new FakeLiveSplit(6);
		SplitController longer = new SplitController(new InMemoryLiveSplitClient(sixSegments), settings, Runnable::run);
		longer.handle(RaidEvent.runStarted(RaidType.TFA, RUN));
		for (int segment = 0; segment < 5; segment++)
		{
			longer.handle(split(segment, TOTALS[segment]));
		}
		longer.handle(split(4, TOTALS[4]));

		assertEquals(Phase.Running, sixSegments.phase());
		assertEquals(5, sixSegments.count("split"));
	}

	@Test
	public void eventsAreHandedToTheExecutor()
	{
		List<Runnable> queued = new java.util.ArrayList<>();
		SplitController queuedController = new SplitController(client, settings, queued::add);
		queuedController.onRaidEvent(RaidEvent.runStarted(RaidType.TFA, RUN));

		assertEquals(List.of(), liveSplit.received());
		assertEquals(1, queued.size());
		queued.get(0).run();
		assertEquals(Phase.Running, liveSplit.phase());
	}

	private void start()
	{
		controller.handle(RaidEvent.runStarted(RaidType.TFA, RUN));
		assertEquals(Phase.Running, liveSplit.phase());
	}

	private void split(int segment)
	{
		controller.handle(split(segment, TOTALS[segment]));
	}

	private static RaidEvent split(int segment, long total)
	{
		return RaidEvent.split(RaidType.TFA, RUN, segment, "segment " + segment, -1, total, segment == 4);
	}
}
