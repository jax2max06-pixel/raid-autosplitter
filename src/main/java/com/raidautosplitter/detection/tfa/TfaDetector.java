/*
 * Copyright (c) 2026, Raid Auto Splitter contributors
 * SPDX-License-Identifier: BSD-2-Clause (see LICENSE)
 */
package com.raidautosplitter.detection.tfa;

import com.raidautosplitter.detection.RaidDetector;
import com.raidautosplitter.detection.RaidEvent;
import com.raidautosplitter.detection.RaidEventSink;
import com.raidautosplitter.detection.RaidType;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.function.LongSupplier;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.ChatMessageType;
import net.runelite.api.events.ChatMessage;
import net.runelite.client.eventbus.Subscribe;

/**
 * Detects Fractured Archive runs from the server's challenge messages.
 *
 * <ul>
 *     <li>{@code Challenge started: Archive Guardian.} starts a run.</li>
 *     <li>{@code Challenge complete: <encounter>. Duration: <d>. Total: <t>} splits the encounter's
 *     stage, carrying the server's cumulative raid time.</li>
 *     <li>Ocellus' completion (stage 5) finishes the run. The separate
 *     {@code Total completion time} message only finishes it if Ocellus' message was missed.</li>
 *     <li>The explicit failure and abandon messages end the run.</li>
 * </ul>
 *
 * <p>Only live game messages are used. Each message is accepted once (by timestamp and text),
 * out-of-order or stale messages are ignored, each stage splits at most once per run, and no
 * completion is ever used to start a run late.
 *
 * <p>A message the server repeats later carries a new timestamp, so it is recognised by the raid
 * clock instead: {@code Total} runs continuously from the Archive Guardian's start (within a
 * second of wall-clock time in every recorded raid), which tells whether a message fits the raid
 * in progress.
 */
@Slf4j
public class TfaDetector implements RaidDetector
{
	/** Messages older than this are not live (e.g. re-added history) and are ignored. */
	static final long MAX_MESSAGE_AGE_MILLIS = 60_000L;

	/**
	 * A party that left without an end message cannot be back at the Archive Guardian this soon
	 * after the raid's last message, so a start message that arrives sooner is a repeat.
	 */
	static final long MIN_RESTART_MILLIS = 10_000L;

	/** Allowed difference between the server's raid time and the time since the start message. */
	static final long RAID_CLOCK_TOLERANCE_MILLIS = 10_000L;

	/**
	 * Longest break before an unrecognised encounter that still counts as the very next stage.
	 * Recorded breaks between these stages last 11 to 72 s. Missing a whole encounter takes over
	 * 120 s, as the fastest one recorded lasted 108 s.
	 */
	static final long MAX_UNKNOWN_ENCOUNTER_BREAK_MILLIS = 90_000L;

	private static final int DUPLICATE_MEMORY = 512;

	private final RaidEventSink sink;
	private final LongSupplier clock;
	private final Set<String> processed = new LinkedHashSet<>();
	private long lastTimestamp = Long.MIN_VALUE;
	private long runCounter;
	private Run run;

	/**
	 * @param sink receives the detected events on the calling (client) thread
	 * @param clock current time in epoch milliseconds, matching chat message timestamps
	 */
	public TfaDetector(RaidEventSink sink, LongSupplier clock)
	{
		this.sink = Objects.requireNonNull(sink);
		this.clock = Objects.requireNonNull(clock);
	}

	@Override
	public RaidType raid()
	{
		return RaidType.TFA;
	}

	@Override
	public synchronized void reset()
	{
		run = null;
	}

	@Subscribe
	public void onChatMessage(ChatMessage event)
	{
		if (event.getType() == ChatMessageType.GAMEMESSAGE)
		{
			accept(event.getMessage(), event.getTimestamp() * 1000L);
		}
	}

	/**
	 * Processes one game message.
	 *
	 * @return true when the message was a new Fractured Archive message
	 */
	synchronized boolean accept(String message, long timestampMillis)
	{
		TfaChatEvent event = TfaChatParser.parse(message);
		if (event == null)
		{
			return false;
		}
		if (timestampMillis < clock.getAsLong() - MAX_MESSAGE_AGE_MILLIS)
		{
			log.debug("Ignoring stale TFA message from {}: {}", timestampMillis, event.text);
			return false;
		}
		if (timestampMillis < lastTimestamp)
		{
			log.debug("Ignoring out-of-order TFA message from {}: {}", timestampMillis, event.text);
			return false;
		}
		if (!remember(timestampMillis + ":" + event.text))
		{
			log.debug("Ignoring duplicate TFA message: {}", event.text);
			return false;
		}
		lastTimestamp = timestampMillis;

		switch (event.kind)
		{
			case CHALLENGE_STARTED:
				onChallengeStarted(event, timestampMillis);
				break;
			case CHALLENGE_COMPLETED:
				onChallengeCompleted(event, timestampMillis);
				break;
			case RAID_COMPLETED:
				onRaidCompleted(event, timestampMillis);
				break;
			case RAID_FAILED:
				onRunEnded(RaidEvent.failed(RaidType.TFA, run == null ? 0 : run.id));
				break;
			case RAID_ABANDONED:
				onRunEnded(RaidEvent.abandoned(RaidType.TFA, run == null ? 0 : run.id));
				break;
		}
		return true;
	}

	private void onChallengeStarted(TfaChatEvent event, long timestampMillis)
	{
		if (event.room != TfaRoom.GUARDIAN)
		{
			// Later stages need no start signal: the timer keeps running between encounters.
			if (event.room != null && run != null && !run.finished)
			{
				run.lastMessageAt = timestampMillis;
			}
			return;
		}
		if (run != null)
		{
			if (timestampMillis - run.lastMessageAt < MIN_RESTART_MILLIS)
			{
				log.debug("Ignoring repeated Archive Guardian start during TFA run {}", run.id);
				return;
			}
			if (!run.finished)
			{
				log.debug("TFA run {} superseded by a new Archive Guardian start", run.id);
			}
		}
		run = new Run(++runCounter, timestampMillis);
		emit(RaidEvent.runStarted(RaidType.TFA, run.id));
	}

	private void onChallengeCompleted(TfaChatEvent event, long timestampMillis)
	{
		if (run == null || run.finished)
		{
			// Never start late from a completion: the start was missed, so this raid is not timed.
			log.debug("Ignoring TFA completion outside a timed run: {}", event.text);
			return;
		}
		if (isFromEarlierRaid(event, timestampMillis))
		{
			log.debug("Ignoring TFA completion from before run {} started: {}", run.id, event.text);
			return;
		}
		int stage = event.room != null ? event.room.stage : stageOfUnknown(event, timestampMillis);
		if (stage < 0)
		{
			log.warn("Ignoring unrecognised TFA completion: {}", event.text);
			return;
		}
		if (stage == 1 && run.completedStage >= 1 && timestampMillis - event.totalMillis > run.lastMessageAt)
		{
			// This Guardian fight began after everything seen so far: a new raid whose start was missed.
			log.debug("TFA run {} interrupted by a new raid without a start message", run.id);
			run = null;
			return;
		}
		if (stage <= run.completedStage)
		{
			log.debug("Ignoring repeated TFA stage {} completion: {}", stage, event.text);
			return;
		}
		run.completedStage = stage;
		run.completedTotalMillis = event.totalMillis;
		run.lastMessageAt = timestampMillis;
		run.finished = stage == TfaRoom.STAGE_COUNT;
		String name = event.room == null ? event.roomName : event.room.label;
		emit(RaidEvent.split(RaidType.TFA, run.id, stage - 1, name, event.durationMillis, event.totalMillis, run.finished));
	}

	private void onRaidCompleted(TfaChatEvent event, long timestampMillis)
	{
		if (run == null || run.finished)
		{
			// Normally Ocellus' completion has already finished the run.
			return;
		}
		if (isFromEarlierRaid(event, timestampMillis))
		{
			log.debug("Ignoring TFA total from before run {} started: {}", run.id, event.text);
			return;
		}
		log.debug("TFA run {} finished by the total completion message (no Ocellus completion seen)", run.id);
		run.completedStage = TfaRoom.STAGE_COUNT;
		run.lastMessageAt = timestampMillis;
		run.finished = true;
		emit(RaidEvent.split(RaidType.TFA, run.id, TfaRoom.STAGE_COUNT - 1, TfaRoom.OCELLUS.label, -1, event.totalMillis, true));
	}

	private void onRunEnded(RaidEvent ended)
	{
		if (run == null || run.finished)
		{
			return;
		}
		run = null;
		emit(ended);
	}

	/** A raid time longer than the current run has lasted can only belong to a previous raid. */
	private boolean isFromEarlierRaid(TfaChatEvent event, long timestampMillis)
	{
		return event.totalMillis > timestampMillis - run.startedAt + RAID_CLOCK_TOLERANCE_MILLIS;
	}

	/**
	 * An unrecognised encounter name is accepted only as the next middle stage, and only when the
	 * server's times show that it directly followed the last completed stage of this raid. Anything
	 * else (a repeat, an encounter after a missed one, another raid's challenge) is not guessed:
	 * later recognised encounters still split their own stage.
	 *
	 * @return the stage, or -1 when it cannot be told
	 */
	private int stageOfUnknown(TfaChatEvent event, long timestampMillis)
	{
		int next = run.completedStage + 1;
		if (next < 2 || next >= TfaRoom.STAGE_COUNT)
		{
			return -1;
		}
		long clockDifference = timestampMillis - run.startedAt - event.totalMillis;
		long breakBefore = event.totalMillis - event.durationMillis - run.completedTotalMillis;
		if (Math.abs(clockDifference) > RAID_CLOCK_TOLERANCE_MILLIS
			|| breakBefore < 0 || breakBefore > MAX_UNKNOWN_ENCOUNTER_BREAK_MILLIS)
		{
			return -1;
		}
		log.warn("Unrecognised TFA encounter '{}' treated as stage {}", event.roomName, next);
		return next;
	}

	private boolean remember(String key)
	{
		if (!processed.add(key))
		{
			return false;
		}
		if (processed.size() > DUPLICATE_MEMORY)
		{
			Iterator<String> oldest = processed.iterator();
			oldest.next();
			oldest.remove();
		}
		return true;
	}

	private void emit(RaidEvent event)
	{
		log.debug("Detected {}", event);
		sink.onRaidEvent(event);
	}

	/** The raid being timed, or the last finished one; a failed or abandoned raid is forgotten. */
	private static final class Run
	{
		final long id;
		final long startedAt;
		long lastMessageAt;
		int completedStage;
		long completedTotalMillis;
		boolean finished;

		Run(long id, long startedAt)
		{
			this.id = id;
			this.startedAt = startedAt;
			this.lastMessageAt = startedAt;
		}
	}
}
