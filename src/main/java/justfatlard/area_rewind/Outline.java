package justfatlard.area_rewind;

import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Draws an area's edge in particles for the player who asked, along the ground near them. Plain dust
 * particles, which every client shows, modded or not. Only the stretch of edge within {@link #REACH}
 * blocks of the player is drawn, so a large area costs no more than a small one. Each drawing goes
 * to the player as one bundle rather than a packet a dot: a few hundred dots every half second.
 */
final class Outline {
	static final int SECONDS = 30;
	private static final int EVERY_TICKS = 10;
	private static final int REACH = 64;
	private static final int STEP = 2;
	private static final int CORNER_HEIGHT = 12;
	private static final DustParticleOptions EDGE = new DustParticleOptions(0xFF4040, 1.5f);
	private static final DustParticleOptions CORNER = new DustParticleOptions(0xFFD040, 2.0f);

	private record Showing(Area area, int until) {}

	private static final Map<UUID, Showing> showing = new HashMap<>();
	private static int ticks;

	private Outline() {}

	/** Starts showing an area to a player, in place of any they were shown before. */
	static void show(ServerPlayer player, Area area) {
		showing.put(player.getUUID(), new Showing(area, ticks + SECONDS * 20));
	}

	static void tick(MinecraftServer server) {
		ticks++;
		if (ticks % EVERY_TICKS != 0 || showing.isEmpty()) return;
		Iterator<Map.Entry<UUID, Showing>> each = showing.entrySet().iterator();
		while (each.hasNext()) {
			Map.Entry<UUID, Showing> entry = each.next();
			ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
			Showing shown = entry.getValue();
			if (player == null || ticks > shown.until) {
				each.remove();
				continue;
			}
			ServerLevel level = player.level();
			if (!level.dimension().identifier().toString().equals(shown.area.dimension)) continue;
			draw(level, player, shown.area);
		}
	}

	static void forget() {
		showing.clear();
	}

	private static void draw(ServerLevel level, ServerPlayer player, Area area) {
		List<Packet<? super ClientGamePacketListener>> dots = new ArrayList<>();
		int west = area.minChunkX * 16, east = (area.maxChunkX + 1) * 16;
		int north = area.minChunkZ * 16, south = (area.maxChunkZ + 1) * 16;
		int px = (int) Math.floor(player.getX()), pz = (int) Math.floor(player.getZ());
		double py = player.getY();
		for (int x = Math.max(west, px - REACH); x <= Math.min(east, px + REACH); x += STEP) {
			if (Math.abs(north - pz) <= REACH) dot(dots, level, EDGE, x, north, py);
			if (Math.abs(south - pz) <= REACH) dot(dots, level, EDGE, x, south, py);
		}
		for (int z = Math.max(north, pz - REACH); z <= Math.min(south, pz + REACH); z += STEP) {
			if (Math.abs(west - px) <= REACH) dot(dots, level, EDGE, west, z, py);
			if (Math.abs(east - px) <= REACH) dot(dots, level, EDGE, east, z, py);
		}
		for (int x : new int[] {west, east}) {
			for (int z : new int[] {north, south}) {
				if (Math.abs(x - px) > REACH * 2 || Math.abs(z - pz) > REACH * 2) continue;
				double ground = ground(level, x, z, py);
				for (int up = 0; up <= CORNER_HEIGHT; up += 1) dots.add(mote(CORNER, x, ground + up, z));
			}
		}
		for (int from = 0; from < dots.size(); from += MOST_PER_BUNDLE) {
			player.connection.send(new ClientboundBundlePacket(new ArrayList<>(dots.subList(from, Math.min(dots.size(), from + MOST_PER_BUNDLE)))));
		}
	}

	/** Comfortably under the most a bundle may carry. */
	private static final int MOST_PER_BUNDLE = 1024;

	private static void dot(List<Packet<? super ClientGamePacketListener>> dots, ServerLevel level, DustParticleOptions particle, int x, int z, double fallback) {
		dots.add(mote(particle, x, ground(level, x, z, fallback) + 0.3, z));
	}

	/** One dot, drawn however far off it is, as the old per-player send with its long range did. */
	private static ClientboundLevelParticlesPacket mote(DustParticleOptions particle, double x, double y, double z) {
		return new ClientboundLevelParticlesPacket(particle, true, false, x, y, z, 0F, 0F, 0F, 0F, 1);
	}

	/** The top of the ground at a spot, if its chunk is loaded; asking an unloaded one would load it. */
	private static double ground(ServerLevel level, int x, int z, double fallback) {
		int chunkX = Math.floorDiv(x, 16), chunkZ = Math.floorDiv(z, 16);
		if (!level.hasChunk(chunkX, chunkZ)) return fallback;
		return level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
	}
}
