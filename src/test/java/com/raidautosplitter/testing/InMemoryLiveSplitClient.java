/*
 * Copyright (c) 2026, Raid Auto Splitter contributors
 * SPDX-License-Identifier: BSD-2-Clause (see LICENSE)
 */
package com.raidautosplitter.testing;

import com.raidautosplitter.livesplit.LiveSplitClient;
import com.raidautosplitter.livesplit.LiveSplitException;
import com.raidautosplitter.livesplit.LiveSplitSession;
import java.util.ArrayList;
import java.util.List;

/**
 * Connects the controller straight to a {@link FakeLiveSplit}. Connections have generations, as
 * on a real socket, so a session opened before a reconnect cannot send on the new connection.
 */
public final class InMemoryLiveSplitClient implements LiveSplitClient
{
	private FakeLiveSplit liveSplit;
	private long endpointId = 1;
	private boolean connected = true;
	private int generation = 1;
	private int dropAfterCommands = -1;
	private Runnable duringQuery;

	public InMemoryLiveSplitClient(FakeLiveSplit liveSplit)
	{
		this.liveSplit = liveSplit;
	}

	@Override
	public synchronized boolean isConnected()
	{
		return connected;
	}

	@Override
	public synchronized LiveSplitSession openSession() throws LiveSplitException
	{
		if (!connected)
		{
			throw new LiveSplitException("Not connected to LiveSplit");
		}
		return new Session(generation, endpointId);
	}

	public synchronized void disconnect()
	{
		connected = false;
	}

	public synchronized void reconnect()
	{
		connected = true;
		generation++;
		dropAfterCommands = -1;
	}

	/** Connects to another LiveSplit, as after changing the host or port. */
	public synchronized void switchTo(FakeLiveSplit other)
	{
		liveSplit = other;
		endpointId++;
		reconnect();
	}

	/** LiveSplit was closed and another instance now answers on the same host and port. */
	public synchronized void reopen(FakeLiveSplit other)
	{
		liveSplit = other;
		reconnect();
	}

	/** Runs an action, once, while the next query is being answered. */
	public synchronized void onQuery(Runnable action)
	{
		duringQuery = action;
	}

	/** The connection drops after this many more commands reach LiveSplit. */
	public synchronized void dropAfter(int commands)
	{
		dropAfterCommands = commands;
	}

	private synchronized String deliver(int sessionGeneration, String command) throws LiveSplitException
	{
		if (!connected || sessionGeneration != generation)
		{
			throw new LiveSplitException("LiveSplit connection closed before '" + command + "' was sent");
		}
		String answer = liveSplit.process(command);
		if (dropAfterCommands > 0 && --dropAfterCommands == 0)
		{
			connected = false;
		}
		return answer;
	}

	private final class Session implements LiveSplitSession
	{
		private final int sessionGeneration;
		private final long sessionEndpointId;

		Session(int sessionGeneration, long sessionEndpointId)
		{
			this.sessionGeneration = sessionGeneration;
			this.sessionEndpointId = sessionEndpointId;
		}

		@Override
		public long endpointId()
		{
			return sessionEndpointId;
		}

		@Override
		public void send(List<String> commands) throws LiveSplitException
		{
			for (String command : commands)
			{
				deliver(sessionGeneration, command);
			}
		}

		@Override
		public List<String> query(List<String> commands) throws LiveSplitException
		{
			List<String> answers = new ArrayList<>();
			if (duringQuery != null)
			{
				Runnable action = duringQuery;
				duringQuery = null;
				action.run();
			}
			for (String command : commands)
			{
				String answer = deliver(sessionGeneration, command);
				if (answer == null)
				{
					throw new LiveSplitException("LiveSplit did not answer " + command);
				}
				answers.add(answer);
			}
			if (!isConnected())
			{
				throw new LiveSplitException("LiveSplit connection closed while waiting for " + commands);
			}
			return answers;
		}

		@Override
		public void abort(String reason)
		{
			disconnect();
		}
	}
}
