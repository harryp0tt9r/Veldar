package dev.veldar.access;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;

import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.ArtifactSchema;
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
import dev.veldar.scheduler.VeldarScheduler;
import dev.veldar.text.AdminChannel;
import dev.veldar.text.Texts;

/**
 * Brings a stack up to date when it is touched (§2.9): schema upgrade, the genuine master's snapshot from the
 * registry, the player artifact's sockets and the holder's name, the master's look, and the lodestar's pointer to the
 * Hearth (R2). Writes only on a real change, because a component write on a held tool resets mining. Touched means:
 * the sweep of every online player once a second, a full sweep on join and respawn, and every access check.
 */
public final class Reconciler {
	public static final int SWEEP_PERIOD = 20;

	private Reconciler() {
	}

	public static void init() {
		VeldarScheduler.every(SWEEP_PERIOD, "reconcile", Reconciler::sweepAll);
		// LoadoutService marks the loadout stale on the same two events, after this sweep
		ServerPlayerEvents.JOIN.register(Reconciler::sweep);
		ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> sweep(newPlayer));
	}

	public static boolean reconcile(ItemStack stack, ServerPlayer holder) {
		return reconcile(stack, holder, MasterRegistry.get(holder.level().getServer()));
	}

	// True when the stack changed; holder is null for a stack in no one's hands (adopt)
	public static boolean reconcile(ItemStack stack, @Nullable ServerPlayer holder, MasterRegistry registry) {
		// Every lodestar stack points at the Hearth, a blank or a twin too: the pointer is a look, not a power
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
			MasterEntry e = registry.entry(n.master().get());
			if (def.isPresent() && e != null && e.instance().equals(n.instance())) {
				// The snapshot is the registry projection; comparing the whole of it also carries name refreshes
				if (!matches(n, e)) n = n.withRegistry(e.owner(), e.allowed(), e.stage(), e.revision());
				if (holder != null) registry.noteHolder(n.master().get(), Grant.of(holder));
			}
			// Twins keep their snapshot
		}
		boolean changed = !n.equals(d);
		// In place: the menu's change detection sends the slot to the client
		if (changed) stack.set(VeldarComponents.ARTIFACT, n);
		if (def.isPresent()) changed |= MasterItems.applyLook(stack, def.get(), n.stage());
		// The holder's loadout reads access and stage from the stacks: rebuilt on the next use, not at the next tick
		if (changed && holder != null) LoadoutService.markDirty(holder);
		return changed || aimed;
	}

	private static boolean matches(ArtifactData d, MasterEntry e) {
		return d.accessRevision() == e.revision() && d.stage() == e.stage() && d.owner().equals(e.owner()) && d.allowed().equals(e.allowed());
	}

	public static void sweepAll(MinecraftServer server) {
		sweep(server, server.getPlayerList().getPlayers());
	}

	public static void sweep(ServerPlayer player) {
		sweep(player.level().getServer(), List.of(player));
	}

	/**
	 * Every slot of every player (main inventory, armor, offhand, body and saddle: Inventory.getContainerSize) and the
	 * stack on the cursor; then worn masters that do not answer slip off and their use stops (A45). The watch reports to
	 * admins a genuine instance seen twice in this pass, twins and blank masters (A55): nothing is deleted.
	 */
	public static void sweep(MinecraftServer server, Collection<ServerPlayer> players) {
		MasterRegistry registry = MasterRegistry.get(server);
		Watch watch = new Watch(server, registry);
		for (ServerPlayer player : players) {
			Inventory inventory = player.getInventory();
			for (int slot = 0; slot < inventory.getContainerSize(); slot++) visit(player, inventory.getItem(slot), registry, watch);
			visit(player, player.containerMenu.getCarried(), registry, watch);
			StrangerGuard.enforceWorn(player);
			StrangerGuard.enforceUse(player);
		}
	}

	private static void visit(ServerPlayer player, ItemStack stack, MasterRegistry registry, Watch watch) {
		if (stack.isEmpty()) return;
		reconcile(stack, player, registry);
		watch.see(player, stack);
	}

	// Reports of one sweep pass
	private static final class Watch {
		private final MinecraftServer server;
		private final MasterRegistry registry;
		// Genuine instance -> where it was first seen in this pass
		private final Map<UUID, Grant> genuine = new HashMap<>();

		Watch(MinecraftServer server, MasterRegistry registry) {
			this.server = server;
			this.registry = registry;
		}

		void see(ServerPlayer player, ItemStack stack) {
			AccessResult result = AccessService.check(player.getUUID(), stack, registry);
			Grant holder = Grant.of(player);
			if (result == AccessResult.TWIN) {
				ArtifactData data = stack.get(VeldarComponents.ARTIFACT);
				AdminChannel.sendThrottled(server, "twin:" + data.instance() + ":" + holder.id(), AdminChannel.REPORT_WINDOW,
					Component.translatable(Texts.ADMIN_TWIN_SEEN, Texts.player(holder), Texts.master(data.master().orElseThrow())));
			} else if (result == AccessResult.BLANK) {
				// By the master's own name: a blank renamed on an anvil must not hide which master it is
				Component master = Masters.byItem(stack.getItem()).map(def -> Texts.master(def.id())).orElse(stack.getHoverName());
				AdminChannel.sendThrottled(server, "blank:" + BuiltInRegistries.ITEM.getKey(stack.getItem()) + ":" + holder.id(),
					AdminChannel.REPORT_WINDOW, Component.translatable(Texts.ADMIN_BLANK_SEEN, Texts.player(holder), master));
			} else if (result == AccessResult.GRANTED || result == AccessResult.DENIED) {
				ArtifactData data = stack.get(VeldarComponents.ARTIFACT);
				if (data.master().isEmpty()) return;
				Grant first = genuine.putIfAbsent(data.instance(), holder);
				if (first == null) return;
				// The same genuine instance twice: a clone (creative middle click, a dupe); per instance, so a reissue reports anew
				AdminChannel.sendThrottled(server, "split:" + data.instance(), AdminChannel.REPORT_WINDOW,
					Component.translatable(Texts.ADMIN_SPLIT, Texts.master(data.master().get()), Texts.player(first), Texts.player(holder)));
			}
		}
	}
}
