package com.osrsevents;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import org.junit.Test;

public class PlayerKillTest
{
	@Test
	public void readsEveryKillLine()
	{
		String[] lines = {
			"You have defeated Zezima.",
			"You were clearly a better fighter than Zezima.",
			"Zezima was no match for you.",
			"With a crushing blow you finish Zezima.",
			"Zezima didn't stand a chance against you.",
			"Can anyone defeat you? Certainly not Zezima.",
			"Zezima falls before your might.",
			"A humiliating defeat for Zezima.",
			"What was Zezima thinking challenging you...",
			"What an embarrassing performance by Zezima.",
			"RIP Zezima.",
		};
		for (String line : lines)
		{
			assertEquals(line, "Zezima", PlayerKill.parse(line));
		}
	}

	@Test
	public void keepsAPlayerNameWithSpaces()
	{
		assertEquals("Iron Main 1", PlayerKill.parse("RIP Iron Main 1."));
		assertEquals("Iron Main", PlayerKill.parse("Iron Main falls before your might."));
	}

	@Test
	public void ignoresClanWarsAndOtherLines()
	{
		assertNull(PlayerKill.parse("You have obliterated Zezima."));
		assertNull(PlayerKill.parse("You have met a glorious death in battle."));
		assertNull(PlayerKill.parse("Oh dear, you are dead!"));
		assertNull(PlayerKill.parse("You have defeated somebody whose name is far too long."));
	}
}
