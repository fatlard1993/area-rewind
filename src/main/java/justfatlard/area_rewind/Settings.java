package justfatlard.area_rewind;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** {@code config/area-rewind-justfatlard.json}, read when the server starts. */
public final class Settings {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

	/** The permission level that may queue resets and restores: 2, ops, unless lowered. */
	public int queuePermissionLevel = 2;
	/** Copies of the world on disk to restore from, such as unpacked backups. */
	public List<String> worldFolders = new ArrayList<>();
	public Restic restic = new Restic();
	/** When the server restarts by itself each day, as words to show players, such as "05:00"; empty for none. */
	public String nightlyRestart = "";

	public static final class Restic {
		/** The restic repository to restore from; empty to not use restic. */
		public String repository = "";
		public String passwordFile = "";
		public String command = "restic";
		/**
		 * Where the world folder was when the snapshots were taken, as restic recorded it. Empty means
		 * the folder this server runs now, which is right when the backups are taken on this machine.
		 */
		public String worldPath = "";

		public boolean configured() {
			return repository != null && !repository.isBlank();
		}
	}

	/** Set when the file could not be read, so it is not written over. */
	transient boolean unreadable;

	public static Settings load(Path path) {
		Settings settings = null;
		String read = null;
		try {
			if (Files.exists(path)) {
				read = Files.readString(path, StandardCharsets.UTF_8);
				settings = GSON.fromJson(read, Settings.class);
				if (settings != null) warnUnknown(read, path);
			}
		} catch (Exception e) {
			AreaRewind.LOGGER.error("Could not read {}; resets and restores can't be queued until it is fixed", path, e);
			Settings broken = new Settings();
			broken.unreadable = true;
			// Nobody may queue on settings that could not be read: the level here is above any player's
			broken.queuePermissionLevel = 5;
			return broken;
		}
		if (settings == null) settings = new Settings();
		if (settings.worldFolders == null) settings.worldFolders = new ArrayList<>();
		if (settings.restic == null) settings.restic = new Restic();
		if (settings.nightlyRestart == null) settings.nightlyRestart = "";
		// Written back whenever it differs, so a setting added in an update shows up in the file
		String written = GSON.toJson(settings);
		if (!written.equals(read)) {
			try {
				Files.createDirectories(path.getParent());
				Files.writeString(path, written, StandardCharsets.UTF_8);
			} catch (Exception e) {
				AreaRewind.LOGGER.warn("Could not write {}", path, e);
			}
		}
		return settings;
	}

	private static void warnUnknown(String read, Path path) {
		Set<String> known = GSON.toJsonTree(new Settings()).getAsJsonObject().keySet();
		JsonObject given = JsonParser.parseString(read).getAsJsonObject();
		for (String key : given.keySet()) {
			if (!known.contains(key)) AreaRewind.LOGGER.warn("Unknown setting '{}' in {}: ignored, and dropped from the file", key, path.getFileName());
		}
	}
}
