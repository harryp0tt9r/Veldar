package dev.veldar.shrine;

import java.util.List;
import java.util.UUID;

import dev.veldar.Veldar;
import dev.veldar.fx.Mote;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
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
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

public final class DryWindSpirit extends PathfinderMob {
	public enum Phase { EMERGE, PURSUE, WINDUP, STRIKE, RECOVER, WAITING, SUMMON }

	private static final Phase[] PHASES = Phase.values();
	public static final int EMERGE_TICKS = 32;
	public static final int WINDUP_TICKS = 30;
	public static final int STRIKE_TICKS = 6;
	public static final int RECOVER_TICKS = 26;
	public static final int SUMMON_TICKS = 30;
	static final int SUMMON_LIFETIME = 300;
	private static final int INITIAL_PURSUIT_TICKS = 12;
	static final double REACH = 5.5;
	static final double HALF_ANGLE = Math.PI / 6;
	private static final double MIN_DOT = Math.cos(HALF_ANGLE);
	private static final Mote ASH = Mote.Shape.ASH.of(0xb4b0a4, 1.4F);

	private static final EntityDataAccessor<Integer> PHASE = SynchedEntityData.defineId(DryWindSpirit.class, EntityDataSerializers.INT);
	private static final EntityDataAccessor<Long> PHASE_STARTED = SynchedEntityData.defineId(DryWindSpirit.class, EntityDataSerializers.LONG);
	private static final EntityDataAccessor<Integer> PHASE_DURATION = SynchedEntityData.defineId(DryWindSpirit.class, EntityDataSerializers.INT);
	private static final EntityDataAccessor<String> MASTER = SynchedEntityData.defineId(DryWindSpirit.class, EntityDataSerializers.STRING);
	private static final EntityDataAccessor<Boolean> SUMMONED = SynchedEntityData.defineId(DryWindSpirit.class, EntityDataSerializers.BOOLEAN);
	private static final ResourceKey<EntityType<?>> KEY = ResourceKey.create(Registries.ENTITY_TYPE, Veldar.id("dry_wind_spirit"));
	public static final EntityType<DryWindSpirit> TYPE = Registry.register(BuiltInRegistries.ENTITY_TYPE, KEY,
		EntityType.Builder.of(DryWindSpirit::new, MobCategory.MONSTER).sized(.8F, 2.15F).clientTrackingRange(8).build(KEY));

	private float strikeYaw;
	private Vec3 markedGround = Vec3.ZERO;
	private boolean engaged;
	private boolean ritualAttempted;
	private long summonedAt = -1;
	private @Nullable UUID summoner;
	private ShrineTrials.@Nullable BossLink helperSite;

	private DryWindSpirit(EntityType<? extends DryWindSpirit> type, Level level) {
		super(type, level);
	}

	static void init() {
		FabricDefaultAttributeRegistry.register(TYPE, createMobAttributes()
			.add(Attributes.MAX_HEALTH, 100)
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
	}

	@Override
	protected void addAdditionalSaveData(ValueOutput output) {
		super.addAdditionalSaveData(output);
		output.store("SpiritMaster", Identifier.CODEC, masterId());
		output.putBoolean("SpiritEngaged", engaged);
		output.putLong("SpiritSummonedAt", summonedAt);
		output.putBoolean("SpiritRitualAttempted", ritualAttempted);
		if (summoner != null) output.store("SpiritSummoner", UUIDUtil.CODEC, summoner);
		if (helperSite != null) output.store("SpiritHelperSite", ShrineTrials.BossLink.CODEC, helperSite);
		// In-flight attacks never repeat from a save. Health, the master and the helper wave do persist.
	}

	@Override
	protected void readAdditionalSaveData(ValueInput input) {
		super.readAdditionalSaveData(input);
		entityData.set(MASTER, input.read("SpiritMaster", Identifier.CODEC).orElse(ShrineMasters.DRY_WIND.id()).toString());
		engaged = input.getBooleanOr("SpiritEngaged", false);
		summonedAt = input.getLongOr("SpiritSummonedAt", -1);
		ritualAttempted = input.getBooleanOr("SpiritRitualAttempted", summonedAt >= 0);
		summoner = input.read("SpiritSummoner", UUIDUtil.CODEC).orElse(null);
		helperSite = input.read("SpiritHelperSite", ShrineTrials.BossLink.CODEC).orElse(null);
		entityData.set(SUMMONED, summoner != null);
		setInvisible(false);
		if (engaged) phase(Phase.RECOVER, level().getGameTime(), RECOVER_TICKS);
	}

	public Identifier masterId() {
		return Identifier.parse(entityData.get(MASTER));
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

	boolean engaged() {
		return engaged;
	}

	void configure(ShrineMasters master, boolean helper) {
		entityData.set(MASTER, master.id().toString());
		entityData.set(SUMMONED, helper);
		getAttribute(Attributes.MAX_HEALTH).setBaseValue(helper ? 10 : master.health);
		getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(helper ? 3 : master.damage);
		if (helper) {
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
		engaged = true;
		phase(Phase.RECOVER, now, RECOVER_TICKS);
	}

	void watch(ServerPlayer player) {
		face(yawTo(player));
	}

	void emerge(long now, ServerPlayer player) {
		engaged = true;
		face(yawTo(player));
		phase(Phase.EMERGE, now, EMERGE_TICKS);
	}

	void suspend(long now) {
		setTarget(null);
		getNavigation().stop();
		setInvisible(false);
		if (phase() == Phase.WINDUP || phase() == Phase.STRIKE || phase() == Phase.SUMMON) {
			phase(Phase.RECOVER, now, RECOVER_TICKS);
		}
	}

	void returnHome(BlockPos arena) {
		snapTo(Vec3.atBottomCenterOf(arena));
		setDeltaMovement(Vec3.ZERO);
		getNavigation().stop();
	}

	void reset(BlockPos arena, long now) {
		returnHome(arena);
		suspend(now);
		engaged = false;
		ritualAttempted = false;
		summonedAt = -1;
		setHealth(getMaxHealth());
		removeAllEffects();
		phase(Phase.WAITING, now, 1);
	}

	private boolean secondPhase() {
		return !summoned() && getHealth() <= getMaxHealth() * .5F;
	}

	void fight(ServerLevel level, ServerPlayer target, List<ServerPlayer> players, long now) {
		long elapsed = now - phaseStarted();
		var master = ShrineMasters.byId(masterId());
		switch (phase()) {
			case WAITING -> phase(Phase.PURSUE, now, INITIAL_PURSUIT_TICKS);
			case EMERGE -> {
				if (elapsed < EMERGE_TICKS && elapsed % 4 == 0) {
					var color = Mote.Shape.ASH.of(master.color, 1.2F);
					level.sendParticles(color, getX(), getY() + .25 + 1.5 * elapsed / EMERGE_TICKS, getZ(), 12, .45, .2, .45, .02);
				}
				if (elapsed == 1) playSound(SoundEvents.WITHER_SKELETON_AMBIENT, 1.2F, .72F);
				if (elapsed >= phaseDuration()) phase(Phase.PURSUE, now, INITIAL_PURSUIT_TICKS);
			}
			case PURSUE -> pursue(level, target, now, elapsed, master);
			case WINDUP -> {
				face(strikeYaw);
				if (elapsed >= phaseDuration()) {
					setInvisible(false);
					phase(Phase.STRIKE, now, ShrineAttacks.strikeTicks(master));
					attack(level, players, master, 0);
				} else if (elapsed % 5 == 0) {
					telegraph(level, master, false);
				}
			}
			case STRIKE -> {
				if (elapsed >= phaseDuration()) {
					phase(Phase.RECOVER, now, master == ShrineMasters.DRY_WIND && secondPhase() ? 18 : RECOVER_TICKS);
				} else if (elapsed > 0) {
					attack(level, players, master, (int) elapsed);
				}
			}
			case RECOVER -> {
				if (elapsed >= phaseDuration()) phase(Phase.PURSUE, now, INITIAL_PURSUIT_TICKS);
			}
			case SUMMON -> {
				if (elapsed >= phaseDuration()) {
					spawnHelpers(level, now);
					phase(Phase.RECOVER, now, 18);
				} else if (elapsed % 4 == 0) {
					showRitual(level, elapsed);
				}
			}
		}
	}

	private void pursue(ServerLevel level, ServerPlayer player, long now, long elapsed, ShrineMasters master) {
		getLookControl().setLookAt(player, 30F, 30F);
		int reach = summoned() ? 3 : ShrineAttacks.initiationRange(master);
		if (elapsed >= phaseDuration() && hasLineOfSight(player)) {
			if (master == ShrineMasters.DRY_WIND && secondPhase() && !ritualAttempted) {
				getNavigation().stop();
				phase(Phase.SUMMON, now, SUMMON_TICKS);
				showRitual(level, 0);
				playSound(SoundEvents.BLAZE_AMBIENT, 1.4F, .68F);
				return;
			}
			if (distanceToSqr(player) <= reach * reach) {
				strikeYaw = yawTo(player);
				markedGround = player.position();
				face(strikeYaw);
				getNavigation().stop();
				phase(Phase.WINDUP, now, windup(master));
				if (master == ShrineMasters.NIGHT_HAG) setInvisible(true);
				telegraph(level, master, false);
				playSound(SoundEvents.WITHER_SKELETON_AMBIENT, 1.2F, 1.15F);
				return;
			}
		}
		if (elapsed % 6 == 0) getNavigation().moveTo(player, secondPhase() ? 1.23 : 1.05);
	}

	private int windup(ShrineMasters master) {
		if (summoned()) return 20;
		return switch (master) {
			case DRY_WIND -> secondPhase() ? 24 : WINDUP_TICKS;
			case WINDFALL, EARTH_RUMBLE -> 32;
			default -> 26;
		};
	}

	boolean guards(LivingEntity attacker) {
		if (phase() != Phase.WINDUP || ShrineMasters.byId(masterId()) != ShrineMasters.IRON_HEART) return false;
		var offset = attacker.position().subtract(position());
		return offset.dot(forward()) >= .55 * Math.sqrt(offset.horizontalDistanceSqr());
	}

	private void attack(ServerLevel level, List<ServerPlayer> players, ShrineMasters master, int elapsed) {
		if (master == ShrineMasters.DRY_WIND) {
			if (elapsed == 0) {
				telegraph(level, master, true);
				playSound(SoundEvents.BREEZE_SHOOT, 1.15F, .7F);
				for (var player : players) {
					var difference = player.position().subtract(position());
					if (Math.abs(difference.y) <= 1.8 && insideSector(difference, forward())
							&& (!summoned() || difference.horizontalDistanceSqr() <= 3.2 * 3.2)) hit(level, player);
				}
			}
			if (elapsed == 3) telegraph(level, master, true);
		} else {
			ShrineAttacks.strike(this, level, players, master, elapsed);
		}
	}

	static boolean insideSector(Vec3 difference, Vec3 forward) {
		double horizontal = difference.horizontalDistanceSqr();
		return horizontal <= REACH * REACH && difference.dot(forward) >= MIN_DOT * Math.sqrt(horizontal);
	}

	void hit(ServerLevel level, ServerPlayer player) {
		if (hasLineOfSight(player)) {
			player.hurtServer(level, level.damageSources().mobAttack(this), (float) getAttributeValue(Attributes.ATTACK_DAMAGE));
		}
	}

	Vec3 forward() {
		return Vec3.directionFromRotation(0, strikeYaw);
	}

	float strikeYaw() {
		return strikeYaw;
	}

	Vec3 markedGround() {
		return markedGround;
	}

	private void telegraph(ServerLevel level, ShrineMasters master, boolean fill) {
		var particle = fill ? ASH : Mote.Shape.CINDER.of(master.color, 1.15F);
		if (master != ShrineMasters.DRY_WIND) {
			ShrineAttacks.telegraph(this, level, master, particle);
			return;
		}
		float halfAngleDegrees = (float) Math.toDegrees(HALF_ANGLE);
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
		var flame = Mote.Shape.WISP.of(0xffaf70, 1.5F);
		for (int i = 0; i < 10; i++) {
			double angle = i * Math.PI / 5 + elapsed * .18;
			show(level, flame, position().add(2.4 * Math.cos(angle), elapsed * .035, 2.4 * Math.sin(angle)));
		}
	}

	static void show(ServerLevel level, Mote particle, Vec3 point) {
		level.sendParticles(particle, point.x, point.y + .25, point.z, 1, .07, .12, .07, .01);
	}

	private void spawnHelpers(ServerLevel level, long now) {
		ritualAttempted = true;
		var link = getAttached(ShrineTrials.BOSS);
		if (link == null) return;
		var lateral = new Vec3(-forward().z, 0, forward().x);
		var inward = Vec3.atBottomCenterOf(link.arena()).subtract(position()).multiply(1, 0, 1).normalize();
		var tangent = new Vec3(-inward.z, 0, inward.x);
		Vec3 firstSpawn = null;
		for (int side : new int[]{-1, 1}) {
			var helper = TYPE.create(level, EntitySpawnReason.EVENT);
			if (helper == null) continue;
			helper.configure(ShrineMasters.DRY_WIND, true);
			helper.summoner = getUUID();
			helper.helperSite = link;
			helper.summonedAt = now;
			helper.setPersistenceRequired();
			helper.phase(Phase.EMERGE, now, 16);
			var offsets = List.of(lateral.scale(side * 2.7), lateral.scale(side * 1.5),
				inward.scale(2.4).add(tangent.scale(side * 1.5)),
				inward.scale(3.6).add(tangent.scale(side * 1.5)),
				inward.scale(side == -1 ? 2 : 3.8));
			for (var offset : offsets) {
				if (offset.horizontalDistanceSqr() < 1) continue;
				var spot = position().add(offset);
				if (firstSpawn != null && firstSpawn.distanceToSqr(spot) < 1) continue;
				helper.snapTo(spot);
				var floor = BlockPos.containing(spot).below();
				if (ShrineTrials.inArena(helper, link) && level.noCollision(helper)
						&& level.getBlockState(floor).isCollisionShapeFullBlock(level, floor) && level.addFreshEntity(helper)) {
					summonedAt = now;
					if (firstSpawn == null) firstSpawn = spot;
					break;
				}
			}
		}
	}

	@Override
	public void tick() {
		super.tick();
		if (isAlive() && summoner != null && level() instanceof ServerLevel level) tickHelper(level);
	}

	private void tickHelper(ServerLevel level) {
		long now = level.getGameTime();
		if (now - summonedAt >= SUMMON_LIFETIME || level.getDifficulty() == Difficulty.PEACEFUL
				|| helperSite == null || ShrineTrialData.get(level).imprint(helperSite.site()).isPresent()) {
			discard();
			return;
		}
		var parent = level.getEntityInAnyDimension(summoner);
		if (!(parent instanceof DryWindSpirit owner) || owner.level() != level) {
			suspend(now);
			return;
		}
		var link = owner.getAttached(ShrineTrials.BOSS);
		if (!owner.isAlive() || owner.summonedAt != summonedAt || link == null || !ShrineTrials.inArena(this, link)) {
			discard();
			return;
		}
		var players = ShrineTrials.participants(level, link);
		if (players.isEmpty()) suspend(now);
		else fight(level, players.stream().min(java.util.Comparator.comparingDouble(this::distanceToSqr)).orElseThrow(), players, now);
	}

	private float yawTo(ServerPlayer player) {
		return (float) (Mth.atan2(player.getZ() - getZ(), player.getX() - getX()) * (180 / Math.PI)) - 90F;
	}

	private void face(float yaw) {
		setYRot(yaw);
		setYHeadRot(yaw);
		setYBodyRot(yaw);
	}

	private void phase(Phase phase, long now, int duration) {
		entityData.set(PHASE_STARTED, now);
		entityData.set(PHASE_DURATION, duration);
		entityData.set(PHASE, phase.ordinal());
	}
}
