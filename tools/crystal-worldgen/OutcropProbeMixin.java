package dev.veldar.tools.mixin;

import java.util.Map;
import java.util.function.BiConsumer;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.veldar.tools.CrystalProbe;

import dev.veldar.crystal.CrystalOutcrop;

import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.block.state.BlockState;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(CrystalOutcrop.class)
abstract class OutcropProbeMixin {
	@WrapOperation(method = {"place", "placeOnBoulder"},
		at = @At(value = "INVOKE", target = "Ljava/util/Map;forEach(Ljava/util/function/BiConsumer;)V"))
	private void checkCluster(Map<BlockPos, BlockState> cluster, BiConsumer<BlockPos, BlockState> write,
							  Operation<Void> original) {
		if (cluster.size() < 3 || cluster.size() > 6) {
			throw new AssertionError("Outcrop attempted to write " + cluster.size() + " druses");
		}
		original.call(cluster, write);
	}

	@Inject(method = "place", at = @At("RETURN"))
	private void recordPlacement(WorldGenLevel level, ChunkGenerator generator, RandomSource random, BlockPos origin,
								 CallbackInfoReturnable<Boolean> result) {
		var outcrop = (CrystalOutcrop) (Object) this;
		CrystalProbe.recordOutcrop(level, origin, outcrop, result.getReturnValueZ());
	}
}
