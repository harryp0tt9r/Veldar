package dev.veldar.starfall;

import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;

import dev.veldar.Veldar;
import dev.veldar.power.EffectResult;
import dev.veldar.power.Notice;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerEffect;
import dev.veldar.power.PowerEffects;
import dev.veldar.text.Cues.Cue;

/** Скок, the stage-two Z power of the Звездопад boots. */
public final class Leap implements PowerEffect {
	public static final Identifier POWER = Veldar.id("leap");

	private Leap() {
	}

	public static void init() {
		PowerEffects.register(POWER, new Leap());
	}

	@Override
	public EffectResult precheck(PowerContext ctx) {
		ServerPlayer player = ctx.player();
		return player.isInWater() || player.isPassenger() ? EffectResult.refused(Notice.cue(Cue.REFUSE)) : EffectResult.PROCEED;
	}

	@Override
	public boolean showsPressSign() {
		return true;
	}

	@Override
	public EffectResult apply(PowerContext ctx) {
		ServerPlayer player = ctx.player();
		Vec3 forward = Vec3.directionFromRotation(0.0F, player.getYRot());
		// The first client movement tick still uses ground friction during a standing takeoff.
		double speed = player.onGround() ? ctx.power().param("ground_forward_speed", 2.345F) : ctx.power().param("forward_speed", 1.5F);
		double lift = ctx.power().param("up_speed", 1.0F);
		CatchFall.launchLeap(player, new Vec3(forward.x * speed, lift, forward.z * speed));
		takeoffCue(player.level(), player.position(), forward);
		return EffectResult.success();
	}

	private static void takeoffCue(ServerLevel level, Vec3 origin, Vec3 forward) {
		DustParticleOptions dust = new DustParticleOptions(CatchFall.GOLD, 1.1F);
		for (int i = 0; i < 9; i++) {
			double t = i / 8.0;
			double distance = 3.0 * t - 0.5;
			double height = 0.2 + t * (2.1 - t);
			level.sendParticles(dust, origin.x + forward.x * distance, origin.y + height, origin.z + forward.z * distance,
				3, 0.10, 0.06, 0.10, 0.0);
		}
		level.playSound(null, origin.x, origin.y, origin.z, SoundEvents.BREEZE_JUMP, SoundSource.PLAYERS, 0.9F, 1.15F);
	}
}
