package dev.veldar.izbornik;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

public final class ResearchTableMenu extends AbstractContainerMenu {
	public static final int STUDY_BUTTON = 0;
	public static final int BOOK_SLOT = 0;
	public static final int FIRST_SAMPLE = 1;
	public static final int INPUT_COUNT = FIRST_SAMPLE + 9;
	private static final int SAMPLE_COLUMNS = 3;
	private static final int SAMPLE_STEP = 20;

	private final SimpleContainer inputs = new SimpleContainer(INPUT_COUNT);
	private final ContainerLevelAccess access;
	private final Player owner;
	private final DataSlot preview = addDataSlot(DataSlot.standalone());
	private final DataSlot studyRevision = addDataSlot(DataSlot.standalone());

	public ResearchTableMenu(int id, Inventory inventory, BlockPos pos) {
		super(Izbornik.TABLE_MENU, id);
		owner = inventory.player;
		access = owner instanceof ServerPlayer ? ContainerLevelAccess.create(owner.level(), pos) : ContainerLevelAccess.NULL;
		addSlot(new Slot(inputs, BOOK_SLOT, 21, 28) {
			@Override
			public boolean mayPlace(ItemStack stack) {
				return stack.is(Izbornik.BOOK);
			}
		});
		for (int index = FIRST_SAMPLE; index < INPUT_COUNT; index++) {
			int sample = index - FIRST_SAMPLE;
			addSlot(new Slot(inputs, index, 21 + sample % SAMPLE_COLUMNS * SAMPLE_STEP, 63 + sample / SAMPLE_COLUMNS * SAMPLE_STEP) {
				@Override
				public boolean mayPlace(ItemStack stack) {
					return Knowledge.sample(stack) != 0;
				}
			});
		}
		addStandardInventorySlots(inventory, 69, 150);
	}

	@Override
	public boolean stillValid(Player player) {
		return player == owner && stillValid(access, player, Izbornik.TABLE)
			&& access.evaluate(ResearchTableBlock::intact, true);
	}

	private int pendingSamples() {
		if (!hasBook()) return 0;
		int mask = 0;
		for (int index = FIRST_SAMPLE; index < INPUT_COUNT; index++) {
			mask |= Knowledge.sample(inputs.getItem(index));
		}
		return mask & ~Knowledge.samples(owner);
	}

	@Override
	public void broadcastChanges() {
		if (owner instanceof ServerPlayer) preview.set(pendingSamples());
		super.broadcastChanges();
	}

	@Override
	public boolean clickMenuButton(Player player, int button) {
		if (button != STUDY_BUTTON || !(player instanceof ServerPlayer actor) || actor.containerMenu != this
				|| actor.isSpectator() || !stillValid(actor)) return false;
		int mask = pendingSamples();
		if (mask == 0) return false;
		int before = Knowledge.samples(actor);
		Knowledge.study(actor, mask);
		if (Knowledge.samples(actor) == before) return false;
		studyRevision.set(studyRevision.get() + 1);
		broadcastChanges();
		return true;
	}

	@Override
	public ItemStack quickMoveStack(Player player, int index) {
		if (index < 0 || index >= slots.size() || !stillValid(player) || player.isSpectator()) return ItemStack.EMPTY;
		Slot slot = slots.get(index);
		if (!slot.hasItem() || !slot.mayPickup(player)) return ItemStack.EMPTY;
		ItemStack stack = slot.getItem();
		ItemStack original = stack.copy();

		boolean moved = index < INPUT_COUNT
			? moveItemStackTo(stack, INPUT_COUNT, slots.size(), true)
			: stack.is(Izbornik.BOOK)
				? moveItemStackTo(stack, BOOK_SLOT, FIRST_SAMPLE, false)
				: moveItemStackTo(stack, FIRST_SAMPLE, INPUT_COUNT, false);
		if (!moved) return ItemStack.EMPTY;
		if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
		else slot.setChanged();
		slot.onTake(player, stack);
		return original;
	}

	@Override
	public void removed(Player player) {
		super.removed(player);
		if (player instanceof ServerPlayer) clearContainer(player, inputs);
	}

	public boolean hasBook() { return inputs.getItem(BOOK_SLOT).is(Izbornik.BOOK); }
	public int preview() { return preview.get(); }
	public int studyRevision() { return studyRevision.get(); }
}
