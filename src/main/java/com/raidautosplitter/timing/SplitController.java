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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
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
 *     <li><b>Other attempts</b>: a running or paused attempt is only ever reset if this controller
 *     started it. A raid that begins while another attempt is in progress is not timed.</li>
 * </ul>
 *
 * <p>Commands are never queued or replayed. Every event is bound to the connection that was open
 * when it happened: if LiveSplit was unreachable then, or the connection, its address or the
 * raid's detector changed before the event was handled, no command is sent for it. A split dropped
 * that way is skipped over by the next one. The only command sent on reconnecting is the release
 * of a game time pause that a lost connection may have left behind in the controller's own attempt.
 */
@Slf4j
public class SplitController implements RaidEventSink
{
	private final LiveSplitClient liveSplit;
	private final TimerSettings settings;
	private final Executor executor;

	/** How often each raid was cancelled; an event from before the latest one is stale. */
	private final ConcurrentMap<RaidType, Integer> cancellations = new ConcurrentHashMap<>();

	/**
	 * The last LiveSplit attempt this controller started. It outlives the raid, so a retry can
	 * replace an attempt that was left on screen. Executor-confined.
	 */
	private OwnedAttempt owned;

	/** The raid currently driving the owned attempt, if any. Executor-confined. */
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
		Admission admission = admit(event);
		execute(() -> handle(event, admission));
	}

	/**
	 * Drops this raid's events that are still waiting and stops driving LiveSplit for it, because
	 * its detector was switched off. LiveSplit itself is left as it is.
	 */
	public void cancel(RaidType raid)
	{
		cancellations.merge(raid, 1, Integer::sum);
		execute(() ->
		{
			if (attached != null && attached.raid == raid)
			{
				attached = null;
			}
		});
	}

	/** Must be called whenever a LiveSplit connection opens. */
	public void onConnected()
	{
		execute(this::checkOwnedAttempt);
	}

	private void execute(Runnable task)
	{
		try
		{
			executor.execute(task);
		}
		catch (RejectedExecutionException e)
		{
			log.debug("Ignoring a LiveSplit task while shutting down");
		}
	}

	/** Records the circumstances an event happened in. Runs on the detector's (client) thread. */
	private Admission admit(RaidEvent event)
	{
		LiveSplitSession session = null;
		try
		{
			session = liveSplit.openSession();
		}
		catch (LiveSplitException e)
		{
			log.debug("Not connected to LiveSplit during {}", event);
		}
		return new Admission(event.getRaid(), session, cancellationsOf(event.getRaid()), settings);
	}

	private int cancellationsOf(RaidType raid)
	{
		return cancellations.getOrDefault(raid, 0);
	}

	/** Handles an event as it happens, without going through the executor. */
	void handle(RaidEvent event)
	{
		handle(event, admit(event));
	}

	private void handle(RaidEvent event, Admission admission)
	{
		if (isCancelled(admission))
		{
			log.debug("Ignoring {}: its detector was switched off", event);
			return;
		}
		try
		{
			switch (event.getType())
			{
				case RUN_STARTED:
					onRunStarted(event, admission);
					break;
				case SPLIT:
					onSplit(event, admission);
					break;
				case RUN_FAILED:
				case RUN_ABANDONED:
					onRunEnded(event, admission);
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

	private boolean isCancelled(Admission admission)
	{
		return admission.cancellations != cancellationsOf(admission.raid);
	}

	/** Reads the timer an event is about to act on, refusing if the event went stale meanwhile. */
	private TimerSnapshot readTimer(Admission admission) throws LiveSplitException
	{
		if (admission.session == null)
		{
			throw new LiveSplitException("not connected when it happened");
		}
		TimerSnapshot now = TimerSnapshot.read(admission.session);
		if (isCancelled(admission))
		{
			throw new LiveSplitException("its detector was switched off");
		}
		return now;
	}

	/**
	 * After a reconnection, gives up an owned attempt that is gone and releases a game time pause
	 * that the lost connection may have left behind in one that is still there.
	 */
	private void checkOwnedAttempt()
	{
		if (owned == null)
		{
			return;
		}
		try
		{
			LiveSplitSession session = liveSplit.openSession();
			TimerSnapshot now = TimerSnapshot.read(session);
			if (!owned.isCurrent(session, now))
			{
				log.debug("The attempt started by the plugin is gone ({})", now);
				owned = null;
				attached = null;
			}
			else if (owned.gameTimeMayBePaused)
			{
				session.send(LiveSplitCommands.UNPAUSE_GAME_TIME);
				confirmGameTimeRuns(session, owned);
				log.debug("Released the game time pause left by a lost connection");
			}
		}
		catch (LiveSplitException e)
		{
			// The next connection tries again.
			log.debug("Could not check the LiveSplit attempt: {}", e.getMessage());
		}
	}

	/** An answer proves that LiveSplit handled every earlier command, including the unpause. */
	private static TimerSnapshot confirmGameTimeRuns(LiveSplitSession session, OwnedAttempt attempt) throws LiveSplitException
	{
		TimerSnapshot after = TimerSnapshot.read(session);
		attempt.gameTimeMayBePaused = false;
		return after;
	}

	private void onRunStarted(RaidEvent event, Admission admission) throws LiveSplitException
	{
		// A new raid always supersedes whatever run was attached before.
		attached = null;
		if (!admission.autoStart || !settings.autoStart())
		{
			return;
		}

		TimerSnapshot before = readTimer(admission);
		LiveSplitSession session = admission.session;
		if (owned != null && !owned.isCurrent(session, before))
		{
			owned = null;
		}
		boolean inProgress = before.getPhase() == TimerPhase.RUNNING || before.getPhase() == TimerPhase.PAUSED;
		if (inProgress && owned == null)
		{
			log.info("LiveSplit is timing an attempt this plugin did not start; leaving it alone, so this {} raid is not timed",
				event.getRaid());
			return;
		}

		List<String> commands = new ArrayList<>();
		if (before.getPhase() != TimerPhase.NOT_RUNNING)
		{
			// A finished attempt, or our own unfinished one, is still on screen; a reset adds it to
			// LiveSplit's attempt history.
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

		// Only an attempt LiveSplit confirms is owned. If the connection is lost before that, a
		// running attempt could just as well be one the user started, so it is left alone.
		TimerSnapshot after = TimerSnapshot.read(session);
		if (after.getPhase() != TimerPhase.RUNNING || after.getSplitIndex() != 0
			|| after.getAttemptCount() != before.getAttemptCount() + 1)
		{
			log.warn("LiveSplit did not start for {}: timer is {}", event.getRaid(), after);
			return;
		}
		owned = new OwnedAttempt(session.endpointId(), after.getAttemptCount());
		attached = new AttachedRun(event.getRaid(), event.getRunId(), owned);
		log.debug("Started LiveSplit attempt {} for {}", after.getAttemptCount(), event);
	}

	private void onSplit(RaidEvent event, Admission admission) throws LiveSplitException
	{
		AttachedRun run = attached;
		if (run == null || !run.isFor(event))
		{
			log.debug("No LiveSplit attempt attached for {}", event);
			return;
		}
		if (!admission.autoSplit || !settings.autoSplit())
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

		TimerSnapshot now = readTimer(admission);
		LiveSplitSession session = admission.session;
		if (!run.attempt.isCurrent(session, now))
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
		if (syncTime || run.attempt.gameTimeMayBePaused)
		{
			commands.add(LiveSplitCommands.UNPAUSE_GAME_TIME);
			// Until LiveSplit confirms the unpause, a lost connection may leave game time frozen.
			run.attempt.gameTimeMayBePaused = true;
		}
		session.send(commands);

		TimerSnapshot after = confirmGameTimeRuns(session, run.attempt);
		if (event.isFinalSplit() && after.getPhase() != TimerPhase.ENDED)
		{
			log.warn("Sent the final {} split but LiveSplit is {}; the splits file needs exactly {} segments",
				event.getRaid(), after, target + 1);
		}
	}

	private void onRunEnded(RaidEvent event, Admission admission) throws LiveSplitException
	{
		AttachedRun run = attached;
		if (run == null || !run.isFor(event))
		{
			return;
		}
		attached = null;
		if (!admission.autoReset || !settings.autoReset())
		{
			log.debug("{}; leaving LiveSplit for a manual reset", event);
			return;
		}

		TimerSnapshot now = readTimer(admission);
		if (!run.attempt.isCurrent(admission.session, now))
		{
			log.debug("LiveSplit attempt changed outside the plugin ({}); not resetting", now);
			return;
		}
		if (now.getPhase() == TimerPhase.RUNNING || now.getPhase() == TimerPhase.PAUSED)
		{
			admission.session.send(LiveSplitCommands.RESET);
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

	/** The circumstances an event happened in; it is only acted on while they still hold. */
	private static final class Admission
	{
		final RaidType raid;
		/** Bound to the connection that was open at the time; {@code null} when there was none. */
		final LiveSplitSession session;
		final int cancellations;
		final boolean autoStart;
		final boolean autoSplit;
		final boolean autoReset;

		Admission(RaidType raid, LiveSplitSession session, int cancellations, TimerSettings settings)
		{
			this.raid = raid;
			this.session = session;
			this.cancellations = cancellations;
			this.autoStart = settings.autoStart();
			this.autoSplit = settings.autoSplit();
			this.autoReset = settings.autoReset();
		}
	}

	/** A LiveSplit attempt this controller started and LiveSplit confirmed. */
	private static final class OwnedAttempt
	{
		private final long endpointId;
		private final int attemptCount;
		/** True from sending a game time pause until LiveSplit confirms that it was released. */
		boolean gameTimeMayBePaused;

		OwnedAttempt(long endpointId, int attemptCount)
		{
			this.endpointId = endpointId;
			this.attemptCount = attemptCount;
		}

		/** Whether this attempt is the one on screen, i.e. not reset and not another LiveSplit's. */
		boolean isCurrent(LiveSplitSession session, TimerSnapshot now)
		{
			return session.endpointId() == endpointId && now.getAttemptCount() == attemptCount
				&& now.getPhase() != TimerPhase.NOT_RUNNING;
		}
	}

	private static final class AttachedRun
	{
		final RaidType raid;
		final long runId;
		final OwnedAttempt attempt;
		private final Set<Integer> claimedSegments = new HashSet<>();

		AttachedRun(RaidType raid, long runId, OwnedAttempt attempt)
		{
			this.raid = raid;
			this.runId = runId;
			this.attempt = attempt;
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
