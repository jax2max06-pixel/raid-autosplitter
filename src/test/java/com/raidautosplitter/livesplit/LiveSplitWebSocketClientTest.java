/*
 * Copyright (c) 2026, Raid Auto Splitter contributors
 * SPDX-License-Identifier: BSD-2-Clause (see LICENSE)
 */
package com.raidautosplitter.livesplit;

import com.raidautosplitter.testing.Await;
import com.raidautosplitter.testing.FakeLiveSplit;
import com.raidautosplitter.testing.MockLiveSplitServer;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import okhttp3.OkHttpClient;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** Exercises the WebSocket client against a mock LiveSplit server. */
public class LiveSplitWebSocketClientTest
{
	private static final long[] FAST_RECONNECT = {50L, 100L, 200L};

	private final FakeLiveSplit liveSplit = new FakeLiveSplit(5);
	private final List<Boolean> notifications = new CopyOnWriteArrayList<>();
	private final OkHttpClient httpClient = new OkHttpClient();
	private ScheduledExecutorService scheduler;
	private MockLiveSplitServer server;
	private LiveSplitWebSocketClient client;

	@Before
	public void setUp() throws Exception
	{
		scheduler = Executors.newSingleThreadScheduledExecutor();
		server = new MockLiveSplitServer(liveSplit);
		client = new LiveSplitWebSocketClient(httpClient, scheduler, (connected, endpoint) -> notifications.add(connected),
			500L, FAST_RECONNECT);
	}

	@After
	public void tearDown() throws Exception
	{
		client.stop();
		scheduler.shutdownNow();
		server.close();
		httpClient.dispatcher().executorService().shutdown();
		httpClient.connectionPool().evictAll();
	}

	@Test
	public void connectsToTheLiveSplitPathAndAnswersQueriesInOrder() throws Exception
	{
		client.start(server.url());
		awaitConnected();

		List<String> answers = client.openSession().query("getcurrenttimerphase", "getsplitindex", "getattemptcount", "ping");

		assertEquals(List.of("NotRunning", "-1", "0", "pong"), answers);
		assertEquals(List.of(true), notifications);
	}

	@Test
	public void commandsAreAppliedInOrder() throws Exception
	{
		client.start(server.url());
		awaitConnected();
		LiveSplitSession session = client.openSession();

		session.send("starttimer", "setgametime 0:00:05.000");
		TimerSnapshot snapshot = TimerSnapshot.read(session);

		assertEquals(TimerPhase.RUNNING, snapshot.getPhase());
		assertEquals(0, snapshot.getSplitIndex());
		assertEquals(1, snapshot.getAttemptCount());
		assertEquals("-", snapshot.getAttemptMarker());
		assertEquals(List.of("starttimer", "setgametime 0:00:05.000", "getcurrenttimerphase", "getsplitindex", "getattemptcount",
			"getcustomvariablevalue raid-auto-splitter-attempt"), liveSplit.received());
	}

	@Test
	public void anAttemptMarkerCanBeReadBackUntilLiveSplitIsReopened() throws Exception
	{
		UUID marker = UUID.randomUUID();
		client.start(server.url());
		awaitConnected();
		client.openSession().send("starttimer", LiveSplitCommands.setAttemptMarker(marker));
		assertEquals(marker.toString(), TimerSnapshot.read(client.openSession()).getAttemptMarker());

		server.dropConnections();
		Await.until("a reconnection", () -> server.connectionsOpened() == 2 && client.isConnected());
		assertEquals(marker.toString(), TimerSnapshot.read(client.openSession()).getAttemptMarker());

		server.reopen(new FakeLiveSplit(5));
		Await.until("a connection to the reopened LiveSplit", () -> server.connectionsOpened() == 3 && client.isConnected());
		assertEquals("-", TimerSnapshot.read(client.openSession()).getAttemptMarker());
		assertEquals(List.of(), liveSplit.errors());
	}

	@Test
	public void reconnectsAfterLiveSplitDropsTheConnectionWithoutReplaying() throws Exception
	{
		client.start(server.url());
		awaitConnected();
		LiveSplitSession oldSession = client.openSession();
		oldSession.send("starttimer");
		oldSession.query("ping");

		server.dropConnections();
		Await.until("the drop to be noticed", () -> notifications.contains(false));
		Await.until("a reconnection", () -> server.connectionsOpened() == 2 && client.isConnected());

		try
		{
			oldSession.send("split");
			fail("A session must not continue on a new connection");
		}
		catch (LiveSplitException expected)
		{
			// expected
		}
		client.openSession().query("ping");
		assertEquals(List.of("starttimer", "ping", "ping"), liveSplit.received());
		assertEquals(List.of(true, false, true), notifications);
	}

	@Test
	public void reconnectsAfterLiveSplitCrashesAndIsReopenedWithoutReplaying() throws Exception
	{
		client.start(server.url());
		awaitConnected();
		client.openSession().send("starttimer", "split");
		client.openSession().query("ping");

		server.restart();
		Await.until("the crash to be noticed", () -> notifications.contains(false));
		Await.until("a reconnection", () -> server.connectionsOpened() == 2 && client.isConnected());
		client.openSession().query("ping");

		assertEquals(List.of("starttimer", "split", "ping", "ping"), liveSplit.received());
		assertEquals(List.of(true, false, true), notifications);
	}

	@Test
	public void keepsRetryingUntilLiveSplitIsListening() throws Exception
	{
		server.setRefuseConnections(true);
		client.start(server.url());
		Await.until("several attempts", () -> server.connectionAttempts() >= 3);
		assertFalse(client.isConnected());
		assertEquals(List.of(), notifications);

		server.setRefuseConnections(false);
		awaitConnected();
		assertEquals(List.of("pong"), client.openSession().query("ping"));
		assertEquals(List.of("ping"), liveSplit.received());
	}

	@Test
	public void anUnansweredQueryDropsTheConnectionSoAnswersCannotGetMixedUp() throws Exception
	{
		client.start(server.url());
		awaitConnected();
		server.setAnswerQueries(false);

		long started = System.nanoTime();
		try
		{
			client.openSession().query("getsplitindex");
			fail("Expected a timeout");
		}
		catch (LiveSplitException expected)
		{
			assertTrue(expected.getMessage().contains("did not answer"));
		}
		assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < 3_000L);

		server.setAnswerQueries(true);
		Await.until("a fresh connection", () -> server.connectionsOpened() == 2 && client.isConnected());
		assertEquals(List.of("NotRunning"), client.openSession().query("getcurrenttimerphase"));
	}

	@Test
	public void waitingQueriesFailAsSoonAsTheConnectionDrops() throws Exception
	{
		client.start(server.url());
		awaitConnected();
		server.setAnswerQueries(false);
		LiveSplitSession session = client.openSession();

		scheduler.schedule(server::dropConnections, 100, TimeUnit.MILLISECONDS);
		try
		{
			session.query("getsplitindex");
			fail("Expected the query to fail");
		}
		catch (LiveSplitException expected)
		{
			// expected
		}
	}

	@Test
	public void stopClosesTheConnectionAndStopsReconnecting() throws Exception
	{
		client.start(server.url());
		awaitConnected();

		client.stop();
		Await.until("the server to see the close", () -> server.openConnections() == 0);
		Await.never("a reconnection", () -> server.connectionsOpened() > 1, 500L);
		assertFalse(client.isConnected());
		assertEquals(List.of(true), notifications);
		try
		{
			client.openSession();
			fail("Expected no session while stopped");
		}
		catch (LiveSplitException expected)
		{
			// expected
		}
	}

	@Test
	public void restartingWithANewEndpointMovesTheConnection() throws Exception
	{
		FakeLiveSplit other = new FakeLiveSplit(5);
		try (MockLiveSplitServer otherServer = new MockLiveSplitServer(other))
		{
			client.start(server.url());
			awaitConnected();

			client.start(otherServer.url());
			Await.until("the new server", () -> otherServer.connectionsOpened() == 1 && client.isConnected());
			client.openSession().send("starttimer");
			client.openSession().query("ping");

			assertEquals(List.of("starttimer", "ping"), other.received());
			assertEquals(List.of(), liveSplit.received());
			Await.until("the old server to be closed", () -> server.openConnections() == 0);
		}
	}

	@Test
	public void theEndpointIdSurvivesReconnectionsButNotAddressChanges() throws Exception
	{
		client.start(server.url());
		awaitConnected();
		long first = client.openSession().endpointId();

		server.dropConnections();
		Await.until("a reconnection", () -> server.connectionsOpened() == 2 && client.isConnected());
		assertEquals(first, client.openSession().endpointId());

		try (MockLiveSplitServer otherServer = new MockLiveSplitServer(new FakeLiveSplit(5)))
		{
			client.start(otherServer.url());
			awaitConnected();
			long second = client.openSession().endpointId();
			assertNotEquals(first, second);

			client.start(server.url());
			awaitConnected();
			assertNotEquals(first, client.openSession().endpointId());
			assertNotEquals(second, client.openSession().endpointId());
		}
	}

	@Test
	public void anInvalidAddressIsReportedWithoutThrowing()
	{
		client.start("ws://bad host:16834/livesplit");

		assertFalse(client.isConnected());
	}

	@Test
	public void endpointUrlsAreBuiltFromHostAndPort()
	{
		assertEquals("ws://127.0.0.1:16834/livesplit", LiveSplitEndpoint.url("127.0.0.1", 16834));
		assertEquals("ws://127.0.0.1:16834/livesplit", LiveSplitEndpoint.url("  ", 16834));
		assertEquals("ws://streampc.local:1234/livesplit", LiveSplitEndpoint.url(" streampc.local ", 1234));
		assertEquals("ws://[::1]:16834/livesplit", LiveSplitEndpoint.url("::1", 16834));
	}

	@Test
	public void gameTimesUseLiveSplitsInvariantFormat()
	{
		assertEquals("setgametime 0:00:00.000", LiveSplitCommands.setGameTime(0));
		assertEquals("setgametime 0:02:09.600", LiveSplitCommands.setGameTime(129_600L));
		assertEquals("setgametime 0:28:04.800", LiveSplitCommands.setGameTime(1_684_800L));
		assertEquals("setgametime 1:02:03.004", LiveSplitCommands.setGameTime(3_723_004L));
		assertEquals("setgametime 0:00:00.000", LiveSplitCommands.setGameTime(-5));
	}

	@Test
	public void attemptMarkersAreSentAsAJsonArray()
	{
		assertEquals("setcustomvariable [\"raid-auto-splitter-attempt\",\"123e4567-e89b-12d3-a456-426614174000\"]",
			LiveSplitCommands.setAttemptMarker(UUID.fromString("123e4567-e89b-12d3-a456-426614174000")));
	}

	private void awaitConnected()
	{
		Await.until("a LiveSplit connection", client::isConnected);
	}
}
