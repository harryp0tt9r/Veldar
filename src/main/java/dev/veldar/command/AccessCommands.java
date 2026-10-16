package dev.veldar.command;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.GameProfileArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.players.NameAndId;

import dev.veldar.Veldar;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Grant;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.item.VeldarComponents;
import dev.veldar.master.MasterDef;
import dev.veldar.master.MasterService;
import dev.veldar.master.Masters;
import dev.veldar.power.LoadoutService;
import dev.veldar.text.Texts;

/**
 * owner, allow, deny and access (§8.3). A master is changed by id wherever it is (MasterService and the registry); hand
 * means the main hand of the sender (or of the player of `execute as`): a genuine master there is changed by its id, a
 * player artifact in its own component (revision + 1), and owner hand makes an unissued or blank master the genuine
 * one (adopt, A48). Players are profiles, so offline players can be named.
 */
public final class AccessCommands {
	private AccessCommands() {
	}

	static LiteralArgumentBuilder<CommandSourceStack> owner() {
		return Commands.literal(Texts.CMD_OWNER).then(Commands.argument(VeldarCommands.ARG_TARGET, TargetArgument.target())
			.then(profileArgument().executes(AccessCommands::owner)));
	}

	static LiteralArgumentBuilder<CommandSourceStack> allow() {
		return Commands.literal(Texts.CMD_ALLOW).then(Commands.argument(VeldarCommands.ARG_TARGET, TargetOrAllArgument.targetOrAll())
			.then(profileArgument().executes(AccessCommands::allow)));
	}

	static LiteralArgumentBuilder<CommandSourceStack> deny() {
		return Commands.literal(Texts.CMD_DENY).then(Commands.argument(VeldarCommands.ARG_TARGET, TargetOrAllArgument.targetOrAll())
			.then(profileArgument().executes(AccessCommands::deny)));
	}

	static LiteralArgumentBuilder<CommandSourceStack> access() {
		return Commands.literal(Texts.CMD_ACCESS)
			.executes(ctx -> access(ctx, VeldarCommands.self(ctx.getSource(), Texts.cmd(Texts.CMD_ACCESS, CommandTexts.player())).nameAndId()))
			.then(profileArgument().executes(ctx -> access(ctx, VeldarCommands.profile(ctx, VeldarCommands.ARG_PLAYER))));
	}

	private static RequiredArgumentBuilder<CommandSourceStack, GameProfileArgument.Result> profileArgument() {
		return Commands.argument(VeldarCommands.ARG_PLAYER, GameProfileArgument.gameProfile()).suggests(VeldarCommands.PROFILES);
	}

	private static int owner(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		ArtifactTarget target = TargetArgument.get(ctx, VeldarCommands.ARG_TARGET);
		NameAndId who = VeldarCommands.profile(ctx, VeldarCommands.ARG_PLAYER);
		CommandSourceStack source = ctx.getSource();
		switch (target) {
			case ArtifactTarget.Master(MasterDef def) -> ownerOf(source, def, who);
			case ArtifactTarget.Held _ -> {
				HeldItem hand = HeldItem.of(VeldarCommands.player(source));
				switch (hand.kind()) {
					case GENUINE -> ownerOf(source, hand.def(), who);
					case UNISSUED, BLANK -> adopt(source, hand, who);
					case PLAYER_ARTIFACT -> {
						ArtifactData data = hand.data();
						if (data.isOwner(who.id())) throw VeldarCommands.failure(CommandTexts.OWNER_SAME, hand.label(), who.name());
						List<Grant> allowed = new ArrayList<>(data.allowed());
						allowed.removeIf(g -> g.id().equals(who.id()));
						write(hand, data.withAccess(Optional.of(Grant.of(who)), allowed, data.accessRevision() + 1), "владелец " + who.name());
						VeldarCommands.report(source, Component.translatable(CommandTexts.OWNER_DONE, CommandTexts.ofArtifact(hand.label()), who.name(),
							CommandTexts.stageValue(data.stage())));
					}
					default -> throw hand.refusal();
				}
			}
			case ArtifactTarget.All _ -> throw VeldarCommands.failure(CommandTexts.ONE_TARGET, Texts.TARGET_ALL);
		}
		return 1;
	}

	private static void ownerOf(CommandSourceStack source, MasterDef def, NameAndId who) throws CommandSyntaxException {
		MinecraftServer server = source.getServer();
		switch (MasterService.setOwner(server, def.id(), who)) {
			case CHANGED -> {
				MasterEntry entry = MasterRegistry.get(server).entry(def.id());
				VeldarCommands.report(source, Component.translatable(CommandTexts.OWNER_DONE, CommandTexts.ofMaster(Texts.master(def.id())), who.name(),
					CommandTexts.stageValue(entry.stage())));
			}
			case UNCHANGED -> throw VeldarCommands.failure(CommandTexts.OWNER_SAME, Texts.master(def.id()), who.name());
			default -> throw notIssued(def);
		}
	}

	private static void adopt(CommandSourceStack source, HeldItem hand, NameAndId who) throws CommandSyntaxException {
		MasterService.AdoptResult result = MasterService.adopt(source.getServer(), hand.stack(), who);
		if (result != MasterService.AdoptResult.ADOPTED) throw HeldItem.of(hand.holder()).refusal();
		VeldarCommands.report(source, Component.translatable(CommandTexts.OWNER_ADOPTED, Texts.master(hand.def().id()), who.name()));
	}

	private static int allow(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		ArtifactTarget target = TargetArgument.get(ctx, VeldarCommands.ARG_TARGET);
		NameAndId who = VeldarCommands.profile(ctx, VeldarCommands.ARG_PLAYER);
		CommandSourceStack source = ctx.getSource();
		switch (target) {
			case ArtifactTarget.Master(MasterDef def) -> allowOne(source, def, who);
			case ArtifactTarget.All _ -> allowAll(source, who);
			case ArtifactTarget.Held _ -> {
				HeldItem hand = HeldItem.of(VeldarCommands.player(source));
				switch (hand.kind()) {
					case GENUINE -> allowOne(source, hand.def(), who);
					case PLAYER_ARTIFACT -> {
						ArtifactData data = hand.data();
						if (data.isOwner(who.id()) || data.allowed().contains(Grant.of(who))) {
							throw VeldarCommands.failure(CommandTexts.ALLOW_SAME, who.name(), CommandTexts.toArtifact(hand.label()));
						}
						List<Grant> allowed = new ArrayList<>(data.allowed());
						boolean renamed = allowed.removeIf(g -> g.id().equals(who.id()));
						if (!renamed && allowed.size() >= ArtifactData.MAX_ALLOWED) {
							throw VeldarCommands.failure(CommandTexts.ALLOW_FULL, CommandTexts.toArtifact(hand.label()), ArtifactData.MAX_ALLOWED);
						}
						allowed.add(Grant.of(who));
						write(hand, data.withAccess(data.owner(), allowed, data.accessRevision() + 1), "допуск " + who.name());
						VeldarCommands.report(source, Component.translatable(CommandTexts.ALLOW_DONE, who.name(), CommandTexts.toArtifact(hand.label())));
					}
					default -> throw hand.refusal();
				}
			}
		}
		return 1;
	}

	private static void allowOne(CommandSourceStack source, MasterDef def, NameAndId who) throws CommandSyntaxException {
		Component master = CommandTexts.ofMaster(Texts.master(def.id()));
		switch (MasterService.allow(source.getServer(), def.id(), who)) {
			case CHANGED -> VeldarCommands.report(source, Component.translatable(CommandTexts.ALLOW_DONE, who.name(), master));
			case UNCHANGED -> throw VeldarCommands.failure(CommandTexts.ALLOW_SAME, who.name(), master);
			case FULL -> throw VeldarCommands.failure(CommandTexts.ALLOW_FULL, master, ArtifactData.MAX_ALLOWED);
			default -> throw notIssued(def);
		}
	}

	// Every issued master of the table; a full list is reported, the rest goes on. Nothing changed: the refusal alone
	private static void allowAll(CommandSourceStack source, NameAndId who) throws CommandSyntaxException {
		List<Component> changed = new ArrayList<>();
		List<Component> full = new ArrayList<>();
		List<MasterDef> issued = issued(source.getServer());
		if (issued.isEmpty()) throw VeldarCommands.failure(CommandTexts.NONE_ISSUED);
		for (MasterDef def : issued) {
			switch (MasterService.allow(source.getServer(), def.id(), who)) {
				case CHANGED -> changed.add(Texts.master(def.id()));
				case FULL -> full.add(Texts.master(def.id()));
				default -> {
				}
			}
		}
		if (changed.isEmpty()) {
			if (!full.isEmpty()) throw VeldarCommands.failure(CommandTexts.ALLOW_FULL, CommandTexts.toMasters(full), ArtifactData.MAX_ALLOWED);
			throw VeldarCommands.failure(CommandTexts.ALLOW_SAME, who.name(), names(issued));
		}
		if (!full.isEmpty()) source.sendFailure(Component.translatable(CommandTexts.ALLOW_FULL, CommandTexts.toMasters(full), ArtifactData.MAX_ALLOWED));
		VeldarCommands.report(source, Component.translatable(CommandTexts.ALLOW_DONE, who.name(), CommandTexts.toMasters(changed)));
	}

	private static int deny(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		ArtifactTarget target = TargetArgument.get(ctx, VeldarCommands.ARG_TARGET);
		NameAndId who = VeldarCommands.profile(ctx, VeldarCommands.ARG_PLAYER);
		CommandSourceStack source = ctx.getSource();
		MinecraftServer server = source.getServer();
		switch (target) {
			case ArtifactTarget.Master(MasterDef def) -> {
				switch (MasterService.deny(server, def.id(), who.id())) {
					case CHANGED -> VeldarCommands.report(source, Component.translatable(CommandTexts.DENY_DONE, who.name(),
						CommandTexts.ofMaster(Texts.master(def.id()))));
					case UNCHANGED -> throw VeldarCommands.failure(CommandTexts.DENY_SAME, who.name(), CommandTexts.ofMaster(Texts.master(def.id())));
					default -> throw notIssued(def);
				}
			}
			case ArtifactTarget.All _ -> {
				List<MasterDef> issued = issued(server);
				if (issued.isEmpty()) throw VeldarCommands.failure(CommandTexts.NONE_ISSUED);
				List<Component> changed = new ArrayList<>();
				for (MasterDef def : issued) {
					if (MasterService.deny(server, def.id(), who.id()) == MasterRegistry.Change.CHANGED) changed.add(Texts.master(def.id()));
				}
				if (changed.isEmpty()) throw VeldarCommands.failure(CommandTexts.DENY_SAME, who.name(), names(issued));
				VeldarCommands.report(source, Component.translatable(CommandTexts.DENY_DONE, who.name(), CommandTexts.toMasters(changed)));
			}
			case ArtifactTarget.Held _ -> {
				HeldItem hand = HeldItem.of(VeldarCommands.player(source));
				switch (hand.kind()) {
					case GENUINE -> {
						Identifier id = hand.def().id();
						if (MasterService.deny(server, id, who.id()) != MasterRegistry.Change.CHANGED) {
							throw VeldarCommands.failure(CommandTexts.DENY_SAME, who.name(), CommandTexts.ofMaster(Texts.master(id)));
						}
						VeldarCommands.report(source, Component.translatable(CommandTexts.DENY_DONE, who.name(), CommandTexts.ofMaster(Texts.master(id))));
					}
					case PLAYER_ARTIFACT -> {
						ArtifactData data = hand.data();
						if (!data.isOwner(who.id()) && !data.isAllowed(who.id())) {
							throw VeldarCommands.failure(CommandTexts.DENY_SAME, who.name(), CommandTexts.toArtifact(hand.label()));
						}
						List<Grant> allowed = new ArrayList<>(data.allowed());
						allowed.removeIf(g -> g.id().equals(who.id()));
						Optional<Grant> owner = data.isOwner(who.id()) ? Optional.empty() : data.owner();
						write(hand, data.withAccess(owner, allowed, data.accessRevision() + 1), "без допуска " + who.name());
						VeldarCommands.report(source, Component.translatable(CommandTexts.DENY_DONE, who.name(), CommandTexts.toArtifact(hand.label())));
					}
					default -> throw hand.refusal();
				}
			}
		}
		return 1;
	}

	// The masters this player may use: owned ones marked; ids the table does not know answer nobody and are left out
	private static int access(CommandContext<CommandSourceStack> ctx, NameAndId who) {
		MasterRegistry registry = MasterRegistry.get(ctx.getSource().getServer());
		List<Component> parts = new ArrayList<>();
		for (Identifier id : registry.mastersOf(who.id())) {
			if (Masters.byId(id).isEmpty()) continue;
			parts.add(registry.entry(id).isOwner(who.id()) ? Component.translatable(CommandTexts.ACCESS_OWNER, Texts.master(id)) : Texts.master(id));
		}
		VeldarCommands.reply(ctx.getSource(), parts.isEmpty()
			? Component.translatable(CommandTexts.ACCESS_NONE, who.name())
			: Component.translatable(CommandTexts.ACCESS_LIST, who.name(), VeldarCommands.joined(parts)));
		return 1;
	}

	// The issued masters of the table, in table order
	private static List<MasterDef> issued(MinecraftServer server) {
		MasterRegistry registry = MasterRegistry.get(server);
		return Masters.all().stream().filter(def -> registry.entry(def.id()) != null).toList();
	}

	// The issued masters after «к»: «вещам мастеров Ночница, Полоз»
	private static Component names(List<MasterDef> defs) {
		return CommandTexts.toMasters(defs.stream().map(def -> Texts.master(def.id())).toList());
	}

	static CommandSyntaxException notIssued(MasterDef def) {
		return VeldarCommands.failure(CommandTexts.NOT_ISSUED, Texts.master(def.id()),
			Texts.cmd(Texts.CMD_GIVE, def.path(), CommandTexts.player()));
	}

	/**
	 * A player artifact's own component is its truth: written in place on the held stack, the revision raised by the
	 * caller, and the holder's powers rebuilt on the next use.
	 */
	private static void write(HeldItem hand, ArtifactData data, String what) {
		hand.stack().set(VeldarComponents.ARTIFACT, data);
		LoadoutService.markDirty(hand.holder());
		UUID instance = data.instance();
		Veldar.LOGGER.info("[Veldar] артефакт {} у {}: {} (ревизия {})", instance, hand.holder().getPlainTextName(), what, data.accessRevision());
	}
}
