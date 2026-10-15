package dev.veldar.power;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/**
 * A line for the player after a power fired or refused. Action bar lines of one Z press are merged by the dispatcher
 * (0.1.10) into one line joined by « · »; chat lines go out separately.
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
			player.sendOverlayMessage(text);
		} else {
			player.sendSystemMessage(text);
		}
	}
}
