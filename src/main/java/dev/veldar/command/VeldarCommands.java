package dev.veldar.command;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.Message;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.DynamicCommandExceptionType;
import com.mojang.brigadier.suggestion.SuggestionProvider;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.GameProfileArgument;
import net.minecraft.commands.synchronization.SingletonArgumentInfo;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;

import net.fabricmc.fabric.api.command.v2.ArgumentTypeRegistry;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.loader.api.FabricLoader;

import dev.veldar.Veldar;
import dev.veldar.VeldarPermissions;
import dev.veldar.artifact.Grant;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.dev.DevCommands;
import dev.veldar.scheduler.VeldarScheduler;
import dev.veldar.text.AdminChannel;
import dev.veldar.text.Texts;

/**
 * The command tree (§8, A61/A62): one root /veldar. The root, help and hud (the flask's settings) are open to everyone (/veldar alone shows the
 * help); every other subcommand requires an admin (VeldarPermissions: op level 2 or veldar:admin; the console passes)
 * and is therefore missing from the tree a non-admin's client gets, Tab included. The two target argument types are
 * registered here too. Replies go to the sender; changes are reported to the other admins and the log as well.
 */
public final class VeldarCommands {
	// A player whose veldar:admin permission changed gets the tree again; an op change already resends it (PlayerList.op)
	public static final int ADMIN_WATCH_PERIOD = 20;
	// Argument names: the client shows them in the usage line under the chat box («/veldar give <вещь> [reissue|<ник>]»),
	// so they are Russian and match the help's placeholders
	public static final String ARG_TARGET = "вещь";
	public static final String ARG_PLAYER = "ник";
	public static final String ARG_STAGE = "ступень";
	public static final String ARG_TUNING = "доводка";
	public static final String ARG_VALUE = "число";
	public static final String ARG_COUNTER = "счётчик";

	private static final DynamicCommandExceptionType ERROR = new DynamicCommandExceptionType(message -> (Message) message);
	// What the permission said at the last look, per online player
	private static final Map<UUID, Boolean> PERMITTED = new HashMap<>();

	/**
	 * Names for the profile arguments of owner, allow, deny and access: the online players and every name the registry
	 * keeps (owners, allowed, last holders), so offline players complete too. Runs on the server.
	 */
	static final SuggestionProvider<CommandSourceStack> PROFILES = (context, builder) -> {
		Set<String> names = new LinkedHashSet<>(context.getSource().getOnlinePlayerNames());
		for (MasterRegistry.Instance instance : MasterRegistry.get(context.getSource().getServer()).instances()) {
			MasterEntry entry = instance.entry();
			entry.owner().ifPresent(owner -> names.add(owner.name()));
			for (Grant allowed : entry.allowed()) names.add(allowed.name());
			entry.lastHolder().ifPresent(holder -> names.add(holder.name()));
		}
		names.removeIf(String::isEmpty);
		return SharedSuggestionProvider.suggest(names, builder);
	};

	private VeldarCommands() {
	}

	public static void init() {
		ArgumentTypeRegistry.registerArgumentType(Veldar.id("target"), TargetArgument.class, SingletonArgumentInfo.contextFree(TargetArgument::new));
		ArgumentTypeRegistry.registerArgumentType(Veldar.id("target_or_all"), TargetOrAllArgument.class,
			SingletonArgumentInfo.contextFree(TargetOrAllArgument::new));
		CommandRegistrationCallback.EVENT.register((dispatcher, registries, selection) -> register(dispatcher));
		ServerPlayerEvents.JOIN.register(player -> PERMITTED.put(player.getUUID(), permitted(player)));
		ServerPlayerEvents.LEAVE.register(player -> PERMITTED.remove(player.getUUID()));
		VeldarScheduler.every(ADMIN_WATCH_PERIOD, "admin-tree", VeldarCommands::watchAdmins);
	}

	private static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal(Texts.CMD_ROOT)
			.executes(InfoCommands::help)
			.then(Commands.literal(Texts.CMD_HELP).executes(InfoCommands::help))
			// The player's own settings of the flask: open to everyone, answered by his client (HudCommand)
			.then(HudCommand.node())
			.then(TransferCommand.node())
			.then(admin(GiveCommand.node()))
			.then(admin(FrameCommand.node()))
			.then(admin(AccessCommands.owner()))
			.then(admin(AccessCommands.allow()))
			.then(admin(AccessCommands.deny()))
			.then(admin(StateCommands.stage()))
			.then(admin(TuneCommand.node()))
			.then(admin(AccessCommands.access()))
			.then(admin(InfoCommands.info()))
			.then(admin(InfoCommands.list()))
			.then(admin(StateCommands.memory()))
			.then(admin(StateCommands.cooldownReset()))
			.then(admin(ManaCommands.node()))
			.then(admin(HearthCommand.node()))
			.then(admin(ObeliskCommand.node()));
		// Looking at the mod in runClient; never in a release jar, and open only to admins and the singleplayer host
		if (FabricLoader.getInstance().isDevelopmentEnvironment()) {
			root.then(DevCommands.node());
			dispatcher.register(CrucibleDevCommand.node());
		}
		dispatcher.register(root);
	}

	private static <T extends ArgumentBuilder<CommandSourceStack, T>> T admin(T node) {
		return node.requires(VeldarPermissions::isAdmin);
	}

	/**
	 * Sends the command tree again to every online player whose veldar:admin permission changed since the last look,
	 * so a new admin sees the subcommands without relogging. Returns how many trees went out.
	 */
	public static int watchAdmins(MinecraftServer server) {
		int sent = 0;
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			boolean now = permitted(player);
			Boolean before = PERMITTED.put(player.getUUID(), now);
			if (before != null && before != now) {
				server.getCommands().sendCommands(player);
				sent++;
			}
		}
		return sent;
	}

	private static boolean permitted(ServerPlayer player) {
		return player.checkPermission(VeldarPermissions.ADMIN, false);
	}

	// A reply to the sender only, with the prefix
	static void reply(CommandSourceStack source, Component body) {
		source.sendSuccess(() -> Texts.prefixed(body), false);
	}

	// A change: the reply to the sender, and the same line to every other online admin and to the log
	static void report(CommandSourceStack source, Component body) {
		reply(source, body);
		AdminChannel.send(source.getServer(), body, replied(source));
	}

	/**
	 * The online player the reply reached: the one whose own output the stack writes to, as vanilla's admin broadcast
	 * tells (the field is widened by veldar.classtweaker). Not getPlayer(): `execute as` swaps the entity and keeps the
	 * sender's output. Null for the console, a command block or any other output.
	 */
	private static @Nullable ServerPlayer replied(CommandSourceStack stack) {
		for (ServerPlayer player : stack.getServer().getPlayerList().getPlayers()) {
			if (player.commandSource() == stack.source) return player;
		}
		return null;
	}

	// A refusal: the command fails with this text
	static CommandSyntaxException failure(String key, Object... args) {
		return ERROR.create(Component.translatable(key, args));
	}

	// The player the command is about by default: the sender; from the console a nickname is needed
	static ServerPlayer self(CommandSourceStack source, Component syntax) throws CommandSyntaxException {
		ServerPlayer player = source.getPlayer();
		if (player == null) throw failure(CommandTexts.CONSOLE_NICK, syntax);
		return player;
	}

	// A command that works on the sender's hand or inventory: also the player of `execute as`
	static ServerPlayer player(CommandSourceStack source) throws CommandSyntaxException {
		ServerPlayer player = source.getPlayer();
		if (player == null) throw failure(CommandTexts.PLAYER_ONLY);
		return player;
	}

	// Exactly one profile: a selector that finds several players is refused
	static NameAndId profile(CommandContext<CommandSourceStack> context, String name) throws CommandSyntaxException {
		Collection<NameAndId> found = GameProfileArgument.getGameProfiles(context, name);
		if (found.size() != 1) throw failure(CommandTexts.ONE_PLAYER, found.size());
		return found.iterator().next();
	}

	static Component name(NameAndId who) {
		return Component.literal(who.name());
	}

	static Component names(List<Grant> grants) {
		if (grants.isEmpty()) return Component.translatable(CommandTexts.NOBODY);
		return ComponentUtils.formatList(grants.stream().map(Texts::player).toList(), Component.literal(", "));
	}

	static Component owner(@Nullable Grant owner) {
		return owner == null ? Component.translatable(CommandTexts.NOBODY) : Texts.player(owner);
	}

	static Component joined(List<Component> parts) {
		return ComponentUtils.formatList(parts, Component.literal(", "));
	}
}
