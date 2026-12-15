package dev.veldar.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ResultSlot;
import net.minecraft.world.item.ItemStack;

import dev.veldar.artifact.Artifacts;
import dev.veldar.item.VeldarItems;

@Mixin(ResultSlot.class)
public abstract class ResultSlotMixin {
	@Inject(method = "onTake", at = @At("HEAD"))
	private void veldar$recordArmorSmith(Player player, ItemStack result, CallbackInfo ci) {
		if (player instanceof ServerPlayer smith && VeldarItems.isVeladiumArmor(result)) {
			Artifacts.recordSmith(smith, result);
		}
	}
}
