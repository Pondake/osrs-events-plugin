package com.osrsevents;

/**
 * The game messages that announce a pet. None of them names the pet, so the
 * plugin reads it from the new follower or the new inventory item.
 *
 * Wording from the OSRS Wiki's Pet page.
 */
enum PetMessage
{
	FOLLOWER("You have a funny feeling like you're being followed."),
	BACKPACK("You feel something weird sneaking into your backpack.");

	private final String text;

	PetMessage(String text)
	{
		this.text = text;
	}

	/** The duplicate-pet line ("would have been followed") is no pet received, so it is not one of these. */
	static PetMessage parse(String message)
	{
		String line = message.trim();
		for (PetMessage pet : values())
		{
			if (pet.text.equals(line))
			{
				return pet;
			}
		}
		return null;
	}
}
