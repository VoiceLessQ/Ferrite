package me.apika.apikaprobe.monitor;

import me.apika.apikaprobe.bridge.Ferrite;

import java.util.HashMap;
import java.util.UUID;

import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.Registry;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.gamerules.GameRules;

/**
 * Movement-predictive chunk pre-generation.
 *
 * Every server tick, for each player with non-trivial horizontal speed,
 * extrapolate position along the movement vector to land just outside
 * vanilla's view-distance radius, and submit a ticket for that chunk via
 * vanilla's public API. Vanilla's scheduler runs the generation on its
 * worker pool; we just race it to submission so the chunk is warm by
 * the time the player's own ticket requests it.
 *
 * Velocity is derived from per-tick position deltas, not
 * `Entity.getVelocity()` — player motion is client-authoritative and the
 * server's velocity field stays near-zero in practice.
 *
 * Self-tuning: lookahead distance is `(viewDistance + 3) * 16` blocks,
 * pulled from the server's current player view distance. Lookahead
 * *ticks* are then that distance divided by current speed, capped at
 * MAX_LOOKAHEAD_TICKS so nearly-idle players don't extrapolate hundreds
 * of blocks out along a stale direction.
 *
 * Phase 1 is vanilla-ticket-only — no mixin, no Rust. Monitor at
 * [PreChunkMonitor] tracks submission count, inside-view-dist skips, and
 * completion lead times.
 */
public final class PreChunkDispatcher {

	public static volatile boolean ENABLED = true;

	private static final int MAX_PER_TICK = 4;
	private static final int DEDUPE_TICKS = 20;
	private static final int RADIUS = 0;
	private static final int MAX_LOOKAHEAD_TICKS = 200;
	private static final int VIEW_DISTANCE_MARGIN = 16;
	private static final double MIN_SPEED = 0.05;

	private static TicketType ticketType;

	private static final Long2LongOpenHashMap LAST_SUBMIT = new Long2LongOpenHashMap();
	private static final HashMap<UUID, double[]> LAST_POS = new HashMap<>();

	private PreChunkDispatcher() {}

	public static void register() {
		ticketType = Registry.register(
				BuiltInRegistries.TICKET_TYPE,
				Identifier.fromNamespaceAndPath(Ferrite.MOD_ID, "prechunk"),
				new TicketType(80L, TicketType.FLAG_LOADING));
		ServerTickEvents.END_SERVER_TICK.register(PreChunkDispatcher::onTick);
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> reset());
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) ->
				LAST_POS.remove(handler.getPlayer().getUUID()));
	}

	static int currentViewDistance(MinecraftServer server) {
		return server.getPlayerList().getViewDistance();
	}

	private static void onTick(MinecraftServer server) {
		if (!ENABLED) return;
		int budget = MAX_PER_TICK;
		long now = server.getTickCount();
		int viewDistance = currentViewDistance(server);
		double targetBlocks = (viewDistance + VIEW_DISTANCE_MARGIN) * 16.0;
		PreChunkMonitor.recordViewDistance(viewDistance);

		for (ServerLevel world : server.getAllLevels()) {
			boolean spectatorsGenerate = world.getGameRules().get(GameRules.SPECTATORS_GENERATE_CHUNKS);
			for (ServerPlayer player : world.players()) {
				if (budget <= 0) return;
				if (player.isSpectator() && !spectatorsGenerate) continue;
				ChunkPos target = predict(player, targetBlocks);
				if (target == null) continue;

				long key = target.pack();
				if (submittedRecently(key, now)) {
					PreChunkMonitor.onDedupeSkipped();
					continue;
				}

				submit(world, target, now);
				budget--;
			}
		}

		if (LAST_SUBMIT.size() > 1024) {
			LAST_SUBMIT.long2LongEntrySet().removeIf(e -> now - e.getLongValue() > 200L);
		}
	}

	// Records the request unless the same chunk was asked for within DEDUPE_TICKS.
	static boolean submittedRecently(long key, long now) {
		long last = LAST_SUBMIT.getOrDefault(key, 0L);
		if (last != 0L && now - last < DEDUPE_TICKS) return true;
		LAST_SUBMIT.put(key, now);
		return false;
	}

	// Tick counts restart with the next world.
	static void reset() {
		LAST_SUBMIT.clear();
		LAST_POS.clear();
	}

	private static ChunkPos predict(ServerPlayer player, double targetBlocks) {
		UUID id = player.getUUID();
		double cx = player.getX();
		double cz = player.getZ();
		double[] last = LAST_POS.put(id, new double[]{cx, cz});

		if (last == null) return null;

		double dx = cx - last[0];
		double dz = cz - last[1];
		double speed = Math.hypot(dx, dz);
		if (speed < MIN_SPEED) return null;

		double lookahead = Math.min(targetBlocks / speed, MAX_LOOKAHEAD_TICKS);
		double x = cx + dx * lookahead;
		double z = cz + dz * lookahead;
		return new ChunkPos(((int) Math.floor(x)) >> 4, ((int) Math.floor(z)) >> 4);
	}

	private static void submit(ServerLevel world, ChunkPos pos, long submitTick) {
		PreChunkMonitor.onSubmit();
		world.getChunkSource()
				.addTicketAndLoadWithRadius(ticketType, pos, RADIUS)
				.thenAccept(ignored -> {
					long leadTicks = world.getServer().getTickCount() - submitTick;
					PreChunkMonitor.onLoaded(leadTicks);
				});
	}
}
