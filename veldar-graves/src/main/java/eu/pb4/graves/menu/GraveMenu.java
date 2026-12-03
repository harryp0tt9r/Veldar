/*
 * Part of veldar-graves, a fork of Universal Graves 3.13.0+26.3 by Patbox (LGPL-3.0-only).
 * Veldar addition, 2026-10-26: replaces upstream's sgui view. See NOTICE and CHANGES.md.
 */
package eu.pb4.graves.menu;

import eu.pb4.graves.GraveSettings;
import eu.pb4.graves.grave.Grave;
import eu.pb4.graves.other.Location;
import eu.pb4.graves.other.OutputSlot;
import net.minecraft.network.chat.Component;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.List;

/**
 * The chest-like view of an obelisk: a 9x6 chest layout (the client opens its vanilla chest screen) whose 54 slots are
 * take-only OutputSlots over the record, followed by the player's own 27 + 9 slots. Not ChestMenu: its slots accept
 * insertion. Shift-click moves from the obelisk to the player and never the other way.
 */
public final class GraveMenu extends AbstractContainerMenu {
    public static final String TITLE_KEY = "veldar_graves.view.title";
    private final Grave grave;
    private final GraveView view;

    public static MenuProvider provider(Grave grave) {
        return new SimpleMenuProvider((id, inventory, player) -> new GraveMenu(id, inventory, grave),
                Component.translatable(TITLE_KEY, grave.getOwnerName()));
    }

    private GraveMenu(int containerId, Inventory inventory, Grave grave) {
        super(MenuType.GENERIC_9x6, containerId);
        this.grave = grave;
        this.view = new GraveView(grave);
        for (int row = 0; row < 6; row++) {
            for (int col = 0; col < 9; col++) {
                this.addSlot(new OutputSlot(this.view, col + row * 9, 8 + col * 18, 18 + row * 18, true));
            }
        }
        // the same order as ChestMenu's player slots, so the client's own menu lines up
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                this.addSlot(new Slot(inventory, col + row * 9 + 9, 8 + col * 18, 140 + row * 18));
            }
        }
        for (int col = 0; col < 9; col++) {
            this.addSlot(new Slot(inventory, col, 8 + col * 18, 198));
        }
        grave.viewerOpened();
    }

    public Grave getGrave() {
        return this.grave;
    }

    /** Every way a stack leaves (click, shift-click, hotbar swap, drop) goes through here: report what left once the click is done. */
    @Override
    public void clicked(int slotIndex, int buttonNum, ContainerInput input, Player player) {
        List<ItemStack> before = this.grave.snapshot();
        super.clicked(slotIndex, buttonNum, input, player);
        if (player instanceof ServerPlayer serverPlayer) {
            this.grave.reportTaken(serverPlayer, before);
        }
    }

    @Override
    public boolean stillValid(Player player) {
        if (this.grave.isRemoved()) {
            return false;
        }
        Location at = this.grave.getLocation();
        if (!player.level().dimension().identifier().equals(at.world())) {
            return false;
        }
        double max = GraveSettings.interactions.viewDistance;
        return player.distanceToSqr(at.x() + 0.5, at.y() + 1.0, at.z() + 0.5) <= max * max;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        if (index < 0 || index >= GraveView.SIZE) {
            return ItemStack.EMPTY;
        }
        Slot slot = this.slots.get(index);
        if (!slot.hasItem()) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = slot.getItem();
        ItemStack copy = stack.copy();
        if (!this.moveItemStackTo(stack, GraveView.SIZE, this.slots.size(), true)) {
            return ItemStack.EMPTY;
        }
        if (stack.isEmpty()) {
            slot.setByPlayer(ItemStack.EMPTY);
        } else {
            slot.setChanged();
        }
        return copy;
    }

    @Override
    public void removed(Player player) {
        super.removed(player);
        this.grave.viewerClosed();
    }
}
