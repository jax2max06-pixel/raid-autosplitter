/*
 * Copyright (c) 2026, Raid Auto Splitter contributors
 * SPDX-License-Identifier: BSD-2-Clause (see LICENSE)
 */
package com.raidautosplitter.config;

import com.raidautosplitter.timing.TimerSettings;
import java.util.Objects;

/** Exposes the plugin configuration to the timing layer, read live on every decision. */
public final class ConfigTimerSettings implements TimerSettings
{
	private final RaidAutoSplitterConfig config;

	public ConfigTimerSettings(RaidAutoSplitterConfig config)
	{
		this.config = Objects.requireNonNull(config);
	}

	@Override
	public boolean autoStart()
	{
		return config.autoStart();
	}

	@Override
	public boolean autoSplit()
	{
		return config.autoSplit();
	}

	@Override
	public boolean autoReset()
	{
		return config.autoReset();
	}

	@Override
	public boolean syncGameTime()
	{
		return config.syncGameTime();
	}

	@Override
	public boolean switchToGameTime()
	{
		return config.switchToGameTime();
	}
}
