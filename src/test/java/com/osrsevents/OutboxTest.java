package com.osrsevents;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.Test;

public class OutboxTest
{
	private static final Instant NOW = Instant.parse("2026-12-18T20:00:00Z");

	private static Outbox.Pending report(String name, Instant at)
	{
		return new Outbox.Pending(new ApiModels.Completion(name, "npc_kill", name, 1, "Sample", at.toString(), null), "https://osrs-events.com/");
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
	public void afterTheLastAttemptTheReportIsHeldNotDropped()
	{
		Outbox outbox = new Outbox();
		Outbox.Pending first = report("Zulrah", NOW);
		outbox.add(first);

		assertEquals(1, failUntilHeld(outbox, outbox.next()));
		assertTrue(outbox.isEmpty());
		assertEquals(1, outbox.held());

		assertEquals(1, outbox.resume(true));
		assertEquals(0, outbox.held());
		Outbox.Pending again = outbox.next();
		assertSame(first, again);
		assertEquals(0, again.attempts);
		assertNull(outbox.next());
	}

	@Test
	public void resumedReportsGoBehindNewOnes()
	{
		Outbox outbox = new Outbox();
		outbox.add(report("Zulrah", NOW));
		failUntilHeld(outbox, outbox.next());
		outbox.add(report("Vorkath", NOW));

		outbox.resume(true);
		assertEquals("Vorkath", outbox.next().completion.name);
		assertEquals("Zulrah", outbox.next().completion.name);
	}

	@Test
	public void oneReportTheSiteKeepsFailingDoesNotHoldTheOnesBehindIt()
	{
		Outbox outbox = new Outbox();
		Outbox.Pending poison = report("Poison", NOW);
		outbox.add(poison);
		outbox.add(report("Vorkath", NOW));

		assertEquals(1, failUntilHeld(outbox, outbox.next()));
		assertEquals(1, outbox.held());
		assertEquals("Vorkath", outbox.next().completion.name);
		assertNull(outbox.next());
	}

	@Test
	public void afterTwoGiveUpsTheReportNeverTriedGoesFirstOnResume()
	{
		Outbox outbox = new Outbox();
		outbox.add(report("A", NOW));
		outbox.add(report("B", NOW));
		outbox.add(report("C", NOW));
		failUntilHeld(outbox, outbox.next());
		failUntilHeld(outbox, outbox.next());

		assertEquals(3, outbox.resume(true));
		assertEquals("C", outbox.next().completion.name);
		assertEquals("A", outbox.next().completion.name);
		assertEquals("B", outbox.next().completion.name);
	}

	@Test
	public void aReportTheSiteKeepsFailingOnIsOnlyRetriedByHand()
	{
		Outbox outbox = new Outbox();
		outbox.add(report("Poison", NOW));
		for (int round = 0; round < Outbox.MAX_STRIKES; round++)
		{
			assertEquals(1, failUntilHeld(outbox, outbox.next()));
			outbox.answered();
			assertEquals(1, outbox.resume(true));
		}
		failUntilHeld(outbox, outbox.next());

		assertEquals(0, outbox.resume(false));
		assertEquals(1, outbox.held());
		assertEquals(1, outbox.resume(true));
	}

	@Test
	public void anOutageIsNotCountedAgainstTheReports()
	{
		Outbox outbox = new Outbox();
		for (int round = 0; round < Outbox.MAX_STRIKES + 1; round++)
		{
			outbox.add(report("A", NOW));
			outbox.add(report("B", NOW));
			failUntilHeld(outbox, outbox.next());
			failUntilHeld(outbox, outbox.next());
			assertEquals(2, outbox.resume(false));
			outbox.next();
			outbox.next();
		}
	}

	@Test
	public void itKnowsWhetherAnyReportIsStillWaiting()
	{
		Outbox outbox = new Outbox();
		assertFalse(outbox.any());
		outbox.park(report("Zulrah", NOW));
		assertTrue(outbox.any());
		outbox.clear();
		assertFalse(outbox.any());
	}

	@Test
	public void twoReportsFailingWithNoAnswerBetweenMeansTheSiteIsDown()
	{
		Outbox outbox = new Outbox();
		outbox.add(report("A", NOW));
		outbox.add(report("B", NOW));
		outbox.add(report("C", NOW));

		assertEquals(1, failUntilHeld(outbox, outbox.next()));
		assertEquals(2, failUntilHeld(outbox, outbox.next()));
		assertTrue(outbox.isEmpty());
		assertEquals(3, outbox.held());
	}

	@Test
	public void reportsOlderThanTheLimitAreLetGo()
	{
		Outbox outbox = new Outbox();
		outbox.add(report("Old", NOW.minus(Outbox.GIVE_UP).minusSeconds(1)));
		failUntilHeld(outbox, outbox.next());
		outbox.add(report("Queued old", NOW.minus(Outbox.GIVE_UP).minusSeconds(1)));
		outbox.add(report("Fresh", NOW.minus(Outbox.GIVE_UP).plusSeconds(1)));

		assertEquals(2, outbox.expire(NOW).size());
		assertEquals(0, outbox.held());
		assertEquals("Fresh", outbox.next().completion.name);
		assertNull(outbox.next());
	}

	@Test
	public void aReportHeldForDaysIsStillSent()
	{
		Outbox outbox = new Outbox();
		outbox.add(report("Old", NOW.minus(Duration.ofDays(3))));
		failUntilHeld(outbox, outbox.next());

		assertEquals(0, outbox.expire(NOW).size());
		assertEquals(1, outbox.resume(true));
	}

	@Test
	public void aParkedReportIsNotWaitingUntilItIsAdopted()
	{
		Outbox outbox = new Outbox();
		Outbox.Pending mine = report("Mine", NOW);
		Outbox.Pending other = report("Other", NOW);
		outbox.park(mine);
		outbox.park(other);

		assertEquals(0, outbox.held());
		outbox.adopt(pending -> pending == mine);

		assertEquals(1, outbox.held());
		assertEquals(1, outbox.resume(true));
		assertSame(mine, outbox.next());
		assertNull(outbox.next());
	}

	@Test
	public void changingSettingsParksEverythingAndKeepsItForTheLimit()
	{
		Outbox outbox = new Outbox();
		outbox.add(report("Queued", NOW));
		outbox.add(report("Held", NOW));
		failUntilHeld(outbox, outbox.next());
		outbox.park(report("Old", NOW.minus(Outbox.GIVE_UP).minusSeconds(1)));

		outbox.parkAll();

		assertEquals(0, outbox.held());
		assertTrue(outbox.isEmpty());
		assertEquals(1, outbox.expire(NOW).size());
		outbox.adopt(pending -> true);
		assertEquals(2, outbox.held());
	}

	@Test
	public void reportsKeptByARejectedCodeOrSwitchedOffSiteAreSentAfterwards()
	{
		Outbox outbox = new Outbox();
		Outbox.Pending sending = report("Sending", NOW);
		outbox.add(sending);
		outbox.add(report("Queued", NOW));
		assertSame(sending, outbox.next());

		outbox.park(sending);
		outbox.parkAll();
		assertEquals(0, outbox.expire(NOW).size());
		assertEquals(0, outbox.held());
		assertTrue(outbox.isEmpty());

		outbox.adopt(pending -> true);
		assertEquals(2, outbox.resume(true));
	}

	@Test
	public void clearReturnsWhatWasWaiting()
	{
		Outbox outbox = new Outbox();
		outbox.add(report("Zulrah", NOW));
		failUntilHeld(outbox, outbox.next());
		outbox.add(report("Vorkath", NOW));

		assertEquals(2, outbox.clear().size());
		assertEquals(0, outbox.held());
		assertNull(outbox.next());
	}
}
