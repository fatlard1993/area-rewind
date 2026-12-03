package justfatlard.area_rewind;

import justfatlard.area_rewind.region.RegionFile;
import justfatlard.area_rewind.region.Transaction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.ToIntFunction;

/**
 * Sets an area of one dimension's saved chunks back, on disk, while nothing has them open: removed, so
 * they generate again, or replaced by the same chunks from a copy of the world. The area's terrain,
 * entities and points of interest change together.
 *
 * <p>Villagers hold their bed, workstation and bell by position, and a point of interest counts the
 * villagers holding it in its free tickets, so either side can be left pointing at nothing. After the
 * chunks change:
 * <ul>
 * <li>a villager taken away gives back what it held outside the area;</li>
 * <li>the area's points of interest start with every ticket free, and are taken again by the villagers
 * now in the area, then by villagers near it, out to {@link #RING} chunks, that held something there;</li>
 * <li>a villager brought back keeps what it held outside the area if that is still there and free;</li>
 * <li>a villager whose bed, workstation or bell is gone, or taken, forgets it and finds another.</li>
 * </ul>
 * A villager further away than the ring that still remembers something in the area is not reached:
 * it holds a ticket nobody counts until it walks back and finds the spot changed.
 */
public final class Rewind {
	/** The memories that hold a point of interest's ticket. */
	static final List<String> CLAIMS = List.of("minecraft:home", "minecraft:job_site", "minecraft:potential_job_site", "minecraft:meeting_point");
	/** How far round the area, in chunks, villagers are checked for holding something in it. */
	static final int RING = 8;

	public record Result(long chunks, int villagersGone, int released, int kept, int forgotten, int files) {
		public String describe() {
			StringBuilder text = new StringBuilder(chunks + (chunks == 1 ? " chunk" : " chunks") + ", " + files + " region files changed");
			if (villagersGone + released + kept + forgotten > 0) {
				text.append("; villagers: ").append(villagersGone).append(" taken away, ")
					.append(released).append(" places outside freed, ")
					.append(kept).append(" claims kept, ")
					.append(forgotten).append(" claims forgotten");
			}
			return text.toString();
		}
	}

	private final Area area;
	private final Path target;
	private final Path source;
	private final ToIntFunction<String> maxTickets;
	private final Transaction changes;
	private final Transaction reading;
	/** The area's new points of interest, by chunk; absent means none. */
	private final Map<Long, CompoundTag> areaPoi = new HashMap<>();
	/** Points of interest outside the area, read as needed; null held for a chunk with none. */
	private final Map<Long, CompoundTag> outsidePoi = new HashMap<>();
	private final Set<Long> outsidePoiChanged = new HashSet<>();
	private int villagersGone, released, kept, forgotten;

	private Rewind(Area area, Path target, Path source, ToIntFunction<String> maxTickets, Path staging) {
		this.area = area;
		this.target = target;
		this.source = source;
		this.maxTickets = maxTickets;
		this.changes = new Transaction(staging.resolve("write"));
		this.reading = new Transaction(staging.resolve("unused"));
	}

	/**
	 * Applies a job to the dimension saved in {@code target}: with no {@code source} the area's chunks
	 * are removed, otherwise they become the chunks saved in {@code source}, a dimension folder of
	 * another copy of the world. {@code maxTickets} gives each point of interest type's ticket count.
	 * {@code staging} must be on the same disk as the world.
	 */
	public static Result apply(Area area, Path target, Path source, ToIntFunction<String> maxTickets, Path staging) throws IOException {
		Rewind rewind = new Rewind(area, target, source, maxTickets, staging);
		try {
			return rewind.run();
		} finally {
			rewind.reading.close();
			rewind.changes.cleanUp();
		}
	}

	private Result run() throws IOException {
		Path region = target.resolve("region"), entities = target.resolve("entities"), poi = target.resolve("poi");
		List<Claim> leaving = new ArrayList<>();
		Map<Long, CompoundTag> arriving = new HashMap<>();

		for (int x = area.minChunkX; x <= area.maxChunkX; x++) {
			for (int z = area.minChunkZ; z <= area.maxChunkZ; z++) {
				replace(region, x, z);

				CompoundTag old = changes.region(entities, x, z).read(x, z);
				if (old != null) {
					forEachEntity(old, entity -> {
						List<Claim> held = claims(entity);
						if (!held.isEmpty()) villagersGone++;
						for (Claim claim : held) if (!inArea(claim)) leaving.add(claim);
					});
				}
				RegionFile.Chunk incoming = replace(entities, x, z);
				if (incoming != null) arriving.put(key(x, z), RegionFile.parse(incoming));

				RegionFile.Chunk places = replace(poi, x, z);
				if (places != null) {
					CompoundTag tag = RegionFile.parse(places);
					forEachRecord(tag, record -> record.putInt("free_tickets", max(record)));
					areaPoi.put(key(x, z), tag);
				}
			}
		}

		for (Claim claim : leaving) {
			CompoundTag record = record(claim.pos);
			if (record == null) continue;
			int free = record.getIntOr("free_tickets", 0);
			if (free < max(record)) {
				record.putInt("free_tickets", free + 1);
				outsidePoiChanged.add(chunkOf(claim.pos));
				released++;
			}
		}

		for (Map.Entry<Long, CompoundTag> chunk : arriving.entrySet()) {
			boolean[] changed = {false};
			forEachEntity(chunk.getValue(), entity -> {
				for (Claim claim : claims(entity)) changed[0] |= !take(claim);
			});
			if (changed[0]) changes.region(entities, chunkX(chunk.getKey()), chunkZ(chunk.getKey())).write(chunkX(chunk.getKey()), chunkZ(chunk.getKey()), chunk.getValue());
		}

		for (int x = area.minChunkX - RING; x <= area.maxChunkX + RING; x++) {
			for (int z = area.minChunkZ - RING; z <= area.maxChunkZ + RING; z++) {
				if (area.contains(x, z)) continue;
				RegionFile file = changes.region(entities, x, z);
				if (!file.has(x, z)) continue;
				CompoundTag near = file.read(x, z);
				boolean[] changed = {false};
				forEachEntity(near, entity -> {
					for (Claim claim : claims(entity)) if (inArea(claim)) changed[0] |= !take(claim);
				});
				if (changed[0]) file.write(x, z, near);
			}
		}

		for (Map.Entry<Long, CompoundTag> chunk : areaPoi.entrySet()) {
			int x = chunkX(chunk.getKey()), z = chunkZ(chunk.getKey());
			changes.region(poi, x, z).write(x, z, chunk.getValue());
		}
		for (long chunk : outsidePoiChanged) {
			int x = chunkX(chunk), z = chunkZ(chunk);
			changes.region(poi, x, z).write(x, z, outsidePoi.get(chunk));
		}

		int files = changes.commit();
		return new Result(area.chunkCount(), villagersGone, released, kept, forgotten, files);
	}

	/** Puts the source's chunk in place of the target's, or takes the target's away; returns what went in. */
	private RegionFile.Chunk replace(Path folder, int x, int z) throws IOException {
		RegionFile.Chunk incoming = null;
		if (source != null) {
			incoming = reading.region(source.resolve(folder.getFileName().toString()), x, z).get(x, z);
		}
		RegionFile file = changes.region(folder, x, z);
		if (incoming != null) file.put(x, z, incoming);
		else file.remove(x, z);
		return incoming;
	}

	/** Takes a ticket for a claim, or makes its holder forget it; true if the claim stands. */
	private boolean take(Claim claim) {
		CompoundTag record = record(claim.pos);
		int free = record == null ? 0 : record.getIntOr("free_tickets", 0);
		if (free > 0) {
			record.putInt("free_tickets", free - 1);
			if (!inArea(claim)) outsidePoiChanged.add(chunkOf(claim.pos));
			kept++;
			return true;
		}
		claim.memories.remove(claim.memory);
		forgotten++;
		return false;
	}

	private CompoundTag record(int[] pos) {
		long chunk = chunkOf(pos);
		int x = chunkX(chunk), z = chunkZ(chunk);
		CompoundTag tag;
		if (area.contains(x, z)) {
			tag = areaPoi.get(chunk);
		} else {
			if (!outsidePoi.containsKey(chunk)) {
				try {
					outsidePoi.put(chunk, changes.region(target.resolve("poi"), x, z).read(x, z));
				} catch (IOException e) {
					throw new java.io.UncheckedIOException(e);
				}
			}
			tag = outsidePoi.get(chunk);
		}
		if (tag == null) return null;
		CompoundTag section = tag.getCompoundOrEmpty("Sections").getCompoundOrEmpty(Integer.toString(Math.floorDiv(pos[1], 16)));
		for (Tag entry : section.getListOrEmpty("Records")) {
			if (entry instanceof CompoundTag record && Arrays.equals(record.getIntArray("pos").orElse(null), pos)) return record;
		}
		return null;
	}

	private int max(CompoundTag record) {
		int max = maxTickets.applyAsInt(record.getStringOr("type", ""));
		return max >= 0 ? max : Math.max(1, record.getIntOr("free_tickets", 0));
	}

	/** One held place: which memory of which entity, and where it points. */
	private record Claim(CompoundTag memories, String memory, int[] pos) {}

	private List<Claim> claims(CompoundTag entity) {
		List<Claim> claims = new ArrayList<>();
		CompoundTag memories = entity.getCompoundOrEmpty("Brain").getCompoundOrEmpty("memories");
		for (String memory : CLAIMS) {
			CompoundTag value = memories.getCompoundOrEmpty(memory).getCompoundOrEmpty("value");
			int[] pos = value.getIntArray("pos").orElse(null);
			if (pos == null || pos.length != 3 || !area.dimension.equals(value.getStringOr("dimension", ""))) continue;
			claims.add(new Claim(memories, memory, pos));
		}
		return claims;
	}

	private boolean inArea(Claim claim) {
		return area.contains(Math.floorDiv(claim.pos[0], 16), Math.floorDiv(claim.pos[2], 16));
	}

	/** Every entity in an entity chunk, riders included. */
	static void forEachEntity(CompoundTag chunk, Consumer<CompoundTag> visit) {
		for (Tag entity : chunk.getListOrEmpty("Entities")) visitEntity(entity, visit);
	}

	private static void visitEntity(Tag tag, Consumer<CompoundTag> visit) {
		if (!(tag instanceof CompoundTag entity)) return;
		visit.accept(entity);
		ListTag passengers = entity.getListOrEmpty("Passengers");
		for (Tag passenger : passengers) visitEntity(passenger, visit);
	}

	static void forEachRecord(CompoundTag poiChunk, Consumer<CompoundTag> visit) {
		CompoundTag sections = poiChunk.getCompoundOrEmpty("Sections");
		for (String y : sections.keySet()) {
			for (Tag entry : sections.getCompoundOrEmpty(y).getListOrEmpty("Records")) {
				if (entry instanceof CompoundTag record) visit.accept(record);
			}
		}
	}

	static long key(int x, int z) {
		return (long) x << 32 | z & 0xFFFFFFFFL;
	}

	static int chunkX(long key) {
		return (int) (key >> 32);
	}

	static int chunkZ(long key) {
		return (int) key;
	}

	private static long chunkOf(int[] pos) {
		return key(Math.floorDiv(pos[0], 16), Math.floorDiv(pos[2], 16));
	}
}
