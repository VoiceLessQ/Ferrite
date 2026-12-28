package me.apika.apikaprobe.spatial;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.hurtingprojectile.windcharge.AbstractWindCharge;

/**
 * Caller-side skip for getEntityCollisions: the walk only ever accepts
 * hard-collidable entities (in vanilla boat, shulker, happy ghast), so when a
 * level holds none of those, the correct result is the empty list and the
 * per-entity walk is skipped outright (LOCAL_DESIGN "caller-side query
 * avoidance": 87% of farm queries are this shape).
 *
 * Count is per-level and type-based (conservative overcount: a dead
 * shulker still counts). Skip requires BOTH the count at zero AND a
 * source whose canCollideWith is not widened (boats and minecarts also
 * accept pushables, so they always walk). Both sets are read from the
 * class, so overrides in other mods count. A mixin into Entity itself is
 * the residual risk; the oracle samples eligible queries, runs the
 * vanilla walk, and logs any non-empty result.
 */
public final class ColliderSkip {
	private ColliderSkip() {}

	/** Master switch: default on since 0.7.2; kill with -Dferrite.entityquery.colliderskip=false. */
	public static volatile boolean ENABLED = !"false".equals(System.getProperty("ferrite.entityquery.colliderskip"));

	/** First mismatch or native error: off until restart, vanilla runs. */
	public static void tripOff(String reason) {
		if (!ENABLED) return;
		ENABLED = false;
		me.apika.apikaprobe.bridge.FailSafe.report("collider skip", reason);
	}


	/** Oracle: sample 1 in N eligible queries with the vanilla walk; 0 disables. */
	public static final int ORACLE_RATE = Integer.getInteger("ferrite.entityquery.colliderskip.oracle", 16);

	private static final Map<ServerLevel, AtomicInteger> COUNTS = new ConcurrentHashMap<>();

	// Server-thread counters, drained by EntityQueryMonitor's 5 s report.
	public static long eligible;
	public static long skipped;
	public static long oracleWalks;
	public static final AtomicLong oracleNonEmpty = new AtomicLong();
	public static int sampleCounter;

	public static void register() {
		ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
			if (isHardCollider(entity)) COUNTS.computeIfAbsent(level, l -> new AtomicInteger()).incrementAndGet();
		});
		ServerEntityEvents.ENTITY_UNLOAD.register((entity, level) -> {
			if (isHardCollider(entity)) {
				AtomicInteger c = COUNTS.get(level);
				if (c != null) c.decrementAndGet();
			}
		});
		ServerLevelEvents.UNLOAD.register((server, level) -> COUNTS.remove(level));
	}

	/** Types whose canBeCollidedWith can return true: any override, so solid entities of other mods count too. */
	public static boolean isHardCollider(Entity entity) {
		return HARD.get(entity.getClass());
	}

	/** Sources whose canCollideWith may accept more than hard colliders; the wind charge override only accepts less. */
	public static boolean isWideningSource(Entity source) {
		return WIDENING.get(source.getClass());
	}

	static final ClassValue<Boolean> HARD = new ClassValue<>() {
		@Override
		protected Boolean computeValue(Class<?> type) {
			return declaringClass(type, "canBeCollidedWith") != Entity.class;
		}
	};

	static final ClassValue<Boolean> WIDENING = new ClassValue<>() {
		@Override
		protected Boolean computeValue(Class<?> type) {
			Class<?> declaring = declaringClass(type, "canCollideWith");
			return declaring != Entity.class && declaring != AbstractWindCharge.class;
		}
	};

	// Null when the class cannot be inspected; both callers then leave the query to vanilla.
	private static Class<?> declaringClass(Class<?> type, String method) {
		try {
			return type.getMethod(method, Entity.class).getDeclaringClass();
		} catch (NoSuchMethodException | LinkageError e) {
			return null;
		}
	}

	public static boolean levelHasHardColliders(ServerLevel level) {
		AtomicInteger c = COUNTS.get(level);
		return c != null && c.get() > 0;
	}

	public static int count(ServerLevel level) {
		AtomicInteger c = COUNTS.get(level);
		return c == null ? 0 : c.get();
	}
}
