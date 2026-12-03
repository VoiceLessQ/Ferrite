package me.apika.apikaprobe.worldgen;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

import me.apika.apikaprobe.bridge.Ferrite;
import me.apika.apikaprobe.mixin.BeardifierAccessor;

import net.minecraft.world.level.levelgen.Beardifier;
import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.TerrainAdjustment;
import net.minecraft.world.level.levelgen.structure.pools.JigsawJunction;

// The Beardifier volume as one walk per piece over its reach, added in vanilla's order; default auto (-Dferrite.beardwalk=off|on|auto).
public final class BeardRegions {

	private BeardRegions() {}

	// Set by FerriteMixinPlugin when another mod mixes into the Beardifier; auto then stays off.
	private static final String YIELD = System.getProperty("ferrite.beardwalk.yield");
	private static final String MODE = System.getProperty("ferrite.beardwalk", "auto");

	public static volatile boolean enabled = "on".equals(MODE) || ("auto".equals(MODE) && YIELD == null);

	// 1 in N volumes also replay vanilla's per-point sum over the whole loop region and compare; 0 disables.
	public static volatile int oracleRate = Integer.getInteger("ferrite.beardwalk.oracle", 64);

	// Every nonzero term lies within 11 blocks of its piece box, ground level or junction, so 12 never drops one.
	private static final int REACH = 12;

	private static final LongAdder volumes = new LongAdder();
	private static final LongAdder walked = new LongAdder();
	private static final LongAdder scanned = new LongAdder();
	private static final LongAdder oracleVolumes = new LongAdder();
	private static final LongAdder mismatches = new LongAdder();
	private static final AtomicLong callCount = new AtomicLong();
	private static final AtomicInteger logged = new AtomicInteger();

	// Skipped terms are exactly +0.0F or -0.0F, and a sum that starts at +0.0F is never -0.0F, so dropping them keeps every bit.
	public static boolean sampleVolume(Beardifier beardifier, DensityBuffer out, DensityVolume volume) {
		if (!enabled) return false;
		BeardifierAccessor beard = (BeardifierAccessor) beardifier;
		BoundingBox box = beard.ferrite$affectedBox();
		out.fill(0.0F);
		volumes.increment();
		if (box == null || !volume.intersects(box)) return true;
		int minX = Math.floorDiv(Math.max(0, box.minX() - volume.minBlockX()), volume.stepBlockX());
		int minY = Math.floorDiv(Math.max(0, box.minY() - volume.minBlockY()), volume.stepBlockY());
		int minZ = Math.floorDiv(Math.max(0, box.minZ() - volume.minBlockZ()), volume.stepBlockZ());
		int maxX = Math.min(volume.sizeX() - 1, Math.floorDiv(box.maxX() - volume.minBlockX(), volume.stepBlockX()));
		int maxY = Math.min(volume.sizeY() - 1, Math.floorDiv(box.maxY() - volume.minBlockY(), volume.stepBlockY()));
		int maxZ = Math.min(volume.sizeZ() - 1, Math.floorDiv(box.maxZ() - volume.minBlockZ(), volume.stepBlockZ()));
		List<Beardifier.Rigid> pieces = beard.ferrite$pieces();
		List<JigsawJunction> junctions = beard.ferrite$junctions();
		long work = 0;
		for (Beardifier.Rigid rigid : pieces) {
			TerrainAdjustment adjustment = rigid.terrainAdjustment();
			if (adjustment == TerrainAdjustment.NONE) continue;
			BoundingBox b = rigid.box();
			int groundY = b.minY() + rigid.groundLevelDelta();
			int x0 = Math.max(minX, first(b.minX() - REACH, volume.minBlockX(), volume.stepBlockX()));
			int x1 = Math.min(maxX, last(b.maxX() + REACH, volume.minBlockX(), volume.stepBlockX()));
			int y0 = Math.max(minY, first(Math.min(b.minY(), groundY) - REACH, volume.minBlockY(), volume.stepBlockY()));
			int y1 = Math.min(maxY, last(Math.max(b.maxY(), groundY) + REACH, volume.minBlockY(), volume.stepBlockY()));
			int z0 = Math.max(minZ, first(b.minZ() - REACH, volume.minBlockZ(), volume.stepBlockZ()));
			int z1 = Math.min(maxZ, last(b.maxZ() + REACH, volume.minBlockZ(), volume.stepBlockZ()));
			for (int z = z0; z <= z1; z++) {
				int blockZ = volume.blockZ(z);
				for (int x = x0; x <= x1; x++) {
					int blockX = volume.blockX(x);
					for (int y = y0; y <= y1; y++) {
						out.addTo(volume.indexUnchecked(x, y, z), piece(adjustment, b, groundY, blockX, volume.blockY(y), blockZ));
					}
				}
			}
			work += span(x0, x1) * span(y0, y1) * span(z0, z1);
		}
		for (JigsawJunction junction : junctions) {
			int jx = junction.getSourceX();
			int jy = junction.getSourceGroundY();
			int jz = junction.getSourceZ();
			int x0 = Math.max(minX, first(jx - REACH, volume.minBlockX(), volume.stepBlockX()));
			int x1 = Math.min(maxX, last(jx + REACH, volume.minBlockX(), volume.stepBlockX()));
			int y0 = Math.max(minY, first(jy - REACH, volume.minBlockY(), volume.stepBlockY()));
			int y1 = Math.min(maxY, last(jy + REACH, volume.minBlockY(), volume.stepBlockY()));
			int z0 = Math.max(minZ, first(jz - REACH, volume.minBlockZ(), volume.stepBlockZ()));
			int z1 = Math.min(maxZ, last(jz + REACH, volume.minBlockZ(), volume.stepBlockZ()));
			for (int z = z0; z <= z1; z++) {
				int dz = volume.blockZ(z) - jz;
				for (int x = x0; x <= x1; x++) {
					int dx = volume.blockX(x) - jx;
					for (int y = y0; y <= y1; y++) {
						int dy = volume.blockY(y) - jy;
						out.addTo(volume.indexUnchecked(x, y, z), BeardifierAccessor.ferrite$beard(dx, dy, dz, dy) * 0.4F);
					}
				}
			}
			work += span(x0, x1) * span(y0, y1) * span(z0, z1);
		}
		walked.add(work);
		scanned.add(span(minX, maxX) * span(minY, maxY) * span(minZ, maxZ) * (pieces.size() + junctions.size()));
		int rate = oracleRate;
		if (rate > 0 && callCount.incrementAndGet() % rate == 0) {
			check(beard, out, volume, minX, maxX, minY, maxY, minZ, maxZ);
		}
		return true;
	}

	// One term of Beardifier.sampleValueUnchecked's piece loop, as vanilla writes it.
	private static float piece(TerrainAdjustment adjustment, BoundingBox box, int groundY, int blockX, int blockY, int blockZ) {
		int dx = Math.max(0, Math.max(box.minX() - blockX, blockX - box.maxX()));
		int dz = Math.max(0, Math.max(box.minZ() - blockZ, blockZ - box.maxZ()));
		int dyToGround = blockY - groundY;
		int dy = switch (adjustment) {
			case NONE -> 0;
			case BURY, BEARD_THIN -> dyToGround;
			case BEARD_BOX -> Math.max(0, Math.max(groundY - blockY, blockY - box.maxY()));
			case ENCAPSULATE -> Math.max(0, Math.max(box.minY() - blockY, blockY - box.maxY()));
		};
		return switch (adjustment) {
			case NONE -> 0.0F;
			case BURY -> BeardifierAccessor.ferrite$bury(dx, dy / 2.0F, dz);
			case BEARD_THIN, BEARD_BOX -> BeardifierAccessor.ferrite$beard(dx, dy, dz, dyToGround) * 0.8F;
			case ENCAPSULATE -> BeardifierAccessor.ferrite$bury(dx / 2.0F, dy / 2.0F, dz / 2.0F) * 0.8F;
		};
	}

	// Vanilla's per-point sum over every point it would have visited, compared bit for bit.
	private static void check(BeardifierAccessor beard, DensityBuffer out, DensityVolume volume,
			int minX, int maxX, int minY, int maxY, int minZ, int maxZ) {
		oracleVolumes.increment();
		for (int z = minZ; z <= maxZ; z++) {
			int blockZ = volume.blockZ(z);
			for (int x = minX; x <= maxX; x++) {
				int blockX = volume.blockX(x);
				for (int y = minY; y <= maxY; y++) {
					int blockY = volume.blockY(y);
					float ours = out.get(volume.indexUnchecked(x, y, z));
					float vanilla = beard.ferrite$sampleValueUnchecked(blockX, blockY, blockZ);
					if (Float.floatToRawIntBits(ours) != Float.floatToRawIntBits(vanilla)) {
						mismatches.increment();
						if (enabled) {
							enabled = false;
							me.apika.apikaprobe.bridge.FailSafe.report("beard walk", "oracle mismatch");
						}
						if (logged.incrementAndGet() <= 20) {
							Ferrite.LOGGER.warn("[ferrite/beard] MISMATCH at {} {} {}: ours={} vanilla={}", blockX, blockY, blockZ, ours, vanilla);
						}
						return;
					}
				}
			}
		}
	}

	// First index whose block is at or above blockMin.
	private static int first(int blockMin, int volumeMin, int step) {
		return Math.ceilDiv(blockMin - volumeMin, step);
	}

	// Last index whose block is at or below blockMax.
	private static int last(int blockMax, int volumeMin, int step) {
		return Math.floorDiv(blockMax - volumeMin, step);
	}

	private static long span(int lo, int hi) {
		return hi < lo ? 0 : hi - lo + 1;
	}

	public static long oracleChecks() {
		return oracleVolumes.sum();
	}

	public static long mismatchCount() {
		return mismatches.sum();
	}

	public static String report() {
		return String.format("[ferrite/beard] mode=%s%s oracle=1/%d | volumes=%d terms walked=%d vanilla would scan=%d"
				+ " | oracle: %d volumes %d mismatch",
				enabled ? "on" : "off", YIELD == null ? "" : " (yields to a mixin in " + YIELD + ")", oracleRate,
				volumes.sum(), walked.sum(), scanned.sum(), oracleVolumes.sum(), mismatches.sum());
	}

	public static void reset() {
		volumes.reset();
		walked.reset();
		scanned.reset();
		oracleVolumes.reset();
		mismatches.reset();
		logged.set(0);
	}
}
