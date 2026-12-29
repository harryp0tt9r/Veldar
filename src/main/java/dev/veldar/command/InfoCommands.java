package dev.veldar.command;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;

import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import dev.veldar.VeldarPermissions;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.ArtifactMemory;
import dev.veldar.artifact.Artifacts;
import dev.veldar.artifact.Socket;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.hud.HudTexts;
import dev.veldar.master.MasterDef;
import dev.veldar.master.Masters;
import dev.veldar.text.Texts;

/**
 * info, list and help (§8.3). info and list answer the sender only. help is open to everyone: what X, Z and H do (keybind
 * components, which the client resolves to the bound keys) and help itself; admins also get the admin lines (A62).
 */
public final class InfoCommands {
	private static final String INDENT = "  ";

	private InfoCommands() {
	}

	static LiteralArgumentBuilder<CommandSourceStack> info() {
		return Commands.literal(Texts.CMD_INFO)
			.executes(ctx -> held(ctx, HeldItem.of(VeldarCommands.player(ctx.getSource()))))
			.then(Commands.argument(VeldarCommands.ARG_TARGET, TargetArgument.target()).executes(InfoCommands::info));
	}

	static LiteralArgumentBuilder<CommandSourceStack> list() {
		return Commands.literal(Texts.CMD_LIST).executes(InfoCommands::list);
	}

	private static int info(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		return switch (TargetArgument.get(ctx, VeldarCommands.ARG_TARGET)) {
			case ArtifactTarget.Master(MasterDef def) -> byId(ctx, def);
			case ArtifactTarget.Held _ -> held(ctx, HeldItem.of(VeldarCommands.player(ctx.getSource())));
			case ArtifactTarget.All _ -> throw VeldarCommands.failure(CommandTexts.ONE_TARGET, Texts.TARGET_ALL);
		};
	}

	// A master by id: what the registry knows; sockets, memory and notches are on the stack, wherever it is
	private static int byId(CommandContext<CommandSourceStack> ctx, MasterDef def) {
		MasterRegistry registry = MasterRegistry.get(ctx.getSource().getServer());
		MasterEntry entry = registry.entry(def.id());
		boolean lost = entry != null && registry.isLost(def.id(), entry.instance());
		String kind = entry == null ? CommandTexts.KIND_UNISSUED : lost ? CommandTexts.KIND_LOST : CommandTexts.KIND_MASTER;
		List<Component> lines = new ArrayList<>();
		lines.add(line(CommandTexts.INFO_KIND, Component.translatable(kind)));
		lines.add(line(CommandTexts.INFO_IDS, def.id().toString(), def.legacyId()));
		if (entry != null) {
			lines.add(stage(entry.stage()));
			lines.add(line(CommandTexts.INFO_OWNER, VeldarCommands.owner(entry.owner().orElse(null))));
			lines.add(line(CommandTexts.INFO_ALLOWED, VeldarCommands.names(entry.allowed())));
			lines.add(line(CommandTexts.INFO_INSTANCE, entry.instance().toString()));
			entry.lastHolder().ifPresent(holder -> lines.add(line(CommandTexts.INFO_HOLDER, Texts.player(holder))));
		}
		send(ctx, Texts.master(def.id()), lines);
		return 1;
	}

	/**
	 * The main-hand stack: its kind, ids, and every field of the snapshot (an issued master's stage, owner and allowed
	 * come from the registry, the truth); a blank master only has its kind and ids.
	 */
	private static int held(CommandContext<CommandSourceStack> ctx, HeldItem hand) throws CommandSyntaxException {
		String kind = switch (hand.kind()) {
			case ISSUED -> CommandTexts.KIND_MASTER;
			case PLAYER_ARTIFACT -> CommandTexts.KIND_ARTIFACT;
			case BLANK -> CommandTexts.KIND_BLANK;
			case UNISSUED -> CommandTexts.KIND_UNISSUED;
			case UNKNOWN -> CommandTexts.KIND_UNKNOWN;
			case EMPTY, PLAIN -> throw hand.refusal();
		};
		List<Component> lines = new ArrayList<>();
		lines.add(line(CommandTexts.INFO_KIND, Component.translatable(kind)));
		if (hand.def() != null) {
			lines.add(line(CommandTexts.INFO_IDS, hand.def().id().toString(), hand.def().legacyId()));
		} else {
			Identifier id = hand.data() != null && hand.data().master().isPresent()
				? hand.data().master().get()
				: BuiltInRegistries.ITEM.getKey(hand.stack().getItem());
			lines.add(line(CommandTexts.INFO_ID, id.toString()));
		}
		ArtifactData data = hand.data();
		if (data != null) {
			MasterEntry entry = hand.kind() == HeldItem.Kind.ISSUED ? hand.entry() : null;
			int stage = entry != null ? entry.stage() : data.stage();
			lines.add(stage(stage));
			lines.add(line(CommandTexts.INFO_SOCKETS, sockets(data)));
			lines.add(line(CommandTexts.INFO_OWNER, VeldarCommands.owner((entry != null ? entry.owner() : data.owner()).orElse(null))));
			lines.add(line(CommandTexts.INFO_ALLOWED, VeldarCommands.names(entry != null ? entry.allowed() : data.allowed())));
			lines.add(line(CommandTexts.INFO_MEMORY, memory(Artifacts.memory(hand.stack()))));
			lines.add(line(CommandTexts.INFO_NOTCHES, Artifacts.notches(hand.stack()).size()));
			lines.add(line(CommandTexts.INFO_SEASON, data.season(), data.schema()));
			lines.add(line(CommandTexts.INFO_INSTANCE, data.instance().toString()));
			if (entry != null) entry.lastHolder().ifPresent(holder -> lines.add(line(CommandTexts.INFO_HOLDER, Texts.player(holder))));
		}
		send(ctx, hand.label(), lines);
		return 1;
	}

	// The stage line, in the one format of the replies (CommandTexts.stageValue)
	private static Component stage(int stage) {
		return line(CommandTexts.INFO_STAGE, CommandTexts.stageValue(stage));
	}

	private static Component sockets(ArtifactData data) {
		if (data.sockets().isEmpty()) return Component.translatable(CommandTexts.NONE);
		List<Component> parts = new ArrayList<>();
		for (Socket socket : data.sockets()) {
			parts.add(socket.holdsCrystal() ? Component.literal(socket.crystal().orElseThrow().toString())
				: Component.translatable(socket.state().translationKey()));
		}
		return VeldarCommands.joined(parts);
	}

	// Counter keys are stored ids, shown as they are: «ores_mined 1000, kills 7»
	private static Component memory(ArtifactMemory memory) {
		if (memory.counters().isEmpty()) return Component.translatable(CommandTexts.NONE);
		List<String> parts = new ArrayList<>();
		for (Map.Entry<String, Integer> e : memory.counters().entrySet()) parts.add(e.getKey() + " " + e.getValue());
		return Component.literal(String.join(", ", parts));
	}

	private static void send(CommandContext<CommandSourceStack> ctx, Component name, List<Component> lines) {
		VeldarCommands.reply(ctx.getSource(), Component.translatable(CommandTexts.INFO_HEADER, name));
		for (Component line : lines) ctx.getSource().sendSuccess(() -> Component.literal(INDENT).append(line), false);
	}

	private static Component line(String key, Object... args) {
		return Component.translatable(key, args);
	}

	/**
	 * Every master of the table in table order, issued or not, then registry ids the table does not know (kept, silent).
	 */
	private static int list(CommandContext<CommandSourceStack> ctx) {
		CommandSourceStack source = ctx.getSource();
		MasterRegistry registry = MasterRegistry.get(source.getServer());
		VeldarCommands.reply(source, Component.translatable(CommandTexts.LIST_HEADER));
		List<Component> lines = new ArrayList<>();
		for (MasterDef def : Masters.all()) {
			List<MasterEntry> entries = registry.instances(def.id());
			if (entries.isEmpty()) lines.add(Component.translatable(CommandTexts.LIST_UNISSUED, Texts.master(def.id())));
			for (MasterEntry entry : entries) {
				Component name = Texts.master(def.id());
				if (entries.size() > 1) name = name.copy().append(" (" + entry.instance() + ")");
				lines.add(registry.isLost(def.id(), entry.instance())
					? Component.translatable(CommandTexts.INSTANCE_LOST, Texts.master(def.id()), entry.instance().toString())
					: issuedLine(name, entry));
			}
		}
		registry.instances().stream().map(MasterRegistry.Instance::master).distinct()
			.filter(id -> Masters.byId(id).isEmpty())
			.forEach(id -> lines.add(Component.translatable(CommandTexts.LIST_UNKNOWN, id.toString())));
		for (Component line : lines) source.sendSuccess(() -> Component.literal(INDENT).append(line), false);
		return 1;
	}

	private static Component issuedLine(Component name, MasterEntry entry) {
		Component owner = VeldarCommands.owner(entry.owner().orElse(null));
		Component allowed = VeldarCommands.names(entry.allowed());
		Component stage = CommandTexts.stageValue(entry.stage());
		return entry.lastHolder().<Component>map(holder ->
			Component.translatable(CommandTexts.LIST_ISSUED_HOLDER, name, owner, allowed, stage, Texts.player(holder)))
			.orElseGet(() -> Component.translatable(CommandTexts.LIST_ISSUED, name, owner, allowed, stage));
	}

	/**
	 * The help. For a player the keys are keybind components: the client shows the key the player bound. Anything else
	 * (the console, a command block) gets the key mappings' names, since a keybind flattened on the server prints its
	 * raw id. The source cannot tell where its output goes, so `execute as <player> run veldar help` typed in the console
	 * prints the raw ids there (accepted). The admin lines are built from the same command words as the tree.
	 */
	static int help(CommandContext<CommandSourceStack> ctx) {
		CommandSourceStack source = ctx.getSource();
		Function<String, Component> key = source.getPlayer() != null ? Component::keybind : Component::translatable;
		List<Component> lines = new ArrayList<>();
		lines.add(Component.translatable(CommandTexts.HELP_KEY_X, key.apply(MasterDef.KEY_X)));
		lines.add(Component.translatable(CommandTexts.HELP_KEY_Z, key.apply(MasterDef.KEY_Z)));
		lines.add(Component.translatable(CommandTexts.HELP_KEY_H, key.apply(Texts.KEY_THIRD), key.apply(Texts.KEY_RECALL)));
		lines.add(Component.translatable(CommandTexts.HELP_TRANSFER, TransferCommand.syntax()));
		lines.add(Component.translatable(CommandTexts.HELP_TOOLTIP));
		// The player's own client answers it (HudSettingsCommand); the server only knows it
		lines.add(Component.translatable(HudTexts.HELP, HudCommand.syntax()));
		if (VeldarPermissions.isAdmin(source)) {
			lines.add(Component.translatable(CommandTexts.HELP_GIVE, GiveCommand.syntax(false)));
			lines.add(Component.translatable(CommandTexts.HELP_FRAME, Texts.cmd(Texts.CMD_FRAME, CommandTexts.playerOptional())));
			lines.add(Component.translatable(CommandTexts.HELP_OWNER, Texts.cmd(Texts.CMD_OWNER, CommandTexts.master(), CommandTexts.player())));
			lines.add(Component.translatable(CommandTexts.HELP_ALLOW, Texts.cmd(Texts.CMD_ALLOW, CommandTexts.targetOrAll(), CommandTexts.player())));
			lines.add(Component.translatable(CommandTexts.HELP_DENY, Texts.cmd(Texts.CMD_DENY, CommandTexts.targetOrAll(), CommandTexts.player())));
			lines.add(Component.translatable(CommandTexts.HELP_STAGE, Texts.cmd(Texts.CMD_STAGE, CommandTexts.master(), CommandTexts.stage())));
			lines.add(Component.translatable(CommandTexts.HELP_TUNE, Texts.cmd(Texts.CMD_TUNE, CommandTexts.master(), CommandTexts.tuning(), CommandTexts.optional(Texts.FORCE))));
			lines.add(Component.translatable(CommandTexts.HELP_ACCESS, Texts.cmd(Texts.CMD_ACCESS, CommandTexts.playerOptional())));
			lines.add(Component.translatable(CommandTexts.HELP_INFO, Texts.cmd(Texts.CMD_INFO, CommandTexts.targetOptional()), Texts.cmd(Texts.CMD_LIST)));
			lines.add(Component.translatable(CommandTexts.HELP_MEMORY, Texts.cmd(Texts.CMD_MEMORY, CommandTexts.number(), CommandTexts.counterOptional())));
			lines.add(Component.translatable(CommandTexts.HELP_COOLDOWN_RESET, Texts.cmd(Texts.CMD_COOLDOWN_RESET, CommandTexts.playerOptional())));
			lines.add(Component.translatable(CommandTexts.HELP_MANA, Texts.cmd(Texts.CMD_MANA, CommandTexts.mana())));
			lines.add(Component.translatable(CommandTexts.HELP_HEARTH, HearthCommand.syntax()));
		}
		VeldarCommands.reply(source, Component.translatable(CommandTexts.HELP_HEADER));
		// Gray text; the commands in it keep their own white
		for (Component line : lines) source.sendSuccess(() -> Component.literal(INDENT).append(line).withStyle(ChatFormatting.GRAY), false);
		return 1;
	}
}
