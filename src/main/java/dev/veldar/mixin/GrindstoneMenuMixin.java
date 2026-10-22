package dev.veldar.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.GrindstoneMenu;
import net.minecraft.world.item.ItemStack;

import dev.veldar.protect.Protection;
import dev.veldar.protect.ProtectionNotice;

/**
 * The grindstone (P3, §9.3), at the end of the private createResult: no result when either input is protected
 * (MODIFY: the enchantments of a master stay), or when an artifact is the second of two inputs, which mergeItems would
 * swallow (MERGE). One input alone, an artifact in the first slot included, keeps its patch.
 */
@Mixin(GrindstoneMenu.class)
public abstract class GrindstoneMenuMixin {
	@Inject(method = "createResult", at = @At("RETURN"))
	private void veldar$refuseProtected(CallbackInfo ci) {
		AbstractContainerMenu menu = (AbstractContainerMenu) (Object) this;
		if (!menu.getSlot(GrindstoneMenu.RESULT_SLOT).hasItem()) return;
		ItemStack first = menu.getSlot(GrindstoneMenu.INPUT_SLOT).getItem();
		ItemStack second = menu.getSlot(GrindstoneMenu.ADDITIONAL_SLOT).getItem();
		ProtectionNotice.Kind refusal = Protection.combineRefusal(first, second);
		if (refusal == null) return;
		menu.getSlot(GrindstoneMenu.RESULT_SLOT).set(ItemStack.EMPTY);
		menu.broadcastChanges();
		ProtectionNotice.refuse(refusal, Protection.isProtected(first) ? first : second);
	}
}
