package dev.veldar.sensitive;

import java.util.EnumSet;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import dev.veldar.sensitive.SensitiveMob.LostPhase;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.util.DefaultRandomPos;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec3;

final class LostBehavior extends Goal {
	private final SensitiveMob mob;
	private long nextGuide;
	private long phaseUntil;
	private long retryFlee;
	private long callUntil;
	private LostHomes.@Nullable Entrance entrance;
	private @Nullable BlockPos guideStart;
	private @Nullable Vec3 stimulus;
	private @Nullable UUID attacker;

	LostBehavior(SensitiveMob mob) {
		this.mob = mob;
		nextGuide = now() + 40 + mob.getRandom().nextInt(40);
		// A nearby entrance can require a detour past the search radius.
		mob.getNavigation().setRequiredPathLength(LostHomes.RANGE + 8);
		setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK, Flag.JUMP));
	}

	boolean hear(Vec3 origin, boolean strong) {
		LostPhase phase = mob.lostPhase();
		if (phase == LostPhase.CALL || phase == LostPhase.STARTLED || phase == LostPhase.FLEE) return false;
		stimulus = origin;
		attacker = null;
		enter(strong ? LostPhase.STARTLED : LostPhase.CURIOUS, strong ? 10 : 45);
		return true;
	}

	void hurt(ServerLevel level, ServerPlayer player) {
		if (!LostDefenders.eligible(player)) return;
		boolean rearming = callUntil > now();
		callUntil = now() + LostDefenders.LIFETIME;
		if (rearming && (mob.lostPhase() == LostPhase.CALL || mob.lostPhase() == LostPhase.FLEE)) return;
		stimulus = player.position();
		attacker = player.getUUID();
		if (rearming) {
			enter(LostPhase.FLEE, 100);
			retryFlee = now();
			return;
		}
		LostDefenders.call(level, mob, player);
		enter(LostPhase.CALL, 12);
		mob.playSound(SoundEvents.VILLAGER_NO, 0.85F, 0.75F);
	}

	void save(ValueOutput output) {
		output.putLong("VeldarLostCallUntil", callUntil);
	}

	void load(ValueInput input) {
		callUntil = input.getLongOr("VeldarLostCallUntil", 0);
	}

	@Override
	public boolean canUse() {
		if (mob.lostPhase() != LostPhase.WANDER) return true;
		if (!(mob.level() instanceof ServerLevel level) || now() < nextGuide) return false;
		nextGuide = now() + 200 + mob.getRandom().nextInt(100);
		entrance = LostHomes.find(level, mob);
		return entrance != null;
	}

	@Override
	public boolean canContinueToUse() {
		return mob.lostPhase() != LostPhase.WANDER;
	}

	@Override
	public boolean requiresUpdateEveryTick() {
		return true;
	}

	@Override
	public void start() {
		if (mob.lostPhase() == LostPhase.WANDER && entrance != null) {
			guideStart = mob.blockPosition();
			enter(LostPhase.GUIDE, 240);
			if (!mob.getNavigation().moveTo(entrance.path(), 0.9)) finish();
		}
	}

	@Override
	public void tick() {
		if (!(mob.level() instanceof ServerLevel level)) return;
		switch (mob.lostPhase()) {
			case GUIDE -> guide(level);
			case DOOR -> {
				if (entrance == null) finish();
				else if (now() >= phaseUntil) leaveDoor(level);
				else mob.holdAndFace(Vec3.atCenterOf(entrance.threshold()), 30);
			}
			case CURIOUS, STARTLED, CALL -> {
				if (stimulus == null) {
					finish();
				} else if (now() < phaseUntil) {
					mob.holdAndFace(stimulus, 24);
				} else if (mob.lostPhase() == LostPhase.CURIOUS) {
					finish();
				} else {
					enter(LostPhase.FLEE, 100);
					retryFlee = now();
					flee(level);
				}
			}
			case FLEE -> flee(level);
			case WANDER -> {}
		}
	}

	@Override
	public void stop() {
		// Swimming may temporarily preempt fear. An interrupted guide must find a fresh route.
		if (mob.lostPhase() != LostPhase.WANDER) mob.getNavigation().stop();
		if (mob.lostPhase() == LostPhase.GUIDE || mob.lostPhase() == LostPhase.DOOR) finish();
	}

	private void guide(ServerLevel level) {
		if (entrance == null || now() >= phaseUntil || !entrance.valid(level, mob)) {
			finish();
			return;
		}
		if (mob.distanceToSqr(Vec3.atBottomCenterOf(entrance.feet())) <= 0.75 * 0.75) {
			enter(LostPhase.DOOR, 30);
		} else if (mob.getNavigation().isDone()) {
			finish();
		}
	}

	private void flee(ServerLevel level) {
		if (stimulus == null || now() >= phaseUntil) {
			finish();
			return;
		}
		if (now() < retryFlee || !mob.getNavigation().isDone()) return;
		retryFlee = now() + 8;
		Vec3 threat = attacker != null && level.getEntity(attacker) instanceof ServerPlayer player
			? player.position() : stimulus;
		moveAway(level, threat, 1.45);
	}

	private void leaveDoor(ServerLevel level) {
		if (entrance == null) return;
		Vec3 door = Vec3.atCenterOf(entrance.threshold());
		BlockPos fallback = guideStart;
		finish();
		nextGuide = now() + 600 + mob.getRandom().nextInt(200);
		Vec3 destination = DefaultRandomPos.getPosAway(mob, 9, 4, door);
		if (destination != null && leaveBy(level, BlockPos.containing(destination))) return;
		if (fallback != null) leaveBy(level, fallback);
	}

	private boolean leaveBy(ServerLevel level, BlockPos destination) {
		if (!LostHomes.loaded(level, destination) || mob.blockPosition().equals(destination)) return false;
		var path = mob.getNavigation().createPath(destination, 0);
		return path != null && path.canReach() && LostHomes.loadedPath(level, path)
			&& mob.getNavigation().moveTo(path, 0.9);
	}

	private void moveAway(ServerLevel level, Vec3 threat, double speed) {
		Vec3 destination = DefaultRandomPos.getPosAway(mob, 9, 4, threat);
		if (destination != null && LostHomes.loaded(level, BlockPos.containing(destination))) {
			mob.getNavigation().moveTo(destination.x, destination.y, destination.z, speed);
		}
	}

	private void enter(LostPhase phase, int duration) {
		mob.getNavigation().stop();
		mob.lostPhase(phase);
		phaseUntil = now() + duration;
	}

	private void finish() {
		enter(LostPhase.WANDER, 0);
		entrance = null;
		guideStart = null;
		stimulus = null;
		attacker = null;
	}

	private long now() {
		return mob.level().getGameTime();
	}
}
