/*
 * Part of veldar-graves, a fork of Universal Graves 3.13.0+26.3 by Patbox (LGPL-3.0-only).
 * Modified by Veldar, 2026-10-26. See NOTICE and CHANGES.md.
 */
package eu.pb4.graves.other;

import eu.pb4.graves.GravesApi;
import eu.pb4.graves.GravesMod;
import eu.pb4.graves.event.GraveCreatedEvent;
import eu.pb4.graves.event.GraveStackCapturedEvent;
import eu.pb4.graves.event.PlayerGraveCreationEvent;
import eu.pb4.graves.grave.Grave;
import eu.pb4.graves.grave.GraveInventoryMask;
import eu.pb4.graves.grave.GraveManager;
import eu.pb4.graves.grave.PositionedItemStack;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.util.Prediction;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.BeaconMenu;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.gamerules.GameRules;

import java.util.ArrayList;
import java.util.List;

public class GraveUtils {
    private GraveUtils() {
    }

    /** Whether the cell holds water (a source or flowing: a waterlogged half turns it into a source). */
    public static boolean holdsWater(ServerLevel level, BlockPos pos) {
        return level.getFluidState(pos).is(FluidTags.WATER);
    }

    /**
     * Makes the obelisk of a death, atomically in this tick: find the spot, write the record with the stacks, set the
     * block, and only then empty the player (cursor, grid and the open menu's inputs included). Nothing is dropped:
     * with keepInventory on, no stacks, or a veto the call returns and vanilla decides. A failure before the player is
     * emptied removes the record again and rethrows (vanilla then drops what is still on him: a stack on the ground
     * beats a lost one, and never a stack both in a record and on the player).
     */
    public static void createGrave(ServerPlayer player, ServerLevel damageWorld, DamageSource source) {
        if (damageWorld.getGameRules().get(GameRules.KEEP_INVENTORY)) {
            return;
        }
        GraveManager manager = GraveManager.INSTANCE;
        if (manager == null || !PlayerGraveCreationEvent.EVENT.invoker().shouldCreate(player).canCreate()) {
            return;
        }

        List<PositionedItemStack> captured = collect(player);
        if (captured.isEmpty()) {
            // The only stacks may sit in the 2x2 grid or in an open menu's inputs. Closing the menus moves them into the
            // inventory (empty here, so nothing overflows), where they are captured like the rest.
            closeOpenMenus(player);
            captured = collect(player);
            if (captured.isEmpty()) {
                return;
            }
        }

        ServerLevel level = player.level();
        int experience = GravesXPCalculation.calc(player);
        var spot = GravePlacement.find(level, player.blockPosition(), GravesApi.lastGround(player, level));
        Grave grave = Grave.create(manager, player, new Location(level.dimension().identifier(), spot.pos()), experience,
                source.getLocalizedDeathMessage(player), GravesApi.killerIsPlayer(player, source), captured,
                level.getServer().overworld().getGameTime());
        manager.add(grave);

        boolean emptied = false;
        try {
            if (!grave.placeBlocks(level)) {
                // the record holds the stacks: the manager sets the block next tick
                manager.requestBlock(grave);
                GravesMod.LOGGER.warn("[Veldar Graves] could not set the block of obelisk {} at {} now, retrying next tick", grave.getId(), spot.pos().toShortString());
            }

            emptied = true;
            clearCaptured(player);
            player.experienceLevel = 0;
            player.experienceProgress = 0;
            player.totalExperience = 0;
            ((PlayerAdditions) player).graves$setLastGrave(grave.getId());

            closeMenus(player, grave);
            report(grave, captured);
            try {
                GraveCreatedEvent.EVENT.invoker().onCreated(grave);
            } catch (Throwable e) {
                GravesMod.LOGGER.error("[Veldar Graves] a listener of CREATED failed for obelisk {}", grave.getId(), e);
            }
        } catch (Throwable e) {
            if (!emptied) {
                manager.remove(grave);
                if (level.hasChunkAt(spot.pos())) {
                    Grave.removeBlocks(level, spot.pos());
                }
                throw e;
            }
            GravesMod.LOGGER.error("[Veldar Graves] obelisk {} was made but a later step failed; the record holds the stacks", grave.getId(), e);
        }
    }

    /**
     * Whether a death now would make an obelisk: the same checks as createGrave, without touching the player. Stacks that sit
     * only in the 2x2 grid or in the inputs of an open menu count (createGrave closes the menus and takes them).
     */
    public static boolean wouldCreate(ServerPlayer player) {
        if (player.level().getGameRules().get(GameRules.KEEP_INVENTORY) || GraveManager.INSTANCE == null
                || !PlayerGraveCreationEvent.EVENT.invoker().shouldCreate(player).canCreate()) {
            return false;
        }
        if (!collect(player).isEmpty()) {
            return true;
        }
        for (ItemStack craft : craftStacks(player)) {
            if (GravesApi.canAddItem(player, craft)) {
                return true;
            }
        }
        if (player.containerMenu != player.inventoryMenu) {
            for (var slot : player.containerMenu.slots) {
                if (slot.container != player.getInventory() && GravesApi.canAddItem(player, slot.getItem())) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Copies of everything every mask holds. Changes nothing on the player. */
    public static List<PositionedItemStack> collect(ServerPlayer player) {
        List<PositionedItemStack> items = new ArrayList<>();
        for (GraveInventoryMask mask : GravesApi.getAllInventoryMasks()) {
            try {
                mask.addToGrave(player, (stack, slot, nbt) -> items.add(new PositionedItemStack(stack, slot, mask, nbt)));
            } catch (Throwable e) {
                GravesMod.LOGGER.error("Failed to add items from '" + mask.getId() + "'!", e);
            }
        }
        return items;
    }

    public static void clearCaptured(ServerPlayer player) {
        for (GraveInventoryMask mask : GravesApi.getAllInventoryMasks()) {
            try {
                mask.clearCaptured(player);
            } catch (Throwable e) {
                GravesMod.LOGGER.error("Failed to clear items of '" + mask.getId() + "'!", e);
            }
        }
    }

    /**
     * A closing menu moves its inputs (the 2x2 grid, a table, an anvil) and the cursor into the player's inventory
     * unless he is removed or disconnected, and a dead player is neither until respawn. So close them now, while the
     * inventory is empty, and capture what landed there too.
     */
    private static void closeMenus(ServerPlayer player, Grave grave) {
        closeOpenMenus(player);
        List<PositionedItemStack> more = collect(player);
        if (!more.isEmpty()) {
            grave.addStacks(more);
            clearCaptured(player);
            report(grave, more);
        }
    }

    private static void closeOpenMenus(ServerPlayer player) {
        try {
            keepMenuInputs(player);
            player.closeContainer();
            // the inventory menu owns the 2x2 grid; closeContainer already closed it when it was the open menu
            player.inventoryMenu.removed(player);
        } catch (Throwable e) {
            GravesMod.LOGGER.error("[Veldar Graves] closing the menu of {} failed", player.getPlainTextName(), e);
        }
    }

    /**
     * Two menus do not use the generic close path: the villager trade screen drops its two input slots on the ground
     * when the player is not alive, and the beacon screen drops its payment slot always (javap 26.3). Move those stacks
     * into the player's inventory first, so that the capture after the close takes them.
     */
    private static void keepMenuInputs(ServerPlayer player) {
        int[] inputs;
        if (player.containerMenu instanceof MerchantMenu) {
            inputs = new int[]{0, 1};
        } else if (player.containerMenu instanceof BeaconMenu) {
            inputs = new int[]{0};
        } else {
            return;
        }
        for (int index : inputs) {
            var slot = player.containerMenu.getSlot(index);
            ItemStack stack = slot.getItem();
            if (!stack.isEmpty()) {
                slot.set(ItemStack.EMPTY);
                player.getInventory().placeItemBackInInventory(stack, Prediction.SERVER_ONLY);
            }
        }
    }

    private static void report(Grave grave, List<PositionedItemStack> stacks) {
        for (PositionedItemStack entry : stacks) {
            try {
                GraveStackCapturedEvent.EVENT.invoker().onCaptured(grave, entry.stack());
            } catch (Throwable e) {
                GravesMod.LOGGER.error("[Veldar Graves] a listener of STACK_CAPTURED failed", e);
            }
        }
    }

    public static void grandExperience(Player player, int experience) {
        player.increaseScore(experience);
        player.experienceProgress += (float)experience / (float)player.getXpNeededForNextLevel();
        player.totalExperience = Mth.clamp(player.totalExperience + experience, 0, 2147483647);

        while(player.experienceProgress < 0.0F) {
            float f = player.experienceProgress * (float)player.getXpNeededForNextLevel();
            if (player.experienceLevel > 0) {
                player.giveExperienceLevels(-1);
                player.experienceProgress = 1.0F + f / (float)player.getXpNeededForNextLevel();
            } else {
                player.giveExperienceLevels(-1);
                player.experienceProgress = 0.0F;
            }
        }

        while(player.experienceProgress >= 1.0F) {
            player.experienceProgress = (player.experienceProgress - 1.0F) * (float)player.getXpNeededForNextLevel();
            player.giveExperienceLevels(1);
            player.experienceProgress /= (float)player.getXpNeededForNextLevel();
        }
    }

    /** Stacks that found no obelisk at respawn, waiting for the new player (keyed by the player's id). */
    private static final java.util.Map<java.util.UUID, List<ItemStack>> PENDING = new java.util.HashMap<>();

    /**
     * Respawn sweep, at the head of PlayerList.respawn (vanilla removes the old player right after, and a removed player's
     * closing menus drop their stacks on the ground): what the dead player's menus and inventory hold after the capture
     * (packets that were in flight at the death) goes into his newest obelisk; with no obelisk left it waits for the
     * new player. Only after a death that made one, and never with keepInventory on (vanilla copies the inventory then).
     */
    public static void sweepBeforeRespawn(ServerPlayer old) {
        long id = ((PlayerAdditions) old).graves$lastGrave();
        if (id < 0 || old.level().getGameRules().get(GameRules.KEEP_INVENTORY)) {
            return;
        }
        List<PositionedItemStack> left = new ArrayList<>();
        try {
            left.addAll(collect(old));
            for (ItemStack craft : craftStacks(old)) {
                if (GravesApi.canAddItem(old, craft)) {
                    left.add(new PositionedItemStack(craft.copy(), -1, VanillaInventoryMask.INSTANCE, null));
                }
            }
        } catch (Throwable e) {
            GravesMod.LOGGER.error("[Veldar Graves] sweep of {} failed", old.getPlainTextName(), e);
            return;
        }
        if (left.isEmpty()) {
            return;
        }
        clearCaptured(old);
        clearCrafts(old);

        Grave grave = GraveManager.INSTANCE != null ? GraveManager.INSTANCE.getId(id) : null;
        if (grave != null && !grave.isRemoved()) {
            grave.addStacks(left);
            report(grave, left);
            GravesMod.LOGGER.info("[Veldar Graves] {} stack(s) left on {} at respawn went into obelisk {}", left.size(), old.getPlainTextName(), id);
        } else {
            GravesMod.LOGGER.warn("[Veldar Graves] obelisk {} of {} is gone: {} stack(s) wait for his new inventory", id, old.getPlainTextName(), left.size());
            List<ItemStack> waiting = PENDING.computeIfAbsent(old.getUUID(), key -> new ArrayList<>());
            for (PositionedItemStack entry : left) {
                waiting.add(entry.stack());
            }
        }
    }

    /** The new player gets what had no obelisk to go to (through GravesApi.setLeftoverSink: free slot first, never lost). */
    public static void deliverPending(ServerPlayer fresh) {
        List<ItemStack> waiting = PENDING.remove(fresh.getUUID());
        if (waiting != null) {
            for (ItemStack stack : waiting) {
                GravesApi.leftover(fresh, stack);
            }
        }
    }

    public static void clearPending() {
        PENDING.clear();
    }

    private static List<ItemStack> craftStacks(ServerPlayer player) {
        List<ItemStack> out = new ArrayList<>();
        var grid = player.inventoryMenu.getCraftSlots();
        for (int i = 0; i < grid.getContainerSize(); i++) {
            out.add(grid.getItem(i));
        }
        return out;
    }

    private static void clearCrafts(ServerPlayer player) {
        var grid = player.inventoryMenu.getCraftSlots();
        for (int i = 0; i < grid.getContainerSize(); i++) {
            if (GravesApi.canAddItem(player, grid.getItem(i))) {
                grid.setItem(i, ItemStack.EMPTY);
            }
        }
    }
}
