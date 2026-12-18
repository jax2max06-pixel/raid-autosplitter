/*
 * Copyright (c) 2026, Raid Auto Splitter contributors
 * SPDX-License-Identifier: BSD-2-Clause (see LICENSE)
 */
package com.raidautosplitter;

import com.google.inject.AbstractModule;
import com.google.inject.Guice;
import com.raidautosplitter.config.RaidAutoSplitterConfig;
import com.raidautosplitter.testing.Await;
import com.raidautosplitter.testing.FakeLiveSplit;
import com.raidautosplitter.testing.FakeLiveSplit.Phase;
import com.raidautosplitter.testing.MockLiveSplitServer;
import com.raidautosplitter.testing.TfaRaidScript;
import java.util.List;
import net.runelite.api.ChatMessageType;
import net.runelite.api.events.ChatMessage;
import net.runelite.client.chat.ChatMessageManager;
import net.runelite.client.chat.QueuedMessage;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.events.ConfigChanged;
import okhttp3.OkHttpClient;
import static org.junit.Assert.assertEquals;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * Starts the plugin the way RuneLite does (Guice injection, event bus registration) and drives it
 * with simulated chat events against a mock LiveSplit WebSocket server.
 */
public class RaidAutoSplitterPluginTest
{
	private final FakeLiveSplit liveSplit = new FakeLiveSplit(5);
	private final EventBus eventBus = new EventBus();
	private final ChatMessageManager chatMessageManager = mock(ChatMessageManager.class);
	private final OkHttpClient httpClient = new OkHttpClient();
	private final TestConfig config = new TestConfig();
	private MockLiveSplitServer server;
	private RaidAutoSplitterPlugin plugin;

	@Before
	public void setUp() throws Exception
	{
		server = new MockLiveSplitServer(liveSplit);
		config.port = server.port();
		plugin = Guice.createInjector(new AbstractModule()
		{
			@Override
			protected void configure()
			{
				bind(OkHttpClient.class).toInstance(httpClient);
				bind(EventBus.class).toInstance(eventBus);
				bind(ChatMessageManager.class).toInstance(chatMessageManager);
				bind(RaidAutoSplitterConfig.class).toInstance(config);
			}
		}).getInstance(RaidAutoSplitterPlugin.class);
		plugin.startUp();
		eventBus.register(plugin);
		// The connection message is posted once the plugin's side of the connection is open.
		verify(chatMessageManager, timeout(5_000L)).queue(any());
	}

	@After
	public void tearDown() throws Exception
	{
		eventBus.unregister(plugin);
		plugin.shutDown();
		server.close();
		httpClient.dispatcher().executorService().shutdown();
	}

	@Test
	public void aFullRaidInGameDrivesLiveSplitFromStartToFinish()
	{
		TfaRaidScript raid = TfaRaidScript.route(System.currentTimeMillis(), TfaRaidScript.BORK, TfaRaidScript.MOIA, TfaRaidScript.DAGONHAI);
		post(raid.lines());

		Await.until("the run to finish", () -> liveSplit.phase() == Phase.Ended);
		for (int segment = 0; segment < 5; segment++)
		{
			assertEquals(Long.valueOf(raid.cumulativeMillis(segment)), liveSplit.splitGameTime(segment));
		}
		assertEquals(5, liveSplit.count("split"));
		assertEquals("GameTime", liveSplit.timingMethod());
		assertEquals(List.of(), liveSplit.errors());
	}

	@Test
	public void showsAConnectionMessageButNoTimingInformation()
	{
		post(TfaRaidScript.route(System.currentTimeMillis(), TfaRaidScript.EZEKIEL, TfaRaidScript.MOIA, TfaRaidScript.XARTH).lines());
		Await.until("the run to finish", () -> liveSplit.phase() == Phase.Ended);

		ArgumentCaptor<QueuedMessage> messages = ArgumentCaptor.forClass(QueuedMessage.class);
		verify(chatMessageManager, times(1)).queue(messages.capture());
		assertEquals(ChatMessageType.CONSOLE, messages.getValue().getType());
		assertEquals("Raid Auto Splitter: connected to LiveSplit.", messages.getValue().getRuneLiteFormattedMessage());
	}

	@Test
	public void connectionMessagesCanBeTurnedOff() throws Exception
	{
		plugin.shutDown();
		config.connectionMessages = false;
		clearInvocations(chatMessageManager);
		plugin.startUp();
		Await.until("the plugin to reconnect", () -> server.connectionsOpened() == 2);
		server.dropConnections();
		Await.until("a reconnection", () -> server.connectionsOpened() == 3);

		Await.until("the plugin side to reconnect", () -> server.openConnections() == 1);
		verify(chatMessageManager, never()).queue(any());
	}

	@Test
	public void publicChatCannotStartTheTimer()
	{
		eventBus.post(new ChatMessage(null, ChatMessageType.PUBLICCHAT, "Someone", "Challenge started: Archive Guardian.", null,
			(int) (System.currentTimeMillis() / 1000L)));

		Await.never("the timer to start", () -> liveSplit.phase() != Phase.NotRunning, 300L);
	}

	@Test
	public void disablingTheRaidStopsItsDetectorAndEnablingRestoresIt()
	{
		config.tfaEnabled = false;
		changed(RaidAutoSplitterConfig.TFA_ENABLED);
		long start = System.currentTimeMillis();
		post(TfaRaidScript.route(start, TfaRaidScript.EZEKIEL, TfaRaidScript.MOIA, TfaRaidScript.XARTH).lines().subList(0, 2));
		Await.never("the timer to start", () -> liveSplit.phase() != Phase.NotRunning, 300L);

		config.tfaEnabled = true;
		changed(RaidAutoSplitterConfig.TFA_ENABLED);
		post(TfaRaidScript.route(start + 2_000L, TfaRaidScript.EZEKIEL, TfaRaidScript.MOIA, TfaRaidScript.XARTH).lines().subList(0, 2));
		Await.until("the timer to start and split", () -> liveSplit.splitIndex() == 1);
	}

	@Test
	public void changingThePortMovesTheConnection() throws Exception
	{
		FakeLiveSplit other = new FakeLiveSplit(5);
		try (MockLiveSplitServer otherServer = new MockLiveSplitServer(other))
		{
			config.port = otherServer.port();
			changed(RaidAutoSplitterConfig.PORT);
			verify(chatMessageManager, timeout(5_000L).times(2)).queue(any());
			Await.until("the new server", () -> otherServer.openConnections() == 1);
			Await.until("the old server to be closed", () -> server.openConnections() == 0);

			post(TfaRaidScript.route(System.currentTimeMillis(), TfaRaidScript.EZEKIEL, TfaRaidScript.MOIA, TfaRaidScript.XARTH).lines().subList(0, 1));
			Await.until("the new LiveSplit to start", () -> other.phase() == Phase.Running);
			assertEquals(Phase.NotRunning, liveSplit.phase());
		}
	}

	@Test
	public void aTimerTheUserStartedIsLeftAloneForTheWholeRaid()
	{
		liveSplit.userStart();
		TfaRaidScript raid = TfaRaidScript.route(System.currentTimeMillis(), TfaRaidScript.EZEKIEL, TfaRaidScript.MOIA, TfaRaidScript.XARTH);
		post(raid.lines());

		Await.until("the raid start to be considered", () -> liveSplit.count("getattemptcount") == 1);
		Await.never("a command", () -> !liveSplit.actions().isEmpty(), 300L);
		assertEquals(Phase.Running, liveSplit.phase());
	}

	@Test
	public void changingThePortMidRaidDoesNotTouchTheOtherLiveSplitsAttempt() throws Exception
	{
		FakeLiveSplit other = new FakeLiveSplit(5);
		other.userStart();
		try (MockLiveSplitServer otherServer = new MockLiveSplitServer(other))
		{
			TfaRaidScript raid = TfaRaidScript.route(System.currentTimeMillis(), TfaRaidScript.EZEKIEL, TfaRaidScript.MOIA, TfaRaidScript.XARTH);
			post(raid.lines().subList(0, 2));
			Await.until("the first split", () -> liveSplit.splitIndex() == 1);
			assertEquals(liveSplit.attemptCount(), other.attemptCount());

			config.port = otherServer.port();
			changed(RaidAutoSplitterConfig.PORT);
			verify(chatMessageManager, timeout(5_000L).times(2)).queue(any());
			post(raid.lines().subList(2, raid.lines().size()));

			Await.never("a command", () -> !other.actions().isEmpty(), 500L);
			assertEquals(Phase.Running, other.phase());
			assertEquals(1, liveSplit.count("split"));
		}
	}

	@Test
	public void losingTheConnectionMidSplitDoesNotLeaveGameTimeFrozen()
	{
		TfaRaidScript raid = TfaRaidScript.route(System.currentTimeMillis(), TfaRaidScript.EZEKIEL, TfaRaidScript.MOIA, TfaRaidScript.XARTH);
		post(raid.lines().subList(0, 1));
		Await.until("the timer to start", () -> liveSplit.phase() == Phase.Running);
		server.loseConnectionAfter("pausegametime");
		post(raid.lines().subList(1, 2));
		Await.until("game time to freeze", liveSplit::isGameTimePaused);

		Await.until("game time to run again after reconnecting", () -> !liveSplit.isGameTimePaused());
		assertEquals(0, liveSplit.count("split"));

		post(raid.lines().subList(2, 4));
		Await.until("the next split", () -> liveSplit.splitIndex() == 2);
		assertEquals(Long.valueOf(raid.cumulativeMillis(1)), liveSplit.splitGameTime(1));
	}

	@Test
	public void disablingTheRaidDropsAStartThatIsStillBeingHandled()
	{
		server.beforeNextAnswer(() ->
		{
			config.tfaEnabled = false;
			changed(RaidAutoSplitterConfig.TFA_ENABLED);
		});
		post(TfaRaidScript.route(System.currentTimeMillis(), TfaRaidScript.EZEKIEL, TfaRaidScript.MOIA, TfaRaidScript.XARTH).lines().subList(0, 2));

		Await.until("the start to be considered", () -> liveSplit.count("getattemptcount") == 1);
		Await.never("a command", () -> !liveSplit.actions().isEmpty(), 300L);
	}

	@Test
	public void changingThePortDropsAStartThatIsStillBeingHandled() throws Exception
	{
		FakeLiveSplit other = new FakeLiveSplit(5);
		try (MockLiveSplitServer otherServer = new MockLiveSplitServer(other))
		{
			server.beforeNextAnswer(() ->
			{
				config.port = otherServer.port();
				changed(RaidAutoSplitterConfig.PORT);
			});
			post(TfaRaidScript.route(System.currentTimeMillis(), TfaRaidScript.EZEKIEL, TfaRaidScript.MOIA, TfaRaidScript.XARTH).lines().subList(0, 2));

			verify(chatMessageManager, timeout(5_000L).times(2)).queue(any());
			Await.never("a command", () -> !liveSplit.actions().isEmpty() || !other.actions().isEmpty(), 500L);
		}
	}

	@Test
	public void shuttingDownClosesTheConnectionAndIgnoresLaterEvents() throws Exception
	{
		plugin.shutDown();
		Await.until("the connection to close", () -> server.openConnections() == 0);

		post(TfaRaidScript.route(System.currentTimeMillis(), TfaRaidScript.EZEKIEL, TfaRaidScript.MOIA, TfaRaidScript.XARTH).lines());
		Await.never("a reconnection or command", () -> server.connectionsOpened() > 1 || !liveSplit.received().isEmpty(), 1_500L);
		plugin.startUp();
	}

	private void post(List<TfaRaidScript.Line> lines)
	{
		for (TfaRaidScript.Line line : lines)
		{
			eventBus.post(line.toChatMessage());
		}
	}

	private void changed(String key)
	{
		ConfigChanged event = new ConfigChanged();
		event.setGroup(RaidAutoSplitterConfig.GROUP);
		event.setKey(key);
		eventBus.post(event);
	}

	private static final class TestConfig implements RaidAutoSplitterConfig
	{
		volatile int port;
		volatile boolean connectionMessages = true;
		volatile boolean tfaEnabled = true;

		@Override
		public int port()
		{
			return port;
		}

		@Override
		public boolean connectionMessages()
		{
			return connectionMessages;
		}

		@Override
		public boolean tfaEnabled()
		{
			return tfaEnabled;
		}
	}
}
