package dev.veldar.mixin;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;

import dev.veldar.accessory.AccessoryInventory;
import dev.veldar.accessory.AccessorySlots;

@Mixin(InventoryMenu.class)
public abstract class InventoryMenuMixin extends AbstractContainerMenu implements AccessoryInventory {
	@Shadow @Final private Player owner;
	@Unique private boolean veldar$expanded;
	@Unique private DataSlot veldar$charge;

	protected InventoryMenuMixin(MenuType<?> type, int id) {
		super(type, id);
	}

	@Inject(method = "<init>", at = @At("TAIL"))
	private void veldar$appendEquipment(Inventory inventory, boolean active, Player owner, CallbackInfo ci) {
		var equipment = AccessorySlots.storage(owner);
		addSlot(AccessorySlots.amulet(equipment, this::veldar$accessoriesActive));
		addSlot(AccessorySlots.belt(equipment, this::veldar$accessoriesActive));
		veldar$charge = addDataSlot(AccessorySlots.charge(owner));
	}

	@Inject(method = "removed", at = @At("HEAD"))
	private void veldar$collapseOnClose(Player player, CallbackInfo ci) {
		veldar$expanded = false;
	}

	@Override
	public void veldar$setAccessoriesExpanded(boolean expanded) {
		veldar$expanded = expanded;
	}

	@Override
	public boolean veldar$accessoriesActive() {
		return veldar$expanded && owner.isAlive() && !owner.isSpectator() && !owner.hasInfiniteMaterials()
			&& owner.containerMenu == (Object) this;
	}

	@Override
	public int veldar$accumulationCharge() {
		return veldar$charge.get();
	}

	@Inject(method = "quickMoveStack", at = @At("HEAD"), cancellable = true)
	private void veldar$shiftAccessories(Player player, int index, CallbackInfoReturnable<ItemStack> cir) {
		boolean accessory = index == AccessorySlots.AMULET || index == AccessorySlots.BELT;
		if (player != owner || !veldar$accessoriesActive()) {
			if (accessory) cir.setReturnValue(ItemStack.EMPTY);
			return;
		}
		if (!accessory && (index < InventoryMenu.INV_SLOT_START || index > InventoryMenu.SHIELD_SLOT)) return;

		var source = getSlot(index);
		var stack = source.getItem();
		if (stack.isEmpty()) return;
		var original = stack.copy();
		boolean moved = accessory
			? moveItemStackTo(stack, InventoryMenu.INV_SLOT_START, InventoryMenu.USE_ROW_SLOT_END, true)
			: moveItemStackTo(stack, AccessorySlots.AMULET, AccessorySlots.BELT + 1, false);
		if (!moved) {
			if (accessory) cir.setReturnValue(ItemStack.EMPTY);
			return;
		}
		if (stack.isEmpty()) source.setByPlayer(ItemStack.EMPTY);
		else source.setChanged();
		source.onTake(player, stack);
		cir.setReturnValue(original);
	}
}
