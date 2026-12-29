package dev.veldar.command;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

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
 * means the main hand of the sender (or of the player of `execute as`): an issued master there is changed by its id, a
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
			case ArtifactTarget.Master(MasterDef def) -> ownerOf(source, def, null, who);
			case ArtifactTarget.Held _ -> {
				HeldItem hand = HeldItem.of(VeldarCommands.player(source));
				switch (hand.kind()) {
					case ISSUED -> ownerOf(source, hand.def(), hand.entry().instance(), who);
					case UNISSUED, BLANK -> adopt(source, hand, who);
					case PLAYER_ARTIFACT -> {
						ArtifactData data = hand.data();
						if (data.isOwner(who.id())) throw VeldarCommands.failure(CommandTexts.OWNER_SAME, hand.label(), who.name());
						List<Grant> allowed = new ArrayList<>(data.allowed());
						allowed.removeIf(g -> g.id().equals(who.id()));
						write(hand, data.withAccess(Optional.of(Grant.of(who)), allowed, data.accessRevision() + 1), "владелец " + who.name());
						VeldarCommands.report(source, Component.translatable(CommandTexts.OWNER_DONE, hand.label(), who.name(), data.stage()));
					}
					default -> throw hand.refusal();
				}
			}
			case ArtifactTarget.All _ -> throw VeldarCommands.failure(CommandTexts.ONE_TARGET, Texts.TARGET_ALL);
		}
		return 1;
	}

	// «Полоз: владелец - Аня, ступень 1.»: the stage after the change, which a new owner caps at 1
	private static void ownerOf(CommandSourceStack source, MasterDef def, @Nullable UUID instance, NameAndId who) throws CommandSyntaxException {
		MinecraftServer server = source.getServer();
		MasterEntry before = target(server, def, instance);
		switch (MasterService.setOwner(server, def.id(), before.instance(), who)) {
			case CHANGED -> {
				MasterEntry entry = MasterRegistry.get(server).entry(def.id(), before.instance());
				VeldarCommands.report(source, Component.translatable(CommandTexts.OWNER_DONE, Texts.master(def.id()), who.name(), entry.stage()));
			}
			case UNCHANGED -> throw VeldarCommands.failure(CommandTexts.OWNER_SAME, Texts.master(def.id()), who.name());
			default -> throw notIssued(def);
		}
	}

	// A blank master (no snapshot) and an unissued one (a snapshot nobody owns) say what became of them
	private static void adopt(CommandSourceStack source, HeldItem hand, NameAndId who) throws CommandSyntaxException {
		MasterService.AdoptResult result = MasterService.adopt(source.getServer(), hand.stack(), who);
		if (result != MasterService.AdoptResult.ADOPTED) throw HeldItem.of(hand.holder()).refusal();
		String key = hand.kind() == HeldItem.Kind.BLANK ? CommandTexts.OWNER_ADOPTED : CommandTexts.OWNER_ADOPTED_UNISSUED;
		VeldarCommands.report(source, Component.translatable(key, Texts.master(hand.def().id()), who.name()));
	}

	private static int allow(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		ArtifactTarget target = TargetArgument.get(ctx, VeldarCommands.ARG_TARGET);
		NameAndId who = VeldarCommands.profile(ctx, VeldarCommands.ARG_PLAYER);
		CommandSourceStack source = ctx.getSource();
		switch (target) {
			case ArtifactTarget.Master(MasterDef def) -> allowOne(source, def, null, who);
			case ArtifactTarget.All _ -> allowAll(source, who);
			case ArtifactTarget.Held _ -> {
				HeldItem hand = HeldItem.of(VeldarCommands.player(source));
				switch (hand.kind()) {
					case ISSUED -> allowOne(source, hand.def(), hand.entry().instance(), who);
					case PLAYER_ARTIFACT -> {
						ArtifactData data = hand.data();
						if (data.isOwner(who.id())) throw VeldarCommands.failure(CommandTexts.ALLOW_OWNER, hand.label(), who.name());
						if (data.allowed().contains(Grant.of(who))) throw VeldarCommands.failure(CommandTexts.ALLOW_SAME, hand.label(), who.name());
						List<Grant> allowed = new ArrayList<>(data.allowed());
						boolean renamed = allowed.removeIf(g -> g.id().equals(who.id()));
						if (!renamed && allowed.size() >= ArtifactData.MAX_ALLOWED) {
							throw VeldarCommands.failure(CommandTexts.ALLOW_FULL, hand.label(), ArtifactData.MAX_ALLOWED);
						}
						allowed.add(Grant.of(who));
						write(hand, data.withAccess(data.owner(), allowed, data.accessRevision() + 1), "допуск " + who.name());
						VeldarCommands.report(source, Component.translatable(CommandTexts.ALLOW_DONE, hand.label(), VeldarCommands.names(allowed)));
					}
					default -> throw hand.refusal();
				}
			}
		}
		return 1;
	}

	// «Полоз: допуск - Аня, Боря.»: the whole list after the change
	private static void allowOne(CommandSourceStack source, MasterDef def, @Nullable UUID instance, NameAndId who) throws CommandSyntaxException {
		Component master = Texts.master(def.id());
		MinecraftServer server = source.getServer();
		MasterEntry before = target(server, def, instance);
		switch (MasterService.allow(server, def.id(), before.instance(), who)) {
			case CHANGED -> VeldarCommands.report(source, allowedLine(server, CommandTexts.ALLOW_DONE, def.id(), before.instance()));
			case UNCHANGED -> {
				throw before.isOwner(who.id())
					? VeldarCommands.failure(CommandTexts.ALLOW_OWNER, master, who.name())
					: VeldarCommands.failure(CommandTexts.ALLOW_SAME, master, who.name());
			}
			case FULL -> throw VeldarCommands.failure(CommandTexts.ALLOW_FULL, master, ArtifactData.MAX_ALLOWED);
			default -> throw notIssued(def);
		}
	}

	/**
	 * Every issued master of the table: one line per changed master, its list after the change; full lists are named in
	 * one refusal line first, and the rest goes on. Nothing changed: the refusal alone.
	 */
	private static void allowAll(CommandSourceStack source, NameAndId who) throws CommandSyntaxException {
		MinecraftServer server = source.getServer();
		List<MasterRegistry.Instance> changed = new ArrayList<>();
		List<Component> full = new ArrayList<>();
		List<MasterRegistry.Instance> issued = issued(server);
		if (issued.isEmpty()) throw VeldarCommands.failure(CommandTexts.NONE_ISSUED);
		for (MasterRegistry.Instance instance : issued) {
			switch (MasterService.allow(server, instance.master(), instance.entry().instance(), who)) {
				case CHANGED -> changed.add(instance);
				case FULL -> full.add(Texts.master(instance.master()));
				default -> {
				}
			}
		}
		if (changed.isEmpty()) {
			if (!full.isEmpty()) throw VeldarCommands.failure(CommandTexts.ALLOW_FULL, VeldarCommands.joined(full), ArtifactData.MAX_ALLOWED);
			throw VeldarCommands.failure(CommandTexts.ALLOW_ALL_SAME, who.name());
		}
		if (!full.isEmpty()) source.sendFailure(Component.translatable(CommandTexts.ALLOW_FULL, VeldarCommands.joined(full), ArtifactData.MAX_ALLOWED));
		for (MasterRegistry.Instance instance : changed) {
			VeldarCommands.report(source, allowedLine(server, CommandTexts.ALLOW_DONE, instance.master(), instance.entry().instance()));
		}
	}

	private static int deny(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		ArtifactTarget target = TargetArgument.get(ctx, VeldarCommands.ARG_TARGET);
		NameAndId who = VeldarCommands.profile(ctx, VeldarCommands.ARG_PLAYER);
		CommandSourceStack source = ctx.getSource();
		MinecraftServer server = source.getServer();
		switch (target) {
			case ArtifactTarget.Master(MasterDef def) -> denyOne(source, def, null, who);
			case ArtifactTarget.All _ -> {
				List<MasterRegistry.Instance> issued = issued(server);
				if (issued.isEmpty()) throw VeldarCommands.failure(CommandTexts.NONE_ISSUED);
				List<Component> lines = new ArrayList<>();
				for (MasterRegistry.Instance instance : issued) {
					MasterEntry entry = instance.entry();
					if (MasterService.deny(server, instance.master(), entry.instance(), who.id()) == MasterRegistry.Change.CHANGED) {
						lines.add(deniedLine(server, instance.master(), entry.instance(), entry.isOwner(who.id())));
					}
				}
				if (lines.isEmpty()) throw VeldarCommands.failure(CommandTexts.DENY_ALL_SAME, who.name());
				for (Component line : lines) VeldarCommands.report(source, line);
			}
			case ArtifactTarget.Held _ -> {
				HeldItem hand = HeldItem.of(VeldarCommands.player(source));
				switch (hand.kind()) {
					case ISSUED -> denyOne(source, hand.def(), hand.entry().instance(), who);
					case PLAYER_ARTIFACT -> {
						ArtifactData data = hand.data();
						if (!data.isOwner(who.id()) && !data.isAllowed(who.id())) {
							throw VeldarCommands.failure(CommandTexts.DENY_SAME, hand.label(), who.name());
						}
						List<Grant> allowed = new ArrayList<>(data.allowed());
						allowed.removeIf(g -> g.id().equals(who.id()));
						boolean owned = data.isOwner(who.id());
						Optional<Grant> owner = owned ? Optional.empty() : data.owner();
						write(hand, data.withAccess(owner, allowed, data.accessRevision() + 1), "без допуска " + who.name());
						VeldarCommands.report(source, Component.translatable(owned ? CommandTexts.DENY_OWNER_GONE : CommandTexts.DENY_DONE, hand.label(),
							VeldarCommands.names(allowed)));
					}
					default -> throw hand.refusal();
				}
			}
		}
		return 1;
	}

	// Deny takes the ownership too: then the line says the master has no owner now
	private static void denyOne(CommandSourceStack source, MasterDef def, @Nullable UUID instance, NameAndId who) throws CommandSyntaxException {
		MinecraftServer server = source.getServer();
		MasterEntry before = target(server, def, instance);
		boolean owned = before.isOwner(who.id());
		switch (MasterService.deny(server, def.id(), before.instance(), who.id())) {
			case CHANGED -> VeldarCommands.report(source, deniedLine(server, def.id(), before.instance(), owned));
			case UNCHANGED -> throw VeldarCommands.failure(CommandTexts.DENY_SAME, Texts.master(def.id()), who.name());
			default -> throw notIssued(def);
		}
	}

	private static Component deniedLine(MinecraftServer server, Identifier master, UUID instance, boolean ownerGone) {
		return allowedLine(server, ownerGone ? CommandTexts.DENY_OWNER_GONE : CommandTexts.DENY_DONE, master, instance);
	}

	// «Полоз: допуск - Аня, Боря.» from the registry as it is now
	private static Component allowedLine(MinecraftServer server, String key, Identifier master, UUID instance) {
		return Component.translatable(key, Texts.master(master), VeldarCommands.names(MasterRegistry.get(server).entry(master, instance).allowed()));
	}

	// «Аня: допуск - Полоз (владелец), Ночница.»: the masters this player may use, the owned ones first and marked, each
	// part in table order; ids the table does not know answer nobody and are left out
	private static int access(CommandContext<CommandSourceStack> ctx, NameAndId who) {
		List<Component> owned = new ArrayList<>();
		List<Component> allowed = new ArrayList<>();
		for (MasterRegistry.Instance instance : issued(ctx.getSource().getServer())) {
			Identifier id = instance.master();
			if (!instance.entry().grants(who.id())) continue;
			if (instance.entry().isOwner(who.id())) {
				owned.add(Component.translatable(CommandTexts.ACCESS_OWNER, Texts.master(id)));
			} else {
				allowed.add(Texts.master(id));
			}
		}
		List<Component> parts = new ArrayList<>(owned);
		parts.addAll(allowed);
		VeldarCommands.reply(ctx.getSource(), parts.isEmpty()
			? Component.translatable(CommandTexts.ACCESS_NONE, who.name())
			: Component.translatable(CommandTexts.ACCESS_LIST, who.name(), VeldarCommands.joined(parts)));
		return 1;
	}

	// The issued masters of the table, in table order
	private static List<MasterRegistry.Instance> issued(MinecraftServer server) {
		MasterRegistry registry = MasterRegistry.get(server);
		return registry.instances().stream()
			.filter(i -> Masters.byId(i.master()).isPresent() && !registry.isLost(i.master(), i.entry().instance())).toList();
	}

	static MasterEntry target(MinecraftServer server, MasterDef def, @Nullable UUID instance) throws CommandSyntaxException {
		MasterRegistry registry = MasterRegistry.get(server);
		MasterEntry entry = instance == null ? registry.entry(def.id()) : registry.entry(def.id(), instance);
		if (entry == null) throw notIssued(def);
		if (registry.isLost(def.id(), entry.instance())) {
			throw VeldarCommands.failure(CommandTexts.INSTANCE_LOST, Texts.master(def.id()), entry.instance().toString());
		}
		return entry;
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
