/*
 * Copyright (c) 2026, Raid Auto Splitter contributors
 * SPDX-License-Identifier: BSD-2-Clause (see LICENSE)
 */
package com.raidautosplitter;

import com.google.inject.Provides;
import com.raidautosplitter.config.ConfigTimerSettings;
import com.raidautosplitter.config.RaidAutoSplitterConfig;
import com.raidautosplitter.detection.RaidDetector;
import com.raidautosplitter.detection.tfa.TfaDetector;
import com.raidautosplitter.livesplit.LiveSplitEndpoint;
import com.raidautosplitter.livesplit.LiveSplitWebSocketClient;
import com.raidautosplitter.timing.SplitController;
import com.raidautosplitter.timing.TimerAction;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.BooleanSupplier;
import javax.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.ChatMessageType;
import net.runelite.client.chat.ChatMessageManager;
import net.runelite.client.chat.QueuedMessage;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import okhttp3.OkHttpClient;

/**
 * Wires the independent raid detectors to the shared LiveSplit controller. The plugin shows no
 * timing information in game; LiveSplit is the only place times appear.
 */
@Slf4j
@PluginDescriptor(
	name = "Raid Auto Splitter",
	description = "Starts, splits and resets LiveSplit from server-reported raid times",
	tags = {"livesplit", "splits", "autosplitter", "timer", "speedrun", "raid", "tfa", "fractured", "archive"}
)
public class RaidAutoSplitterPlugin extends Plugin
{
	@Inject
	private OkHttpClient okHttpClient;

	@Inject
	private EventBus eventBus;

	@Inject
	private ChatMessageManager chatMessageManager;

	@Inject
	private RaidAutoSplitterConfig config;

	private ScheduledExecutorService executor;
	private LiveSplitWebSocketClient liveSplit;
	private volatile SplitController controller;
	private final List<DetectorRegistration> detectors = new ArrayList<>();

	@Provides
	RaidAutoSplitterConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(RaidAutoSplitterConfig.class);
	}

	@Override
	protected void startUp()
	{
		executor = Executors.newSingleThreadScheduledExecutor(task ->
		{
			Thread thread = new Thread(task, "raid-auto-splitter");
			thread.setDaemon(true);
			return thread;
		});
		liveSplit = new LiveSplitWebSocketClient(okHttpClient, executor, this::onConnectionChanged);
		controller = new SplitController(liveSplit, new ConfigTimerSettings(config), executor);

		// One detector per raid, all feeding the same controller.
		detectors.add(new DetectorRegistration(new TfaDetector(controller, System::currentTimeMillis), config::tfaEnabled));

		updateDetectors();
		liveSplit.start(endpoint());
	}

	@Override
	protected void shutDown()
	{
		synchronized (detectors)
		{
			for (DetectorRegistration registration : detectors)
			{
				registration.setEnabled(false);
			}
			detectors.clear();
		}
		liveSplit.stop();
		executor.shutdownNow();
		liveSplit = null;
		controller = null;
		executor = null;
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged event)
	{
		if (!RaidAutoSplitterConfig.GROUP.equals(event.getGroup()) || liveSplit == null)
		{
			return;
		}
		switch (event.getKey())
		{
			case RaidAutoSplitterConfig.HOST:
			case RaidAutoSplitterConfig.PORT:
				liveSplit.start(endpoint());
				break;
			case RaidAutoSplitterConfig.TFA_ENABLED:
				updateDetectors();
				break;
			case RaidAutoSplitterConfig.AUTO_START:
				invalidatePending(TimerAction.START);
				break;
			case RaidAutoSplitterConfig.AUTO_SPLIT:
				invalidatePending(TimerAction.SPLIT);
				break;
			case RaidAutoSplitterConfig.AUTO_RESET:
				invalidatePending(TimerAction.RESET);
				break;
			default:
				// The other options are read live.
				break;
		}
	}

	private void invalidatePending(TimerAction action)
	{
		SplitController current = controller;
		if (current != null)
		{
			current.invalidatePending(action);
		}
	}

	private void updateDetectors()
	{
		synchronized (detectors)
		{
			for (DetectorRegistration registration : detectors)
			{
				registration.setEnabled(registration.enabled.getAsBoolean());
			}
		}
	}

	private String endpoint()
	{
		return LiveSplitEndpoint.url(config.host(), config.port());
	}

	private void onConnectionChanged(boolean connected, String endpoint)
	{
		log.debug("LiveSplit {} at {}", connected ? "connected" : "disconnected", endpoint);
		SplitController current = controller;
		if (connected && current != null)
		{
			current.onConnected();
		}
		if (config.connectionMessages())
		{
			// ChatMessageManager.queue is thread-safe; the message is shown on the next client tick.
			chatMessageManager.queue(QueuedMessage.builder()
				.type(ChatMessageType.CONSOLE)
				.runeLiteFormattedMessage(connected
					? "Raid Auto Splitter: connected to LiveSplit."
					: "Raid Auto Splitter: lost connection to LiveSplit.")
				.build());
		}
	}

	private final class DetectorRegistration
	{
		private final RaidDetector detector;
		private final BooleanSupplier enabled;
		private boolean registered;

		DetectorRegistration(RaidDetector detector, BooleanSupplier enabled)
		{
			this.detector = detector;
			this.enabled = enabled;
		}

		void setEnabled(boolean enable)
		{
			if (enable == registered)
			{
				return;
			}
			if (enable)
			{
				detector.reset();
				eventBus.register(detector);
			}
			else
			{
				eventBus.unregister(detector);
				detector.reset();
				controller.cancel(detector.raid());
			}
			registered = enable;
			log.debug("{} detector {}", detector.raid().getDisplayName(), enable ? "enabled" : "disabled");
		}
	}
}
