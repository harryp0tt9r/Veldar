package dev.veldar.command;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import dev.veldar.master.MasterService;
import dev.veldar.text.Texts;

final class TransferCommand {
	static final String NAME = "transfer";

	private TransferCommand() {
	}

	static LiteralArgumentBuilder<CommandSourceStack> node() {
		return Commands.literal(NAME).then(Commands.argument(VeldarCommands.ARG_PLAYER, EntityArgument.player())
			.executes(TransferCommand::transfer));
	}

	static Component syntax() {
		return Texts.cmd(NAME, CommandTexts.player());
	}

	private static int transfer(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
		CommandSourceStack source = context.getSource();
		ServerPlayer from = VeldarCommands.player(source);
		ServerPlayer to = EntityArgument.getPlayer(context, VeldarCommands.ARG_PLAYER);
		Component item = from.getMainHandItem().getHoverName();
		switch (MasterService.transfer(from, to)) {
			case INVALID_RECIPIENT -> throw VeldarCommands.failure(CommandTexts.TRANSFER_RECIPIENT);
			case INVALID_ITEM -> throw VeldarCommands.failure(CommandTexts.TRANSFER_ITEM);
			case NOT_OWNER -> throw VeldarCommands.failure(CommandTexts.TRANSFER_OWNER);
			case RECALL_PENDING -> throw VeldarCommands.failure(CommandTexts.TRANSFER_RECALL);
			case INVENTORY_FULL -> throw VeldarCommands.failure(CommandTexts.TRANSFER_FULL, to.getPlainTextName());
			case TRANSFERRED -> VeldarCommands.reply(source,
				Component.translatable(CommandTexts.TRANSFER_DONE, item, to.getPlainTextName()));
		}
		return 1;
	}
}
