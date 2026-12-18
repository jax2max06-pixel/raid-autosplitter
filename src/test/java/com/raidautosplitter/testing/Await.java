/*
 * Copyright (c) 2026, Raid Auto Splitter contributors
 * SPDX-License-Identifier: BSD-2-Clause (see LICENSE)
 */
package com.raidautosplitter.testing;

import java.util.function.BooleanSupplier;

/** Waits for asynchronous effects in tests. */
public final class Await
{
	private Await()
	{
	}

	public static void until(String description, BooleanSupplier condition)
	{
		until(description, condition, 5_000L);
	}

	public static void until(String description, BooleanSupplier condition, long timeoutMillis)
	{
		long deadline = System.nanoTime() + timeoutMillis * 1_000_000L;
		while (!condition.getAsBoolean())
		{
			if (System.nanoTime() > deadline)
			{
				throw new AssertionError("Timed out waiting for " + description);
			}
			try
			{
				Thread.sleep(5);
			}
			catch (InterruptedException e)
			{
				Thread.currentThread().interrupt();
				throw new AssertionError("Interrupted waiting for " + description);
			}
		}
	}

	/** Asserts that a condition stays false for the given time. */
	public static void never(String description, BooleanSupplier condition, long millis)
	{
		long deadline = System.nanoTime() + millis * 1_000_000L;
		while (System.nanoTime() < deadline)
		{
			if (condition.getAsBoolean())
			{
				throw new AssertionError("Unexpectedly saw " + description);
			}
			try
			{
				Thread.sleep(5);
			}
			catch (InterruptedException e)
			{
				Thread.currentThread().interrupt();
				throw new AssertionError("Interrupted while checking " + description);
			}
		}
	}
}
