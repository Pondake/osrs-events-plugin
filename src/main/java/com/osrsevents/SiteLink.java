package com.osrsevents;

import net.runelite.client.util.Text;
import okhttp3.HttpUrl;

/**
 * The settings pages the plugin sends a player to. Only these are ever made
 * clickable: a chat line is searched for one of our own addresses, never for
 * whatever address happens to be in it.
 */
enum SiteLink
{
	/** Where a plugin code is created. */
	PLUGIN_CODE("/settings/runelite"),
	/** Where the OSRS names on the account are set. */
	CHARACTERS("/settings/connections");

	private final String path;

	SiteLink(String path)
	{
		this.path = path;
	}

	/** The page on the configured server, or null when that is not a usable address. */
	String url(String serverUrl)
	{
		HttpUrl base = OsrsEventsApi.baseUrl(serverUrl);

		return base == null ? null : base.resolve(path).toString();
	}

	/** The address of ours in this text, plain or as the chatbox holds it, or null. */
	static String find(String text, String serverUrl)
	{
		if (text == null)
		{
			return null;
		}

		String plain = Text.removeTags(text);
		for (SiteLink link : values())
		{
			String url = link.url(serverUrl);
			if (url != null && plain.contains(url))
			{
				return url;
			}
		}

		return null;
	}
}
