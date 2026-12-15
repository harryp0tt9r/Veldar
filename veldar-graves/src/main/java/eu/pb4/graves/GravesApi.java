/*
 * Part of veldar-graves, a fork of Universal Graves 3.13.0+26.3 by Patbox (LGPL-3.0-only).
 * Modified by Veldar, 2026-10-26. See NOTICE and CHANGES.md.
 */
package eu.pb4.graves;

import com.google.common.collect.BiMap;
import com.google.common.collect.HashBiMap;
import com.google.common.collect.ImmutableList;
import eu.pb4.graves.event.*;
import eu.pb4.graves.grave.*;
import eu.pb4.graves.other.Location;
import eu.pb4.graves.other.VanillaInventoryMask;
import net.fabricmc.fabric.api.event.Event;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Prediction;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentEffectComponents;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/**
 * The public face of the module. The main mod reaches the module only through this class and the events; every
 * callback it sets has a safe default here (LGPL replaceability).
 */
public final class GravesApi {
    private static final BiMap<Identifier, GraveInventoryMask> MASKS_MAP = HashBiMap.create();
    private static final List<GraveInventoryMask> MASKS = new ArrayList<>();

    public static Event<PlayerGraveCreationEvent> CREATION_EVENT = PlayerGraveCreationEvent.EVENT;
    public static Event<GraveValidPosCheckEvent> VALID_POS_CHECK_EVENT = GraveValidPosCheckEvent.EVENT;
    public static Event<PlayerGraveItemAddedEvent> ADD_ITEM_EVENT = PlayerGraveItemAddedEvent.EVENT;
    public static Event<GraveCreatedEvent> CREATED = GraveCreatedEvent.EVENT;
    public static Event<GraveFreshEndedEvent> FRESH_ENDED = GraveFreshEndedEvent.EVENT;
    public static Event<GraveRemovedEvent> REMOVED = GraveRemovedEvent.EVENT;
    public static Event<GraveTickEvent> OBELISK_TICK = GraveTickEvent.EVENT;
    public static Event<GraveStackCapturedEvent> STACK_CAPTURED = GraveStackCapturedEvent.EVENT;
    public static Event<GraveStackTakenEvent> TAKEN = GraveStackTakenEvent.EVENT;

    private static Function<Grave, GraveState> defaultRootCheck = grave -> GraveState.OPEN;
    private static @Nullable Function<Grave, GraveState> rootCheck;
    private static BiFunction<ServerPlayer, ServerLevel, BlockPos> lastGround = (player, level) -> null;
    private static BiPredicate<ServerPlayer, DamageSource> killerIsPlayer = (victim, source) ->
            source.getEntity() instanceof ServerPlayer killer && killer != victim;
    private static BiConsumer<ServerPlayer, ItemStack> leftoverSink = GravesApi::defaultLeftoverSink;
    private static AdminDrop adminDrop = (level, pos, stack) ->
            Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, stack.copy());

    private GravesApi() {
    }

    // Queries

    public static Collection<Grave> getGravesOf(UUID uuid) {
        return GraveManager.INSTANCE != null ? ImmutableList.copyOf(GraveManager.INSTANCE.getByUuid(uuid)) : List.of();
    }

    public static Optional<Grave> getGraveAt(Identifier world, BlockPos pos) {
        return GraveManager.INSTANCE != null ? Optional.ofNullable(GraveManager.INSTANCE.getByLocation(new Location(world, pos))) : Optional.empty();
    }

    /** The record whose column holds this cell (either half). */
    public static Optional<Grave> getGraveAtCell(Identifier world, BlockPos pos) {
        return GraveManager.INSTANCE != null ? Optional.ofNullable(GraveManager.INSTANCE.getAtCell(world, pos)) : Optional.empty();
    }

    public static Optional<Grave> getGraveById(long id) {
        return GraveManager.INSTANCE != null ? Optional.ofNullable(GraveManager.INSTANCE.getId(id)) : Optional.empty();
    }

    public static Collection<Grave> getAllGraves() {
        return GraveManager.INSTANCE != null ? ImmutableList.copyOf(GraveManager.INSTANCE.getAll()) : List.of();
    }

    /**
     * The record of this player's latest death, if it is still standing: the id is kept in his data across a respawn and a
     * restart (the main mod hands the death compass and the coordinates to the owner from it).
     */
    public static Optional<Grave> getLastGraveOf(ServerPlayer player) {
        long id = ((eu.pb4.graves.other.PlayerAdditions) player).graves$lastGrave();
        return id < 0 ? Optional.empty() : getGraveById(id).filter(grave -> !grave.isRemoved());
    }

    /**
     * Whether this player's death would make an obelisk right now: keepInventory off, the registry up, nobody vetoing, at
     * least one stack on him (menus and the grid included). Changes nothing (the void move asks it before the death).
     */
    public static boolean wouldCreateGrave(ServerPlayer player) {
        return eu.pb4.graves.other.GraveUtils.wouldCreate(player);
    }

    /** Records in this dimension whose lower cell is within radius blocks (3D, to the centre of the lower block, inclusive). */
    public static List<Grave> getGravesNear(Identifier world, double x, double y, double z, double radius) {
        List<Grave> out = new ArrayList<>();
        if (GraveManager.INSTANCE == null) {
            return out;
        }
        double r2 = radius * radius;
        for (Grave grave : GraveManager.INSTANCE.getAll()) {
            Location at = grave.getLocation();
            if (!at.world().equals(world)) {
                continue;
            }
            double dx = at.x() + 0.5 - x;
            double dy = at.y() + 0.5 - y;
            double dz = at.z() + 0.5 - z;
            if (dx * dx + dy * dy + dz * dz <= r2) {
                out.add(grave);
            }
        }
        return out;
    }

    /**
     * Removes the stack(s) the matcher accepts from a record; an emptied FRESH or OPEN obelisk is then removed with
     * EMPTIED. Works with the chunk unloaded (the record is the source of truth). Consumer: Призыв (0.3.15).
     */
    public static boolean removeStack(MinecraftServer server, long graveId, Predicate<ItemStack> matcher) {
        Grave grave = GraveManager.INSTANCE != null ? GraveManager.INSTANCE.getId(graveId) : null;
        return grave != null && grave.removeStack(matcher, server);
    }

    // Callbacks the main mod sets

    /** Decides how a FRESH obelisk ends (OPEN or ROOTED). Default: always OPEN (0.3.14 plugs the root check in). */
    public static void setRootCheck(Function<Grave, GraveState> check) {
        rootCheck = check;
    }

    public static void setDefaultRootCheck(Function<Grave, GraveState> check) {
        defaultRootCheck = check;
    }

    public static GraveState rootCheck(Grave grave) {
        try {
            GraveState state = (rootCheck == null ? defaultRootCheck : rootCheck).apply(grave);
            return state == GraveState.ROOTED ? GraveState.ROOTED : GraveState.OPEN;
        } catch (Throwable e) {
            GravesMod.LOGGER.error("Root check failed for obelisk {}, ending it as OPEN", grave.getId(), e);
            return GraveState.OPEN;
        }
    }

    /** The XP that goes in (default: min(level x 7, 100)). */
    public static void setXpCalculation(ToIntFunction<ServerPlayer> function) {
        eu.pb4.graves.other.GravesXPCalculation.set(function);
    }

    /** The player's last solid ground in this dimension, or null (void deaths; the ladder's fallback). */
    public static void setLastGroundSupplier(BiFunction<ServerPlayer, ServerLevel, BlockPos> supplier) {
        lastGround = supplier == null ? (player, level) -> null : supplier;
    }

    @Nullable
    public static BlockPos lastGround(ServerPlayer player, ServerLevel level) {
        try {
            return lastGround.apply(player, level);
        } catch (Throwable e) {
            GravesMod.LOGGER.error("Last ground supplier failed", e);
            return null;
        }
    }

    /** Whether this death counts as a death at a player's hands (the PvP flag of the record). */
    public static void setKillerDetector(BiPredicate<ServerPlayer, DamageSource> detector) {
        killerIsPlayer = detector == null ? (victim, source) -> source.getEntity() instanceof ServerPlayer killer && killer != victim : detector;
    }

    public static boolean killerIsPlayer(ServerPlayer victim, DamageSource source) {
        try {
            return killerIsPlayer.test(victim, source);
        } catch (Throwable e) {
            GravesMod.LOGGER.error("Killer detector failed", e);
            return false;
        }
    }

    /** Where a stack goes when the respawn sweep finds no obelisk to put it in (default: the new player's inventory). */
    public static void setLeftoverSink(BiConsumer<ServerPlayer, ItemStack> sink) {
        leftoverSink = sink == null ? GravesApi::defaultLeftoverSink : sink;
    }

    public static void leftover(ServerPlayer fresh, ItemStack stack) {
        leftoverSink.accept(fresh, stack);
    }

    private static void defaultLeftoverSink(ServerPlayer fresh, ItemStack stack) {
        VanillaInventoryMask.INSTANCE.moveToPlayerClosest(fresh, stack, -1, null);
        if (!stack.isEmpty()) {
            fresh.getInventory().placeItemBackInInventory(stack, Prediction.SERVER_ONLY);
        }
    }

    /** The one exception to «nothing drops»: an admin removal puts the stacks on the ground through this (default: plain items). */
    public static void setAdminDrop(AdminDrop drop) {
        adminDrop = drop == null ? (level, pos, stack) -> Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, stack.copy()) : drop;
    }

    public static void adminDrop(ServerLevel level, BlockPos pos, ItemStack stack) {
        try {
            adminDrop.drop(level, pos, stack);
        } catch (Throwable e) {
            // the record is gone by now: a stack on the ground beats a lost one
            GravesMod.LOGGER.error("[Veldar Graves] the admin drop failed, dropping {} plainly", stack, e);
            Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, stack.copy());
        }
    }

    @FunctionalInterface
    public interface AdminDrop {
        void drop(ServerLevel level, BlockPos pos, ItemStack stack);
    }

    // Items

    public static boolean canAddItem(ServerPlayer player, ItemStack itemStack) {
        return !itemStack.isEmpty()
                && PlayerGraveItemAddedEvent.EVENT.invoker().canAddItem(player, itemStack) != InteractionResult.FAIL
                && !EnchantmentHelper.has(itemStack, EnchantmentEffectComponents.PREVENT_EQUIPMENT_DROP);
    }

    // Inventory masks

    public static Identifier getInventoryMaskId(GraveInventoryMask inventoryMask) {
        return MASKS_MAP.inverse().get(inventoryMask);
    }

    public static GraveInventoryMask getInventoryMask(Identifier identifier) {
        return MASKS_MAP.get(identifier);
    }

    public static void registerInventoryMask(Identifier identifier, GraveInventoryMask mask) {
        if (!MASKS_MAP.containsKey(identifier)) {
            MASKS_MAP.put(identifier, mask);
            MASKS.add(mask);
        } else {
            throw new RuntimeException("You can't register same mask id twice!");
        }
    }

    public static Collection<GraveInventoryMask> getAllInventoryMasks() {
        return MASKS;
    }

    public static GraveInventoryMask getDefaultedInventoryMask(Identifier identifier) {
        var mask = identifier != null ? getInventoryMask(identifier) : null;
        return mask != null ? mask : VanillaInventoryMask.INSTANCE;
    }

    public static void removeInventoryMask(GraveInventoryMask mask) {
        MASKS.remove(mask);
        MASKS_MAP.inverse().remove(mask);
    }

    public static void removeInventoryMask(Identifier mask) {
        MASKS.remove(MASKS_MAP.remove(mask));
    }
}
