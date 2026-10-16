package dev.veldar.command;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import dev.veldar.artifact.ArtifactFactory;
import dev.veldar.artifact.Artifacts;
import dev.veldar.artifact.Notch;
import dev.veldar.power.LoadoutService;
import dev.veldar.text.Texts;

/**
 * /veldar frame [ник]: the admin's stand-in for the forge's «оправа» (0.5). The main-hand item of an online player
 * becomes a player artifact owned by that player.
 */
public final class FrameCommand {
	private FrameCommand() {
	}

	static LiteralArgumentBuilder<CommandSourceStack> node() {
		return Commands.literal(Texts.CMD_FRAME)
			.executes(ctx -> frame(ctx, VeldarCommands.self(ctx.getSource(), Texts.cmd(Texts.CMD_FRAME, CommandTexts.player()))))
			.then(Commands.argument(VeldarCommands.ARG_PLAYER, EntityArgument.player())
				.executes(ctx -> frame(ctx, EntityArgument.getPlayer(ctx, VeldarCommands.ARG_PLAYER))));
	}

	private static int frame(CommandContext<CommandSourceStack> ctx, ServerPlayer target) throws CommandSyntaxException {
		CommandSourceStack source = ctx.getSource();
		ItemStack stack = target.getMainHandItem();
		if (stack.isEmpty()) {
			throw target == source.getPlayer()
				? VeldarCommands.failure(CommandTexts.HAND_EMPTY)
				: VeldarCommands.failure(CommandTexts.FRAME_EMPTY_OTHER, target.getPlainTextName());
		}
		switch (ArtifactFactory.frame(stack, target.nameAndId(), Notch.day(source.getServer()))) {
			case ALREADY_ARTIFACT -> throw VeldarCommands.failure(CommandTexts.FRAME_ALREADY);
			case NOT_FRAMEABLE -> throw VeldarCommands.failure(CommandTexts.FRAME_NOT_FRAMEABLE);
			case FRAMED -> {
				// Written in place on a held stack: the holder's powers are rebuilt on the next use
				LoadoutService.markDirty(target);
				VeldarCommands.reply(source, Component.translatable(CommandTexts.FRAME_DONE, Artifacts.label(stack), target.getPlainTextName(),
					Artifacts.data(stack).sockets().size()));
			}
		}
		return 1;
	}
}
