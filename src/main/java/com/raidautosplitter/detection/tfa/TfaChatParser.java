/*
 * Copyright (c) 2026, Zach (LogicalSoIutions)
 * Copyright (c) 2026, Raid Auto Splitter contributors
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *
 * 1. Redistributions of source code must retain the above copyright notice, this
 *    list of conditions and the following disclaimer.
 *
 * 2. Redistributions in binary form must reproduce the above copyright notice,
 *    this list of conditions and the following disclaimer in the documentation
 *    and/or other materials provided with the distribution.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
 * AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
 * IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
 * DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE LIABLE FOR
 * ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES
 * (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES;
 * LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND
 * ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT
 * (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
 * SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */
package com.raidautosplitter.detection.tfa;

import java.math.BigDecimal;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Recognises the Fractured Archive's server game messages.
 *
 * <p>The message patterns, the failure/abandon messages and {@link #parseTime} are adapted from
 * {@code TfaTracker} in TFA Splits Tracker (see THIRD-PARTY-NOTICES.md). Both personal-best
 * suffixes ({@code " (new personal best)"} and {@code ". Personal best: 1:54.60"}) are accepted.
 */
final class TfaChatParser
{
	private static final String TIME = "(\\d+:\\d{2}(?::\\d{2})?(?:\\.\\d{1,3})?)";
	private static final Pattern START = Pattern.compile("^Challenge started: (.+)\\.$");
	private static final Pattern COMPLETE = Pattern.compile("^Challenge complete: (.+)\\. Duration: " + TIME + "\\. Total: " + TIME + ".*$");
	private static final Pattern TOTAL = Pattern.compile("^The Fractured Archive: Total completion time: " + TIME + ".*$");
	private static final Pattern TAG = Pattern.compile("<[^>]*>");
	static final String FAILED = "You failed to survive the Fractured Archive.";
	static final String ABANDONED = "You abandon the raid and leave the Fractured Archive.";

	private TfaChatParser()
	{
	}

	/** Removes formatting tags and non-breaking spaces from a chat message. */
	static String clean(String raw)
	{
		return raw == null ? "" : TAG.matcher(raw).replaceAll("").replace('\u00a0', ' ').trim();
	}

	/** Returns the parsed message, or {@code null} when it is not a Fractured Archive timing message. */
	static TfaChatEvent parse(String raw)
	{
		String text = clean(raw);
		Matcher complete = COMPLETE.matcher(text);
		if (complete.matches())
		{
			String name = complete.group(1).trim();
			return new TfaChatEvent(TfaChatEvent.Kind.CHALLENGE_COMPLETED, text, name, TfaRoom.find(name),
				parseTime(complete.group(2)), parseTime(complete.group(3)));
		}
		Matcher start = START.matcher(text);
		if (start.matches())
		{
			String name = start.group(1).trim();
			return new TfaChatEvent(TfaChatEvent.Kind.CHALLENGE_STARTED, text, name, TfaRoom.find(name), -1, -1);
		}
		Matcher total = TOTAL.matcher(text);
		if (total.matches())
		{
			return new TfaChatEvent(TfaChatEvent.Kind.RAID_COMPLETED, text, null, null, -1, parseTime(total.group(1)));
		}
		if (FAILED.equals(text))
		{
			return new TfaChatEvent(TfaChatEvent.Kind.RAID_FAILED, text, null, null, -1, -1);
		}
		if (ABANDONED.equals(text))
		{
			return new TfaChatEvent(TfaChatEvent.Kind.RAID_ABANDONED, text, null, null, -1, -1);
		}
		return null;
	}

	/** Parses {@code m:ss[.fff]} or {@code h:mm:ss[.fff]} into milliseconds. */
	static long parseTime(String value)
	{
		String[] parts = value.split(":");
		long seconds = 0;
		for (int i = 0; i < parts.length - 1; i++)
		{
			seconds = (seconds + Long.parseLong(parts[i])) * 60;
		}
		return seconds * 1000 + new BigDecimal(parts[parts.length - 1]).movePointRight(3).longValueExact();
	}
}
