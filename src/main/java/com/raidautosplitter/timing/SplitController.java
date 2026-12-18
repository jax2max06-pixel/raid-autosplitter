/*
 * Copyright (c) 2026, Raid Auto Splitter contributors
 * SPDX-License-Identifier: BSD-2-Clause (see LICENSE)
 */
package com.raidautosplitter.timing;

import com.raidautosplitter.detection.RaidEvent;
import com.raidautosplitter.detection.RaidEventSink;
import com.raidautosplitter.detection.RaidType;
import com.raidautosplitter.livesplit.LiveSplitClient;
import com.raidautosplitter.livesplit.LiveSplitCommands;
import com.raidautosplitter.livesplit.LiveSplitException;
import com.raidautosplitter.livesplit.LiveSplitSession;
import com.raidautosplitter.livesplit.TimerPhase;
import com.raidautosplitter.livesplit.TimerSnapshot;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import lombok.extern.slf4j.Slf4j;

/**
 * The LiveSplit controller shared by every raid detector.
 *
 * <p>Each event is handled on a single background thread. Before acting, the controller reads
 * LiveSplit's live phase, segment index and attempt count, so the user's own actions win:
 * <ul>
 *     <li><b>Manual reset</b> (or a restart, detected by a new attempt count): the raid is left
 *     alone until the next raid starts.</li>
 *     <li><b>Manual split</b>: a segment the user already split is not split again.</li>
 *     <li><b>Undo</b>: an undone segment is not re-split; the next server split skips over it so
 *     later segments still land on their own rows.</li>
 *     <li><b>Pause</b>: no split is sent while LiveSplit is paused.</li>
 * </ul>
 *
 * <p>Commands are never queued or replayed. An event that arrives while LiveSplit is unreachable
 * is dropped; a split dropped that way is skipped over by the next one.
 */
@Slf4j
public class SplitController implements RaidEventSink
{
	private final LiveSplitClient liveSplit;
	private final TimerSettings settings;
	private final Executor executor;

	/** The LiveSplit attempt this controller started for the current raid. Executor-confined. */
	private AttachedRun attached;

	/**
	 * @param executor runs decisions one at a time, in order, off the client thread; it may block
	 * briefly while waiting for LiveSplit's answers
	 */
	public SplitController(LiveSplitClient liveSplit, TimerSettings settings, Executor executor)
	{
		this.liveSplit = Objects.requireNonNull(liveSplit);
		this.settings = Objects.requireNonNull(settings);
		this.executor = Objects.requireNonNull(executor);
	}

	@Override
	public void onRaidEvent(RaidEvent event)
	{
		try
		{
			executor.execute(() -> handle(event));
		}
		catch (RejectedExecutionException e)
		{
			log.debug("Ignoring {} while shutting down", event);
		}
	}

	void handle(RaidEvent event)
	{
		try
		{
			switch (event.getType())
			{
				case RUN_STARTED:
					onRunStarted(event);
					break;
				case SPLIT:
					onSplit(event);
					break;
				case RUN_FAILED:
				case RUN_ABANDONED:
					onRunEnded(event);
					break;
			}
		}
		catch (LiveSplitException e)
		{
			log.debug("LiveSplit did not receive {}: {}", event, e.getMessage());
		}
		catch (RuntimeException e)
		{
			log.warn("Unexpected error while handling {}", event, e);
		}
	}

	private void onRunStarted(RaidEvent event) throws LiveSplitException
	{
		// A new raid always supersedes whatever run was attached before.
		attached = null;
		if (!settings.autoStart())
		{
			return;
		}
		if (!liveSplit.isConnected())
		{
			log.debug("Not connected to LiveSplit; {} start not timed", event.getRaid());
			return;
		}

		LiveSplitSession session = liveSplit.openSession();
		TimerSnapshot before = TimerSnapshot.read(session);
		List<String> commands = new ArrayList<>();
		if (before.getPhase() != TimerPhase.NOT_RUNNING)
		{
			// A finished or abandoned attempt is still on screen; LiveSplit saves it on reset.
			commands.add(LiveSplitCommands.RESET);
		}
		if (settings.syncGameTime() && settings.switchToGameTime())
		{
			commands.add(LiveSplitCommands.SWITCH_TO_GAME_TIME);
		}
		commands.add(LiveSplitCommands.START_TIMER);
		if (settings.syncGameTime())
		{
			commands.add(LiveSplitCommands.setGameTime(event.getCumulativeMillis()));
		}
		session.send(commands);

		TimerSnapshot after = TimerSnapshot.read(session);
		if (after.getPhase() != TimerPhase.RUNNING || after.getSplitIndex() != 0)
		{
			log.warn("LiveSplit did not start for {}: timer is {}", event.getRaid(), after);
			return;
		}
		attached = new AttachedRun(event.getRaid(), event.getRunId(), after.getAttemptCount());
		log.debug("Started LiveSplit attempt {} for {}", after.getAttemptCount(), event);
	}

	private void onSplit(RaidEvent event) throws LiveSplitException
	{
		AttachedRun run = attached;
		if (run == null || !run.isFor(event))
		{
			log.debug("No LiveSplit attempt attached for {}", event);
			return;
		}
		if (!settings.autoSplit())
		{
			return;
		}
		if (!run.claim(event.getSegmentIndex()))
		{
			log.debug("Ignoring repeated {}", event);
			return;
		}
		if (event.isFinalSplit())
		{
			// Whatever happens below, this run gets no further commands: at most one finish.
			attached = null;
		}
		if (!liveSplit.isConnected())
		{
			log.debug("Not connected to LiveSplit; {} skipped", event);
			return;
		}

		LiveSplitSession session = liveSplit.openSession();
		TimerSnapshot now = TimerSnapshot.read(session);
		if (now.getAttemptCount() != run.attemptCount || now.getPhase() == TimerPhase.NOT_RUNNING)
		{
			log.debug("LiveSplit was reset or restarted outside the plugin ({}); leaving this raid alone", now);
			detach(run);
			return;
		}
		if (now.getPhase() == TimerPhase.ENDED)
		{
			log.debug("LiveSplit has already finished this attempt; {} not sent", event);
			detach(run);
			return;
		}
		if (now.getPhase() == TimerPhase.PAUSED)
		{
			log.debug("LiveSplit is paused; {} not sent", event);
			return;
		}
		int target = event.getSegmentIndex();
		if (now.getSplitIndex() > target)
		{
			log.debug("Segment {} was already split in LiveSplit ({}); {} not sent", target, now, event);
			return;
		}

		List<String> commands = new ArrayList<>();
		for (int index = now.getSplitIndex(); index < target; index++)
		{
			commands.add(LiveSplitCommands.SKIP_SPLIT);
		}
		boolean syncTime = settings.syncGameTime() && event.getCumulativeMillis() >= 0;
		if (syncTime)
		{
			// Freezing game time makes the split record exactly the server's cumulative time.
			commands.add(LiveSplitCommands.PAUSE_GAME_TIME);
			commands.add(LiveSplitCommands.setGameTime(event.getCumulativeMillis()));
		}
		commands.add(LiveSplitCommands.SPLIT);
		if (syncTime)
		{
			commands.add(LiveSplitCommands.UNPAUSE_GAME_TIME);
		}
		session.send(commands);

		if (event.isFinalSplit())
		{
			TimerSnapshot after = TimerSnapshot.read(session);
			if (after.getPhase() != TimerPhase.ENDED)
			{
				log.warn("Sent the final {} split but LiveSplit is {}; the splits file needs exactly {} segments",
					event.getRaid(), after, target + 1);
			}
		}
	}

	private void onRunEnded(RaidEvent event) throws LiveSplitException
	{
		AttachedRun run = attached;
		if (run == null || !run.isFor(event))
		{
			return;
		}
		attached = null;
		if (!settings.autoReset())
		{
			log.debug("{}; leaving LiveSplit for a manual reset", event);
			return;
		}
		if (!liveSplit.isConnected())
		{
			log.debug("Not connected to LiveSplit; {} reset skipped", event);
			return;
		}

		LiveSplitSession session = liveSplit.openSession();
		TimerSnapshot now = TimerSnapshot.read(session);
		if (now.getAttemptCount() != run.attemptCount)
		{
			log.debug("LiveSplit attempt changed outside the plugin ({}); not resetting", now);
			return;
		}
		if (now.getPhase() == TimerPhase.RUNNING || now.getPhase() == TimerPhase.PAUSED)
		{
			session.send(LiveSplitCommands.RESET);
			log.debug("Reset LiveSplit after {}", event);
		}
	}

	private void detach(AttachedRun run)
	{
		if (attached == run)
		{
			attached = null;
		}
	}

	private static final class AttachedRun
	{
		final RaidType raid;
		final long runId;
		final int attemptCount;
		private final Set<Integer> claimedSegments = new HashSet<>();

		AttachedRun(RaidType raid, long runId, int attemptCount)
		{
			this.raid = raid;
			this.runId = runId;
			this.attemptCount = attemptCount;
		}

		boolean isFor(RaidEvent event)
		{
			return raid == event.getRaid() && runId == event.getRunId();
		}

		boolean claim(int segmentIndex)
		{
			return claimedSegments.add(segmentIndex);
		}
	}
}
