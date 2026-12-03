package justfatlard.area_rewind.region;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.chunk.storage.RegionFileVersion;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.Map;

/**
 * One region file (region, entities or poi), read from disk and written out whole and compacted.
 *
 * <p>The game's own region file edits in place and never gives sectors back, so a reset would leave
 * the file as large as before. This one keeps the header in memory, reads a chunk from the old file
 * only when asked, and writes every chunk it still holds into a fresh file, so removing chunks
 * shrinks the file and removing all of them removes it.
 *
 * <p>A chunk too large for its region file lives beside it in {@code c.<x>.<z>.mcc}, and the region
 * holds only its compression byte with the high bit set. {@link Chunk} always carries the data itself,
 * whichever way it was stored, and {@link #write} decides again where it goes.
 */
public final class RegionFile implements AutoCloseable {
	private static final int SECTOR = 4096;
	private static final int MAX_SECTORS = 255;
	private static final int EXTERNAL = 0x80;
	private static final int DEFLATE = RegionFileVersion.VERSION_DEFLATE.getId();

	/** A chunk as stored: its compression id and its compressed bytes, without the external flag. */
	public record Chunk(int compression, byte[] data, int timestamp) {}

	public final Path path;
	public final int regionX;
	public final int regionZ;
	private final int[] locations = new int[1024];
	private final int[] timestamps = new int[1024];
	private final Map<Integer, Chunk> replaced = new HashMap<>();
	private FileChannel channel;
	private boolean changed;

	private RegionFile(Path path, int regionX, int regionZ) {
		this.path = path;
		this.regionX = regionX;
		this.regionZ = regionZ;
	}

	/** The region file for region x, z in a folder; one that does not exist reads as holding nothing. */
	public static RegionFile open(Path folder, int regionX, int regionZ) throws IOException {
		RegionFile region = new RegionFile(folder.resolve("r." + regionX + "." + regionZ + ".mca"), regionX, regionZ);
		if (Files.isRegularFile(region.path) && Files.size(region.path) >= 2 * SECTOR) {
			region.channel = FileChannel.open(region.path, StandardOpenOption.READ);
			ByteBuffer header = ByteBuffer.allocate(2 * SECTOR);
			while (header.hasRemaining() && region.channel.read(header, header.position()) > 0) {}
			header.flip();
			for (int i = 0; i < 1024; i++) region.locations[i] = header.getInt();
			for (int i = 0; i < 1024; i++) region.timestamps[i] = header.getInt();
		}
		return region;
	}

	private int index(int chunkX, int chunkZ) {
		if (Math.floorDiv(chunkX, 32) != regionX || Math.floorDiv(chunkZ, 32) != regionZ) {
			throw new IllegalArgumentException("Chunk " + chunkX + ", " + chunkZ + " is not in region " + regionX + ", " + regionZ);
		}
		return Math.floorMod(chunkX, 32) + Math.floorMod(chunkZ, 32) * 32;
	}

	public boolean has(int chunkX, int chunkZ) {
		int index = index(chunkX, chunkZ);
		return replaced.containsKey(index) ? replaced.get(index) != null : locations[index] != 0;
	}

	/** The chunk as stored, or null if the region has none there. */
	public Chunk get(int chunkX, int chunkZ) throws IOException {
		int index = index(chunkX, chunkZ);
		if (replaced.containsKey(index)) return replaced.get(index);
		return stored(index, chunkX, chunkZ);
	}

	private Chunk stored(int index, int chunkX, int chunkZ) throws IOException {
		int location = locations[index];
		if (location == 0 || channel == null) return null;
		long offset = (long) (location >>> 8) * SECTOR;
		ByteBuffer head = ByteBuffer.allocate(5);
		readFully(head, offset);
		head.flip();
		int length = head.getInt();
		int type = head.get() & 0xFF;
		if (length <= 0 || length > (location & 0xFF) * SECTOR) {
			throw new IOException("Chunk " + chunkX + ", " + chunkZ + " in " + path + " has a broken length " + length);
		}
		if ((type & EXTERNAL) != 0) {
			Path external = external(chunkX, chunkZ);
			if (!Files.isRegularFile(external)) throw new IOException("Chunk " + chunkX + ", " + chunkZ + " is stored in " + external + ", which is missing");
			return new Chunk(type & ~EXTERNAL, Files.readAllBytes(external), timestamps[index]);
		}
		ByteBuffer data = ByteBuffer.allocate(length - 1);
		readFully(data, offset + 5);
		return new Chunk(type, data.array(), timestamps[index]);
	}

	private void readFully(ByteBuffer buffer, long position) throws IOException {
		while (buffer.hasRemaining()) {
			int read = channel.read(buffer, position + buffer.position());
			if (read < 0) throw new IOException(path + " ends early");
		}
	}

	/** The chunk's data, decompressed and parsed, or null if the region has none there. */
	public CompoundTag read(int chunkX, int chunkZ) throws IOException {
		Chunk chunk = get(chunkX, chunkZ);
		return chunk == null ? null : parse(chunk);
	}

	public static CompoundTag parse(Chunk chunk) throws IOException {
		RegionFileVersion version = RegionFileVersion.fromId(chunk.compression);
		if (version == null) throw new IOException("Unknown chunk compression " + chunk.compression);
		try (InputStream in = version.wrap(new ByteArrayInputStream(chunk.data)); DataInputStream data = new DataInputStream(in)) {
			return NbtIo.read(data, NbtAccounter.unlimitedHeap());
		}
	}

	/** Puts a chunk in as stored elsewhere, compression and all, without decoding it. */
	public void put(int chunkX, int chunkZ, Chunk chunk) {
		replaced.put(index(chunkX, chunkZ), chunk);
		changed = true;
	}

	/** Puts a chunk in from its data, compressed the way the game does by default. */
	public void write(int chunkX, int chunkZ, CompoundTag tag) throws IOException {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (OutputStream out = RegionFileVersion.VERSION_DEFLATE.wrap(bytes); DataOutputStream data = new DataOutputStream(out)) {
			NbtIo.write(tag, data);
		}
		put(chunkX, chunkZ, new Chunk(DEFLATE, bytes.toByteArray(), (int) (System.currentTimeMillis() / 1000)));
	}

	public void remove(int chunkX, int chunkZ) {
		int index = index(chunkX, chunkZ);
		if (!has(chunkX, chunkZ)) return;
		replaced.put(index, null);
		changed = true;
	}

	public boolean changed() {
		return changed;
	}

	public Path external(int chunkX, int chunkZ) {
		return path.resolveSibling("c." + chunkX + "." + chunkZ + ".mcc");
	}

	/**
	 * What committing this region does to the disk: the new region file, or none if no chunk is left,
	 * and the oversized chunks' own files to write and to delete. Nothing on disk is touched until the
	 * caller moves these into place, so a job that fails partway leaves the world as it was.
	 */
	public Plan plan(Path staging) throws IOException {
		Map<Path, byte[]> externalWrites = new HashMap<>();
		Map<Path, Boolean> externalDeletes = new HashMap<>();
		ByteArrayOutputStream body = new ByteArrayOutputStream();
		ByteBuffer header = ByteBuffer.allocate(2 * SECTOR);
		int sector = 2;
		int held = 0;
		for (int index = 0; index < 1024; index++) {
			int chunkX = regionX * 32 + index % 32, chunkZ = regionZ * 32 + index / 32;
			boolean wasExternal = wasExternal(index);
			Chunk chunk = replaced.containsKey(index) ? replaced.get(index) : stored(index, chunkX, chunkZ);
			if (chunk == null) {
				header.putInt(index * 4, 0);
				header.putInt(SECTOR + index * 4, 0);
				if (wasExternal) externalDeletes.put(external(chunkX, chunkZ), true);
				continue;
			}
			held++;
			byte[] stored;
			if (5 + chunk.data.length > MAX_SECTORS * SECTOR) {
				// Rewritten only when it changed: an untouched oversized chunk's file is already right
				if (replaced.containsKey(index) || !wasExternal) externalWrites.put(external(chunkX, chunkZ), chunk.data);
				stored = ByteBuffer.allocate(5).putInt(1).put((byte) (chunk.compression | EXTERNAL)).array();
			} else {
				if (wasExternal) externalDeletes.put(external(chunkX, chunkZ), true);
				stored = ByteBuffer.allocate(5 + chunk.data.length).putInt(chunk.data.length + 1).put((byte) chunk.compression).put(chunk.data).array();
			}
			int sectors = (stored.length + SECTOR - 1) / SECTOR;
			body.write(stored);
			body.write(new byte[sectors * SECTOR - stored.length]);
			header.putInt(index * 4, sector << 8 | sectors);
			header.putInt(SECTOR + index * 4, chunk.timestamp);
			sector += sectors;
		}
		Path written = null;
		if (held > 0) {
			Files.createDirectories(staging);
			written = staging.resolve(path.getParent().getFileName() + "." + path.getFileName());
			try (OutputStream out = Files.newOutputStream(written)) {
				out.write(header.array());
				body.writeTo(out);
			}
		}
		return new Plan(path, written, externalWrites, externalDeletes.keySet());
	}

	private boolean wasExternal(int index) throws IOException {
		int location = locations[index];
		if (location == 0 || channel == null) return false;
		ByteBuffer head = ByteBuffer.allocate(5);
		readFully(head, (long) (location >>> 8) * SECTOR);
		return (head.get(4) & EXTERNAL) != 0;
	}

	/** A region's changes, ready to move into place: {@code written} null means the region file goes. */
	public record Plan(Path target, Path written, Map<Path, byte[]> externalWrites, java.util.Set<Path> externalDeletes) {}

	@Override
	public void close() throws IOException {
		if (channel != null) channel.close();
		channel = null;
	}
}
