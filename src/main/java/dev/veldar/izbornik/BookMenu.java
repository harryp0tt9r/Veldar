package dev.veldar.izbornik;

import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentSyncPredicate;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.server.level.ServerPlayer;
import dev.veldar.Veldar;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.item.ItemStack;

public final class BookMenu extends AbstractContainerMenu {
	public static final int BEGIN_CLOSE = 5;

	// No journal contents leave the owner. Tracking players only need the transient reading pose.
	private static final AttachmentType<Boolean> READING = AttachmentRegistry.create(Veldar.id("reading_izbornik"),
		builder -> builder.syncWith(ByteBufCodecs.BOOL, AttachmentSyncPredicate.all()));

	static void init() {}

	public static boolean reading(Player player) {
		return player.getAttachedOrElse(READING, false);
	}

	@Override
	public void removed(Player player) {
		if (player == owner && player instanceof ServerPlayer) player.removeAttached(READING);
		super.removed(player);
	}

	private final Player owner;
	private final DataSlot samples = addDataSlot(DataSlot.standalone());
	private final DataSlot personality = addDataSlot(DataSlot.standalone());
	private final DataSlot bookmark = addDataSlot(DataSlot.standalone());
	private final DataSlot memory = addDataSlot(DataSlot.standalone());
	private final DataSlot sensitive = addDataSlot(DataSlot.standalone());

	public BookMenu(int id, Inventory inventory) {
		super(Izbornik.BOOK_MENU, id);
		owner = inventory.player;
		personality.set(-1);
		bookmark.set(-1);
		if (owner instanceof ServerPlayer) owner.setAttached(READING, true);
		refresh();
	}

	private void refresh() {
		if (!(owner instanceof ServerPlayer)) return;
		samples.set(Knowledge.samples(owner));
		personality.set(Knowledge.personality(owner));
		bookmark.set(Knowledge.bookmark(owner));
		memory.set(Knowledge.memory(owner) ? 1 : 0);
		sensitive.set(Knowledge.sensitive(owner) ? 1 : 0);
	}

	@Override
	public void broadcastChanges() {
		refresh();
		super.broadcastChanges();
	}

	@Override
	public boolean clickMenuButton(Player player, int button) {
		if (!(player instanceof ServerPlayer actor) || actor.containerMenu != this
				|| !stillValid(actor) || actor.isSpectator() || button < 0 || button > Knowledge.LAST_BOOKMARK) {
			return false;
		}
		// The client keeps its menu for the closing animation. Start the observers' motion now.
		if (button == BEGIN_CLOSE) {
			actor.removeAttached(READING);
			return true;
		}
		if (button != 4 && !Knowledge.canBookmark(actor, button)) return false;
		Knowledge.bookmark(actor, button == 4 ? -1 : button);
		broadcastChanges();
		return true;
	}

	@Override
	public boolean stillValid(Player player) {
		return player == owner && (player.getMainHandItem().is(Izbornik.BOOK) || player.getOffhandItem().is(Izbornik.BOOK));
	}

	@Override
	public ItemStack quickMoveStack(Player player, int slot) {
		return ItemStack.EMPTY;
	}

	public int samples() { return samples.get(); }
	public int personality() { return personality.get(); }
	public int bookmark() { return bookmark.get(); }
	public boolean memory() { return memory.get() != 0; }
	public boolean sensitive() { return sensitive.get() != 0; }
}
