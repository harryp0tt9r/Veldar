package dev.veldar.client;

import org.jspecify.annotations.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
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

/** A single local bed for all cold zones, with a separate accent on entry into the void. */
final class EtherColdAudio {
	private static final SoundEvent TONE = SoundEvent.createVariableRangeEvent(Veldar.id("ether.critical"));
	private static final SoundEvent VOID_ENTRY = SoundEvent.createVariableRangeEvent(Veldar.id("ether.void_entry"));
	private static final int REARM_TICKS = 32;
	private static final int RETRY_TICKS = 20;
	private static @Nullable Session session;

	private EtherColdAudio() {
	}

	static void register() {
		ClientTickEvents.END_CLIENT_TICK.register(EtherColdAudio::tick);
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> reset(client.getSoundManager()));
	}

	private static void tick(Minecraft client) {
		LocalPlayer player = client.player;
		ClientLevel level = client.level;
		SoundManager sounds = client.getSoundManager();
		if (session != null && (session.player != player || session.level != level)) reset(sounds);
		if (player == null || level == null) return;

		ClientMana.View mana = ClientMana.forPlayer(player);
		if (client.isPaused() || mana == null || !player.isAlive() || player.isCreative() || player.isSpectator()
			|| client.options.getFinalSoundSourceVolume(SoundSource.AMBIENT) <= 0F) {
			if (session != null) session.suspend(sounds);
			return;
		}

		if (session == null) session = new Session(player, level);
		session.update(sounds, mana.zone());
	}

	private static void reset(SoundManager sounds) {
		if (session != null) session.suspend(sounds);
		session = null;
	}

	private static final class Session {
		private final LocalPlayer player;
		private final ClientLevel level;
		private @Nullable Voice voice;
		private @Nullable SoundInstance voidEntry;
		private int outsideVoid = REARM_TICKS;
		private int retry;

		Session(LocalPlayer player, ClientLevel level) {
			this.player = player;
			this.level = level;
		}

		void update(SoundManager sounds, int zone) {
			if (voice != null && (voice.isStopped() || !sounds.isActive(voice))) stopVoice(sounds);
			if (voice != null) {
				voice.zone = zone;
			} else if (retry > 0) {
				retry--;
			} else if (zone != ManaRules.ZONE_WARM) {
				Voice next = new Voice(zone);
				if (sounds.play(next) != SoundEngine.PlayResult.NOT_STARTED) voice = next;
				else retry = RETRY_TICKS;
			}

			if (zone == ManaRules.ZONE_VOID) {
				if (outsideVoid == REARM_TICKS) {
					voidEntry = SimpleSoundInstance.forLocalAmbience(VOID_ENTRY, 1F, 0.64F);
					sounds.play(voidEntry);
				}
				outsideVoid = 0;
			} else if (outsideVoid < REARM_TICKS) {
				outsideVoid++;
			}
		}

		void suspend(SoundManager sounds) {
			stopVoice(sounds);
			if (voidEntry != null) {
				sounds.stop(voidEntry);
				voidEntry = null;
			}
			retry = 0;
		}

		private void stopVoice(SoundManager sounds) {
			if (voice != null) {
				voice.halt();
				sounds.stop(voice);
				voice = null;
			}
		}
	}

	private static final class Voice extends AbstractTickableSoundInstance {
		private int zone;

		Voice(int zone) {
			super(TONE, SoundSource.AMBIENT, SoundInstance.createUnseededRandom());
			this.zone = zone;
			relative = true;
			attenuation = Attenuation.NONE;
			looping = true;
			volume = 0F;
			pitch = pitchFor(zone);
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
			float target = switch (zone) {
				case ManaRules.ZONE_CHILL -> 0.22F;
				case ManaRules.ZONE_FROST -> 0.36F;
				case ManaRules.ZONE_VOID -> 0.64F;
				default -> 0F;
			};
			volume = Mth.approach(volume, target, target > volume ? 0.034F : 0.023F);
			if (zone != ManaRules.ZONE_WARM) pitch = Mth.approach(pitch, pitchFor(zone), 0.025F);
			if (target == 0F && volume <= 0F) stop();
		}

		private static float pitchFor(int zone) {
			return switch (zone) {
				case ManaRules.ZONE_CHILL -> 1.17F;
				case ManaRules.ZONE_FROST -> 1.06F;
				default -> 0.93F;
			};
		}
	}
}
