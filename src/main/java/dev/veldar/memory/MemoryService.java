package dev.veldar.memory;

import java.util.Optional;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;

import dev.veldar.Veldar;
import dev.veldar.access.AccessService;
import dev.veldar.artifact.ArtifactMemory;
import dev.veldar.artifact.Artifacts;
import dev.veldar.item.VeldarComponents;
import dev.veldar.mana.ManaService;
import dev.veldar.power.Ambience;
import dev.veldar.power.LoadoutService;

/**
 * Writes memory counters (§5.6). bump counts for the player who uses the artifact: only with access, in place on the
 * stack, saturating; a rise of the primary counter's tier is told by the resonance sound once (the highest tier reached, no
 * text line since 0.2.14) and makes the loadout stale, since tier 2 shortens cooldowns, and the Ether's reserve and the
 * drip line are worked out again, since each tier adds 3 to the reserve. The game events call it through MemoryHooks (0.2.14),
 * which buffers the tools' counters. set is the admin command's write, without a sound.
 */
public final class MemoryService {
	public enum Result {
		// Nothing in that slot is an artifact, or it has no memory
		NOT_ARTIFACT,
		// The artifact does not answer to the player: stranger or invalid master
		REFUSED,
		// The counter is saturated, or the amount is not positive (no negative memory, D22)
		UNCHANGED,
		BUMPED,
		// Bumped, and the primary counter reached a higher tier: announced
		TIER_UP
	}

	private MemoryService() {
	}

	public static Result bump(ServerPlayer player, EquipmentSlot slot, String counter, int amount) {
		return bump(player, player.getItemBySlot(slot), counter, amount);
	}

	/**
	 * The same for a stack the caller knows is the player's own (worn, held or in his inventory): MemoryHooks flushes its
	 * buffer into the stack found by instance, which may no longer be in the slot it was counted in.
	 */
	public static Result bump(ServerPlayer player, ItemStack stack, String counter, int amount) {
		if (!Artifacts.isArtifact(stack)) return Result.NOT_ARTIFACT;
		Optional<MemoryDef> found = MemoryRules.def(stack);
		if (found.isEmpty()) return Result.NOT_ARTIFACT;
		if (!AccessService.canUse(player, stack).granted()) return Result.REFUSED;
		if (amount <= 0) return Result.UNCHANGED;
		MemoryDef def = found.get();
		ArtifactMemory before = Artifacts.memory(stack);
		ArtifactMemory after = before.bump(counter, amount);
		if (after.equals(before)) return Result.UNCHANGED;
		stack.set(VeldarComponents.MEMORY, after);
		if (!counter.equals(def.counter())) return Result.BUMPED;
		int tierBefore = MemoryRules.tier(def, before);
		int tierAfter = MemoryRules.tier(def, after);
		if (tierAfter <= tierBefore) return Result.BUMPED;
		Ambience.MEMORY.play(player);
		Veldar.LOGGER.info("[Veldar] память {} у {}: уровень {} ({} {})", Artifacts.label(stack).getString(), player.getPlainTextName(),
			tierAfter, after.get(counter), counter);
		// Tier 2 changes the cooldown length; the loadout is rebuilt on the next use
		LoadoutService.markDirty(player);
		// +3 reserve per tier: the flask's size is sent at once and the drip flags are worked out against the new line
		ManaService.reserveChanged(player);
		return Result.TIER_UP;
	}

	/**
	 * Sets a counter of the stack, without an announcement (/veldar memory, 0.1.11; the command marks the holder's
	 * loadout stale). Negative values become 0. Returns the tier of the primary counter afterwards.
	 */
	public static int set(ItemStack stack, String counter, int value) {
		stack.set(VeldarComponents.MEMORY, Artifacts.memory(stack).set(counter, value));
		return MemoryRules.tier(stack);
	}
}
