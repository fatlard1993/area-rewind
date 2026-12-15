package justfatlard.area_rewind;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.village.poi.PoiType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Wiring, and the one place jobs are applied: at server start, before any world is loaded, so the
 * region files are changed while nothing has them open. In singleplayer that start is opening the world.
 */
public class AreaRewind implements ModInitializer {
	public static final String MOD_ID = "area-rewind-justfatlard";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	private static final String WORLD_ID = "area-rewind-id";

	static Settings settings;
	static Store store;
	/** Jobs finished at this start, for ops who join to hear about. */
	static final List<Store.Job> finishedThisStart = new ArrayList<>();
	private static final Set<UUID> told = new HashSet<>();

	@Override
	public void onInitialize() {
		settings = Settings.load(FabricLoader.getInstance().getConfigDir().resolve(MOD_ID + ".json"));
		// Fabric fires this just before the server's own setup, which is what loads the worlds
		ServerLifecycleEvents.SERVER_STARTING.register(server -> {
			store = new Store(storeFolder(server));
			applyQueued(server);
		});
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
			Outline.forget();
			store = null;
			finishedThisStart.clear();
			told.clear();
		});
		ServerTickEvents.END_SERVER_TICK.register(Outline::tick);
		ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> tellOnJoin(handler.player));
		CommandRegistrationCallback.EVENT.register((dispatcher, registry, environment) -> AreaCommand.register(dispatcher));
	}

	/** Null while no world is open. */
	public static Store store() {
		return store;
	}

	/**
	 * Outside the world folder, so a world put back from a backup can't bring back jobs already
	 * applied. A dedicated server has one world and one store; a game has many worlds, each with a
	 * store of its own, found by an id kept in the world. A world's folder name won't do: a world
	 * deleted and made again under the same name would take the old world's queue.
	 */
	static Path storeFolder(MinecraftServer server) {
		Path folder = FabricLoader.getInstance().getConfigDir().resolve(MOD_ID);
		return server.isDedicatedServer() ? folder : folder.resolve("worlds").resolve(worldId(server));
	}

	private static String worldId(MinecraftServer server) {
		Path world = worldRoot(server);
		String id = readWorldId(world);
		if (id != null) return id;
		id = UUID.randomUUID().toString();
		try {
			Files.writeString(world.resolve(WORLD_ID), id);
		} catch (IOException e) {
			throw new IllegalStateException("Could not write " + world.resolve(WORLD_ID), e);
		}
		return id;
	}

	/** The id a world folder was given in singleplayer, or null if it has none. */
	static String readWorldId(Path world) {
		try {
			String id = Files.readString(world.resolve(WORLD_ID)).strip();
			return id.matches("[0-9a-f-]{36}") ? id : null;
		} catch (IOException e) {
			return null;
		}
	}

	static Snapshots snapshots(MinecraftServer server) {
		return new Snapshots(settings, worldRoot(server));
	}

	static Path worldRoot(MinecraftServer server) {
		return server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
	}

	private static void applyQueued(MinecraftServer server) {
		List<Store.Job> pending = store.pending();
		if (pending.isEmpty()) return;
		if (server.getAllLevels().iterator().hasNext()) {
			// Never expected; if a change in the game or another mod ever loads worlds sooner, the jobs wait
			LOGGER.error("Worlds were already loaded when the server started, so {} queued area jobs were not applied and stay queued", pending.size());
			return;
		}
		Path world = worldRoot(server);
		Path scratch = world.resolve("area-rewind-staging");
		deleteTree(scratch);
		Snapshots snapshots = snapshots(server);
		LOGGER.info("Applying {} queued area jobs before the worlds load", pending.size());
		for (Store.Job job : pending) {
			Path jobScratch = scratch.resolve("job-" + job.id);
			try {
				ResourceKey<Level> dimension = ResourceKey.create(Registries.DIMENSION, Identifier.parse(job.area.dimension));
				Path target = DimensionType.getStorageFolder(dimension, world);
				Path source = null;
				if (job.kind.equals(Store.Job.RESTORE)) source = snapshots.prepare(job.source, target, job.area, jobScratch);
				Rewind.Result result = Rewind.apply(job.area, target, source, AreaRewind::maxTickets, jobScratch);
				String said = (job.kind.equals(Store.Job.RESET) ? "Reset" : "Restored") + " '" + job.area.name + "': " + result.describe();
				store.finish(job.id, Store.Job.APPLIED, said);
				LOGGER.info("Area job #{} applied. {}", job.id, said);
			} catch (Exception e) {
				String said = e.getMessage() == null ? e.toString() : e.getMessage();
				store.finish(job.id, Store.Job.FAILED, said);
				LOGGER.error("Area job #{} ({} '{}') failed, and the world was left as it was: {}", job.id, job.kind, job.area.name, said, e);
			} finally {
				deleteTree(jobScratch);
			}
		}
		deleteTree(scratch);
		Set<Integer> ids = new HashSet<>();
		for (Store.Job job : pending) ids.add(job.id);
		finishedThisStart.clear();
		told.clear();
		for (Store.Job job : store.jobs()) if (ids.contains(job.id)) finishedThisStart.add(job);
	}

	/** How many villagers a point of interest type takes; -1 for a type the game doesn't know. */
	static int maxTickets(String type) {
		Identifier id = Identifier.tryParse(type);
		if (id == null) return -1;
		return BuiltInRegistries.POINT_OF_INTEREST_TYPE.getOptional(id).map(PoiType::maxTickets).orElse(-1);
	}

	private static void tellOnJoin(ServerPlayer player) {
		if (finishedThisStart.isEmpty() || !AreaCommand.mayQueue(player.createCommandSourceStack()) || !told.add(player.getUUID())) return;
		long failed = finishedThisStart.stream().filter(job -> job.state.equals(Store.Job.FAILED)).count();
		player.sendSystemMessage(Component.literal(finishedThisStart.size() + " area " + (finishedThisStart.size() == 1 ? "job was" : "jobs were")
			+ " run at this start" + (failed > 0 ? ", " + failed + " failed" : "") + ": /area pending says how each went"));
	}

	private static void deleteTree(Path folder) {
		if (!Files.exists(folder)) return;
		try (Stream<Path> files = Files.walk(folder)) {
			for (Path path : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
		} catch (IOException e) {
			LOGGER.warn("Could not clear {}", folder, e);
		}
	}
}
