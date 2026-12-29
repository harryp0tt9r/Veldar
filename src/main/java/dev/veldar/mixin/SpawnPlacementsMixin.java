package dev.veldar.mixin;

import dev.veldar.ward.WardArea;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(SpawnPlacements.class)
public abstract class SpawnPlacementsMixin {
	@Inject(method = "checkSpawnRules", at = @At("HEAD"), cancellable = true)
	private static void veldar$ward(EntityType<?> type, ServerLevelAccessor access, EntitySpawnReason reason,
			BlockPos pos, RandomSource random, CallbackInfoReturnable<Boolean> result) {
		if (reason == EntitySpawnReason.NATURAL && type.getCategory() == MobCategory.MONSTER
				&& access instanceof ServerLevel level && WardArea.blocksNaturalSpawn(level, Vec3.atBottomCenterOf(pos))) {
			result.setReturnValue(false);
		}
	}
}
