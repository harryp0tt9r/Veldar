/*
 * Part of veldar-graves, a fork of Universal Graves 3.13.0+26.3 by Patbox (LGPL-3.0-only).
 * Modified by Veldar, 2026-10-26. See NOTICE and CHANGES.md.
 */
package eu.pb4.graves.other;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;

public record Location(Identifier world, BlockPos blockPos) {
    public int x() { return this.blockPos.getX(); }

    public int y() {
        return this.blockPos.getY();
    }

    public int z() {
        return this.blockPos.getZ();
    }

    public void writeData(CompoundTag view) {
        view.putIntArray("Position", new int[]{this.x(), this.y(), this.z()});
        view.putString("World", this.world().toString());
    }

    public static Location readData(CompoundTag view) {
        int[] pos = view.getIntArray("Position").orElse(new int[0]);
        if (pos.length < 3) {
            throw new IllegalArgumentException("bad Position");
        }
        Identifier world = Identifier.tryParse(view.getStringOr("World", ""));
        if (world == null) {
            throw new IllegalArgumentException("bad World");
        }
        return new Location(world, new BlockPos(pos[0], pos[1], pos[2]));
    }

    public static Location fromEntity(ServerPlayer player) {
        return new Location(player.level().dimension().identifier(), player.blockPosition());
    }

    public GlobalPos asGlobalPos() {
        return GlobalPos.of(ResourceKey.create(Registries.DIMENSION, this.world), this.blockPos);
    }

    public Location withPos(BlockPos pos) {
        return new Location(world, pos);
    }
}
