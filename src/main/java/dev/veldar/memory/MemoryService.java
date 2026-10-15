package dev.veldar.memory;

import java.util.Optional;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;

import dev.veldar.Veldar;
import dev.veldar.access.AccessService;
import dev.veldar.artifact.ArtifactMemory;
import dev.veldar.artifact.Artifacts;
import dev.veldar.item.VeldarComponents;
import dev.veldar.power.Ambience;
import dev.veldar.power.LoadoutService;
import dev.veldar.text.Texts;

/**
 * Writes memory counters (§5.6). bump counts for the player who uses the artifact: only with access, in place on the
 * live slot stack, saturating; a rise of the primary counter's tier is announced once (the highest tier reached) and
 * makes the loadout stale, since tier 2 shortens cooldowns. No game event calls bump in 0.1; the 0.2 events will. set is
 * the admin command's write, without an announcement.
 */
public final class MemoryService {
	public enum Result {
		// Nothing in that slot is an artifact, or it has no memory
		NOT_ARTIFACT,
		// The artifact does not answer to the player: stranger, twin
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
		ItemStack stack = player.getItemBySlot(slot);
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
		player.sendOverlayMessage(announcement(stack, def, tierAfter));
		Ambience.MEMORY.play(player);
		Veldar.LOGGER.info("[Veldar] память {} у {}: уровень {} ({} {})", Artifacts.label(stack).getString(), player.getPlainTextName(),
			tierAfter, after.get(counter), counter);
		// Tier 2 changes the cooldown length; the loadout is rebuilt on the next use
		LoadoutService.markDirty(player);
		return Result.TIER_UP;
	}

	// «[Наследие] <name>: <line of the tier>», light purple
	public static Component announcement(ItemStack stack, MemoryDef def, int tier) {
		return Texts.prefixed(Component.translatable(Texts.MEMORY_TIER, Artifacts.label(stack), Component.translatable(def.tierKey(tier)))
			.withStyle(ChatFormatting.LIGHT_PURPLE));
	}

	/**
	 * Sets a counter of the stack, without an announcement (/veldar-memory, 0.1.11; the command marks the holder's
	 * loadout stale). Negative values become 0. Returns the tier of the primary counter afterwards.
	 */
	public static int set(ItemStack stack, String counter, int value) {
		stack.set(VeldarComponents.MEMORY, Artifacts.memory(stack).set(counter, value));
		return MemoryRules.tier(stack);
	}
}
