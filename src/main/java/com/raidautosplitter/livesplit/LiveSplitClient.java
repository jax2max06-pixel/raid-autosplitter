/*
 * Copyright (c) 2026, Raid Auto Splitter contributors
 * SPDX-License-Identifier: BSD-2-Clause (see LICENSE)
 */
package com.raidautosplitter.livesplit;

/** A connection to LiveSplit's command server. */
public interface LiveSplitClient
{
	boolean isConnected();

	/**
	 * Opens a session bound to the current connection, without blocking. Every command of one
	 * decision goes through one session, so if the connection drops mid-way the rest of that
	 * decision is abandoned instead of being sent on a later connection.
	 *
	 * @throws LiveSplitException when LiveSplit is not connected
	 */
	LiveSplitSession openSession() throws LiveSplitException;
}
