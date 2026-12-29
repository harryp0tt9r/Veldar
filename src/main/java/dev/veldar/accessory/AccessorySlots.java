package dev.veldar.accessory;

import java.util.function.BooleanSupplier;

import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import dev.veldar.Veldar;

public final class AccessorySlots {
	// The persisted accessory and grave indices are independent of the vanilla menu order.
	static final int BELT_SLOT = 0;
	static final int AMULET_SLOT = 1;
	static final int EQUIPMENT_SLOTS = 2;

	public static final int AMULET = InventoryMenu.SHIELD_SLOT + 1;
	public static final int BELT = AMULET + 1;
	private static final int X = 77;

	private AccessorySlots() {
	}

	public static Container storage(Player owner) {
		return owner instanceof ServerPlayer server ? new EquipmentSlots(server) : new SimpleContainer(EQUIPMENT_SLOTS);
	}

	public static DataSlot charge(Player owner) {
		return owner instanceof ServerPlayer server ? new DataSlot() {
			@Override
			public int get() {
				return Accessories.accumulation(server);
			}

			@Override
			public void set(int value) {
				// Charge is authoritative on the server.
			}
		} : DataSlot.standalone();
	}

	public static Slot amulet(Container equipment, BooleanSupplier active) {
		return new EquipmentSlot(equipment, AMULET_SLOT, 8, Veldar.id("container/slot/accessory_amulet"), active);
	}

	public static Slot belt(Container equipment, BooleanSupplier active) {
		return new EquipmentSlot(equipment, BELT_SLOT, 26, Veldar.id("container/slot/accessory_belt"), active);
	}

	private static final class EquipmentSlot extends Slot {
		private final Identifier hint;
		private final BooleanSupplier active;

		private EquipmentSlot(Container equipment, int index, int y, Identifier hint, BooleanSupplier active) {
			super(equipment, index, X, y);
			this.hint = hint;
			this.active = active;
		}

		@Override
		public Identifier getNoItemIcon() {
			return hint;
		}

		@Override
		public boolean isActive() {
			return active.getAsBoolean();
		}

		@Override
		public boolean mayPickup(Player player) {
			return isActive();
		}

		@Override
		public boolean mayPlace(ItemStack stack) {
			return isActive() && Accessories.accepts(getContainerSlot(), stack);
		}

		@Override
		public int getMaxStackSize() {
			return 1;
		}
	}

	/** The server slots use the player's attachment even when restored while the screen is open. */
	private record EquipmentSlots(ServerPlayer owner) implements Container {
		@Override
		public int getContainerSize() {
			return EQUIPMENT_SLOTS;
		}

		@Override
		public boolean isEmpty() {
			return getItem(BELT_SLOT).isEmpty() && getItem(AMULET_SLOT).isEmpty();
		}

		@Override
		public ItemStack getItem(int slot) {
			return Accessories.stack(owner, slot);
		}

		@Override
		public ItemStack removeItem(int slot, int count) {
			return count > 0 ? removeItemNoUpdate(slot) : ItemStack.EMPTY;
		}

		@Override
		public ItemStack removeItemNoUpdate(int slot) {
			ItemStack stack = getItem(slot);
			setItem(slot, ItemStack.EMPTY);
			return stack;
		}

		@Override
		public void setItem(int slot, ItemStack stack) {
			Accessories.setStack(owner, slot, stack);
		}

		@Override
		public void setChanged() {
		}

		@Override
		public boolean stillValid(Player player) {
			return player == owner;
		}

		@Override
		public void clearContent() {
			setItem(BELT_SLOT, ItemStack.EMPTY);
			setItem(AMULET_SLOT, ItemStack.EMPTY);
		}
	}
}
