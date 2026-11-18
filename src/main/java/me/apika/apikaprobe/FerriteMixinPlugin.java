package me.apika.apikaprobe;

import java.util.List;
import java.util.Set;

import org.objectweb.asm.tree.ClassNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import net.fabricmc.loader.api.FabricLoader;

public class FerriteMixinPlugin implements IMixinConfigPlugin {

	private static final Logger LOGGER = LoggerFactory.getLogger("ferrite");

	// Moonrise replaces ThreadedLevelLightEngine internals; these monitor-only
	// mixins lose their injection targets there, so skip them (issue #12).
	private static final Set<String> LIGHT_MONITOR_MIXINS = Set.of(
			"me.apika.apikaprobe.mixin.ThreadedLevelLightEngineMixin",
			"me.apika.apikaprobe.mixin.LightTimingMixin");

	private boolean moonrise;
	private boolean logged;

	@Override
	public void onLoad(String mixinPackage) {
		this.moonrise = FabricLoader.getInstance().isModLoaded("moonrise");
	}

	@Override
	public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
		if (moonrise && LIGHT_MONITOR_MIXINS.contains(mixinClassName)) {
			if (!logged) {
				LOGGER.info("[ferrite] Moonrise detected: light monitor mixins disabled ([light] shows no data)");
				logged = true;
			}
			return false;
		}
		return true;
	}

	@Override
	public String getRefMapperConfig() {
		return null;
	}

	// Another mod mixing into vanilla's material rules or noise classes turns that kernel's auto mode off; a property, so no game class loads here.
	@Override
	public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
		for (String target : otherTargets) {
			String name = target.replace('/', '.');
			if (name.startsWith("net.minecraft.world.level.levelgen.material.") && System.getProperty("ferrite.rules.yield") == null) {
				System.setProperty("ferrite.rules.yield", name);
				LOGGER.info("[ferrite] another mod mixes into {}: rule compiler off (-Dferrite.rules=on overrides)", name);
			}
			if (name.startsWith("net.minecraft.world.level.levelgen.synth.") && System.getProperty("ferrite.noisekernel.yield") == null) {
				System.setProperty("ferrite.noisekernel.yield", name);
				LOGGER.info("[ferrite] another mod mixes into {}: noise kernel auto mode off (-Dferrite.noisekernel=on overrides)", name);
			}
			if (name.startsWith("net.minecraft.world.level.chunk.storage.IOWorker") && System.getProperty("ferrite.blendscan.yield") == null) {
				System.setProperty("ferrite.blendscan.yield", name);
				LOGGER.info("[ferrite] another mod mixes into {}: blending scan auto mode off (-Dferrite.blendscan=on overrides)", name);
			}
			if (name.equals("net.minecraft.world.level.levelgen.Beardifier") && System.getProperty("ferrite.beardwalk.yield") == null) {
				System.setProperty("ferrite.beardwalk.yield", name);
				LOGGER.info("[ferrite] another mod mixes into {}: beard walk auto mode off (-Dferrite.beardwalk=on overrides)", name);
			}
			if (name.startsWith("net.minecraft.world.level.levelgen.densityfunction.op.InterpolatedFunction")
					&& System.getProperty("ferrite.cellfill.yield") == null) {
				System.setProperty("ferrite.cellfill.yield", name);
				LOGGER.info("[ferrite] another mod mixes into {}: cell fill auto mode off (-Dferrite.cellfill=on overrides)", name);
			}
		}
	}

	@Override
	public List<String> getMixins() {
		return null;
	}

	@Override
	public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
	}

	@Override
	public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
	}
}
