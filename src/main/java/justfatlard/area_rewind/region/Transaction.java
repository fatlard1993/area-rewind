package justfatlard.area_rewind.region;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Region files opened for one job, changed in memory and then put on disk together. Every new file is
 * written out in full before the first one replaces anything, so a job that fails while working
 * changes nothing, and each file is swapped in by a rename, so none is ever seen half written.
 */
public final class Transaction implements AutoCloseable {
	private final Path staging;
	private final Map<String, RegionFile> open = new LinkedHashMap<>();

	/** {@code staging} must be on the same disk as the world, so moving a file in is a rename. */
	public Transaction(Path staging) {
		this.staging = staging;
	}

	/** The region file holding a chunk, in a folder of region files. */
	public RegionFile region(Path folder, int chunkX, int chunkZ) throws IOException {
		int regionX = Math.floorDiv(chunkX, 32), regionZ = Math.floorDiv(chunkZ, 32);
		String key = folder.toAbsolutePath().normalize() + "|" + regionX + "|" + regionZ;
		RegionFile region = open.get(key);
		if (region == null) {
			region = RegionFile.open(folder, regionX, regionZ);
			open.put(key, region);
		}
		return region;
	}

	/** Writes every changed region; returns how many region files were rewritten or removed. */
	public int commit() throws IOException {
		List<RegionFile.Plan> plans = new ArrayList<>();
		for (RegionFile region : open.values()) if (region.changed()) plans.add(region.plan(staging));
		// Oversized chunks first, so a region file never points at one that is not there yet
		int count = 0;
		for (RegionFile.Plan plan : plans) {
			for (Map.Entry<Path, byte[]> external : plan.externalWrites().entrySet()) {
				Path staged = staging.resolve("external." + count++ + ".mcc");
				Files.createDirectories(staging);
				Files.write(staged, external.getValue());
				Files.createDirectories(external.getKey().getParent());
				Files.move(staged, external.getKey(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			}
		}
		close();
		for (RegionFile.Plan plan : plans) {
			if (plan.written() != null) {
				Files.createDirectories(plan.target().getParent());
				Files.move(plan.written(), plan.target(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} else {
				Files.deleteIfExists(plan.target());
			}
		}
		for (RegionFile.Plan plan : plans) for (Path gone : plan.externalDeletes()) Files.deleteIfExists(gone);
		return plans.size();
	}

	@Override
	public void close() throws IOException {
		for (RegionFile region : open.values()) region.close();
	}

	/** Removes the staging folder and whatever a failed job left in it. */
	public void cleanUp() throws IOException {
		close();
		if (!Files.exists(staging)) return;
		try (Stream<Path> files = Files.walk(staging)) {
			for (Path path : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
		}
	}
}
