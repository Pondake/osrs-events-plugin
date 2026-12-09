package com.osrsevents;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;
import net.runelite.api.WorldType;

/**
 * Event standings follow the main game's hiscores. These worlds keep their own
 * characters, economy or drop rates, so nothing done there counts.
 */
final class EventWorld
{
	private static final Set<WorldType> EXCLUDED = EnumSet.of(
		WorldType.SEASONAL,
		WorldType.DEADMAN,
		WorldType.HARDCORE_MAIN,
		WorldType.FRESH_START_WORLD,
		WorldType.BETA_WORLD,
		WorldType.TOURNAMENT_WORLD,
		WorldType.QUEST_SPEEDRUNNING,
		WorldType.NOSAVE_MODE,
		WorldType.LAST_MAN_STANDING,
		WorldType.PVP_ARENA
	);

	private EventWorld()
	{
	}

	static boolean counts(Set<WorldType> types)
	{
		return types == null || Collections.disjoint(types, EXCLUDED);
	}
}
