package dev.veldar.master;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;

import dev.veldar.Veldar;
import dev.veldar.access.AccessService;
import dev.veldar.access.Reconciler;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.ArtifactSchema;
import dev.veldar.artifact.Artifacts;
import dev.veldar.artifact.Grant;
import dev.veldar.artifact.OpalData;
import dev.veldar.artifact.Notch;
import dev.veldar.artifact.VeldarSeason;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.net.MasterViewPayload;
import dev.veldar.net.VeldarNetworking;
import dev.veldar.power.LoadoutService;
import dev.veldar.recall.Recall;
import dev.veldar.text.Cues;
import dev.veldar.upgrade.UpgradeStep;
import dev.veldar.upgrade.UpgradeTable;
import dev.veldar.upgrade.Upgrades;

import org.jspecify.annotations.Nullable;
import dev.veldar.text.Cues.Cue;

/**
 * Issue, owner, stage and access of the masters, by id and wherever the stack is: the registry changes at once, the
 * client view follows at once, the stack's own snapshot on its next touch (Reconciler). The commands of 0.1.11 call
 * this; players the change concerns are told in chat when online.
 */
public final class MasterService {
	public record Issued(ItemStack stack, MasterEntry entry) {
	}

	public enum AdoptResult {
		ADOPTED,
		ALREADY_ISSUED,
		NOT_A_MASTER,
		UNKNOWN_MASTER
	}

	public enum PromoteSource {
		ADMIN,
		RITE
	}

	public sealed interface Promotion permits Promotion.Stage, Promotion.Tuning, Promotion.All {
		record Stage(int stage) implements Promotion {
		}

		record Tuning(Identifier tuning) implements Promotion {
		}

		record All() implements Promotion {
		}
	}

	public enum PromoteStatus {
		CHANGED,
		UNCHANGED,
		PARTIAL,
		NO_ENTRY,
		UNKNOWN_MASTER,
		UNKNOWN_TUNING,
		UNAVAILABLE,
		OUT_OF_RANGE
	}

	public record PromoteResult(PromoteStatus status, @Nullable MasterEntry entry, List<PromoteResult> steps) {
		public PromoteResult {
			steps = List.copyOf(steps);
		}

		private PromoteResult(PromoteStatus status, @Nullable MasterEntry entry) {
			this(status, entry, List.of());
		}

		public boolean changed() {
			return status == PromoteStatus.CHANGED || steps.stream().anyMatch(PromoteResult::changed);
		}
	}

	private MasterService() {
	}

	/** Records an original stack lost to durability, despawn or destruction in the world. */
	public static void markLost(MinecraftServer server, ItemStack stack) {
		ArtifactData data = Artifacts.data(stack);
		if (stack.getCount() != 1 || data == null || data.master().isEmpty()
				|| data.isLegacyMasterPreview() || data.schema() > ArtifactSchema.CURRENT) return;
		MasterRegistry registry = MasterRegistry.get(server);
		Identifier master = data.master().orElseThrow();
		if (AccessService.originalMasterEntry(stack, data, registry) != null && registry.markLost(master, data.instance())) {
			Veldar.LOGGER.info("[Veldar] утрачена вещь {} ({})", master, data.instance());
		}
	}

	public static void init() {
		ServerPlayerEvents.JOIN.register(MasterService::onJoin);
	}

	// Names follow renames, then the joining client gets the view its tooltips need
	private static void onJoin(ServerPlayer player) {
		MasterRegistry registry = MasterRegistry.get(player.level().getServer());
		registry.refreshNames(player.getUUID(), player.getPlainTextName());
		VeldarNetworking.sendView(player, MasterViewPayload.of(registry));
	}

	// Called by the registry after every change the clients see
	public static void registryChanged(MinecraftServer server, MasterRegistry registry) {
		VeldarNetworking.broadcastView(server, registry);
		// Access and stage feed the loadouts: every one is rebuilt on its next use
		LoadoutService.invalidateAll();
	}

	// A new master stack for target at the issued stage (1); empty when the id is already issued (reissue replaces it)
	public static Optional<Issued> issue(MinecraftServer server, MasterDef def, NameAndId target) {
		return issue(server, def, target, MasterRegistry.ISSUED_STAGE);
	}

	// As issue, at the stage the give command named
	public static Optional<Issued> issue(MinecraftServer server, MasterDef def, NameAndId target, int stage) {
		if (MasterRegistry.get(server).entry(def.id()) != null) return Optional.empty();
		return Optional.of(mint(server, def, target, stage, false));
	}

	// Issues another stack and replaces the registry entry for this master
	public static Issued reissue(MinecraftServer server, MasterDef def, NameAndId target) {
		return reissue(server, def, target, MasterRegistry.ISSUED_STAGE);
	}

	public static Issued reissue(MinecraftServer server, MasterDef def, NameAndId target, int stage) {
		return mint(server, def, target, stage, false);
	}

	public static Issued issueAdditional(MinecraftServer server, MasterDef def, NameAndId target, int stage) {
		return mint(server, def, target, stage, true);
	}

	public static Issued forge(ServerPlayer player, MasterDef def, OpalData opal) {
		MinecraftServer server = player.level().getServer();
		boolean additional = MasterRegistry.get(server).entry(def.id()) != null;
		return mint(server, def, player.nameAndId(), MasterRegistry.ISSUED_STAGE, additional, opal);
	}

	private static Issued mint(MinecraftServer server, MasterDef def, NameAndId target, int stage, boolean additional) {
		return mint(server, def, target, stage, additional, OpalData.CLEAN.charged());
	}

	private static Issued mint(MinecraftServer server, MasterDef def, NameAndId target, int stage, boolean additional, OpalData opal) {
		UUID instance = UUID.randomUUID();
		MasterRegistry registry = MasterRegistry.get(server);
		long tick = server.overworld().getGameTime();
		MasterEntry entry = additional ? registry.issueAdditional(def.id(), Grant.of(target), instance, tick, stage, opal)
			: registry.issue(def.id(), Grant.of(target), instance, tick, stage, opal);
		ArtifactData data = new ArtifactData(ArtifactSchema.CURRENT, instance, Optional.of(def.id()), entry.stage(), List.of(),
			entry.owner(), entry.allowed(), entry.revision(), VeldarSeason.CURRENT);
		ItemStack stack = MasterItems.create(def, server.registryAccess(), data);
		Reconciler.reconcile(stack, null, registry);
		Artifacts.addNotch(stack, Notch.issued(target, Notch.day(server)));
		Veldar.LOGGER.info("[Veldar] вручена {} игроку {} ({}, ревизия {})", def.id(), target.name(), instance, entry.revision());
		return new Issued(stack, entry);
	}

	public enum TransferResult {
		TRANSFERRED, INVALID_RECIPIENT, INVALID_ITEM, NOT_OWNER, RECALL_PENDING, INVENTORY_FULL
	}

	/** Moves the current main-hand stack after both ownership and the destination slot have been checked. */
	public static TransferResult transfer(ServerPlayer from, ServerPlayer to) {
		MinecraftServer server = from.level().getServer();
		if (!from.isAlive() || from.isSpectator() || from.getUUID().equals(to.getUUID()) || !to.isAlive()
			|| to.isSpectator() || server.getPlayerList().getPlayer(to.getUUID()) != to) return TransferResult.INVALID_RECIPIENT;
		ItemStack stack = from.getMainHandItem();
		ArtifactData data = Artifacts.data(stack);
		MasterRegistry registry = MasterRegistry.get(server);
		if (stack.getCount() != 1 || data == null || data.schema() > ArtifactSchema.CURRENT || data.isLegacyMasterPreview()) {
			return TransferResult.INVALID_ITEM;
		}
		MasterEntry entry = AccessService.originalMasterEntry(stack, data, registry);
		if (entry == null) return TransferResult.INVALID_ITEM;
		if (!entry.isOwner(from.getUUID())) return TransferResult.NOT_OWNER;
		Identifier id = data.master().orElseThrow();
		if (Recall.pending(id, data.instance())) return TransferResult.RECALL_PENDING;
		Inventory destination = to.getInventory();
		int slot = destination.getFreeSlot();
		if (slot < 0) return TransferResult.INVENTORY_FULL;

		from.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
		destination.setItem(slot, stack);
		registry.transfer(id, data.instance(), from.getUUID(), Grant.of(to));
		Reconciler.reconcile(stack, to, registry);
		from.getInventory().setChanged();
		destination.setChanged();
		from.containerMenu.broadcastChanges();
		to.containerMenu.broadcastChanges();
		Cues.play(from, Cue.ACK);
		Cues.play(to, Cue.DONE);
		Veldar.LOGGER.info("[Veldar] передана {} ({}) от {} игроку {}", id, data.instance(), from.nameAndId(), to.nameAndId());
		return TransferResult.TRANSFERRED;
	}

	/**
	 * A new owner; the stage drops to «очнулась» (A47), memory stays. The old owner keeps no access. Both hear a cue when
	 * online.
	 */
	public static MasterRegistry.Change setOwner(MinecraftServer server, Identifier id, NameAndId owner) {
		MasterEntry primary = MasterRegistry.get(server).entry(id);
		return primary == null ? MasterRegistry.Change.NO_ENTRY : setOwner(server, id, primary.instance(), owner);
	}

	public static MasterRegistry.Change setOwner(MinecraftServer server, Identifier id, UUID instance, NameAndId owner) {
		MasterRegistry registry = MasterRegistry.get(server);
		MasterEntry before = registry.entry(id, instance);
		MasterRegistry.Change change = registry.setOwner(id, instance, Grant.of(owner));
		if (change != MasterRegistry.Change.CHANGED) return change;
		MasterEntry after = registry.entry(id, instance);
		Veldar.LOGGER.info("[Veldar] владелец {} ({}): {} -> {}, ступень {}", id, instance, before.owner().map(Grant::name).orElse("-"), owner.name(),
			after.stage());
		tell(server, owner.id(), Cue.DONE);
		before.owner().ifPresent(old -> tell(server, old.id(), Cue.INTERRUPT));
		return change;
	}

	public static boolean ritePreflight(MinecraftServer server, Identifier master, UUID instance, UUID owner, int revision, int targetStage) {
		MasterEntry entry = MasterRegistry.get(server).entry(master, instance);
		return entry != null && entry.isOwner(owner) && entry.revision() == revision
			&& entry.stage() == targetStage - 1 && Masters.byId(master).map(def -> def.maxStage() >= targetStage).orElse(false);
	}

	public static PromoteResult promoteRite(MinecraftServer server, Identifier master, UUID instance, UUID owner, int revision) {
		return promoteRite(server, master, instance, owner, revision, 2);
	}

	public static PromoteResult promoteRite(MinecraftServer server, Identifier master, UUID instance, UUID owner, int revision,
			int targetStage) {
		if (!ritePreflight(server, master, instance, owner, revision, targetStage)) {
			return new PromoteResult(PromoteStatus.UNAVAILABLE, MasterRegistry.get(server).entry(master, instance));
		}
		PromoteResult result = promote(server, master, instance, new Promotion.Stage(targetStage), PromoteSource.RITE, false);
		if (targetStage == 2 && result.changed()) {
			ServerPlayer player = server.getPlayerList().getPlayer(owner);
			if (player != null) dev.veldar.mana.ManaService.warm(player);
		}
		return result;
	}

	/** Shared preflight for timed rites and the registry mutation used by all promotion paths. */
	public static PromoteStatus tuningStatus(Identifier master, MasterEntry entry, Identifier tuning) {
		UpgradeTable table = Upgrades.table();
		Optional<UpgradeStep> definition = table.tuning(master, tuning);
		if (definition.isEmpty()) return PromoteStatus.UNKNOWN_TUNING;
		var type = OpalData.typeOfMaster(master);
		var opal = entry.opal();
		UpgradeStep step = definition.orElseThrow();
		if (type.isEmpty() || opal.isEmpty() || !opal.orElseThrow().fits(type.orElseThrow())
				|| entry.stage() < step.requiredStage()) return PromoteStatus.UNAVAILABLE;
		if (entry.tuning().contains(tuning)) return PromoteStatus.UNCHANGED;
		return table.conflicts(step, entry.tuning()) ? PromoteStatus.UNAVAILABLE : PromoteStatus.CHANGED;
	}

	public static PromoteResult promote(MinecraftServer server, Identifier master, Promotion promotion, PromoteSource source,
			boolean force) {
		MasterEntry entry = MasterRegistry.get(server).entry(master);
		return entry == null ? new PromoteResult(PromoteStatus.NO_ENTRY, null)
			: promote(server, master, entry.instance(), promotion, source, force);
	}

	public static PromoteResult promote(MinecraftServer server, Identifier master, UUID instance, Promotion promotion,
			PromoteSource source, boolean force) {
		MasterRegistry registry = MasterRegistry.get(server);
		MasterEntry entry = registry.entry(master, instance);
		if (entry == null) return new PromoteResult(PromoteStatus.NO_ENTRY, null);
		if (Masters.byId(master).isEmpty()) return new PromoteResult(PromoteStatus.UNKNOWN_MASTER, entry);
		if (promotion instanceof Promotion.All) {
			List<PromoteResult> results = new ArrayList<>();
			for (Identifier tuning : Upgrades.availableTuning(master)) {
				results.add(promote(server, master, instance, new Promotion.Tuning(tuning), source, force));
			}
			PromoteStatus status = results.stream().anyMatch(r -> r.status() != PromoteStatus.CHANGED
				&& r.status() != PromoteStatus.UNCHANGED) ? PromoteStatus.PARTIAL
				: results.stream().anyMatch(PromoteResult::changed) ? PromoteStatus.CHANGED : PromoteStatus.UNCHANGED;
			return new PromoteResult(status, registry.entry(master, instance), results);
		}
		if (promotion instanceof Promotion.Stage(int stage)) {
			int max = Masters.byId(master).orElseThrow().maxStage();
			if (stage < 0 || stage > max) return new PromoteResult(PromoteStatus.OUT_OF_RANGE, entry);
			MasterRegistry.Change change = registry.setStage(master, instance, stage);
			PromoteResult result = new PromoteResult(change == MasterRegistry.Change.CHANGED ? PromoteStatus.CHANGED
				: PromoteStatus.UNCHANGED, registry.entry(master, instance));
			if (result.changed()) {
				Veldar.LOGGER.info("[Veldar] ступень {} ({}): {} ({}, force={})", master, instance, stage, source, force);
				if (source != PromoteSource.RITE || stage == 2) result.entry().owner().ifPresent(o -> tell(server, o.id(), Cue.ACK));
			}
			return result;
		}
		Identifier tuning = ((Promotion.Tuning) promotion).tuning();
		PromoteStatus status = tuningStatus(master, entry, tuning);
		if (status != PromoteStatus.CHANGED) return new PromoteResult(status, entry);
		MasterRegistry.Change change = registry.addTuning(master, instance, tuning);
		if (change == MasterRegistry.Change.OUT_OF_RANGE) return new PromoteResult(PromoteStatus.UNAVAILABLE, entry);
		PromoteResult result = new PromoteResult(change == MasterRegistry.Change.CHANGED ? PromoteStatus.CHANGED
			: PromoteStatus.UNCHANGED, registry.entry(master, instance));
		if (result.changed()) {
			Veldar.LOGGER.info("[Veldar] доводка {} ({}): {} ({}, force={})", master, instance, tuning, source, force);
			if (source == PromoteSource.ADMIN) {
				for (ServerPlayer player : server.getPlayerList().getPlayers()) {
					Reconciler.refreshOriginal(player, registry, master, entry.instance());
				}
			}
		}
		return result;
	}

	public static PromoteResult promote(MinecraftServer server, Identifier master, int stage, PromoteSource source, boolean force) {
		return promote(server, master, new Promotion.Stage(stage), source, force);
	}

	public static PromoteResult promote(MinecraftServer server, Identifier master, Identifier tuning, PromoteSource source,
			boolean force) {
		return promote(server, master, new Promotion.Tuning(tuning), source, force);
	}

	public static PromoteResult promoteAll(MinecraftServer server, Identifier master, PromoteSource source, boolean force) {
		return promote(server, master, new Promotion.All(), source, force);
	}

	// 0 .. the master's maximum (3); OUT_OF_RANGE otherwise
	public static MasterRegistry.Change setStage(MinecraftServer server, Identifier id, int stage) {
		PromoteResult result = promote(server, id, new Promotion.Stage(stage), PromoteSource.ADMIN, false);
		return switch (result.status()) {
			case CHANGED -> MasterRegistry.Change.CHANGED;
			case UNCHANGED -> MasterRegistry.Change.UNCHANGED;
			case NO_ENTRY, UNKNOWN_MASTER -> MasterRegistry.Change.NO_ENTRY;
			default -> MasterRegistry.Change.OUT_OF_RANGE;
		};
	}

	public static MasterRegistry.Change allow(MinecraftServer server, Identifier id, NameAndId who) {
		MasterEntry primary = MasterRegistry.get(server).entry(id);
		return primary == null ? MasterRegistry.Change.NO_ENTRY : allow(server, id, primary.instance(), who);
	}

	public static MasterRegistry.Change allow(MinecraftServer server, Identifier id, UUID instance, NameAndId who) {
		MasterRegistry.Change change = MasterRegistry.get(server).allow(id, instance, Grant.of(who));
		if (change == MasterRegistry.Change.CHANGED) {
			Veldar.LOGGER.info("[Veldar] допуск к {} ({}): {}", id, instance, who.name());
			tell(server, who.id(), Cue.DONE);
		}
		return change;
	}

	// Off the allowed list and away from ownership
	public static MasterRegistry.Change deny(MinecraftServer server, Identifier id, UUID who) {
		MasterEntry primary = MasterRegistry.get(server).entry(id);
		return primary == null ? MasterRegistry.Change.NO_ENTRY : deny(server, id, primary.instance(), who);
	}

	public static MasterRegistry.Change deny(MinecraftServer server, Identifier id, UUID instance, UUID who) {
		MasterRegistry.Change change = MasterRegistry.get(server).deny(id, instance, who);
		if (change == MasterRegistry.Change.CHANGED) {
			Veldar.LOGGER.info("[Veldar] допуск к {} ({}) снят: {}", id, instance, who);
			tell(server, who, Cue.INTERRUPT);
		}
		return change;
	}

	/**
	 * Recovery of a master that has no registry entry (a lost world file, a vanilla /give): the stack becomes the
	 * genuine instance of owner. A stack with a snapshot keeps its instance UUID and its stage (0..3). A blank master
	 * (the master's item without veldar:artifact, A48) gets a new instance, the table's enchantments, the issued notch
	 * and stage 1, the stage of an owner change. Refused while the id is issued.
	 */
	public static AdoptResult adopt(MinecraftServer server, ItemStack stack, NameAndId owner) {
		ArtifactData data = Artifacts.data(stack);
		Optional<MasterDef> found;
		if (data == null) {
			found = Masters.byItem(stack.getItem());
			if (found.isEmpty()) return AdoptResult.NOT_A_MASTER;
		} else {
			if (data.master().isEmpty()) return AdoptResult.NOT_A_MASTER;
			found = Masters.byId(data.master().get());
			if (found.isEmpty()) return AdoptResult.UNKNOWN_MASTER;
		}
		MasterDef def = found.get();
		MasterRegistry registry = MasterRegistry.get(server);
		if (registry.entry(def.id()) != null || data != null && registry.entry(def.id(), data.instance()) != null) {
			return AdoptResult.ALREADY_ISSUED;
		}
		long tick = server.overworld().getGameTime();
		if (data == null) {
			UUID instance = UUID.randomUUID();
			registry.adopt(def.id(), instance, Grant.of(owner), MasterRegistry.OWNER_CHANGE_STAGE, tick);
			MasterEntry entry = registry.entry(def.id());
			MasterItems.fill(stack, def, server.registryAccess(), new ArtifactData(ArtifactSchema.CURRENT, instance, Optional.of(def.id()),
				entry.stage(), List.of(), entry.owner(), entry.allowed(), entry.revision(), VeldarSeason.CURRENT));
			Artifacts.addNotch(stack, Notch.issued(owner, Notch.day(server)));
			Reconciler.reconcile(stack, null, registry);
		} else {
			registry.adopt(def.id(), data.instance(), Grant.of(owner), Mth.clamp(data.stage(), 0, def.maxStage()), tick);
			Reconciler.reconcile(stack, null, registry);
		}
		Veldar.LOGGER.info("[Veldar] {} принята как настоящая для {} ({})", def.id(), owner.name(), registry.entry(def.id()).instance());
		// The stack was written in place after the registry changed; whoever holds it rebuilds once more
		LoadoutService.invalidateAll();
		return AdoptResult.ADOPTED;
	}

	// The player concerned hears the cue if he is online
	private static void tell(MinecraftServer server, UUID player, Cue cue) {
		ServerPlayer online = server.getPlayerList().getPlayer(player);
		if (online != null) Cues.play(online, cue);
	}
}
