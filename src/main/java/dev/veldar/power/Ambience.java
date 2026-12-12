package dev.veldar.power;

import java.util.List;
import java.util.Optional;

import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;

import dev.veldar.Veldar;

/**
 * The sounds of the powers, by sound id: play to one player, or playAt for everyone near a point. MEMORY and
 * HEARTH_BIND are in use, and the sounds of the Железное Сердце (0.2.6), of the Подхват (0.2.8), of the Сердце жилы and of the Ров (0.2.10)
 * and of «К огню» (0.2.13). The
 * sounds named after the 22 Skript powers went with them in 0.2.1: the masters' signature sounds (docs/MASTER_POWERS.md)
 * come with their powers.
 */
public enum Ambience {
	HEARTH_PATH(custom("hearth.arrive", 0.95F)),
	HEARTH_PATH_DEPART(custom("hearth.depart", 0.65F)),
	HEARTH_PATH_CHANNEL(custom("hearth.charge", 0.72F)),
	HEARTH_APPROACH(custom("hearth.approach", 0.85F)),
	HEARTH_CANCEL(custom("hearth.cancel", 0.73F)),
	BINDWEED_START(custom("bindweed.start", 0.85F)),
	BINDWEED_WALL(custom("bindweed.wall", 0.95F)),
	BINDWEED_ARRIVE(custom("bindweed.arrive", 0.85F)),
	ADDER_RELEASE(custom("adder.release", 0.72F)),
	ADDER_CRAWL(custom("adder.crawl", 0.62F)),
	ADDER_BITE(custom("adder.bite", 0.92F)),
	ADDER_TIMEOUT(custom("adder.timeout", 0.7F)),
	// Skript tvedir_bind
	HEARTH_BIND(sound("block.respawn_anchor.set_spawn", 0.7F, 1.0F)),
	// A memory tier rose (REG:248)
	MEMORY(sound("block.amethyst_block.resonate", 0.8F, 0.9F)),
	// The bell of the Набат on the edge (volume 3: about 48 blocks), the anvil of a rescue, the chain of the heavy-hit rider
	// (volume 0.5: still sent to 16 blocks, only quieter there)
	TOCSIN_BELL(sound("block.bell.use", 3.0F, 1.0F)),
	RESCUE(sound("block.anvil.use", 1.0F, 1.25F)),
	HEAVY_HIT(sound("block.chain.hit", 0.5F, 1.0F)),
	// The wheeze of Сухота at a mob's third stack (quiet)
	DROUGHT_WHEEZE(sound("entity.wither_skeleton.ambient", 0.4F, 0.7F)),
	SMOKE_SWEEP(sound("entity.player.attack.sweep", 1.0F, 0.85F)),
	// The Берсерк (0.2.13): a short high roar at the press (volume 1: about 16 blocks)
	BERSERK_ROAR(sound("entity.ravager.roar", 1.0F, 1.4F)),
	// The Гон (0.2.12): the dull squelch of a След laid (volume 0.9: about 14 blocks) and the faint hiss of a turned arrow
	// (volume 0.5: about 8 blocks)
	CHASE_MARK(sound("block.mud.break", 0.9F, 0.8F)),
	CHASE_STEER(sound("block.fire.extinguish", 0.5F, 1.7F)),
	// The Обход (0.2.12): a low small bell at the press (volume 1.5: about 24 blocks, the card's reach)
	PATROL_CHIME(custom("patrol.start", 1.5F)),
	WICKET_CREAK(sound("block.creaking_heart.idle", 1.0F, 0.8F)),
	// The Подхват (0.2.8): the ground smash of a landing (the heavy one from ten blocks), louder with height through the
	// volume scale of playAt; the amethyst chime of a bounce, higher with height through the pitch scale
	CATCH_FALL_LAND(sound("item.mace.smash_ground", 1.0F, 1.0F)),
	CATCH_FALL_LAND_HEAVY(sound("item.mace.smash_ground_heavy", 1.0F, 1.0F)),
	CATCH_FALL_CHIME(sound("block.amethyst_block.chime", 1.0F, 1.0F)),
	// The Сердце жилы (0.2.10): the chime note of a pulled block, a semitone higher than the last through the pitch scale of
	// playAt (volume 1: about 16 blocks), and the soft copper chime of a paid drop, sent by playWithin to the players within 8
	// blocks (the server sends any sound of volume 1 or less to 16 blocks, so a low volume does not make a short range)
	VEIN_NOTE(sound("block.note_block.chime", 1.0F, 1.0F)),
	VEIN_DROP(sound("block.copper_bulb.turn_on", 0.5F, 1.2F)),
	// The Ров (0.2.10): the crumble of rooted dirt under each column, and the heavier one of the press (volume 1.5: 24 blocks)
	TRENCH_COLUMN(sound("block.rooted_dirt.break", 1.0F, 0.9F)),
	TRENCH_PRESS(sound("block.rooted_dirt.break", 1.5F, 0.7F));

	public record Sound(Identifier id, float volume, float pitch) {
	}

	private final List<Sound> sounds;

	Ambience(Sound... sounds) {
		this.sounds = List.of(sounds);
	}

	public static Sound sound(String path, float volume, float pitch) {
		return new Sound(Identifier.withDefaultNamespace(path), volume, pitch);
	}

	private static Sound custom(String path, float volume) {
		return new Sound(Veldar.id(path), volume, 1F);
	}

	public static void registerSounds() {
		for (Ambience ambience : values()) {
			for (Sound sound : ambience.sounds) {
				if (sound.id().getNamespace().equals(Veldar.MOD_ID)) {
					Registry.register(BuiltInRegistries.SOUND_EVENT, sound.id(), SoundEvent.createVariableRangeEvent(sound.id()));
				}
			}
		}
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
