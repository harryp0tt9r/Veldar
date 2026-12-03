package dev.veldar.mixin;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.item.ItemStack;

import dev.veldar.protect.Protection;
import dev.veldar.protect.ProtectionNotice;

/**
 * The anvil (P3, §9.3): no result when either input is protected (renames, books, repairs of a master: MODIFY), or when
 * the second input is an artifact the result would swallow (MERGE). The client runs the same on its prediction, so no
 * result shows there either. The hook sits before the one broadcastChanges of createResult (its only non-empty exit,
 * javap 26.3), so a rename packet, which is no click and does not hold back remote updates, never sends the forbidden
 * result first. The rename packet tells the player too (ServerGamePacketListenerImplMixin).
 */
@Mixin(AnvilMenu.class)
public abstract class AnvilMenuMixin {
	@Shadow
	@Final
	private DataSlot cost;

	@Inject(method = "createResult", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/inventory/AnvilMenu;broadcastChanges()V"))
	private void veldar$refuseProtected(CallbackInfo ci) {
		AbstractContainerMenu menu = (AbstractContainerMenu) (Object) this;
		if (!menu.getSlot(AnvilMenu.RESULT_SLOT).hasItem()) return;
		ItemStack first = menu.getSlot(AnvilMenu.INPUT_SLOT).getItem();
		ItemStack second = menu.getSlot(AnvilMenu.ADDITIONAL_SLOT).getItem();
		ProtectionNotice.Kind refusal = Protection.combineRefusal(first, second);
		if (refusal == null) return;
		menu.getSlot(AnvilMenu.RESULT_SLOT).set(ItemStack.EMPTY);
		cost.set(0);
		ProtectionNotice.refuse(refusal, Protection.isProtected(first) ? first : second);
	}
}
