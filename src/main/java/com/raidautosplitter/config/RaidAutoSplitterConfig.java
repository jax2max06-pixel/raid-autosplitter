/*
 * Copyright (c) 2026, Raid Auto Splitter contributors
 * SPDX-License-Identifier: BSD-2-Clause (see LICENSE)
 */
package com.raidautosplitter.config;

import com.raidautosplitter.livesplit.LiveSplitEndpoint;
import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.ConfigSection;
import net.runelite.client.config.Range;

@ConfigGroup(RaidAutoSplitterConfig.GROUP)
public interface RaidAutoSplitterConfig extends Config
{
	String GROUP = "raidautosplitter";
	String HOST = "host";
	String PORT = "port";
	String CONNECTION_MESSAGES = "connectionMessages";
	String AUTO_START = "autoStart";
	String AUTO_SPLIT = "autoSplit";
	String AUTO_RESET = "autoReset";
	String SYNC_GAME_TIME = "syncGameTime";
	String SWITCH_TO_GAME_TIME = "switchToGameTime";
	String TFA_ENABLED = "tfaEnabled";

	@ConfigSection(
		name = "LiveSplit connection",
		description = "Where LiveSplit's WebSocket server is listening (Control > Start WebSocket Server)",
		position = 0
	)
	String connectionSection = "connection";

	@ConfigSection(
		name = "Timer control",
		description = "What the plugin is allowed to do to the LiveSplit timer",
		position = 1
	)
	String timerSection = "timer";

	@ConfigSection(
		name = "Raids",
		description = "Raids that control LiveSplit",
		position = 2
	)
	String raidsSection = "raids";

	@ConfigItem(
		keyName = HOST,
		name = "Host",
		description = "Computer running LiveSplit; 127.0.0.1 is this computer",
		section = connectionSection,
		position = 0
	)
	default String host()
	{
		return LiveSplitEndpoint.DEFAULT_HOST;
	}

	@Range(min = 1, max = 65535)
	@ConfigItem(
		keyName = PORT,
		name = "Port",
		description = "LiveSplit's server port (Settings > Server Port, default 16834)",
		section = connectionSection,
		position = 1
	)
	default int port()
	{
		return LiveSplitEndpoint.DEFAULT_PORT;
	}

	@ConfigItem(
		keyName = CONNECTION_MESSAGES,
		name = "Connection messages",
		description = "Post a chat message when the LiveSplit connection opens or is lost",
		section = connectionSection,
		position = 2
	)
	default boolean connectionMessages()
	{
		return true;
	}

	@ConfigItem(
		keyName = AUTO_START,
		name = "Start",
		description = "Start the timer when a raid begins. The plugin's previous attempt is reset first; an attempt you started yourself is left alone",
		section = timerSection,
		position = 0
	)
	default boolean autoStart()
	{
		return true;
	}

	@ConfigItem(
		keyName = AUTO_SPLIT,
		name = "Split",
		description = "Split when the server reports a completed room; the final room finishes the run",
		section = timerSection,
		position = 1
	)
	default boolean autoSplit()
	{
		return true;
	}

	@ConfigItem(
		keyName = AUTO_RESET,
		name = "Reset on failure",
		description = "Reset the timer when the game confirms the raid was failed or abandoned",
		section = timerSection,
		position = 2
	)
	default boolean autoReset()
	{
		return false;
	}

	@ConfigItem(
		keyName = SYNC_GAME_TIME,
		name = "Sync game time",
		description = "Set LiveSplit's game time to the server-reported raid time at every split",
		section = timerSection,
		position = 3
	)
	default boolean syncGameTime()
	{
		return true;
	}

	@ConfigItem(
		keyName = SWITCH_TO_GAME_TIME,
		name = "Compare against game time",
		description = "Switch LiveSplit to game time when a run starts (requires Sync game time)",
		section = timerSection,
		position = 4
	)
	default boolean switchToGameTime()
	{
		return true;
	}

	@ConfigItem(
		keyName = TFA_ENABLED,
		name = "The Fractured Archive",
		description = "Time Fractured Archive raids: Archive Guardian, three middle rooms and Ocellus",
		section = raidsSection,
		position = 0
	)
	default boolean tfaEnabled()
	{
		return true;
	}
}
