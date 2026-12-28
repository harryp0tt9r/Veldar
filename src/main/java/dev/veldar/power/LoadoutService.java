package dev.veldar.power;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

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
import dev.veldar.artifact.ArtifactSchema;
import dev.veldar.artifact.OpalData;
import dev.veldar.chase.Atonement;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.data.RuntimeState;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.item.VeldarItems;
import dev.veldar.upgrade.UpgradeAdditions;
import dev.veldar.upgrade.Upgrades;

/**
 * The cached loadout of each player (§5.2): built from both hands and the four armor slots when first asked after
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
		// After Reconciler refreshes the inventory (listeners run in registration order)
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
		Map<PowerSlot, UUID> instances = new EnumMap<>(PowerSlot.class);
		Map<PowerSlot, Loadout.HeldArtifact> artifacts = new EnumMap<>(PowerSlot.class);
		for (PowerSlot slot : SLOTS) {
			ItemStack stack = player.getItemBySlot(slot.equipmentSlot());
			if (!Artifacts.isArtifact(stack) || !fits(stack, slot)) continue;
			Reconciler.reconcile(stack, player, registry);
			AccessResult access = AccessService.check(player.getUUID(), stack, registry);
			ArtifactData data = Artifacts.data(stack);
			instances.put(slot, data.instance());
			artifacts.put(slot, new Loadout.HeldArtifact(stack.getItem(), data));
			MasterEntry master = AccessService.masterEntry(data, registry);
			MasterEntry original = AccessService.originalMasterEntry(stack, data, registry);
			int stage = master != null ? master.stage() : data.stage();
			boolean powered = !data.isMaster() || hasCompatibleOpal(stack, data, original);
			UpgradeAdditions additions = original == null || !powered ? UpgradeAdditions.EMPTY
				: Upgrades.table().additions(data.master().orElseThrow(), original);
			List<PowerGrant> grants = new ArrayList<>(Powers.grants(stack, data));
			grants.addAll(additions.grants());
			for (PowerGrant grant : grants) {
				if (slot == PowerSlot.OFFHAND && (!grant.power().equals(Atonement.POWER)
					|| additions.params().getOrDefault(Atonement.OFFHAND, 0F) <= 0)) continue;
				PowerDef base = Powers.def(grant.power()).orElse(null);
				if (base == null) continue;
				PowerDef def = withParams(base, additions.params());
				boolean sounding = powered && access == AccessResult.GRANTED && stage >= grant.minStage()
					&& tuningAvailable(data.master().orElse(null), original, grant);
				entries.add(new LoadoutEntry(slot, data.instance(), grant, def, access, stage, sounding));
			}
		}
		Loadout loadout = new Loadout(entries, instances, player.level().getServer().getTickCount(), artifacts);
		VeldarAttachments.runtime(player).setLoadout(loadout, generation);
		return loadout;
	}

	private static PowerDef withParams(PowerDef base, Map<String, Float> additions) {
		if (additions.isEmpty()) return base;
		Map<String, Float> params = new LinkedHashMap<>(base.params());
		params.putAll(additions);
		return new PowerDef(base.id(), base.kind(), params, base.property(), base.strength(), base.silentInCombat(), base.drip(), base.defaultOn(), base.skill());
	}

	// An issued master's stage comes from the registry. Other artifacts use their snapshot.
	public static int stage(ArtifactData data, MasterRegistry registry) {
		MasterEntry entry = AccessService.masterEntry(data, registry);
		return entry != null ? entry.stage() : data.stage();
	}

	public static boolean tuningAvailable(ItemStack stack, PowerGrant grant, MasterRegistry registry) {
		ArtifactData data = Artifacts.data(stack);
		if (data == null) return false;
		MasterEntry original = AccessService.originalMasterEntry(stack, data, registry);
		return (!data.isMaster() || hasCompatibleOpal(stack, data, original))
			&& tuningAvailable(data.master().orElse(null), original, grant);
	}

	private static boolean hasCompatibleOpal(ItemStack stack, ArtifactData data, @Nullable MasterEntry original) {
		if (original == null || stack.getCount() != 1 || data.schema() > ArtifactSchema.CURRENT || data.isLegacyMasterPreview()) return false;
		return original.opal().filter(opal -> OpalData.typeOfMaster(data.master().orElseThrow()).filter(opal::fits).isPresent()).isPresent();
	}

	private static boolean tuningAvailable(@Nullable Identifier masterId, @Nullable MasterEntry master, PowerGrant grant) {
		if (grant.requiresTuning().isEmpty()) return true;
		return masterId != null && master != null && Upgrades.table().hasTuning(masterId, master, grant.requiresTuning().get());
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
		return entry.instance().equals(instanceIn(player, entry.slot()));
	}

	// The instance of the artifact in this slot as a build sees it (only in its own slot), null for anything else
	public static @Nullable UUID instanceIn(ServerPlayer player, PowerSlot slot) {
		ItemStack live = player.getItemBySlot(slot.equipmentSlot());
		ArtifactData data = Artifacts.data(live);
		return data != null && fits(live, slot) ? data.instance() : null;
	}

	private static boolean fits(ItemStack stack, PowerSlot slot) {
		return slot == PowerSlot.OFFHAND ? stack.is(VeldarItems.SNAKE_TONGUE) : PowerSlot.of(stack) == slot;
	}

	/**
	 * The safety net of the dispatcher (0.1.10): a slot changed without an equipment event yet (a hotbar scroll, a swap
	 * or an equip handled in the same packet batch as the press, or a player that never ticks). Every slot is compared
	 * with what the build saw, so a slot that gained, lost or changed an artifact rebuilds the loadout once.
	 */
	public static Loadout verified(ServerPlayer player, Loadout loadout) {
		RuntimeState state = VeldarAttachments.runtime(player);
		if (!loadout.artifacts().isEmpty() && (state.loadoutStale(generation) || state.loadout() != loadout)) return rebuild(player);
		for (PowerSlot slot : SLOTS) {
			if (!Objects.equals(instanceIn(player, slot), loadout.instances().get(slot))) return rebuild(player);
			Loadout.HeldArtifact before = loadout.artifacts().get(slot);
			ItemStack live = player.getItemBySlot(slot.equipmentSlot());
			if (before != null && (!live.is(before.item()) || !before.data().equals(Artifacts.data(live)))) return rebuild(player);
		}
		return loadout;
	}

	public static Loadout verified(ServerPlayer player) {
		return verified(player, get(player));
	}

	// The entry of this power that sounds (GRANTED, at its stage) in the verified loadout, or null: what a passive asks
	public static @Nullable LoadoutEntry sounding(ServerPlayer player, Identifier power) {
		for (LoadoutEntry entry : verified(player).entries()) {
			if (entry.sounding() && entry.power().id().equals(power)) return entry;
		}
		return null;
	}
}
