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

import java.util.Arrays;

/**
 * The Fractured Archive's encounters and the stage (1-5) each one occupies. Stages 2-4 each have
 * two alternative encounters.
 *
 * <p>Adapted from {@code TfaRoom} in TFA Splits Tracker (see THIRD-PARTY-NOTICES.md).
 */
enum TfaRoom
{
	GUARDIAN(1, "Archive Guardian", "Archive Guardian"),
	EZEKIEL(2, "Ezekiel", "Ezekiel"),
	BORK(2, "Bork", "Bork & the Smorks", "Bork and the Smorks"),
	MOIA(3, "Moia", "Moia"),
	DREADNOTH(3, "Dreadnoth the Jellied", "Dreadnoth the Jellied"),
	DAGONHAI(4, "Dagon'hai Trio", "Dagon'hai Elder & monks", "The Dagon'hai", "Dagon'hai Elder and monks", "Dagon'hai Elder"),
	XARTH(4, "Xarth", "Xarth"),
	OCELLUS(5, "Ocellus", "Ocellus");

	static final int STAGE_COUNT = 5;

	final int stage;
	final String key;
	final String label;
	private final String[] aliases;

	TfaRoom(int stage, String key, String label, String... aliases)
	{
		this.stage = stage;
		this.key = key;
		this.label = label;
		this.aliases = aliases;
	}

	/** Finds an encounter by the name the server uses in challenge messages, or {@code null}. */
	static TfaRoom find(String name)
	{
		if (name == null)
		{
			return null;
		}
		String normalized = name.replace('\u2019', '\'').trim();
		return Arrays.stream(values()).filter(room -> room.key.equalsIgnoreCase(normalized)
			|| room.label.equalsIgnoreCase(normalized)
			|| Arrays.stream(room.aliases).anyMatch(alias -> alias.equalsIgnoreCase(normalized))).findFirst().orElse(null);
	}
}
