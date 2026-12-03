package me.apika.apikaprobe.worldgen.chunk;

// Request order for pregen. RING suits small areas; BLOCK keeps the band of half-built chunks small on large ones; SCAN and DIAG are A/B experiments.
public enum ChunkOrder {
	RING, SCAN, DIAG, BLOCK;

	// Chunks per block side; the half-built band around one block is about 1,900 chunks.
	static final int BLOCK_SIDE = 32;

	// Past this radius the ring order keeps too many half-built chunks loaded.
	public static ChunkOrder forRadius(int radius) {
		return radius > 40 ? BLOCK : RING;
	}

	public static ChunkOrder parse(String s) {
		for (ChunkOrder o : values()) if (o.name().equalsIgnoreCase(s)) return o;
		return null;
	}

	// Flat (x, z) pairs for the whole square in this order; RING is handled by the iterator itself.
	int[] sequence(int centerX, int centerZ, int radius) {
		int d = 2 * radius + 1;
		int[] seq = new int[d * d * 2];
		int i = 0;
		switch (this) {
			case SCAN -> {
				for (int row = 0; row < d; row++) {
					for (int col = 0; col < d; col++) {
						seq[i++] = centerX - radius + col;
						seq[i++] = centerZ - radius + row;
					}
				}
			}
			case DIAG -> {
				for (int s = 0; s <= 2 * (d - 1); s++) {
					int rowLo = Math.max(0, s - (d - 1));
					int rowHi = Math.min(d - 1, s);
					for (int row = rowLo; row <= rowHi; row++) {
						seq[i++] = centerX - radius + (s - row);
						seq[i++] = centerZ - radius + row;
					}
				}
			}
			case BLOCK -> {
				// Blocks nearest the centre first, each filled row by row.
				int n = (d + BLOCK_SIDE - 1) / BLOCK_SIDE;
				double mid = (n - 1) / 2.0;
				Integer[] blocks = new Integer[n * n];
				for (int b = 0; b < blocks.length; b++) blocks[b] = b;
				java.util.Arrays.sort(blocks, java.util.Comparator
						.<Integer>comparingDouble(b -> Math.max(Math.abs(b % n - mid), Math.abs(b / n - mid)))
						.thenComparingDouble(b -> Math.atan2(b / n - mid, b % n - mid)));
				for (int b : blocks) {
					int col0 = (b % n) * BLOCK_SIDE;
					int row0 = (b / n) * BLOCK_SIDE;
					for (int row = row0; row < Math.min(d, row0 + BLOCK_SIDE); row++) {
						for (int col = col0; col < Math.min(d, col0 + BLOCK_SIDE); col++) {
							seq[i++] = centerX - radius + col;
							seq[i++] = centerZ - radius + row;
						}
					}
				}
			}
			default -> throw new IllegalStateException("RING has no flat sequence");
		}
		return seq;
	}
}
