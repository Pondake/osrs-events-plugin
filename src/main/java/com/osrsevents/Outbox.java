package com.osrsevents;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.function.Predicate;

/**
 * Reports on their way to the site. A report that keeps failing is held
 * rather than dropped: the site is unreachable for minutes during a deploy,
 * and a dropped kill is a square the player believes was claimed. A held
 * report is kept across restarts by OutboxStore, and let go after GIVE_UP so
 * really old ones are cleaned up.
 */
class Outbox
{
	/** Ten-tick retries: about three minutes before the player is told. */
	static final int MAX_ATTEMPTS = 30;
	static final Duration GIVE_UP = Duration.ofDays(7);
	/** Times the site kept failing on one report while answering others: after that it is only retried by hand. */
	static final int MAX_STRIKES = 3;

	static final class Pending
	{
		final ApiModels.Completion completion;
		/** The server it was queued for: it is only ever sent there. */
		final String server;
		int attempts;
		int strikes;

		/** When it happened, which is what its age counts from; EPOCH when unreadable. */
		Instant occurredAt()
		{
			try
			{
				return Instant.parse(completion.occurredAt);
			}
			catch (RuntimeException e)
			{
				return Instant.EPOCH;
			}
		}

		Pending(ApiModels.Completion completion, String server)
		{
			this.completion = completion;
			this.server = server;
		}
	}

	private final ConcurrentLinkedDeque<Pending> queue = new ConcurrentLinkedDeque<>();
	private final ConcurrentLinkedDeque<Pending> held = new ConcurrentLinkedDeque<>();
	private volatile int giveUps;
	private Pending lastGaveUp;
	/** Not sent and not counted as waiting until the site says which characters the account has. */
	private final ConcurrentLinkedDeque<Pending> parked = new ConcurrentLinkedDeque<>();

	void add(Pending pending)
	{
		queue.add(pending);
	}

	/** A report loaded from disk, or one sent for settings that have changed since. */
	void park(Pending pending)
	{
		parked.add(pending);
	}

	/** Settings changed: everything waits until the next answer says whose it is. */
	void parkAll()
	{
		for (Pending pending; (pending = queue.poll()) != null; )
		{
			parked.add(pending);
		}
		for (Pending pending; (pending = held.poll()) != null; )
		{
			parked.add(pending);
		}
	}

	/** Parked reports that belong to the account now go to held; the others stay parked. */
	void adopt(Predicate<Pending> belongs)
	{
		for (Pending pending : parked)
		{
			if (belongs.test(pending) && parked.remove(pending))
			{
				held.add(pending);
			}
		}
	}

	Pending next()
	{
		return queue.poll();
	}

	boolean isEmpty()
	{
		return queue.isEmpty();
	}

	int held()
	{
		return held.size();
	}

	/** The site gave a verdict on a report, so it is reachable: one report failing is then not the site being down. */
	void answered()
	{
		giveUps = 0;
		lastGaveUp = null;
	}

	/** Whether any report is still waiting, queued, held or set aside. */
	boolean any()
	{
		return !queue.isEmpty() || !held.isEmpty() || !parked.isEmpty();
	}

	/**
	 * A send failed without a verdict. Back to the front while attempts are
	 * left. After that the report is held alone, so one the site keeps
	 * failing on does not stop the ones behind it. When a second report gives
	 * up with no answer in between, the site is down and the whole queue is
	 * held.
	 *
	 * @return how many reports became held, 0 when it goes round again
	 */
	int failed(Pending pending)
	{
		if (++pending.attempts < MAX_ATTEMPTS)
		{
			queue.addFirst(pending);
			return 0;
		}

		int before = held.size();
		held.add(pending);
		if (++giveUps < 2)
		{
			pending.strikes++;
			lastGaveUp = pending;
			return 1;
		}

		// A second one gave up with no answer in between: the site is down, so the first was not the report's fault.
		if (lastGaveUp != null)
		{
			lastGaveUp.strikes = Math.max(0, lastGaveUp.strikes - 1);
		}

		for (Pending waiting; (waiting = queue.poll()) != null; )
		{
			held.add(waiting);
		}
		return held.size() - before;
	}

	/**
	 * @param all false for the automatic retry, which leaves alone a report the site keeps failing on
	 * @return how many held reports go back into the queue, behind the ones already there; those that never had a try go before those that gave up
	 */
	int resume(boolean all)
	{
		giveUps = 0;
		lastGaveUp = null;
		List<Pending> untried = new ArrayList<>();
		List<Pending> gaveUp = new ArrayList<>();
		List<Pending> left = new ArrayList<>();
		for (Pending pending; (pending = held.pollFirst()) != null; )
		{
			(!all && pending.strikes >= MAX_STRIKES ? left : pending.attempts < MAX_ATTEMPTS ? untried : gaveUp).add(pending);
		}
		held.addAll(left);

		untried.addAll(gaveUp);
		for (Pending pending : untried)
		{
			pending.attempts = 0;
			queue.addLast(pending);
		}
		return untried.size();
	}

	/** Takes out, queued, held or parked, every report older than GIVE_UP. */
	List<Pending> expire(Instant now)
	{
		List<Pending> expired = new ArrayList<>();
		Instant cutoff = now.minus(GIVE_UP);
		for (ConcurrentLinkedDeque<Pending> list : List.of(queue, held, parked))
		{
			for (Iterator<Pending> it = list.iterator(); it.hasNext(); )
			{
				Pending pending = it.next();
				if (pending.occurredAt().isBefore(cutoff) && list.removeFirstOccurrence(pending))
				{
					expired.add(pending);
				}
			}
		}
		return expired;
	}

	List<Pending> clear()
	{
		List<Pending> cleared = new ArrayList<>(queue);
		cleared.addAll(held);
		cleared.addAll(parked);
		queue.clear();
		held.clear();
		parked.clear();
		return cleared;
	}
}
