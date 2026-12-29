package dev.veldar.access;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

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
			MasterEntry entry = masterEntry(data, registry);
			if (entry == null) return AccessResult.INVALID;
			return entry.grants(player) ? AccessResult.GRANTED : AccessResult.DENIED;
		}
		return data.isOwner(player) || data.isAllowed(player) ? AccessResult.GRANTED : AccessResult.DENIED;
	}

	// By id, wherever the genuine stack is (/veldar access): an unissued or unknown master answers to nobody
	public static AccessResult canUse(UUID player, Identifier master, MasterRegistry registry) {
		MasterEntry entry = registry.entry(master);
		if (Masters.byId(master).isEmpty() || entry == null || registry.isLost(master, entry.instance())) {
			return AccessResult.INVALID;
		}
		return entry.grants(player) ? AccessResult.GRANTED : AccessResult.DENIED;
	}

	/**
	 * The live entry for an issued master, with primary access for ordinary legacy stacks left by reissue.
	 */
	public static @Nullable MasterEntry masterEntry(ArtifactData data, MasterRegistry registry) {
		if (data.master().isEmpty() || Masters.byId(data.master().get()).isEmpty()
			|| registry.isLost(data.master().get(), data.instance())) return null;
		MasterEntry entry = registry.entry(data.master().get(), data.instance());
		if (entry != null || data.isLegacyMasterPreview()) return entry;
		MasterEntry primary = registry.entry(data.master().get());
		return primary != null && !registry.isLost(data.master().get(), primary.instance()) ? primary : null;
	}

	/** Only the original item of the current issuance can carry installed master upgrades. */
	public static @Nullable MasterEntry originalMasterEntry(ItemStack stack, ArtifactData data, MasterRegistry registry) {
		if (data.master().isEmpty() || !Masters.byId(data.master().get()).map(def -> stack.is(def.item())).orElse(false)
			|| registry.isLost(data.master().get(), data.instance())) return null;
		return registry.entry(data.master().get(), data.instance());
	}

	// A master in any form: an id on the stack or the master's own item (blank)
	public static boolean isMasterStack(ItemStack stack) {
		return Artifacts.isMaster(stack) || Protection.isMasterItem(stack.getItem());
	}

	// The refusal for a held master, a sound to the one who tried: a stranger or an invalid or blank master gets the REFUSE cue
	public static boolean refuse(ServerPlayer player, AccessResult result) {
		return refuses(result) && Cues.play(player, Cues.Cue.REFUSE);
	}

	// A result that does not answer: a stranger or an invalid or blank master
	public static boolean refuses(AccessResult result) {
		return result == AccessResult.DENIED || result.silent();
	}
}
