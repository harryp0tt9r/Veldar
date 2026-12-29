package dev.veldar.ward;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

public final class WardMenu extends AbstractContainerMenu {
	public static final int SPAWN = 1;
	public static final int HOSTILE = 2;
	public static final int NEUTRAL = 4;
	public static final int BY_ANY_PLAYER = 8;
	public static final int PREVIEW = 16;
	static final int ALL_SETTINGS = SPAWN | HOSTILE | NEUTRAL | BY_ANY_PLAYER;
	public static final int INVENTORY_TOP = 156;
	public static final int INPUT_SLOT_X = 33;
	public static final int PRIMARY_SLOT_Y = 25;
	public static final int RESERVE_SLOT_Y = 55;
	public static final int OUTPUT_SLOT_X = 126;
	public static final int OUTPUT_SLOT_Y = 40;
	static final int INPUT_SLOTS = 2;
	static final int OUTPUT = 2;
	static final int MAX_OUTPUT = 16;
	private static final int OPAL_SLOTS = 3;
	private final DataSlot settings;
	private final WardBlockEntity ward;

	public WardMenu(int id, Inventory inventory) {
		this(id, inventory, null);
	}

	WardMenu(int id, Inventory inventory, WardBlockEntity ward) {
		super(Ward.MENU, id);
		this.ward = ward;
		Container opals = ward != null ? ward.opals : new SimpleContainer(OPAL_SLOTS);
		addSlot(inputSlot(opals, 0, PRIMARY_SLOT_Y));
		addSlot(inputSlot(opals, 1, RESERVE_SLOT_Y));
		addSlot(new Slot(opals, OUTPUT, OUTPUT_SLOT_X, OUTPUT_SLOT_Y) {
			@Override
			public boolean mayPlace(ItemStack stack) {
				return false;
			}

			@Override
			public int getMaxStackSize() {
				return MAX_OUTPUT;
			}

			@Override
			public void onTake(Player player, ItemStack stack) {
				super.onTake(player, stack);
				if (ward != null) ward.flushDepleted();
			}
		});
		addStandardInventorySlots(inventory, 8, INVENTORY_TOP);
		settings = addDataSlot(ward == null ? DataSlot.standalone() : new DataSlot() {
			@Override
			public int get() {
				return ward.settings();
			}

			@Override
			public void set(int value) {}
		});
	}

	private static Slot inputSlot(Container opals, int index, int y) {
		return new Slot(opals, index, INPUT_SLOT_X, y) {
			@Override
			public boolean mayPlace(ItemStack stack) {
				return WardBlockEntity.charge(stack) > 0;
			}

			@Override
			public int getMaxStackSize() {
				return 1;
			}
		};
	}

	public boolean enabled(int setting) {
		return (settings.get() & setting) != 0;
	}

	@Override
	public boolean clickMenuButton(Player player, int id) {
		if (!(player instanceof ServerPlayer serverPlayer) || ward == null || !stillValid(player)
				|| player.containerMenu != this) return false;
		switch (id) {
			case SPAWN, HOSTILE, NEUTRAL, BY_ANY_PLAYER -> ward.toggle(id);
			case PREVIEW -> ward.preview(serverPlayer);
			default -> { return false; }
		}
		return true;
	}

	@Override
	public boolean stillValid(Player player) {
		return ward == null || ward.canConfigure(player);
	}

	@Override
	public ItemStack quickMoveStack(Player player, int index) {
		if (index < 0 || index >= slots.size()) return ItemStack.EMPTY;
		Slot slot = slots.get(index);
		if (!slot.hasItem()) return ItemStack.EMPTY;
		ItemStack stack = slot.getItem();
		ItemStack moved = stack.copy();
		boolean changed = index < OPAL_SLOTS
			? moveItemStackTo(stack, OPAL_SLOTS, slots.size(), true)
			: moveItemStackTo(stack, 0, INPUT_SLOTS, false);
		if (!changed) return ItemStack.EMPTY;
		if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
		else slot.setChanged();
		slot.onTake(player, stack);
		return moved;
	}
}
