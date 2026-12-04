package me.apika.apikaprobe.worldgen;

import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import me.apika.apikaprobe.bridge.Ferrite;

import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

/** Runs throwaway terrain chunks in memory so world creation starts on warm code. Off by default. */
public final class CreateWarmup {
	private CreateWarmup() {}

	public static final boolean ENABLED = "on".equals(System.getProperty("ferrite.createWarmup", "off"));
	private static final int CHUNKS = Integer.getInteger("ferrite.createWarmup.chunks", 128);
	// Chunks sit far apart so the code sees ocean, land and mountains.
	private static final int STRIDE = Integer.getInteger("ferrite.createWarmup.stride", 41);
	private static final long SEED = 0x46657272697465L;
	private static final AtomicBoolean STARTED = new AtomicBoolean();
	public static volatile boolean done = !ENABLED;

	public static void start(RegistryAccess registries, ChunkGenerator generator) {
		if (!ENABLED || !(generator instanceof NoiseBasedChunkGenerator noise) || !STARTED.compareAndSet(false, true)) return;
		long t0 = System.nanoTime();
		try {
			NoiseGeneratorSettings settings = noise.generatorSettings().value();
			RandomState randomState = RandomState.create(registries.lookupOrThrow(Registries.NOISE), SEED, settings);
			int minY = settings.noiseSettings().minY();
			int h = settings.noiseSettings().height();
			// One stand-in class: three made the real world skip a recompile but slowed surface building for good.
			LevelHeightAccessor height = LevelHeightAccessor.create(minY, h);
			PalettedContainerFactory containers = PalettedContainerFactory.create(registries);
			StructureManager structures = new StructureManager(null, null, null) {
				@Override
				public List<StructureStart> startsForStructure(int sectionX, int sectionZ, Predicate<Structure> matcher) {
					return List.of();
				}
			};
			int side = (int) Math.ceil(Math.sqrt(CHUNKS));
			CompletableFuture<?>[] all = new CompletableFuture<?>[CHUNKS];
			for (int i = 0; i < CHUNKS; i++) {
				ProtoChunk chunk = new ProtoChunk(new ChunkPos((i % side) * STRIDE, (i / side) * STRIDE), UpgradeData.EMPTY, height, containers, null);
				all[i] = noise.createBiomes(randomState, Blender.empty(), structures, chunk).thenCompose(c -> terrain(noise, randomState, structures, c));
			}
			CompletableFuture.allOf(all).whenComplete((v, e) -> {
				done = true;
				if (e != null) Ferrite.LOGGER.warn("[ferrite] create warm-up stopped early: {}", e.toString());
				else Ferrite.LOGGER.info("[ferrite] create warm-up: {} chunks in {} ms", CHUNKS, (System.nanoTime() - t0) / 1_000_000);
			});
		} catch (Throwable t) {
			done = true;
			Ferrite.LOGGER.warn("[ferrite] create warm-up skipped: {}", t.toString());
		}
	}

	private static CompletableFuture<ChunkAccess> terrain(NoiseBasedChunkGenerator noise, RandomState randomState, StructureManager structures, ChunkAccess chunk) {
		// ProtoChunk refuses biome reads below this status.
		((ProtoChunk) chunk).setPersistedStatus(ChunkStatus.BIOMES);
		Set<Holder<Biome>> biomes = new ObjectOpenHashSet<>();
		chunk.collectBiomesInPalette(biomes);
		BiomeManager biomeManager = new BiomeManager(chunk::getNoiseBiome, BiomeManager.obfuscateSeed(SEED));
		return noise.buildTerrain(chunk, Blender.empty(), randomState, structures, biomeManager, null, biomes);
	}
}
