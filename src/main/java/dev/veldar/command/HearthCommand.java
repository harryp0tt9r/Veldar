package dev.veldar.command;

import java.util.Optional;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import dev.veldar.artifact.Grant;
import dev.veldar.hearth.HearthService;
import dev.veldar.hearth.HearthStatus;
import dev.veldar.item.VeldarItems;
import dev.veldar.text.Texts;

/**
 * /veldar hearth [give [ник] | clear] (§10, A61, admin only by A62): without an argument, where the Hearth burns and
 * who keeps it, or that its block is gone, or that none is lit; give hands the item over (Delivery; a dead target is
 * refused as by give); clear forgets the point and the keeper (the block, if any, stays unlit: an admin breaks it).
 */
public final class HearthCommand {
	private HearthCommand() {
	}

	static LiteralArgumentBuilder<CommandSourceStack> node() {
		return Commands.literal(Texts.CMD_HEARTH).executes(HearthCommand::status)
			.then(Commands.literal(Texts.CMD_GIVE)
				.executes(ctx -> give(ctx, VeldarCommands.self(ctx.getSource(), giveSyntax(true))))
				.then(Commands.argument(VeldarCommands.ARG_PLAYER, EntityArgument.player())
					.executes(ctx -> give(ctx, EntityArgument.getPlayer(ctx, VeldarCommands.ARG_PLAYER)))))
			.then(Commands.literal(Texts.CMD_CLEAR).executes(HearthCommand::clear));
	}

	// «/veldar hearth [give [ник]|clear]», the help line
	public static Component syntax() {
		return Texts.cmd(Texts.CMD_HEARTH, CommandTexts.hearth());
	}

	// «/veldar hearth give [ник]», also the hint the Hearth's names get as a target
	public static Component giveSyntax(boolean nick) {
		return Texts.cmd(Texts.CMD_HEARTH, Texts.CMD_GIVE, nick ? CommandTexts.player() : CommandTexts.playerOptional());
	}

	// «Последний Очаг: 12 64 -30 Верхний мир, на месте, хранитель - Аня.»
	private static int status(CommandContext<CommandSourceStack> ctx) {
		MinecraftServer server = ctx.getSource().getServer();
		HearthStatus status = HearthService.status(server);
		Component keeper = VeldarCommands.owner(HearthService.keeper(server).orElse(null));
		Component line = switch (status) {
			case HearthStatus.None _ -> Component.translatable(CommandTexts.HEARTH_NONE);
			case HearthStatus.Valid(GlobalPos point) -> where(CommandTexts.HEARTH_STATUS, point, keeper);
			case HearthStatus.Missing(GlobalPos point) -> where(CommandTexts.HEARTH_MISSING, point, keeper);
		};
		VeldarCommands.reply(ctx.getSource(), line);
		return 1;
	}

	private static Component where(String key, GlobalPos point, Component keeper) {
		BlockPos pos = point.pos();
		return Component.translatable(key, pos.getX(), pos.getY(), pos.getZ(), Texts.dimension(point.dimension()), keeper);
	}

	private static int give(CommandContext<CommandSourceStack> ctx, ServerPlayer target) throws CommandSyntaxException {
		// As give: a player on the death screen would lose the item on respawn
		if (!target.isAlive()) throw VeldarCommands.failure(CommandTexts.GIVE_DEAD, target.getPlainTextName());
		Delivery.giveOrDrop(target, new ItemStack(VeldarItems.LAST_HEARTH));
		VeldarCommands.report(ctx.getSource(), Component.translatable(CommandTexts.HEARTH_GIVEN, target.getPlainTextName()));
		return 1;
	}

	// The point and the keeper forgotten; the keeper is told when someone else did it
	private static int clear(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		CommandSourceStack source = ctx.getSource();
		MinecraftServer server = source.getServer();
		Optional<Grant> keeper = HearthService.keeper(server);
		if (!HearthService.clear(server)) throw VeldarCommands.failure(CommandTexts.HEARTH_NONE);
		VeldarCommands.report(source, Component.translatable(CommandTexts.HEARTH_CLEARED));
		ServerPlayer sender = source.getPlayer();
		HearthService.tellKeeper(server, keeper, sender == null ? null : sender.getUUID());
		return 1;
	}
}
