package justfatlard.area_rewind;

/** A marked area: whole chunks in one dimension, kept by name. Bounds are chunk coordinates, inclusive. */
public final class Area {
	public String name;
	public String dimension;
	public int minChunkX;
	public int minChunkZ;
	public int maxChunkX;
	public int maxChunkZ;
	public String markedBy;
	public long markedAt;

	Area() {}

	public Area(String name, String dimension, int chunkX1, int chunkZ1, int chunkX2, int chunkZ2, String markedBy, long markedAt) {
		this.name = name;
		this.dimension = dimension;
		this.minChunkX = Math.min(chunkX1, chunkX2);
		this.minChunkZ = Math.min(chunkZ1, chunkZ2);
		this.maxChunkX = Math.max(chunkX1, chunkX2);
		this.maxChunkZ = Math.max(chunkZ1, chunkZ2);
		this.markedBy = markedBy;
		this.markedAt = markedAt;
	}

	public Area copy() {
		return new Area(name, dimension, minChunkX, minChunkZ, maxChunkX, maxChunkZ, markedBy, markedAt);
	}

	public boolean contains(int chunkX, int chunkZ) {
		return chunkX >= minChunkX && chunkX <= maxChunkX && chunkZ >= minChunkZ && chunkZ <= maxChunkZ;
	}

	public long chunkCount() {
		return (long) (maxChunkX - minChunkX + 1) * (maxChunkZ - minChunkZ + 1);
	}

	public String describe() {
		long chunks = chunkCount();
		return "chunks " + minChunkX + ", " + minChunkZ + " to " + maxChunkX + ", " + maxChunkZ
			+ " (" + (maxChunkX - minChunkX + 1) + " by " + (maxChunkZ - minChunkZ + 1) + ", " + chunks + (chunks == 1 ? " chunk" : " chunks") + ")"
			+ ", blocks " + minChunkX * 16 + ", " + minChunkZ * 16 + " to " + (maxChunkX * 16 + 15) + ", " + (maxChunkZ * 16 + 15)
			+ " in " + dimension;
	}
}
