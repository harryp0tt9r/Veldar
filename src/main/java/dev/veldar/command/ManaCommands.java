package dev.veldar.command;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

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
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;

import dev.veldar.Veldar;
import dev.veldar.data.ManaGrowth;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.mana.ManaRules;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.ManaStats;
import dev.veldar.text.Texts;

/**
 * /veldar mana (0.2.2, admin): the Ether of an online player. Without a word after the nickname it tells the Ether, the
 * reserve and the rate; set and add change the value (cut to 0 and the reserve, applied at once and told to the player's
 * client; the numbers are units up to the code cap, so that units x 100 cannot wrap), full fills the flask, reserve shows
 * the parts of the reserve. A reply reads «Имя: поле - значение». 0.2.14 adds /veldar mana stats [ник] (also after the
 * nickname): the Ether that came in and went out, the combat seconds, the time spent at half strength; and growth, the
 * rites of the reserve set by hand for a test: growth &lt;rite&gt; on|off sets or clears one flag of veldar:mana_growth,
 * growth clear clears all four. Both refresh the flask at once.
 */
public final class ManaCommands {
	// The four rites in their order, as the command writes them
	static final List<String> RITES = List.of("awakening", "saturation", "abyss", "ascension");

	private ManaCommands() {
	}

	static LiteralArgumentBuilder<CommandSourceStack> node() {
		return Commands.literal(Texts.CMD_MANA)
			.executes(ctx -> status(ctx, VeldarCommands.self(ctx.getSource(), syntax())))
			.then(Commands.literal(Texts.CMD_STATS)
				.executes(ctx -> stats(ctx, VeldarCommands.self(ctx.getSource(), syntax())))
				.then(Commands.argument(VeldarCommands.ARG_PLAYER, GameProfileArgument.gameProfile()).suggests(onlineNames())
					.executes(ctx -> stats(ctx, target(ctx)))))
			.then(Commands.argument(VeldarCommands.ARG_PLAYER, GameProfileArgument.gameProfile()).suggests(onlineNames())
				.executes(ctx -> status(ctx, target(ctx)))
				.then(Commands.literal(Texts.CMD_SET)
					.then(Commands.argument(VeldarCommands.ARG_VALUE, IntegerArgumentType.integer(0, ManaRules.CODE_CAP))
						.executes(ctx -> done(ctx, target(ctx), false, IntegerArgumentType.getInteger(ctx, VeldarCommands.ARG_VALUE)))))
				.then(Commands.literal(Texts.CMD_ADD)
					.then(Commands.argument(VeldarCommands.ARG_VALUE, IntegerArgumentType.integer(-ManaRules.CODE_CAP, ManaRules.CODE_CAP))
						.executes(ctx -> done(ctx, target(ctx), true, IntegerArgumentType.getInteger(ctx, VeldarCommands.ARG_VALUE)))))
				.then(Commands.literal(Texts.CMD_FULL).executes(ctx -> full(ctx, target(ctx))))
				.then(Commands.literal(Texts.CMD_RESERVE).executes(ctx -> reserve(ctx, target(ctx))))
				.then(Commands.literal(Texts.CMD_STATS).executes(ctx -> stats(ctx, target(ctx))))
				.then(growth()));
	}

	// growth clear | growth <rite> on|off
	private static LiteralArgumentBuilder<CommandSourceStack> growth() {
		LiteralArgumentBuilder<CommandSourceStack> node = Commands.literal(Texts.CMD_GROWTH)
			.then(Commands.literal(Texts.CMD_CLEAR).executes(ctx -> growthClear(ctx, target(ctx))));
		for (int i = 0; i < RITES.size(); i++) {
			int order = i + 1;
			node.then(Commands.literal(RITES.get(i))
				.then(Commands.literal(Texts.CMD_ON).executes(ctx -> growthSet(ctx, target(ctx), order, true)))
				.then(Commands.literal(Texts.CMD_OFF).executes(ctx -> growthSet(ctx, target(ctx), order, false))));
		}
		return node;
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

	// «Аня: обряд awakening - on, резерв теперь 13.»: the flag set by hand, the flask told the new size
	private static int growthSet(CommandContext<CommandSourceStack> ctx, ServerPlayer player, int order, boolean on) {
		player.setAttached(VeldarAttachments.MANA_GROWTH, VeldarAttachments.growth(player).flag(order, on));
		ManaService.refresh(player);
		VeldarCommands.report(ctx.getSource(), Component.translatable(CommandTexts.MANA_GROWTH_SET, player.getPlainTextName(),
			RITES.get(order - 1), on ? Texts.CMD_ON : Texts.CMD_OFF, ManaRules.reserve(player)));
		return 1;
	}

	private static int growthClear(CommandContext<CommandSourceStack> ctx, ServerPlayer player) {
		player.setAttached(VeldarAttachments.MANA_GROWTH, ManaGrowth.EMPTY);
		ManaService.refresh(player);
		VeldarCommands.report(ctx.getSource(), Component.translatable(CommandTexts.MANA_GROWTH_CLEARED, player.getPlainTextName(),
			ManaRules.reserve(player)));
		return 1;
	}

	/**
	 * «Аня: приход эфира - восстановление 12,5, сон 5; обелиск забрал 0.», then what the powers spent, how long the player was in
	 * combat and in it with a full flask, and the passives that spent time at half strength. Server memory since the server started.
	 */
	private static int stats(CommandContext<CommandSourceStack> ctx, ServerPlayer player) {
		UUID id = player.getUUID();
		String name = player.getPlainTextName();
		CommandSourceStack source = ctx.getSource();
		VeldarCommands.reply(source, Component.translatable(CommandTexts.MANA_STATS_INCOME, name,
			units((int) ManaStats.incomeCenti(id, ManaStats.Income.REGEN)), units((int) ManaStats.incomeCenti(id, ManaStats.Income.SLEEP)),
			units((int) ManaStats.drainedCenti(id))));
		long infusion = ManaStats.incomeCenti(id, ManaStats.Income.INFUSION);
		long shard = ManaStats.incomeCenti(id, ManaStats.Income.SHARD);
		if (infusion > 0 || shard > 0) {
			VeldarCommands.reply(source, Component.translatable(CommandTexts.MANA_STATS_CONSUMABLES, name,
				units((int) infusion), units((int) shard)));
		}
		Map<Identifier, Long> spent = ManaStats.spentBy(id);
		long total = spent.values().stream().mapToLong(Long::longValue).sum();
		VeldarCommands.reply(source, Component.translatable(CommandTexts.MANA_STATS_SPENT, name, units((int) total), listed(spent, true)));
		long combat = ManaStats.combatSeconds(id);
		long full = ManaStats.fullInCombatSeconds(id);
		VeldarCommands.reply(source, Component.translatable(CommandTexts.MANA_STATS_COMBAT, name, combat, full, combat == 0 ? 0 : full * 100 / combat));
		VeldarCommands.reply(source, Component.translatable(CommandTexts.MANA_STATS_WEAK, name, listed(ManaStats.weakTicksBy(id), false)));
		long cold = ManaStats.coldSeconds(id);
		VeldarCommands.reply(source, Component.translatable(CommandTexts.MANA_STATS_COLD, name, cold,
			combat == 0 ? 0 : cold * 100 / combat, ManaStats.coldSeconds(id, 1), ManaStats.coldSeconds(id, 2), ManaStats.coldSeconds(id, 3)));
		return 1;
	}

	// «heavy_hit 3,2, catch_fall 1»: the biggest first; for ticks, seconds. «ничего» when empty
	private static Component listed(Map<Identifier, Long> by, boolean centi) {
		List<Map.Entry<Identifier, Long>> entries = new ArrayList<>(by.entrySet());
		entries.removeIf(entry -> entry.getValue() <= 0);
		if (entries.isEmpty()) return Component.translatable(CommandTexts.MANA_STATS_NONE);
		entries.sort(Map.Entry.<Identifier, Long>comparingByValue(Comparator.reverseOrder()).thenComparing(entry -> entry.getKey().toString()));
		List<String> parts = new ArrayList<>();
		for (Map.Entry<Identifier, Long> entry : entries) {
			parts.add(entry.getKey().getPath() + " " + (centi ? units((int) (long) entry.getValue()) : (entry.getValue() / 20) + " с"));
		}
		return Component.literal(String.join(", ", parts));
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
