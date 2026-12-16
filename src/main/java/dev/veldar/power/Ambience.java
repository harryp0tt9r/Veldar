package dev.veldar.power;

import java.util.List;
import java.util.Optional;

import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;

import dev.veldar.Veldar;
import dev.veldar.fx.VeldarSound;

/** Spatial and personal playback with the original distance and pitch curves. */
public enum Ambience {
	HEARTH_PATH(custom(VeldarSound.HEARTH_ARRIVE, 0.95F)),
	HEARTH_PATH_DEPART(custom(VeldarSound.HEARTH_DEPART, 0.65F)),
	HEARTH_PATH_CHANNEL(custom(VeldarSound.HEARTH_CHARGE, 0.72F)),
	HEARTH_APPROACH(custom(VeldarSound.HEARTH_APPROACH, 0.85F)),
	HEARTH_CANCEL(custom(VeldarSound.HEARTH_CANCEL, 0.73F)),
	BINDWEED_START(custom(VeldarSound.BINDWEED_START, 0.85F)),
	BINDWEED_WALL(custom(VeldarSound.BINDWEED_WALL, 0.95F)),
	BINDWEED_ARRIVE(custom(VeldarSound.BINDWEED_ARRIVE, 0.85F)),
	ADDER_RELEASE(custom(VeldarSound.ADDER_RELEASE, 0.72F)),
	ADDER_CRAWL(custom(VeldarSound.ADDER_CRAWL, 0.62F)),
	ADDER_BITE(custom(VeldarSound.ADDER_BITE, 0.92F)),
	ADDER_TIMEOUT(custom(VeldarSound.ADDER_TIMEOUT, 0.7F)),

	HEARTH_BIND(sound(VeldarSound.HEARTH_BIND, 0.7F, 1.0F)),

	MEMORY(sound(VeldarSound.MEMORY_RISE, 0.8F, 0.9F)),

	// Packet volume controls range (48 blocks here). Limit loudness in the clips.
	TOCSIN_BELL(sound(VeldarSound.IRON_TOCSIN, 3.0F, 1.0F)),
	RESCUE(sound(VeldarSound.IRON_RESCUE, 1.0F, 1.25F)),
	HEAVY_HIT(sound(VeldarSound.IRON_STRIKE, 0.5F, 1.0F)),

	DROUGHT_WHEEZE(sound(VeldarSound.DROUGHT_WHEEZE, 0.4F, 0.7F)),
	SMOKE_SWEEP(sound(VeldarSound.RESIN_SWEEP, 1.0F, 0.85F)),

	BERSERK_ROAR(sound(VeldarSound.RESIN_ROAR, 1.0F, 1.4F)),

	CHASE_MARK(sound(VeldarSound.CHASE_MARK, 0.9F, 0.8F)),
	CHASE_STEER(sound(VeldarSound.CHASE_STEER, 0.5F, 1.7F)),

	PATROL_CHIME(custom(VeldarSound.PATROL_START, 1.5F)),
	WICKET_CREAK(sound(VeldarSound.PATROL_WICKET, 1.0F, 0.8F)),

	CATCH_FALL_LAND(sound(VeldarSound.STAR_LAND, 1.0F, 1.0F)),
	CATCH_FALL_LAND_HEAVY(sound(VeldarSound.STAR_CRASH, 1.0F, 1.0F)),
	CATCH_FALL_CHIME(sound(VeldarSound.STAR_BOUNCE, 1.0F, 1.0F)),

	VEIN_NOTE(sound(VeldarSound.VEIN_NOTE, 1.0F, 1.0F)),
	VEIN_DROP(sound(VeldarSound.VEIN_DROP, 0.5F, 1.2F)),

	TRENCH_COLUMN(sound(VeldarSound.TRENCH_COLUMN, 1.0F, 0.9F)),
	TRENCH_PRESS(sound(VeldarSound.TRENCH_PRESS, 1.5F, 0.7F));

	public record Sound(Identifier id, float volume, float pitch) {
	}

	private final List<Sound> sounds;

	Ambience(Sound... sounds) {
		this.sounds = List.of(sounds);
	}

	/** Keep the existing vanilla lookup for callers supplying a Minecraft sound path. */
	public static Sound sound(String path, float volume, float pitch) {
		return new Sound(Identifier.withDefaultNamespace(path), volume, pitch);
	}

	public static void registerSounds() {
		VeldarSound.init();
	}

	public static Sound sound(VeldarSound event, float volume, float pitch) {
		return new Sound(event.id(), volume, pitch);
	}

	private static Sound custom(VeldarSound event, float volume) {
		return sound(event, volume, 1F);
	}

	public List<Sound> sounds() {
		return sounds;
	}

	// Heard by this player only, at the player's position
	public void play(ServerPlayer player) {
		play(player, 1F, 1F);
	}

	// Heard by this player only, at the player's position, with the volume and the pitch of each sound multiplied by the scales
	public void play(ServerPlayer player, float volumeScale, float pitchScale) {
		playFor(player, player.position(), volumeScale, pitchScale);
	}

	public void playFor(ServerPlayer player, Vec3 at) {
		playFor(player, at, 1F, 1F);
	}

	private void playFor(ServerPlayer player, Vec3 at, float volumeScale, float pitchScale) {
		if (player.connection == null) return;
		for (Sound sound : sounds) {
			resolve(sound.id()).ifPresent(holder -> player.connection.send(new ClientboundSoundPacket(holder, SoundSource.PLAYERS,
				at.x, at.y, at.z, sound.volume() * volumeScale, sound.pitch() * pitchScale, player.getRandom().nextLong())));
		}
	}

	// Heard by everyone near the point
	public void playAt(ServerLevel level, Vec3 at) {
		for (Sound sound : sounds) {
			resolve(sound.id()).ifPresent(holder -> level.playSound(null, at.x, at.y, at.z, holder, SoundSource.PLAYERS, sound.volume(),
				sound.pitch()));
		}
	}

	// Heard by the players within radius blocks of the point only. The range of the packet that playAt sends is the sound's own
	// (16 blocks, or 16 x volume above 1), whatever the volume, so a sound meant for a shorter range is sent to those players alone
	public void playWithin(ServerLevel level, Vec3 at, double radius) {
		for (Sound sound : sounds) {
			resolve(sound.id()).ifPresent(holder -> {
				long seed = level.getRandom().nextLong();
				for (ServerPlayer player : level.players()) {
					if (player.distanceToSqr(at) > radius * radius) continue;
					player.connection.send(new ClientboundSoundPacket(holder, SoundSource.PLAYERS, at.x, at.y, at.z, sound.volume(), sound.pitch(), seed));
				}
			});
		}
	}

	// As playAt, the volume and the pitch of each sound multiplied by the scales
	public void playAt(ServerLevel level, Vec3 at, float volumeScale, float pitchScale) {
		for (Sound sound : sounds) {
			resolve(sound.id()).ifPresent(holder -> level.playSound(null, at.x, at.y, at.z, holder, SoundSource.PLAYERS, sound.volume() * volumeScale,
				sound.pitch() * pitchScale));
		}
	}

	public static Optional<Holder<SoundEvent>> resolve(Identifier id) {
		Optional<Holder<SoundEvent>> holder = BuiltInRegistries.SOUND_EVENT.get(id).map(h -> h);
		if (holder.isEmpty()) Veldar.LOGGER.warn("[Veldar] нет звука {}", id);
		return holder;
	}
}
