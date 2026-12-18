/*
 * Copyright (c) 2026, Raid Auto Splitter contributors
 * SPDX-License-Identifier: BSD-2-Clause (see LICENSE)
 */
package com.raidautosplitter.testing;

import com.google.gson.Gson;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A simulation of LiveSplit 1.8.37's timer and command server, following
 * {@code CommandServer.ProcessMessage}, {@code TimerModel}, {@code LiveSplitState},
 * {@code RunMetadata} and {@code TimeSpanParser} from that release. Real time comes from a manual clock that advances a
 * few milliseconds per command, so tests are deterministic and game time can be told apart from
 * real time.
 */
public final class FakeLiveSplit
{
	public enum Phase
	{
		NotRunning, Running, Ended, Paused
	}

	/** An attempt saved by a reset, like LiveSplit's attempt history. */
	public static final class Attempt
	{
		public final int attemptNumber;
		public final boolean completed;
		public final List<Long> gameTimes;

		Attempt(int attemptNumber, boolean completed, Long[] gameTimes)
		{
			this.attemptNumber = attemptNumber;
			this.completed = completed;
			this.gameTimes = Collections.unmodifiableList(Arrays.asList(gameTimes.clone()));
		}
	}

	private final int segmentCount;
	private final long commandStepMillis;
	private long nowMillis = 1_000_000L;

	private Phase phase = Phase.NotRunning;
	private int splitIndex = -1;
	private int attemptCount;
	private long adjustedStartMillis;
	private long timePausedAtMillis;
	private Long loadingTimes;
	private boolean gameTimePaused;
	private Long gameTimePauseTime;
	private String timingMethod = "RealTime";
	private final Long[] splitRealTimes;
	private final Long[] splitGameTimes;
	/** Belongs to the loaded splits, not to an attempt: a reset keeps it, closing LiveSplit loses it. */
	private final Map<String, String> customVariables = new HashMap<>();
	private boolean ignoreCustomVariables;

	private final List<String> received = new ArrayList<>();
	private final List<String> errors = new ArrayList<>();
	private final List<Attempt> history = new ArrayList<>();

	public FakeLiveSplit(int segmentCount)
	{
		this(segmentCount, 7L);
	}

	public FakeLiveSplit(int segmentCount, long commandStepMillis)
	{
		this.segmentCount = segmentCount;
		this.commandStepMillis = commandStepMillis;
		this.splitRealTimes = new Long[segmentCount];
		this.splitGameTimes = new Long[segmentCount];
	}

	/** Handles one command the way LiveSplit's server does, returning its answer or {@code null}. */
	public synchronized String process(String message)
	{
		nowMillis += commandStepMillis;
		received.add(message);
		String[] args = message.split(" ", 2);
		switch (args[0])
		{
			case "startorsplit":
				if (phase == Phase.Running)
				{
					split();
				}
				else
				{
					start();
				}
				return null;
			case "split":
				split();
				return null;
			case "undosplit":
			case "unsplit":
				undoSplit();
				return null;
			case "skipsplit":
				skipSplit();
				return null;
			case "pause":
				if (phase != Phase.Paused)
				{
					pause();
				}
				return null;
			case "resume":
				if (phase == Phase.Paused)
				{
					pause();
				}
				return null;
			case "reset":
				reset();
				return null;
			case "start":
			case "starttimer":
				start();
				return null;
			case "setgametime":
				try
				{
					setGameTime(parseTime(args[1]));
				}
				catch (RuntimeException e)
				{
					errors.add("setgametime could not parse: " + message);
				}
				return null;
			case "pausegametime":
				setGameTimePaused(true);
				return null;
			case "unpausegametime":
				setGameTimePaused(false);
				return null;
			case "switchto":
				if ("gametime".equals(args[1]))
				{
					timingMethod = "GameTime";
				}
				else if ("realtime".equals(args[1]))
				{
					timingMethod = "RealTime";
				}
				return null;
			case "getsplitindex":
				return Integer.toString(splitIndex);
			case "gettimerphase":
			case "getcurrenttimerphase":
				return phase.name();
			case "getattemptcount":
				return Integer.toString(attemptCount);
			case "getcustomvariablevalue":
				String value = customVariables.get(args[1]);
				return value == null || value.isEmpty() ? "-" : value.replaceAll("\\r\\n?|\\n", " ");
			case "setcustomvariable":
				setCustomVariable(message, args);
				return null;
			case "ping":
				return "pong";
			default:
				errors.add("Invalid command: " + message);
				return null;
		}
	}

	// ---- What the user can do with hotkeys -------------------------------------------------

	public synchronized void userStart()
	{
		nowMillis += commandStepMillis;
		start();
	}

	public synchronized void userSplit()
	{
		nowMillis += commandStepMillis;
		split();
	}

	public synchronized void userUndo()
	{
		nowMillis += commandStepMillis;
		undoSplit();
	}

	public synchronized void userReset()
	{
		nowMillis += commandStepMillis;
		reset();
	}

	public synchronized void userPause()
	{
		nowMillis += commandStepMillis;
		pause();
	}

	/** Drops "setcustomvariable" without an error, like a command LiveSplit could not apply. */
	public synchronized void ignoreCustomVariables()
	{
		ignoreCustomVariables = true;
	}

	/** Lets real time pass, e.g. while a room is being fought. */
	public synchronized void advance(long millis)
	{
		nowMillis += millis;
	}

	// ---- Inspection --------------------------------------------------------------------------

	public synchronized Phase phase()
	{
		return phase;
	}

	public synchronized int splitIndex()
	{
		return splitIndex;
	}

	public synchronized int attemptCount()
	{
		return attemptCount;
	}

	public synchronized Long splitGameTime(int segment)
	{
		return splitGameTimes[segment];
	}

	public synchronized Long splitRealTime(int segment)
	{
		return splitRealTimes[segment];
	}

	public synchronized Long currentGameTime()
	{
		return gameTime();
	}

	public synchronized boolean isGameTimePaused()
	{
		return gameTimePaused;
	}

	public synchronized String timingMethod()
	{
		return timingMethod;
	}

	public synchronized String customVariable(String name)
	{
		return customVariables.get(name);
	}

	/** Every command received from the plugin, in order. */
	public synchronized List<String> received()
	{
		return new ArrayList<>(received);
	}

	/** Commands received from the plugin, without the read-only queries. */
	public synchronized List<String> actions()
	{
		List<String> actions = new ArrayList<>();
		for (String command : received)
		{
			if (!command.startsWith("get") && !command.equals("ping"))
			{
				actions.add(command);
			}
		}
		return actions;
	}

	public synchronized int count(String command)
	{
		return Collections.frequency(received, command);
	}

	/** Commands LiveSplit would have rejected or failed to parse. */
	public synchronized List<String> errors()
	{
		return new ArrayList<>(errors);
	}

	public synchronized List<Attempt> history()
	{
		return new ArrayList<>(history);
	}

	// ---- LiveSplit behaviour ----------------------------------------------------------------

	private void setCustomVariable(String message, String[] args)
	{
		String[] options = null;
		try
		{
			// Unlike Gson.fromJson, an adapter rejects malformed JSON, as LiveSplit's parser does.
			options = args.length < 2 ? null : new Gson().getAdapter(String[].class).fromJson(args[1]);
		}
		catch (IOException | RuntimeException e)
		{
			// Reported below.
		}
		if (options == null || options.length < 2)
		{
			errors.add("setcustomvariable could not parse: " + message);
		}
		else if (!ignoreCustomVariables)
		{
			customVariables.put(options[0], options[1]);
		}
	}

	private long realTime()
	{
		switch (phase)
		{
			case Running:
				return nowMillis - adjustedStartMillis;
			case Paused:
				return timePausedAtMillis;
			case Ended:
				return splitRealTimes[segmentCount - 1];
			default:
				return 0;
		}
	}

	private Long gameTime()
	{
		if (phase == Phase.Ended)
		{
			return splitGameTimes[segmentCount - 1];
		}
		if (gameTimePaused)
		{
			return gameTimePauseTime;
		}
		return loadingTimes == null ? null : realTime() - loadingTimes;
	}

	private void setLoadingTimes(long value)
	{
		loadingTimes = value;
		if (gameTimePaused)
		{
			gameTimePauseTime = realTime() - value;
		}
	}

	private void setGameTimePaused(boolean value)
	{
		if (!value && gameTimePaused)
		{
			Long game = gameTime();
			setLoadingTimes(realTime() - (game != null ? game : realTime()));
		}
		else if (value && !gameTimePaused)
		{
			Long game = gameTime();
			gameTimePauseTime = game != null ? game : realTime();
		}
		gameTimePaused = value;
	}

	private void setGameTime(Long value)
	{
		if (value == null)
		{
			return;
		}
		setLoadingTimes(realTime() - value);
		if (gameTimePaused)
		{
			gameTimePauseTime = value;
		}
	}

	private void start()
	{
		if (phase == Phase.NotRunning)
		{
			phase = Phase.Running;
			splitIndex = 0;
			adjustedStartMillis = nowMillis;
			timePausedAtMillis = 0;
			loadingTimes = null;
			attemptCount++;
		}
	}

	private void split()
	{
		if (phase == Phase.Running && realTime() > 0)
		{
			splitRealTimes[splitIndex] = realTime();
			splitGameTimes[splitIndex] = gameTime();
			splitIndex++;
			if (splitIndex == segmentCount)
			{
				phase = Phase.Ended;
			}
		}
	}

	private void skipSplit()
	{
		if ((phase == Phase.Running || phase == Phase.Paused) && splitIndex < segmentCount - 1)
		{
			splitRealTimes[splitIndex] = null;
			splitGameTimes[splitIndex] = null;
			splitIndex++;
		}
	}

	private void undoSplit()
	{
		if (phase != Phase.NotRunning && splitIndex > 0)
		{
			if (phase == Phase.Ended)
			{
				phase = Phase.Running;
			}
			splitIndex--;
			splitRealTimes[splitIndex] = null;
			splitGameTimes[splitIndex] = null;
		}
	}

	private void reset()
	{
		if (phase != Phase.NotRunning)
		{
			history.add(new Attempt(attemptCount, phase == Phase.Ended, splitGameTimes));
			setGameTimePaused(false);
			loadingTimes = 0L;
			phase = Phase.NotRunning;
			splitIndex = -1;
			Arrays.fill(splitRealTimes, null);
			Arrays.fill(splitGameTimes, null);
		}
	}

	private void pause()
	{
		if (phase == Phase.Running)
		{
			timePausedAtMillis = realTime();
			phase = Phase.Paused;
		}
		else if (phase == Phase.Paused)
		{
			adjustedStartMillis = nowMillis - timePausedAtMillis;
			phase = Phase.Running;
		}
		else if (phase == Phase.NotRunning)
		{
			start();
		}
	}

	/** Port of LiveSplit's {@code TimeSpanParser.Parse} (invariant culture), in milliseconds. */
	static Long parseTime(String text)
	{
		if ("-".equals(text))
		{
			return null;
		}
		int originalLength = text.length();
		String value = text.replaceFirst("^[-−]+", "");
		long factor = value.length() < originalLength ? -1L : 1L;
		long ticks = 0;
		String[] sections = value.split(":", 3);
		if (sections.length > 2)
		{
			String[] daysDotHours = sections[0].split("\\.", 2);
			if (daysDotHours.length == 2)
			{
				ticks += Long.parseLong(daysDotHours[0]) * 864_000_000_000L;
			}
			ticks += Long.parseLong(daysDotHours[daysDotHours.length - 1]) * 36_000_000_000L;
		}
		if (sections.length > 1)
		{
			ticks += Long.parseLong(sections[sections.length - 2]) * 600_000_000L;
		}
		String[] seconds = sections[sections.length - 1].split("\\.", 3);
		ticks += Long.parseLong(seconds[0]) * 10_000_000L;
		if (seconds.length > 1)
		{
			String fraction = seconds[1].length() > 7 ? seconds[1].substring(0, 7) : seconds[1];
			long scale = 1;
			for (int i = fraction.length(); i < 7; i++)
			{
				scale *= 10;
			}
			ticks += Long.parseLong(fraction) * scale;
		}
		return factor * ticks / 10_000L;
	}
}
