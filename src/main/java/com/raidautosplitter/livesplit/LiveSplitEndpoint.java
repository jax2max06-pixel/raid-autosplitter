/*
 * Copyright (c) 2026, Raid Auto Splitter contributors
 * SPDX-License-Identifier: BSD-2-Clause (see LICENSE)
 */
package com.raidautosplitter.livesplit;

/** Builds the URL of LiveSplit's WebSocket command server. */
public final class LiveSplitEndpoint
{
	public static final String DEFAULT_HOST = "127.0.0.1";
	public static final int DEFAULT_PORT = 16834;
	public static final String PATH = "/livesplit";

	private LiveSplitEndpoint()
	{
	}

	public static String url(String host, int port)
	{
		String name = host == null ? "" : host.trim();
		if (name.isEmpty())
		{
			name = DEFAULT_HOST;
		}
		if (name.indexOf(':') >= 0 && !name.startsWith("["))
		{
			name = "[" + name + "]";
		}
		return "ws://" + name + ":" + port + PATH;
	}
}
