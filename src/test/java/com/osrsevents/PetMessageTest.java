package com.osrsevents;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import org.junit.Test;

public class PetMessageTest
{
	private static PetMessage parse(String message)
	{
		return PetMessage.parse(message.replaceAll("<[^>]*>", ""));
	}

	@Test
	public void readsAPetThatFollows()
	{
		assertEquals(PetMessage.FOLLOWER, parse("<col=ef1020>You have a funny feeling like you're being followed.</col>"));
	}

	@Test
	public void readsAPetInTheBackpack()
	{
		assertEquals(PetMessage.BACKPACK, parse("<col=ef1020>You feel something weird sneaking into your backpack.</col>"));
	}

	@Test
	public void ignoresAPetAlreadyOwned()
	{
		assertNull(parse("You have a funny feeling like you would have been followed..."));
	}
}
