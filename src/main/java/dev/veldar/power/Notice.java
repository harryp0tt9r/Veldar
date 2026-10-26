package dev.veldar.power;

import org.jspecify.annotations.Nullable;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import dev.veldar.text.Cues;
import dev.veldar.text.Cues.Cue;
import dev.veldar.text.Texts;

/**
 * What the player is told after a power fired or refused: a cue (a sound to him alone, Cues) or, for the few lines a
 * sound cannot carry, a text without the prefix «[Наследие]», which whoever sends it adds once. Action bar lines of one Z
 * press are merged by the dispatcher into one line joined by « · »; chat lines go out separately.
 */
public record Notice(@Nullable Component text, Channel channel, @Nullable Cue cue) {
	public enum Channel {
		ACTION_BAR,
		CHAT
	}

	// A sound instead of a line
	public static Notice cue(Cue cue) {
		return new Notice(null, Channel.ACTION_BAR, cue);
	}

	public static Notice actionBar(Component text) {
		return new Notice(text, Channel.ACTION_BAR, null);
	}

	public static Notice chat(Component text) {
		return new Notice(text, Channel.CHAT, null);
	}

	public void send(ServerPlayer player) {
		if (cue != null) Cues.play(player, cue);
		if (text == null) return;
		if (channel == Channel.ACTION_BAR) {
			player.sendOverlayMessage(Texts.prefixed(text));
		} else {
			player.sendSystemMessage(Texts.prefixed(text));
		}
	}
}
