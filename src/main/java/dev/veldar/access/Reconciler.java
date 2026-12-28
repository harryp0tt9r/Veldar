package dev.veldar.access;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;

import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.ArtifactSchema;
import dev.veldar.artifact.Artifacts;
import dev.veldar.artifact.Grant;
import dev.veldar.artifact.SocketRules;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.hearth.HearthService;
import dev.veldar.item.VeldarComponents;
import dev.veldar.master.MasterDef;
import dev.veldar.master.MasterItems;
import dev.veldar.master.Masters;
import dev.veldar.memory.MemoryRules;
import dev.veldar.power.LoadoutService;
import dev.veldar.text.AdminChannel;
import dev.veldar.text.Texts;

/**
 * Brings a stack up to date when it is touched (§2.9): schema upgrade, the master's snapshot from the
 * registry, the player artifact's sockets and the holder's name, the master's look, and the lodestar's pointer to the
 * Hearth (R2). Writes only on a real change, because a component write on a held tool resets mining. Stacks are
 * reconciled on join, respawn and access.
 */
public final class Reconciler {
	private Reconciler() {
	}

	public static void init() {
		// LoadoutService marks the loadout stale on the same two events, after this refresh
		ServerPlayerEvents.JOIN.register(Reconciler::refreshInventory);
		ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> refreshInventory(newPlayer));
	}

	public static boolean reconcile(ItemStack stack, ServerPlayer holder) {
		return reconcile(stack, holder, MasterRegistry.get(holder.level().getServer()));
	}

	// True when the stack changed; holder is null for a stack in no one's hands (adopt)
	public static boolean reconcile(ItemStack stack, @Nullable ServerPlayer holder, MasterRegistry registry) {
		// Every lodestar stack points at the Hearth, including blank stacks: the pointer is a look, not a power
		boolean aimed = holder != null && HearthService.aim(stack, holder.level().getServer());
		ArtifactData d = stack.get(VeldarComponents.ARTIFACT);
		if (d == null) return aimed;
		// Data written by a newer version of the mod is read, never rewritten: this codec would drop what it does not know
		if (d.schema() > ArtifactSchema.CURRENT) return aimed;
		ArtifactData n = ArtifactSchema.upgrade(d);
		Optional<MasterDef> def = n.master().flatMap(Masters::byId);
		if (n.master().isEmpty()) {
			n = n.withSockets(SocketRules.normalise(stack, n.sockets(), MemoryRules.tier(stack)));
			if (holder != null) n = n.withRefreshedName(holder.nameAndId());
		} else {
			MasterEntry e = AccessService.masterEntry(n, registry);
			if (e != null) {
				// The snapshot is the registry projection; comparing the whole of it also carries name refreshes
				if (!matches(n, e)) n = n.withRegistry(e.owner(), e.allowed(), e.stage(), e.revision());
				if (holder != null && AccessService.originalMasterEntry(stack, n, registry) != null) {
					registry.noteHolder(n.master().get(), n.instance(), Grant.of(holder));
				}
			}
		}
		boolean changedOpal = false;
		if (n.isMaster()) {
			MasterEntry original = AccessService.originalMasterEntry(stack, n, registry);
			var opal = original == null || d.isLegacyMasterPreview() || stack.getCount() != 1 ? null : original.opal().orElse(null);
			changedOpal = !Objects.equals(stack.get(VeldarComponents.OPAL), opal);
			if (changedOpal) stack.set(VeldarComponents.OPAL, opal);
			List<Identifier> installed = opal == null ? List.of() : opal.tuning();
			if (!n.upgrades().equals(installed)) n = n.withUpgrades(installed);
		}
		boolean changed = !n.equals(d);
		// In place: the menu's change detection sends the slot to the client
		if (changed) stack.set(VeldarComponents.ARTIFACT, n);
		if (def.isPresent()) changed |= MasterItems.applyLook(stack, def.get(), n.stage());
		// The holder's loadout reads access and stage from the stacks: rebuilt on the next use, not at the next tick
		if ((changed || changedOpal) && holder != null) LoadoutService.markDirty(holder);
		return changed || changedOpal || aimed;
	}

	/** Also refreshes masters taken into an inventory from a chest after the player joined. */
	public static void refreshOpal(ItemStack stack, ServerPlayer player) {
		ArtifactData data = Artifacts.data(stack);
		if (data == null || !data.isMaster() || data.schema() > ArtifactSchema.CURRENT) return;
		MasterRegistry registry = MasterRegistry.get(player.level().getServer());
		MasterEntry original = AccessService.originalMasterEntry(stack, data, registry);
		var opal = original == null || data.isLegacyMasterPreview() || stack.getCount() != 1 ? null : original.opal().orElse(null);
		if (!Objects.equals(stack.get(VeldarComponents.OPAL), opal)) reconcile(stack, player, registry);
	}

	private static void reportBlank(ServerPlayer holder, ItemStack stack, MasterDef master) {
		String key = "blank:" + BuiltInRegistries.ITEM.getKey(stack.getItem()) + ":" + holder.getUUID();
		AdminChannel.sendThrottled(holder.level().getServer(), key, AdminChannel.REPORT_WINDOW,
			Component.translatable(Texts.ADMIN_BLANK_SEEN, Texts.player(Grant.of(holder)), Texts.master(master.id())));
	}

	private static boolean matches(ArtifactData d, MasterEntry e) {
		return d.accessRevision() == e.revision() && d.stage() == e.stage() && d.owner().equals(e.owner()) && d.allowed().equals(e.allowed());
	}

	// Reconcile inventories and the cursor once as the player joins or respawns.
	public static void refreshInventory(ServerPlayer player) {
		MasterRegistry registry = MasterRegistry.get(player.level().getServer());
		Inventory inventory = player.getInventory();
		for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
			refreshSlot(inventory.getItem(slot), player, registry);
		}
		refreshSlot(player.containerMenu.getCarried(), player, registry);
		StrangerGuard.enforceWorn(player);
		StrangerGuard.enforceUse(player);
	}
	/** Updates an online original wherever the ordinary player menu tracks it. */
	public static void refreshOriginal(ServerPlayer player, MasterRegistry registry, Identifier master, UUID instance) {
		Inventory inventory = player.getInventory();
		boolean changed = false;
		for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
			changed |= refreshMatching(inventory.getItem(slot), player, registry, master, instance);
		}
		changed |= refreshMatching(player.containerMenu.getCarried(), player, registry, master, instance);
		if (changed) inventory.setChanged();
	}

	private static boolean refreshMatching(ItemStack stack, ServerPlayer player, MasterRegistry registry,
			Identifier master, UUID instance) {
		ArtifactData data = Artifacts.data(stack);
		return data != null && data.instance().equals(instance) && data.master().filter(master::equals).isPresent()
			&& reconcile(stack, player, registry);
	}

	private static void refreshSlot(ItemStack stack, ServerPlayer player, MasterRegistry registry) {
		if (stack.isEmpty()) return;
		reconcile(stack, player, registry);
		if (!stack.has(VeldarComponents.ARTIFACT)) {
			Masters.byItem(stack.getItem()).ifPresent(def -> reportBlank(player, stack, def));
		}
	}

}
