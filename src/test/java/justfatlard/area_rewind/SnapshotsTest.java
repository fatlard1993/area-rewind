package justfatlard.area_rewind;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SnapshotsTest {
	@TempDir
	Path root;

	private final Area area = new Area("a", "minecraft:the_nether", 0, 0, 1, 1, "test", 0);

	@Test
	void aCopyWithNothingSavedInTheDimensionFailsInsteadOfResetting() throws IOException {
		Path live = root.resolve("world"), copy = root.resolve("copy");
		Files.createDirectories(copy.resolve("dimensions/minecraft/overworld/region"));
		Snapshots snapshots = new Snapshots(new Settings(), live);
		Snapshots.Snapshot snapshot = folder(copy);
		IOException thrown = assertThrows(IOException.class,
			() -> snapshots.prepare(snapshot, live.resolve("dimensions/minecraft/the_nether"), area, root.resolve("scratch")));
		assertEquals(true, thrown.getMessage().contains("nothing saved in minecraft:the_nether"));
	}

	@Test
	void anOldCopyIsReadWhereItsVersionSavedTheDimension() throws IOException {
		Path live = root.resolve("world"), copy = root.resolve("copy");
		Files.createDirectories(copy.resolve("DIM-1/region"));
		Snapshots snapshots = new Snapshots(new Settings(), live);
		assertEquals(copy.resolve("DIM-1"), snapshots.prepare(folder(copy), live.resolve("dimensions/minecraft/the_nether"), area, root.resolve("scratch")));
	}

	@Test
	void theNewestCopyAtOrBeforeTheTimeIsTaken() {
		Snapshots.Snapshot early = new Snapshots.Snapshot(Snapshots.RESTIC, "early", null, 1000), late = new Snapshots.Snapshot(Snapshots.RESTIC, "late", null, 2000);
		assertEquals("early", Snapshots.pick(List.of(early, late), Instant.ofEpochMilli(1999)).id);
		assertEquals("late", Snapshots.pick(List.of(early, late), Instant.ofEpochMilli(2000)).id);
		assertNull(Snapshots.pick(List.of(early, late), Instant.ofEpochMilli(999)));
	}

	private static Snapshots.Snapshot folder(Path copy) {
		return new Snapshots.Snapshot(Snapshots.FOLDER, copy.toString(), null, 0);
	}
}
