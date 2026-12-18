/*
 * Copyright (c) 2026, Raid Auto Splitter contributors
 * SPDX-License-Identifier: BSD-2-Clause (see LICENSE)
 */
package com.raidautosplitter.timing;

import com.raidautosplitter.detection.RaidEvent;
import java.util.function.Predicate;

/** What a raid event makes the plugin do to the timer; the user switches each on or off. */
public enum TimerAction
{
	START(TimerSettings::autoStart),
	SPLIT(TimerSettings::autoSplit),
	RESET(TimerSettings::autoReset);

	private final Predicate<TimerSettings> enabled;

	TimerAction(Predicate<TimerSettings> enabled)
	{
		this.enabled = enabled;
	}

	boolean isEnabled(TimerSettings settings)
	{
		return enabled.test(settings);
	}

	static TimerAction of(RaidEvent event)
	{
		switch (event.getType())
		{
			case RUN_STARTED:
				return START;
			case SPLIT:
				return SPLIT;
			case RUN_FAILED:
			case RUN_ABANDONED:
				return RESET;
			default:
				throw new IllegalArgumentException("No timer action for " + event);
		}
	}
}
