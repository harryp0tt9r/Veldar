package dev.veldar.artifact;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import net.minecraft.server.players.NameAndId;
import net.minecraft.world.item.ItemStack;

import dev.veldar.Veldar;
import dev.veldar.item.VeldarComponents;
import dev.veldar.memory.MemoryRules;

// Turns an ordinary stack into a player artifact. 0.1: /veldar frame; 0.5: the forge's «оправа» after its price.
public final class ArtifactFactory {
	public enum Result {
		FRAMED,
		ALREADY_ARTIFACT,
		NOT_FRAMEABLE
	}

	private ArtifactFactory() {
	}

	/**
	 * Frames the stack in place for owner: a new instance UUID, sockets from the item's rule, a pinned «framed» notch.
	 * Refuses a stack that is already an artifact or that no socket rule covers.
	 */
	public static Result frame(ItemStack stack, NameAndId owner, int day) {
		if (Artifacts.isArtifact(stack)) return Result.ALREADY_ARTIFACT;
		if (!SocketRules.isFrameable(stack)) return Result.NOT_FRAMEABLE;
		List<Socket> sockets = SocketRules.normalise(stack, List.of(), MemoryRules.tier(stack));
		ArtifactData data = new ArtifactData(ArtifactSchema.CURRENT, UUID.randomUUID(), Optional.empty(), 0,
			sockets, Optional.of(Grant.of(owner)), List.of(), 1, VeldarSeason.CURRENT);
		stack.set(VeldarComponents.ARTIFACT, data);
		// Present from the start, so every later memory write is a value change (no re-equip bob, no mining reset)
		if (!stack.has(VeldarComponents.MEMORY)) stack.set(VeldarComponents.MEMORY, ArtifactMemory.EMPTY);
		Artifacts.addNotch(stack, Notch.framed(owner, day));
		Veldar.LOGGER.info("[Veldar] оправлен {} для {} ({})", stack.getItem(), owner.name(), data.instance());
		return Result.FRAMED;
	}
}
