/*
 * Part of veldar-graves, a fork of Universal Graves 3.13.0+26.3 by Patbox (LGPL-3.0-only).
 * Modified by Veldar, 2026-10-26. See NOTICE and CHANGES.md.
 */
package eu.pb4.graves.grave;

import com.mojang.datafixers.DataFixer;
import eu.pb4.graves.GraveSettings;
import eu.pb4.graves.GravesMod;
import eu.pb4.graves.event.GraveFreshEndedEvent;
import eu.pb4.graves.event.GraveTickEvent;
import eu.pb4.graves.other.Location;
import eu.pb4.graves.registry.GraveBlockEntity;
import eu.pb4.graves.registry.GravesRegistry;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.*;

import static eu.pb4.graves.GravesMod.id;

/**
 * Every record of the server, in one SavedData of the overworld. The block entity holds only an id into this registry.
 * INSTANCE is set when the server starts and cleared when it stops (and again on the next start), so a restart in the
 * same JVM (the game tests) never sees a stale instance.
 */
public final class GraveManager extends SavedData {
    public static GraveManager INSTANCE;
    private final HashMap<UUID, Set<Grave>> byUuid = new HashMap<>();
    private final HashMap<Location, Grave> byLocation = new HashMap<>();
    private final Long2ObjectMap<Grave> byId = new Long2ObjectOpenHashMap<>();
    private final LinkedHashSet<Grave> graves = new LinkedHashSet<>();
    /** Records that could not be decoded: kept verbatim and written back, never served. */
    private final List<CompoundTag> corrupt = new ArrayList<>();
    /** Removed records whose block could not be cleared because the chunk was not loaded. */
    private final Map<Long, Location> tombstones = new LinkedHashMap<>();
    private final Set<Long> needsBlock = new LinkedHashSet<>();
    private final Set<Long> emptyChecks = new LinkedHashSet<>();
    /** FRESH records whose chunk loaded since the last tick: their time is checked on the first tick after the load. */
    private final Set<Long> freshChecks = new LinkedHashSet<>();
    private static final String RECALL_WITHDRAWALS = "RecallWithdrawals";
    private final Set<UUID> recallWithdrawals = new LinkedHashSet<>();
    private long ticker;
    private long currentGraveId = 0;

    public static SavedDataType<GraveManager> getType(MinecraftServer server) {
        return new SavedDataType<>(id("graves"), GraveManager::new,
                ExtraCodecs.converter(NbtOps.INSTANCE)
                        .xmap(
                                nbt -> fromNbt((CompoundTag) nbt, server.registryAccess(), server.getFixerUpper()),
                                manager -> manager.writeNbt(new CompoundTag(), server.registryAccess())),
                null);
    }

    public static void markDirty() {
        if (INSTANCE != null) {
            INSTANCE.setDirty();
        }
    }

    /** Kept with the grave inventory even when taking its last item removes the grave itself. */
    public void recordRecallWithdrawal(UUID transaction) {
        if (this.recallWithdrawals.add(transaction)) this.setDirty();
    }

    public void forgetRecallWithdrawal(UUID transaction) {
        if (this.recallWithdrawals.remove(transaction)) this.setDirty();
    }

    /** Reads proof from the same serialized payload as the grave inventories. */
    public static boolean savedRecallWithdrawal(CompoundTag data, UUID transaction) {
        return data.read(RECALL_WITHDRAWALS, UUIDUtil.CODEC.listOf()).orElseGet(List::of).contains(transaction);
    }

    public void add(Grave grave) {
        if (grave.getId() == -1) {
            grave.setId(this.requestId());
        }

        this.byUuid.computeIfAbsent(grave.getOwnerId(), (v) -> new HashSet<>()).add(grave);
        this.byLocation.put(grave.getLocation(), grave);
        this.byId.put(grave.getId(), grave);
        this.graves.add(grave);
        this.setDirty();
    }

    public void remove(Grave info) {
        if (this.graves.remove(info)) {
            var list = this.byUuid.get(info.getOwnerId());
            this.byLocation.remove(info.getLocation(), info);
            this.byId.remove(info.getId());
            if (list != null) {
                list.remove(info);
                if (list.isEmpty()) {
                    this.byUuid.remove(info.getOwnerId());
                }
            }
            this.needsBlock.remove(info.getId());
            this.emptyChecks.remove(info.getId());
            this.freshChecks.remove(info.getId());
            this.setDirty();
        }
    }

    public CompoundTag writeNbt(CompoundTag nbt, HolderLookup.Provider lookup) {
        ListTag list = new ListTag();

        for (Grave grave : new ArrayList<>(this.graves)) {
            list.add(grave.writeNbt(new CompoundTag(), lookup));
        }
        for (CompoundTag raw : this.corrupt) {
            list.add(raw.copy());
        }
        nbt.put("Graves", list);
        nbt.putInt("Version", 4);
        nbt.putInt("GameVersion", SharedConstants.getCurrentVersion().dataVersion().version());
        nbt.putLong("CurrentGrave", this.currentGraveId);

        ListTag stones = new ListTag();
        for (var entry : this.tombstones.entrySet()) {
            CompoundTag tag = new CompoundTag();
            tag.putLong("Id", entry.getKey());
            entry.getValue().writeData(tag);
            stones.add(tag);
        }
        nbt.put("Tombstones", stones);
        if (!this.recallWithdrawals.isEmpty()) nbt.store(RECALL_WITHDRAWALS, UUIDUtil.CODEC.listOf(), List.copyOf(this.recallWithdrawals));
        return nbt;
    }

    public static GraveManager fromNbt(CompoundTag nbt, HolderLookup.Provider lookup, DataFixer dataFixer) {
        GraveManager manager = new GraveManager();
        int dataVersion = nbt.getIntOr("GameVersion", 3700);
        int current = SharedConstants.getCurrentVersion().dataVersion().version();

        manager.currentGraveId = nbt.getLongOr("CurrentGrave", 0);
        nbt.read(RECALL_WITHDRAWALS, UUIDUtil.CODEC.listOf()).ifPresent(manager.recallWithdrawals::addAll);

        for (var graveNbt : nbt.getListOrEmpty("Graves")) {
            try {
                manager.add(Grave.readNbt((CompoundTag) graveNbt, lookup, dataFixer, dataVersion, current));
            } catch (Exception e) {
                GravesMod.LOGGER.error("[Veldar Graves] CORRUPT obelisk record kept verbatim, its stacks are not served until an admin repairs it: {}", graveNbt, e);
                manager.corrupt.add(((CompoundTag) graveNbt).copy());
            }
        }
        for (var stone : nbt.getListOrEmpty("Tombstones")) {
            try {
                CompoundTag tag = (CompoundTag) stone;
                manager.tombstones.put(tag.getLongOr("Id", -1), Location.readData(tag));
            } catch (Exception e) {
                GravesMod.LOGGER.error("[Veldar Graves] bad tombstone dropped: {}", stone, e);
            }
        }
        return manager;
    }

    public Collection<Grave> getByUuid(UUID uuid) {
        var list = this.byUuid.get(uuid);
        return list != null ? list : Collections.emptyList();
    }

    public Grave getId(long id) {
        return this.byId.get(id);
    }

    public Grave getByLocation(Location location) {
        return this.byLocation.get(location);
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public void moveToLocation(Grave grave, Location location) {
        this.byLocation.remove(grave.getLocation(), grave);
        this.byLocation.put(location, grave);
    }

    public Grave getByLocation(Identifier world, BlockPos pos) {
        return this.getByLocation(new Location(world, pos.immutable()));
    }

    public Grave getByLocation(Level world, BlockPos pos) {
        return this.getByLocation(new Location(world.dimension().identifier(), pos.immutable()));
    }

    /** The record whose column holds this cell (either half), or null. */
    public Grave getAtCell(Identifier world, BlockPos pos) {
        Grave grave = this.getByLocation(world, pos);
        return grave != null ? grave : this.getByLocation(world, pos.below());
    }

    public Collection<Grave> getAll() {
        return this.graves;
    }

    public int corruptCount() {
        return this.corrupt.size();
    }

    public Collection<Long> tombstoneIds() {
        return this.tombstones.keySet();
    }

    public void addTombstone(long id, Location location) {
        this.tombstones.put(id, location);
        this.setDirty();
    }

    /** The block of this record went missing (or was never set): put it back next tick. */
    public void requestBlock(Grave grave) {
        this.needsBlock.add(grave.getId());
    }

    public boolean needsBlock(Grave grave) {
        return this.needsBlock.contains(grave.getId());
    }

    /** A stack left the record: check next tick whether it is empty now (never in the middle of a click). */
    public void checkEmptyLater(Grave grave) {
        this.emptyChecks.add(grave.getId());
    }

    /** A chunk of this dimension loaded: the FRESH records in it get their time checked on the next tick. */
    public void onChunkLoaded(Identifier world, int chunkX, int chunkZ) {
        for (Grave grave : this.graves) {
            Location at = grave.getLocation();
            if (grave.getState() == GraveState.FRESH && at.world().equals(world)
                    && (at.x() >> 4) == chunkX && (at.z() >> 4) == chunkZ) {
                this.freshChecks.add(grave.getId());
            }
        }
    }

    public void tick(MinecraftServer server) {
        if (!this.freshChecks.isEmpty()) {
            for (long id : new ArrayList<>(this.freshChecks)) {
                Grave grave = this.byId.get(id);
                if (grave != null && this.isLoaded(server, grave)) {
                    this.freshChecked(server, grave);
                }
            }
            this.freshChecks.clear();
        }
        if (!this.emptyChecks.isEmpty()) {
            for (long id : new ArrayList<>(this.emptyChecks)) {
                Grave grave = this.byId.get(id);
                if (grave != null) {
                    grave.removeIfEmpty(server);
                }
            }
            this.emptyChecks.clear();
        }

        if (!this.needsBlock.isEmpty()) {
            for (long id : new ArrayList<>(this.needsBlock)) {
                Grave grave = this.byId.get(id);
                if (grave == null || this.restoreBlock(server, grave)) {
                    this.needsBlock.remove(id);
                }
            }
        }

        this.ticker++;
        if (this.ticker >= 20) {
            this.ticker = 0;
            this.secondPass(server);
        }
    }

    private void secondPass(MinecraftServer server) {
        // One record at a time: a listener that throws for one record must not stop the repair, the FRESH end and the tick
        // event of every record after it (it would, every second, until the listener is fixed)
        for (var grave : this.graves.toArray(new Grave[0])) {
            try {
                if (grave.isRemoved() || !this.isLoaded(server, grave)) {
                    continue;
                }
                ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION, grave.getLocation().world()));
                if (!grave.hasBlocks(level)) {
                    this.needsBlock.add(grave.getId());
                }
                this.freshChecked(server, grave);
                GraveTickEvent.EVENT.invoker().onTick(grave, level);
            } catch (Throwable e) {
                GravesMod.LOGGER.error("[Veldar Graves] the per-second pass failed for obelisk {}", grave.getId(), e);
            }
        }

        try {
            if (!this.tombstones.isEmpty()) {
                var it = this.tombstones.entrySet().iterator();
                while (it.hasNext()) {
                    var entry = it.next();
                    ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION, entry.getValue().world()));
                    if (level != null && level.hasChunkAt(entry.getValue().blockPos()) && level.hasChunkAt(entry.getValue().blockPos().above())) {
                        BlockPos lower = entry.getValue().blockPos();
                        // a record that took this column again since must keep its blocks
                        if (this.getByLocation(entry.getValue()) == null) {
                            Grave.removeBlocks(level, lower);
                        }
                        it.remove();
                        this.setDirty();
                    }
                }
            }
        } catch (Exception e) {
            GravesMod.LOGGER.error("Failed to clear tombstones!", e);
        }
    }

    /** Whether the record's chunk (both cells of its column) is loaded: only then its block, time and tick event are looked at. */
    private boolean isLoaded(MinecraftServer server, Grave grave) {
        ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION, grave.getLocation().world()));
        return level != null && level.hasChunkAt(grave.getLocation().blockPos()) && level.hasChunkAt(grave.getLocation().blockPos().above());
    }

    private void freshChecked(MinecraftServer server, Grave grave) {
        try {
            this.checkFresh(server, grave);
        } catch (Throwable e) {
            GravesMod.LOGGER.error("[Veldar Graves] ending the FRESH time of obelisk {} failed", grave.getId(), e);
        }
    }

    /**
     * Ends the FRESH time when it is up: the overworld's game time has reached creation + obelisk.fresh_ticks (game time, so a
     * stopped server counts nothing and real time never matters). Returns true when it ended now.
     */
    public boolean checkFresh(MinecraftServer server, Grave grave) {
        if (grave.isRemoved() || grave.getState() != GraveState.FRESH
                || server.overworld().getGameTime() < grave.getGameCreationTime() + GraveSettings.obelisk.freshTicks) {
            return false;
        }
        this.endFresh(server.getLevel(ResourceKey.create(Registries.DIMENSION, grave.getLocation().world())), grave);
        return true;
    }

    private void endFresh(@org.jetbrains.annotations.Nullable ServerLevel level, Grave grave) {
        // 0.2: the outcome is OPEN for good. The root check of 0.3.14 plugs in through GravesApi.
        GraveState outcome = eu.pb4.graves.GravesApi.rootCheck(grave);
        grave.setState(outcome, grave.getPower());
        // the clients carve and light the obelisk by the state the block entity holds: send the new one
        if (level != null && level.hasChunkAt(grave.getLocation().blockPos())
                && level.getBlockEntity(grave.getLocation().blockPos()) instanceof GraveBlockEntity entity && entity.getGraveId() == grave.getId()) {
            entity.setGrave(grave);
        }
        try {
            GraveFreshEndedEvent.EVENT.invoker().onFreshEnded(grave, outcome);
        } catch (Throwable e) {
            GravesMod.LOGGER.error("[Veldar Graves] a listener of FRESH_ENDED failed for obelisk {}", grave.getId(), e);
        }
    }

    /** Puts a missing block back: in place when the column is free, else on the next valid column by the ladder. */
    private boolean restoreBlock(MinecraftServer server, Grave grave) {
        ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION, grave.getLocation().world()));
        if (level == null) {
            return false;
        }
        BlockPos lower = grave.getLocation().blockPos();
        if (!level.hasChunkAt(lower) || !level.hasChunkAt(lower.above())) {
            return false;
        }
        if (grave.hasBlocks(level)) {
            return true;
        }
        if (!eu.pb4.graves.other.GravePlacement.fits(level, lower, grave)) {
            // the column is taken now: the ladder picks the next one (the record's own halves do not count as taken)
            var spot = eu.pb4.graves.other.GravePlacement.find(level, lower, null, grave);
            if (!spot.pos().equals(lower)) {
                grave.setLocation(grave.getLocation().withPos(spot.pos()));
                this.clearOldColumn(level, lower);
            }
        }
        boolean placed = grave.placeBlocks(level);
        if (placed) {
            GravesMod.LOGGER.warn("[Veldar Graves] obelisk {} of {} put back at {}", grave.getId(), grave.getOwnerName(), grave.getLocation().blockPos().toShortString());
        }
        return placed;
    }

    /** After a move, the half of the old column that still stands goes too (it would be an unbreakable orphan); another record's half stays. */
    private void clearOldColumn(ServerLevel level, BlockPos lower) {
        var world = level.dimension().identifier();
        for (BlockPos pos : new BlockPos[]{lower.above(), lower}) {
            if (this.getAtCell(world, pos) == null) {
                Grave.removeHalf(level, pos);
            }
        }
    }

    public long requestId() {
        long id = this.currentGraveId++;
        this.setDirty();
        return id;
    }

    public void setServer(MinecraftServer server) {
    }
}
