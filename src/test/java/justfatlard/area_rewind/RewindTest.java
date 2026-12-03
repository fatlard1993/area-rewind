package justfatlard.area_rewind;

import justfatlard.area_rewind.region.RegionFile;
import justfatlard.area_rewind.region.Transaction;
import net.minecraft.nbt.ByteArrayTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RewindTest {
	private static final String WORLD = "minecraft:overworld";

	@TempDir
	Path root;

	/** Chunks 0..1 by 0..1: a village of one villager whose bed is outside, east, in chunk 3, 0. */
	private final Area area = new Area("village", WORLD, 0, 0, 1, 1, "test", 0);

	private static int maxTickets(String type) {
		return type.equals("minecraft:meeting") ? 32 : type.startsWith("minecraft:") ? 1 : -1;
	}

	@Test
	void resetRemovesTheAreaAndShrinksItsRegion() throws IOException {
		Path live = root.resolve("live");
		for (int x = 0; x < 4; x++) for (int z = 0; z < 4; z++) put(live, "region", x, z, terrain("live", x, z));
		long before = Files.size(live.resolve("region/r.0.0.mca"));

		Rewind.Result result = Rewind.apply(area, live, null, RewindTest::maxTickets, root.resolve("staging"));

		assertEquals(4, result.chunks());
		for (int x = 0; x < 4; x++) {
			for (int z = 0; z < 4; z++) assertEquals(!area.contains(x, z), read(live, "region", x, z) != null, "chunk " + x + ", " + z);
		}
		assertEquals("live 3 3", read(live, "region", 3, 3).getStringOr("terrain", ""));
		assertTrue(Files.size(live.resolve("region/r.0.0.mca")) < before, "the region file shrinks");
		assertFalse(Files.exists(root.resolve("staging/write")), "nothing staged is left behind");
	}

	@Test
	void resetRemovesAWholeRegionFileWhenNothingIsLeft() throws IOException {
		Path live = root.resolve("live");
		put(live, "region", 0, 0, terrain("live", 0, 0));
		Rewind.apply(area, live, null, RewindTest::maxTickets, root.resolve("staging"));
		assertFalse(Files.exists(live.resolve("region/r.0.0.mca")));
	}

	@Test
	void resetFreesWhatVillagersInTheAreaHeldOutsideIt() throws IOException {
		Path live = root.resolve("live");
		put(live, "region", 0, 0, terrain("live", 0, 0));
		// The villager in the area sleeps in a bed outside it, at 50, 64, 5 in chunk 3, 0
		put(live, "entities", 0, 0, entities(0, 0, villager(home(50, 64, 5), job(5, 64, 5))));
		put(live, "poi", 3, 0, poi(record("minecraft:home", 50, 64, 5, 0)));
		put(live, "poi", 0, 0, poi(record("minecraft:mason", 5, 64, 5, 0)));

		Rewind.Result result = Rewind.apply(area, live, null, RewindTest::maxTickets, root.resolve("staging"));

		assertNull(read(live, "entities", 0, 0));
		assertNull(read(live, "poi", 0, 0));
		assertEquals(1, ticketsAt(live, 50, 64, 5), "the bed outside is free again");
		assertEquals(1, result.villagersGone());
		assertEquals(1, result.released());
	}

	@Test
	void resetMakesVillagersNearbyForgetPlacesInTheArea() throws IOException {
		Path live = root.resolve("live");
		// A villager just outside, in chunk 4, 0, works at a table inside, at 20, 64, 20 in chunk 1, 1
		put(live, "entities", 4, 0, entities(4, 0, villager(home(70, 64, 5), job(20, 64, 20))));
		put(live, "poi", 1, 1, poi(record("minecraft:mason", 20, 64, 20, 0)));
		put(live, "poi", 4, 0, poi(record("minecraft:home", 70, 64, 5, 0)));

		Rewind.Result result = Rewind.apply(area, live, null, RewindTest::maxTickets, root.resolve("staging"));

		CompoundTag memories = firstEntity(read(live, "entities", 4, 0)).getCompoundOrEmpty("Brain").getCompoundOrEmpty("memories");
		assertFalse(memories.contains("minecraft:job_site"), "the table is gone, so it is forgotten");
		assertTrue(memories.contains("minecraft:home"), "the bed outside is untouched");
		assertEquals(0, ticketsAt(live, 70, 64, 5), "and still taken");
		assertEquals(1, result.forgotten());
	}

	@Test
	void restoreBringsBackTheAreaAndSettlesWhoHoldsWhat() throws IOException {
		Path live = root.resolve("live"), copy = root.resolve("copy");
		for (int x = 0; x < 3; x++) for (int z = 0; z < 3; z++) {
			put(live, "region", x, z, terrain("live", x, z));
			put(copy, "region", x, z, terrain("copy", x, z));
		}
		// In the copy, the area held a villager with a bed outside (now taken by someone else in the
		// live world) and a table inside, and a bell inside that a villager nearby rang
		put(copy, "entities", 0, 0, entities(0, 0, villager(home(50, 64, 5), job(5, 64, 5))));
		put(copy, "poi", 0, 0, poi(record("minecraft:mason", 5, 64, 5, 0), record("minecraft:meeting", 6, 64, 6, 20)));
		put(live, "poi", 3, 0, poi(record("minecraft:home", 50, 64, 5, 0)));
		// Live: a villager just outside rings that bell, and one in the area now will be gone
		put(live, "entities", 4, 0, entities(4, 0, villager(meeting(6, 64, 6))));
		put(live, "entities", 1, 0, entities(1, 0, villager(home(80, 64, 5))));
		put(live, "poi", 5, 0, poi(record("minecraft:home", 80, 64, 5, 0)));

		Rewind.Result result = Rewind.apply(area, live, copy, RewindTest::maxTickets, root.resolve("staging"));

		for (int x = 0; x < 3; x++) {
			for (int z = 0; z < 3; z++) {
				assertEquals((area.contains(x, z) ? "copy " : "live ") + x + " " + z, read(live, "region", x, z).getStringOr("terrain", ""));
			}
		}
		assertNull(read(live, "entities", 1, 0), "the copy had no entities there");
		assertEquals(1, ticketsAt(live, 80, 64, 5), "the bed of the villager taken away is free");

		CompoundTag back = firstEntity(read(live, "entities", 0, 0)).getCompoundOrEmpty("Brain").getCompoundOrEmpty("memories");
		assertFalse(back.contains("minecraft:home"), "its bed outside is taken now, so it is forgotten");
		assertTrue(back.contains("minecraft:job_site"), "its table came back with it");
		assertEquals(0, ticketsAt(live, 5, 64, 5), "and the table is taken by it");
		assertEquals(31, ticketsAt(live, 6, 64, 6), "the bell counts the villager nearby, not the copy's twelve");
		assertEquals(0, ticketsAt(live, 50, 64, 5), "the bed outside stays with whoever has it now");
		assertEquals(2, result.kept());
		assertEquals(1, result.forgotten());
	}

	@Test
	void restoreOfAChunkTheCopyNeverHadRemovesIt() throws IOException {
		Path live = root.resolve("live"), copy = root.resolve("copy");
		put(live, "region", 1, 1, terrain("live", 1, 1));
		put(copy, "region", 0, 0, terrain("copy", 0, 0));
		Rewind.apply(area, live, copy, RewindTest::maxTickets, root.resolve("staging"));
		assertNull(read(live, "region", 1, 1));
		assertEquals("copy 0 0", read(live, "region", 0, 0).getStringOr("terrain", ""));
	}

	@Test
	void oversizedChunksKeepTheirOwnFiles() throws IOException {
		Path live = root.resolve("live"), copy = root.resolve("copy");
		byte[] noise = new byte[1_500_000];
		new Random(1).nextBytes(noise);
		CompoundTag huge = terrain("copy", 0, 0);
		huge.put("noise", new ByteArrayTag(noise));
		put(copy, "region", 0, 0, huge);
		assertTrue(Files.exists(copy.resolve("region/c.0.0.mcc")), "written beside the region, as the game does");
		put(live, "region", 1, 0, huge);
		put(live, "region", 5, 5, terrain("live", 5, 5));

		Rewind.apply(area, live, copy, RewindTest::maxTickets, root.resolve("staging"));

		assertArrayEquals(noise, read(live, "region", 0, 0).getByteArray("noise").orElseThrow());
		assertFalse(Files.exists(live.resolve("region/c.1.0.mcc")), "the removed chunk's file goes with it");
		assertEquals("live 5 5", read(live, "region", 5, 5).getStringOr("terrain", ""));
	}

	@Test
	void aFailedJobLeavesTheWorldAsItWas() throws IOException {
		Path live = root.resolve("live"), copy = root.resolve("copy");
		put(live, "region", 0, 0, terrain("live", 0, 0));
		Files.createDirectories(copy.resolve("region"));
		// A broken region file in the copy: a header pointing past the end of the file
		byte[] broken = new byte[8192];
		broken[0] = 0; broken[1] = 0; broken[2] = 9; broken[3] = 1;
		Files.write(copy.resolve("region/r.0.0.mca"), broken);
		byte[] before = Files.readAllBytes(live.resolve("region/r.0.0.mca"));

		try {
			Rewind.apply(area, live, copy, RewindTest::maxTickets, root.resolve("staging"));
		} catch (IOException expected) {
			assertArrayEquals(before, Files.readAllBytes(live.resolve("region/r.0.0.mca")));
			return;
		}
		throw new AssertionError("a broken copy should fail the job");
	}

	private static void put(Path dimension, String folder, int x, int z, CompoundTag tag) throws IOException {
		Transaction transaction = new Transaction(dimension.resolveSibling(dimension.getFileName() + "-staging"));
		transaction.region(dimension.resolve(folder), x, z).write(x, z, tag);
		transaction.commit();
		transaction.cleanUp();
	}

	private static CompoundTag read(Path dimension, String folder, int x, int z) throws IOException {
		try (RegionFile region = RegionFile.open(dimension.resolve(folder), Math.floorDiv(x, 32), Math.floorDiv(z, 32))) {
			return region.read(x, z);
		}
	}

	private static int ticketsAt(Path dimension, int x, int y, int z) throws IOException {
		CompoundTag chunk = read(dimension, "poi", Math.floorDiv(x, 16), Math.floorDiv(z, 16));
		assertNotNull(chunk, "points of interest at " + x + ", " + y + ", " + z);
		int[] found = {-1};
		Rewind.forEachRecord(chunk, record -> {
			if (java.util.Arrays.equals(record.getIntArray("pos").orElseThrow(), new int[] {x, y, z})) found[0] = record.getIntOr("free_tickets", 0);
		});
		return found[0];
	}

	private static CompoundTag terrain(String world, int x, int z) {
		CompoundTag tag = new CompoundTag();
		tag.putString("terrain", world + " " + x + " " + z);
		return tag;
	}

	private static CompoundTag entities(int x, int z, CompoundTag... entities) {
		CompoundTag chunk = new CompoundTag();
		chunk.put("Position", new IntArrayTag(new int[] {x, z}));
		ListTag list = new ListTag();
		for (CompoundTag entity : entities) list.add(entity);
		chunk.put("Entities", list);
		return chunk;
	}

	private static CompoundTag firstEntity(CompoundTag chunk) {
		return (CompoundTag) chunk.getListOrEmpty("Entities").get(0);
	}

	private static CompoundTag villager(CompoundTag... memories) {
		CompoundTag all = new CompoundTag();
		for (CompoundTag memory : memories) all.merge(memory);
		CompoundTag brain = new CompoundTag();
		brain.put("memories", all);
		CompoundTag villager = new CompoundTag();
		villager.putString("id", "minecraft:villager");
		villager.put("Brain", brain);
		return villager;
	}

	private static CompoundTag home(int x, int y, int z) {
		return memory("minecraft:home", x, y, z);
	}

	private static CompoundTag job(int x, int y, int z) {
		return memory("minecraft:job_site", x, y, z);
	}

	private static CompoundTag meeting(int x, int y, int z) {
		return memory("minecraft:meeting_point", x, y, z);
	}

	private static CompoundTag memory(String key, int x, int y, int z) {
		CompoundTag value = new CompoundTag();
		value.put("pos", new IntArrayTag(new int[] {x, y, z}));
		value.putString("dimension", WORLD);
		CompoundTag wrapped = new CompoundTag();
		wrapped.put("value", value);
		CompoundTag memory = new CompoundTag();
		memory.put(key, wrapped);
		return memory;
	}

	private static CompoundTag record(String type, int x, int y, int z, int free) {
		CompoundTag record = new CompoundTag();
		record.putString("type", type);
		record.put("pos", new IntArrayTag(new int[] {x, y, z}));
		// The game leaves the field out when it is 0, as it is for a taken bed
		if (free != 0) record.putInt("free_tickets", free);
		return record;
	}

	/** Points of interest in one chunk, each in the section its height puts it in. */
	private static CompoundTag poi(CompoundTag... records) {
		CompoundTag sections = new CompoundTag();
		for (CompoundTag record : records) {
			String y = Integer.toString(Math.floorDiv(record.getIntArray("pos").orElseThrow()[1], 16));
			CompoundTag section = sections.getCompound(y).orElseGet(CompoundTag::new);
			ListTag list = section.getList("Records").orElseGet(ListTag::new);
			list.add(record);
			section.put("Records", list);
			section.putBoolean("Valid", true);
			sections.put(y, section);
		}
		CompoundTag chunk = new CompoundTag();
		chunk.put("Sections", sections);
		return chunk;
	}
}
