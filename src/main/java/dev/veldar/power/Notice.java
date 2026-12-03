package dev.veldar.power;

import org.jspecify.annotations.Nullable;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import dev.veldar.text.Texts;

/**
 * A line for the player after a power fired or refused: the text without the prefix «[Наследие]», which whoever sends
 * it adds once. Action bar lines of one Z press are merged by the dispatcher into one line joined by « · »; chat lines
 * go out separately. merged is the shorter text that takes the place of text in such a merged line (null: text is
 * used as it is). lacking is set on a refusal for lack of Ether and names the power: a merged line of more than two
 * parts, which would not fit the action bar, folds all such refusals into one part, «Калитка, Заслон: мало эфира».
 */
public record Notice(Component text, Channel channel, @Nullable Component merged, @Nullable Component lacking) {
	public enum Channel {
		ACTION_BAR,
		CHAT
	}

	public Notice(Component text, Channel channel) {
		this(text, channel, null, null);
	}

	// An action bar line with a shorter form for the merged line of a Z press
	public static Notice actionBar(Component text, Component merged) {
		return new Notice(text, Channel.ACTION_BAR, merged, null);
	}

	// A refusal for lack of Ether: the short form for a merged line, and the power's name for a folded one
	public static Notice lacking(Component text, Component merged, Component power) {
		return new Notice(text, Channel.ACTION_BAR, merged, power);
	}

	public static Notice actionBar(Component text) {
		return new Notice(text, Channel.ACTION_BAR);
	}

	public static Notice chat(Component text) {
		return new Notice(text, Channel.CHAT);
	}

	public void send(ServerPlayer player) {
		if (channel == Channel.ACTION_BAR) {
			player.sendOverlayMessage(Texts.prefixed(text));
		} else {
			player.sendSystemMessage(Texts.prefixed(text));
		}
	}
}
