package dev.veldar.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.portal.PortalForcer;

import dev.veldar.item.VeldarBlocks;

/**
 * A nether portal made for an entity coming through (PortalForcer.createPortal, javap 26.3) writes obsidian over the
 * frame's floor row, which canHostFrame asks only to be solid, and a platform of obsidian and air where it finds no
 * spot: a lit Hearth there would vanish with no break event and no item (A54). A Hearth block is no floor for a frame,
 * so the forcer looks further; and no write of createPortal (frame, platform, portal) replaces one.
 */
@Mixin(PortalForcer.class)
public abstract class PortalForcerMixin {
	@WrapOperation(method = "canHostFrame",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/state/BlockState;isSolid()Z"))
	private boolean veldar$hearthIsNoFloor(BlockState state, Operation<Boolean> original) {
		return original.call(state) && !state.is(VeldarBlocks.LAST_HEARTH);
	}

	@WrapOperation(method = "createPortal", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/server/level/ServerLevel;setBlockAndUpdate(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)Z"))
	private boolean veldar$spareHearth(ServerLevel level, BlockPos pos, BlockState state, Operation<Boolean> original) {
		return !level.getBlockState(pos).is(VeldarBlocks.LAST_HEARTH) && original.call(level, pos, state);
	}

	@WrapOperation(method = "createPortal", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/server/level/ServerLevel;setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;I)Z"))
	private boolean veldar$spareHearthPortal(ServerLevel level, BlockPos pos, BlockState state, int flags, Operation<Boolean> original) {
		return !level.getBlockState(pos).is(VeldarBlocks.LAST_HEARTH) && original.call(level, pos, state, flags);
	}
}
