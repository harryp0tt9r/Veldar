package dev.veldar.power;

import org.jspecify.annotations.Nullable;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import dev.veldar.sign.Feedback;
import dev.veldar.text.Cues;
import dev.veldar.text.Cues.Cue;

/** Text is kept for diagnostic reports only. Players receive cues and signs. */
public record Notice(@Nullable Component text, Channel channel, @Nullable Cue cue, @Nullable Feedback feedback) {
	public Notice(@Nullable Component text, Channel channel, @Nullable Cue cue) {
		this(text, channel, cue, null);
	}

	public static Notice sign(Feedback feedback) {
		return new Notice(null, Channel.ACTION_BAR, null, feedback);
	}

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
		if (feedback != null) feedback.show(player);
		else if (text != null) Feedback.REFUSED.show(player);
	}
}
