package dev.veldar.chase;

import dev.veldar.sign.Sign;
import dev.veldar.sign.SignIds;
import dev.veldar.sign.SignService;

import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.TrailParticleOption;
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
	private static final DustParticleOptions DUST = new DustParticleOptions(Chase.SWAMP, 0.55F);
	private static final int BODY = 0x7ACE50;
	private static final int HEAD = 0xC8FF69;
	private static final int FANG = 0xFFF6D6;
	private static final DustParticleOptions COIL = new DustParticleOptions(0x9DE655, 1.05F);

	private AdderEffects() {
	}

	public static void held(ServerPlayer player, int ticks) {
		if (ticks > 0) SignService.set(player, SignIds.ADDER, ticks, ticks, Sign.NO_NUMBER);
		else SignService.remove(player, SignIds.ADDER);
	}

	public static void movement(ServerLevel level, Vec3 position, Vec3 direction, int age) {
		Vec3 forward = direction.horizontal().normalize();
		Vec3 side = new Vec3(-forward.z, 0, forward.x);
		Vec3 head = position.add(0, 0.28, 0);
		if (forward.lengthSqr() > 0) {
			double phase = age * 0.65;
			for (int point = 1; point <= 15; point++) {
				double back = point * 0.10;
				double sway = (Math.sin(back * 6 - phase) - Math.sin(-phase)) * 0.23;
				Vec3 at = head.subtract(forward.scale(back)).add(side.scale(sway)).add(0, -back * 0.10, 0);
				spark(level, BODY, at, forward);
				if (point % 3 == 0) dot(level, DUST, at);
			}
			for (int fang = -1; fang <= 1; fang += 2) {
				Vec3 edge = head.add(side.scale(fang * 0.095));
				spark(level, HEAD, edge, forward);
				spark(level, HEAD, edge.add(forward.scale(0.10)), forward);
				spark(level, FANG, edge.add(forward.scale(0.18)).add(0, -0.035, 0), forward);
				spark(level, FANG, edge.add(forward.scale(0.23)).add(0, -0.085, 0), forward);
			}
		}
		spark(level, HEAD, head.add(forward.scale(0.10)), forward);
		if (age % 8 == 0) {
			level.playSound(null, head.x, head.y, head.z, HISS, SoundSource.PLAYERS, 0.45F, 0.7F);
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

	// Short-lived luminous points keep the moving shape distinct from the dust settling behind it.
	private static void spark(ServerLevel level, int color, Vec3 at, Vec3 forward) {
		var spark = new TrailParticleOption(at.add(forward.scale(0.18)), color, 2);
		level.sendParticles(spark, at.x, at.y, at.z, 1, 0, 0, 0, 0);
	}

	private static void dot(ServerLevel level, DustParticleOptions dust, Vec3 at) {
		level.sendParticles(dust, at.x, at.y, at.z, 1, 0, 0, 0, 0);
	}
}
