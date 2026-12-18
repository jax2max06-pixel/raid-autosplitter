/*
 * Copyright (c) 2026, Raid Auto Splitter contributors
 * SPDX-License-Identifier: BSD-2-Clause (see LICENSE)
 */
package com.raidautosplitter.detection.tfa;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.raidautosplitter.livesplit.LiveSplitWebSocketClient;
import com.raidautosplitter.testing.Await;
import com.raidautosplitter.testing.FakeLiveSplit;
import com.raidautosplitter.testing.FakeLiveSplit.Phase;
import com.raidautosplitter.testing.InMemoryLiveSplitClient;
import com.raidautosplitter.testing.MockLiveSplitServer;
import com.raidautosplitter.testing.TestTimerSettings;
import com.raidautosplitter.testing.TfaRaidScript;
import com.raidautosplitter.timing.SplitController;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.runelite.client.eventbus.EventBus;
import okhttp3.OkHttpClient;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Replays unaltered server messages from eight completed raids (3- to 6-player teams), recorded
 * by TFA Splits Tracker, through the detector, controller and a simulated LiveSplit.
 */
public class TfaRecordedRaidReplayTest
{
	private static final Pattern TOTAL = Pattern.compile("Total: (?:<[^>]*>)?([\\d:.]+)");

	static final class RecordedEvent
	{
		long timestamp;
		String message;
	}

	static final class RecordedRaid
	{
		int teamSize;
		String expectedTotal;
		List<RecordedEvent> events;
	}

	private static List<RecordedRaid> raids;

	@BeforeClass
	public static void load() throws Exception
	{
		try (Reader reader = new InputStreamReader(
			TfaRecordedRaidReplayTest.class.getResourceAsStream("/com/raidautosplitter/detection/tfa-recorded-raids.json"),
			StandardCharsets.UTF_8))
		{
			raids = new Gson().fromJson(reader, new TypeToken<List<RecordedRaid>>()
			{
			}.getType());
		}
		assertEquals(8, raids.size());
	}

	@Test
	public void everyRecordedRaidProducesExactServerSplitsInLiveSplit()
	{
		for (RecordedRaid raid : raids)
		{
			FakeLiveSplit liveSplit = new FakeLiveSplit(5);
			replay(raid, new SplitController(new InMemoryLiveSplitClient(liveSplit), new TestTimerSettings(), Runnable::run),
				new EventBus());

			String label = raid.teamSize + "-player raid " + raid.expectedTotal;
			assertEquals(label, Phase.Ended, liveSplit.phase());
			assertEquals(label, 1, liveSplit.count("starttimer"));
			assertEquals(label, 5, liveSplit.count("split"));
			assertEquals(label, 0, liveSplit.count("skipsplit"));
			List<Long> expected = serverTotals(raid);
			for (int segment = 0; segment < 5; segment++)
			{
				assertEquals(label + " segment " + segment, expected.get(segment), liveSplit.splitGameTime(segment));
			}
			assertEquals(label, Long.valueOf(TfaChatParser.parseTime(raid.expectedTotal)), liveSplit.currentGameTime());
			assertEquals(label, List.of(), liveSplit.errors());
		}
	}

	@Test
	public void backToBackRaidsEachGetTheirOwnAttempt()
	{
		FakeLiveSplit liveSplit = new FakeLiveSplit(5);
		SplitController controller = new SplitController(new InMemoryLiveSplitClient(liveSplit), new TestTimerSettings(), Runnable::run);
		EventBus eventBus = new EventBus();
		TfaDetector detector = replayAll(controller, eventBus);

		assertEquals(Phase.Ended, liveSplit.phase());
		assertEquals(8, liveSplit.attemptCount());
		assertEquals(7, liveSplit.count("reset"));
		assertEquals(7, liveSplit.history().size());
		for (int i = 0; i < 7; i++)
		{
			FakeLiveSplit.Attempt attempt = liveSplit.history().get(i);
			assertTrue(attempt.completed);
			assertEquals(Long.valueOf(TfaChatParser.parseTime(chronological().get(i).expectedTotal)), attempt.gameTimes.get(4));
		}
		eventBus.unregister(detector);
	}

	@Test
	public void recordedRaidsOverTheWebSocketMatchTheServerTimes() throws Exception
	{
		FakeLiveSplit liveSplit = new FakeLiveSplit(5);
		ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor();
		OkHttpClient httpClient = new OkHttpClient();
		try (MockLiveSplitServer server = new MockLiveSplitServer(liveSplit))
		{
			LiveSplitWebSocketClient client = new LiveSplitWebSocketClient(httpClient, executor, (connected, url) ->
			{
			});
			client.start(server.url());
			Await.until("a LiveSplit connection", client::isConnected);
			SplitController controller = new SplitController(client, new TestTimerSettings(), executor);

			replayAll(controller, new EventBus());
			Await.until("all eight raids", () -> liveSplit.attemptCount() == 8 && liveSplit.phase() == Phase.Ended, 10_000L);

			RecordedRaid last = chronological().get(raids.size() - 1);
			List<Long> expected = serverTotals(last);
			for (int segment = 0; segment < 5; segment++)
			{
				assertEquals(expected.get(segment), liveSplit.splitGameTime(segment));
			}
			assertEquals(40, liveSplit.count("split"));
			assertEquals(List.of(), liveSplit.errors());
			client.stop();
		}
		finally
		{
			executor.shutdownNow();
			httpClient.dispatcher().executorService().shutdown();
		}
	}

	@Test
	public void replayingAnOlderRaidAfterANewerOneIsIgnored()
	{
		List<RecordedRaid> ordered = chronological();
		FakeLiveSplit liveSplit = new FakeLiveSplit(5);
		SplitController controller = new SplitController(new InMemoryLiveSplitClient(liveSplit), new TestTimerSettings(), Runnable::run);
		long[] now = {0};
		EventBus eventBus = new EventBus();
		eventBus.register(new TfaDetector(controller, () -> now[0]));
		for (RecordedRaid raid : List.of(ordered.get(1), ordered.get(0)))
		{
			for (RecordedEvent event : raid.events)
			{
				now[0] = Math.max(now[0], event.timestamp);
				eventBus.post(TfaRaidScript.gameMessage(event.message, event.timestamp));
			}
		}

		assertEquals(1, liveSplit.attemptCount());
		assertEquals(5, liveSplit.count("split"));
	}

	@Test
	public void repeatingEarlierMessagesAlongsideEachRaidMessageChangesNothing()
	{
		for (RecordedRaid raid : raids)
		{
			FakeLiveSplit liveSplit = new FakeLiveSplit(5);
			SplitController controller = new SplitController(new InMemoryLiveSplitClient(liveSplit), new TestTimerSettings(), Runnable::run);
			long[] now = {0};
			TfaDetector detector = new TfaDetector(controller, () -> now[0]);
			List<String> seen = new ArrayList<>();
			for (RecordedEvent event : raid.events)
			{
				now[0] = event.timestamp;
				if (!detector.accept(event.message, event.timestamp))
				{
					continue;
				}
				seen.add(event.message);
				// Everything the raid said so far, again, with a fresh timestamp.
				for (String message : seen)
				{
					detector.accept(message, event.timestamp);
				}
			}

			assertEquals(1, liveSplit.count("starttimer"));
			assertEquals(5, liveSplit.count("split"));
			List<Long> expected = serverTotals(raid);
			for (int segment = 0; segment < 5; segment++)
			{
				assertEquals(expected.get(segment), liveSplit.splitGameTime(segment));
			}
		}
	}

	private static List<RecordedRaid> chronological()
	{
		List<RecordedRaid> ordered = new ArrayList<>(raids);
		ordered.sort(java.util.Comparator.comparingLong(raid -> raid.events.get(0).timestamp));
		return ordered;
	}

	private static TfaDetector replayAll(SplitController controller, EventBus eventBus)
	{
		long[] now = {0};
		TfaDetector detector = new TfaDetector(controller, () -> now[0]);
		eventBus.register(detector);
		for (RecordedRaid raid : chronological())
		{
			for (RecordedEvent event : raid.events)
			{
				now[0] = event.timestamp;
				eventBus.post(TfaRaidScript.gameMessage(event.message, event.timestamp));
			}
		}
		return detector;
	}

	private static void replay(RecordedRaid raid, SplitController controller, EventBus eventBus)
	{
		long[] now = {0};
		TfaDetector detector = new TfaDetector(controller, () -> now[0]);
		eventBus.register(detector);
		for (RecordedEvent event : raid.events)
		{
			now[0] = event.timestamp;
			eventBus.post(TfaRaidScript.gameMessage(event.message, event.timestamp));
		}
		eventBus.unregister(detector);
	}

	/** The cumulative "Total:" of each recorded completion, parsed independently of the plugin. */
	private static List<Long> serverTotals(RecordedRaid raid)
	{
		List<Long> totals = new ArrayList<>();
		for (RecordedEvent event : raid.events)
		{
			if (event.message.startsWith("Challenge complete:"))
			{
				Matcher matcher = TOTAL.matcher(event.message);
				assertTrue(event.message, matcher.find());
				String[] parts = matcher.group(1).split("[:.]");
				long minutes = Long.parseLong(parts[0]);
				long seconds = Long.parseLong(parts[1]);
				long hundredths = Long.parseLong(parts[2]);
				totals.add(minutes * 60_000L + seconds * 1_000L + hundredths * 10L);
			}
		}
		assertEquals(5, totals.size());
		return totals;
	}
}
