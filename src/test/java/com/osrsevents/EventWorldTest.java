package com.osrsevents;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import java.util.EnumSet;
import net.runelite.api.WorldType;
import org.junit.Test;

public class EventWorldTest
{
	@Test
	public void normalWorldsCount()
	{
		assertTrue(EventWorld.counts(EnumSet.noneOf(WorldType.class)));
		assertTrue(EventWorld.counts(EnumSet.of(WorldType.MEMBERS, WorldType.SKILL_TOTAL)));
		assertTrue(EventWorld.counts(EnumSet.of(WorldType.MEMBERS, WorldType.PVP, WorldType.HIGH_RISK)));
	}

	@Test
	public void separateGameModesDoNot()
	{
		assertFalse(EventWorld.counts(EnumSet.of(WorldType.MEMBERS, WorldType.SEASONAL)));
		assertFalse(EventWorld.counts(EnumSet.of(WorldType.MEMBERS, WorldType.HARDCORE_MAIN)));
		assertFalse(EventWorld.counts(EnumSet.of(WorldType.DEADMAN)));
		assertFalse(EventWorld.counts(EnumSet.of(WorldType.MEMBERS, WorldType.FRESH_START_WORLD)));
		assertFalse(EventWorld.counts(EnumSet.of(WorldType.LAST_MAN_STANDING)));
	}
}
