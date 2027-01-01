package com.osrsevents;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import com.google.gson.Gson;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.util.List;
import net.runelite.client.util.Filepath;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class OutboxStoreTest
{
	private static final String SERVER = "https://osrs-events.com/";
	private static final Instant NOW = Instant.parse("2026-12-30T12:00:00Z");

	@Rule
	public TemporaryFolder folder = new TemporaryFolder();

	private File dir;
	private OutboxStore store;

	@Before
	public void open() throws IOException
	{
		dir = folder.newFolder("plugin-data");
		store = new OutboxStore(Filepath.Unchecked.getRooted(dir.toPath()), new Gson());
	}

	private static Outbox.Pending report(String id, String at)
	{
		ApiModels.Context context = new ApiModels.Context();
		context.source = "Zulrah";
		context.killCount = 12;
		return new Outbox.Pending(new ApiModels.Completion(id, "npc_kill", "Zulrah", 1, "Sample", at, context), SERVER);
	}

	@Test
	public void aSavedReportComesBackUnchanged()
	{
		store.saveNow(report("a-1", "2026-12-18T20:00:00Z"));

		List<Outbox.Pending> loaded = store.loadNow(SERVER, NOW);

		assertEquals(1, loaded.size());
		ApiModels.Completion completion = loaded.get(0).completion;
		assertEquals("a-1", completion.clientEventId);
		assertEquals("2026-12-18T20:00:00Z", completion.occurredAt);
		assertEquals(SERVER, loaded.get(0).server);
		assertEquals("Sample", completion.rsn);
		assertEquals("Zulrah", completion.name);
		assertEquals(Integer.valueOf(12), completion.context.killCount);
	}

	@Test
	public void reportsComeBackOldestFirst()
	{
		store.saveNow(report("b", "2026-12-18T20:05:00Z"));
		store.saveNow(report("a", "2026-12-18T20:00:00Z"));

		List<Outbox.Pending> loaded = store.loadNow(SERVER, NOW);

		assertEquals("a", loaded.get(0).completion.clientEventId);
		assertEquals("b", loaded.get(1).completion.clientEventId);
	}

	@Test
	public void aFinishedReportIsDeleted()
	{
		Outbox.Pending pending = report("a-1", "2026-12-18T20:00:00Z");
		store.saveNow(pending);
		store.deleteNow(pending);

		assertTrue(store.loadNow(SERVER, NOW).isEmpty());
		assertEquals(0, dir.list().length);
		store.deleteNow(pending);
	}

	@Test
	public void aReportIsNeverLoadedForAnotherServer()
	{
		store.saveNow(report("a-1", NOW.minusSeconds(60).toString()));

		assertTrue(store.loadNow("https://example.com/", NOW).isEmpty());
		assertEquals(1, store.loadNow(SERVER, NOW).size());
	}

	@Test
	public void unreadableFilesAreSkipped() throws IOException
	{
		store.saveNow(report("a-1", "2026-12-18T20:00:00Z"));
		Files.write(new File(dir, "broken.json").toPath(), "{ not json".getBytes(StandardCharsets.UTF_8));
		Files.write(new File(dir, "empty.json").toPath(), new byte[0]);
		Files.write(new File(dir, "other.json").toPath(), "{\"version\":1}".getBytes(StandardCharsets.UTF_8));
		Files.write(new File(dir, "half.tmp").toPath(), "{".getBytes(StandardCharsets.UTF_8));

		List<Outbox.Pending> loaded = store.loadNow(SERVER, NOW);

		assertEquals(1, loaded.size());
		assertEquals("a-1", loaded.get(0).completion.clientEventId);
	}

	@Test
	public void leftoverPartialFilesAreDeletedAndHugeFilesSkipped() throws IOException
	{
		store.saveNow(report("a-1", NOW.minusSeconds(60).toString()));
		Files.write(new File(dir, "b-2.json.tmp").toPath(), "{".getBytes(StandardCharsets.UTF_8));
		byte[] huge = new byte[100 * 1024];
		java.util.Arrays.fill(huge, (byte) ' ');
		Files.write(new File(dir, "huge.json").toPath(), huge);

		assertEquals(1, store.loadNow(SERVER, NOW).size());
		assertFalse(new File(dir, "b-2.json.tmp").exists());
		assertTrue(new File(dir, "huge.json").exists());
	}

	@Test
	public void aFileNamedForAnotherReportIsNotTrusted() throws IOException
	{
		store.saveNow(report("a-1", "2026-12-18T20:00:00Z"));
		Files.move(new File(dir, "a-1.json").toPath(), new File(dir, "renamed.json").toPath());

		assertTrue(store.loadNow(SERVER, NOW).isEmpty());
	}

	@Test
	public void oldFilesForAnotherServerOrCodeAreDeletedButCurrentOnesAreKept()
	{
		String old = NOW.minus(Outbox.GIVE_UP).minusSeconds(1).toString();
		String fresh = NOW.minus(Outbox.GIVE_UP).plusSeconds(1).toString();
		store.saveNow(report("current-old", old));
		store.saveNow(new Outbox.Pending(report("other-old", old).completion, "https://example.com/"));
		store.saveNow(new Outbox.Pending(report("other-fresh", fresh).completion, "https://example.com/"));

		assertEquals(1, store.loadNow(SERVER, NOW).size());
		assertEquals(2, dir.list().length);
		assertTrue(new File(dir, "current-old.json").exists());
		assertTrue(new File(dir, "other-fresh.json").exists());
	}

	@Test
	public void withoutAFolderNothingHappens()
	{
		OutboxStore none = new OutboxStore(null, new Gson());
		none.saveNow(report("a-1", "2026-12-18T20:00:00Z"));
		none.save(report("a-2", "2026-12-18T20:00:00Z"));
		none.deleteNow(report("a-1", "2026-12-18T20:00:00Z"));

		assertTrue(none.loadNow(SERVER, NOW).isEmpty());
		assertNotNull(none);
		none.close();
	}

	@Test
	public void saveAndDeleteRunInOrderOffTheCallingThread()
	{
		Outbox.Pending pending = report("a-1", "2026-12-18T20:00:00Z");
		store.save(pending);
		store.delete(pending);
		store.save(report("a-2", Instant.now().toString()));
		store.close();

		assertEquals(1, store.loadNow(SERVER, NOW).size());
		assertEquals("a-2", store.loadNow(SERVER, NOW).get(0).completion.clientEventId);
	}
}
