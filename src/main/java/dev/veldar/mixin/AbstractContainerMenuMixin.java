package dev.veldar.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

import org.spongepowered.asm.mixin.Mixin;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.ResultSlot;
import net.minecraft.world.item.ItemStack;

import dev.veldar.accessory.AccessoryInventory;
import dev.veldar.accessory.AccessorySlots;
import dev.veldar.artifact.Artifacts;
import dev.veldar.item.VeldarItems;
import dev.veldar.protect.ProtectionNotice;

/**
 * Who clicked (FT-C14): every slot, bundle, anvil and grindstone refusal of a click happens inside clicked, which keeps
 * the server player in ProtectionNotice.CLICKER for that time. On the client (prediction) the player is no server
 * player and nothing is told.
 */
@Mixin(AbstractContainerMenu.class)
public abstract class AbstractContainerMenuMixin {
	@WrapMethod(method = "clicked")
	private void veldar$rememberClicker(int slot, int button, ContainerInput input, Player player, Operation<Void> original) {
		if ((Object) this instanceof InventoryMenu inventory) {
			if (player.inventoryMenu != inventory) return;
			if ((slot == AccessorySlots.AMULET || slot == AccessorySlots.BELT)
					&& !AccessoryInventory.of(inventory).veldar$accessoriesActive()) return;
		}
		ServerPlayer before = ProtectionNotice.CLICKER.get();
		ProtectionNotice.CLICKER.set(player instanceof ServerPlayer clicker ? clicker : null);
		try {
			original.call(slot, button, input, player);
		} finally {
			if (before == null) {
				ProtectionNotice.CLICKER.remove();
			} else {
				ProtectionNotice.CLICKER.set(before);
			}
		}
	}

	// Shift-click copies into the destination before ResultSlot.onTake gets the now empty source stack.
	@WrapMethod(method = "moveItemStackTo")
	private boolean veldar$transferArmorWithSmith(ItemStack stack, int first, int end, boolean reverse, Operation<Boolean> original) {
		AbstractContainerMenu menu = (AbstractContainerMenu) (Object) this;
		if (VeldarItems.isVeladiumArmor(stack) && !menu.slots.isEmpty()
				&& menu.getSlot(0) instanceof ResultSlot result && result.getItem() == stack
				&& ((ResultSlotAccessor) result).veldar$crafter() instanceof ServerPlayer smith) {
			ItemStack crafted = stack.copy();
			Artifacts.recordSmith(smith, crafted);
			if (!original.call(crafted, first, end, reverse)) return false;
			stack.setCount(crafted.getCount());
			return true;
		}
		return original.call(stack, first, end, reverse);
	}
}
