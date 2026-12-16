package com.osrsevents;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import org.junit.Test;

public class SiteLinkTest
{
	private static final String SERVER = "https://osrs-events.com";

	@Test
	public void followsTheServerSetting()
	{
		assertEquals("https://osrs-events.com/settings/runelite", SiteLink.PLUGIN_CODE.url(SERVER));
		assertEquals("http://127.0.0.1:8010/settings/connections", SiteLink.CHARACTERS.url("http://127.0.0.1:8010"));
		assertNull(SiteLink.PLUGIN_CODE.url("osrs-events.com"));
	}

	@Test
	public void findsOurAddressInAChatLine()
	{
		assertEquals("https://osrs-events.com/settings/runelite",
			SiteLink.find("<col=a34000>OSRS Events: </col>Create a new one at <col=a34000>https://osrs-events.com/settings/runelite</col>.", SERVER));
		assertEquals("https://osrs-events.com/settings/connections",
			SiteLink.find("Add it at https://osrs-events.com/settings/connections.", SERVER));
	}

	@Test
	public void ignoresEveryOtherAddress()
	{
		assertNull(SiteLink.find("Create one at https://example.com/settings/runelite", SERVER));
		assertNull(SiteLink.find("Connected to https://osrs-events.com.", SERVER));
		assertNull(SiteLink.find(null, SERVER));
	}
}
