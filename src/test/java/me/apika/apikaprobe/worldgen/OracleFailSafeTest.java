package me.apika.apikaprobe.worldgen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class OracleFailSafeTest {

	private boolean rulesBefore;
	private int oreBefore;

	@BeforeAll
	static void bootstrap() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}

	@BeforeEach
	void save() {
		rulesBefore = RuleCompiler.enabled;
		oreBefore = OreKernel.mode;
	}

	@AfterEach
	void restore() {
		RuleCompiler.enabled = rulesBefore;
		OreKernel.mode = oreBefore;
	}

	@Test
	void ruleMismatchTurnsTheCompilerOffAndKeepsVanillaState() {
		RuleCompiler.enabled = true;
		BlockState vanilla = Blocks.STONE.defaultBlockState();
		BlockState compiled = Blocks.DIRT.defaultBlockState();
		RuleCompiler.Oracle oracle = new RuleCompiler.Oracle((x, y, z) -> compiled, (x, y, z) -> vanilla);

		assertSame(vanilla, oracle.tryApply(0, 64, 0));
		assertFalse(RuleCompiler.enabled);
	}

	@Test
	void ruleAgreementLeavesTheCompilerOn() {
		RuleCompiler.enabled = true;
		BlockState state = Blocks.STONE.defaultBlockState();
		RuleCompiler.Oracle oracle = new RuleCompiler.Oracle((x, y, z) -> state, (x, y, z) -> state);

		assertSame(state, oracle.tryApply(0, 64, 0));
		assertTrue(RuleCompiler.enabled);
	}

	@Test
	void oreScanMismatchTurnsTheKernelOff() {
		OreKernel.mode = OreKernel.FULL;
		OreKernel.checkScan(true, true, BlockPos.ZERO);
		assertEquals(OreKernel.FULL, OreKernel.mode);

		OreKernel.checkScan(true, false, BlockPos.ZERO);
		assertEquals(OreKernel.OFF, OreKernel.mode);
	}

	@Test
	void oreOracleErrorTurnsTheKernelOff() {
		OreKernel.mode = OreKernel.FULL;
		OreKernel.oracleFailed(new NullPointerException("planted"));
		assertEquals(OreKernel.OFF, OreKernel.mode);
	}
}
