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
	private static final int CHARGE_TICKS = 200;
	private static final SoundEvent HISS = SoundEvents.CAT_SOUNDS.get(SoundSet.CLASSIC).adultSounds().hissSound().value();
	private static final DustParticleOptions BODY = new DustParticleOptions(Chase.SWAMP, 0.9F);
	private static final DustParticleOptions HEAD = new DustParticleOptions(0xBFFF5D, 1.25F);
	private static final DustParticleOptions FANG = new DustParticleOptions(0xFFF6D6, 0.53F);
	private static final DustParticleOptions COIL = new DustParticleOptions(0x9DE655, 1.05F);

	private AdderEffects() {
	}

	public static void held(ServerPlayer player, int ticksRemaining) {
		if (ticksRemaining > 0) SignService.set(player, SignIds.ADDER, CHARGE_TICKS, ticksRemaining, Sign.NO_NUMBER);
		else SignService.remove(player, SignIds.ADDER);
	}

	public static void movement(ServerLevel level, Vec3 position, Vec3 direction, int age) {
		Vec3 forward = direction.horizontal().normalize();
		Vec3 side = new Vec3(-forward.z, 0, forward.x);
		Vec3 head = position.add(0, 0.27, 0);
		if (forward.lengthSqr() > 0) {
			for (int point = 1; point <= 13; point++) {
				double back = point * 0.11;
				double sway = (Math.sin(back * 7 - age * 0.65) - Math.sin(-age * 0.65)) * 0.19;
				Vec3 at = head.subtract(forward.scale(back)).add(side.scale(sway)).add(0, -back * 0.07, 0);
				dot(level, BODY, at);
			}
			for (int fang = -1; fang <= 1; fang += 2) {
				Vec3 edge = head.add(side.scale(fang * 0.14));
				dot(level, HEAD, edge);
				dot(level, FANG, edge.add(forward.scale(0.13)).add(0, -0.02, 0));
				dot(level, FANG, edge.add(forward.scale(0.19)).add(0, -0.075, 0));
			}
		}
		dot(level, HEAD, head);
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

	private static void dot(ServerLevel level, DustParticleOptions dust, Vec3 at) {
		level.sendParticles(dust, at.x, at.y, at.z, 1, 0, 0, 0, 0);
	}
}
