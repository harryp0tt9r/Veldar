package dev.veldar.power;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import dev.veldar.text.Texts;

/**
 * A line for the player after a power fired or refused: the text without the prefix «[Наследие]», which whoever sends
 * it adds once. Action bar lines of one Z press are merged by the dispatcher into one line joined by « · »; chat lines
 * go out separately.
 */
public record Notice(Component text, Channel channel) {
	public enum Channel {
		ACTION_BAR,
		CHAT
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
