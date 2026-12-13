package com.osrsevents;

import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The game messages that announce a player you killed. The game picks one of
 * these at random; the wording is the OSRS Wiki's Transcript:Player killing.
 *
 * Clan Wars has lines of its own, which are left out on purpose: a fight
 * there risks nothing, and a square asking for player kills means real ones.
 */
final class PlayerKill
{
	/** The wiki page a "kill N players" task links to, which is what the server matches on. */
	static final String TASK = "Player killing";

	private static final String NAME = "(?<name>[A-Za-z0-9_\\- \\u00A0]{1,12})";

	private static final List<Pattern> LINES = Arrays.asList(
		Pattern.compile("You have defeated " + NAME + "\\."),
		Pattern.compile("You were clearly a better fighter than " + NAME + "\\."),
		Pattern.compile(NAME + " was no match for you\\."),
		Pattern.compile("With a crushing blow you finish " + NAME + "\\."),
		Pattern.compile(NAME + " didn't stand a chance against you\\."),
		Pattern.compile("Can anyone defeat you\\? Certainly not " + NAME + "\\."),
		Pattern.compile(NAME + " falls before your might\\."),
		Pattern.compile("A humiliating defeat for " + NAME + "\\."),
		Pattern.compile("What was " + NAME + " thinking challenging you\\.\\.\\."),
		Pattern.compile("What an embarrassing performance by " + NAME + "\\."),
		Pattern.compile("RIP " + NAME + "\\.")
	);

	private PlayerKill()
	{
	}

	/** The name of the player killed, or null when the line is not a kill. */
	static String parse(String message)
	{
		String line = message.trim();
		for (Pattern pattern : LINES)
		{
			Matcher matcher = pattern.matcher(line);
			if (matcher.matches())
			{
				return matcher.group("name");
			}
		}
		return null;
	}
}
