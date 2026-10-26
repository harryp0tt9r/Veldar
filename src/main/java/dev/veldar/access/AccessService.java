package dev.veldar.access;

import java.util.UUID;

import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Artifacts;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.master.Masters;
import dev.veldar.protect.Protection;
import dev.veldar.text.Cues;

/**
 * Who may use an artifact (§2.8). Masters: the registry decides, the stack's snapshot never does. Player artifacts:
 * the component decides. No admin or operator bypass (D15). Strangers keep the vanilla power of a player artifact;
 * a master that does not answer gives a stranger nothing (A45, StrangerGuard).
 */
public final class AccessService {
	private AccessService() {
	}

	// Brings the stack up to date, then checks it
	public static AccessResult canUse(ServerPlayer player, ItemStack stack) {
		MasterRegistry registry = MasterRegistry.get(player.level().getServer());
		Reconciler.reconcile(stack, player, registry);
		return check(player.getUUID(), stack, registry);
	}

	// The check alone, for code that has just reconciled (the 0.1.9 loadout rebuild)
	public static AccessResult check(ServerPlayer player, ItemStack stack) {
		return check(player.getUUID(), stack, MasterRegistry.get(player.level().getServer()));
	}

	public static AccessResult check(UUID player, ItemStack stack, MasterRegistry registry) {
		ArtifactData data = Artifacts.data(stack);
		if (data == null) return Protection.isMasterItem(stack.getItem()) ? AccessResult.BLANK : AccessResult.NOT_ARTIFACT;
		if (data.master().isPresent()) {
			Identifier id = data.master().get();
			MasterEntry entry = registry.entry(id);
			if (Masters.byId(id).isEmpty() || entry == null || !entry.instance().equals(data.instance())) return AccessResult.TWIN;
			return entry.grants(player) ? AccessResult.GRANTED : AccessResult.DENIED;
		}
		return data.isOwner(player) || data.isAllowed(player) ? AccessResult.GRANTED : AccessResult.DENIED;
	}

	// By id, wherever the genuine stack is (/veldar access): an unissued or unknown master answers to nobody
	public static AccessResult canUse(UUID player, Identifier master, MasterRegistry registry) {
		MasterEntry entry = registry.entry(master);
		if (Masters.byId(master).isEmpty() || entry == null) return AccessResult.TWIN;
		return entry.grants(player) ? AccessResult.GRANTED : AccessResult.DENIED;
	}

	// A master in any form: an id on the stack (genuine, twin, unknown id) or the master's own item (blank)
	public static boolean isMasterStack(ItemStack stack) {
		return Artifacts.isMaster(stack) || Protection.isMasterItem(stack.getItem());
	}

	// The refusal for a held master, a sound to the one who tried: a stranger, a twin and a blank all get the REFUSE cue
	public static boolean refuse(ServerPlayer player, AccessResult result) {
		return refuses(result) && Cues.play(player, Cues.Cue.REFUSE);
	}

	// A result that does not answer: «не признаёт» for a stranger, «молчит» for a twin or a blank
	public static boolean refuses(AccessResult result) {
		return result == AccessResult.DENIED || result.silent();
	}
}
