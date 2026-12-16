package dev.veldar.text;

import java.util.function.BiConsumer;
import java.util.function.ToLongFunction;

import org.jspecify.annotations.Nullable;

import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;

import dev.veldar.fx.VeldarSound;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.power.Ambience;

/**
 * The sounds that took the place of the one-line notices (27.10: refusals, interrupts and confirmations are told by a sound,
 * not by text). A cue is a sound sent to the one player (never a broadcast), at most once per WINDOW ticks per
 * player per cue, so a held or spammed key does not machine-gun. Server thread only.
 */
public final class Cues {
	// Ten ticks: half a second between two equal cues for one player
	public static final int WINDOW = 10;

	public enum Cue {
		// A refusal: the power does not answer, a guard or a zone says no (a low dull bass note)
		REFUSE(Ambience.sound(VeldarSound.CUE_REFUSE, 0.8F, 0.6F)),
		// Not enough Ether, a passive under its line (a dull click, higher than the bass)
		NOT_ENOUGH(Ambience.sound(VeldarSound.CUE_EMPTY, 0.7F, 1.0F)),
		// A channel, a rite or a cut that ended before its end (a puff, as of a candle put out)
		INTERRUPT(Ambience.sound(VeldarSound.CUE_INTERRUPT, 0.8F, 1.0F)),
		HEARTH_CANCEL(Ambience.HEARTH_CANCEL.sounds().getFirst()),
		// Something was finished or told to the player, soft chime
		DONE(Ambience.sound(VeldarSound.CUE_DONE, 0.6F, 1.2F)),
		// Something was noted, quiet tick
		ACK(Ambience.sound(VeldarSound.CUE_ACK, 0.5F, 1.2F));

		private final Ambience.Sound sound;

		Cue(Ambience.Sound sound) {
			this.sound = sound;
		}

		public Ambience.Sound sound() {
			return sound;
		}
	}

	private static ToLongFunction<MinecraftServer> clock = MinecraftServer::getTickCount;
	private static @Nullable BiConsumer<ServerPlayer, Cue> recorder;

	private Cues() {
	}

	/** Plays the cue to this player alone; false when the same cue went to him less than WINDOW ticks ago. */
	public static boolean play(ServerPlayer player, Cue cue) {
		long now = clock.applyAsLong(player.level().getServer());
		if (!VeldarAttachments.runtime(player).takeCue(cue, now, WINDOW)) return false;
		BiConsumer<ServerPlayer, Cue> seen = recorder;
		if (seen != null) seen.accept(player, cue);
		if (player.connection == null) return true;
		Ambience.resolve(cue.sound().id()).ifPresent(holder -> player.connection.send(new ClientboundSoundPacket(holder, SoundSource.PLAYERS,
			player.getX(), player.getY(), player.getZ(), cue.sound().volume(), cue.sound().pitch(), player.getRandom().nextLong())));
		return true;
	}

	/** Replaces the clock (the server tick counter by default), for tests; returns the one that was there. */
	public static ToLongFunction<MinecraftServer> setClock(@Nullable ToLongFunction<MinecraftServer> replacement) {
		ToLongFunction<MinecraftServer> before = clock;
		clock = replacement != null ? replacement : MinecraftServer::getTickCount;
		return before;
	}

	/** Installs a recorder of the cues that were played (null: none) and returns the one that was there, for tests. */
	public static @Nullable BiConsumer<ServerPlayer, Cue> setRecorder(@Nullable BiConsumer<ServerPlayer, Cue> replacement) {
		BiConsumer<ServerPlayer, Cue> before = recorder;
		recorder = replacement;
		return before;
	}
}
