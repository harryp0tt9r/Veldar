/*
 * Part of veldar-graves, a fork of Universal Graves 3.13.0+26.3 by Patbox (LGPL-3.0-only).
 * Modified by Veldar, 2026-10-26. See NOTICE and CHANGES.md.
 */
package eu.pb4.graves.other;

import eu.pb4.graves.GravesApi;
import eu.pb4.graves.grave.GraveInventoryMask;
import eu.pb4.graves.mixin.PlayerInventoryAccessor;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/** The player's Inventory slots (all of them, armor and offhand included) and the cursor stacks of his menus. */
public class VanillaInventoryMask implements GraveInventoryMask {
    public static final VanillaInventoryMask INSTANCE = new VanillaInventoryMask();

    @Override
    public void addToGrave(ServerPlayer player, ItemConsumer consumer) {
        var inventory = player.getInventory();
        var size = inventory.getContainerSize();
        for (int slot = 0; slot < size; slot++) {
            ItemStack itemStack = inventory.getItem(slot);
            if (GravesApi.canAddItem(player, itemStack)) {
                consumer.addItem(itemStack.copy(), slot);
            }
        }

        for (ItemStack carried : carriedStacks(player)) {
            if (GravesApi.canAddItem(player, carried)) {
                consumer.addItem(carried.copy(), -1);
            }
        }
    }

    @Override
    public void clearCaptured(ServerPlayer player) {
        var inventory = player.getInventory();
        var size = inventory.getContainerSize();
        for (int slot = 0; slot < size; slot++) {
            if (GravesApi.canAddItem(player, inventory.getItem(slot))) {
                inventory.setItem(slot, ItemStack.EMPTY);
            }
        }

        if (GravesApi.canAddItem(player, player.containerMenu.getCarried())) {
            player.containerMenu.setCarried(ItemStack.EMPTY);
        }
        if (GravesApi.canAddItem(player, player.inventoryMenu.getCarried())) {
            player.inventoryMenu.setCarried(ItemStack.EMPTY);
        }
    }

    /** The cursor stack of the open menu and, when another menu is open, the inventory menu's own (they are separate fields). */
    private static List<ItemStack> carriedStacks(ServerPlayer player) {
        List<ItemStack> stacks = new ArrayList<>(2);
        stacks.add(player.containerMenu.getCarried());
        if (player.inventoryMenu != player.containerMenu) {
            stacks.add(player.inventoryMenu.getCarried());
        }
        return stacks;
    }

    @Override
    public boolean moveToPlayerExactly(ServerPlayer player, ItemStack stack, int slot, Tag extraData) {
        var inventory = player.getInventory();
        if (slot > -1 && slot < inventory.getContainerSize() && inventory.getItem(slot).isEmpty()) {
            inventory.setItem(slot, stack.copy());
            stack.setCount(0);
            return true;
        }

        return false;
    }

    /** Free slot or merge; what does not fit stays in the stack (the record keeps it). Never goes through Inventory.add. */
    @Override
    public boolean moveToPlayerClosest(ServerPlayer player, ItemStack stack, int intended, Tag extraData) {
        var inventory = player.getInventory();
        if (!stack.isEmpty()) {
            if (stack.isDamaged()) {
                int slot = inventory.getFreeSlot();

                if (slot >= 0) {
                    inventory.getNonEquipmentItems().set(slot, stack.copy());
                    stack.setCount(0);
                    return true;
                }
            } else {
                int before;
                do {
                    before = stack.getCount();
                    stack.setCount(((PlayerInventoryAccessor) inventory).callAddResource(stack));
                } while (!stack.isEmpty() && stack.getCount() < before);
            }
        }

        return stack.isEmpty();
    }
}
