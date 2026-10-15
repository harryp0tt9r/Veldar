package dev.veldar.power;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;

import dev.veldar.Veldar;
import dev.veldar.access.AccessResult;
import dev.veldar.access.AccessService;
import dev.veldar.access.Reconciler;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Artifacts;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.data.RuntimeState;
import dev.veldar.data.VeldarAttachments;

/**
 * The cached loadout of each player (§5.2): built from the main hand and the four armor slots when first asked after
 * something changed. Marked stale by an equipment change, join, respawn, every registry mutation (one generation counter
 * for all players, so fake players and players in no list follow too) and every service write to a held or worn stack.
 * Server thread only.
 */
public final class LoadoutService {
	// After Fabric's own respawn listener, which copies the runtime state (the cached loadout with it) to the new player
	private static final Identifier AFTER_COPY = Veldar.id("after_attachment_copy");
	private static final List<PowerSlot> SLOTS = List.of(PowerSlot.values());

	// Bumped by every registry mutation; a loadout built at an older generation is rebuilt
	private static long generation;

	private LoadoutService() {
	}

	public static void init() {
		// Fires for hotbar selection, swaps and any component change of a held or worn stack (ItemStack.matches)
		ServerEntityEvents.EQUIPMENT_CHANGE.register((entity, slot, previous, current) -> {
			if (entity instanceof ServerPlayer player) markDirty(player);
		});
		// After the join sweep of Reconciler (listeners run in registration order)
		ServerPlayerEvents.JOIN.register(LoadoutService::markDirty);
		ServerPlayerEvents.AFTER_RESPAWN.addPhaseOrdering(Event.DEFAULT_PHASE, AFTER_COPY);
		ServerPlayerEvents.AFTER_RESPAWN.register(AFTER_COPY, (oldPlayer, newPlayer, alive) -> markDirty(newPlayer));
	}

	// The cached loadout, rebuilt first when stale
	public static Loadout get(ServerPlayer player) {
		RuntimeState state = VeldarAttachments.runtime(player);
		Loadout cached = state.loadout();
		if (cached != null && !state.loadoutStale(generation)) return cached;
		return rebuild(player);
	}

	/**
	 * Builds the loadout now. Every artifact in its own slot is reconciled first (a write there marks the loadout dirty,
	 * which the finished build then clears: the entries already read the written data), then checked; each of its grants
	 * gives one entry.
	 */
	public static Loadout rebuild(ServerPlayer player) {
		MasterRegistry registry = MasterRegistry.get(player.level().getServer());
		List<LoadoutEntry> entries = new ArrayList<>();
		for (PowerSlot slot : SLOTS) {
			ItemStack stack = player.getItemBySlot(slot.equipmentSlot());
			if (!Artifacts.isArtifact(stack) || PowerSlot.of(stack) != slot) continue;
			Reconciler.reconcile(stack, player, registry);
			AccessResult access = AccessService.check(player.getUUID(), stack, registry);
			ArtifactData data = Artifacts.data(stack);
			int stage = stage(data, registry);
			for (PowerGrant grant : Powers.grants(stack, data)) {
				PowerDef def = Powers.def(grant.power()).orElse(null);
				if (def == null) continue;
				boolean sounding = access == AccessResult.GRANTED && stage >= grant.minStage();
				entries.add(new LoadoutEntry(slot, data.instance(), grant, def, access, stage, sounding));
			}
		}
		Loadout loadout = new Loadout(entries, player.level().getServer().getTickCount());
		VeldarAttachments.runtime(player).setLoadout(loadout, generation);
		return loadout;
	}

	// A genuine master's stage is the registry's, whatever the snapshot says; anything else answers with its own
	private static int stage(ArtifactData data, MasterRegistry registry) {
		if (data.master().isPresent()) {
			MasterEntry entry = registry.entry(data.master().get());
			if (entry != null && entry.instance().equals(data.instance())) return entry.stage();
		}
		return data.stage();
	}

	public static void markDirty(ServerPlayer player) {
		VeldarAttachments.runtime(player).markLoadoutDirty();
	}

	// Every loadout of every player is stale: the registry changed (access and stage feed the loadouts)
	public static void invalidateAll() {
		generation++;
	}

	public static boolean isDirty(ServerPlayer player) {
		return VeldarAttachments.runtime(player).loadoutStale(generation);
	}

	// The entry's slot still holds the instance it was built from
	public static boolean carries(ServerPlayer player, LoadoutEntry entry) {
		ItemStack live = player.getItemBySlot(entry.slot().equipmentSlot());
		ArtifactData data = Artifacts.data(live);
		return data != null && data.instance().equals(entry.instance()) && PowerSlot.of(live) == entry.slot();
	}

	/**
	 * The safety net of the dispatcher (0.1.10): a slot changed without an equipment event (between two ticks, or a
	 * player that never ticks) leaves entries of an instance that is no longer there. Then the loadout is rebuilt once;
	 * a slot that gained a stack since the build is the equipment event's job.
	 */
	public static Loadout verified(ServerPlayer player) {
		Loadout loadout = get(player);
		for (LoadoutEntry entry : loadout.entries()) {
			if (!carries(player, entry)) return rebuild(player);
		}
		return loadout;
	}
}
