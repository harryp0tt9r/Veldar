package dev.veldar.channel;

import org.jspecify.annotations.Nullable;

import net.minecraft.network.chat.Component;

import dev.veldar.power.PowerContext;

/**
 * What one channelled power does round the lifetime ChannelService gives it: how long it runs, what it shows while it
 * runs, what the world must still allow when it ends and what it does then. The service owns everything that is the same
 * for every channel: the price and its refund, the cooldown at completion, the interrupts, the checks of access, stage
 * and combat hours. Поводырь (0.3.13) extends «К огню» through the same hooks: its companions lengthen the channel
 * (Channel.setDuration) and ride along in complete.
 */
public interface ChannelBehaviour {
	// The length in ticks of a channel this press starts (the power's duration param)
	int duration(PowerContext ctx);

	// The channel has just started (the price is paid): the first sound
	default void started(Channel channel) {
	}

	// Once for every tick the channel runs, age counted from 1; what the power shows meanwhile
	default void tick(Channel channel) {
	}

	/**
	 * What stops the channel from completing now, as the text the player is told; null when it may. Asked at the
	 * completion for the checks that the world can change while the channel runs (the same ones the start made).
	 */
	@Nullable Component recheck(Channel channel);

	/**
	 * The effect, at the completion after every check passed. False when it did not happen after all: the price comes back,
	 * no cooldown starts. The cooldown starts when this returns true.
	 */
	boolean complete(Channel channel);

	// After the cooldown started: what the player is told and shown on arrival
	default void arrived(Channel channel) {
	}
}
