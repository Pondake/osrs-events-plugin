package com.osrsevents;

import com.google.gson.Gson;
import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.util.Filepath;

/**
 * One small file per unsent report, so closing RuneLite during an outage does
 * not lose it. A file is made when the report is queued and deleted when it is
 * finished. It records the server, and is only loaded for that server. Disk work runs in order on a thread of its own, and a
 * file that cannot be written or read is skipped.
 */
@Slf4j
class OutboxStore
{
	private static final String SUFFIX = ".json";
	private static final String PARTIAL = ".tmp";
	private static final long MAX_FILE_BYTES = 64 * 1024;
	private static final Pattern ID = Pattern.compile("[A-Za-z0-9-]{1,64}");

	static final class Stored
	{
		String server;
		ApiModels.Completion completion;
	}

	/** Null when there is no folder: every call then does nothing. */
	private final Filepath directory;
	private final Gson gson;
	private final ExecutorService executor = Executors.newSingleThreadExecutor(task ->
	{
		Thread thread = new Thread(task, "osrs-events-outbox");
		thread.setDaemon(true);
		return thread;
	});

	OutboxStore(Filepath directory, Gson gson)
	{
		this.directory = directory;
		this.gson = gson;
	}

	void save(Outbox.Pending pending)
	{
		submit(() -> saveNow(pending));
	}

	void delete(Outbox.Pending pending)
	{
		submit(() -> deleteNow(pending));
	}

	void load(String server, Consumer<List<Outbox.Pending>> done)
	{
		submit(() -> done.accept(loadNow(server, Instant.now())));
	}

	/** Lets the work already asked for finish, briefly. */
	void close()
	{
		executor.shutdown();
		try
		{
			executor.awaitTermination(2, TimeUnit.SECONDS);
		}
		catch (InterruptedException e)
		{
			Thread.currentThread().interrupt();
		}
	}

	private void submit(Runnable task)
	{
		if (directory == null)
		{
			return;
		}

		try
		{
			executor.execute(() ->
			{
				try
				{
					task.run();
				}
				catch (RuntimeException e)
				{
					log.debug("osrs-events outbox file work failed", e);
				}
			});
		}
		catch (RejectedExecutionException e)
		{
			log.debug("osrs-events outbox is closed");
		}
	}

	/** The file name for a report, or null when its id is not one we would have made. */
	private String name(Outbox.Pending pending)
	{
		String id = pending.completion.clientEventId;
		return directory != null && id != null && ID.matcher(id).matches() ? id + SUFFIX : null;
	}

	void saveNow(Outbox.Pending pending)
	{
		String name = name(pending);
		if (name == null)
		{
			return;
		}

		Stored stored = new Stored();
		stored.server = pending.server;
		stored.completion = pending.completion;

		try
		{
			directory.createDirectories();
			// Moved into place, so a crash mid-write never leaves half a report under its real name.
			Filepath partial = directory.joinSegment(name + PARTIAL);
			partial.write(gson.toJson(stored), StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
			partial.moveTo(directory.joinSegment(name), StandardCopyOption.REPLACE_EXISTING);
		}
		catch (IOException | RuntimeException e)
		{
			log.debug("osrs-events could not save a report", e);
		}
	}

	void deleteNow(Outbox.Pending pending)
	{
		String name = name(pending);
		if (name == null)
		{
			return;
		}

		try
		{
			directory.joinSegment(name).deleteIfExists();
		}
		catch (IOException | RuntimeException e)
		{
			log.debug("osrs-events could not delete a saved report", e);
		}
	}

	/** Saved reports for this server, oldest first. Files for any other server are deleted once they are older than GIVE_UP. */
	List<Outbox.Pending> loadNow(String server, Instant now)
	{
		List<Outbox.Pending> found = new ArrayList<>();
		if (directory == null || !directory.isDirectory())
		{
			return found;
		}

		List<Filepath> files = new ArrayList<>();
		try (Stream<Filepath> walk = directory.walk(1))
		{
			walk.filter(Filepath::isFile).forEach(files::add);
		}
		catch (IOException | RuntimeException e)
		{
			log.debug("osrs-events could not list saved reports", e);
			return found;
		}

		for (Filepath file : files)
		{
			String fileName = file.getFileName();
			if (fileName.endsWith(PARTIAL))
			{
				// Left by a crash between writing and moving into place.
				try
				{
					file.deleteIfExists();
				}
				catch (IOException | RuntimeException e)
				{
					log.debug("osrs-events could not delete a partial file", e);
				}
				continue;
			}

			Stored stored = fileName.endsWith(SUFFIX) && small(file) ? read(file) : null;
			if (stored == null || stored.completion == null || !file.getFileName().equals(stored.completion.clientEventId + SUFFIX))
			{
				continue;
			}

			Outbox.Pending pending = new Outbox.Pending(stored.completion, stored.server);
			if (server.equals(stored.server))
			{
				found.add(pending);
			}
			else if (pending.occurredAt().isBefore(now.minus(Outbox.GIVE_UP)))
			{
				deleteNow(pending);
			}
		}

		found.sort(Comparator.comparing(Outbox.Pending::occurredAt));
		return found;
	}

	/** A report is a few hundred bytes; anything much bigger is not one of ours. */
	private static boolean small(Filepath file)
	{
		try
		{
			return file.size() <= MAX_FILE_BYTES;
		}
		catch (IOException | RuntimeException e)
		{
			return false;
		}
	}

	private Stored read(Filepath file)
	{
		try (BufferedReader reader = file.openBufferedReader())
		{
			return gson.fromJson(reader, Stored.class);
		}
		catch (IOException | RuntimeException e)
		{
			log.debug("osrs-events could not read a saved report", e);
			return null;
		}
	}
}
