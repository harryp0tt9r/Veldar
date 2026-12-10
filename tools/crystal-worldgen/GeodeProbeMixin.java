package dev.veldar.tools.mixin;

import dev.veldar.tools.CrystalProbe;

import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.GeodeFeature;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(GeodeFeature.class)
abstract class GeodeProbeMixin {
	@Inject(method = "place", at = @At("RETURN"))
	private void recordPlacement(WorldGenLevel level, ChunkGenerator generator, RandomSource random, BlockPos origin,
								 CallbackInfoReturnable<Boolean> result) {
		var geode = (GeodeFeature) (Object) this;
		CrystalProbe.record(level, origin, geode.blockSettings().innerPlacements().getFirst().getBlock(),
			"geode", result.getReturnValueZ());
	}
}
