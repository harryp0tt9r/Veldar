package dev.veldar.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.veldar.ward.WardArea;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.PhantomSpawner;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(PhantomSpawner.class)
public abstract class PhantomSpawnerMixin {
	// Insomnia spawning checks the selected air block directly instead of using SpawnPlacements.
	@WrapOperation(method = "tick", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/level/NaturalSpawner;isValidEmptySpawnBlock(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/material/FluidState;Lnet/minecraft/world/entity/EntityType;)Z"))
	private boolean veldar$ward(BlockGetter world, BlockPos pos, BlockState block, FluidState fluid,
			EntityType<?> type, Operation<Boolean> original) {
		return original.call(world, pos, block, fluid, type)
			&& (!(world instanceof ServerLevel level) || !WardArea.blocksNaturalSpawn(level, Vec3.atBottomCenterOf(pos)));
	}
}
