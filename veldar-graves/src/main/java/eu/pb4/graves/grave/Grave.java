/*
 * Part of veldar-graves, a fork of Universal Graves 3.13.0+26.3 by Patbox (LGPL-3.0-only).
 * Modified by Veldar, 2026-10-26. See NOTICE and CHANGES.md.
 */
package eu.pb4.graves.grave;

import com.mojang.authlib.GameProfile;
import com.mojang.datafixers.DataFixer;
import eu.pb4.graves.GravesApi;
import eu.pb4.graves.GravesMod;
import eu.pb4.graves.event.GraveRemovedEvent;
import eu.pb4.graves.event.GraveStackTakenEvent;
import eu.pb4.graves.menu.GraveMenu;
import eu.pb4.graves.other.GraveUtils;
import eu.pb4.graves.other.Location;
import eu.pb4.graves.other.VanillaInventoryMask;
import eu.pb4.graves.registry.GraveAppearance;
import eu.pb4.graves.registry.GraveBlock;
import eu.pb4.graves.registry.GraveBlockEntity;
import eu.pb4.graves.registry.GravesRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * One death record: the source of truth for the stacks inside an obelisk (the block entity only holds the id and the
 * display fields). Lives in GraveManager, a SavedData of the overworld, so it survives a lost block and an unloaded chunk.
 */
@SuppressWarnings({"unused"})
public final class Grave {
    /** Record format; the codec carries it from day one. */
    public static final int FORMAT_VERSION = 1;
    public static final Component DEFAULT_DEATH_CAUSE = Component.empty();
    public static final UUID NO_OWNER = new UUID(0, 0);

    private UUID ownerId = NO_OWNER;
    private String ownerName = "";
    private int xp;
    private long creationTime;
    private long gameCreationTime;
    private Component deathCause = DEFAULT_DEATH_CAUSE;
    private boolean killerIsPlayer;
    private GraveState state = GraveState.FRESH;
    private int power = 100;
    private GraveAppearance appearance = GraveAppearance.BASE;
    private boolean engine;
    private Location location = new Location(ServerLevel.OVERWORLD.identifier(), BlockPos.ZERO);
    private final List<PositionedItemStack> items = new ArrayList<>();
    private boolean isRemoved;
    private long id = -1;
    private int viewers;

    public Grave() {
    }

    public static Grave create(GraveManager manager, ServerPlayer player, Location location, int xp, Component deathCause,
                               boolean killerIsPlayer, Collection<PositionedItemStack> itemStacks, long gameTime) {
        Grave grave = new Grave();
        grave.id = manager.requestId();
        grave.ownerId = player.getUUID();
        grave.ownerName = player.getGameProfile().name();
        grave.creationTime = System.currentTimeMillis() / 1000;
        grave.gameCreationTime = gameTime;
        grave.appearance = GraveAppearance.random(RandomSource.create());
        grave.xp = xp;
        grave.deathCause = deathCause;
        grave.killerIsPlayer = killerIsPlayer;
        grave.location = location;
        grave.items.addAll(itemStacks);
        return grave;
    }

    public CompoundTag writeNbt(CompoundTag nbt, HolderLookup.Provider lookup) {
        nbt.putInt("RecordVersion", FORMAT_VERSION);
        nbt.putLong("Id", this.id);
        nbt.store("OwnerId", UUIDUtil.CODEC, this.ownerId);
        nbt.putString("OwnerName", this.ownerName);
        nbt.putInt("XP", this.xp);
        nbt.putLong("CreationTime", this.creationTime);
        nbt.putLong("TickCreationTime", this.gameCreationTime);
        nbt.store("DeathCause", ComponentSerialization.CODEC, lookup.createSerializationContext(NbtOps.INSTANCE), this.deathCause);
        nbt.putBoolean("KillerIsPlayer", this.killerIsPlayer);
        nbt.putString("State", this.state.name());
        nbt.putInt("Power", this.power);
        nbt.putString("Appearance", this.appearance.getSerializedName());
        nbt.putBoolean("Engine", this.engine);
        this.location.writeData(nbt);

        var items = new ListTag();
        for (var item : this.items) {
            items.add(item.toNbt(lookup));
        }
        nbt.put("Items", items);
        return nbt;
    }

    /**
     * Throws on anything undecodable: the caller (GraveManager) keeps the raw record and logs it, so a corrupt record is
     * never loaded with only part of its items.
     */
    public static Grave readNbt(CompoundTag nbt, HolderLookup.Provider lookup, DataFixer dataFixer, int dataVersion, int currentDataVersion) {
        // A record written by a newer format is not served by this code: it is kept verbatim (GraveManager) until a
        // build that understands it is back. No version means a record written before the field was read (version 1).
        int version = nbt.getIntOr("RecordVersion", 1);
        if (version < 1 || version > FORMAT_VERSION) {
            throw new IllegalStateException("record format " + version + " is not understood (this code reads up to " + FORMAT_VERSION + ")");
        }
        Grave grave = new Grave();
        grave.id = nbt.getLongOr("Id", -1);
        if (grave.id < 0) {
            throw new IllegalStateException("record without id");
        }
        grave.ownerId = nbt.read("OwnerId", UUIDUtil.CODEC).orElse(NO_OWNER);
        grave.ownerName = nbt.getStringOr("OwnerName", "");
        grave.xp = nbt.getIntOr("XP", 0);
        grave.creationTime = nbt.getLongOr("CreationTime", 0);
        grave.gameCreationTime = nbt.getLongOr("TickCreationTime", 0);
        grave.deathCause = nbt.read("DeathCause", ComponentSerialization.CODEC, lookup.createSerializationContext(NbtOps.INSTANCE)).orElse(DEFAULT_DEATH_CAUSE);
        grave.killerIsPlayer = nbt.getBooleanOr("KillerIsPlayer", false);
        grave.state = GraveState.parse(nbt.getStringOr("State", "FRESH"));
        grave.power = nbt.getIntOr("Power", 100);
        grave.appearance = GraveAppearance.read(nbt.getStringOr("Appearance", "base"));
        grave.engine = nbt.getBooleanOr("Engine", false);
        grave.location = Location.readData(nbt);

        for (var item : nbt.getListOrEmpty("Items")) {
            grave.items.add(PositionedItemStack.fromNbt((CompoundTag) item, lookup, dataFixer, dataVersion, currentDataVersion));
        }
        return grave;
    }

    // Record data

    public long getId() {
        return this.id;
    }

    public UUID getOwnerId() {
        return this.ownerId;
    }

    public String getOwnerName() {
        return this.ownerName;
    }

    public GameProfile getProfile() {
        return new GameProfile(this.ownerId, this.ownerName);
    }

    public GraveAppearance getAppearance() {
        return this.appearance;
    }

    public int getXp() {
        return this.xp;
    }

    public long getCreationTime() {
        return this.creationTime;
    }

    public long getGameCreationTime() {
        return this.gameCreationTime;
    }

    public Component getDeathCause() {
        return this.deathCause;
    }

    public boolean isKillerPlayer() {
        return this.killerIsPlayer;
    }

    public GraveState getState() {
        return this.state;
    }

    public int getPower() {
        return this.power;
    }

    public boolean isEngine() {
        return this.engine;
    }

    public void enableEngine() {
        this.engine = true;
        GraveManager.markDirty();
    }

    public Location getLocation() {
        return this.location;
    }

    public List<PositionedItemStack> getItems() {
        return this.items;
    }

    public boolean isRemoved() {
        return this.isRemoved;
    }

    public boolean isOwner(ServerPlayer player) {
        return this.ownerId.equals(player.getUUID());
    }

    void setId(long id) {
        this.id = id;
    }

    /** Sets the state and the power band; the caller fires the events and syncs the block entity. */
    public void setState(GraveState state, int power) {
        this.state = state;
        this.power = Math.max(0, Math.min(100, power));
        GraveManager.markDirty();
    }

    /** The record moves when its column was blocked at re-placement. */
    public void setLocation(Location location) {
        GraveManager manager = GraveManager.INSTANCE;
        if (manager != null) {
            manager.moveToLocation(this, location);
        }
        this.location = location;
        GraveManager.markDirty();
    }

    // Items

    /** Adds stacks to the record (the second capture pass, the respawn sweep). */
    public void addStacks(Collection<PositionedItemStack> stacks) {
        this.items.addAll(stacks);
        GraveManager.markDirty();
    }

    public boolean isEmpty() {
        for (var stack : this.items) {
            if (!stack.isEmpty()) {
                return false;
            }
        }
        return true;
    }

    public int stackCount() {
        int n = 0;
        for (var stack : this.items) {
            if (!stack.isEmpty()) {
                n++;
            }
        }
        return n;
    }

    /** Drops the empty entries. Only while nobody has the view open (the open view maps its slots to entries by index). */
    public void compact() {
        if (this.viewers == 0) {
            this.items.removeIf(PositionedItemStack::isEmpty);
        }
    }

    public void viewerOpened() {
        this.viewers++;
    }

    public void viewerClosed() {
        this.viewers = Math.max(0, this.viewers - 1);
        this.compact();
    }

    /**
     * Removes a stack that matches (by the caller's predicate) wherever it lies. An emptied record is removed with
     * EMPTIED. Works with the chunk unloaded: the record is what changes.
     */
    public boolean removeStack(java.util.function.Predicate<ItemStack> matcher, MinecraftServer server) {
        boolean removed = false;
        for (int i = 0; i < this.items.size(); i++) {
            var entry = this.items.get(i);
            if (!entry.isEmpty() && matcher.test(entry.stack())) {
                this.items.set(i, PositionedItemStack.EMPTY);
                removed = true;
            }
        }
        if (removed) {
            GraveManager.markDirty();
            this.removeIfEmpty(server);
        }
        return removed;
    }

    /** Returns the actual stored stack after validating its slot and unique identity. */
    public ItemStack takeExact(int index, ItemStack expected, Predicate<ItemStack> identity, ServerPlayer player) {
        if (this.isRemoved || index < 0 || index >= this.items.size() || expected.isEmpty()) return ItemStack.EMPTY;
        PositionedItemStack entry = this.items.get(index);
        if (!ItemStack.matches(entry.stack(), expected) || !identity.test(entry.stack())
                || this.items.stream().filter(item -> !item.isEmpty() && identity.test(item.stack())).count() != 1) return ItemStack.EMPTY;
        ItemStack taken = entry.stack();
        this.items.remove(index);
        GraveManager.markDirty();
        try {
            GraveStackTakenEvent.EVENT.invoker().onTaken(this, player, taken.copy());
        } catch (Throwable e) {
            GravesMod.LOGGER.error("[Veldar Graves] a listener of TAKEN failed for obelisk {}", this.id, e);
        }
        this.removeIfEmpty(player.level().getServer());
        return taken;
    }

    /** Replaces one containing stack without moving the grave's other slots. */
    public boolean replaceExact(int index, ItemStack expected, ItemStack replacement) {
        if (this.isRemoved || index < 0 || index >= this.items.size() || expected.isEmpty() || replacement.isEmpty()) return false;
        PositionedItemStack entry = this.items.get(index);
        if (!ItemStack.matches(entry.stack(), expected)) return false;
        this.items.set(index, new PositionedItemStack(replacement, entry.slot(), entry.inventoryMask(), entry.optionalData()));
        GraveManager.markDirty();
        return true;
    }

    /** Copies of the entries as they are now (an empty stack for an empty entry), to tell later what left. */
    public List<ItemStack> snapshot() {
        List<ItemStack> copy = new ArrayList<>(this.items.size());
        for (var entry : this.items) {
            copy.add(entry.isEmpty() ? ItemStack.EMPTY : entry.stack().copy());
        }
        return copy;
    }

    /** Fires TAKEN for every stack (or part of one) that left the record since the snapshot. */
    public void reportTaken(ServerPlayer player, List<ItemStack> before) {
        for (int i = 0; i < before.size(); i++) {
            ItemStack was = before.get(i);
            if (was.isEmpty()) {
                continue;
            }
            ItemStack now = i < this.items.size() ? this.items.get(i).stack() : ItemStack.EMPTY;
            int gone = now.isEmpty() || !ItemStack.isSameItemSameComponents(was, now) ? was.getCount() : was.getCount() - now.getCount();
            if (gone > 0) {
                try {
                    GraveStackTakenEvent.EVENT.invoker().onTaken(this, player, was.copyWithCount(gone));
                } catch (Throwable e) {
                    GravesMod.LOGGER.error("[Veldar Graves] a listener of TAKEN failed for obelisk {}", this.id, e);
                }
            }
        }
    }

    /** XP is paid once, to the first opener; stored XP is 0 afterwards. */
    public int takeXp() {
        int amount = this.xp;
        this.xp = 0;
        if (amount != 0) {
            GraveManager.markDirty();
        }
        return amount;
    }

    public void payXp(ServerPlayer player) {
        int amount = this.takeXp();
        if (amount > 0) {
            GraveUtils.grandExperience(player, amount);
        }
    }

    // Use

    /** The chest-like take-only view. The first opener gets the XP. */
    public void openUi(ServerPlayer player) {
        if (this.isRemoved) {
            return;
        }
        this.payXp(player);
        this.compact();
        player.openMenu(GraveMenu.provider(this));
    }

    /** The owner's gesture: everything back into its slots; what does not fit stays inside. */
    public void quickEquip(ServerPlayer player) {
        if (this.isRemoved || !player.isAlive()) {
            return;
        }
        List<ItemStack> before = this.snapshot();
        try {
            for (var item : this.items) {
                if (!item.isEmpty() && item.inventoryMask() != null) {
                    item.inventoryMask().moveToPlayerExactly(player, item.stack(), item.slot(), item.optionalData());
                }
            }
            for (var item : this.items) {
                if (!item.isEmpty()) {
                    if (item.inventoryMask() == null || !item.inventoryMask().moveToPlayerClosest(player, item.stack(), item.slot(), item.optionalData())) {
                        VanillaInventoryMask.INSTANCE.moveToPlayerClosest(player, item.stack(), -1, null);
                    }
                }
            }
            // the owner is the opener when nobody opened it before
            this.payXp(player);
        } catch (Exception e) {
            GravesMod.LOGGER.error("Failed to restore obelisk {} to {}", this.id, player.getPlainTextName(), e);
        } finally {
            GraveManager.markDirty();
            player.containerMenu.broadcastChanges();
            player.inventoryMenu.broadcastChanges();
        }
        this.reportTaken(player, before);
        this.removeIfEmpty(player.level().getServer());
    }

    // Removal

    public void removeIfEmpty(MinecraftServer server) {
        if (!this.isRemoved && this.isEmpty() && this.state != GraveState.ROOTED && this.state != GraveState.MEMORIAL) {
            this.destroyGrave(server, GraveRemoval.EMPTIED);
        }
    }

    /**
     * Removes the record and its block. Nothing drops on any reason except ADMIN (the one exception: the stacks go
     * through GravesApi's drop hook, the XP as orbs).
     */
    public void destroyGrave(MinecraftServer server, GraveRemoval reason) {
        if (this.isRemoved) {
            return;
        }
        this.isRemoved = true;

        var manager = GraveManager.INSTANCE;
        if (manager != null) {
            manager.remove(this);
        }

        var level = server.getLevel(ResourceKey.create(Registries.DIMENSION, this.location.world()));

        if (reason == GraveRemoval.ADMIN && level != null) {
            for (var entry : this.items) {
                if (!entry.isEmpty()) {
                    GravesApi.adminDrop(level, this.location.blockPos(), entry.stack());
                }
            }
            this.items.clear();
        }
        if (this.xp > 0 && level != null) {
            ExperienceOrb.award(level, Vec3.atCenterOf(this.location.blockPos()), this.xp);
            this.xp = 0;
        }

        for (var player : new ArrayList<>(server.getPlayerList().getPlayers())) {
            if (player.containerMenu instanceof GraveMenu menu && menu.getGrave() == this) {
                player.closeContainer();
            }
        }

        if (level != null && level.hasChunkAt(this.location.blockPos())) {
            removeBlocks(level, this.location.blockPos());
        } else if (manager != null) {
            // nothing loads a chunk synchronously: the block goes on its next load
            manager.addTombstone(this.id, this.location);
        }

        GravesMod.LOGGER.info("[Veldar Graves] removed obelisk {} of {} at {} {} ({})", this.id, this.ownerName,
                this.location.world(), this.location.blockPos().toShortString(), reason);
        GraveRemovedEvent.EVENT.invoker().onRemoved(this, reason);
    }

    /** Replaces both halves with air, or with water where they were waterlogged. */
    public static void removeBlocks(ServerLevel level, BlockPos lower) {
        removeHalf(level, lower.above());
        removeHalf(level, lower);
    }

    /** Replaces one half (if the cell holds one) with air, or with water where it was waterlogged. */
    public static void removeHalf(ServerLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (state.is(GravesRegistry.GRAVE_BLOCK)) {
            boolean water = state.getValue(BlockStateProperties.WATERLOGGED);
            level.setBlock(pos, water ? Blocks.WATER.defaultBlockState() : Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        }
    }

    // Block

    /**
     * Sets both halves and the block entity at the record's position. Returns false when it could not (the record stays
     * and the manager retries next tick).
     */
    public boolean placeBlocks(ServerLevel level) {
        BlockPos lower = this.location.blockPos();
        if (!level.hasChunkAt(lower) || !level.hasChunkAt(lower.above())) {
            return false;
        }
        boolean lowerWater = GraveUtils.holdsWater(level, lower);
        boolean upperWater = GraveUtils.holdsWater(level, lower.above());
        BlockState base = GravesRegistry.GRAVE_BLOCK.defaultBlockState().setValue(GraveBlock.APPEARANCE, this.appearance);
        level.setBlock(lower, base.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER)
                .setValue(BlockStateProperties.WATERLOGGED, lowerWater), Block.UPDATE_ALL);
        level.setBlock(lower.above(), base.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER)
                .setValue(BlockStateProperties.WATERLOGGED, upperWater), Block.UPDATE_ALL);
        if (level.getBlockEntity(lower) instanceof GraveBlockEntity entity) {
            entity.setGrave(this);
            return level.getBlockState(lower.above()).is(GravesRegistry.GRAVE_BLOCK);
        }
        return false;
    }

    /** True when both halves and the block entity are in place. */
    public boolean hasBlocks(ServerLevel level) {
        BlockPos lower = this.location.blockPos();
        BlockState low = level.getBlockState(lower);
        BlockState up = level.getBlockState(lower.above());
        return low.is(GravesRegistry.GRAVE_BLOCK) && low.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.LOWER
                && up.is(GravesRegistry.GRAVE_BLOCK) && up.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.UPPER
                && level.getBlockEntity(lower) instanceof GraveBlockEntity entity && entity.getGraveId() == this.id;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        Grave other = (Grave) o;
        return this.id == other.id;
    }

    @Override
    public int hashCode() {
        return (int) (31 * this.id);
    }
}
