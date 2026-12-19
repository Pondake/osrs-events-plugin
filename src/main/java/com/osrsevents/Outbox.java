package com.osrsevents;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * Reports on their way to the site. A report that keeps failing is held
 * rather than dropped: the site is unreachable for minutes during a deploy,
 * and a dropped kill is a square the player believes was claimed. Past
 * GIVE_UP the report is let go, so the player claims it by hand while the
 * kill is still fresh.
 */
class Outbox
{
	/** Ten-tick retries: about three minutes before the player is told. */
	static final int MAX_ATTEMPTS = 30;
	static final Duration GIVE_UP = Duration.ofMinutes(30);

	static final class Pending
	{
		final ApiModels.Completion completion;
		final Instant occurredAt;
		int attempts;

		Pending(ApiModels.Completion completion, Instant occurredAt)
		{
			this.completion = completion;
			this.occurredAt = occurredAt;
		}
	}

	private final ConcurrentLinkedDeque<Pending> queue = new ConcurrentLinkedDeque<>();
	private final ConcurrentLinkedDeque<Pending> held = new ConcurrentLinkedDeque<>();

	void add(Pending pending)
	{
		queue.add(pending);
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

	/**
	 * A send failed without a verdict. Back to the front while attempts are
	 * left; after that the whole queue is held, since the reports behind it
	 * would only fail the same way.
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
		for (Pending waiting; (waiting = queue.poll()) != null; )
		{
			held.add(waiting);
		}
		return held.size() - before;
	}

	/** @return how many held reports go back into the queue */
	int resume()
	{
		int count = 0;
		for (Pending pending; (pending = held.pollLast()) != null; count++)
		{
			pending.attempts = 0;
			queue.addFirst(pending);
		}
		return count;
	}

	/** Takes out, queued or held, every report older than GIVE_UP. */
	List<Pending> expire(Instant now)
	{
		List<Pending> expired = new ArrayList<>();
		Instant cutoff = now.minus(GIVE_UP);
		for (ConcurrentLinkedDeque<Pending> list : List.of(queue, held))
		{
			for (Iterator<Pending> it = list.iterator(); it.hasNext(); )
			{
				Pending pending = it.next();
				if (pending.occurredAt.isBefore(cutoff) && list.removeFirstOccurrence(pending))
				{
					expired.add(pending);
				}
			}
		}
		return expired;
	}

	void clear()
	{
		queue.clear();
		held.clear();
	}
}
