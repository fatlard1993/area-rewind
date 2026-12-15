package justfatlard.area_rewind;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The marked areas and the queue of jobs, each in its own file in the folder {@link AreaRewind#storeFolder} names.
 * Kept outside the world folder on purpose: putting a whole world back from a backup would otherwise
 * bring back jobs that were already applied, and apply them again at the next start.
 *
 * <p>Every method is synchronized, and what it hands out is a copy, so any thread may ask.
 */
public final class Store {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
	/** How many finished jobs are kept, for {@code /area pending} to report. */
	private static final int HISTORY = 20;

	public static final class Job {
		public int id;
		public String kind;
		public Area area;
		public String queuedBy;
		public String queuedByUuid;
		public long queuedAt;
		/** Where a restore's chunks come from; null for a reset. */
		public Snapshots.Snapshot source;
		public String state = PENDING;
		public String result;
		public long finishedAt;

		public static final String RESET = "reset", RESTORE = "restore";
		public static final String PENDING = "pending", APPLIED = "applied", FAILED = "failed", CANCELLED = "cancelled";

		Job copy() {
			return GSON.fromJson(GSON.toJson(this), Job.class);
		}

		public String describe() {
			String what = kind.equals(RESET) ? "reset '" + area.name + "'" : "restore '" + area.name + "' from " + source.describe();
			return "#" + id + " " + what + ": " + area.chunkCount() + (area.chunkCount() == 1 ? " chunk" : " chunks") + " in " + area.dimension + ", queued by " + queuedBy;
		}
	}

	private static final class Queue {
		int nextId = 1;
		List<Job> jobs = new ArrayList<>();
	}

	private final Path areasFile;
	private final Path jobsFile;
	private List<Area> areas = new ArrayList<>();
	private Queue queue = new Queue();

	public Store(Path folder) {
		this.areasFile = folder.resolve("areas.json");
		this.jobsFile = folder.resolve("jobs.json");
		List<Area> readAreas = read(areasFile, new TypeToken<List<Area>>() {});
		if (readAreas != null) areas = new ArrayList<>(readAreas.stream().filter(area -> area != null && area.name != null && area.dimension != null).toList());
		Queue readQueue = read(jobsFile, new TypeToken<Queue>() {});
		if (readQueue != null) {
			queue = readQueue;
			if (queue.jobs == null) queue.jobs = new ArrayList<>();
			queue.jobs.removeIf(job -> job == null || job.area == null || job.kind == null || job.state == null);
		}
	}

	private static <T> T read(Path file, TypeToken<T> type) {
		if (!Files.exists(file)) return null;
		try {
			return GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), type.getType());
		} catch (Exception e) {
			// Kept aside rather than overwritten: it may hold jobs someone queued
			Path aside = file.resolveSibling(file.getFileName() + ".unreadable-" + System.currentTimeMillis());
			AreaRewind.LOGGER.error("Could not read {}; moved it to {} and started empty", file, aside, e);
			try {
				Files.move(file, aside);
			} catch (IOException moved) {
				AreaRewind.LOGGER.error("Could not move {} aside", file, moved);
			}
			return null;
		}
	}

	private static void write(Path file, Object value) {
		try {
			Files.createDirectories(file.getParent());
			Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
			Files.writeString(temporary, GSON.toJson(value), StandardCharsets.UTF_8);
			Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (IOException e) {
			AreaRewind.LOGGER.error("Could not write {}", file, e);
		}
	}

	public synchronized List<Area> areas() {
		return areas.stream().map(Area::copy).toList();
	}

	public synchronized Optional<Area> area(String name) {
		return areas.stream().filter(area -> area.name.equalsIgnoreCase(name)).findFirst().map(Area::copy);
	}

	/** Adds an area, or replaces the one of that name; true if it replaced one. */
	public synchronized boolean putArea(Area area) {
		boolean replaced = areas.removeIf(existing -> existing.name.equalsIgnoreCase(area.name));
		areas.add(area.copy());
		write(areasFile, areas);
		return replaced;
	}

	public synchronized boolean removeArea(String name) {
		boolean removed = areas.removeIf(area -> area.name.equalsIgnoreCase(name));
		if (removed) write(areasFile, areas);
		return removed;
	}

	public synchronized List<Job> jobs() {
		return queue.jobs.stream().map(Job::copy).toList();
	}

	public synchronized List<Job> pending() {
		return queue.jobs.stream().filter(job -> job.state.equals(Job.PENDING)).map(Job::copy).toList();
	}

	/** Queues a job, giving it the next id; returns it as queued. */
	public synchronized Job queue(Job job) {
		job.id = queue.nextId++;
		job.state = Job.PENDING;
		queue.jobs.add(job.copy());
		write(jobsFile, queue);
		return job.copy();
	}

	/** Records how a job ended. */
	public synchronized void finish(int id, String state, String result) {
		for (Job job : queue.jobs) {
			if (job.id != id) continue;
			job.state = state;
			job.result = result;
			job.finishedAt = System.currentTimeMillis();
		}
		List<Job> finished = queue.jobs.stream().filter(job -> !job.state.equals(Job.PENDING)).toList();
		if (finished.size() > HISTORY) queue.jobs.removeAll(finished.subList(0, finished.size() - HISTORY));
		write(jobsFile, queue);
	}
}
