package dev.veldar.master;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;

import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;

import dev.veldar.Veldar;
import dev.veldar.access.Reconciler;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.ArtifactSchema;
import dev.veldar.artifact.Artifacts;
import dev.veldar.artifact.Grant;
import dev.veldar.artifact.Notch;
import dev.veldar.artifact.VeldarSeason;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.net.MasterViewPayload;
import dev.veldar.net.VeldarNetworking;
import dev.veldar.power.LoadoutService;
import dev.veldar.text.Texts;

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

	private MasterService() {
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

	// A new genuine instance for target at the issued stage (1); empty when the id is already issued (reissue replaces it)
	public static Optional<Issued> issue(MinecraftServer server, MasterDef def, NameAndId target) {
		return issue(server, def, target, MasterRegistry.ISSUED_STAGE);
	}

	// As issue, at the stage the give command named
	public static Optional<Issued> issue(MinecraftServer server, MasterDef def, NameAndId target, int stage) {
		if (MasterRegistry.get(server).entry(def.id()) != null) return Optional.empty();
		return Optional.of(mint(server, def, target, stage));
	}

	// Replaces the entry: the previous instance becomes a silent twin wherever it is
	public static Issued reissue(MinecraftServer server, MasterDef def, NameAndId target) {
		return reissue(server, def, target, MasterRegistry.ISSUED_STAGE);
	}

	public static Issued reissue(MinecraftServer server, MasterDef def, NameAndId target, int stage) {
		return mint(server, def, target, stage);
	}

	private static Issued mint(MinecraftServer server, MasterDef def, NameAndId target, int stage) {
		UUID instance = UUID.randomUUID();
		MasterEntry entry = MasterRegistry.get(server).issue(def.id(), Grant.of(target), instance, server.overworld().getGameTime(), stage);
		ArtifactData data = new ArtifactData(ArtifactSchema.CURRENT, instance, Optional.of(def.id()), entry.stage(), List.of(),
			entry.owner(), entry.allowed(), entry.revision(), VeldarSeason.CURRENT);
		ItemStack stack = MasterItems.create(def, server.registryAccess(), data);
		Artifacts.addNotch(stack, Notch.issued(target, Notch.day(server)));
		Veldar.LOGGER.info("[Veldar] вручена {} игроку {} ({}, ревизия {})", def.id(), target.name(), instance, entry.revision());
		return new Issued(stack, entry);
	}

	/**
	 * A new owner; the stage drops to «очнулась» (A47), memory stays. The old owner keeps no access. Both are told when
	 * online.
	 */
	public static MasterRegistry.Change setOwner(MinecraftServer server, Identifier id, NameAndId owner) {
		MasterRegistry registry = MasterRegistry.get(server);
		MasterEntry before = registry.entry(id);
		MasterRegistry.Change change = registry.setOwner(id, Grant.of(owner));
		if (change != MasterRegistry.Change.CHANGED) return change;
		MasterEntry after = registry.entry(id);
		Veldar.LOGGER.info("[Veldar] владелец {}: {} -> {}, ступень {}", id, before.owner().map(Grant::name).orElse("-"), owner.name(),
			after.stage());
		tell(server, owner.id(), Texts.notice(Texts.OWNER_NEW, Texts.master(id), Texts.stage(after.stage())));
		before.owner().ifPresent(old -> tell(server, old.id(), Texts.notice(Texts.OWNER_LOST, Texts.master(id))));
		return change;
	}

	// 0 .. the master's maximum (3); OUT_OF_RANGE otherwise
	public static MasterRegistry.Change setStage(MinecraftServer server, Identifier id, int stage) {
		int max = Masters.byId(id).map(MasterDef::maxStage).orElse(Masters.MAX_STAGE);
		if (stage < 0 || stage > max) return MasterRegistry.Change.OUT_OF_RANGE;
		MasterRegistry registry = MasterRegistry.get(server);
		MasterRegistry.Change change = registry.setStage(id, stage);
		if (change != MasterRegistry.Change.CHANGED) return change;
		Veldar.LOGGER.info("[Veldar] ступень {}: {}", id, stage);
		registry.entry(id).owner().ifPresent(o -> tell(server, o.id(), Texts.notice(Texts.STAGE_SET, Texts.master(id), Texts.stage(stage))));
		return change;
	}

	public static MasterRegistry.Change allow(MinecraftServer server, Identifier id, NameAndId who) {
		MasterRegistry.Change change = MasterRegistry.get(server).allow(id, Grant.of(who));
		if (change == MasterRegistry.Change.CHANGED) {
			Veldar.LOGGER.info("[Veldar] допуск к {}: {}", id, who.name());
			tell(server, who.id(), Texts.notice(Texts.ALLOWED, Texts.master(id)));
		}
		return change;
	}

	// Off the allowed list and away from ownership
	public static MasterRegistry.Change deny(MinecraftServer server, Identifier id, UUID who) {
		MasterRegistry.Change change = MasterRegistry.get(server).deny(id, who);
		if (change == MasterRegistry.Change.CHANGED) {
			Veldar.LOGGER.info("[Veldar] допуск к {} снят: {}", id, who);
			tell(server, who, Texts.notice(Texts.DENIED, Texts.master(id)));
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
		if (registry.entry(def.id()) != null) return AdoptResult.ALREADY_ISSUED;
		long tick = server.overworld().getGameTime();
		if (data == null) {
			UUID instance = UUID.randomUUID();
			registry.adopt(def.id(), instance, Grant.of(owner), MasterRegistry.OWNER_CHANGE_STAGE, tick);
			MasterEntry entry = registry.entry(def.id());
			MasterItems.fill(stack, def, server.registryAccess(), new ArtifactData(ArtifactSchema.CURRENT, instance, Optional.of(def.id()),
				entry.stage(), List.of(), entry.owner(), entry.allowed(), entry.revision(), VeldarSeason.CURRENT));
			Artifacts.addNotch(stack, Notch.issued(owner, Notch.day(server)));
		} else {
			registry.adopt(def.id(), data.instance(), Grant.of(owner), Mth.clamp(data.stage(), 0, def.maxStage()), tick);
			Reconciler.reconcile(stack, null, registry);
		}
		Veldar.LOGGER.info("[Veldar] {} принята как настоящая для {} ({})", def.id(), owner.name(), registry.entry(def.id()).instance());
		// The stack was written in place after the registry changed; whoever holds it rebuilds once more
		LoadoutService.invalidateAll();
		return AdoptResult.ADOPTED;
	}

	private static void tell(MinecraftServer server, UUID player, Component message) {
		ServerPlayer online = server.getPlayerList().getPlayer(player);
		if (online != null) online.sendSystemMessage(message);
	}
}
