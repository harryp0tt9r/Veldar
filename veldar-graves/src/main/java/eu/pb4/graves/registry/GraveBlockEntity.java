/*
 * Part of veldar-graves, a fork of Universal Graves 3.13.0+26.3 by Patbox (LGPL-3.0-only).
 * Modified by Veldar, 2026-10-26. See NOTICE and CHANGES.md.
 */
package eu.pb4.graves.registry;

import eu.pb4.graves.GravesMod;
import eu.pb4.graves.grave.Grave;
import eu.pb4.graves.grave.GraveManager;
import eu.pb4.graves.grave.GraveState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.jetbrains.annotations.Nullable;

/**
 * Holds the record id and the display fields the client needs (owner name, cause, state, power); never the stacks.
 * Synced to clients with the block entity data packet (the renderer of 0.2.7 run 2 reads these fields).
 */
public class GraveBlockEntity extends BlockEntity {
    public static BlockEntityType<GraveBlockEntity> BLOCK_ENTITY_TYPE;
    private long graveId = -1;
    private String ownerName = "";
    private Component deathCause = Component.empty();
    private GraveState graveState = GraveState.FRESH;
    private int power = 100;

    public GraveBlockEntity(BlockPos pos, BlockState state) {
        super(BLOCK_ENTITY_TYPE, pos, state);
    }

    /** Binds the entity to a record and copies the display fields. */
    public void setGrave(Grave grave) {
        this.graveId = grave.getId();
        this.ownerName = grave.getOwnerName();
        this.deathCause = grave.getDeathCause();
        this.graveState = grave.getState();
        this.power = grave.getPower();
        this.setChanged();
        if (this.level != null && !this.level.isClientSide()) {
            this.level.sendBlockUpdated(this.worldPosition, this.getBlockState(), this.getBlockState(), 3);
        }
    }

    public long getGraveId() {
        return this.graveId;
    }

    public String getOwnerName() {
        return this.ownerName;
    }

    public Component getDeathCause() {
        return this.deathCause;
    }

    public GraveState getGraveState() {
        return this.graveState;
    }

    public int getPower() {
        return this.power;
    }

    @Nullable
    public Grave getGrave() {
        GraveManager manager = GraveManager.INSTANCE;
        return manager != null ? manager.getId(this.graveId) : null;
    }

    @Override
    protected void saveAdditional(ValueOutput view) {
        super.saveAdditional(view);
        view.putLong("GraveId", this.graveId);
        view.putString("OwnerName", this.ownerName);
        view.store("DeathCause", ComponentSerialization.CODEC, this.deathCause);
        view.putString("GraveState", this.graveState.name());
        view.putInt("Power", this.power);
    }

    @Override
    protected void loadAdditional(ValueInput view) {
        super.loadAdditional(view);
        this.graveId = view.getLongOr("GraveId", -1);
        this.ownerName = view.getStringOr("OwnerName", "");
        this.deathCause = view.read("DeathCause", ComponentSerialization.CODEC).orElse(Component.empty());
        this.graveState = GraveState.byName(view.getStringOr("GraveState", "FRESH"));
        this.power = view.getIntOr("Power", 100);
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return this.saveCustomOnly(registries);
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    /**
     * A silent replacement of the block (a /setblock, an End feature, a piston that should not have moved it) never
     * takes the stacks with it: the record stays and the manager puts the block back next tick.
     */
    @Override
    public void preRemoveSideEffects(BlockPos pos, BlockState oldState) {
        super.preRemoveSideEffects(pos, oldState);
        if (this.level instanceof ServerLevel) {
            Grave grave = this.getGrave();
            // a stale entity of a column the record has left (its location moved) asks for nothing
            if (grave != null && !grave.isRemoved() && GraveManager.INSTANCE != null && grave.getLocation().blockPos().equals(pos)) {
                GraveManager.INSTANCE.requestBlock(grave);
                GravesMod.LOGGER.warn("[Veldar Graves] block of obelisk {} at {} was replaced, putting it back", grave.getId(), pos.toShortString());
            }
        }
    }
}
