/*
 * Copyright (c) 2026, Raid Auto Splitter contributors
 * SPDX-License-Identifier: BSD-2-Clause (see LICENSE)
 */
package com.raidautosplitter.timing;

import com.raidautosplitter.detection.RaidEvent;
import com.raidautosplitter.detection.RaidType;
import com.raidautosplitter.livesplit.LiveSplitCommands;
import com.raidautosplitter.testing.FakeLiveSplit;
import com.raidautosplitter.testing.FakeLiveSplit.Phase;
import com.raidautosplitter.testing.InMemoryLiveSplitClient;
import com.raidautosplitter.testing.TestTimerSettings;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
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
	/** Queries that read the timer once: phase, segment index, attempt count and attempt marker. */
	private static final int SNAPSHOT = 4;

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
		assertEquals(List.of("switchto gametime", "starttimer", "setgametime 0:00:00.000", marking(liveSplit),
			"pausegametime", "setgametime 0:02:09.600", "split", "unpausegametime"), liveSplit.actions().subList(0, 8));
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

		assertEquals(List.of("starttimer", marking(liveSplit), "split"), liveSplit.actions());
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
		// The snapshot and "pausegametime" arrive, then the connection drops.
		client.dropAfter(SNAPSHOT + 1);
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
		List<Runnable> queued = new ArrayList<>();
		SplitController queuedController = new SplitController(client, settings, queued::add);
		queuedController.onRaidEvent(RaidEvent.runStarted(RaidType.TFA, RUN));

		assertEquals(List.of(), liveSplit.received());
		assertEquals(1, queued.size());
		queued.get(0).run();
		assertEquals(Phase.Running, liveSplit.phase());
	}

	// ---- Attempts the plugin did not start ---------------------------------------------------

	@Test
	public void aRunningAttemptTheUserStartedIsLeftAlone()
	{
		settings.autoReset = true;
		liveSplit.userStart();
		liveSplit.advance(60_000L);
		liveSplit.userSplit();

		controller.handle(RaidEvent.runStarted(RaidType.TFA, RUN));
		for (int segment = 0; segment < 5; segment++)
		{
			split(segment);
		}
		controller.handle(RaidEvent.failed(RaidType.TFA, RUN));

		assertEquals(List.of(), liveSplit.actions());
		assertEquals(Phase.Running, liveSplit.phase());
		assertEquals(1, liveSplit.splitIndex());
		assertEquals(1, liveSplit.attemptCount());
	}

	@Test
	public void aPausedAttemptTheUserStartedIsLeftAlone()
	{
		liveSplit.userStart();
		liveSplit.advance(60_000L);
		liveSplit.userPause();

		controller.handle(RaidEvent.runStarted(RaidType.TFA, RUN));
		split(0);

		assertEquals(List.of(), liveSplit.actions());
		assertEquals(Phase.Paused, liveSplit.phase());
		assertEquals(1, liveSplit.attemptCount());
	}

	@Test
	public void anAttemptTheUserRestartedAfterTheRaidIsLeftAlone()
	{
		start();
		split(0);
		controller.handle(RaidEvent.failed(RaidType.TFA, RUN));
		liveSplit.userReset();
		liveSplit.userStart();
		int actions = liveSplit.actions().size();

		controller.handle(RaidEvent.runStarted(RaidType.TFA, RUN + 1));

		assertEquals(actions, liveSplit.actions().size());
		assertEquals(Phase.Running, liveSplit.phase());
		assertEquals(2, liveSplit.attemptCount());
	}

	@Test
	public void timingResumesOnceTheUsersOwnAttemptIsReset()
	{
		liveSplit.userStart();
		controller.handle(RaidEvent.runStarted(RaidType.TFA, RUN - 1));
		liveSplit.userReset();

		start();
		split(0);

		assertEquals(Long.valueOf(TOTALS[0]), liveSplit.splitGameTime(0));
	}

	@Test
	public void rapidRetriesReplaceThePluginsOwnAttempts()
	{
		for (int retry = 0; retry < 4; retry++)
		{
			controller.handle(RaidEvent.runStarted(RaidType.TFA, RUN + retry));
			liveSplit.advance(20_000L);
			// Some retries follow a confirmed failure, others come without any end message.
			if (retry % 2 == 0)
			{
				controller.handle(RaidEvent.failed(RaidType.TFA, RUN + retry));
			}
		}

		assertEquals(4, liveSplit.attemptCount());
		assertEquals(3, liveSplit.count("reset"));
		assertEquals(Phase.Running, liveSplit.phase());
		assertEquals(0, liveSplit.splitIndex());
	}

	@Test
	public void aRetryReplacesThePluginsOwnAttemptEvenIfTheUserPausedIt()
	{
		start();
		liveSplit.advance(20_000L);
		liveSplit.userPause();

		controller.handle(RaidEvent.runStarted(RaidType.TFA, RUN + 1));

		assertEquals(Phase.Running, liveSplit.phase());
		assertEquals(2, liveSplit.attemptCount());
	}

	@Test
	public void aRetryAfterAReconnectionStillReplacesThePluginsOwnAttempt()
	{
		start();
		split(0);
		client.disconnect();
		reconnect();

		controller.handle(RaidEvent.runStarted(RaidType.TFA, RUN + 1));

		assertEquals(2, liveSplit.attemptCount());
		assertEquals(0, liveSplit.splitIndex());
	}

	@Test
	public void aStartThatLiveSplitNeverConfirmedDoesNotClaimTheAttempt()
	{
		// The snapshot and "switchto gametime" arrive, but "starttimer" does not.
		client.dropAfter(SNAPSHOT + 1);
		controller.handle(RaidEvent.runStarted(RaidType.TFA, RUN));
		assertEquals(Phase.NotRunning, liveSplit.phase());
		liveSplit.userStart();
		reconnect();

		split(0);
		controller.handle(RaidEvent.runStarted(RaidType.TFA, RUN + 1));

		assertEquals(Phase.Running, liveSplit.phase());
		assertEquals(1, liveSplit.attemptCount());
		assertEquals(List.of("switchto gametime"), liveSplit.actions());
	}

	@Test
	public void anAttemptStartedAfterLiveSplitWasReopenedIsNotMistakenForThePlugins()
	{
		start();
		client.disconnect();
		// Reopened without saving: the attempt count is back to what it was before the raid.
		FakeLiveSplit reopened = new FakeLiveSplit(5);
		client.reopen(reopened);
		controller.onConnected();
		reopened.userStart();
		assertEquals(liveSplit.attemptCount(), reopened.attemptCount());

		split(0);
		controller.handle(RaidEvent.runStarted(RaidType.TFA, RUN + 1));

		assertEquals(List.of(), reopened.actions());
		assertEquals(1, reopened.attemptCount());
	}

	@Test
	public void anAttemptStartedByHandBeforeTheReconnectionIsNotMistakenForThePlugins()
	{
		settings.autoReset = true;
		start();
		split(0);
		FakeLiveSplit reopened = reopenWithAnAttemptStartedByHand();
		controller.onConnected();

		split(1);
		split(4);
		controller.handle(RaidEvent.failed(RaidType.TFA, RUN));
		controller.handle(RaidEvent.runStarted(RaidType.TFA, RUN + 1));

		assertLeftAlone(reopened);
	}

	@Test
	public void everyCommandChecksTheAttemptItselfWhenItComesBeforeTheReconnectionCheck()
	{
		settings.autoReset = true;
		List<RaidEvent> firstAfterReconnecting = List.of(split(1, TOTALS[1]), split(4, TOTALS[4]),
			RaidEvent.failed(RaidType.TFA, RUN), RaidEvent.abandoned(RaidType.TFA, RUN), RaidEvent.runStarted(RaidType.TFA, RUN + 1));
		for (RaidEvent event : firstAfterReconnecting)
		{
			FakeLiveSplit timer = new FakeLiveSplit(5);
			InMemoryLiveSplitClient connection = new InMemoryLiveSplitClient(timer);
			SplitController splitter = new SplitController(connection, settings, Runnable::run);
			splitter.handle(RaidEvent.runStarted(RaidType.TFA, RUN));
			FakeLiveSplit reopened = new FakeLiveSplit(5);
			reopened.userStart();
			assertEquals(timer.attemptCount(), reopened.attemptCount());
			connection.reopen(reopened);

			splitter.handle(event);

			assertEquals(event.toString(), List.of(), reopened.actions());
			assertEquals(event.toString(), Phase.Running, reopened.phase());
		}
	}

	@Test
	public void anInterruptedGameTimePauseIsNotReleasedInAnAttemptStartedByHand()
	{
		start();
		freezeGameTime();
		FakeLiveSplit reopened = reopenWithAnAttemptStartedByHand();
		// Something else, such as another auto splitter, holds this attempt's game time.
		reopened.process("pausegametime");
		int actions = reopened.actions().size();
		controller.onConnected();
		assertEquals(0, reopened.count("unpausegametime"));
		assertTrue(reopened.isGameTimePaused());

		split(1);
		assertEquals(actions, reopened.actions().size());
		assertEquals(0, reopened.splitIndex());
	}

	@Test
	public void theRunContinuesAfterReconnectingToThePluginsOwnAttempt()
	{
		settings.autoReset = true;
		start();
		for (int segment = 0; segment < 3; segment++)
		{
			split(segment);
			client.disconnect();
			reconnect();
		}

		for (int segment = 0; segment < 3; segment++)
		{
			assertEquals(Long.valueOf(TOTALS[segment]), liveSplit.splitGameTime(segment));
		}
		assertEquals(0, liveSplit.count("skipsplit"));
		controller.handle(RaidEvent.failed(RaidType.TFA, RUN));
		assertEquals(Phase.NotRunning, liveSplit.phase());
	}

	@Test
	public void rapidRetriesEachGetAFreshMarkerEvenAcrossReconnections()
	{
		Set<UUID> markers = new HashSet<>();
		for (int retry = 0; retry < 6; retry++)
		{
			controller.handle(RaidEvent.runStarted(RaidType.TFA, RUN + retry));
			markers.add(UUID.fromString(liveSplit.customVariable(LiveSplitCommands.ATTEMPT_MARKER_VARIABLE)));
			if (retry % 2 == 0)
			{
				client.disconnect();
				reconnect();
			}
		}

		assertEquals(6, markers.size());
		assertEquals(6, liveSplit.attemptCount());
		assertEquals(5, liveSplit.count("reset"));
		assertEquals(Phase.Running, liveSplit.phase());
	}

	@Test
	public void aStartWhoseMarkerCannotBeReadBackIsNotClaimed()
	{
		settings.autoReset = true;
		liveSplit.ignoreCustomVariables();
		start();
		int actions = liveSplit.actions().size();

		split(0);
		controller.handle(RaidEvent.failed(RaidType.TFA, RUN));
		controller.handle(RaidEvent.runStarted(RaidType.TFA, RUN + 1));

		assertEquals(actions, liveSplit.actions().size());
		assertEquals(1, liveSplit.attemptCount());
	}

	@Test
	public void anAttemptWhoseMarkerChangedIsLeftAlone()
	{
		start();
		split(0);
		liveSplit.process(LiveSplitCommands.setAttemptMarker(UUID.randomUUID()));
		int actions = liveSplit.actions().size();

		split(1);
		controller.handle(RaidEvent.runStarted(RaidType.TFA, RUN + 1));

		assertEquals(actions, liveSplit.actions().size());
		assertEquals(1, liveSplit.attemptCount());
	}

	// ---- Host and port changes ---------------------------------------------------------------

	@Test
	public void aRunIsNotContinuedOnAnotherEndpointWithTheSameAttemptCount()
	{
		settings.autoReset = true;
		start();
		split(0);
		FakeLiveSplit other = new FakeLiveSplit(5);
		other.userStart();
		assertEquals(liveSplit.attemptCount(), other.attemptCount());

		client.switchTo(other);
		split(1);
		controller.handle(RaidEvent.failed(RaidType.TFA, RUN));
		controller.handle(RaidEvent.runStarted(RaidType.TFA, RUN + 1));

		assertEquals(List.of(), other.actions());
		assertEquals(Phase.Running, other.phase());
		assertEquals(1, other.attemptCount());
	}

	@Test
	public void ownershipDoesNotReturnWhenTheEndpointIsChangedBack()
	{
		start();
		split(0);
		client.switchTo(new FakeLiveSplit(5));
		client.switchTo(liveSplit);
		controller.onConnected();
		int actions = liveSplit.actions().size();

		split(1);
		controller.handle(RaidEvent.runStarted(RaidType.TFA, RUN + 1));

		assertEquals(actions, liveSplit.actions().size());
		assertEquals(1, liveSplit.attemptCount());
	}

	@Test
	public void aNewRaidIsTimedOnTheNewEndpoint()
	{
		start();
		FakeLiveSplit other = new FakeLiveSplit(5);
		client.switchTo(other);
		controller.onConnected();

		controller.handle(RaidEvent.runStarted(RaidType.TFA, RUN + 1));
		controller.handle(RaidEvent.split(RaidType.TFA, RUN + 1, 0, "segment 0", -1, TOTALS[0], false));

		assertEquals(Long.valueOf(TOTALS[0]), other.splitGameTime(0));
	}

	// ---- Connection loss while syncing game time ---------------------------------------------

	@Test
	public void losingTheConnectionAfterAnySplitCommandNeverLeavesGameTimeFrozen()
	{
		for (int segment : new int[]{1, 4})
		{
			// Snapshot, skipsplit, pausegametime, setgametime, split, unpausegametime, confirmation.
			for (int delivered = 1; delivered <= SNAPSHOT + 5 + SNAPSHOT + (segment == 4 ? 2 : 0); delivered++)
			{
				String label = "segment " + segment + ", dropped after " + delivered + " commands";
				FakeLiveSplit timer = new FakeLiveSplit(5);
				InMemoryLiveSplitClient connection = new InMemoryLiveSplitClient(timer);
				SplitController splitter = new SplitController(connection, settings, Runnable::run);
				splitter.handle(RaidEvent.runStarted(RaidType.TFA, RUN));
				// Segment 0 (and 2 to 3) are missing, so the split also has to skip.
				if (segment == 4)
				{
					splitter.handle(split(1, TOTALS[1]));
				}
				timer.advance(TOTALS[segment]);
				connection.dropAfter(delivered);
				splitter.handle(split(segment, TOTALS[segment]));
				int splits = timer.count("split");

				connection.reconnect();
				splitter.onConnected();

				assertFalse(label, timer.isGameTimePaused());
				assertEquals(label, splits, timer.count("split"));
				assertEquals(label, 1, timer.attemptCount());
				if (timer.phase() == Phase.Running)
				{
					long before = timer.currentGameTime();
					timer.advance(5_000L);
					assertTrue(label, timer.currentGameTime() >= before + 5_000L);
				}
				if (segment == 1)
				{
					splitter.handle(split(2, TOTALS[2]));
					assertEquals(label, Long.valueOf(TOTALS[2]), timer.splitGameTime(2));
					assertFalse(label, timer.isGameTimePaused());
				}
				assertEquals(label, List.of(), timer.errors());
			}
		}
	}

	@Test
	public void reconnectingSendsNothingWhenGameTimeWasNotLeftPaused()
	{
		start();
		split(0);
		int actions = liveSplit.actions().size();
		client.disconnect();
		reconnect();

		assertEquals(actions, liveSplit.actions().size());
	}

	@Test
	public void aFrozenClockIsReleasedWithoutResumingAUsersPause()
	{
		start();
		freezeGameTime();
		liveSplit.userPause();
		reconnect();

		assertFalse(liveSplit.isGameTimePaused());
		assertEquals(Phase.Paused, liveSplit.phase());
	}

	@Test
	public void theReleaseIsRetriedWhenTheConnectionDropsAgain()
	{
		start();
		freezeGameTime();
		client.reconnect();
		client.dropAfter(SNAPSHOT);
		controller.onConnected();
		assertTrue(liveSplit.isGameTimePaused());

		reconnect();
		assertFalse(liveSplit.isGameTimePaused());
		assertEquals(1, liveSplit.count("unpausegametime"));
	}

	@Test
	public void aFrozenClockIsReleasedByTheNextSplitEvenWithSyncTurnedOff()
	{
		start();
		freezeGameTime();
		settings.syncGameTime = false;
		client.reconnect();
		split(1);

		assertFalse(liveSplit.isGameTimePaused());
	}

	@Test
	public void theReleaseIsNotSentToAnAttemptTheUserStartedMeanwhile()
	{
		start();
		freezeGameTime();
		liveSplit.userReset();
		liveSplit.userStart();
		int actions = liveSplit.actions().size();
		reconnect();

		assertEquals(actions, liveSplit.actions().size());
		assertEquals(2, liveSplit.attemptCount());
	}

	@Test
	public void theReleaseIsNotSentToAnotherEndpoint()
	{
		start();
		freezeGameTime();
		FakeLiveSplit other = new FakeLiveSplit(5);
		other.userStart();
		client.switchTo(other);
		controller.onConnected();

		assertEquals(List.of(), other.actions());
	}

	// ---- Events that went stale while waiting ------------------------------------------------

	@Test
	public void aStartQueuedBeforeADisconnectIsNotSentAfterReconnecting()
	{
		List<Runnable> queue = new ArrayList<>();
		controller = new SplitController(client, settings, queue::add);
		controller.onRaidEvent(RaidEvent.runStarted(RaidType.TFA, RUN));
		client.disconnect();
		client.reconnect();
		drain(queue);

		assertEquals(List.of(), liveSplit.actions());
		assertEquals(Phase.NotRunning, liveSplit.phase());
	}

	@Test
	public void aStartThatHappenedWhileDisconnectedIsNotSentEvenIfConnectedByThen()
	{
		List<Runnable> queue = new ArrayList<>();
		controller = new SplitController(client, settings, queue::add);
		client.disconnect();
		controller.onRaidEvent(RaidEvent.runStarted(RaidType.TFA, RUN));
		client.reconnect();
		drain(queue);

		assertEquals(List.of(), liveSplit.actions());
	}

	@Test
	public void splitsAndResetsQueuedBeforeADisconnectAreDropped()
	{
		settings.autoReset = true;
		List<Runnable> queue = new ArrayList<>();
		startQueued(queue);
		controller.onRaidEvent(split(0, TOTALS[0]));
		client.disconnect();
		client.reconnect();
		drain(queue);
		assertEquals(0, liveSplit.count("split"));

		// The run itself survives a reconnection.
		controller.onRaidEvent(split(1, TOTALS[1]));
		drain(queue);
		assertEquals(Long.valueOf(TOTALS[1]), liveSplit.splitGameTime(1));

		controller.onRaidEvent(RaidEvent.failed(RaidType.TFA, RUN));
		client.disconnect();
		client.reconnect();
		drain(queue);
		assertEquals(0, liveSplit.count("reset"));
		controller.onRaidEvent(split(2, TOTALS[2]));
		drain(queue);
		assertEquals("a failed raid splits no more", 1, liveSplit.count("split"));
	}

	@Test
	public void eventsQueuedBeforeAnEndpointChangeAreDropped()
	{
		List<Runnable> queue = new ArrayList<>();
		controller = new SplitController(client, settings, queue::add);
		controller.onRaidEvent(RaidEvent.runStarted(RaidType.TFA, RUN));
		FakeLiveSplit other = new FakeLiveSplit(5);
		client.switchTo(other);
		drain(queue);

		assertEquals(List.of(), liveSplit.received());
		assertEquals(List.of(), other.received());
	}

	@Test
	public void eventsQueuedBeforeTheDetectorWasSwitchedOffAreDropped()
	{
		settings.autoReset = true;
		List<Runnable> queue = new ArrayList<>();
		startQueued(queue);
		int received = liveSplit.received().size();
		controller.onRaidEvent(split(0, TOTALS[0]));
		controller.onRaidEvent(RaidEvent.failed(RaidType.TFA, RUN));
		controller.onRaidEvent(RaidEvent.runStarted(RaidType.TFA, RUN + 1));
		controller.cancel(RaidType.TFA);
		drain(queue);

		assertEquals(received, liveSplit.received().size());
		assertEquals(Phase.Running, liveSplit.phase());

		// Switched on again, the next raid is a retry that replaces the plugin's own attempt.
		controller.onRaidEvent(RaidEvent.runStarted(RaidType.TFA, RUN + 2));
		drain(queue);
		assertEquals(2, liveSplit.attemptCount());
	}

	@Test
	public void switchingTheDetectorOffWhileLiveSplitIsBeingReadSendsNothing()
	{
		client.onQuery(() -> controller.cancel(RaidType.TFA));
		controller.handle(RaidEvent.runStarted(RaidType.TFA, RUN));

		assertEquals(List.of(), liveSplit.actions());
	}

	@Test
	public void anEventIsHandledOnlyIfItsActionWasOnBothThenAndNow()
	{
		List<Runnable> queue = new ArrayList<>();
		startQueued(queue);

		settings.autoSplit = false;
		controller.onRaidEvent(split(0, TOTALS[0]));
		settings.autoSplit = true;
		drain(queue);
		assertEquals("off when it happened", 0, liveSplit.count("split"));

		controller.onRaidEvent(split(1, TOTALS[1]));
		settings.autoSplit = false;
		drain(queue);
		assertEquals("off when it was handled", 0, liveSplit.count("split"));

		settings.autoSplit = true;
		controller.onRaidEvent(split(2, TOTALS[2]));
		drain(queue);
		assertEquals(1, liveSplit.count("split"));
	}

	// ---- Settings switched off while LiveSplit is being read -----------------------------------

	@Test
	public void switchingStartOffWhileLiveSplitIsBeingReadSendsNothing()
	{
		client.onQuery(() -> settings.autoStart = false);
		controller.handle(RaidEvent.runStarted(RaidType.TFA, RUN));

		assertEquals(List.of(), liveSplit.actions());
		assertEquals(Phase.NotRunning, liveSplit.phase());
	}

	@Test
	public void switchingStartOffWhileLiveSplitIsBeingReadKeepsThePreviousAttempt()
	{
		start();
		split(0);
		int actions = liveSplit.actions().size();
		client.onQuery(() -> settings.autoStart = false);
		controller.handle(RaidEvent.runStarted(RaidType.TFA, RUN + 1));
		assertEquals(actions, liveSplit.actions().size());
		assertEquals(1, liveSplit.splitIndex());

		// It is still the plugin's own attempt, so the next raid can replace it.
		settings.autoStart = true;
		controller.handle(RaidEvent.runStarted(RaidType.TFA, RUN + 2));
		assertEquals(2, liveSplit.attemptCount());
	}

	@Test
	public void switchingSplitOffWhileLiveSplitIsBeingReadSendsNothing()
	{
		start();
		int actions = liveSplit.actions().size();
		client.onQuery(() -> settings.autoSplit = false);
		split(0);
		assertEquals(actions, liveSplit.actions().size());
		assertEquals(0, liveSplit.splitIndex());

		// Nothing was paused, so a reconnection has nothing to release either.
		client.disconnect();
		reconnect();
		assertEquals(actions, liveSplit.actions().size());

		settings.autoSplit = true;
		split(1);
		assertNull(liveSplit.splitGameTime(0));
		assertEquals(Long.valueOf(TOTALS[1]), liveSplit.splitGameTime(1));
	}

	@Test
	public void switchingResetOffWhileLiveSplitIsBeingReadSendsNothing()
	{
		settings.autoReset = true;
		start();
		client.onQuery(() -> settings.autoReset = false);
		controller.handle(RaidEvent.failed(RaidType.TFA, RUN));

		assertEquals(0, liveSplit.count("reset"));
		assertEquals(Phase.Running, liveSplit.phase());
	}

	@Test
	public void switchingAnActionOffAndOnAgainWhileLiveSplitIsBeingReadSendsNothing()
	{
		settings.autoReset = true;
		client.onQuery(() -> toggle(TimerAction.START));
		controller.handle(RaidEvent.runStarted(RaidType.TFA, RUN - 1));
		assertEquals(List.of(), liveSplit.actions());

		start();
		client.onQuery(() -> toggle(TimerAction.SPLIT));
		split(0);
		assertEquals(0, liveSplit.count("split"));

		client.onQuery(() -> toggle(TimerAction.RESET));
		controller.handle(RaidEvent.failed(RaidType.TFA, RUN));
		assertEquals(0, liveSplit.count("reset"));
		assertEquals(Phase.Running, liveSplit.phase());
	}

	@Test
	public void actionsStillWaitingWhenTheirSettingIsSwitchedOffStayDropped()
	{
		settings.autoReset = true;
		List<Runnable> queue = new ArrayList<>();
		startQueued(queue);

		controller.onRaidEvent(split(0, TOTALS[0]));
		toggle(TimerAction.SPLIT);
		drain(queue);
		assertEquals(0, liveSplit.count("split"));

		controller.onRaidEvent(split(1, TOTALS[1]));
		drain(queue);
		assertEquals("later splits are not affected", Long.valueOf(TOTALS[1]), liveSplit.splitGameTime(1));

		controller.onRaidEvent(RaidEvent.failed(RaidType.TFA, RUN));
		toggle(TimerAction.RESET);
		drain(queue);
		assertEquals(0, liveSplit.count("reset"));

		controller.onRaidEvent(RaidEvent.runStarted(RaidType.TFA, RUN + 1));
		toggle(TimerAction.START);
		drain(queue);
		assertEquals(1, liveSplit.attemptCount());
	}

	@Test
	public void switchingOneActionOffDoesNotDropTheOthers()
	{
		List<Runnable> queue = new ArrayList<>();
		startQueued(queue);
		controller.onRaidEvent(split(0, TOTALS[0]));
		toggle(TimerAction.START);
		toggle(TimerAction.RESET);
		drain(queue);

		assertEquals(Long.valueOf(TOTALS[0]), liveSplit.splitGameTime(0));
	}

	/** Switches an action off and straight on again, the way the plugin reports both changes. */
	private void toggle(TimerAction action)
	{
		for (boolean on : new boolean[]{false, true})
		{
			switch (action)
			{
				case START:
					settings.autoStart = on;
					break;
				case SPLIT:
					settings.autoSplit = on;
					break;
				case RESET:
					settings.autoReset = on;
					break;
			}
			controller.invalidatePending(action);
		}
	}

	/** LiveSplit was closed without saving, reopened, and the user started the timer before the plugin reconnected. */
	private FakeLiveSplit reopenWithAnAttemptStartedByHand()
	{
		client.disconnect();
		FakeLiveSplit reopened = new FakeLiveSplit(5);
		reopened.userStart();
		assertEquals(liveSplit.attemptCount(), reopened.attemptCount());
		client.reopen(reopened);
		return reopened;
	}

	private static void assertLeftAlone(FakeLiveSplit timer)
	{
		assertEquals(List.of(), timer.actions());
		assertEquals(Phase.Running, timer.phase());
		assertEquals(0, timer.splitIndex());
		assertEquals(1, timer.attemptCount());
	}

	/** The command that marked LiveSplit's current attempt as the plugin's. */
	private static String marking(FakeLiveSplit timer)
	{
		return LiveSplitCommands.setAttemptMarker(UUID.fromString(timer.customVariable(LiveSplitCommands.ATTEMPT_MARKER_VARIABLE)));
	}

	private void startQueued(List<Runnable> queue)
	{
		controller = new SplitController(client, settings, queue::add);
		controller.onRaidEvent(RaidEvent.runStarted(RaidType.TFA, RUN));
		drain(queue);
		assertEquals(Phase.Running, liveSplit.phase());
	}

	private static void drain(List<Runnable> queue)
	{
		while (!queue.isEmpty())
		{
			queue.remove(0).run();
		}
	}

	/** Loses the connection right after the first split's "pausegametime". */
	private void freezeGameTime()
	{
		client.dropAfter(SNAPSHOT + 1);
		split(0);
		assertTrue(liveSplit.isGameTimePaused());
	}

	private void reconnect()
	{
		client.reconnect();
		controller.onConnected();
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
