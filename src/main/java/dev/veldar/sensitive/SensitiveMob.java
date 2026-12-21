package dev.veldar.sensitive;

import java.util.EnumSet;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import dev.veldar.fx.VeldarSound;
import dev.veldar.izbornik.Knowledge;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.util.Mth;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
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
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

public class SensitiveMob extends PathfinderMob {
	public enum LostPhase { WANDER, GUIDE, DOOR, CURIOUS, STARTLED, CALL, FLEE }

	private static final LostPhase[] LOST_PHASES = LostPhase.values();
	private static final EntityDataAccessor<Integer> LOST_PHASE = SynchedEntityData.defineId(SensitiveMob.class, EntityDataSerializers.INT);
	private static final EntityDataAccessor<Boolean> TRADER = SynchedEntityData.defineId(SensitiveMob.class, EntityDataSerializers.BOOLEAN);
	private static final EntityDataAccessor<Integer> REACTION = SynchedEntityData.defineId(SensitiveMob.class, EntityDataSerializers.INT);
	private static final EntityDataAccessor<Integer> KNOCK = SynchedEntityData.defineId(SensitiveMob.class, EntityDataSerializers.INT);
	private static final EntityDataAccessor<Integer> CRAWLER_RECOVERY = SynchedEntityData.defineId(SensitiveMob.class, EntityDataSerializers.INT);
	private static final EntityDataAccessor<Boolean> CRAWLER_STUNNED = SynchedEntityData.defineId(SensitiveMob.class, EntityDataSerializers.BOOLEAN);
	private static final EntityDataAccessor<Integer> WATCHMAN_ATTACK = SynchedEntityData.defineId(SensitiveMob.class, EntityDataSerializers.INT);
	private static final EntityDataAccessor<Float> WATCHMAN_PULSE_YAW = SynchedEntityData.defineId(SensitiveMob.class, EntityDataSerializers.FLOAT);
	public static final int WATCHMAN_GESTURE_DURATION = 10;
	public static final int WATCHMAN_IMPACT_TICK = 14;
	public static final int WATCHMAN_ATTACK_DURATION = 26;
	public static final int WATCHMAN_DISCHARGE_FIRE = 15;
	public static final int WATCHMAN_DISCHARGE_DURATION = 29;
	public static final double WATCHMAN_DISCHARGE_RANGE = 5.0;
	static final int KNOCK_DURATION = 14;
	static final int REACTION_DURATION = 40;
	static final int CRAWLER_EXPOSURE_TICK = 6;
	static final int CRAWLER_LAUNCH_TICK = 16;
	static final int CRAWLER_RECOVERY_DURATION = 20;
	private static final int CRAWLER_PURSUIT_INTERVAL = 80;
	private static final double CRAWLER_PURSUIT_MIN = 4;
	private static final double CRAWLER_PURSUIT_MAX = 12;
	private static final double CRAWLER_BREAK_DISTANCE = 13;
	private static final int CRAWLER_BREAK_TICKS = 40;
	private static final double CRAWLER_MAX_LEAP = 16;
	// A 0.42 upward impulse lands on level ground on the twelfth movement tick.
	private static final int CRAWLER_FLIGHT_TICKS = 12;
	private static final double AIR_DRAG = .91;
	private static final double FLIGHT_DISTANCE_FACTOR = (1 - Math.pow(AIR_DRAG, CRAWLER_FLIGHT_TICKS)) / (1 - AIR_DRAG);
	private static final EntityDataAccessor<Boolean> FOLDER_OPEN = SynchedEntityData.defineId(SensitiveMob.class, EntityDataSerializers.BOOLEAN);
	private static final EntityDataAccessor<Boolean> FOLDER_BACKING = SynchedEntityData.defineId(SensitiveMob.class, EntityDataSerializers.BOOLEAN);
	private static final EntityDataAccessor<Integer> FOLDER_CHARGE = SynchedEntityData.defineId(SensitiveMob.class, EntityDataSerializers.INT);
	private static final EntityDataAccessor<Integer> FOLDER_MELEE = SynchedEntityData.defineId(SensitiveMob.class, EntityDataSerializers.INT);
	private static final EntityDataAccessor<Integer> WATCHMAN_DISCHARGE = SynchedEntityData.defineId(SensitiveMob.class, EntityDataSerializers.INT);
	private static final int INVESTIGATION_DURATION = 60;
	private static final double KNOCK_REACH_SQUARED = 0.8 * 0.8;
	private final SensitiveKind kind;
	private final @Nullable FolderCombat folderCombat;
	private final @Nullable LostBehavior lostBehavior;
	private LostDefenders.@Nullable Assignment lostAssignment;
	private RitualRisen.@Nullable Assignment ritualAssignment;
	private int lostPhaseStarted;
	private @Nullable Vec3 pulseOrigin;
	private @Nullable UUID pulseCaster;
	private boolean strongPulse;
	private long pulseUntil;
	private long pulseRevision;
	private boolean crawlerInFlight;
	private long crawlerRecoveryUntil;
	private long nextCrawlerPursuit;
	private boolean crawlerPursuit;
	private int distantTargetTicks;
	private @Nullable UUID distantTarget;

	SensitiveMob(EntityType<? extends SensitiveMob> type, Level level, SensitiveKind kind) {
		super(type, level);
		this.kind = kind;
		folderCombat = kind == SensitiveKind.FOLDER ? new FolderCombat(this) : null;
		lostBehavior = kind == SensitiveKind.LOST ? new LostBehavior(this) : null;
		if (lostBehavior != null) goalSelector.addGoal(2, lostBehavior);
		// Mob's constructor calls registerGoals before the kind is assigned.
		if (kind == SensitiveKind.FACELESS) goalSelector.addGoal(4, new KnockOnDoor());
		if (kind.hostile()) {
			if (kind == SensitiveKind.WATCHMAN) goalSelector.addGoal(1, new WatchmanCombat());
			else if (folderCombat != null) goalSelector.addGoal(1, folderCombat);
			else goalSelector.addGoal(2, new MeleeAttackGoal(this, 1.1, false));
			if (kind != SensitiveKind.FOLDER) targetSelector.addGoal(1, new HurtByTargetGoal(this));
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

	public LostPhase lostPhase() {
		return LOST_PHASES[entityData.get(LOST_PHASE)];
	}

	public int lostPhaseTicks() {
		return tickCount - lostPhaseStarted;
	}

	void lostPhase(LostPhase phase) {
		entityData.set(LOST_PHASE, phase.ordinal());
	}

	@Override
	public void onSyncedDataUpdated(EntityDataAccessor<?> accessor) {
		super.onSyncedDataUpdated(accessor);
		if (LOST_PHASE.equals(accessor)) lostPhaseStarted = tickCount;
	}

	public boolean isLostDefender() {
		return lostAssignment != null;
	}

	void assignLostDefense(LostDefenders.Assignment assignment, ServerPlayer attacker) {
		lostAssignment = assignment;
		setTarget(attacker);
	}

	public boolean isRitualRisen() {
		return ritualAssignment != null;
	}

	void assignRitual(RitualRisen.Assignment assignment, ServerPlayer owner) {
		ritualAssignment = assignment;
		setTrader(false);
		setTarget(owner);
	}

	@Override
	public boolean canAttack(LivingEntity target) {
		return (lostAssignment == null || lostAssignment.accepts(this, target))
			&& (ritualAssignment == null || ritualAssignment.accepts(target)) && super.canAttack(target);
	}

	@Override
	public void setTarget(@Nullable LivingEntity target) {
		if (target == null || (lostAssignment == null || lostAssignment.accepts(this, target))
			&& (ritualAssignment == null || ritualAssignment.accepts(target))) super.setTarget(target);
	}

	@Override
	public boolean canUsePortal(boolean allowPassengers) {
		return !isLostDefender() && !isRitualRisen() && super.canUsePortal(allowPassengers);
	}

	@Override
	public @Nullable Entity teleport(TeleportTransition transition) {
		if ((isLostDefender() || isRitualRisen()) && level() != transition.newLevel()) return null;
		return super.teleport(transition);
	}

	@Override
	public boolean saveAsPassenger(ValueOutput output) {
		return !isLostDefender() && !isRitualRisen() && super.saveAsPassenger(output);
	}

	@Override
	protected void dropAllDeathLoot(ServerLevel level, DamageSource source) {
		if (!isLostDefender() && !isRitualRisen()) super.dropAllDeathLoot(level, source);
	}

	@Override
	public boolean shouldDropExperience() {
		return !isLostDefender() && !isRitualRisen() && super.shouldDropExperience();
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

	public int crawlerRecoveryTicks() {
		return entityData.get(CRAWLER_RECOVERY);
	}

	public boolean crawlerStunned() {
		return crawlerRecoveryTicks() > 0 && entityData.get(CRAWLER_STUNNED);
	}

	public int knockTicks() {
		return entityData.get(KNOCK);
	}

	/** Elapsed phase of the server's current melee attack. Zero is idle. */
	public int watchmanAttackTicks() {
		return entityData.get(WATCHMAN_ATTACK);
	}

	/** Elapsed phase of the shoulder discharge, starting at one. Zero is idle. */
	public int watchmanDischargeTicks() {
		return entityData.get(WATCHMAN_DISCHARGE);
	}

	/** Absolute direction from the Watchman to the accepted pulse's origin. */
	public float watchmanPulseYaw() {
		return entityData.get(WATCHMAN_PULSE_YAW);
	}

	public boolean folderOpen() {
		return entityData.get(FOLDER_OPEN);
	}

	public boolean folderBacking() {
		return entityData.get(FOLDER_BACKING);
	}

	public int folderChargeTicks() {
		return entityData.get(FOLDER_CHARGE);
	}

	public int folderMeleeTicks() {
		return entityData.get(FOLDER_MELEE);
	}

	void folderPose(boolean open, boolean backing, int charge, int melee) {
		entityData.set(FOLDER_OPEN, open);
		entityData.set(FOLDER_BACKING, backing);
		entityData.set(FOLDER_CHARGE, charge);
		entityData.set(FOLDER_MELEE, melee);
	}

	@Override
	protected void defineSynchedData(SynchedEntityData.Builder builder) {
		super.defineSynchedData(builder);
		builder.define(TRADER, false);
		builder.define(LOST_PHASE, LostPhase.WANDER.ordinal());
		builder.define(REACTION, 0);
		builder.define(KNOCK, 0);
		builder.define(CRAWLER_RECOVERY, 0);
		builder.define(CRAWLER_STUNNED, false);
		builder.define(FOLDER_OPEN, false);
		builder.define(FOLDER_BACKING, false);
		builder.define(FOLDER_CHARGE, 0);
		builder.define(FOLDER_MELEE, 0);
		builder.define(WATCHMAN_ATTACK, 0);
		builder.define(WATCHMAN_PULSE_YAW, 0.0F);
		builder.define(WATCHMAN_DISCHARGE, 0);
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
		if (isLostDefender()) return;
		if (lostBehavior != null) {
			if (!isNoAi() && lostBehavior.hear(origin, strong)) beginReaction(origin, caster, strong, false);
			return;
		}
		if (folderCombat != null) {
			if (!isNoAi() && level() instanceof ServerLevel server && server.getEntity(caster) instanceof ServerPlayer player) {
				folderCombat.hear(server, player, origin, strong);
			}
			return;
		}
		boolean reacting = reactionTicks() > 0 && pulseOrigin != null;
		if (kind == SensitiveKind.CRAWLER
				&& (crawlerInFlight || remainingCrawlerRecovery() > 0
					|| crawlerAttackTicks() >= CRAWLER_LAUNCH_TICK)) {
			return;
		}
		if (reacting && !strong && strongPulse) return;
		// Preserve a windup if a second caster sends a pulse of the same strength from farther away.
		if (reacting && strong == strongPulse && distanceToSqr(pulseOrigin) <= distanceToSqr(origin)) return;
		beginReaction(origin, caster, strong, false);
	}

	private void updateCrawlerTarget() {
		if (!(getTarget() instanceof ServerPlayer player) || !player.isAlive() || player.isCreative()
				|| player.isSpectator() || player.position().subtract(position()).horizontalDistanceSqr()
					<= CRAWLER_BREAK_DISTANCE * CRAWLER_BREAK_DISTANCE) {
			distantTarget = null;
			distantTargetTicks = 0;
			return;
		}
		if (!player.getUUID().equals(distantTarget)) {
			distantTarget = player.getUUID();
			distantTargetTicks = 0;
		}
		if (++distantTargetTicks >= CRAWLER_BREAK_TICKS) {
			// HurtByTargetGoal caches its attacker and would restore a cleared target next tick.
			for (var goal : targetSelector.getAvailableGoals()) {
				if (goal.getGoal() instanceof HurtByTargetGoal) goal.stop();
			}
			setTarget(null);
			getNavigation().stop();
		}
	}

	// Pursuit is local to this fight. It must never broadcast an ether pulse to nearby mobs.
	private void tryCrawlerPursuit(ServerLevel level) {
		if (level.getGameTime() < nextCrawlerPursuit || crawlerInFlight || remainingCrawlerRecovery() > 0
				|| remainingReaction(level) > 0 || !isAlive() || isNoAi() || !onGround() || isPassenger()
				|| isInWater() || isInLava() || !(getTarget() instanceof ServerPlayer player)
				|| player.level() != level || !player.isAlive() || player.isCreative() || player.isSpectator()) return;
		Vec3 offset = player.position().subtract(position());
		double distance = offset.horizontalDistanceSqr();
		if (distance < CRAWLER_PURSUIT_MIN * CRAWLER_PURSUIT_MIN
				|| distance > CRAWLER_PURSUIT_MAX * CRAWLER_PURSUIT_MAX || Math.abs(offset.y) > 2
				|| !canAttack(player) || !getSensing().hasLineOfSight(player)) return;
		getNavigation().stop();
		beginReaction(player.position(), player.getUUID(), false, true);
	}

	private void beginReaction(Vec3 origin, UUID caster, boolean strong, boolean pursuit) {
		crawlerPursuit = pursuit;
		pulseOrigin = origin;
		pulseCaster = caster;
		strongPulse = strong;
		pulseUntil = level().getGameTime() + REACTION_DURATION;
		pulseRevision++;
		entityData.set(REACTION, REACTION_DURATION);
		if (kind == SensitiveKind.CRAWLER) {
			nextCrawlerPursuit = level().getGameTime() + CRAWLER_PURSUIT_INTERVAL;
			playSound(VeldarSound.CRAWLER_OPEN.event(), 0.85F, 1);
		} else if (kind == SensitiveKind.WATCHMAN) {
			updateWatchmanPulseYaw(origin);
			playSound(SoundEvents.ARMOR_EQUIP_IRON.value(), 0.85F, 0.8F);
		}
	}

	private void updateWatchmanPulseYaw(Vec3 origin) {
		Vec3 offset = origin.subtract(position());
		entityData.set(WATCHMAN_PULSE_YAW, offset.horizontalDistanceSqr() > 1.0E-4 ? yawTo(offset) : getYRot());
	}

	private static float yawTo(Vec3 offset) {
		return (float) Math.toDegrees(Math.atan2(-offset.x, offset.z));
	}

	@Override
	protected void playStepSound(BlockPos pos, BlockState state) {
		if (kind == SensitiveKind.WATCHMAN) {
			playSound(SoundEvents.IRON_GOLEM_STEP, 0.9F, 0.85F);
		} else {
			super.playStepSound(pos, state);
		}
	}

	@Override
	public void tick() {
		if (lostAssignment != null && level() instanceof ServerLevel level && !lostAssignment.tick(level, this)) {
			discard();
			return;
		}
		if (ritualAssignment != null && level() instanceof ServerLevel level && !ritualAssignment.tick(level, this)) {
			discard();
			return;
		}
		Vec3 before = kind == SensitiveKind.CRAWLER ? position() : null;
		super.tick();
		if (!(level() instanceof ServerLevel level)) return;
		if (before != null) {
			if (!isAlive()) crawlerInFlight = false;
			if (crawlerInFlight) {
				if (remainingReaction(level) > 0) checkCrawlerContact(level, before);
				// After a long drop only the landing is pending. The attack has expired.
				else if (onGround() || horizontalCollision) startCrawlerRecovery(false);
				else if (isInWater() || isInLava() || getDeltaMovement().y >= 0) crawlerInFlight = false;
			}
			int recovery = remainingCrawlerRecovery();
			entityData.set(CRAWLER_RECOVERY, recovery);
			if (recovery == 0) entityData.set(CRAWLER_STUNNED, false);
			updateCrawlerTarget();
			tryCrawlerPursuit(level);
		}
		if (isAlive() && !isLostDefender() && !isRitualRisen() && tickCount % 10 == 0) recordEncounter(level);
		int ticks = remainingReaction(level);
		entityData.set(REACTION, ticks);
		if (kind == SensitiveKind.WATCHMAN && ticks > 0 && pulseOrigin != null) updateWatchmanPulseYaw(pulseOrigin);
		boolean investigates = kind == SensitiveKind.FACELESS || kind == SensitiveKind.WATCHMAN;
		if (ticks == 0 && (!investigates || !withinInvestigationWindow())) {
			pulseOrigin = null;
			pulseCaster = null;
		}
	}

	private void recordEncounter(ServerLevel level) {
		for (ServerPlayer player : level.players()) {
			if (player.isAlive() && !player.isSpectator() && !Knowledge.sensitive(player)
					&& distanceToSqr(player) <= 12 * 12 && player.hasLineOfSight(this)) {
				Knowledge.observeSensitive(player);
			}
		}
	}

	@Override
	public boolean hurtServer(ServerLevel level, DamageSource source, float amount) {
		if (lostBehavior != null) {
			boolean accepted = super.hurtServer(level, source, amount);
			if (accepted && isAlive() && !isNoAi() && source.getEntity() instanceof ServerPlayer attacker) {
				lostBehavior.hurt(level, attacker);
			}
			return accepted;
		}
		if (folderCombat != null) {
			boolean accepted = super.hurtServer(level, source, amount);
			if (accepted && isAlive() && !isNoAi() && source.getEntity() instanceof LivingEntity attacker
					&& FolderCombat.validTarget(this, attacker)) folderCombat.engage(attacker);
			return accepted;
		}
		if (kind != SensitiveKind.CRAWLER || !isPhysicalAttack(source) || amount <= 0) {
			return super.hurtServer(level, source, amount);
		}
		int attack = crawlerAttackTicks();
		boolean preparing = !crawlerInFlight && attack >= CRAWLER_EXPOSURE_TICK && attack < CRAWLER_LAUNCH_TICK;
		boolean exposed = preparing || remainingCrawlerRecovery() > 0;
		boolean coreHit = exposed && source.is(DamageTypeTags.IS_PLAYER_ATTACK)
			&& source.getDirectEntity() instanceof ServerPlayer player && aimsAtCrawlerCore(level, player);
		float multiplier = coreHit ? 1.5F : exposed ? 1.0F : 0.75F;
		boolean accepted = super.hurtServer(level, source, amount * multiplier);
		if (accepted && coreHit && preparing && isAlive()) startCrawlerRecovery(true);
		return accepted;
	}

	private static boolean isPhysicalAttack(DamageSource source) {
		return source.is(DamageTypeTags.IS_PLAYER_ATTACK) || source.is(DamageTypeTags.IS_PROJECTILE)
			|| source.is(DamageTypes.MOB_ATTACK) || source.is(DamageTypes.MOB_ATTACK_NO_AGGRO) || source.is(DamageTypes.STING);
	}

	private boolean aimsAtCrawlerCore(ServerLevel level, ServerPlayer player) {
		double reach = player.getAttackRangeWith(player.getMainHandItem()).effectiveMaxRange(player);
		Vec3 eye = player.getEyePosition();
		Vec3 end = eye.add(player.getLookAngle().scale(reach));
		Vec3 unobstructed = level.clipIncludingBorder(
			new ClipContext(eye, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)).getLocation();
		// The upper center of the core stays inside the unchanged collision box.
		AABB bounds = getBoundingBox();
		AABB core = new AABB(getX() - 0.15, bounds.maxY - 0.20, getZ() - 0.15,
			getX() + 0.15, bounds.maxY, getZ() + 0.15);
		if (!core.contains(eye) && core.clip(eye, unobstructed).isEmpty()) return false;
		// A sweeping attack shares the primary strike's DamageSource. Resolve the first
		// pickable entity so nearby sweep targets do not count as aimed strikes.
		EntityHitResult hit = ProjectileUtil.getEntityHitResult(player, eye, unobstructed,
			new AABB(eye, unobstructed).inflate(1), entity -> entity.isPickable() && !entity.isSpectator(),
			eye.distanceToSqr(unobstructed));
		return hit != null && hit.getEntity() == this;
	}

	private void launchCrawler(Vec3 origin, @Nullable ServerPlayer caster) {
		Vec3 offset = origin.subtract(position()).multiply(1, 0, 1);
		Vec3 direction = offset.normalize();
		double range = offset.length();
		if (crawlerPursuit && caster != null) {
			// Only lead retreat along the telegraphed line. A lateral dodge stays a dodge.
			double retreat = caster.position().subtract(origin).dot(direction);
			double speed = Math.clamp(retreat / (CRAWLER_LAUNCH_TICK - 1), 0, .32);
			range += speed * (CRAWLER_LAUNCH_TICK - 1 + CRAWLER_FLIGHT_TICKS);
		}
		double impulse = Math.clamp(range, 3.5, CRAWLER_MAX_LEAP) / FLIGHT_DISTANCE_FACTOR;
		setDeltaMovement(direction.scale(impulse).add(0, .42, 0));
		crawlerInFlight = true;
	}

	private void checkCrawlerContact(ServerLevel level, Vec3 before) {
		ServerPlayer caster = attackableCaster(level);
		Vec3 movement = position().subtract(before);
		if (caster != null && movement.horizontalDistanceSqr() > 1.0E-6 && crossedCrawlerTarget(before, caster)) {
			// Contact consumes the single attack even when a shield blocks it.
			crawlerInFlight = false;
			setDeltaMovement(0, getDeltaMovement().y, 0);
			doHurtTarget(level, caster);
		} else if (onGround() || horizontalCollision) {
			setDeltaMovement(0, getDeltaMovement().y, 0);
			startCrawlerRecovery(false);
		} else {
			int elapsed = REACTION_DURATION + 1 - remainingReaction(level);
			if (elapsed == CRAWLER_LAUNCH_TICK) {
				// The takeoff step still uses floor friction. Continue with air drag instead.
				setDeltaMovement(movement.x * AIR_DRAG, getDeltaMovement().y, movement.z * AIR_DRAG);
			} else if (elapsed == CRAWLER_LAUNCH_TICK + CRAWLER_FLIGHT_TICKS - 1) {
				setDeltaMovement(0, getDeltaMovement().y, 0);
			}
		}
	}

	private boolean crossedCrawlerTarget(Vec3 before, ServerPlayer target) {
		// A fast step may cross the whole player. Sweep only the actual, collision-clipped path.
		double radius = getBbWidth() * .5;
		AABB contact = target.getBoundingBox().inflate(radius, 0, radius).expandTowards(0, -getBbHeight(), 0);
		return contact.contains(before) || contact.contains(position()) || contact.clip(before, position()).isPresent();
	}

	private int remainingReaction(Level level) {
		return pulseOrigin == null ? 0 : (int) Math.clamp(pulseUntil - level.getGameTime(), 0L, REACTION_DURATION);
	}

	private int remainingCrawlerRecovery() {
		return (int) Math.clamp(crawlerRecoveryUntil - level().getGameTime(), 0L, CRAWLER_RECOVERY_DURATION);
	}

	private void startCrawlerRecovery(boolean stunned) {
		crawlerInFlight = false;
		pulseOrigin = null;
		pulseCaster = null;
		pulseUntil = 0;
		crawlerRecoveryUntil = level().getGameTime() + CRAWLER_RECOVERY_DURATION;
		entityData.set(REACTION, 0);
		entityData.set(CRAWLER_RECOVERY, CRAWLER_RECOVERY_DURATION);
		entityData.set(CRAWLER_STUNNED, stunned);
		getNavigation().stop();
	}

	private boolean withinInvestigationWindow() {
		return level().getGameTime() - pulseUntil < INVESTIGATION_DURATION;
	}

	@Override
	protected void addAdditionalSaveData(ValueOutput output) {
		super.addAdditionalSaveData(output);
		if (lostBehavior != null) lostBehavior.save(output);
		output.putBoolean("VeldarTrader", trader());
		if (remainingReaction(level()) > 0 && pulseOrigin != null && pulseCaster != null) {
			output.store("VeldarPulseOrigin", Vec3.CODEC, pulseOrigin);
			output.store("VeldarPulseCaster", UUIDUtil.CODEC, pulseCaster);
			output.putBoolean("VeldarPulseStrong", strongPulse);
			output.putLong("VeldarPulseUntil", pulseUntil);
		}
		if (kind == SensitiveKind.CRAWLER) {
			output.putBoolean("VeldarCrawlerPursuit", crawlerPursuit && pulseOrigin != null);
			output.putLong("VeldarNextCrawlerPursuit", nextCrawlerPursuit);
			output.putBoolean("VeldarCrawlerInFlight", crawlerInFlight);
			output.putLong("VeldarCrawlerRecoveryUntil", crawlerRecoveryUntil);
			output.putBoolean("VeldarCrawlerStunned", crawlerStunned());
		}
	}

	@Override
	protected void readAdditionalSaveData(ValueInput input) {
		super.readAdditionalSaveData(input);
		if (lostBehavior != null) lostBehavior.load(input);
		setTrader(input.getBooleanOr("VeldarTrader", false));
		pulseOrigin = input.read("VeldarPulseOrigin", Vec3.CODEC).orElse(null);
		pulseCaster = input.read("VeldarPulseCaster", UUIDUtil.CODEC).orElse(null);
		strongPulse = input.getBooleanOr("VeldarPulseStrong", false);
		pulseUntil = input.getLongOr("VeldarPulseUntil", 0);
		if (kind == SensitiveKind.CRAWLER) {
			crawlerPursuit = input.getBooleanOr("VeldarCrawlerPursuit", false);
			nextCrawlerPursuit = input.getLongOr("VeldarNextCrawlerPursuit", 0);
			crawlerInFlight = input.getBooleanOr("VeldarCrawlerInFlight", false);
			crawlerRecoveryUntil = input.getLongOr("VeldarCrawlerRecoveryUntil", 0);
			entityData.set(CRAWLER_RECOVERY, remainingCrawlerRecovery());
			entityData.set(CRAWLER_STUNNED, input.getBooleanOr("VeldarCrawlerStunned", false));
		}
		entityData.set(REACTION, remainingReaction(level()));
		if (kind == SensitiveKind.WATCHMAN && reactionTicks() > 0 && pulseOrigin != null) {
			updateWatchmanPulseYaw(pulseOrigin);
		}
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
			return kind != SensitiveKind.WATCHMAN && kind != SensitiveKind.FOLDER && kind != SensitiveKind.LOST
				&& (remainingReaction(level()) > 0 || (kind == SensitiveKind.CRAWLER && remainingCrawlerRecovery() > 0));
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
			if (kind == SensitiveKind.CRAWLER && remainingCrawlerRecovery() > 0) {
				setSpeed(0);
				braceCrawler();
				return;
			}
			if (pulseOrigin == null || !(level() instanceof ServerLevel level)) return;
			int ticks = remainingReaction(level);
			if (ticks == 0) {
				if (canInvestigate()) investigatePulse(level, pulseOrigin);
				return;
			}
			getLookControl().setLookAt(pulseOrigin.x, pulseOrigin.y + 0.8, pulseOrigin.z, 30, 30);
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
				case CRAWLER -> {
					int elapsed = REACTION_DURATION + 1 - ticks;
					if (elapsed <= CRAWLER_LAUNCH_TICK) {
						holdAndFace(pulseOrigin, 25);
						braceCrawler();
					}
					if (elapsed == CRAWLER_LAUNCH_TICK && onGround()) {
						ServerPlayer caster = attackableCaster(level);
						if (caster != null) setTarget(caster);
						launchCrawler(pulseOrigin, caster);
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

	private final class WatchmanCombat extends Goal {
		private static final double REACH = 1.9;
		private static final float STRIKE_HALF_ANGLE = 28;
		private static final int DISCHARGE_COOLDOWN = 60;
		private static final int PATH_INTERVAL = 10;
		private static final int PURSUIT_STALL_TICKS = 40;
		private static final double PURSUIT_PROGRESS_SQUARED = 0.5 * 0.5;
		private @Nullable LivingEntity strikeTarget;
		private @Nullable ServerPlayer dischargeCandidate;
		private @Nullable ServerPlayer dischargeTarget;
		private @Nullable LivingEntity pursuitTarget;
		private @Nullable Vec3 lastPursuitPosition;
		private float strikeYaw;
		private long nextDischarge;
		private long handledPulse = Long.MIN_VALUE;
		private long nextPath;
		private long pursueUntil;
		private boolean investigating;

		WatchmanCombat() {
			setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK, Flag.JUMP));
		}

		@Override
		public boolean canUse() {
			return watchmanAttackTicks() > 0 || watchmanDischargeTicks() > 0 || getTargetUnchecked() != null || (pulseOrigin != null
				&& (remainingReaction(level()) > 0 || (investigating && withinInvestigationWindow())));
		}

		@Override
		public boolean requiresUpdateEveryTick() {
			return true;
		}

		@Override
		public void stop() {
			getNavigation().stop();
			entityData.set(WATCHMAN_ATTACK, 0);
			entityData.set(WATCHMAN_DISCHARGE, 0);
			strikeTarget = null;
			dischargeCandidate = null;
			dischargeTarget = null;
			pursuitTarget = null;
			nextPath = 0;
		}

		@Override
		public void tick() {
			if (!(level() instanceof ServerLevel level)) return;
			LivingEntity target = getTargetUnchecked();
			if (target != null && !validTarget(target)) {
				forgetTarget();
				target = null;
			}
			if (pulseOrigin != null && handledPulse != pulseRevision) {
				handledPulse = pulseRevision;
				investigating = true;
				pursuitTarget = null;
				nextPath = 0;
				getNavigation().stop();
				stopRetaliation();
				target = watchmanCaster(level);
				setTarget(target);
			}
			if (target != dischargeCandidate) dischargeCandidate = null;
			int discharge = watchmanDischargeTicks();
			if (discharge > 0) {
				advanceDischarge(level, discharge);
				return;
			}
			int attack = watchmanAttackTicks();
			if (attack > 0) {
				advanceStrike(level, attack);
				return;
			}
			int remaining = remainingReaction(level);
			if (pulseOrigin != null && remaining > REACTION_DURATION - WATCHMAN_GESTURE_DURATION) {
				holdAndFace(pulseOrigin, 25);
				return;
			}
			if (target == null && investigating) {
				target = watchmanCaster(level);
				setTarget(target);
			}
			if (target != null && inStrikingDistance(level, target)) {
				strikeTarget = target;
				dischargeCandidate = target instanceof ServerPlayer player ? player : null;
				pursuitTarget = null;
				Vec3 offset = target.position().subtract(position());
				strikeYaw = offset.horizontalDistanceSqr() > 1.0E-4 ? yawTo(offset) : getYRot();
				getNavigation().stop();
				holdStrikeFacing();
				entityData.set(WATCHMAN_ATTACK, 1);
			} else if (target != null) {
				ServerPlayer candidate = dischargeCandidate;
				if (candidate != null && target == candidate && tryDischarge(level, candidate)) return;
				pursue(level, target);
			} else if (investigating && pulseOrigin != null && canRepath(level)) {
				if (distanceToSqr(pulseOrigin) < 1) {
					investigating = false;
					getNavigation().stop();
				} else {
					var path = getNavigation().createPath(BlockPos.containing(pulseOrigin), 0);
					investigating = path != null && path.canReach() && getNavigation().moveTo(path, 1.05);
				}
			}
		}

		private boolean tryDischarge(ServerLevel level, ServerPlayer target) {
			Vec3 offset = target.position().subtract(position());
			double distance = offset.horizontalDistanceSqr();
			if (distance <= REACH * REACH) return false;
			dischargeCandidate = null;
			float yaw = yawTo(offset);
			// A visible player below a ledge may already be under both inlays' sight lines.
			if (level.getGameTime() < nextDischarge || Math.abs(offset.y) > 1.2
				|| !getSensing().hasLineOfSight(target)
				|| !WatchmanDischarge.canHit(level, SensitiveMob.this, target, yaw)) return false;
			dischargeTarget = target;
			strikeYaw = yaw;
			pursuitTarget = null;
			nextPath = 0;
			nextDischarge = level.getGameTime() + WATCHMAN_DISCHARGE_DURATION + DISCHARGE_COOLDOWN;
			getNavigation().stop();
			holdStrikeFacing();
			entityData.set(WATCHMAN_DISCHARGE, 1);
			playSound(SoundEvents.IRON_TRAPDOOR_CLOSE, 0.9F, 1.25F);
			return true;
		}

		private void advanceDischarge(ServerLevel level, int discharge) {
			holdStrikeFacing();
			if (discharge == WATCHMAN_DISCHARGE_DURATION) {
				entityData.set(WATCHMAN_DISCHARGE, 0);
				dischargeTarget = null;
				return;
			}
			entityData.set(WATCHMAN_DISCHARGE, discharge + 1);
			if (discharge + 1 == WATCHMAN_DISCHARGE_FIRE) {
				playSound(SoundEvents.BREEZE_SHOOT, 0.9F, 1.35F);
				ServerPlayer target = dischargeTarget;
				if (target != null && validTarget(target)) {
					WatchmanDischarge.hit(level, SensitiveMob.this, target, strikeYaw);
				}
			}
		}

		private void pursue(ServerLevel level, LivingEntity target) {
			long now = level.getGameTime();
			if (pursuitTarget != target || lastPursuitPosition == null
				|| position().subtract(lastPursuitPosition).horizontalDistanceSqr() >= PURSUIT_PROGRESS_SQUARED) {
				pursuitTarget = target;
				lastPursuitPosition = position();
				pursueUntil = now + PURSUIT_STALL_TICKS;
			}
			if (now >= pursueUntil) {
				forgetTarget();
				return;
			}
			getLookControl().setLookAt(target, 30, 30);
			if (canRepath(level)) getNavigation().moveTo(target, 1.1);
		}

		private void forgetTarget() {
			if (getTargetUnchecked() == strikeTarget) strikeTarget = null;
			dischargeCandidate = null;
			stopRetaliation();
			setTarget(null);
			getNavigation().stop();
			pursuitTarget = null;
			investigating = false;
		}

		private void stopRetaliation() {
			for (var goal : targetSelector.getAvailableGoals()) {
				if (goal.isRunning() && goal.getGoal() instanceof HurtByTargetGoal) goal.stop();
			}
		}

		private @Nullable ServerPlayer watchmanCaster(ServerLevel level) {
			ServerPlayer caster = attackableCaster(level);
			return validTarget(caster) ? caster : null;
		}

		private boolean canRepath(ServerLevel level) {
			if (level.getGameTime() < nextPath) return false;
			nextPath = level.getGameTime() + PATH_INTERVAL;
			return true;
		}

		private boolean validTarget(@Nullable LivingEntity target) {
			return target != null && target.level() == level() && target.isAlive() && asValidTarget(target) != null
				&& (!(target instanceof ServerPlayer player) || !player.hasDisconnected())
				&& distanceToSqr(target) <= 20 * 20;
		}

		private boolean inStrikingDistance(ServerLevel level, LivingEntity target) {
			Vec3 offset = target.position().subtract(position());
			if (offset.horizontalDistanceSqr() > REACH * REACH || Math.abs(offset.y) > 1.2) return false;
			// A clear view from the helmet is insufficient if the arm would hit a wall.
			return level.clipIncludingBorder(new ClipContext(position().add(0, 1.45, 0), target.getBoundingBox().getCenter(),
				ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, SensitiveMob.this)).getType() == HitResult.Type.MISS;
		}

		private void advanceStrike(ServerLevel level, int attack) {
			holdStrikeFacing();
			if (attack == WATCHMAN_ATTACK_DURATION) {
				entityData.set(WATCHMAN_ATTACK, 0);
				strikeTarget = null;
				return;
			}
			entityData.set(WATCHMAN_ATTACK, attack + 1);
			if (attack + 1 == WATCHMAN_IMPACT_TICK) {
				playSound(SoundEvents.IRON_GOLEM_ATTACK, 0.85F, 0.9F);
				LivingEntity target = strikeTarget;
				if (!validTarget(target) || !inStrikingDistance(level, target)) return;
				Vec3 offset = target.position().subtract(position());
				if (offset.horizontalDistanceSqr() <= 1.0E-4
					|| Mth.degreesDifferenceAbs(strikeYaw, yawTo(offset)) <= STRIKE_HALF_ANGLE) {
					doHurtTarget(level, target);
				}
			}
		}

		private void holdStrikeFacing() {
			Vec3 forward = Vec3.directionFromRotation(0, strikeYaw);
			holdAndFace(position().add(forward), 180);
		}
	}

	// A shell hit must not lift the braced mob off its launch surface.
	private void braceCrawler() {
		double y = getDeltaMovement().y;
		setDeltaMovement(0, onGround() ? Math.min(y, 0) : y, 0);
	}

	void holdAndFace(Vec3 point, float turnDegrees) {
		setSpeed(0);
		setDeltaMovement(0, getDeltaMovement().y, 0);
		Vec3 direction = point.subtract(position());
		if (direction.horizontalDistanceSqr() > 1.0E-4) {
			float facing = yawTo(direction);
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
