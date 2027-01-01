package dev.veldar.shrine;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import dev.veldar.Veldar;
import dev.veldar.fx.Mote;
import dev.veldar.master.Masters;
import net.minecraft.network.chat.Component;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.Difficulty;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.entity.projectile.arrow.SpectralArrow;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

public final class DryWindSpirit extends PathfinderMob {
	public enum Phase { EMERGE, PURSUE, WINDUP, STRIKE, RECOVER, WAITING, SUMMON, TRANSITION, REST, CHANNEL, ARTIFACT, TECHNIQUE }
	public enum Attack { SWEEP, SPIN, THRUST }

	private static final Phase[] PHASES = Phase.values();
	public static final int EMERGE_TICKS = 32;
	public static final int WINDUP_TICKS = 24;
	public static final int STRIKE_TICKS = 6;
	public static final int SPIN_STRIKE_TICKS = 32;
	public static final int SPIN_WAVE_INTERVAL = 12;
	public static final int RECOVER_TICKS = 26;
	public static final int SUMMON_TICKS = 14;
	public static final int TRANSITION_TICKS = 36;
	public static final int BOSS_MAX_HEALTH = 300;
	public static final int PHASE_THRESHOLD = BOSS_MAX_HEALTH / 2;
	private static final double SPIN_REACH = 4;
	private static final double THRUST_REACH = 5;
	static final int THRUST_STRIKE_TICKS = 7;
	static final int THRUST_RECOVER_TICKS = 13;
	private static final double THRUST_STEP = THRUST_REACH / THRUST_STRIKE_TICKS;
	private static final double THRUST_HALF_WIDTH = .9;
	private static final Attack[] ATTACKS = Attack.values();
	static final int SUMMON_INTERVAL = 800;
	private static final int MAX_HELPERS = 2;
	static final int HELPER_HEAL_AGE = 300;
	static final int HELPER_HEAL_RETRY = 50;
	private static final int HELPER_HEAL_PERIOD = 10;
	static final int ARENA_HELPER_HEAL_AGE = 120;
	static final int ARENA_HELPER_HEAL_TICKS = 30;
	static final int ARENA_HELPER_HEAL_RETRY = 180;
	private static final double HELPER_HEAL_RANGE = 8;
	static final int HELPER_MAX_HEALTH = 30;
	static final float HELPER_DAMAGE = 7.5F;
	static final int ARENA_HELPER_HEALTH = 20;
	static final float ARENA_HELPER_DAMAGE = 4.5F;
	private static final int FIRST_SUMMON_LIMIT = 115;
	private static final int HELPER_WINDUP_TICKS = 12;
	private static final int HELPER_RECOVER_TICKS = 14;
	private static final int HELPER_PURSUIT_TICKS = 8;
	private static final int DRY_WIND_RECOVER_TICKS = 21;
	private static final int DRY_WIND_PURSUIT_TICKS = 10;
	private static final int INITIAL_PURSUIT_TICKS = 12;
	private static final int ARENA_TRANSITION_TICKS = 20;
	private static final int STORM_TURN_TICKS = 16;
	private static final double STORM_HORIZONTAL_DRIFT = .1;
	private static final double STORM_VERTICAL_DRIFT = .25;
	static final double REACH = 5.5;
	static final double HALF_ANGLE = Math.toRadians(55);
	private static final double HELPER_HALF_ANGLE = Math.PI / 6;
	private static final double MIN_DOT = Math.cos(HALF_ANGLE);
	private static final Mote ASH = Mote.Shape.ASH.of(0xb4b0a4, 1.4F);
	private static final Mote BEAM_WHITE = Mote.Shape.ETHER_BOLT.of(0xf4fbff, 1.15F);
	private static final Mote BEAM_BLUE = Mote.Shape.ETHER_BOLT.of(0x7bbdff, 1.55F);

	private static final EntityDataAccessor<Integer> PHASE = SynchedEntityData.defineId(DryWindSpirit.class, EntityDataSerializers.INT);
	private static final EntityDataAccessor<Long> PHASE_STARTED = SynchedEntityData.defineId(DryWindSpirit.class, EntityDataSerializers.LONG);
	private static final EntityDataAccessor<Integer> PHASE_DURATION = SynchedEntityData.defineId(DryWindSpirit.class, EntityDataSerializers.INT);
	private static final EntityDataAccessor<String> MASTER = SynchedEntityData.defineId(DryWindSpirit.class, EntityDataSerializers.STRING);
	private static final EntityDataAccessor<Integer> HELPER_TINT = SynchedEntityData.defineId(DryWindSpirit.class, EntityDataSerializers.INT);
	private static final EntityDataAccessor<Boolean> SUMMONED = SynchedEntityData.defineId(DryWindSpirit.class, EntityDataSerializers.BOOLEAN);
	private static final EntityDataAccessor<Boolean> SECOND_PHASE = SynchedEntityData.defineId(DryWindSpirit.class, EntityDataSerializers.BOOLEAN);
	private static final EntityDataAccessor<Integer> ATTACK = SynchedEntityData.defineId(DryWindSpirit.class, EntityDataSerializers.INT);
	private static final ResourceKey<EntityType<?>> KEY = ResourceKey.create(Registries.ENTITY_TYPE, Veldar.id("dry_wind_spirit"));
	public static final EntityType<DryWindSpirit> TYPE = Registry.register(BuiltInRegistries.ENTITY_TYPE, KEY,
		EntityType.Builder.of(DryWindSpirit::new, MobCategory.MONSTER).sized(.8F, 2.15F).clientTrackingRange(8).build(KEY));

	private float strikeYaw;
	private Vec3 markedGround = Vec3.ZERO;
	private Vec3 axeOrigin = Vec3.ZERO;
	private Vec3 attackOrigin = Vec3.ZERO;
	private Vec3 waterAttackOrigin = Vec3.ZERO;
	private CaveMasterAttacks.@Nullable Plan cavePlan;
	private boolean rumbleRidgeNext;
	private boolean engaged;
	private boolean clampDamage;
	private int nextAttack;
	private final TowerSpiritAttacks tower = new TowerSpiritAttacks(this);
	private final StormPursuit storm = new StormPursuit(this);
	private boolean stormReturn;
	private Vec3 stormDashOrigin = Vec3.ZERO;
	private double stormDashRemaining;
	private final Set<UUID> thrustContacts = new HashSet<>();
	private Vec3 thrustEnd = Vec3.ZERO;
	// Keep the first wave tick as the encounter identity, including in saves from before refills.
	private long summonedAt = -1;
	private long nextSummonAt;
	private boolean helperExpected;
	private long phaseTwoStarted = -1;
	private long phaseTwoAttackEndedAt = -1;
	private final RelicAttacks relic = new RelicAttacks(this);
	private final ShrineTechniques technique = new ShrineTechniques(this);
	private long helperEpoch = -1;
	private long healReadyAt;
	private @Nullable UUID summoner;
	private ShrineTrials.@Nullable BossLink helperSite;

	private DryWindSpirit(EntityType<? extends DryWindSpirit> type, Level level) {
		super(type, level);
	}

	static void init() {
		FabricDefaultAttributeRegistry.register(TYPE, createMobAttributes()
			.add(Attributes.MAX_HEALTH, BOSS_MAX_HEALTH)
			.add(Attributes.MOVEMENT_SPEED, .26)
			.add(Attributes.ATTACK_DAMAGE, 7)
			.add(Attributes.KNOCKBACK_RESISTANCE, .55));
	}

	@Override
	protected void defineSynchedData(SynchedEntityData.Builder builder) {
		super.defineSynchedData(builder);
		builder.define(PHASE, Phase.WAITING.ordinal());
		builder.define(PHASE_STARTED, 0L);
		builder.define(PHASE_DURATION, 1);
		builder.define(MASTER, ShrineMasters.DRY_WIND.id().toString());
		builder.define(SUMMONED, false);
		builder.define(HELPER_TINT, -1);
		builder.define(SECOND_PHASE, false);
		builder.define(ATTACK, Attack.SWEEP.ordinal());
	}

	@Override
	protected void addAdditionalSaveData(ValueOutput output) {
		super.addAdditionalSaveData(output);
		output.store("SpiritMaster", Identifier.CODEC, masterId());
		output.putBoolean("SpiritEngaged", engaged);
		output.putBoolean("SpiritSecondPhase", secondPhase());
		output.putInt("SpiritNextAttack", nextAttack);
		if (phase() == Phase.TRANSITION) output.putLong("SpiritTransitionStart", phaseStarted());
		output.putLong("SpiritSummonedAt", summonedAt);
		if (!summoned()) {
			output.putLong("SpiritNextSummonAt", nextSummonAt);
			output.putBoolean("SpiritHelperExpected", helperExpected);
		}
		if (summoner != null) {
			output.store("SpiritSummoner", UUIDUtil.CODEC, summoner);
			output.putLong("SpiritHelperEpoch", helperEpoch);
			output.putLong("SpiritHealReadyAt", healReadyAt);
		}
		if (helperSite != null) output.store("SpiritHelperSite", ShrineTrials.BossLink.CODEC, helperSite);
		// Resume a threshold transition after load. Discard in-flight attacks to avoid replaying a strike.
	}

	@Override
	protected void readAdditionalSaveData(ValueInput input) {
		super.readAdditionalSaveData(input);
		entityData.set(MASTER, input.read("SpiritMaster", Identifier.CODEC).orElse(ShrineMasters.DRY_WIND.id()).toString());
		engaged = input.getBooleanOr("SpiritEngaged", false);
		summonedAt = input.getLongOr("SpiritSummonedAt", -1);
		nextSummonAt = input.getLongOr("SpiritNextSummonAt", summonedAt < 0 ? 0 : summonedAt + SUMMON_INTERVAL);
		helperExpected = input.getBooleanOr("SpiritHelperExpected", false);
		helperEpoch = input.getLongOr("SpiritHelperEpoch", summonedAt);
		healReadyAt = input.getLongOr("SpiritHealReadyAt", 0);
		summoner = input.read("SpiritSummoner", UUIDUtil.CODEC).orElse(null);
		helperSite = input.read("SpiritHelperSite", ShrineTrials.BossLink.CODEC).orElse(null);
		entityData.set(SUMMONED, summoner != null);
		if (summoned()) entityData.set(HELPER_TINT, helperTintForRole());
		relic.clear();
		// Earlier versions stored their configured maximum in vanilla entity attributes.
		int maximum = summoned() ? helperHealth() : BOSS_MAX_HEALTH;
		var maxHealth = getAttribute(Attributes.MAX_HEALTH);
		if (maxHealth.getBaseValue() != maximum) {
			float healthFraction = getHealth() / getMaxHealth();
			maxHealth.setBaseValue(maximum);
			setHealth(getMaxHealth() * healthFraction);
		}
		if (summoned()) getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(helperDamage());
		setInvisible(false);
		long now = level().getGameTime();
		phaseTwoStarted = now;
		var master = ShrineMasters.byId(masterId());
		boolean towerMaster = TowerSpiritAttacks.applies(master);
		boolean awakens = isDryWindBoss() || !summoned() && (hasArenaSecondPhase(master) || isCaveBoss()
			|| towerMaster || WaterShrineAttacks.hasSecondPhase(master));
		secondPhase(awakens && input.getBooleanOr("SpiritSecondPhase",
			(isDryWindBoss() || towerMaster) && getHealth() <= PHASE_THRESHOLD));
		if (engaged) phase(Phase.RECOVER, now, recoverTicks());
		if (master == ShrineMasters.STARFALL) setNoGravity(false);
		nextAttack = Math.floorMod(input.getIntOr("SpiritNextAttack", 0), ATTACKS.length);
		long transitionStart = input.getLongOr("SpiritTransitionStart", -1);
		int duration = transitionDuration();
		if (secondPhase() && transitionStart >= 0 && transitionStart <= now && now - transitionStart < duration) {
			phase(Phase.TRANSITION, transitionStart, duration);
		}
	}

	public Identifier masterId() {
		return Identifier.parse(entityData.get(MASTER));
	}

	@Override
	protected Component getTypeName() {
		var master = ShrineMasters.byId(masterId());
		if (isCaveBoss() || WaterShrineAttacks.hasSecondPhase(master)) {
			return Component.translatable(Masters.byId(master.id()).orElseThrow().nameKey());
		}
		return super.getTypeName();
	}

	public boolean summoned() {
		return entityData.get(SUMMONED);
	}

	public Phase phase() {
		return PHASES[entityData.get(PHASE)];
	}

	public long phaseStarted() {
		return entityData.get(PHASE_STARTED);
	}

	public int phaseDuration() {
		return entityData.get(PHASE_DURATION);
	}

	public Attack attack() {
		return ATTACKS[entityData.get(ATTACK)];
	}

	void attack(Attack attack) {
		entityData.set(ATTACK, attack.ordinal());
	}

	public boolean secondPhase() {
		return entityData.get(SECOND_PHASE);
	}

	void secondPhase(boolean awakened) {
		entityData.set(SECOND_PHASE, awakened);
	}

	private boolean isDryWindBoss() {
		return !summoned() && ShrineMasters.DRY_WIND.id().equals(masterId());
	}

	private boolean isCaveBoss() {
		return !summoned() && CaveMasterAttacks.applies(ShrineMasters.byId(masterId()));
	}

	private int transitionDuration() {
		if (isCaveBoss()) return CaveMasterAttacks.TRANSITION_TICKS;
		if (WaterShrineAttacks.hasSecondPhase(ShrineMasters.byId(masterId()))) return WaterShrineAttacks.TRANSITION_TICKS;
		return isDryWindBoss() ? TRANSITION_TICKS : ARENA_TRANSITION_TICKS;
	}

	boolean engaged() {
		return engaged;
	}

	void configure(ShrineMasters master, boolean helper) {
		entityData.set(MASTER, master.id().toString());
		entityData.set(SUMMONED, helper);
		getAttribute(Attributes.MAX_HEALTH).setBaseValue(helper ? helperHealth() : BOSS_MAX_HEALTH);
		getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(helper ? helperDamage() : master.damage);
		if (helper) {
			entityData.set(HELPER_TINT, helperTintForRole());
			getAttribute(Attributes.SCALE).setBaseValue(.58);
			getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(.29);
		}
		setHealth(getMaxHealth());
	}

	void adopt(ShrineMasters master, long now) {
		float healthFraction = getHealth() / getMaxHealth();
		configure(master, false);
		resumeMigratedFight(healthFraction, now);
	}

	void resumeMigratedFight(float healthFraction, long now) {
		setHealth(getMaxHealth() * healthFraction);
		secondPhase((isDryWindBoss() || TowerSpiritAttacks.applies(ShrineMasters.byId(masterId())))
			&& getHealth() <= PHASE_THRESHOLD);
		engaged = true;
		phase(Phase.RECOVER, now, recoverTicks());
	}

	void watch(ServerPlayer player) {
		face(yawTo(player));
	}

	void emerge(long now, ServerPlayer player) {
		engaged = true;
		face(yawTo(player));
		phase(Phase.EMERGE, now, EMERGE_TICKS);
	}

	void pauseRelic(long now) {
		relic.clear();
		technique.clearShieldReply();
		if (phase() == Phase.ARTIFACT || phase() == Phase.TECHNIQUE) phase(Phase.RECOVER, now, recoverTicks());
	}

	void suspend(long now) {
		pauseRelic(now);
		if (!summoned() && ShrineMasters.SNAKE_TONGUE.id().equals(masterId()) && level() instanceof ServerLevel level) {
			ShrineSnake.clear(level, this);
		}
		stormReturn = false;
		setTarget(null);
		storm.release(now);
		getNavigation().stop();
		setInvisible(false);
		if (phase() == Phase.CHANNEL) interruptHeal(now);
		if (phase() == Phase.WINDUP || phase() == Phase.STRIKE || phase() == Phase.SUMMON) {
			phase(Phase.RECOVER, now, recoverTicks());
		}
	}

	void returnHome(BlockPos arena, long now) {
		pauseRelic(now);
		if (phase() == Phase.SUMMON && !isDryWindBoss()) phase(Phase.RECOVER, now, recoverTicks());
		var master = ShrineMasters.byId(masterId());
		if ((isDryWindBoss() || hasArenaSecondPhase(master) || isCaveBoss() || TowerSpiritAttacks.applies(master)
				|| WaterShrineAttacks.hasSecondPhase(master))
				&& (phase() == Phase.WINDUP || phase() == Phase.STRIKE || stormReturn)) {
			stormReturn = false;
			setInvisible(false);
			phase(Phase.RECOVER, now, recoverTicks());
		}
		returnHome(arena);
	}

	private void returnHome(BlockPos arena) {
		snapTo(Vec3.atBottomCenterOf(arena));
		setDeltaMovement(Vec3.ZERO);
		getNavigation().stop();
	}

	void reset(BlockPos arena, long now) {
		returnHome(arena);
		suspend(now);
		engaged = false;
		nextSummonAt = 0;
		summonedAt = -1;
		helperExpected = false;
		phaseTwoStarted = -1;
		phaseTwoAttackEndedAt = -1;
		secondPhase(false);
		technique.reset();
		nextAttack = 0;
		attack(Attack.SWEEP);
		storm.reset();
		stormReturn = false;
		rumbleRidgeNext = false;
		setHealth(getMaxHealth());
		removeAllEffects();
		phase(Phase.WAITING, now, 1);
	}

	@Override
	public boolean hurtServer(ServerLevel level, DamageSource source, float amount) {
		if (isDryWindBoss()) {
			finishTransition(level.getGameTime());
			if (phase() == Phase.TRANSITION) return false;
			var direct = source.getDirectEntity();
			if (secondPhase() && (direct instanceof Arrow || direct instanceof SpectralArrow)) {
				level.sendParticles(ParticleTypes.CRIT, direct.getX(), direct.getY(), direct.getZ(),
					14, .22, .22, .22, .18);
				playSound(SoundEvents.SHIELD_BLOCK.value(), .9F, 1.45F);
				return false;
			}
		}
		float before = getHealth();
		boolean handled = super.hurtServer(level, source, amount);
		if (phase() == Phase.CHANNEL && getHealth() < before) interruptHeal(level.getGameTime());
		if (getHealth() < before && isAlive() && engaged && ShrineMasters.STORM_PETREL.id().equals(masterId())
				&& (source.getDirectEntity() instanceof Arrow || source.getDirectEntity() instanceof SpectralArrow)
				&& source.getEntity() instanceof ServerPlayer player) {
			storm.record(player, level.getGameTime());
		}
		return handled;
	}

	@Override
	protected void actuallyHurt(ServerLevel level, DamageSource source, float amount) {
		float before = getHealth();
		boolean crossesPhase = (isDryWindBoss() || !summoned() && TowerSpiritAttacks.applies(ShrineMasters.byId(masterId())))
			&& !secondPhase() && before > PHASE_THRESHOLD;
		if (!summoned() && before <= PHASE_THRESHOLD) amount *= .5F;
		clampDamage = crossesPhase;
		try {
			super.actuallyHurt(level, source, amount);
		} finally {
			clampDamage = false;
		}
		if (crossesPhase && getHealth() <= PHASE_THRESHOLD) beginTransition(level.getGameTime());
	}

	@Override
	protected float getDamageAfterMagicAbsorb(DamageSource source, float amount) {
		float reduced = super.getDamageAfterMagicAbsorb(source, amount);
		if (relic.transferRemaining() > 0 && secondPhase() && source.getEntity() instanceof ServerPlayer
				&& level() instanceof ServerLevel level) {
			// Vanilla spends absorption next. Share only the remaining hit, including any damage beyond current health.
			float healthDamage = reduced - getAbsorptionAmount();
			if (healthDamage > 0) return reduced - relic.transfer(level, source, healthDamage);
		}
		return reduced;
	}

	@Override
	public void setHealth(float health) {
		super.setHealth(clampDamage ? Math.max(PHASE_THRESHOLD, health) : health);
	}

	@Override
	public float getSecondsToDisableBlocking() {
		// Vanilla calls this after its authoritative shield angle and damage checks.
		if (phase() == Phase.STRIKE && isDryWindBoss() && attack() != Attack.SPIN) return 6F;
		return super.getSecondsToDisableBlocking();
	}

	private static boolean hasArenaSecondPhase(ShrineMasters master) {
		return master == ShrineMasters.WINDFALL || master == ShrineMasters.STORM_PETREL;
	}

	private void beginTransition(long now) {
		relic.clear();
		phaseTwoStarted = now;
		phaseTwoAttackEndedAt = -1;
		secondPhase(true);
		getNavigation().stop();
		setDeltaMovement(0, getDeltaMovement().y, 0);
		setInvisible(false);
		phase(Phase.TRANSITION, now, transitionDuration());
		var master = ShrineMasters.byId(masterId());
		if (master == ShrineMasters.STORM_PETREL) {
			playSound(SoundEvents.BREEZE_SHOOT, .85F, 1.15F);
		} else if (WaterShrineAttacks.hasSecondPhase(master)) {
			playSound(SoundEvents.AMETHYST_BLOCK_CHIME, 1.4F, master == ShrineMasters.LODESTAR ? .7F : 1.3F);
		} else {
			playSound(CaveMasterAttacks.applies(master) ? CaveMasterAttacks.cue(master) : SoundEvents.ANVIL_LAND, .85F, .75F);
		}
	}

	@Nullable UUID stormTarget() {
		return storm.target();
	}

	void fight(ServerLevel level, ServerPlayer target, List<ServerPlayer> players, long now) {
		var master = ShrineMasters.byId(masterId());
		boolean caveBoss = isCaveBoss();
		boolean waterMaster = WaterShrineAttacks.hasSecondPhase(master);
		if (!secondPhase() && (isDryWindBoss() && getHealth() <= PHASE_THRESHOLD
				|| (caveBoss || TowerSpiritAttacks.applies(master)) && getHealth() <= getMaxHealth() * .5F)) {
			beginTransition(now);
		}
		// Let a committed attack finish on its original rhythm before changing phases.
		if (!summoned() && hasArenaSecondPhase(master) && !secondPhase() && getHealth() <= PHASE_THRESHOLD
				&& (phase() == Phase.PURSUE || phase() == Phase.RECOVER)) {
			beginTransition(now);
		}
		if (waterMaster && !secondPhase() && getHealth() <= PHASE_THRESHOLD
				&& phase() != Phase.EMERGE && phase() != Phase.STRIKE) {
			beginTransition(now);
		}
		if (master == ShrineMasters.STORM_PETREL) target = storm.select(players, target, now);
		if (master == ShrineMasters.WINDFALL && (phase() == Phase.WINDUP || phase() == Phase.STRIKE)
				&& position().distanceToSqr(axeOrigin) > .25) {
			phase(Phase.RECOVER, now, relic.recovery(master, recoverTicks()));
		}
		long elapsed = now - phaseStarted();
		if (!summoned() && secondPhase()) {
			if (phaseTwoStarted < 0) phaseTwoStarted = now;
			observeHelperLoss(level, now);
			relic.tick(level, players, now, master);
		}
		switch (phase()) {
			case TRANSITION -> {
				if (elapsed % 5 == 0) {
					level.sendParticles(Mote.Shape.SPARK.of(master.color, 1.25F), getX(), getY() + .85, getZ(),
						8, .38, .72, .38, .025);
				}
			}
			case WAITING -> phase(Phase.PURSUE, now, pursuitTicks());
			case EMERGE -> {
				if (elapsed < EMERGE_TICKS && elapsed % 4 == 0) {
					var color = Mote.Shape.ASH.of(summoned() && helperRole() == ShrineMasters.DRY_WIND ? 0xbcecff
						: summoned() ? helperRole().color : master.color, 1.2F);
					level.sendParticles(color, getX(), getY() + .25 + 1.5 * elapsed / EMERGE_TICKS, getZ(), 12, .45, .2, .45, .02);
				}
				if (elapsed == 1) {
					playSound(summoned() && helperRole() != ShrineMasters.DRY_WIND
						? RelicAttacks.cue(helperRole()) : SoundEvents.WITHER_SKELETON_AMBIENT, 1.2F, .72F);
				}
				if (elapsed >= phaseDuration()) phase(Phase.PURSUE, now, pursuitTicks());
			}
			case PURSUE -> pursue(level, target, now, elapsed, master);
			case WINDUP -> {
				if (master == ShrineMasters.STORM_PETREL && stormWindupDisplaced()) {
					stormReturn = false;
					phase(Phase.RECOVER, now, recoverTicks());
					return;
				}
				if (master == ShrineMasters.WINDFALL || master == ShrineMasters.STORM_PETREL || isThrust()) {
					setDeltaMovement(0, getDeltaMovement().y, 0);
				}
				face(strikeYaw);
				if (master == ShrineMasters.NIGHT_HAG && cavePlan != null) {
					setInvisible(elapsed >= CaveMasterAttacks.HAG_HIDE_AT && elapsed < phaseDuration() - CaveMasterAttacks.HAG_REVEAL_BEFORE);
				}
				if (elapsed >= phaseDuration()) {
					setInvisible(false);
					phase(Phase.STRIKE, now, strikeTicks(master));
					attack(level, players, master, 0);
				} else if (elapsed % 5 == 0) {
					telegraph(level, master, false);
				}
			}
			case STRIKE -> {
				if (TowerSpiritAttacks.applies(master) || isThrust()) face(strikeYaw);
				if (master == ShrineMasters.GREAT_SERPENT && secondPhase() && elapsed == CaveMasterAttacks.CHAIN_BRANCH_TICK
						&& cavePlan != null && cavePlan.chain()) {
					var sideTarget = CaveMasterAttacks.sideTarget(this, players);
					if (sideTarget != null) {
						attackOrigin = position();
						strikeYaw = yawTo(sideTarget);
						face(strikeYaw);
						cavePlan = CaveMasterAttacks.sidePlan(this);
						phase(Phase.WINDUP, now, windup(master));
						telegraph(level, master, false);
						playSound(CaveMasterAttacks.cue(master), 1.2F, 1.15F);
						return;
					}
				}
				if (elapsed >= phaseDuration()) {
					if (master == ShrineMasters.EARTH_RUMBLE && cavePlan != null) {
						rumbleRidgeNext = !cavePlan.ridge();
					}
					boolean returning = master == ShrineMasters.STORM_PETREL && stormReturn;
					boolean turn = master == ShrineMasters.STORM_PETREL && secondPhase() && !returning;
					stormReturn = turn;
					if (secondPhase() && !summoned()) {
						phaseTwoAttackEndedAt = now;
						if (master == ShrineMasters.STORM_PETREL) relic.leaveTrail(level, stormDashOrigin, now);
					}
					int recovery = returning ? recoverTicks() : completedStrikeRecovery(master);
					phase(Phase.RECOVER, now, turn ? STORM_TURN_TICKS : relic.recovery(master, recovery));
				} else if (elapsed > 0) {
					attack(level, players, master, (int) elapsed);
				}
			}
			case RECOVER -> {
				if (elapsed >= phaseDuration() && !beginStormReturn(level, now)) {
					phase(Phase.PURSUE, now, nextPursuitTicks(master));
				}
			}
			case REST -> {
				if (elapsed >= phaseDuration()) phase(Phase.PURSUE, now, pursuitTicks());
			}
			case SUMMON -> {
				if (elapsed >= phaseDuration()) {
					nextSummonAt = now + (spawnHelpers(level, now) ? SUMMON_INTERVAL : SUMMON_TICKS);
					phaseTwoAttackEndedAt = -1;
					phase(Phase.PURSUE, now, 5);
				} else if (elapsed % 4 == 0) {
					showRitual(level, elapsed);
				}
			}
			case ARTIFACT -> {
				setDeltaMovement(0, getDeltaMovement().y, 0);
				if (elapsed >= phaseDuration()) {
					relic.resolve(level, players, now, master);
					phase(Phase.RECOVER, now, 14);
				}
			}
			case TECHNIQUE -> {
				if (master == ShrineMasters.STORM_PETREL && storm.target() != null) {
					phase(Phase.PURSUE, now, 0);
				} else if (technique.tick(level, players, elapsed, master)) {
					phase(Phase.RECOVER, now, ShrineTechniques.RECOVERY_TICKS);
				}
			}
			case CHANNEL -> { } // The helper tick owns the link and healing cadence.
		}
	}

	private boolean beginStormReturn(ServerLevel level, long now) {
		if (!stormReturn) return false;
		if (storm.target() != null) {
			stormReturn = false;
			return false;
		}
		float returnYaw = Mth.wrapDegrees(strikeYaw + 180);
		var direction = Vec3.directionFromRotation(0, returnYaw);
		double length = ShrineAttacks.safeDashLength(this, level, direction, ShrineAttacks.DASH_REACH);
		if (length < 2) {
			stormReturn = false;
			return false;
		}
		beginStormDash(level, now, returnYaw, position().add(direction.scale(length)), length);
		return true;
	}

	private void beginStormDash(ServerLevel level, long now, float yaw, Vec3 marked, double length) {
		strikeYaw = yaw;
		markedGround = marked;
		stormDashOrigin = position();
		stormDashRemaining = length;
		face(yaw);
		getNavigation().stop();
		setDeltaMovement(0, getDeltaMovement().y, 0);
		phase(Phase.WINDUP, now, windup(ShrineMasters.STORM_PETREL));
		telegraph(level, ShrineMasters.STORM_PETREL, false);
		playSound(SoundEvents.BREEZE_INHALE, 1.2F, stormReturn ? 1.25F : 1F);
	}

	private boolean stormWindupDisplaced() {
		var drift = position().subtract(stormDashOrigin);
		// Floor contact can settle feet vertically without changing the horizontal lane.
		return drift.horizontalDistanceSqr() > STORM_HORIZONTAL_DRIFT * STORM_HORIZONTAL_DRIFT
			|| Math.abs(drift.y) > STORM_VERTICAL_DRIFT;
	}

	Vec3 stormDashOrigin() {
		return stormDashOrigin;
	}

	double stormDashRemaining() {
		return stormDashRemaining;
	}

	void capStormDash(double length) {
		stormDashRemaining = Math.min(stormDashRemaining, length);
	}

	void consumeStormDash(double distance) {
		stormDashRemaining = Math.max(0, stormDashRemaining - distance);
	}

	private void pursue(ServerLevel level, ServerPlayer player, long now, long elapsed, ShrineMasters master) {
		getLookControl().setLookAt(player, 30F, 30F);
		int reach = summoned() ? 3 : ShrineAttacks.initiationRange(master);
		if (master == ShrineMasters.STORM_PETREL && storm.target() != null) reach = 6;
		if (TowerSpiritAttacks.applies(master)) reach = tower.initiationRange(master);
		boolean starfall = master == ShrineMasters.STARFALL;
		if (starfall && elapsed % 6 != 0) return;
		boolean canSee = hasLineOfSight(player);
		boolean plannedLeap = starfall && canSee && distanceToSqr(player) <= reach * reach
			&& tower.planLeap(level, player, yawTo(player), elapsed >= phaseDuration());
		if (elapsed >= phaseDuration() && secondPhase() && !summoned()) {
			boolean finishedOrdinaryAttack = phaseTwoAttackEndedAt >= 0 && now > phaseTwoAttackEndedAt;
			boolean ritualReady = isDryWindBoss() || storm.target() == null
				&& (finishedOrdinaryAttack || now - phaseTwoStarted >= FIRST_SUMMON_LIMIT);
			if (ritualReady && beginSummon(level, now)) return;
			if (master == ShrineMasters.WINDFALL && relic.waitForFlank(level)) return;
			if (finishedOrdinaryAttack && now - phaseTwoStarted >= 120
					&& (master != ShrineMasters.STORM_PETREL || storm.target() == null)
					&& technique.begin(level, player, now, master)) {
				phaseTwoAttackEndedAt = -1;
				return;
			}
			if (finishedOrdinaryAttack && relic.begin(level, player, now, master)) {
				phaseTwoAttackEndedAt = -1;
				getNavigation().stop();
				phase(Phase.ARTIFACT, now, RelicAttacks.WARNING_TICKS);
				return;
			}
		}
		if (elapsed >= phaseDuration() && canSee) {
			if (isDryWindBoss() && secondPhase()) reach = attackReach(ATTACKS[nextAttack]);
			if (distanceToSqr(player) <= reach * reach && (!starfall || plannedLeap)) {
				if (isDryWindBoss() && secondPhase()) {
					attack(ATTACKS[nextAttack]);
					nextAttack = (nextAttack + 1) % ATTACKS.length;
				}
				if (master == ShrineMasters.STORM_PETREL) {
					float yaw = yawTo(player);
					var direction = Vec3.directionFromRotation(0, yaw);
					double length = ShrineAttacks.safeDashLength(this, level, direction, ShrineAttacks.DASH_REACH);
					if (length > 0) {
						storm.release(now);
						beginStormDash(level, now, yaw, player.position(), length);
						return;
					}
					storm.navigate(player, now);
					return;
				}
				strikeYaw = yawTo(player);
				attackOrigin = position();
				markedGround = player.position();
				if (master == ShrineMasters.LODESTAR && distanceToSqr(player) <= 2.85 * 2.85
						&& Math.abs(player.getY() - attackOrigin.y) <= .8) {
					markedGround = attackOrigin;
				}
				if (master == ShrineMasters.SNAKE_TONGUE) waterAttackOrigin = position().add(0, 1.1, 0);
				if (CaveMasterAttacks.applies(master)) {
					cavePlan = CaveMasterAttacks.plan(this, level, master, rumbleRidgeNext);
					if (cavePlan == null) {
						getNavigation().moveTo(player, 1.05);
						return;
					}
					markedGround = cavePlan.markedGround();
				}
				face(strikeYaw);
				getNavigation().stop();
				if (master == ShrineMasters.WINDFALL) {
					axeOrigin = position();
					setDeltaMovement(0, getDeltaMovement().y, 0);
				}
				phase(Phase.WINDUP, now, relic.windup(master, windup(master)));
				telegraph(level, master, false);
				var sound = switch (master) {
					case EARTH_RUMBLE, GREAT_SERPENT, NIGHT_HAG -> CaveMasterAttacks.cue(master);
					case SNAKE_TONGUE -> SoundEvents.TRIDENT_THROW.value();
					case LODESTAR -> SoundEvents.AMETHYST_BLOCK_CHIME;
					default -> switch (attack()) {
						case SWEEP -> SoundEvents.WITHER_SKELETON_AMBIENT;
						case SPIN -> SoundEvents.BREEZE_WIND_CHARGE_BURST.value();
						case THRUST -> SoundEvents.TRIDENT_THROW.value();
					};
				};
				playSound(sound, 1.2F, attack() == Attack.SPIN ? .72F : 1.15F);
				return;
			}
		}
		if (master == ShrineMasters.STORM_PETREL) {
			storm.navigate(player, now);
		} else if (plannedLeap) {
			getNavigation().stop();
		} else if (elapsed % 6 == 0) {
			if (summoned() && helperRole() != ShrineMasters.DRY_WIND) {
				navigateHelper(player, now);
				return;
			}
			getNavigation().moveTo(player, secondPhase() || (!summoned() && getHealth() <= getMaxHealth() * .5F) ? 1.23 : 1.05);
		}
	}

	private int windup(ShrineMasters master) {
		if (summoned()) return HELPER_WINDUP_TICKS;
		return switch (master) {
			case DRY_WIND -> switch (attack()) {
				case SWEEP -> secondPhase() ? 21 : WINDUP_TICKS;
				case SPIN -> 27;
				case THRUST -> 20;
			};
			case WINDFALL -> secondPhase() ? 25 : 32;
			case IRON_HEART -> secondPhase() ? 26 : 30;
			case STARFALL -> secondPhase() ? 32 : 28;
			case SNAKE_TONGUE -> 28;
			case LODESTAR -> 32;
			case GREAT_SERPENT, EARTH_RUMBLE, NIGHT_HAG -> cavePlan == null
				? CaveMasterAttacks.windupTicks(master) : cavePlan.windupTicks(master);
			default -> 26;
		};
	}

	private int pursuitTicks() {
		if (summoned()) return HELPER_PURSUIT_TICKS;
		return isDryWindBoss() ? DRY_WIND_PURSUIT_TICKS : INITIAL_PURSUIT_TICKS;
	}

	private int strikeTicks(ShrineMasters master) {
		if (CaveMasterAttacks.applies(master)) {
			return cavePlan == null ? CaveMasterAttacks.strikeTicks(master, secondPhase()) : cavePlan.strikeTicks(master, secondPhase());
		}
		if (isDryWindBoss() && attack() == Attack.SPIN) return SPIN_STRIKE_TICKS;
		if (isThrust()) return THRUST_STRIKE_TICKS;
		if (TowerSpiritAttacks.applies(master)) return tower.strikeTicks(master);
		if (WaterShrineAttacks.hasSecondPhase(master)) return WaterShrineAttacks.strikeTicks(master, secondPhase());
		return relic.strikeDuration(master, ShrineAttacks.strikeTicks(master));
	}

	private int nextPursuitTicks(ShrineMasters master) {
		return switch (master) {
			case WINDFALL, STORM_PETREL, IRON_HEART, GREAT_SERPENT, EARTH_RUMBLE,
				NIGHT_HAG, SNAKE_TONGUE, LODESTAR -> 3;
			default -> pursuitTicks();
		};
	}

	private int completedStrikeRecovery(ShrineMasters master) {
		return switch (master) {
			case WINDFALL, IRON_HEART -> 14;
			case STORM_PETREL, NIGHT_HAG -> 16;
			case GREAT_SERPENT -> cavePlan != null && !cavePlan.chain() ? 17 : 13;
			case EARTH_RUMBLE, SNAKE_TONGUE, LODESTAR -> 18;
			default -> recoverTicks();
		};
	}

	private int recoverTicks() {
		if (summoned()) return HELPER_RECOVER_TICKS;
		var master = ShrineMasters.byId(masterId());
		if (CaveMasterAttacks.applies(master)) return CaveMasterAttacks.recoverTicks(master);
		return switch (master) {
			case DRY_WIND -> isThrust() ? THRUST_RECOVER_TICKS : DRY_WIND_RECOVER_TICKS;
			case SNAKE_TONGUE -> secondPhase() ? 34 : 30;
			case LODESTAR -> 36;
			default -> RECOVER_TICKS;
		};
	}

	boolean guards(LivingEntity attacker) {
		if (phase() != Phase.WINDUP || ShrineMasters.byId(masterId()) != ShrineMasters.IRON_HEART) return false;
		var offset = attacker.position().subtract(position());
		return offset.dot(forward()) >= .55 * Math.sqrt(offset.horizontalDistanceSqr());
	}

	private void attack(ServerLevel level, List<ServerPlayer> players, ShrineMasters master, int elapsed) {
		if (isThrust()) {
			advanceThrust(level, players, elapsed);
		} else if (master == ShrineMasters.DRY_WIND) {
			boolean impact = elapsed == 0
				|| (attack() == Attack.SPIN && (elapsed == SPIN_WAVE_INTERVAL || elapsed == 2 * SPIN_WAVE_INTERVAL));
			if (impact) {
				telegraph(level, master, true);
				playSound(summoned() && helperRole() != ShrineMasters.DRY_WIND
					? RelicAttacks.cue(helperRole()) : SoundEvents.BREEZE_SHOOT, 1.15F, switch (attack()) {
					case SWEEP -> .7F;
					case SPIN -> .5F;
					case THRUST -> 1.2F;
				});
				for (var player : players) {
					var difference = player.position().subtract(position());
					if (hitShape(difference, forward(), attack(), summoned())) {
						boolean hit = hit(level, player, dryWindDamage());
						if (hit && isDryWindBoss() && secondPhase() && attack() == Attack.SWEEP) {
							relic.mark(player, phaseStarted());
						} else if (hit && summoned() && helperRole() == ShrineMasters.SNAKE_TONGUE
								&& level.getEntity(summoner) instanceof DryWindSpirit owner) {
							owner.relic.markForBolt(player, phaseStarted());
						}
					}
				}
			}
			if (elapsed == 3 && attack() == Attack.SWEEP) telegraph(level, master, true);
		} else if (CaveMasterAttacks.applies(master)) {
			if (cavePlan != null) cavePlan.strike(this, level, players, master, elapsed);
		} else if (TowerSpiritAttacks.applies(master)) {
			tower.strike(level, players, master, elapsed);
		} else {
			ShrineAttacks.strike(this, level, players, master, elapsed);
		}
	}

	private boolean isThrust() {
		return isDryWindBoss() && attack() == Attack.THRUST;
	}

	private void advanceThrust(ServerLevel level, List<ServerPlayer> players, int elapsed) {
		long now = phaseStarted() + elapsed;
		setDeltaMovement(0, getDeltaMovement().y, 0);
		var origin = position();
		if (elapsed == 0) {
			thrustContacts.clear();
			playSound(SoundEvents.BREEZE_SHOOT, 1.15F, 1.2F);
		} else if (origin.subtract(thrustEnd).horizontalDistanceSqr() > .01) {
			phase(Phase.RECOVER, now, THRUST_RECOVER_TICKS);
			return;
		}
		var direction = forward();
		double safe = ShrineAttacks.safeDashLength(this, level, direction, THRUST_STEP);
		if (safe > 0) move(MoverType.SELF, direction.scale(safe));
		thrustEnd = position();
		double traveled = thrustEnd.subtract(origin).dot(direction);
		if (traveled > 1.0E-6) {
			level.sendParticles(ASH, getX(), getY() + .6, getZ(), 5, .25, .25, .25, .01);
			var damage = new ThrustDamage(this, origin);
			for (var player : players) {
				if (touchesThrust(player.position().subtract(origin), direction, traveled)
						&& hasLineOfSight(player) && thrustContacts.add(player.getUUID())) {
					player.hurtServer(level, damage, dryWindDamage());
				}
			}
		}
		if (traveled + 1.0E-6 < THRUST_STEP) phase(Phase.RECOVER, now, THRUST_RECOVER_TICKS);
	}

	// A defender blocks against the approaching spirit, even when the stride carries it past them.
	private static final class ThrustDamage extends DamageSource {
		private final Vec3 origin;

		ThrustDamage(DryWindSpirit spirit, Vec3 origin) {
			super(spirit.damageSources().mobAttack(spirit).typeHolder(), spirit);
			this.origin = origin;
		}

		@Override
		public Vec3 getSourcePosition() {
			return origin;
		}

		@Override
		public Vec3 sourcePositionRaw() {
			return origin;
		}
	}

	private static boolean touchesThrust(Vec3 difference, Vec3 direction, double distance) {
		double along = difference.dot(direction);
		double across = difference.x * direction.z - difference.z * direction.x;
		// Treat the swept body and blade as a lane, with a short allowance for player width.
		return Math.abs(difference.y) <= 1.8 && along >= -.35 && along <= distance + .35
			&& Math.abs(across) <= THRUST_HALF_WIDTH;
	}

	static boolean hitShape(Vec3 difference, Vec3 forward, Attack attack, boolean helper) {
		if (Math.abs(difference.y) > 1.8) return false;
		return switch (attack) {
			case SWEEP -> helper
				? difference.horizontalDistanceSqr() <= 3.2 * 3.2
					&& difference.dot(forward) >= Math.cos(HELPER_HALF_ANGLE) * Math.sqrt(difference.horizontalDistanceSqr())
				: insideSector(difference, forward);
			case SPIN -> difference.horizontalDistanceSqr() <= SPIN_REACH * SPIN_REACH;
			case THRUST -> touchesThrust(difference, forward, THRUST_REACH);
		};
	}

	private static int attackReach(Attack attack) {
		return switch (attack) {
			case SWEEP, SPIN -> 4;
			case THRUST -> (int) THRUST_REACH;
		};
	}

	static boolean insideSector(Vec3 difference, Vec3 forward) {
		double horizontal = difference.horizontalDistanceSqr();
		return horizontal <= REACH * REACH && difference.dot(forward) >= MIN_DOT * Math.sqrt(horizontal);
	}

	private float dryWindDamage() {
		if (summoned()) return (float) getAttributeValue(Attributes.ATTACK_DAMAGE);
		return switch (attack()) {
			case SWEEP -> 25F;
			case SPIN -> 9F;
			case THRUST -> 30F;
		};
	}

	void hit(ServerLevel level, ServerPlayer player) {
		hit(level, player, (float) getAttributeValue(Attributes.ATTACK_DAMAGE));
	}

	private boolean hit(ServerLevel level, ServerPlayer player, float damage) {
		if (!hasLineOfSight(player)) return false;
		float before = player.getHealth() + player.getAbsorptionAmount();
		player.hurtServer(level, level.damageSources().mobAttack(this), damage);
		return player.getHealth() + player.getAbsorptionAmount() < before;
	}

	Vec3 forward() {
		return Vec3.directionFromRotation(0, strikeYaw);
	}

	float strikeYaw() {
		return strikeYaw;
	}

	Vec3 attackOrigin() {
		return attackOrigin;
	}

	Vec3 waterAttackOrigin() {
		return waterAttackOrigin;
	}

	Vec3 markedGround() {
		return markedGround;
	}

	private void telegraph(ServerLevel level, ShrineMasters master, boolean fill) {
		var particle = summoned() && helperRole() != ShrineMasters.DRY_WIND
			? RelicAttacks.roleMote(helperRole()) : fill ? ASH : Mote.Shape.CINDER.of(master.color, 1.15F);
		if (CaveMasterAttacks.applies(master)) {
			if (cavePlan != null) cavePlan.telegraph(this, level, master);
			return;
		}
		if (TowerSpiritAttacks.applies(master)) {
			tower.telegraph(level, master, particle);
			return;
		}
		if (master != ShrineMasters.DRY_WIND) {
			ShrineAttacks.telegraph(this, level, master, particle);
			return;
		}
		if (attack() == Attack.SPIN) return;
		if (isThrust()) {
			var direction = forward();
			var sideways = new Vec3(-direction.z, 0, direction.x).scale(THRUST_HALF_WIDTH);
			double safe = ShrineAttacks.safeDashLength(this, level, direction, THRUST_REACH);
			for (double distance = .5; distance < safe; distance += .75) {
				var point = position().add(direction.scale(distance));
				show(level, particle, point.add(sideways));
				show(level, particle, point.subtract(sideways));
			}
			if (safe > 0) show(level, particle, position().add(direction.scale(safe)));
			return;
		}
		float halfAngleDegrees = (float) Math.toDegrees(summoned() ? HELPER_HALF_ANGLE : HALF_ANGLE);
		double reach = summoned() ? 3.2 : REACH;
		for (int i = -4; i <= 4; i++) {
			var ray = Vec3.directionFromRotation(0, strikeYaw + i * halfAngleDegrees / 4);
			show(level, particle, position().add(ray.scale(reach)));
			if (fill || Math.abs(i) == 4) {
				for (int distance = 1; distance < reach; distance++) show(level, particle, position().add(ray.scale(distance)));
			}
		}
	}

	private void showRitual(ServerLevel level, long elapsed) {
		int color = isDryWindBoss() ? 0x9bdcff : ShrineMasters.byId(masterId()).color;
		var flame = Mote.Shape.WISP.of(color, 1.5F);
		for (int i = 0; i < 10; i++) {
			double angle = i * Math.PI / 5 + elapsed * .18;
			show(level, flame, position().add(2.4 * Math.cos(angle), elapsed * .035, 2.4 * Math.sin(angle)));
		}
	}

	static void show(ServerLevel level, Mote particle, Vec3 point) {
		level.sendParticles(particle, point.x, point.y + .25, point.z, 1, .07, .12, .07, .01);
	}

	private boolean beginSummon(ServerLevel level, long now) {
		if (now < nextSummonAt || !isDryWindBoss() && helperExpected) return false;
		var link = getAttached(ShrineTrials.BOSS);
		if (link == null || !ShrineTrials.arenaEntitiesLoaded(level, link)) return false;
		if (activeHelpers(level, link).size() >= helperLimit()) {
			nextSummonAt = now + SUMMON_INTERVAL;
			return false;
		}
		getNavigation().stop();
		phase(Phase.SUMMON, now, SUMMON_TICKS);
		showRitual(level, 0);
		var master = ShrineMasters.byId(masterId());
		playSound(isDryWindBoss() ? SoundEvents.BLAZE_AMBIENT : RelicAttacks.cue(master), 1.4F, .68F);
		return true;
	}

	void shieldLinkBroken(long now) {
		technique.armShieldReply(now);
	}

	Vec3 techniqueOrigin() {
		return technique.origin();
	}

	Vec3 techniqueDirection() {
		return technique.direction();
	}

	List<Vec3> artifactPoints() {
		return relic.points();
	}

	float helperTransferRemaining() {
		return relic.transferRemaining();
	}

	public int helperTint() {
		return entityData.get(HELPER_TINT);
	}

	ShrineMasters helperRole() {
		return helperSite == null ? ShrineMasters.DRY_WIND : ShrineMasters.byId(helperSite.master());
	}

	private int helperTintForRole() {
		return helperRole() == ShrineMasters.DRY_WIND ? -1 : 0xff000000 | helperRole().color;
	}

	private int helperHealth() {
		return helperRole() == ShrineMasters.DRY_WIND ? HELPER_MAX_HEALTH : ARENA_HELPER_HEALTH;
	}

	private float helperDamage() {
		return helperRole() == ShrineMasters.DRY_WIND ? HELPER_DAMAGE : ARENA_HELPER_DAMAGE;
	}

	private int helperLimit() {
		return isDryWindBoss() ? MAX_HELPERS : 1;
	}

	private void observeHelperLoss(ServerLevel level, long now) {
		if (isDryWindBoss() || !helperExpected) return;
		var link = getAttached(ShrineTrials.BOSS);
		if (link != null && ShrineTrials.arenaEntitiesLoaded(level, link) && activeHelpers(level, link).isEmpty()) {
			helperExpected = false;
			nextSummonAt = now + SUMMON_INTERVAL;
		}
	}

	@Nullable DryWindSpirit relicHelper(ServerLevel level) {
		var link = getAttached(ShrineTrials.BOSS);
		if (link == null || !helperExpected) return null;
		return activeHelpers(level, link).stream().findFirst().orElse(null);
	}

	private void navigateHelper(ServerPlayer target, long now) {
		if (helperSite == null || !(level() instanceof ServerLevel level)
				|| !(level.getEntity(summoner) instanceof DryWindSpirit owner)) return;
		var navigation = getNavigation();
		var path = navigation.createPath(target, 0);
		if (helperRole() == ShrineMasters.WINDFALL) {
			var toward = target.position().subtract(owner.position()).multiply(1, 0, 1).normalize();
			var lateral = new Vec3(-toward.z, 0, toward.x);
			var difference = position().subtract(target.position());
			double side = Math.copySign(1, difference.dot(lateral));
			if (Math.abs(difference.dot(lateral)) < 1.4 && difference.horizontalDistanceSqr() > 9) {
				var flank = BlockPos.containing(target.position().add(lateral.scale(side * 2.5)));
				if (ShrineTrials.inArena(Vec3.atBottomCenterOf(flank), helperSite)) {
					var approach = navigation.createPath(flank, 0);
					if (approach != null && approach.canReach()) path = approach;
				}
			}
		}
		if (path == null) return;
		for (int index = 0; index < path.getNodeCount(); index++) {
			if (!ShrineTrials.inArena(Vec3.atBottomCenterOf(path.getNodePos(index)), helperSite)) {
				navigation.stop();
				return;
			}
		}
		double speed = 1.05;
		if (helperRole() == ShrineMasters.STORM_PETREL && owner.relic.onTrail(position(), now)) speed = 1.45;
		navigation.moveTo(path, speed);
	}

	private List<DryWindSpirit> activeHelpers(ServerLevel level, ShrineTrials.BossLink link) {
		return level.getEntitiesOfClass(DryWindSpirit.class, new AABB(link.arena()).inflate(ShrineTrials.arenaRadius(link)),
			helper -> helper.isAlive() && getUUID().equals(helper.summoner) && helper.helperEpoch == summonedAt
				&& ShrineTrials.inArena(helper, link));
	}

	private boolean spawnHelpers(ServerLevel level, long now) {
		var link = getAttached(ShrineTrials.BOSS);
		if (link == null || !ShrineTrials.arenaEntitiesLoaded(level, link)) return false;
		var occupied = new ArrayList<>(activeHelpers(level, link).stream().map(DryWindSpirit::position).toList());
		if (occupied.size() >= helperLimit()) return true;
		long epoch = summonedAt < 0 ? now : summonedAt;
		var lateral = new Vec3(-forward().z, 0, forward().x);
		var inward = Vec3.atBottomCenterOf(link.arena()).subtract(position()).multiply(1, 0, 1).normalize();
		var tangent = new Vec3(-inward.z, 0, inward.x);
		for (int side : new int[]{-1, 1}) {
			if (occupied.size() >= helperLimit()) break;
			var helper = TYPE.create(level, EntitySpawnReason.EVENT);
			if (helper == null) continue;
			helper.helperSite = link;
			helper.configure(ShrineMasters.DRY_WIND, true);
			helper.summoner = getUUID();
			helper.summonedAt = now;
			helper.helperEpoch = epoch;
			helper.setPersistenceRequired();
			helper.phase(Phase.EMERGE, now, 16);
			var offsets = List.of(lateral.scale(side * 2.7), lateral.scale(side * 1.5),
				inward.scale(2.4).add(tangent.scale(side * 1.5)),
				inward.scale(3.6).add(tangent.scale(side * 1.5)),
				inward.scale(side == -1 ? 2 : 3.8));
			var spot = spawnHelper(level, helper, link, offsets.stream().map(position()::add).toList(), occupied);
			if (spot == null) {
				var centre = Vec3.atBottomCenterOf(link.arena());
				var fallback = new ArrayList<Vec3>();
				for (int ring = 2; ring <= 4; ring++) {
					for (int angle = 0; angle < 360; angle += 45) {
						fallback.add(centre.add(Vec3.directionFromRotation(0, angle).scale(ring)));
					}
				}
				spot = spawnHelper(level, helper, link, fallback, occupied);
			}
			if (spot != null) {
				summonedAt = epoch;
				helperExpected = true;
				occupied.add(spot);
			}
		}
		return occupied.size() == helperLimit();
	}

	private @Nullable Vec3 spawnHelper(ServerLevel level, DryWindSpirit helper, ShrineTrials.BossLink link,
			List<Vec3> candidates, List<Vec3> occupied) {
		for (var candidate : candidates) {
			for (int adjustment : new int[]{0, 1, -1}) {
				var spot = candidate.add(0, adjustment, 0);
				var feet = BlockPos.containing(spot);
				var floor = feet.below();
				if (position().distanceToSqr(spot) < 1 || occupied.stream().anyMatch(existing -> existing.distanceToSqr(spot) < 1)
						|| !ShrineTrials.inArena(spot, link) || !level.isPositionEntityTicking(feet)
						|| !level.getBlockState(floor).isCollisionShapeFullBlock(level, floor)
						|| !level.getFluidState(feet).isEmpty()) continue;
				helper.snapTo(spot);
				if (level.noCollision(helper) && level.addFreshEntity(helper)) return spot;
			}
		}
		return null;
	}

	@Override
	public void push(Entity other) {
		if (other instanceof DryWindSpirit spirit && (isArenaHelperOf(spirit) || spirit.isArenaHelperOf(this))) return;
		super.push(other);
	}

	private boolean isArenaHelperOf(DryWindSpirit owner) {
		return owner.getUUID().equals(summoner) && helperRole() != ShrineMasters.DRY_WIND;
	}

	@Override
	public void tick() {
		super.tick();
		if (!isAlive() || !(level() instanceof ServerLevel level)) return;
		finishTransition(level.getGameTime());
		if (summoner != null) tickHelper(level);
	}

	private void finishTransition(long now) {
		if (phase() == Phase.TRANSITION && now - phaseStarted() >= phaseDuration()) {
			phase(Phase.REST, now, isDryWindBoss() ? 7 : 14);
		}
	}

	private void tickHelper(ServerLevel level) {
		long now = level.getGameTime();
		if (level.getDifficulty() == Difficulty.PEACEFUL || helperSite == null
				|| !ShrineTrials.inArena(this, helperSite)
				|| ShrineTrialData.get(level).attempt(helperSite.site()).filter(attempt -> attempt.boss().equals(summoner)).isEmpty()) {
			discard();
			return;
		}
		var parent = level.getEntityInAnyDimension(summoner);
		if (!(parent instanceof DryWindSpirit owner) || owner.level() != level) {
			suspend(now);
			return;
		}
		var link = owner.getAttached(ShrineTrials.BOSS);
		if (!owner.isAlive() || !owner.engaged() || !owner.secondPhase() || owner.summonedAt != helperEpoch
				|| !helperSite.equals(link)) {
			discard();
			return;
		}
		var players = ShrineTrials.participants(level, link);
		if (players.isEmpty()) {
			suspend(now);
			return;
		}
		boolean dryWind = owner.isDryWindBoss();
		boolean holding = !dryWind && owner.relic.holdHelper(this, owner.phase());
		boolean canHeal = !holding && owner.getHealth() < owner.getMaxHealth()
			&& distanceToSqr(owner) <= HELPER_HEAL_RANGE * HELPER_HEAL_RANGE && hasLineOfSight(owner)
			&& (dryWind || ShrineTrials.inArena(owner, link)
				&& level.clipIncludingBorder(new ClipContext(
					position().add(0, getBbHeight() * .65, 0), owner.position().add(0, owner.getBbHeight() * .65, 0),
					ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this
				)).getType() == HitResult.Type.MISS);
		if (phase() == Phase.CHANNEL) {
			if (!canHeal) interruptHeal(now);
			else {
				channelHeal(level, owner, now);
				if (!dryWind && now - phaseStarted() >= phaseDuration()) interruptHeal(now);
			}
			return;
		}
		if ((phase() == Phase.PURSUE || phase() == Phase.WAITING) && holding) {
			getNavigation().stop();
			return;
		}
		boolean betweenAttacks = phase() == Phase.PURSUE || phase() == Phase.RECOVER || phase() == Phase.WAITING;
		int minimumAge = dryWind ? HELPER_HEAL_AGE : ARENA_HELPER_HEAL_AGE;
		if (betweenAttacks && canHeal && now >= Math.max(summonedAt + minimumAge, healReadyAt)) {
			// Loading discards the beam but keeps its deadline. Live interruptions reset it from the break tick.
			if (!dryWind) healReadyAt = now + ARENA_HELPER_HEAL_TICKS + ARENA_HELPER_HEAL_RETRY;
			phase(Phase.CHANNEL, now, dryWind ? HELPER_HEAL_PERIOD : ARENA_HELPER_HEAL_TICKS);
			channelHeal(level, owner, now);
			return;
		}
		if (!dryWind && now % 8 == 0) {
			show(level, Mote.Shape.WISP.of(helperRole().color, .85F), position().add(0, .6, 0));
		}
		var nearest = players.stream().min(java.util.Comparator.comparingDouble(this::distanceToSqr)).orElseThrow();
		var locked = owner.stormTarget();
		if (locked != null && helperRole() == ShrineMasters.STORM_PETREL) {
			nearest = players.stream().filter(player -> locked.equals(player.getUUID())).findFirst().orElse(nearest);
		}
		fight(level, nearest, players, now);
	}

	private void interruptHeal(long now) {
		healReadyAt = now + (helperRole() == ShrineMasters.DRY_WIND ? HELPER_HEAL_RETRY : ARENA_HELPER_HEAL_RETRY);
		phase(Phase.RECOVER, now, HELPER_RECOVER_TICKS);
	}

	private void channelHeal(ServerLevel level, DryWindSpirit owner, long now) {
		getNavigation().stop();
		setDeltaMovement(0, getDeltaMovement().y, 0);
		face(yawTo(owner));
		long elapsed = now - phaseStarted();
		if (elapsed > 0 && elapsed % HELPER_HEAL_PERIOD == 0) owner.heal(1);
		if (elapsed % 2 != 0) return;
		var start = position().add(0, getBbHeight() * .65, 0);
		var end = owner.position().add(0, owner.getBbHeight() * .65, 0);
		var accent = owner.isDryWindBoss() ? BEAM_BLUE : Mote.Shape.ETHER_BOLT.of(helperRole().color, 1.55F);
		int points = Math.max(1, (int) Math.ceil(start.distanceTo(end) / .16));
		for (int i = 0; i <= points; i++) {
			var point = start.lerp(end, (double) i / points);
			var mote = (i + elapsed / 2) % 4 == 0 ? accent : BEAM_WHITE;
			level.sendParticles(mote, point.x, point.y, point.z, 0, 0, 0, 0, 0);
		}
	}

	private float yawTo(LivingEntity player) {
		return (float) (Mth.atan2(player.getZ() - getZ(), player.getX() - getX()) * (180 / Math.PI)) - 90F;
	}

	void face(float yaw) {
		setYRot(yaw);
		setYHeadRot(yaw);
		setYBodyRot(yaw);
	}

	void phase(Phase phase, long now, int duration) {
		if (phase != Phase.WINDUP && phase != Phase.STRIKE) {
			cavePlan = null;
			tower.cancel();
		}
		entityData.set(PHASE_STARTED, now);
		entityData.set(PHASE_DURATION, duration);
		entityData.set(PHASE, phase.ordinal());
	}
}
