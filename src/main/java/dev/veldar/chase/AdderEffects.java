package dev.veldar.chase;

import dev.veldar.sign.Sign;
import dev.veldar.sign.SignIds;
import dev.veldar.sign.SignService;

import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.feline.CatSoundVariants.SoundSet;
import net.minecraft.world.phys.Vec3;

/** Dust, sound and the waiting sign for the next shot of the Snake Tongue. */
public final class AdderEffects {
	private static final SoundEvent HISS = SoundEvents.CAT_SOUNDS.get(SoundSet.CLASSIC).adultSounds().hissSound().value();
	private static final DustParticleOptions COIL = new DustParticleOptions(0x9DE655, 1.05F);

	private AdderEffects() {
	}

	public static void held(ServerPlayer player, int ticks) {
		if (ticks > 0) SignService.set(player, SignIds.ADDER, ticks, ticks, Sign.NO_NUMBER);
		else SignService.remove(player, SignIds.ADDER);
	}

	static void hiss(ServerLevel level, Vec3 position, int age) {
		if (age % 8 == 0) {
			level.playSound(null, position.x, position.y + 0.28, position.z, HISS, SoundSource.PLAYERS, 0.45F, 0.7F);
		}
	}

	public static void bite(ServerLevel level, LivingEntity target) {
		Vec3 feet = target.position();
		double radius = target.getBbWidth() * 0.5 + 0.28;
		double height = target.getBbHeight();
		for (int point = 0; point < 18; point++) {
			double angle = point * Math.TAU / 18;
			double x = Math.cos(angle) * radius;
			double z = Math.sin(angle) * radius;
			dot(level, COIL, feet.add(x, height * 0.25, z));
			dot(level, COIL, feet.add(x * 0.85, height * 0.57, z * 0.85));
		}
		level.playSound(null, feet.x, feet.y + height * 0.5, feet.z,
			SoundEvents.BAMBOO_WOOD_BUTTON_CLICK_ON, SoundSource.PLAYERS, 0.85F, 1.05F);
	}

	private static void dot(ServerLevel level, DustParticleOptions dust, Vec3 at) {
		level.sendParticles(dust, at.x, at.y, at.z, 1, 0, 0, 0, 0);
	}
}
