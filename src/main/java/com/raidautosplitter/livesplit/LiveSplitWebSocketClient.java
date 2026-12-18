/*
 * Copyright (c) 2026, Raid Auto Splitter contributors
 * SPDX-License-Identifier: BSD-2-Clause (see LICENSE)
 */
package com.raidautosplitter.livesplit;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import lombok.extern.slf4j.Slf4j;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;

/**
 * Talks to LiveSplit's WebSocket command server ({@code ws://host:port/livesplit}) through
 * RuneLite's OkHttp client.
 *
 * <p>Reconnection never replays anything: commands are written straight to the socket, nothing
 * is queued while disconnected, and a session refuses to continue on a newer connection. Answers
 * are matched to queries by order; if LiveSplit stops answering, the connection is dropped and
 * re-established so a late answer can never be paired with a later query.
 */
@Slf4j
public class LiveSplitWebSocketClient implements LiveSplitClient
{
	/** Notified on OkHttp threads when a connection opens or an open connection is lost. */
	@FunctionalInterface
	public interface ConnectionListener
	{
		void onConnectionChanged(boolean connected, String endpoint);
	}

	static final long DEFAULT_QUERY_TIMEOUT_MILLIS = 2_000L;
	private static final long[] RECONNECT_DELAYS_MILLIS = {1_000L, 2_000L, 5_000L};
	private static final int NORMAL_CLOSURE = 1000;

	private final OkHttpClient httpClient;
	private final ScheduledExecutorService scheduler;
	private final ConnectionListener listener;
	private final long queryTimeoutMillis;
	private final long[] reconnectDelaysMillis;

	private final Object lock = new Object();
	private String endpoint;
	private boolean running;
	private Connection open;
	private Connection connecting;
	private ScheduledFuture<?> pendingReconnect;
	private int consecutiveFailures;
	private long connectionCounter;
	private long endpointId;

	public LiveSplitWebSocketClient(OkHttpClient httpClient, ScheduledExecutorService scheduler, ConnectionListener listener)
	{
		this(httpClient, scheduler, listener, DEFAULT_QUERY_TIMEOUT_MILLIS, RECONNECT_DELAYS_MILLIS);
	}

	LiveSplitWebSocketClient(OkHttpClient httpClient, ScheduledExecutorService scheduler, ConnectionListener listener,
		long queryTimeoutMillis, long[] reconnectDelaysMillis)
	{
		this.httpClient = Objects.requireNonNull(httpClient);
		this.scheduler = Objects.requireNonNull(scheduler);
		this.listener = Objects.requireNonNull(listener);
		this.queryTimeoutMillis = queryTimeoutMillis;
		this.reconnectDelaysMillis = reconnectDelaysMillis.clone();
	}

	/** Connects to the endpoint, replacing any current connection, and keeps reconnecting until stopped. */
	public void start(String endpoint)
	{
		stop();
		synchronized (lock)
		{
			this.endpoint = Objects.requireNonNull(endpoint);
			endpointId++;
			running = true;
			consecutiveFailures = 0;
		}
		connectNow();
	}

	/** Closes the connection and stops reconnecting. No listener notification is sent. */
	public void stop()
	{
		Connection wasOpen;
		Connection wasConnecting;
		synchronized (lock)
		{
			running = false;
			if (pendingReconnect != null)
			{
				pendingReconnect.cancel(false);
				pendingReconnect = null;
			}
			wasOpen = open;
			wasConnecting = connecting;
			open = null;
			connecting = null;
		}
		if (wasOpen != null)
		{
			wasOpen.drop();
			WebSocket socket = wasOpen.socket;
			if (socket != null && !socket.close(NORMAL_CLOSURE, "Raid Auto Splitter stopped"))
			{
				socket.cancel();
			}
		}
		if (wasConnecting != null)
		{
			wasConnecting.drop();
			WebSocket socket = wasConnecting.socket;
			if (socket != null)
			{
				socket.cancel();
			}
		}
	}

	@Override
	public boolean isConnected()
	{
		synchronized (lock)
		{
			return open != null;
		}
	}

	@Override
	public LiveSplitSession openSession() throws LiveSplitException
	{
		synchronized (lock)
		{
			if (open == null)
			{
				throw new LiveSplitException("Not connected to LiveSplit");
			}
			return new Session(open);
		}
	}

	private void connectNow()
	{
		Connection connection;
		String url;
		synchronized (lock)
		{
			pendingReconnect = null;
			if (!running || open != null || connecting != null)
			{
				return;
			}
			connection = new Connection(++connectionCounter, endpointId);
			connecting = connection;
			url = endpoint;
		}

		Request request;
		try
		{
			request = new Request.Builder().url(url).build();
		}
		catch (IllegalArgumentException e)
		{
			log.warn("Invalid LiveSplit address {}: {}", url, e.getMessage());
			synchronized (lock)
			{
				if (connecting == connection)
				{
					connecting = null;
				}
			}
			return;
		}

		log.debug("Connecting to LiveSplit at {} (connection {})", url, connection.id);
		WebSocket socket = httpClient.newWebSocket(request, new Listener(connection));
		connection.socket = socket;
		boolean abandoned;
		synchronized (lock)
		{
			abandoned = connecting != connection && open != connection;
		}
		if (abandoned)
		{
			// stop() ran before the socket existed.
			socket.cancel();
		}
	}

	private void handleDrop(Connection connection, Throwable cause)
	{
		connection.drop();
		boolean wasOpen;
		String url;
		synchronized (lock)
		{
			wasOpen = open == connection;
			if (!wasOpen && connecting != connection)
			{
				return;
			}
			if (wasOpen)
			{
				open = null;
			}
			else
			{
				connecting = null;
			}
			url = endpoint;
			if (running)
			{
				scheduleReconnectLocked(wasOpen);
			}
		}
		if (wasOpen)
		{
			log.debug("LiveSplit connection {} lost", connection.id, cause);
			listener.onConnectionChanged(false, url);
		}
		else
		{
			log.debug("Could not connect to LiveSplit at {}: {}", url, cause == null ? "closed" : cause.toString());
		}
	}

	private void scheduleReconnectLocked(boolean afterLostConnection)
	{
		long delay;
		if (afterLostConnection)
		{
			delay = reconnectDelaysMillis[0];
		}
		else
		{
			delay = reconnectDelaysMillis[Math.min(consecutiveFailures, reconnectDelaysMillis.length - 1)];
			consecutiveFailures++;
		}
		if (pendingReconnect != null)
		{
			pendingReconnect.cancel(false);
		}
		try
		{
			pendingReconnect = scheduler.schedule(this::connectNow, delay, TimeUnit.MILLISECONDS);
		}
		catch (RejectedExecutionException e)
		{
			log.debug("Not reconnecting to LiveSplit: scheduler is shut down");
		}
	}

	private final class Listener extends WebSocketListener
	{
		private final Connection connection;

		Listener(Connection connection)
		{
			this.connection = connection;
		}

		@Override
		public void onOpen(WebSocket webSocket, Response response)
		{
			connection.socket = webSocket;
			boolean accepted;
			String url;
			synchronized (lock)
			{
				accepted = running && connecting == connection;
				if (accepted)
				{
					connecting = null;
					open = connection;
					consecutiveFailures = 0;
				}
				url = endpoint;
			}
			if (!accepted)
			{
				webSocket.close(NORMAL_CLOSURE, null);
				return;
			}
			log.debug("Connected to LiveSplit at {} (connection {})", url, connection.id);
			listener.onConnectionChanged(true, url);
		}

		@Override
		public void onMessage(WebSocket webSocket, String text)
		{
			connection.answer(text);
		}

		@Override
		public void onClosing(WebSocket webSocket, int code, String reason)
		{
			webSocket.close(NORMAL_CLOSURE, null);
		}

		@Override
		public void onClosed(WebSocket webSocket, int code, String reason)
		{
			handleDrop(connection, null);
		}

		@Override
		public void onFailure(WebSocket webSocket, Throwable t, Response response)
		{
			handleDrop(connection, t);
		}
	}

	private static final class Connection
	{
		final long id;
		final long endpointId;
		volatile WebSocket socket;
		private final Deque<CompletableFuture<String>> pending = new ArrayDeque<>();
		private boolean dropped;

		Connection(long id, long endpointId)
		{
			this.id = id;
			this.endpointId = endpointId;
		}

		synchronized void send(List<String> commands) throws LiveSplitException
		{
			for (String command : commands)
			{
				write(command);
			}
		}

		synchronized List<CompletableFuture<String>> sendQueries(List<String> commands) throws LiveSplitException
		{
			List<CompletableFuture<String>> answers = new ArrayList<>(commands.size());
			for (String command : commands)
			{
				CompletableFuture<String> answer = new CompletableFuture<>();
				pending.addLast(answer);
				answers.add(answer);
				write(command);
			}
			return answers;
		}

		private void write(String command) throws LiveSplitException
		{
			WebSocket target = socket;
			if (dropped || target == null || !target.send(command))
			{
				throw new LiveSplitException("LiveSplit connection closed before '" + command + "' was sent");
			}
		}

		void answer(String text)
		{
			CompletableFuture<String> answer;
			synchronized (this)
			{
				answer = pending.pollFirst();
			}
			if (answer == null)
			{
				log.debug("Ignoring unexpected message from LiveSplit: {}", text);
			}
			else
			{
				answer.complete(text);
			}
		}

		void drop()
		{
			List<CompletableFuture<String>> unanswered;
			synchronized (this)
			{
				if (dropped)
				{
					return;
				}
				dropped = true;
				unanswered = new ArrayList<>(pending);
				pending.clear();
			}
			LiveSplitException closed = new LiveSplitException("LiveSplit connection closed");
			unanswered.forEach(answer -> answer.completeExceptionally(closed));
		}
	}

	private final class Session implements LiveSplitSession
	{
		private final Connection connection;

		Session(Connection connection)
		{
			this.connection = connection;
		}

		@Override
		public long endpointId()
		{
			return connection.endpointId;
		}

		@Override
		public void send(List<String> commands) throws LiveSplitException
		{
			ensureCurrent();
			connection.send(commands);
		}

		@Override
		public List<String> query(List<String> commands) throws LiveSplitException
		{
			ensureCurrent();
			List<CompletableFuture<String>> answers = connection.sendQueries(commands);
			long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(queryTimeoutMillis);
			List<String> results = new ArrayList<>(answers.size());
			for (CompletableFuture<String> answer : answers)
			{
				try
				{
					results.add(answer.get(Math.max(0L, deadline - System.nanoTime()), TimeUnit.NANOSECONDS).trim());
				}
				catch (TimeoutException e)
				{
					abort("no answer to " + commands);
					throw new LiveSplitException("LiveSplit did not answer " + commands + " within " + queryTimeoutMillis + " ms");
				}
				catch (ExecutionException e)
				{
					throw new LiveSplitException("LiveSplit connection closed while waiting for " + commands, e.getCause());
				}
				catch (InterruptedException e)
				{
					Thread.currentThread().interrupt();
					throw new LiveSplitException("Interrupted while waiting for LiveSplit");
				}
			}
			return results;
		}

		@Override
		public void abort(String reason)
		{
			log.debug("Dropping LiveSplit connection {}: {}", connection.id, reason);
			WebSocket socket = connection.socket;
			if (socket != null)
			{
				socket.cancel();
			}
			handleDrop(connection, null);
		}

		private void ensureCurrent() throws LiveSplitException
		{
			synchronized (lock)
			{
				if (open != connection)
				{
					throw new LiveSplitException("LiveSplit connection changed");
				}
			}
		}
	}
}
