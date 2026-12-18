/*
 * Copyright (c) 2026, Raid Auto Splitter contributors
 * SPDX-License-Identifier: BSD-2-Clause (see LICENSE)
 */
package com.raidautosplitter.detection;

/**
 * A raid the auto splitter can time. Each raid has its own detector; all detectors share one
 * LiveSplit controller. Chambers of Xeric, Theatre of Blood and Tombs of Amascut will be added
 * here alongside their detectors in later milestones.
 */
public enum RaidType
{
	TFA("The Fractured Archive");

	private final String displayName;

	RaidType(String displayName)
	{
		this.displayName = displayName;
	}

	public String getDisplayName()
	{
		return displayName;
	}
}
