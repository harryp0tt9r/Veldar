package dev.veldar.artifact;

import java.util.Optional;

import org.jspecify.annotations.Nullable;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import dev.veldar.item.VeldarComponents;

// Reading artifact components off a stack. Identification is by component only, never by item, name or lore.
public final class Artifacts {
	private Artifacts() {
	}

	public static @Nullable ArtifactData data(ItemStack stack) {
		return stack.get(VeldarComponents.ARTIFACT);
	}

	public static boolean isArtifact(ItemStack stack) {
		return stack.has(VeldarComponents.ARTIFACT);
	}

	public static Optional<Identifier> masterId(ItemStack stack) {
		ArtifactData d = data(stack);
		return d == null ? Optional.empty() : d.master();
	}

	public static boolean isMaster(ItemStack stack) {
		return masterId(stack).isPresent();
	}

	public static Optional<ArtifactGroup> group(ItemStack stack) {
		return ArtifactGroup.of(stack);
	}

	public static ArtifactMemory memory(ItemStack stack) {
		return stack.getOrDefault(VeldarComponents.MEMORY, ArtifactMemory.EMPTY);
	}

	public static Notches notches(ItemStack stack) {
		return stack.getOrDefault(VeldarComponents.NOTCHES, Notches.EMPTY);
	}

	// Appends a notch in place; false when all 16 entries are pinned
	public static boolean addNotch(ItemStack stack, Notch notch) {
		Notches before = notches(stack);
		Notches after = before.add(notch);
		if (after == before) return false;
		stack.set(VeldarComponents.NOTCHES, after);
		return true;
	}

	/**
	 * Records the first smith for a completed recipe that tracks its crafter. Call on the server once the craft can
	 * commit, before moving or copying the result into the destination, including on shift-click. The recipe selects
	 * eligible results. Later readers use the smith notch's who UUID for identity and the argument for display.
	 */
	public static boolean recordSmith(ServerPlayer player, ItemStack result) {
		if (result.isEmpty() || notches(result).entries().stream().anyMatch(notch -> Notch.SMITH.equals(notch.kind()))) {
			return false;
		}
		return addNotch(result, Notch.smith(player.nameAndId(), Notch.day(player.level().getServer())));
	}

	// How the stack is named in notices: its display name
	public static Component label(ItemStack stack) {
		return stack.getHoverName();
	}
}
