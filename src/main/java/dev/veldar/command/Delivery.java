package dev.veldar.command;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import dev.veldar.Veldar;
import dev.veldar.artifact.Artifacts;
import dev.veldar.text.Texts;

/**
 * Give-or-drop (FT-C6), the one way commands hand an item to a player. The free slot is checked before Inventory.add,
 * because add never fails for a player with infinite materials (creative): with no room it sets the count to 0 and
 * reports success, deleting the item. The drop is vanilla /give's overflow: thrown from the eyes, no pickup delay, only
 * the receiver may pick it up. The target must be alive: a dead player's inventory is in his death obelisk already (with
 * keepInventory off) and the one he gets now is gone on respawn, so callers refuse a dead target first.
 */
public final class Delivery {
	public enum Result {
		GIVEN,
		DROPPED
	}

	private Delivery() {
	}

	public static Result giveOrDrop(ServerPlayer target, ItemStack stack) {
		Inventory inventory = target.getInventory();
		Component name = Artifacts.label(stack);
		if (inventory.getFreeSlot() >= 0) {
			inventory.add(stack);
			if (stack.isEmpty()) {
				target.containerMenu.broadcastChanges();
				return Result.GIVEN;
			}
		}
		drop(target, stack);
		target.sendSystemMessage(Texts.notice(CommandTexts.GIVE_FULL, name));
		Veldar.LOGGER.info("[Veldar] инвентарь {} полон: {} лежит под ногами", target.getPlainTextName(), name.getString());
		return Result.DROPPED;
	}

	private static void drop(ServerPlayer target, ItemStack stack) {
		ItemEntity item = target.createItemStackToDrop(stack, false, false);
		if (item == null) return;
		item.setNoPickUpDelay();
		item.setTarget(target.getUUID());
		target.level().addFreshEntity(item);
	}
}
