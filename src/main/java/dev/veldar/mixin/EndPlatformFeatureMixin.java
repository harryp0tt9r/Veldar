package dev.veldar.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.feature.EndPlatformFeature;

import dev.veldar.item.VeldarTags;

/**
 * The arrival platform in the end (EndPlatformFeature.createEndPlatform, javap 26.3), built for anything that enters an
 * end portal (EndPortalBlock.getPortalDestination: x 98..102, y 48..51, z -2..2 round END_SPAWN_POINT), destroys every
 * block in its box that is not obsidian (floor) or air, with no tag or resistance check and no break event: a lit Hearth
 * there would go out with its item dropped where the traveller arrives (A54). No write of the platform replaces one; the
 * rest of the platform is built as usual. The death obelisk's halves are spared the same way (veldar:portal_spared).
 */
@Mixin(EndPlatformFeature.class)
public abstract class EndPlatformFeatureMixin {
	@WrapOperation(method = "createEndPlatform", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/level/ServerLevelAccessor;destroyBlock(Lnet/minecraft/core/BlockPos;ZLnet/minecraft/world/entity/Entity;)Z"))
	private static boolean veldar$spareHearth(ServerLevelAccessor level, BlockPos pos, boolean drop, @Nullable Entity breaker,
		Operation<Boolean> original) {
		return !level.getBlockState(pos).is(VeldarTags.PORTAL_SPARED) && original.call(level, pos, drop, breaker);
	}

	@WrapOperation(method = "createEndPlatform", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/level/ServerLevelAccessor;setBlockAndUpdate(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)Z"))
	private static boolean veldar$spareHearthBlock(ServerLevelAccessor level, BlockPos pos, BlockState state, Operation<Boolean> original) {
		return !level.getBlockState(pos).is(VeldarTags.PORTAL_SPARED) && original.call(level, pos, state);
	}
}
