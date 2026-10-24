package dev.veldar.command;

import java.util.List;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;

import dev.veldar.hud.HudTexts;
import dev.veldar.text.Texts;

/**
 * /veldar hud [&lt;что&gt; [&lt;значение&gt;]] (0.2.5): the flask's settings. The settings are the player's own client's: the client
 * hears the line as the player sends it (HudSettingsCommand, on ClientSendMessageEvents.ALLOW_COMMAND) and answers in his chat; it
 * never reaches the server. This node is here so that the chat box knows the command: the words complete (the settings, then the
 * words of the one typed), the line is not painted red, and the help names it. A line that does reach the server (a console, a
 * command block, `execute as`) is told where the settings live. Open to everyone.
 */
public final class HudCommand {
	private HudCommand() {
	}

	static LiteralArgumentBuilder<CommandSourceStack> node() {
		return Commands.literal(Texts.CMD_HUD).executes(HudCommand::clientSide)
			.then(Commands.argument(HudTexts.ARG_SETTING_NODE, StringArgumentType.word())
				.suggests((ctx, builder) -> SharedSuggestionProvider.suggest(HudTexts.SETTINGS, builder))
				.executes(HudCommand::clientSide)
				// The rest of the line: Brigadier's «word» takes ASCII only, and the Russian words of the values are taken too
				.then(Commands.argument(HudTexts.ARG_VALUE_NODE, StringArgumentType.greedyString())
					.suggests((ctx, builder) -> SharedSuggestionProvider.suggest(words(ctx), builder))
					.executes(HudCommand::clientSide)));
	}

	// The words of the setting typed so far (the third word of the line)
	private static List<String> words(CommandContext<CommandSourceStack> ctx) {
		String[] typed = ctx.getInput().strip().split("\\s+");
		return typed.length > 2 ? HudTexts.WORDS.getOrDefault(typed[2], List.of()) : List.of();
	}

	// «/veldar hud <что> <значение>», the help line's click
	public static Component syntax() {
		return Texts.cmd(Texts.CMD_HUD, HudTexts.argSetting(), HudTexts.argValue());
	}

	private static int clientSide(CommandContext<CommandSourceStack> ctx) {
		ctx.getSource().sendFailure(Texts.prefixed(Component.translatable(HudTexts.SERVER_SIDE, syntax())));
		return 0;
	}
}
