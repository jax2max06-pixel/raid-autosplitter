/*
 * Copyright (c) 2026, Raid Auto Splitter contributors
 * SPDX-License-Identifier: BSD-2-Clause (see LICENSE)
 */
package com.raidautosplitter.detection.tfa;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

/** The sample LiveSplit splits file must have one segment per Fractured Archive stage. */
public class SampleSplitsFileTest
{
	@Test
	public void sampleSplitsFileHasOneSegmentPerStage() throws Exception
	{
		File file = new File("samples/TheFracturedArchive.lss");
		assertTrue(file.getAbsolutePath(), file.isFile());
		DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
		factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
		Document document = factory.newDocumentBuilder().parse(file);

		Element run = document.getDocumentElement();
		assertEquals("Run", run.getTagName());
		assertEquals("1.7.0", run.getAttribute("version"));
		assertEquals("00:00:00", text(run, "Offset"));

		NodeList segments = run.getElementsByTagName("Segment");
		List<String> names = new ArrayList<>();
		for (int i = 0; i < segments.getLength(); i++)
		{
			names.add(text((Element) segments.item(i), "Name"));
		}
		assertEquals(TfaRoom.STAGE_COUNT, names.size());
		assertEquals(List.of("Archive Guardian", "Ezekiel / Bork", "Moia / Dreadnoth", "Dagon'hai / Xarth", "Ocellus"), names);
	}

	private static String text(Element parent, String tag)
	{
		return parent.getElementsByTagName(tag).item(0).getTextContent();
	}
}
