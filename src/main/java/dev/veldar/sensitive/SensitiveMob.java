package dev.veldar.sensitive;

import java.util.EnumSet;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.UUIDUtil;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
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
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec3;

public class SensitiveMob extends PathfinderMob {
	private static final EntityDataAccessor<Boolean> TRADER = SynchedEntityData.defineId(SensitiveMob.class, EntityDataSerializers.BOOLEAN);
	private static final EntityDataAccessor<Integer> REACTION = SynchedEntityData.defineId(SensitiveMob.class, EntityDataSerializers.INT);
	static final int REACTION_DURATION = 40;
	static final int JUMP_TICK = 24;
	static final int WAVE_TICK = 20;
	private static final double WAVE_RANGE_SQUARED = 36;
	private final SensitiveKind kind;
	private @Nullable Vec3 pulseOrigin;
	private @Nullable UUID pulseCaster;
	private boolean strongPulse;
	private long pulseUntil;
	private long pulseRevision;

	SensitiveMob(EntityType<? extends SensitiveMob> type, Level level, SensitiveKind kind) {
		super(type, level);
		this.kind = kind;
		// Mob's constructor calls registerGoals before the kind is assigned.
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

	@Override
	protected void defineSynchedData(SynchedEntityData.Builder builder) {
		super.defineSynchedData(builder);
		builder.define(TRADER, false);
		builder.define(REACTION, 0);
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
		if (reacting && !strong && strongPulse) return;
		// Preserve a windup if a second caster sends a pulse of the same strength from farther away.
		if (reacting && strong == strongPulse && distanceToSqr(pulseOrigin) <= distanceToSqr(origin)) return;
		pulseOrigin = origin;
		pulseCaster = caster;
		strongPulse = strong;
		pulseUntil = level().getGameTime() + REACTION_DURATION;
		pulseRevision++;
		entityData.set(REACTION, REACTION_DURATION);
	}

	@Override
	public void tick() {
		super.tick();
		if (!(level() instanceof ServerLevel level)) return;
		int ticks = remainingReaction(level);
		entityData.set(REACTION, ticks);
		if (ticks == 0) {
			pulseOrigin = null;
			pulseCaster = null;
		}
	}

	private int remainingReaction(Level level) {
		return pulseOrigin == null ? 0 : (int) Math.clamp(pulseUntil - level.getGameTime(), 0L, REACTION_DURATION);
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

		PulseReaction() {
			setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK, Flag.JUMP));
		}

		@Override
		public boolean canUse() {
			return remainingReaction(level()) > 0;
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
			if (ticks == 0) return;
			if (kind != SensitiveKind.LOST || !strongPulse) {
				getLookControl().setLookAt(pulseOrigin.x, pulseOrigin.y + 0.8, pulseOrigin.z, 30, 30);
			}
			switch (kind) {
				case FACELESS -> {
					if (navigatedPulse != pulseRevision) {
						navigatedPulse = pulseRevision;
						ServerPlayer caster = attackableCaster(level);
						if (caster != null) setTarget(caster);
					}
					Vec3 direction = pulseOrigin.subtract(position());
					if (direction.horizontalDistanceSqr() > 1.0E-4) {
						float facing = (float) Math.toDegrees(Math.atan2(-direction.x, direction.z));
						setYRot(Mth.approachDegrees(getYRot(), facing, 25));
					}
				}
				case WATCHMAN -> {
					if (navigatedPulse != pulseRevision) {
						navigatedPulse = pulseRevision;
						setTarget(attackableCaster(level));
						getNavigation().moveTo(pulseOrigin.x, pulseOrigin.y, pulseOrigin.z, 1.05);
					}
				}
				case CRAWLER -> {
					if (ticks == JUMP_TICK) {
						ServerPlayer caster = attackableCaster(level);
						if (caster != null) setTarget(caster);
						if (onGround()) {
							Vec3 direction = pulseOrigin.subtract(position()).multiply(1, 0, 1).normalize();
							setDeltaMovement(direction.scale(0.65).add(0, 0.42, 0));
						}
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
	}
}
