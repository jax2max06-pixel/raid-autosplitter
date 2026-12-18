/*
 * Copyright (c) 2026, Raid Auto Splitter contributors
 * SPDX-License-Identifier: BSD-2-Clause (see LICENSE)
 */
package com.raidautosplitter.testing;

import com.raidautosplitter.timing.TimerSettings;

/** Mutable timer settings; the defaults match the plugin's configuration defaults. */
public final class TestTimerSettings implements TimerSettings
{
	public volatile boolean autoStart = true;
	public volatile boolean autoSplit = true;
	public volatile boolean autoReset = false;
	public volatile boolean syncGameTime = true;
	public volatile boolean switchToGameTime = true;

	@Override
	public boolean autoStart()
	{
		return autoStart;
	}

	@Override
	public boolean autoSplit()
	{
		return autoSplit;
	}

	@Override
	public boolean autoReset()
	{
		return autoReset;
	}

	@Override
	public boolean syncGameTime()
	{
		return syncGameTime;
	}

	@Override
	public boolean switchToGameTime()
	{
		return switchToGameTime;
	}
}
