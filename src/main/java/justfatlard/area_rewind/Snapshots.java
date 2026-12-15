package justfatlard.area_rewind;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * The past copies of the world a restore can take chunks from: world folders on disk, and the
 * snapshots in a restic repository. Each is one {@link Snapshot}, with the time it was saved, and a
 * restore asking for a time takes the newest one saved at or before it.
 */
public final class Snapshots {
	public static final String FOLDER = "folder", RESTIC = "restic";
	private static final DateTimeFormatter SHOWN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

	/** One copy of the world, as a job keeps it. */
	public static final class Snapshot {
		public String kind;
		/** The folder, or the restic snapshot's id. */
		public String id;
		/** For restic, where the world folder sits inside the snapshot, once {@link #locate} has settled it. */
		public String worldPath;
		public long time;
		/** For restic, the path the backup named, and where the world is below it: what {@link #locate} starts from. */
		transient String backedUp;
		transient String below;

		Snapshot() {}

		Snapshot(String kind, String id, String worldPath, long time) {
			this.kind = kind;
			this.id = id;
			this.worldPath = worldPath;
			this.time = time;
		}

		public String describe() {
			String when = SHOWN.format(Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()));
			return kind.equals(RESTIC) ? "restic snapshot " + id.substring(0, Math.min(8, id.length())) + " of " + when : "the copy in " + id + ", saved " + when;
		}
	}

	private final Settings settings;
	private final Path liveWorld;

	public Snapshots(Settings settings, Path liveWorld) {
		this.settings = settings;
		this.liveWorld = liveWorld;
	}

	public boolean configured() {
		return !settings.worldFolders.isEmpty() || settings.restic.configured();
	}

	/** Every copy on offer, oldest first; slow when restic is asked, so not on the server thread. */
	public List<Snapshot> list() throws IOException {
		List<Snapshot> all = new ArrayList<>();
		String own = AreaRewind.readWorldId(liveWorld);
		for (String folder : settings.worldFolders) {
			Path path = expand(folder);
			Path levelDat = path.resolve("level.dat");
			if (!Files.isRegularFile(levelDat)) {
				AreaRewind.LOGGER.warn("World folder {} in the settings has no level.dat; it is not offered for restores", path);
				continue;
			}
			// One settings file serves every world in a game, so its copies may be of another world.
			// A copy without an id was saved before this mod was, so it is taken at its word.
			String theirs = AreaRewind.readWorldId(path);
			if (own != null && theirs != null && !own.equals(theirs)) {
				AreaRewind.LOGGER.info("World folder {} in the settings is a copy of another world; it is not offered for restores here", path);
				continue;
			}
			all.add(new Snapshot(FOLDER, path.toString(), null, savedAt(levelDat)));
		}
		if (settings.restic.configured()) all.addAll(resticSnapshots());
		all.sort(Comparator.comparingLong(snapshot -> snapshot.time));
		return all;
	}

	/** The newest copy saved at or before a time, or null if every copy is newer. */
	public static Snapshot pick(List<Snapshot> all, Instant at) {
		Snapshot best = null;
		for (Snapshot snapshot : all) if (snapshot.time <= at.toEpochMilli() && (best == null || snapshot.time > best.time)) best = snapshot;
		return best;
	}

	/** When a world copy was last saved, as its level.dat says; the file's own time if it can't be read. */
	private static long savedAt(Path levelDat) throws IOException {
		try {
			CompoundTag level = NbtIo.readCompressed(levelDat, NbtAccounter.unlimitedHeap());
			long played = level.getCompoundOrEmpty("Data").getLongOr("LastPlayed", 0);
			if (played > 0) return played;
		} catch (Exception e) {
			AreaRewind.LOGGER.warn("Could not read {}; going by the file's time", levelDat, e);
		}
		return Files.getLastModifiedTime(levelDat).toMillis();
	}

	/**
	 * The folder a restore reads a dimension from: in a world folder, that dimension's folder; for
	 * restic, a folder in {@code scratch} holding just the region, entity and point of interest files
	 * the area needs, pulled from the snapshot.
	 */
	public Path prepare(Snapshot snapshot, Path liveDimension, Area area, Path scratch) throws IOException {
		Path relative = liveWorld.relativize(liveDimension);
		if (snapshot.kind.equals(FOLDER)) {
			Path copy = Path.of(snapshot.id);
			Path dimension = copy.resolve(relative.toString());
			if (Files.isDirectory(dimension.resolve("region"))) return dimension;
			Path legacy = legacyFolder(copy, area.dimension);
			if (legacy != null && Files.isDirectory(legacy.resolve("region"))) return legacy;
			// Restoring from it would remove every chunk, which is a reset nobody asked for
			throw new IOException(copy + " has nothing saved in " + area.dimension + ", so the area was left as it is");
		}
		Path into = scratch.resolve("snapshot");
		String inSnapshot = snapshot.worldPath + "/" + relative.toString().replace('\\', '/');
		for (String folder : List.of("region", "entities", "poi")) {
			Set<String> files = resticFiles(snapshot.id, inSnapshot + "/" + folder);
			if (folder.equals("region") && files.isEmpty()) {
				throw new IOException("Restic snapshot " + snapshot.id.substring(0, 8) + " has nothing saved in " + area.dimension + ", so the area was left as it is");
			}
			Set<String> wanted = new HashSet<>();
			for (int rx = Math.floorDiv(area.minChunkX, 32); rx <= Math.floorDiv(area.maxChunkX, 32); rx++) {
				for (int rz = Math.floorDiv(area.minChunkZ, 32); rz <= Math.floorDiv(area.maxChunkZ, 32); rz++) wanted.add("r." + rx + "." + rz + ".mca");
			}
			// Oversized chunks live in files of their own
			for (String file : files) if (file.startsWith("c.") && file.endsWith(".mcc")) wanted.add(file);
			wanted.retainAll(files);
			Files.createDirectories(into.resolve(folder));
			for (String file : wanted) {
				run(List.of("dump", snapshot.id, inSnapshot + "/" + folder + "/" + file), into.resolve(folder).resolve(file));
			}
		}
		return into;
	}

	/** Where a dimension was saved before 26.1 gathered every dimension under dimensions/. */
	private static Path legacyFolder(Path copy, String dimension) {
		return switch (dimension) {
			case "minecraft:overworld" -> copy;
			case "minecraft:the_nether" -> copy.resolve("DIM-1");
			case "minecraft:the_end" -> copy.resolve("DIM1");
			default -> null;
		};
	}

	private List<Snapshot> resticSnapshots() throws IOException {
		Path live = realPath(liveWorld);
		Path wanted = settings.restic.worldPath.isBlank() ? live : expand(settings.restic.worldPath);
		JsonArray snapshots = JsonParser.parseString(run(List.of("snapshots", "--json"), null)).getAsJsonArray();
		List<Snapshot> found = new ArrayList<>();
		for (JsonElement element : snapshots) {
			JsonObject snapshot = element.getAsJsonObject();
			String backedUp = null;
			for (JsonElement path : snapshot.getAsJsonArray("paths")) {
				Path candidate = Path.of(path.getAsString());
				if (candidate.equals(wanted) || wanted.startsWith(candidate)) backedUp = path.getAsString();
			}
			if (backedUp == null) continue;
			long time = OffsetDateTime.parse(snapshot.get("time").getAsString()).toInstant().toEpochMilli();
			Snapshot entry = new Snapshot(RESTIC, snapshot.get("id").getAsString(), null, time);
			entry.backedUp = backedUp;
			entry.below = Path.of(backedUp).relativize(wanted).toString().replace('\\', '/');
			found.add(entry);
		}
		return found;
	}

	/**
	 * Settles where the world sits inside a restic snapshot, which depends on how the backup named it:
	 * a folder backed up by its full path keeps that path, one backed up as a relative path sits at the
	 * top under its own name. Asked once, when a restore is queued.
	 */
	public void locate(Snapshot snapshot) throws IOException {
		if (!snapshot.kind.equals(RESTIC) || snapshot.backedUp == null) return;
		Path backedUp = Path.of(snapshot.backedUp);
		String below = snapshot.below.isEmpty() ? "" : "/" + snapshot.below;
		for (String root : List.of(backedUp.toString(), "/" + backedUp.getFileName())) {
			String candidate = root + below;
			if (!resticFiles(snapshot.id, candidate).isEmpty()) {
				snapshot.worldPath = candidate;
				return;
			}
		}
		throw new IOException("The world folder is not in restic snapshot " + snapshot.id.substring(0, 8) + " where it was expected, at " + backedUp + below);
	}

	/** The names of the files directly in a folder of a snapshot; empty if the folder is not there. */
	private Set<String> resticFiles(String snapshot, String folder) throws IOException {
		Set<String> names = new HashSet<>();
		for (String line : run(List.of("ls", "--json", snapshot, folder), null).split("\n")) {
			if (line.isBlank()) continue;
			JsonObject node = JsonParser.parseString(line).getAsJsonObject();
			if (!"node".equals(node.has("struct_type") ? node.get("struct_type").getAsString() : "")) continue;
			String path = node.get("path").getAsString();
			if (path.equals(folder)) continue;
			if (path.substring(0, path.lastIndexOf('/')).equals(folder)) names.add(node.get("name").getAsString());
		}
		return names;
	}

	/** Runs restic; returns what it printed, or writes it to {@code output} if given. */
	private String run(List<String> arguments, Path output) throws IOException {
		List<String> command = new ArrayList<>(List.of(settings.restic.command, "--no-lock", "--quiet", "-r", expand(settings.restic.repository).toString()));
		if (!settings.restic.passwordFile.isBlank()) command.addAll(List.of("--password-file", expand(settings.restic.passwordFile).toString()));
		command.addAll(arguments);
		ProcessBuilder builder = new ProcessBuilder(command);
		Path errors = Files.createTempFile("area-rewind-restic", ".err");
		Path printed = output != null ? output : Files.createTempFile("area-rewind-restic", ".out");
		builder.redirectError(errors.toFile());
		builder.redirectOutput(printed.toFile());
		builder.redirectInput(ProcessBuilder.Redirect.from(new java.io.File("/dev/null")));
		try {
			Process process = builder.start();
			if (!process.waitFor(10, TimeUnit.MINUTES)) {
				process.destroyForcibly();
				throw new IOException("restic " + arguments.getFirst() + " took more than ten minutes");
			}
			if (process.exitValue() != 0) {
				String said = Files.readString(errors, StandardCharsets.UTF_8).strip();
				throw new IOException("restic " + arguments.getFirst() + " failed: " + (said.isEmpty() ? "exit " + process.exitValue() : said.lines().reduce((a, b) -> b).orElse(said)));
			}
			return output != null ? "" : Files.readString(printed, StandardCharsets.UTF_8);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IOException("Interrupted while restic ran", e);
		} finally {
			Files.deleteIfExists(errors);
			if (output == null) Files.deleteIfExists(printed);
		}
	}

	private static Path realPath(Path path) {
		try {
			return path.toRealPath();
		} catch (IOException e) {
			return path.toAbsolutePath().normalize();
		}
	}

	static Path expand(String path) {
		if (path.equals("~")) return Path.of(System.getProperty("user.home"));
		if (path.startsWith("~/")) return Path.of(System.getProperty("user.home"), path.substring(2));
		return Path.of(path);
	}
}
