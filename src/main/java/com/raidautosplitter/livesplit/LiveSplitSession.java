/*
 * Copyright (c) 2026, Raid Auto Splitter contributors
 * SPDX-License-Identifier: BSD-2-Clause (see LICENSE)
 */
package com.raidautosplitter.livesplit;

import java.util.Arrays;
import java.util.List;

/**
 * Commands sent over one LiveSplit connection. LiveSplit answers only query commands, one text
 * message each, in the order they were received.
 */
public interface LiveSplitSession
{
	/** Sends commands that LiveSplit does not answer. */
	void send(List<String> commands) throws LiveSplitException;

	/** Sends query commands and waits for their answers, in order. */
	List<String> query(List<String> commands) throws LiveSplitException;

	/** Drops the connection, e.g. after an answer that does not match the protocol. */
	void abort(String reason);

	default void send(String... commands) throws LiveSplitException
	{
		send(Arrays.asList(commands));
	}

	default List<String> query(String... commands) throws LiveSplitException
	{
		return query(Arrays.asList(commands));
	}
}
