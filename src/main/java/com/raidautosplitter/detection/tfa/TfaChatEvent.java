/*
 * Copyright (c) 2026, Raid Auto Splitter contributors
 * SPDX-License-Identifier: BSD-2-Clause (see LICENSE)
 */
package com.raidautosplitter.detection.tfa;

/** One recognised Fractured Archive game message. */
final class TfaChatEvent
{
	enum Kind
	{
		CHALLENGE_STARTED,
		CHALLENGE_COMPLETED,
		RAID_COMPLETED,
		RAID_FAILED,
		RAID_ABANDONED
	}

	final Kind kind;
	/** The message with formatting removed; used for duplicate detection. */
	final String text;
	/** The encounter name as the server wrote it, for challenge messages. */
	final String roomName;
	/** The recognised encounter, or {@code null} when the name is not known. */
	final TfaRoom room;
	final long durationMillis;
	final long totalMillis;

	TfaChatEvent(Kind kind, String text, String roomName, TfaRoom room, long durationMillis, long totalMillis)
	{
		this.kind = kind;
		this.text = text;
		this.roomName = roomName;
		this.room = room;
		this.durationMillis = durationMillis;
		this.totalMillis = totalMillis;
	}
}
