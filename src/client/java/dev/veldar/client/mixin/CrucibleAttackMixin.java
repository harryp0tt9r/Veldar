package dev.veldar.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;

import dev.veldar.crucible.ClientCrucibleStrike;

@Mixin(Minecraft.class)
public abstract class CrucibleAttackMixin {
	@Unique
	private boolean veldar$crucibleAttack;

	@Inject(method = "startAttack", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/item/ItemStack;getAttackAnimation()Lnet/minecraft/world/item/component/SwingAnimation;"),
		cancellable = true)
	private void veldar$strikeDisplayedItem(CallbackInfoReturnable<Boolean> callback) {
		Minecraft minecraft = (Minecraft) (Object) this;
		veldar$crucibleAttack = ClientCrucibleStrike.attack(minecraft);
		if (veldar$crucibleAttack) {
			minecraft.player.swing(InteractionHand.MAIN_HAND, minecraft.player.getMainHandItem().getAttackAnimation(), false);
			callback.setReturnValue(true);
		}
	}

	@ModifyVariable(method = "continueAttack", at = @At("HEAD"), argsOnly = true)
	private boolean veldar$preventMiningWithItemStrike(boolean held) {
		if (!((Minecraft) (Object) this).options.keyAttack.isDown()) veldar$crucibleAttack = false;
		return held && !veldar$crucibleAttack;
	}
}
