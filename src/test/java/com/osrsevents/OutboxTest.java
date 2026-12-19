package com.osrsevents;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import java.time.Instant;
import java.util.List;
import org.junit.Test;

public class OutboxTest
{
	private static final Instant NOW = Instant.parse("2026-12-18T20:00:00Z");

	private static Outbox.Pending report(String name, Instant at)
	{
		return new Outbox.Pending(new ApiModels.Completion(name, "npc_kill", name, 1, "Sample", at.toString(), null), at);
	}

	private static int failUntilHeld(Outbox outbox, Outbox.Pending pending)
	{
		for (int i = 1; i < Outbox.MAX_ATTEMPTS; i++)
		{
			assertEquals(0, outbox.failed(pending));
			assertSame(pending, outbox.next());
		}
		return outbox.failed(pending);
	}

	@Test
	public void aFailedReportGoesBackToTheFront()
	{
		Outbox outbox = new Outbox();
		Outbox.Pending first = report("Zulrah", NOW);
		outbox.add(first);
		outbox.add(report("Vorkath", NOW));

		Outbox.Pending sent = outbox.next();
		assertEquals(0, outbox.failed(sent));
		assertSame(first, outbox.next());
	}

	@Test
	public void afterTheLastAttemptTheWholeQueueIsHeldNotDropped()
	{
		Outbox outbox = new Outbox();
		Outbox.Pending first = report("Zulrah", NOW);
		outbox.add(first);
		outbox.add(report("Vorkath", NOW));

		assertEquals(2, failUntilHeld(outbox, outbox.next()));
		assertTrue(outbox.isEmpty());
		assertEquals(2, outbox.held());

		assertEquals(2, outbox.resume());
		assertEquals(0, outbox.held());
		Outbox.Pending again = outbox.next();
		assertSame(first, again);
		assertEquals(0, again.attempts);
		assertEquals("Vorkath", outbox.next().completion.name);
		assertNull(outbox.next());
	}

	@Test
	public void resumedReportsGoBeforeNewOnes()
	{
		Outbox outbox = new Outbox();
		outbox.add(report("Zulrah", NOW));
		failUntilHeld(outbox, outbox.next());
		outbox.add(report("Vorkath", NOW));

		outbox.resume();
		assertEquals("Zulrah", outbox.next().completion.name);
		assertEquals("Vorkath", outbox.next().completion.name);
	}

	@Test
	public void reportsOlderThanHalfAnHourAreLetGo()
	{
		Outbox outbox = new Outbox();
		outbox.add(report("Old", NOW.minus(Outbox.GIVE_UP).minusSeconds(1)));
		failUntilHeld(outbox, outbox.next());
		outbox.add(report("Queued old", NOW.minus(Outbox.GIVE_UP).minusSeconds(1)));
		outbox.add(report("Fresh", NOW.minus(Outbox.GIVE_UP).plusSeconds(1)));

		List<Outbox.Pending> expired = outbox.expire(NOW);

		assertEquals(2, expired.size());
		assertEquals(0, outbox.held());
		assertEquals("Fresh", outbox.next().completion.name);
		assertNull(outbox.next());
	}
}
