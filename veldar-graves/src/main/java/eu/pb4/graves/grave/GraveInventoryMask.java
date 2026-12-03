/*
 * Part of veldar-graves, a fork of Universal Graves 3.13.0+26.3 by Patbox (LGPL-3.0-only).
 * Modified by Veldar, 2026-10-26. See NOTICE and CHANGES.md.
 */
package eu.pb4.graves.grave;

import eu.pb4.graves.GravesApi;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * A source of stacks on a player (vanilla slots, later amulet or other mods' slots). Capture is two-phase so creation
 * is atomic: addToGrave only reports copies, clearCaptured empties the source after the record and the block exist.
 */
public interface GraveInventoryMask {
    /** Reports every stack this mask holds as a copy. Must not change the player. */
    void addToGrave(ServerPlayer player, ItemConsumer itemStackConsumer);

    /** Empties what addToGrave reported. Called once the record and the block exist. */
    default void clearCaptured(ServerPlayer player) {
    }

    boolean moveToPlayerExactly(ServerPlayer player, ItemStack stack, int slot, @Nullable Tag optionalData);
    boolean moveToPlayerClosest(ServerPlayer player, ItemStack stack, int slot, @Nullable Tag optionalData);

    default Identifier getId() {
        return GravesApi.getInventoryMaskId(this);
    }

    interface ItemConsumer {
        default void addItem(ItemStack stack, int slot) {
            this.addItem(stack, slot, null);
        }

        void addItem(ItemStack stack, int slot, @Nullable Tag nbtElement);
    }
}
