package justfatlard.area_rewind.api;

import justfatlard.area_rewind.AreaRewind;
import justfatlard.area_rewind.Store;

import java.util.List;

/**
 * What other mods may read: the marked areas and the jobs waiting for a restart. Read-only, and safe
 * from any thread. Bounds are chunk coordinates, inclusive; a dimension is its id, such as
 * {@code minecraft:overworld}.
 */
public final class AreaRewindApi {
	private AreaRewindApi() {}

	public record MarkedArea(String name, String dimension, int minChunkX, int minChunkZ, int maxChunkX, int maxChunkZ, String markedBy) {}

	/** A queued job: {@code kind} is "reset" or "restore", and {@code from} says what a restore takes chunks from. */
	public record QueuedJob(int id, String kind, MarkedArea area, String queuedBy, String from) {}

	public static List<MarkedArea> areas() {
		Store store = AreaRewind.store();
		if (store == null) return List.of();
		return store.areas().stream().map(area -> new MarkedArea(area.name, area.dimension,
			area.minChunkX, area.minChunkZ, area.maxChunkX, area.maxChunkZ, area.markedBy)).toList();
	}

	public static List<QueuedJob> queued() {
		Store store = AreaRewind.store();
		if (store == null) return List.of();
		return store.pending().stream().map(job -> new QueuedJob(job.id, job.kind,
			new MarkedArea(job.area.name, job.area.dimension, job.area.minChunkX, job.area.minChunkZ, job.area.maxChunkX, job.area.maxChunkZ, job.area.markedBy),
			job.queuedBy, job.source == null ? null : job.source.describe())).toList();
	}
}
