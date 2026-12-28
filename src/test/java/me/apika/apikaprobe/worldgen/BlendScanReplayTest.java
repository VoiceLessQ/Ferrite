package me.apika.apikaprobe.worldgen;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.BitSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.storage.IOWorker;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BlendScanReplayTest {

	@BeforeAll
	static void bootstrap() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}

	@Test
	void replayGivesUpWhenTheWorldClosesUnderIt(@TempDir Path dir) throws Exception {
		IOWorker worker = new IOWorker(new RegionStorageInfo("test", Level.OVERWORLD, "chunk"), dir, false) {};
		worker.close();
		long checks = BlendScan.oracleChecks();
		AtomicBoolean shutdown = new AtomicBoolean();
		CompletableFuture<Void> replay = BlendScan.replay(worker, shutdown, tag -> false, 0, 0, new BitSet());
		Thread.sleep(200);
		shutdown.set(true);
		replay.get(10, TimeUnit.SECONDS);
		assertEquals(checks, BlendScan.oracleChecks());
	}

	@Test
	void replayOfAnEmptyRegionAgrees(@TempDir Path dir) throws Exception {
		try (IOWorker worker = new IOWorker(new RegionStorageInfo("test", Level.OVERWORLD, "chunk"), dir, false) {}) {
			long checks = BlendScan.oracleChecks();
			long mismatches = BlendScan.mismatchCount();
			BlendScan.replay(worker, new AtomicBoolean(), tag -> false, 0, 0, new BitSet()).get(30, TimeUnit.SECONDS);
			assertEquals(checks + 1, BlendScan.oracleChecks());
			assertEquals(mismatches, BlendScan.mismatchCount());
		}
	}
}
