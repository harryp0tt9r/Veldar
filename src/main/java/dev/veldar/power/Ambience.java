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

/**
 * The sounds of the powers (Skript REG:160-188 and TLS:158), by vanilla sound id: play to one player, or playAt for
 * everyone near a point. 0.1 uses MEMORY, HEARTH_BIND and the four toggle sounds; the rest wait for the 0.2 effects.
 */
public enum Ambience {
	// Skript galmir_on / galmir_off
	NIGHT_SIGHT_ON(sound("block.beacon.activate", 0.7F, 1.2F), sound("block.amethyst_block.chime", 0.56F, 1.4F)),
	NIGHT_SIGHT_OFF(sound("block.beacon.deactivate", 0.7F, 0.9F)),
	// Skript stridar_on / stridar_off
	STORM_STRIDE_ON(sound("block.beacon.power_select", 0.7F, 1.35F)),
	STORM_STRIDE_OFF(sound("block.note_block.hat", 0.7F, 0.8F)),
	// Skript fjalm
	SWIFT_STEP(sound("entity.enderman.teleport", 0.7F, 1.35F)),
	// Skript dyrnir
	FRENZY(sound("block.beacon.power_select", 0.7F, 1.2F)),
	// Skript hrodvar
	FELL(sound("block.wood.break", 0.7F, 0.8F), sound("entity.zombie.break_wooden_door", 0.49F, 0.85F)),
	// Skript skarvel, and the impact everyone near hears (TLS:158)
	RUMBLE(sound("entity.generic.explode", 0.49F, 1.4F), sound("block.gravel.break", 0.7F, 0.85F)),
	RUMBLE_IMPACT(sound("entity.warden.attack_impact", 1.0F, 0.6F)),
	// Skript eirvar
	VOLLEY(sound("item.crossbow.loading_end", 0.7F, 1.25F)),
	// Skript valgrim (Суховей)
	THIRD_STRIKE(sound("entity.wither.shoot", 0.63F, 1.25F)),
	// Skript tvedir / tvedir_bind
	HEARTH_PATH(sound("block.respawn_anchor.set_spawn", 0.7F, 1.1F), sound("entity.enderman.teleport", 0.7F, 1.15F)),
	HEARTH_BIND(sound("block.respawn_anchor.set_spawn", 0.7F, 1.0F)),
	// A memory tier rose (REG:248)
	MEMORY(sound("block.amethyst_block.resonate", 0.8F, 0.9F));

	public record Sound(Identifier id, float volume, float pitch) {
	}

	private final List<Sound> sounds;

	Ambience(Sound... sounds) {
		this.sounds = List.of(sounds);
	}

	private static Sound sound(String path, float volume, float pitch) {
		return new Sound(Identifier.withDefaultNamespace(path), volume, pitch);
	}

	public List<Sound> sounds() {
		return sounds;
	}

	// Heard by this player only, at the player's position
	public void play(ServerPlayer player) {
		for (Sound sound : sounds) {
			resolve(sound.id()).ifPresent(holder -> player.connection.send(new ClientboundSoundPacket(holder, SoundSource.PLAYERS,
				player.getX(), player.getY(), player.getZ(), sound.volume(), sound.pitch(), player.getRandom().nextLong())));
		}
	}

	// Heard by everyone near the point
	public void playAt(ServerLevel level, Vec3 at) {
		for (Sound sound : sounds) {
			resolve(sound.id()).ifPresent(holder -> level.playSound(null, at.x, at.y, at.z, holder, SoundSource.PLAYERS, sound.volume(),
				sound.pitch()));
		}
	}

	public static Optional<Holder<SoundEvent>> resolve(Identifier id) {
		Optional<Holder<SoundEvent>> holder = BuiltInRegistries.SOUND_EVENT.get(id).map(h -> h);
		if (holder.isEmpty()) Veldar.LOGGER.warn("[Veldar] нет звука {}", id);
		return holder;
	}
}
