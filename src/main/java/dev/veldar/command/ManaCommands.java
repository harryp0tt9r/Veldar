package dev.veldar.command;

import java.util.Locale;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.GameProfileArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;

import dev.veldar.Veldar;
import dev.veldar.mana.ManaRules;
import dev.veldar.mana.ManaService;
import dev.veldar.text.Texts;

/**
 * /veldar mana (0.2.2, admin): the Ether of an online player. Without a word after the nickname it tells the Ether, the
 * reserve and the rate; set and add change the value (cut to 0 and the reserve, applied at once and told to the player's
 * client; the numbers are units up to the code cap, so that units x 100 cannot wrap), full fills the flask, reserve shows
 * the parts of the reserve. A reply reads «Имя: поле - значение». The statistics of 0.2.14 join as /veldar mana stats.
 */
public final class ManaCommands {
	private ManaCommands() {
	}

	static LiteralArgumentBuilder<CommandSourceStack> node() {
		return Commands.literal(Texts.CMD_MANA)
			.executes(ctx -> status(ctx, VeldarCommands.self(ctx.getSource(), syntax())))
			.then(Commands.argument(VeldarCommands.ARG_PLAYER, GameProfileArgument.gameProfile()).suggests(onlineNames())
				.executes(ctx -> status(ctx, target(ctx)))
				.then(Commands.literal(Texts.CMD_SET)
					.then(Commands.argument(VeldarCommands.ARG_VALUE, IntegerArgumentType.integer(0, ManaRules.CODE_CAP))
						.executes(ctx -> done(ctx, target(ctx), false, IntegerArgumentType.getInteger(ctx, VeldarCommands.ARG_VALUE)))))
				.then(Commands.literal(Texts.CMD_ADD)
					.then(Commands.argument(VeldarCommands.ARG_VALUE, IntegerArgumentType.integer(-ManaRules.CODE_CAP, ManaRules.CODE_CAP))
						.executes(ctx -> done(ctx, target(ctx), true, IntegerArgumentType.getInteger(ctx, VeldarCommands.ARG_VALUE)))))
				.then(Commands.literal(Texts.CMD_FULL).executes(ctx -> full(ctx, target(ctx))))
				.then(Commands.literal(Texts.CMD_RESERVE).executes(ctx -> reserve(ctx, target(ctx)))));
	}

	// «/veldar mana [ник]», the hint of a console without a nickname
	private static Component syntax() {
		return Texts.cmd(Texts.CMD_MANA, CommandTexts.playerOptional());
	}

	// The online names to complete
	private static SuggestionProvider<CommandSourceStack> onlineNames() {
		return (context, builder) -> SharedSuggestionProvider.suggest(context.getSource().getOnlinePlayerNames(), builder);
	}

	// The named profile as an online player; an admin cannot change what an offline player holds
	private static ServerPlayer target(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		NameAndId who = VeldarCommands.profile(ctx, VeldarCommands.ARG_PLAYER);
		ServerPlayer player = ctx.getSource().getServer().getPlayerList().getPlayer(who.id());
		if (player == null) throw VeldarCommands.failure(CommandTexts.MANA_OFFLINE, who.name());
		return player;
	}

	// «Аня: эфир - 7 из 10, скорость 0,08 в секунду.»
	private static int status(CommandContext<CommandSourceStack> ctx, ServerPlayer player) {
		VeldarCommands.reply(ctx.getSource(), Component.translatable(CommandTexts.MANA_STATUS, player.getPlainTextName(),
			units(ManaService.centi(player)), units(ManaService.maxCenti(player)), decimal(ManaRules.rate(player), 2)));
		return 1;
	}

	// set cuts to 0..reserve, add adds (a negative number takes); the reply says what the Ether is now
	private static int done(CommandContext<CommandSourceStack> ctx, ServerPlayer player, boolean add, int units) {
		report(ctx, player, add ? ManaService.add(player, units * 100) : ManaService.set(player, units * 100));
		return 1;
	}

	private static int full(CommandContext<CommandSourceStack> ctx, ServerPlayer player) {
		report(ctx, player, ManaService.fill(player));
		return 1;
	}

	// «Аня: эфир - 5 из 10.», to the sender, the other admins and the log
	private static void report(CommandContext<CommandSourceStack> ctx, ServerPlayer player, int centi) {
		Veldar.LOGGER.info("[Veldar] эфир {}: {}", player.getPlainTextName(), units(centi));
		VeldarCommands.report(ctx.getSource(), Component.translatable(CommandTexts.MANA_DONE, player.getPlainTextName(), units(centi),
			units(ManaService.maxCenti(player))));
	}

	// «Аня: резерв - 13 (основа 10, вещи 3, рост 0, залог 0).»
	private static int reserve(CommandContext<CommandSourceStack> ctx, ServerPlayer player) {
		ManaRules.Reserve parts = ManaRules.breakdown(player);
		VeldarCommands.reply(ctx.getSource(), Component.translatable(CommandTexts.MANA_RESERVE, player.getPlainTextName(), parts.total(),
			parts.base(), parts.items(), parts.growth(), parts.pledge()));
		return 1;
	}

	// Hundredths as units for an admin: whole when whole, else with the hundredths trimmed: 7, 7,5, 7,04
	public static String units(int centi) {
		if (centi % 100 == 0) return Integer.toString(centi / 100);
		return decimal(centi / 100.0, 2).replaceAll("0+$", "");
	}

	// A number with a decimal comma, as the replies write them
	public static String decimal(double value, int digits) {
		return String.format(Locale.ROOT, "%." + digits + "f", value).replace('.', ',');
	}
}
