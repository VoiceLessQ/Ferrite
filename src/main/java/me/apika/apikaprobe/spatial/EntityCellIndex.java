package me.apika.apikaprobe.spatial;

import net.minecraft.util.Mth;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Flags and counters for the entity spatial-query position filter.
 *
 * Design (LOCAL_DESIGN "Entity spatial query index"): per-entity cached
 * packed position, updated on the section-manager onMove callbacks, lets
 * EntitySection.getEntities skip non-candidates on int compares before
 * paying the bounding-box intersect and consumer call. Iteration stays in
 * vanilla list order; liveness and abort semantics are untouched because
 * the filter only skips entities the intersect test would reject anyway.
 *
 * The oracle runs both tests on every entity of sampled queries in one
 * pass: an entity whose box intersects but whose filter said skip is a
 * correctness bug and logs a MISMATCH.
 *
 * Counters are server-thread plain longs, drained by EntityQueryMonitor's
 * 5 s report.
 */
public final class EntityCellIndex {
	private EntityCellIndex() {}

	/** Master switch: default on since 0.7.2; kill with -Dferrite.entityquery.cache=false. */
	public static volatile boolean ENABLED = !"false".equals(System.getProperty("ferrite.entityquery.cache"));

	/** First mismatch or native error: off until restart, vanilla runs. */
	public static void tripOff(String reason) {
		if (!ENABLED) return;
		ENABLED = false;
		me.apika.apikaprobe.bridge.FailSafe.report("entity query filter", reason);
	}


	/** Oracle: sample 1 in N filtered queries; 0 disables. Default 16 while alpha. */
	public static final int ORACLE_RATE = Integer.getInteger("ferrite.entityquery.oracle", 16);

	// Server-thread counters, drained by EntityQueryMonitor.
	public static long scanned;
	public static long filteredOut;
	public static long delivered;
	public static long oracleChecks;
	public static final AtomicLong oracleMismatches = new AtomicLong();
	public static int queryCounter;
	public static long typedQueries;
	public static long typedScanned;

	/** Block coordinate of a query bound; kept far from the int limits so padding cannot overflow. */
	public static int blockBound(double v) {
		return Mth.floor(Math.clamp(v, -1.0e9, 1.0e9));
	}
}
