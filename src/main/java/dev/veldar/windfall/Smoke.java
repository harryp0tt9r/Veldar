package dev.veldar.windfall;

import java.util.Comparator;
import java.util.List;

import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal;
import net.minecraft.world.entity.ai.goal.RangedBowAttackGoal;
import net.minecraft.world.entity.ai.goal.WrappedGoal;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import dev.veldar.Veldar;
import dev.veldar.combat.CanAffect;
import dev.veldar.mixin.MeleeAttackGoalAccessor;
import dev.veldar.mixin.RangedBowAttackGoalAccessor;
import dev.veldar.power.Ambience;
import dev.veldar.power.EffectResult;
import dev.veldar.power.Notice;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerDef;
import dev.veldar.power.PowerEffects;
import dev.veldar.text.Cues.Cue;

/** Дымокур, the second stage of Бурелом. Delays an active attack goal without stopping it. */
public final class Smoke {
	public static final Identifier POWER = Veldar.id("smoke");
	private static final DustParticleOptions DUST = new DustParticleOptions(Berserk.RESIN, 1.35F);

	private Smoke() {
	}

	public static void init() {
		PowerEffects.register(POWER, Smoke::press);
	}

	private static EffectResult press(PowerContext ctx) {
		ServerPlayer player = ctx.player();
		PowerDef rules = ctx.power();
		double radius = Math.max(0, rules.param("radius", 4F));
		double halfAngle = Math.toRadians(Math.clamp(rules.param("cone_degrees", 110F), 0F, 360F) * 0.5);
		int limit = Math.max(0, Math.round(rules.param("max_targets", 3F)));
		int pause = Math.max(1, Math.round(rules.param("interrupt_ticks", 12F)));
		int ready = Math.min(pause - 1, Math.max(0, Math.round(rules.param("melee_ready_ticks", 4F))));
		if (radius == 0 || limit == 0) return EffectResult.refused(Notice.cue(Cue.REFUSE));

		Vec3 origin = player.position();
		Vec3 front = Vec3.directionFromRotation(0, player.getYRot());
		double cutoff = Math.cos(halfAngle);
		List<Mob> nearby = player.level().getEntitiesOfClass(Mob.class, new AABB(origin, origin).inflate(radius),
			mob -> mob.isAlive() && CanAffect.offensive(player, mob)
				&& inSector(mob.position().subtract(origin), front, radius, cutoff)
				&& unobstructed(player, player.getEyePosition(), mob.getEyePosition()));
		nearby.sort(Comparator.comparingDouble(mob -> mob.position().distanceToSqr(origin)));

		int interrupted = 0;
		for (Mob mob : nearby) {
			if (!interrupt(mob, pause, ready)) continue;
			Vec3 at = mob.getBoundingBox().getCenter();
			player.level().sendParticles(ParticleTypes.LARGE_SMOKE, at.x, at.y, at.z, 8, 0.22, 0.28, 0.22, 0.02);
			if (++interrupted == limit) break;
		}
		if (interrupted == 0) return EffectResult.refused(Notice.cue(Cue.REFUSE));

		player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
		drawSector(player, radius, halfAngle);
		Ambience.SMOKE_SWEEP.playAt(player.level(), origin);
		return EffectResult.success();
	}

	private static boolean inSector(Vec3 offset, Vec3 front, double radius, double cutoff) {
		double horizontal = offset.horizontalDistance();
		return offset.lengthSqr() <= radius * radius && (horizontal < 1E-6 || front.dot(offset) >= cutoff * horizontal);
	}

	private static boolean interrupt(Mob mob, int pause, int ready) {
		LivingEntity target = mob.getTarget();
		if (target == null || !target.isAlive()) return false;
		for (WrappedGoal wrapped : mob.getGoalSelector().getAvailableGoals()) {
			if (!wrapped.isRunning()) continue;
			Goal goal = wrapped.getGoal();
			if (goal instanceof MeleeAttackGoal && goal instanceof MeleeAttackGoalAccessor melee
					&& melee.veldar$attackCooldown() <= ready && mob.isWithinMeleeAttackRange(target)
					&& mob.hasLineOfSight(target)) {
				melee.veldar$attackCooldown(pause);
				return true;
			}
			if (goal instanceof RangedBowAttackGoal<?> && goal instanceof RangedBowAttackGoalAccessor bow
					&& mob.isUsingItem() && mob.getUseItem().is(Items.BOW)) {
				mob.stopUsingItem();
				bow.veldar$attackTime(pause);
				return true;
			}
		}
		return false;
	}

	private static boolean unobstructed(ServerPlayer player, Vec3 from, Vec3 to) {
		return player.level().clipIncludingBorder(new ClipContext(from, to, ClipContext.Block.COLLIDER,
			ClipContext.Fluid.NONE, player)).getType() == HitResult.Type.MISS;
	}

	private static void drawSector(ServerPlayer player, double radius, double halfAngle) {
		ServerLevel level = player.level();
		Vec3 start = player.position().add(0, 0.9, 0);
		for (int ray = -6; ray <= 6; ray++) {
			float yaw = player.getYRot() + (float) Math.toDegrees(halfAngle * ray / 6);
			Vec3 direction = Vec3.directionFromRotation(0, yaw);
			for (int step = 1; step <= 3; step++) {
				Vec3 at = start.add(direction.scale(radius * step / 3));
				if (!unobstructed(player, start, at)) break;
				level.sendParticles(DUST, at.x, at.y, at.z, 2, 0.13, 0.22, 0.13, 0);
				level.sendParticles(ParticleTypes.SMOKE, at.x, at.y + 0.18, at.z, 2, 0.12, 0.16, 0.12, 0.008);
			}
		}
	}
}
