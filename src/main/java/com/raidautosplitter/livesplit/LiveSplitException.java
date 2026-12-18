/*
 * Copyright (c) 2026, Raid Auto Splitter contributors
 * SPDX-License-Identifier: BSD-2-Clause (see LICENSE)
 */
package com.raidautosplitter.livesplit;

/** LiveSplit could not be reached, did not answer, or answered unexpectedly. */
public class LiveSplitException extends Exception
{
	public LiveSplitException(String message)
	{
		super(message);
	}

	public LiveSplitException(String message, Throwable cause)
	{
		super(message, cause);
	}
}
