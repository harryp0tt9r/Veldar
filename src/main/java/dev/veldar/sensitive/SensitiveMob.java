package dev.veldar.sensitive;

import java.util.EnumSet;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import dev.veldar.fx.VeldarSound;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.SpawnGroupData;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal;
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal;
import net.minecraft.world.entity.ai.goal.WaterAvoidingRandomStrollGoal;
import net.minecraft.world.entity.ai.goal.target.HurtByTargetGoal;
import net.minecraft.world.entity.ai.util.DefaultRandomPos;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

public class SensitiveMob extends PathfinderMob {
	private static final EntityDataAccessor<Boolean> TRADER = SynchedEntityData.defineId(SensitiveMob.class, EntityDataSerializers.BOOLEAN);
	private static final EntityDataAccessor<Integer> REACTION = SynchedEntityData.defineId(SensitiveMob.class, EntityDataSerializers.INT);
	private static final EntityDataAccessor<Integer> KNOCK = SynchedEntityData.defineId(SensitiveMob.class, EntityDataSerializers.INT);
	static final int KNOCK_DURATION = 14;
	static final int REACTION_DURATION = 40;
	static final int CRAWLER_LAUNCH_TICK = 16;
	static final int WAVE_TICK = 20;
	private static final int INVESTIGATION_DURATION = 60;
	private static final double WAVE_RANGE_SQUARED = 36;
	private static final double KNOCK_REACH_SQUARED = 0.8 * 0.8;
	private final SensitiveKind kind;
	private @Nullable Vec3 pulseOrigin;
	private @Nullable UUID pulseCaster;
	private boolean strongPulse;
	private long pulseUntil;
	private long pulseRevision;
	private boolean crawlerInFlight;

	SensitiveMob(EntityType<? extends SensitiveMob> type, Level level, SensitiveKind kind) {
		super(type, level);
		this.kind = kind;
		// Mob's constructor calls registerGoals before the kind is assigned.
		if (kind == SensitiveKind.FACELESS) goalSelector.addGoal(4, new KnockOnDoor());
		if (kind.hostile()) {
			goalSelector.addGoal(2, new MeleeAttackGoal(this, 1.1, false));
			targetSelector.addGoal(1, new HurtByTargetGoal(this));
		}
	}

	static final class Hostile extends SensitiveMob implements Enemy {
		Hostile(EntityType<? extends SensitiveMob> type, Level level, SensitiveKind kind) {
			super(type, level, kind);
		}
	}

	public SensitiveKind kind() {
		return kind;
	}

	public boolean trader() {
		return entityData.get(TRADER);
	}

	public void setTrader(boolean trader) {
		entityData.set(TRADER, trader && kind == SensitiveKind.FACELESS);
	}

	public int reactionTicks() {
		return entityData.get(REACTION);
	}

	/** Elapsed attack phase, shared by the shell animation and the leap. Zero is idle. */
	public int crawlerAttackTicks() {
		int remaining = reactionTicks();
		return kind == SensitiveKind.CRAWLER && remaining > 0 ? REACTION_DURATION + 1 - remaining : 0;
	}

	public int knockTicks() {
		return entityData.get(KNOCK);
	}

	@Override
	protected void defineSynchedData(SynchedEntityData.Builder builder) {
		super.defineSynchedData(builder);
		builder.define(TRADER, false);
		builder.define(REACTION, 0);
		builder.define(KNOCK, 0);
	}

	@Override
	public @Nullable SpawnGroupData finalizeSpawn(ServerLevelAccessor level, DifficultyInstance difficulty, EntitySpawnReason reason,
			@Nullable SpawnGroupData data) {
		if (kind == SensitiveKind.FACELESS) setTrader(random.nextBoolean());
		return super.finalizeSpawn(level, difficulty, reason, data);
	}

	@Override
	protected void registerGoals() {
		goalSelector.addGoal(0, new FloatGoal(this));
		goalSelector.addGoal(1, new PulseReaction());
		goalSelector.addGoal(5, new WaterAvoidingRandomStrollGoal(this, 0.8));
		goalSelector.addGoal(6, new LookAtPlayerGoal(this, ServerPlayer.class, 7));
		goalSelector.addGoal(7, new RandomLookAroundGoal(this));
	}

	void hear(Vec3 origin, UUID caster, boolean strong) {
		boolean reacting = reactionTicks() > 0 && pulseOrigin != null;
		if (reacting && crawlerAttackTicks() >= CRAWLER_LAUNCH_TICK) return;
		if (reacting && !strong && strongPulse) return;
		// Preserve a windup if a second caster sends a pulse of the same strength from farther away.
		if (reacting && strong == strongPulse && distanceToSqr(pulseOrigin) <= distanceToSqr(origin)) return;
		pulseOrigin = origin;
		pulseCaster = caster;
		strongPulse = strong;
		pulseUntil = level().getGameTime() + REACTION_DURATION;
		pulseRevision++;
		entityData.set(REACTION, REACTION_DURATION);
		if (kind == SensitiveKind.CRAWLER) playSound(VeldarSound.CRAWLER_OPEN.event(), 0.85F, 1);
	}

	@Override
	public void tick() {
		Vec3 before = kind == SensitiveKind.CRAWLER ? position() : null;
		super.tick();
		if (!(level() instanceof ServerLevel level)) return;
		int ticks = remainingReaction(level);
		entityData.set(REACTION, ticks);
		if (!isAlive() || ticks == 0) crawlerInFlight = false;
		if (crawlerInFlight && before != null) checkCrawlerContact(level, before);
		if (ticks == 0 && (kind != SensitiveKind.FACELESS || !withinInvestigationWindow())) {
			pulseOrigin = null;
			pulseCaster = null;
		}
	}

	private void checkCrawlerContact(ServerLevel level, Vec3 before) {
		ServerPlayer caster = attackableCaster(level);
		if (caster != null && position().subtract(before).horizontalDistanceSqr() > 1.0E-6
				&& getBoundingBox().intersects(caster.getBoundingBox())) {
			doHurtTarget(level, caster);
			crawlerInFlight = false;
		}
		if (onGround() || horizontalCollision) crawlerInFlight = false;
	}

	private int remainingReaction(Level level) {
		return pulseOrigin == null ? 0 : (int) Math.clamp(pulseUntil - level.getGameTime(), 0L, REACTION_DURATION);
	}

	private boolean withinInvestigationWindow() {
		return level().getGameTime() - pulseUntil < INVESTIGATION_DURATION;
	}

	@Override
	protected void addAdditionalSaveData(ValueOutput output) {
		super.addAdditionalSaveData(output);
		output.putBoolean("VeldarTrader", trader());
		if (remainingReaction(level()) > 0 && pulseOrigin != null && pulseCaster != null) {
			output.store("VeldarPulseOrigin", Vec3.CODEC, pulseOrigin);
			output.store("VeldarPulseCaster", UUIDUtil.CODEC, pulseCaster);
			output.putBoolean("VeldarPulseStrong", strongPulse);
			output.putLong("VeldarPulseUntil", pulseUntil);
		}
	}

	@Override
	protected void readAdditionalSaveData(ValueInput input) {
		super.readAdditionalSaveData(input);
		setTrader(input.getBooleanOr("VeldarTrader", false));
		pulseOrigin = input.read("VeldarPulseOrigin", Vec3.CODEC).orElse(null);
		pulseCaster = input.read("VeldarPulseCaster", UUIDUtil.CODEC).orElse(null);
		strongPulse = input.getBooleanOr("VeldarPulseStrong", false);
		pulseUntil = input.getLongOr("VeldarPulseUntil", 0);
		entityData.set(REACTION, remainingReaction(level()));
	}

	private @Nullable ServerPlayer attackableCaster(ServerLevel level) {
		if (pulseCaster != null && level.getEntity(pulseCaster) instanceof ServerPlayer player
				&& player.isAlive() && !player.isCreative() && !player.isSpectator()
				&& canAttack(player) && getSensing().hasLineOfSight(player)) return player;
		return null;
	}

	private final class PulseReaction extends Goal {
		private long navigatedPulse;
		private boolean investigationStarted;
		private boolean investigationFinished;

		PulseReaction() {
			setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK, Flag.JUMP));
		}

		@Override
		public boolean canUse() {
			return remainingReaction(level()) > 0;
		}

		@Override
		public boolean canContinueToUse() {
			return canUse() || canInvestigate();
		}

		private boolean canInvestigate() {
			return kind == SensitiveKind.FACELESS && pulseOrigin != null && navigatedPulse == pulseRevision
				&& getTarget() == null && withinInvestigationWindow() && !investigationFinished;
		}

		@Override
		public boolean requiresUpdateEveryTick() {
			return true;
		}

		@Override
		public void start() {
			getNavigation().stop();
			navigatedPulse = Long.MIN_VALUE;
		}

		@Override
		public void stop() {
			getNavigation().stop();
		}

		@Override
		public void tick() {
			if (pulseOrigin == null || !(level() instanceof ServerLevel level)) return;
			int ticks = remainingReaction(level);
			if (ticks == 0) {
				if (canInvestigate()) investigatePulse(level, pulseOrigin);
				return;
			}
			if (kind != SensitiveKind.LOST || !strongPulse) {
				getLookControl().setLookAt(pulseOrigin.x, pulseOrigin.y + 0.8, pulseOrigin.z, 30, 30);
			}
			switch (kind) {
				case FACELESS -> {
					if (navigatedPulse != pulseRevision) {
						navigatedPulse = pulseRevision;
						investigationStarted = false;
						investigationFinished = false;
						getNavigation().stop();
						ServerPlayer caster = attackableCaster(level);
						if (caster != null) setTarget(caster);
					}
					holdAndFace(pulseOrigin, 25);
				}
				case WATCHMAN -> {
					if (navigatedPulse != pulseRevision) {
						navigatedPulse = pulseRevision;
						setTarget(attackableCaster(level));
						getNavigation().moveTo(pulseOrigin.x, pulseOrigin.y, pulseOrigin.z, 1.05);
					}
				}
				case CRAWLER -> {
					int elapsed = REACTION_DURATION + 1 - ticks;
					if (elapsed <= CRAWLER_LAUNCH_TICK) holdAndFace(pulseOrigin, 25);
					if (elapsed == CRAWLER_LAUNCH_TICK && onGround()) {
						ServerPlayer caster = attackableCaster(level);
						if (caster != null) setTarget(caster);
						Vec3 direction = pulseOrigin.subtract(position()).multiply(1, 0, 1).normalize();
						setDeltaMovement(direction.scale(0.65).add(0, 0.42, 0));
						crawlerInFlight = true;
					}
				}
				case FOLDER -> {
					if (ticks == WAVE_TICK) {
						ServerPlayer target = attackableCaster(level);
						if (target != null) {
							setTarget(target);
							if (distanceToSqr(target) <= WAVE_RANGE_SQUARED && doHurtTarget(level, target)) {
								target.knockback(0.55, getX() - target.getX(), getZ() - target.getZ(), damageSources().mobAttack(SensitiveMob.this), 0);
							}
						}
					}
				}
				case LOST -> {
					if (navigatedPulse == pulseRevision) return;
					navigatedPulse = pulseRevision;
					Vec3 destination = strongPulse
						? DefaultRandomPos.getPosAway(SensitiveMob.this, 8, 4, pulseOrigin)
						: DefaultRandomPos.getPosTowards(SensitiveMob.this, 5, 3, pulseOrigin, Math.PI / 4);
					if (destination != null) {
						getNavigation().moveTo(destination.x, destination.y, destination.z, strongPulse ? 1.25 : 0.8);
					}
				}
			}
		}
		private void investigatePulse(ServerLevel level, Vec3 origin) {
			ServerPlayer caster = attackableCaster(level);
			if (caster != null) {
				setTarget(caster);
				getNavigation().stop();
				investigationFinished = true;
			} else if (!investigationStarted) {
				investigationStarted = true;
				var path = getNavigation().createPath(BlockPos.containing(origin), 0);
				investigationFinished = path == null || !path.canReach() || !getNavigation().moveTo(path, 1.05);
			} else {
				investigationFinished = getNavigation().isDone();
			}
		}
	}

	private void holdAndFace(Vec3 point, float turnDegrees) {
		setSpeed(0);
		setDeltaMovement(0, getDeltaMovement().y, 0);
		Vec3 direction = point.subtract(position());
		if (direction.horizontalDistanceSqr() > 1.0E-4) {
			float facing = (float) Math.toDegrees(Math.atan2(-direction.x, direction.z));
			setYRot(Mth.approachDegrees(getYRot(), facing, turnDegrees));
			setYBodyRot(getYRot());
		}
	}

	private record KnockDoor(BlockPos pos, Vec3 point) {}

	private @Nullable KnockDoor reachableDoor(ServerLevel level) {
		BlockPos heart = blockPosition().above();
		KnockDoor nearest = null;
		double reach = KNOCK_REACH_SQUARED;
		for (BlockPos pos : BlockPos.betweenClosed(heart.offset(-1, 0, -1), heart.offset(1, 0, 1))) {
			if (!closedWoodenDoor(level, pos)) continue;
			Vec3 point = Vec3.atLowerCornerOf(pos).add(level.getBlockState(pos).getCollisionShape(level, pos).bounds().getCenter());
			double distance = point.subtract(position()).horizontalDistanceSqr();
			if (distance > reach) continue;
			var hit = level.clip(new ClipContext(getEyePosition(), point, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this));
			if (hit.getType() != HitResult.Type.BLOCK || !hit.getBlockPos().equals(pos)) continue;
			nearest = new KnockDoor(pos.immutable(), point);
			reach = distance;
		}
		return nearest;
	}

	private static boolean closedWoodenDoor(ServerLevel level, BlockPos pos) {
		if (!level.hasChunkAt(pos)) return false;
		var state = level.getBlockState(pos);
		return state.is(BlockTags.WOODEN_DOORS) && state.getBlock() instanceof DoorBlock && !state.getValue(DoorBlock.OPEN);
	}

	private final class KnockOnDoor extends Goal {
		private long nextCheck = level().getGameTime() + 40 + random.nextInt(80);
		private @Nullable KnockDoor door;

		KnockOnDoor() {
			setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
		}

		@Override
		public boolean canUse() {
			if (!(level() instanceof ServerLevel level) || getTarget() != null || !onGround()
				|| remainingReaction(level) != 0 || level.getGameTime() < nextCheck) return false;
			nextCheck = level.getGameTime() + 40 + random.nextInt(80);
			door = reachableDoor(level);
			return door != null;
		}

		@Override
		public boolean canContinueToUse() {
			return knockTicks() > 0 && getTarget() == null && onGround() && remainingReaction(level()) == 0
				&& level() instanceof ServerLevel level && door != null
				&& door.point().subtract(position()).horizontalDistanceSqr() <= KNOCK_REACH_SQUARED
				&& Math.abs(door.point().y - getEyeY()) <= 1 && closedWoodenDoor(level, door.pos());
		}

		@Override
		public boolean requiresUpdateEveryTick() {
			return true;
		}

		@Override
		public void start() {
			getNavigation().stop();
			nextCheck = level().getGameTime() + 200 + random.nextInt(200);
			entityData.set(KNOCK, KNOCK_DURATION);
		}

		@Override
		public void tick() {
			if (door == null || !canContinueToUse()) {
				entityData.set(KNOCK, 0);
				return;
			}
			Vec3 point = door.point();
			holdAndFace(point, 180);
			setYHeadRot(getYRot());
			getLookControl().setLookAt(point.x, point.y, point.z, 30, 30);
			int ticks = knockTicks() - 1;
			entityData.set(KNOCK, ticks);
			if (ticks == 10 || ticks == 5) {
				playSound(VeldarSound.FACELESS_KNOCK.event(), 0.85F, ticks == 10 ? 0.96F : 1.04F);
			}
		}

		@Override
		public void stop() {
			door = null;
			entityData.set(KNOCK, 0);
		}
	}
}
