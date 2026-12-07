package dev.veldar.client;

import org.jspecify.annotations.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;

import dev.veldar.Veldar;
import dev.veldar.mana.ManaRules;

/** One local ambient voice, reused if the reserve crosses back into the void during its release. */
public final class CriticalEtherAudio {
	private static final SoundEvent TONE = SoundEvent.createVariableRangeEvent(Veldar.id("ether.critical"));
	private static final int RETRY_TICKS = 20;
	private static @Nullable Voice voice;
	private static int retry;

	private CriticalEtherAudio() {
	}

	static void register() {
		ClientTickEvents.END_CLIENT_TICK.register(CriticalEtherAudio::tick);
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> stop(client.getSoundManager()));
	}

	private static void tick(Minecraft client) {
		LocalPlayer player = client.player;
		ClientLevel level = client.level;
		SoundManager sounds = client.getSoundManager();
		if (client.isPaused() || player == null || level == null || !player.isAlive() || player.isCreative() || player.isSpectator()
			|| client.options.getFinalSoundSourceVolume(SoundSource.AMBIENT) <= 0F) {
			stop(sounds);
			return;
		}

		ClientMana.View mana = ClientMana.forPlayer(player);
		if (mana == null) {
			stop(sounds);
			return;
		}
		boolean critical = mana.zone() == ManaRules.ZONE_VOID;

		if (voice != null && (voice.player != player || voice.level != level || voice.isStopped() || !sounds.isActive(voice))) stop(sounds);
		if (voice != null) {
			voice.critical = critical;
		} else if (retry > 0) {
			retry--;
		} else if (critical) {
			Voice next = new Voice(player, level);
			if (sounds.play(next) != SoundEngine.PlayResult.NOT_STARTED) voice = next;
			else retry = RETRY_TICKS;
		}
	}

	private static void stop(SoundManager sounds) {
		if (voice != null) {
			voice.halt();
			sounds.stop(voice);
			voice = null;
		}
		retry = 0;
	}

	private static final class Voice extends AbstractTickableSoundInstance {
		private static final float GAIN = 0.54F;
		private static final float ATTACK = GAIN / 22F;
		private static final float RELEASE = GAIN / 28F;
		private final LocalPlayer player;
		private final ClientLevel level;
		private boolean critical = true;

		Voice(LocalPlayer player, ClientLevel level) {
			super(TONE, SoundSource.AMBIENT, SoundInstance.createUnseededRandom());
			this.player = player;
			this.level = level;
			relative = true;
			attenuation = Attenuation.NONE;
			looping = true;
			volume = 0F;
		}

		void halt() {
			stop();
		}

		@Override
		public boolean canStartSilent() {
			return true;
		}

		@Override
		public void tick() {
			volume = Mth.approach(volume, critical ? GAIN : 0F, critical ? ATTACK : RELEASE);
			if (!critical && volume <= 0F) stop();
		}
	}
}
