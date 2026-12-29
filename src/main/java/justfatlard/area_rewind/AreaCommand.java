package justfatlard.area_rewind;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.arguments.IntegerArgument;
import net.minecraft.commands.arguments.StringArgument;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.commands.suggestions.SuggestionProviders;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import net.minecraft.commands.CommandPermissionLevels;
/** {@code /area}: marking and showing areas for anyone, queuing jobs for those the settings allow. */
final class AreaCommand {
	private static final int MAX_NAME = 32;
	private static final int MAX_RADIUS = 256;
	private static final int RESTART_SECONDS = 10;
	private static final DateTimeFormatter SHOWN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

	/**
	 * The coming restart, or null. A timer rather than a tick count: a server nobody is on pauses its
	 * ticks, and a restart asked for from the console then would never come.
	 */
	private static ScheduledFuture<?> restarting;
	private static final ScheduledExecutorService TIMER = Executors.newSingleThreadScheduledExecutor(task -> {
		Thread thread = new Thread(task, "area-rewind restart");
		thread.setDaemon(true);
		return thread;
	});

	private AreaCommand() {}

	private static final SuggestionProvider<CommandSourceStack> AREAS = SuggestionProviders.serverOnly((server, context, builder) ->
		SuggestionContext.suggest(AreaRewind.store.areas().stream().map(area -> area.name), builder));
	private static final SuggestionProvider<CommandSourceStack> PENDING = SuggestionProviders.serverOnly((server, context, builder) ->
		SuggestionContext.suggest(AreaRewind.store.pending().stream().map(job -> Integer.toString(job.id)), builder));

	static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(Commands.literal("area")
			.then(Commands.literal("mark")
				.then(Commands.argument("name", StringArgument.word())
					.then(Commands.argument("from", BlockPosArgument.blockPos())
						.then(Commands.argument("to", BlockPosArgument.blockPos())
							.executes(context -> markCorners(context))))
					.then(Commands.literal("radius")
						.then(Commands.argument("chunks", IntegerArgument.integer(0, MAX_RADIUS))
							.executes(context -> markRadius(context))))))
			.then(Commands.literal("show")
				.then(Commands.argument("name", StringArgument.word()).suggests(AREAS)
					.executes(context -> show(context.getSource(), StringArgument.getString(context, "name")))))
			.then(Commands.literal("list").executes(context -> list(context.getSource())))
			.then(Commands.literal("remove")
				.then(Commands.argument("name", StringArgument.word()).suggests(AREAS)
					.executes(context -> remove(context.getSource(), StringArgument.getString(context, "name")))))
			.then(Commands.literal("reset")
				.then(Commands.argument("name", StringArgument.word()).suggests(AREAS)
					.executes(context -> queued(context.getSource(), () -> reset(context.getSource(), StringArgument.getString(context, "name"))))))
			.then(Commands.literal("restore")
				.then(Commands.argument("name", StringArgument.word()).suggests(AREAS)
					.then(Commands.argument("when", StringArgument.greedyString())
						.suggests(SuggestionProviders.serverOnly((server, context, builder) -> SuggestionContext.suggest(List.of("3h ago", "1d ago", "04:30", "now"), builder)))
						.executes(context -> queued(context.getSource(), () -> restore(context.getSource(), StringArgument.getString(context, "name"), StringArgument.getString(context, "when")))))))
			.then(Commands.literal("snapshots")
				.executes(context -> queued(context.getSource(), () -> snapshots(context.getSource()))))
			.then(Commands.literal("pending").executes(context -> pending(context.getSource())))
			.then(Commands.literal("cancel")
				.then(Commands.argument("id", IntegerArgument.integer(1)).suggests(PENDING)
					.executes(context -> cancel(context.getSource(), IntegerArgument.getInteger(context, "id")))))
			.then(Commands.literal("restart")
				.requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_OWNERS))
				.executes(context -> restart(context.getSource()))
				.then(Commands.literal("cancel").executes(context -> cancelRestart(context.getSource())))));
	}

	/** Restarting puts everyone off the server, so it takes what /stop takes. */
	static boolean mayRestart(CommandSourceStack source) {
		return has(source, 4);
	}

	static boolean mayQueue(CommandSourceStack source) {
		return has(source, AreaRewind.settings.queuePermissionLevel);
	}

	/**
	 * The level that queues jobs is a setting, so it is asked when the command runs: a command tree
	 * only holds fixed permission levels.
	 */
	private static int queued(CommandSourceStack source, java.util.function.IntSupplier job) {
		if (mayQueue(source)) return job.getAsInt();
		source.sendFailure(Component.literal("Only an operator can queue a reset or a restore on this server"));
		return 0;
	}

	private static boolean has(CommandSourceStack source, int level) {
		return switch (level) {
			case 0 -> true;
			case 1 -> CommandPermissionLevels.LEVEL_MODERATORS.check(source.permissions());
			case 2 -> CommandPermissionLevels.LEVEL_GAMEMASTERS.check(source.permissions());
			case 3 -> CommandPermissionLevels.LEVEL_ADMINS.check(source.permissions());
			case 4 -> CommandPermissionLevels.LEVEL_OWNERS.check(source.permissions());
			default -> level < 0;
		};
	}

	private static int markCorners(CommandContext<CommandSourceStack> context) {
		BlockPos from = BlockPosArgument.getBlockPos(context, "from"), to = BlockPosArgument.getBlockPos(context, "to");
		return mark(context.getSource(), StringArgument.getString(context, "name"),
			from.getX() >> 4, from.getZ() >> 4, to.getX() >> 4, to.getZ() >> 4);
	}

	private static int markRadius(CommandContext<CommandSourceStack> context) {
		CommandSourceStack source = context.getSource();
		BlockPos at = BlockPos.containing(source.getPosition());
		int radius = IntegerArgument.getInteger(context, "chunks");
		int chunkX = at.getX() >> 4, chunkZ = at.getZ() >> 4;
		return mark(source, StringArgument.getString(context, "name"), chunkX - radius, chunkZ - radius, chunkX + radius, chunkZ + radius);
	}

	private static int mark(CommandSourceStack source, String name, int x1, int z1, int x2, int z2) {
		if (name.length() > MAX_NAME) {
			source.sendFailure(Component.literal("An area's name can be at most " + MAX_NAME + " characters"));
			return 0;
		}
		Optional<Area> there = AreaRewind.store.area(name);
		if (there.isPresent() && !mayChange(source, there.get())) {
			source.sendFailure(Component.literal("'" + there.get().name + "' was marked by " + there.get().markedBy + "; only they or an op can move it"));
			return 0;
		}
		Area area = new Area(name, source.getLevel().dimension().identifier().toString(), x1, z1, x2, z2, source.getTextName(), System.currentTimeMillis());
		boolean replaced = AreaRewind.store.putArea(area);
		source.sendSuccess(() -> Component.literal((replaced ? "Moved '" : "Marked '") + name + "' to cover " + area.describe() + " ")
			.append(button("[show]", "/area show " + name, "Outline it with particles for " + Outline.SECONDS + " seconds")), false);
		return (int) Math.min(Integer.MAX_VALUE, area.chunkCount());
	}

	private static int show(CommandSourceStack source, String name) {
		Optional<Area> found = find(source, name);
		if (found.isEmpty()) return 0;
		Area area = found.get();
		ServerPlayer player = source.getPlayer();
		if (player == null) {
			source.sendFailure(Component.literal("Only a player can be shown an area; it covers " + area.describe()));
			return 0;
		}
		String here = player.level().dimension().identifier().toString();
		if (!here.equals(area.dimension)) {
			source.sendFailure(Component.literal("'" + area.name + "' is in " + area.dimension + ", and you are in " + here));
			return 0;
		}
		Outline.show(player, area);
		int away = distance(area, player.getX(), player.getZ());
		source.sendSuccess(() -> Component.literal("Outlining '" + area.name + "' for " + Outline.SECONDS + " seconds: " + area.describe()
			+ (away == 0 ? ". You are inside it." : ". Its nearest edge is " + away + " blocks from you.")), false);
		return 1;
	}

	/** Blocks from a spot to the nearest point of an area, 0 inside it. */
	private static int distance(Area area, double x, double z) {
		double dx = Math.max(Math.max(area.minChunkX * 16 - x, x - (area.maxChunkX + 1) * 16), 0);
		double dz = Math.max(Math.max(area.minChunkZ * 16 - z, z - (area.maxChunkZ + 1) * 16), 0);
		return (int) Math.round(Math.hypot(dx, dz));
	}

	private static int list(CommandSourceStack source) {
		List<Area> areas = AreaRewind.store.areas();
		if (areas.isEmpty()) {
			source.sendSuccess(() -> Component.literal("No areas are marked. Mark one with /area mark <name> <from> <to>, or /area mark <name> radius <chunks> around you."), false);
			return 0;
		}
		for (Area area : areas) {
			source.sendSuccess(() -> Component.literal(area.name).withStyle(ChatFormatting.YELLOW)
				.append(Component.literal(": " + area.describe() + ", marked by " + area.markedBy + " ").withStyle(ChatFormatting.RESET))
				.append(button("[show]", "/area show " + area.name, "Outline it with particles")), false);
		}
		return areas.size();
	}

	private static boolean mayChange(CommandSourceStack source, Area area) {
		return area.markedBy.equals(source.getTextName()) || has(source, 2);
	}

	private static int remove(CommandSourceStack source, String name) {
		Optional<Area> found = find(source, name);
		if (found.isEmpty()) return 0;
		Area area = found.get();
		if (!mayChange(source, area)) {
			source.sendFailure(Component.literal("'" + area.name + "' was marked by " + area.markedBy + "; only they or an op can remove it"));
			return 0;
		}
		AreaRewind.store.removeArea(area.name);
		boolean queued = AreaRewind.store.pending().stream().anyMatch(job -> job.area.name.equalsIgnoreCase(area.name));
		source.sendSuccess(() -> Component.literal("Removed '" + area.name + "'" + (queued ? ". Jobs already queued for it still apply; /area cancel stops them." : "")), false);
		return 1;
	}

	private static int reset(CommandSourceStack source, String name) {
		Optional<Area> found = find(source, name);
		if (found.isEmpty()) return 0;
		Store.Job job = newJob(source, Store.Job.RESET, found.get());
		announce(source, AreaRewind.store.queue(job));
		return 1;
	}

	private static int restore(CommandSourceStack source, String name, String when) {
		Optional<Area> found = find(source, name);
		if (found.isEmpty()) return 0;
		Snapshots snapshots = AreaRewind.snapshots(source.getServer());
		if (!snapshots.configured()) {
			source.sendFailure(Component.literal("There is nothing to restore from: name a world folder or a restic repository in config/" + AreaRewind.MOD_ID + ".json"));
			return 0;
		}
		ZonedDateTime at;
		try {
			at = When.parse(when, ZonedDateTime.now());
		} catch (IllegalArgumentException e) {
			source.sendFailure(Component.literal(e.getMessage()));
			return 0;
		}
		Area area = found.get();
		MinecraftServer server = source.getServer();
		source.sendSuccess(() -> Component.literal("Looking for the newest copy of the world from " + SHOWN.format(at) + " or before..."), false);
		CompletableFuture.supplyAsync(() -> {
			try {
				List<Snapshots.Snapshot> all = snapshots.list();
				Snapshots.Snapshot picked = Snapshots.pick(all, at.toInstant());
				if (picked == null) {
					throw new IllegalStateException(all.isEmpty() ? "No copies of the world were found to restore from"
						: "The oldest copy of the world is from " + show(all.getFirst().time) + ", after " + SHOWN.format(at));
				}
				snapshots.locate(picked);
				return picked;
			} catch (java.io.IOException e) {
				throw new java.io.UncheckedIOException(e);
			}
		}).whenComplete((picked, error) -> server.execute(() -> {
			if (error != null) {
				Throwable cause = error.getCause() != null ? error.getCause() : error;
				source.sendFailure(Component.literal("Nothing was queued: " + cause.getMessage()));
				return;
			}
			Store.Job job = newJob(source, Store.Job.RESTORE, area);
			job.source = picked;
			announce(source, AreaRewind.store.queue(job));
		}));
		return 1;
	}

	private static int snapshots(CommandSourceStack source) {
		Snapshots snapshots = AreaRewind.snapshots(source.getServer());
		if (!snapshots.configured()) {
			source.sendFailure(Component.literal("There is nothing to restore from: name a world folder or a restic repository in config/" + AreaRewind.MOD_ID + ".json"));
			return 0;
		}
		MinecraftServer server = source.getServer();
		CompletableFuture.supplyAsync(() -> {
			try {
				return snapshots.list();
			} catch (java.io.IOException e) {
				throw new java.io.UncheckedIOException(e);
			}
		}).whenComplete((all, error) -> server.execute(() -> {
			if (error != null) {
				Throwable cause = error.getCause() != null ? error.getCause() : error;
				source.sendFailure(Component.literal("Could not list the copies of the world: " + cause.getMessage()));
				return;
			}
			if (all.isEmpty()) {
				source.sendSuccess(() -> Component.literal("No copies of the world were found to restore from"), false);
				return;
			}
			int shown = Math.min(all.size(), 12);
			source.sendSuccess(() -> Component.literal(all.size() + " copies of the world to restore from, the newest " + shown + ":"), false);
			for (Snapshots.Snapshot snapshot : all.subList(all.size() - shown, all.size())) {
				source.sendSuccess(() -> Component.literal("  " + snapshot.describe()), false);
			}
		}));
		return 1;
	}

	private static int pending(CommandSourceStack source) {
		List<Store.Job> jobs = AreaRewind.store.jobs();
		List<Store.Job> waiting = jobs.stream().filter(job -> job.state.equals(Store.Job.PENDING)).toList();
		if (waiting.isEmpty()) {
			source.sendSuccess(() -> Component.literal("Nothing is queued"), false);
		} else {
			source.sendSuccess(() -> Component.literal(waiting.size() + " queued, applied " + nextStart(source.getServer()) + ":"), false);
			for (Store.Job job : waiting) {
				source.sendSuccess(() -> Component.literal("  " + job.describe() + " ").append(button("[cancel]", "/area cancel " + job.id, "Take it off the queue")), false);
			}
		}
		List<Store.Job> finished = jobs.stream().filter(job -> !job.state.equals(Store.Job.PENDING)).toList();
		List<Store.Job> recent = finished.subList(Math.max(0, finished.size() - 5), finished.size());
		if (!recent.isEmpty()) {
			source.sendSuccess(() -> Component.literal("Lately:"), false);
			for (Store.Job job : recent) {
				ChatFormatting colour = switch (job.state) {
					case Store.Job.APPLIED -> ChatFormatting.GREEN;
					case Store.Job.FAILED -> ChatFormatting.RED;
					default -> ChatFormatting.GRAY;
				};
				source.sendSuccess(() -> Component.literal("  #" + job.id + " " + job.state + " " + show(job.finishedAt) + ": ").withStyle(colour)
					.append(Component.literal(job.result == null ? job.describe() : job.result).withStyle(ChatFormatting.RESET)), false);
			}
		}
		return waiting.size();
	}

	private static int cancel(CommandSourceStack source, int id) {
		Optional<Store.Job> found = AreaRewind.store.pending().stream().filter(job -> job.id == id).findFirst();
		if (found.isEmpty()) {
			source.sendFailure(Component.literal("Nothing queued has the number " + id + "; /area pending lists what is"));
			return 0;
		}
		Store.Job job = found.get();
		ServerPlayer player = source.getPlayer();
		boolean own = player != null && player.getUUID().toString().equals(job.queuedByUuid);
		if (!own && !has(source, 2)) {
			source.sendFailure(Component.literal("#" + id + " was queued by " + job.queuedBy + "; only they or an op can cancel it"));
			return 0;
		}
		AreaRewind.store.finish(id, Store.Job.CANCELLED, "Cancelled by " + source.getTextName() + ": " + job.describe());
		source.sendSuccess(() -> Component.literal("Cancelled " + job.describe()), true);
		return 1;
	}

	private static int restart(CommandSourceStack source) {
		int queued = AreaRewind.store.pending().size();
		if (queued == 0) {
			source.sendFailure(Component.literal("Nothing is queued, so there is nothing a restart would apply"));
			return 0;
		}
		if (restarting != null && !restarting.isDone()) {
			source.sendFailure(Component.literal("A restart is already coming; /area restart cancel stops it"));
			return 0;
		}
		MinecraftServer server = source.getServer();
		if (!server.isDedicatedServer()) {
			source.sendFailure(Component.literal("Save and quit, then open this world again: the " + (queued == 1 ? "change is" : "changes are") + " applied as it opens"));
			return 0;
		}
		restarting = TIMER.schedule(() -> {
			AreaRewind.LOGGER.info("Stopping the server so it restarts and applies the queued area jobs");
			// The server's supervisor brings it back; a server run by hand just stops
			server.halt(false);
		}, RESTART_SECONDS, TimeUnit.SECONDS);
		source.getServer().getPlayerList().broadcastSystemMessage(Component.literal("The server restarts in " + RESTART_SECONDS + " seconds, to apply "
			+ queued + " area " + (queued == 1 ? "change" : "changes") + " (" + source.getTextName() + ")").withStyle(ChatFormatting.GOLD), false);
		source.sendSuccess(() -> Component.literal("Restarting in " + RESTART_SECONDS + " seconds. ").append(button("[cancel]", "/area restart cancel", "Don't restart")), true);
		return 1;
	}

	private static int cancelRestart(CommandSourceStack source) {
		if (restarting == null || !restarting.cancel(false)) {
			source.sendFailure(Component.literal("No restart is coming"));
			return 0;
		}
		restarting = null;
		source.getServer().getPlayerList().broadcastSystemMessage(Component.literal("The restart is off (" + source.getTextName() + ")").withStyle(ChatFormatting.GOLD), false);
		return 1;
	}

	private static Store.Job newJob(CommandSourceStack source, String kind, Area area) {
		Store.Job job = new Store.Job();
		job.kind = kind;
		job.area = area;
		job.queuedBy = source.getTextName();
		ServerPlayer player = source.getPlayer();
		job.queuedByUuid = player == null ? null : player.getUUID().toString();
		job.queuedAt = System.currentTimeMillis();
		return job;
	}

	/** Says a job is queued, and how it gets applied: by the one who queued it, or by asking an op. */
	private static void announce(CommandSourceStack source, Store.Job job) {
		boolean already = AreaRewind.store.pending().stream().anyMatch(other -> other.id != job.id && other.area.name.equalsIgnoreCase(job.area.name));
		MutableComponent said = Component.literal("Queued " + job.describe() + ". It is applied " + nextStart(source.getServer()) + ". "
			+ (already ? "Another job for this area is queued too; they apply in order. " : ""));
		if (!source.getServer().isDedicatedServer()) {
			source.sendSuccess(() -> said.append(button("[cancel]", "/area cancel " + job.id, "Take it off the queue")), true);
			return;
		}
		if (mayRestart(source)) {
			source.sendSuccess(() -> said.append(button("[restart now]", "/area restart", "Restart the server in " + RESTART_SECONDS + " seconds to apply it"))
				.append(" ").append(button("[cancel]", "/area cancel " + job.id, "Take it off the queue")), true);
			return;
		}
		source.sendSuccess(() -> said.copy().append(button("[cancel]", "/area cancel " + job.id, "Take it off the queue")), false);
		int asked = 0;
		for (ServerPlayer op : source.getServer().getPlayerList().getPlayers()) {
			if (!mayRestart(op.createCommandSourceStack())) continue;
			op.sendSystemMessage(Component.literal(job.queuedBy + " queued " + job.describe() + ", and asks for a restart to apply it. ").withStyle(ChatFormatting.GOLD)
				.append(button("[restart now]", "/area restart", "Restart the server in " + RESTART_SECONDS + " seconds to apply it")));
			asked++;
		}
		int told = asked;
		source.sendSuccess(() -> Component.literal(told > 0 ? "Asked " + told + (told == 1 ? " op" : " ops") + " online to restart the server."
			: "No op who can restart the server is online, so it waits " + nextStart(source.getServer()) + "."), false);
	}

	/** When queued work is applied, as words that follow "applied" or "waits". */
	private static String nextStart(MinecraftServer server) {
		if (!server.isDedicatedServer()) return "the next time this world is opened";
		String at = AreaRewind.settings.nightlyRestart;
		return "at the next restart" + (at == null || at.isBlank() ? "" : " (the server restarts each day at " + at + ")");
	}

	private static Optional<Area> find(CommandSourceStack source, String name) {
		Optional<Area> area = AreaRewind.store.area(name);
		if (area.isEmpty()) source.sendFailure(Component.literal("No area is named '" + name + "'; /area list shows the marked ones"));
		return area;
	}

	private static MutableComponent button(String label, String command, String hover) {
		return Component.literal(label).withStyle(style -> style.withColor(ChatFormatting.AQUA)
			.withClickEvent(new ClickEvent.RunCommand(command))
			.withHoverEvent(new HoverEvent.ShowText(Component.literal(hover))));
	}

	private static String show(long millis) {
		return SHOWN.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()));
	}
}
