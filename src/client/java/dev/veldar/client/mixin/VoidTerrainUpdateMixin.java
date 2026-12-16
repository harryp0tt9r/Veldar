package dev.veldar.client.mixin;

import dev.veldar.grave.BlackenedGround;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.state.BlockState;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientLevel.class)
abstract class VoidTerrainUpdateMixin {
	@Inject(method = "setBlocksDirty", at = @At("TAIL"))
	private void veldar$refreshCanopy(BlockPos pos, BlockState oldState, BlockState newState, CallbackInfo ci) {
		if (BlackenedGround.isBlackened(oldState) == BlackenedGround.isBlackened(newState)) return;
		var level = (ClientLevel) (Object) this;
		// Ground phases sample adjacent cells. Vegetation samples up to ten blocks below itself.
		level.setSectionRangeDirty(SectionPos.blockToSectionCoord(pos.getX() - 2), SectionPos.blockToSectionCoord(pos.getY()),
			SectionPos.blockToSectionCoord(pos.getZ() - 2), SectionPos.blockToSectionCoord(pos.getX() + 2),
			SectionPos.blockToSectionCoord(pos.getY() + 10), SectionPos.blockToSectionCoord(pos.getZ() + 2));
	}
}
