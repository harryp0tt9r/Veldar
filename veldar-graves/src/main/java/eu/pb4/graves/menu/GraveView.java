/*
 * Part of veldar-graves, a fork of Universal Graves 3.13.0+26.3 by Patbox (LGPL-3.0-only).
 * Veldar addition, 2026-10-26: replaces upstream's sgui view. See NOTICE and CHANGES.md.
 */
package eu.pb4.graves.menu;

import eu.pb4.graves.grave.Grave;
import eu.pb4.graves.grave.GraveManager;
import eu.pb4.graves.grave.PositionedItemStack;
import eu.pb4.graves.other.VanillaInventoryMask;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/**
 * A fixed-size window onto a record's stacks: slot i is entry i. Every viewer shares the record, so two players taking
 * one stack in the same tick take it once (the second finds the slot empty). Nothing is cached here.
 */
public final class GraveView implements Container {
    public static final int SIZE = 54;
    private final Grave grave;

    GraveView(Grave grave) {
        this.grave = grave;
    }

    @Override
    public int getContainerSize() {
        return SIZE;
    }

    @Override
    public boolean isEmpty() {
        return this.grave.isEmpty();
    }

    @Override
    public ItemStack getItem(int slot) {
        var items = this.grave.getItems();
        return slot >= 0 && slot < items.size() ? items.get(slot).stack() : ItemStack.EMPTY;
    }

    @Override
    public ItemStack removeItem(int slot, int count) {
        ItemStack stack = this.getItem(slot);
        if (stack.isEmpty() || count <= 0) {
            return ItemStack.EMPTY;
        }
        ItemStack out = stack.split(count);
        this.setChanged();
        return out;
    }

    @Override
    public ItemStack removeItemNoUpdate(int slot) {
        var items = this.grave.getItems();
        if (slot < 0 || slot >= items.size()) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = items.get(slot).stack();
        items.set(slot, PositionedItemStack.EMPTY);
        return stack;
    }

    @Override
    public void setItem(int slot, ItemStack stack) {
        var items = this.grave.getItems();
        if (slot < 0 || slot >= items.size()) {
            return;
        }
        items.set(slot, stack.isEmpty() ? PositionedItemStack.EMPTY : new PositionedItemStack(stack, -1, VanillaInventoryMask.INSTANCE, null));
        this.setChanged();
    }

    @Override
    public void setChanged() {
        GraveManager.markDirty();
        if (GraveManager.INSTANCE != null) {
            // the emptied check runs at the end of the tick, never in the middle of a click
            GraveManager.INSTANCE.checkEmptyLater(this.grave);
        }
    }

    @Override
    public boolean stillValid(Player player) {
        return !this.grave.isRemoved();
    }

    @Override
    public void clearContent() {
    }
}
