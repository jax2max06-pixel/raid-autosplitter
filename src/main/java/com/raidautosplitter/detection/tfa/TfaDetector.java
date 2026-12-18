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
 */
@Slf4j
public class TfaDetector implements RaidDetector
{
	/** Messages older than this are not live (e.g. re-added history) and are ignored. */
	static final long MAX_MESSAGE_AGE_MILLIS = 60_000L;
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
				onChallengeStarted(event);
				break;
			case CHALLENGE_COMPLETED:
				onChallengeCompleted(event);
				break;
			case RAID_COMPLETED:
				onRaidCompleted(event);
				break;
			case RAID_FAILED:
				onRunEnded(event, RaidEvent.failed(RaidType.TFA, run == null ? 0 : run.id));
				break;
			case RAID_ABANDONED:
				onRunEnded(event, RaidEvent.abandoned(RaidType.TFA, run == null ? 0 : run.id));
				break;
		}
		return true;
	}

	private void onChallengeStarted(TfaChatEvent event)
	{
		if (event.room != TfaRoom.GUARDIAN)
		{
			// Later stages need no start signal: the timer keeps running between encounters.
			return;
		}
		if (run != null && !run.over)
		{
			log.debug("TFA run {} superseded by a new Archive Guardian start", run.id);
		}
		run = new Run(++runCounter);
		emit(RaidEvent.runStarted(RaidType.TFA, run.id));
	}

	private void onChallengeCompleted(TfaChatEvent event)
	{
		if (run == null || run.over)
		{
			// Never start late from a completion: the start was missed, so this raid is not timed.
			log.debug("Ignoring TFA completion outside a timed run: {}", event.text);
			return;
		}
		int stage = stageOf(event);
		if (stage < 0)
		{
			log.warn("Ignoring unrecognised TFA completion: {}", event.text);
			return;
		}
		if (stage == 1 && run.completedStage >= 1)
		{
			// A second Guardian completion means a new raid whose start was not seen.
			log.debug("TFA run {} interrupted by a new raid without a start message", run.id);
			run.over = true;
			return;
		}
		if (stage <= run.completedStage)
		{
			log.debug("Ignoring repeated TFA stage {} completion: {}", stage, event.text);
			return;
		}
		run.completedStage = stage;
		boolean last = stage == TfaRoom.STAGE_COUNT;
		if (last)
		{
			run.over = true;
		}
		String name = event.room == null ? event.roomName : event.room.label;
		emit(RaidEvent.split(RaidType.TFA, run.id, stage - 1, name, event.durationMillis, event.totalMillis, last));
	}

	private void onRaidCompleted(TfaChatEvent event)
	{
		if (run == null || run.over)
		{
			// Normally Ocellus' completion has already finished the run.
			return;
		}
		log.debug("TFA run {} finished by the total completion message (no Ocellus completion seen)", run.id);
		run.completedStage = TfaRoom.STAGE_COUNT;
		run.over = true;
		emit(RaidEvent.split(RaidType.TFA, run.id, TfaRoom.STAGE_COUNT - 1, TfaRoom.OCELLUS.label, -1, event.totalMillis, true));
	}

	private void onRunEnded(TfaChatEvent event, RaidEvent ended)
	{
		if (run == null || run.over)
		{
			return;
		}
		run.over = true;
		emit(ended);
	}

	/**
	 * Known encounters map to their stage. An unknown name is only accepted as the next middle
	 * stage, so an unexpected alternative encounter name still splits in order; the first and
	 * last stages must always be recognised.
	 */
	private int stageOf(TfaChatEvent event)
	{
		if (event.room != null)
		{
			return event.room.stage;
		}
		int next = run.completedStage + 1;
		if (next >= 2 && next < TfaRoom.STAGE_COUNT)
		{
			log.warn("Unrecognised TFA encounter '{}' treated as stage {}", event.roomName, next);
			return next;
		}
		return -1;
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

	private static final class Run
	{
		final long id;
		int completedStage;
		boolean over;

		Run(long id)
		{
			this.id = id;
		}
	}
}
