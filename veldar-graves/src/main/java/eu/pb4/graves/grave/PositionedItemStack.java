/*
 * Part of veldar-graves, a fork of Universal Graves 3.13.0+26.3 by Patbox (LGPL-3.0-only).
 * Modified by Veldar, 2026-10-26. See NOTICE and CHANGES.md.
 */
package eu.pb4.graves.grave;

import com.mojang.datafixers.DataFixer;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.MapCodec;
import eu.pb4.graves.GravesApi;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.Identifier;
import net.minecraft.util.datafix.fixes.References;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/** A stack in a record: where it came from (slot, mask) so the owner's restore can put it back exactly. */
public record PositionedItemStack(ItemStack stack, int slot, @Nullable GraveInventoryMask inventoryMask, @Nullable Tag optionalData) {
    public static final PositionedItemStack EMPTY = new PositionedItemStack(ItemStack.EMPTY, -1, null, null);

    private static final String ITEM_TAG = "Item";
    private static final String MASK_TAG = "Mask";
    private static final String SLOT_TAG = "Slot";
    private static final String DATA_TAG = "Data";

    public CompoundTag toNbt(HolderLookup.Provider lookup) {
        var nbt = new CompoundTag();
        nbt.store(ITEM_TAG, ItemStack.OPTIONAL_CODEC, lookup.createSerializationContext(NbtOps.INSTANCE), stack);
        var maskId = inventoryMask != null ? GravesApi.getInventoryMaskId(inventoryMask) : null;
        nbt.putString(MASK_TAG, maskId != null ? maskId.toString() : "vanilla");
        nbt.putInt(SLOT_TAG, slot);
        if (optionalData != null) {
            nbt.put(DATA_TAG, optionalData);
        }
        return nbt;
    }

    /** Throws when the stack cannot be decoded: the caller keeps the raw record instead of losing part of it. */
    public static PositionedItemStack fromNbt(CompoundTag nbt, HolderLookup.Provider lookup, DataFixer dataFixer, int dataVersion, int currentDataVersion) {
        var raw = nbt.getCompoundOrEmpty(ITEM_TAG);
        var stackData = dataVersion < currentDataVersion
                ? (CompoundTag) dataFixer.update(References.ITEM_STACK, new Dynamic<>(NbtOps.INSTANCE, raw), dataVersion, currentDataVersion).getValue()
                : raw;

        ItemStack stack = stackData.read(MapCodec.assumeMapUnsafe(ItemStack.OPTIONAL_CODEC), lookup.createSerializationContext(NbtOps.INSTANCE))
                .orElseThrow(() -> new IllegalStateException("undecodable stack " + raw));
        return new PositionedItemStack(
                stack,
                nbt.getIntOr(SLOT_TAG, 0),
                GravesApi.getDefaultedInventoryMask(Identifier.tryParse(nbt.getStringOr(MASK_TAG, ""))),
                nbt.get(DATA_TAG)
        );
    }

    public boolean isEmpty() {
        return this.stack.isEmpty();
    }
}
