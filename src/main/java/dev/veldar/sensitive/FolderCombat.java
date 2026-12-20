package dev.veldar.sensitive;

import java.util.EnumSet;

import org.jspecify.annotations.Nullable;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

final class FolderCombat extends Goal {
	static final int AWARENESS = 32;
	static final int CHARGE_TICKS = 26;
	static final int MELEE_TICKS = 18;
	private static final int AIM_LOCK = 19;
	private static final int SHOT_PAUSE = 44;
	private static final int COVER_MEMORY = 160;
	private static final double SHOT_RANGE = 20;
	private static final double HAND_REACH = 2.2;
	private static final int RETREAT_TICKS = 9;
	private final SensitiveMob mob;
	private @Nullable LivingEntity active;
	private @Nullable Vec3 aim;
	private @Nullable LivingEntity pendingTarget;
	private @Nullable Vec3 pulseOrigin;
	private boolean strongPulse;
	private long pulseUntil;
	private int hiddenTicks;
	private int charge;
	private int melee;
	private int retreat;
	private long nextShot;
	private long nextRetreat;
	private long nextPath;

	FolderCombat(SensitiveMob mob) {
		this.mob = mob;
		setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
	}

	static boolean validTarget(SensitiveMob mob, @Nullable LivingEntity target) {
		return target != null && target.isAlive() && target.level() == mob.level() && mob.canAttack(target)
			&& (!(target instanceof ServerPlayer player) || !player.hasDisconnected())
			&& mob.distanceToSqr(target) <= AWARENESS * AWARENESS;
	}

	void hear(ServerLevel level, ServerPlayer player, Vec3 origin, boolean strong) {
		double distance = mob.distanceToSqr(origin);
		if (distance > AWARENESS * AWARENESS || !validTarget(mob, player)) return;
		long now = level.getGameTime();
		if (pulseOrigin != null && now < pulseUntil) {
			if (strongPulse && !strong) return;
			if (strongPulse == strong && mob.distanceToSqr(pulseOrigin) <= distance) return;
		}
		pulseOrigin = origin;
		strongPulse = strong;
		pulseUntil = now + SensitiveMob.REACTION_DURATION;
		engage(player);
	}

	void engage(LivingEntity target) {
		if (charge > 0) pendingTarget = target;
		else {
			pendingTarget = null;
			mob.setTarget(target);
		}
	}

	@Override
	public boolean canUse() {
		return validTarget(mob, mob.getTarget()) || validTarget(mob, pendingTarget);
	}

	@Override
	public boolean requiresUpdateEveryTick() {
		return true;
	}

	@Override
	public void stop() {
		if (!validTarget(mob, mob.getTarget())) usePendingTarget();
		mob.getNavigation().stop();
		mob.folderPose(false, false, 0, 0);
		active = null;
		aim = null;
		pendingTarget = null;
		charge = melee = retreat = hiddenTicks = 0;
	}

	@Override
	public void tick() {
		if (!(mob.level() instanceof ServerLevel level)) return;
		if (!validTarget(mob, mob.getTarget()) || (charge == 0 && pendingTarget != null)) {
			usePendingTarget();
		}
		LivingEntity target = mob.getTarget();
		if (target == null || !validTarget(mob, target)) return;
		if (active != target) {
			active = target;
			aim = null;
			charge = melee = retreat = hiddenTicks = 0;
		}
		long now = level.getGameTime();
		Vec3 center = target.getBoundingBox().getCenter();
		boolean clear = clear(level, muzzle(), center);
		if (clear) hiddenTicks = 0;
		else if (++hiddenTicks >= COVER_MEMORY) {
			mob.setTarget(null);
			stop();
			return;
		}
		double distance = mob.distanceToSqr(target);
		boolean backing = false;
		if (melee > 0) {
			hold(center);
			if (melee == 8 && clear && distance <= HAND_REACH * HAND_REACH) mob.doHurtTarget(level, target);
			melee = melee == MELEE_TICKS ? 0 : melee + 1;
		} else if (clear && distance <= HAND_REACH * HAND_REACH) {
			charge = retreat = 0;
			aim = null;
			melee = 1;
			nextShot = now + MELEE_TICKS + 8;
			hold(center);
		} else if (charge > 0) {
			hold(aim == null ? center : aim);
			if (charge == AIM_LOCK) aim = center;
			if (charge % 6 == 1) {
				mob.playSound(SoundEvents.BEACON_AMBIENT, 1.6F, .7F + charge * .035F);
			}
			if (charge++ == CHARGE_TICKS) {
				Vec3 start = muzzle();
				if (aim != null) FolderBolt.launch(level, mob, start, aim.subtract(start).normalize());
				mob.playSound(SoundEvents.BREEZE_SHOOT, .8F, .85F);
				nextShot = now + SHOT_PAUSE;
				charge = 0;
				aim = null;
			}
		} else if (!clear || distance > SHOT_RANGE * SHOT_RANGE) {
			retreat = 0;
			mob.getLookControl().setLookAt(target, 30, 30);
			if (now >= nextPath) {
				nextPath = now + 12;
				mob.getNavigation().moveTo(target, 1.05);
			}
		} else {
			hold(center);
			Vec3 direction = center.subtract(mob.position());
			float yaw = (float)Math.toDegrees(Math.atan2(-direction.x, direction.z));
			if (Mth.degreesDifferenceAbs(yaw, mob.getYRot()) > 2) {
				mob.folderPose(true, false, 0, 0);
				return;
			}
			if (retreat == 0 && distance < 5 * 5 && now >= nextRetreat && mob.onGround()) {
				retreat = RETREAT_TICKS;
				nextRetreat = now + 100;
			}
			if (retreat > 0) {
				backing = stepBack(level, center);
				retreat = backing ? retreat - 1 : 0;
			}
			if (!backing && now >= nextShot) charge = 1;
		}
		mob.folderPose(true, backing, charge, melee);
	}

	private void usePendingTarget() {
		if (validTarget(mob, pendingTarget)) mob.setTarget(pendingTarget);
		else if (!validTarget(mob, mob.getTarget())) mob.setTarget(null);
		pendingTarget = null;
	}

	private void hold(Vec3 point) {
		mob.getNavigation().stop();
		mob.holdAndFace(point, 35);
		mob.getLookControl().setLookAt(point.x, point.y, point.z, 35, 30);
	}

	private Vec3 muzzle() {
		return mob.position().add(0, 1.5, 0);
	}

	private boolean clear(ServerLevel level, Vec3 from, Vec3 to) {
		return level.clipIncludingBorder(new ClipContext(from, to, ClipContext.Block.COLLIDER,
			ClipContext.Fluid.NONE, mob)).getType() == HitResult.Type.MISS;
	}

	private boolean stepBack(ServerLevel level, Vec3 target) {
		if (!mob.onGround() || mob.isInWater() || mob.isInLava()) return false;
		Vec3 step = mob.position().subtract(target).multiply(1, 0, 1).normalize().scale(.14);
		var landing = mob.getBoundingBox().move(step);
		if (!level.noCollision(mob, landing)) return false;
		double bottom = landing.minY;
		// Require support along the entire back edge, including the outer corners.
		for (double x : new double[] { landing.minX + .04, landing.maxX - .04 }) {
			for (double z : new double[] { landing.minZ + .04, landing.maxZ - .04 }) {
				if (clear(level, new Vec3(x, bottom + .03, z), new Vec3(x, bottom - .14, z))) return false;
			}
		}
		mob.move(MoverType.SELF, step);
		return true;
	}
}
