/*
 * Copyright (c) 2026, Raid Auto Splitter contributors
 * SPDX-License-Identifier: BSD-2-Clause (see LICENSE)
 */
package com.raidautosplitter.testing;

import com.raidautosplitter.livesplit.LiveSplitEndpoint;
import java.io.Closeable;
import java.io.IOException;
import java.net.InetAddress;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;

/**
 * A stand-in for LiveSplit's WebSocket server on {@code ws://127.0.0.1:<port>/livesplit}, backed
 * by a {@link FakeLiveSplit}. It can refuse connections, stop answering, or drop connections.
 */
public final class MockLiveSplitServer implements Closeable
{
	private volatile FakeLiveSplit liveSplit;
	private MockWebServer server;
	private int port;
	private final List<WebSocket> sockets = new CopyOnWriteArrayList<>();
	private final AtomicInteger connectionsOpened = new AtomicInteger();
	private final AtomicInteger connectionAttempts = new AtomicInteger();
	private volatile boolean refuseConnections;
	private volatile boolean answerQueries = true;
	private volatile String loseConnectionAfter;
	private final AtomicReference<Runnable> beforeNextAnswer = new AtomicReference<>();

	public MockLiveSplitServer(FakeLiveSplit liveSplit) throws IOException
	{
		this.liveSplit = liveSplit;
		server = listen(0);
		port = server.getPort();
	}

	private MockWebServer listen(int requestedPort) throws IOException
	{
		MockWebServer server = new MockWebServer();
		server.setDispatcher(new Dispatcher()
		{
			@Override
			public MockResponse dispatch(RecordedRequest request)
			{
				connectionAttempts.incrementAndGet();
				if (refuseConnections)
				{
					return new MockResponse().setResponseCode(503);
				}
				if (!LiveSplitEndpoint.PATH.equals(request.getPath()))
				{
					return new MockResponse().setResponseCode(404);
				}
				return new MockResponse().withWebSocketUpgrade(new ServerSide());
			}
		});
		server.start(InetAddress.getByName(LiveSplitEndpoint.DEFAULT_HOST), requestedPort);
		return server;
	}

	public int port()
	{
		return port;
	}

	public String url()
	{
		return LiveSplitEndpoint.url(LiveSplitEndpoint.DEFAULT_HOST, port());
	}

	public FakeLiveSplit liveSplit()
	{
		return liveSplit;
	}

	public int connectionsOpened()
	{
		return connectionsOpened.get();
	}

	public int connectionAttempts()
	{
		return connectionAttempts.get();
	}

	public int openConnections()
	{
		return sockets.size();
	}

	public void setRefuseConnections(boolean refuse)
	{
		refuseConnections = refuse;
	}

	/** When false, commands are still applied but queries are never answered. */
	public void setAnswerQueries(boolean answer)
	{
		answerQueries = answer;
	}

	/** Applies the next such command, then loses that connection with everything sent after it. */
	public void loseConnectionAfter(String command)
	{
		loseConnectionAfter = command;
	}

	/** Runs an action, once, while the plugin is waiting for its next answer. */
	public void beforeNextAnswer(Runnable action)
	{
		beforeNextAnswer.set(action);
	}

	/** Closes every open connection from the server side, as LiveSplit does when its server stops. */
	public void dropConnections()
	{
		for (WebSocket socket : sockets)
		{
			socket.close(1001, "Server stopping");
		}
	}

	/**
	 * Kills the server, abruptly breaking open connections as if LiveSplit crashed, then listens
	 * again on the same port as if LiveSplit was reopened.
	 */
	public void restart() throws IOException
	{
		reopen(liveSplit);
	}

	/** Like {@link #restart()}, but another LiveSplit instance now answers on the same port. */
	public synchronized void reopen(FakeLiveSplit other) throws IOException
	{
		server.shutdown();
		sockets.clear();
		liveSplit = other;
		server = listen(port);
	}

	@Override
	public synchronized void close() throws IOException
	{
		server.shutdown();
	}

	private final class ServerSide extends WebSocketListener
	{
		private boolean lost;

		@Override
		public void onOpen(WebSocket webSocket, Response response)
		{
			sockets.add(webSocket);
			connectionsOpened.incrementAndGet();
		}

		@Override
		public void onMessage(WebSocket webSocket, String text)
		{
			if (lost)
			{
				return;
			}
			String answer = liveSplit.process(text);
			if (text.equals(loseConnectionAfter))
			{
				loseConnectionAfter = null;
				lost = true;
				webSocket.close(1001, "Server stopping");
				return;
			}
			if (answer != null && answerQueries)
			{
				Runnable action = beforeNextAnswer.getAndSet(null);
				if (action != null)
				{
					action.run();
				}
				webSocket.send(answer);
			}
		}

		@Override
		public void onClosing(WebSocket webSocket, int code, String reason)
		{
			webSocket.close(1000, null);
			sockets.remove(webSocket);
		}

		@Override
		public void onClosed(WebSocket webSocket, int code, String reason)
		{
			sockets.remove(webSocket);
		}

		@Override
		public void onFailure(WebSocket webSocket, Throwable t, Response response)
		{
			sockets.remove(webSocket);
		}
	}
}
