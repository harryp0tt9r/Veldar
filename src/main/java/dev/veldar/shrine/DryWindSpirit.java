package dev.veldar.shrine;

import java.util.List;

import dev.veldar.Veldar;
import dev.veldar.fx.Mote;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

public final class DryWindSpirit extends PathfinderMob implements Enemy {
	public enum Phase { EMERGE, PURSUE, WINDUP, STRIKE, RECOVER }

	private static final Phase[] PHASES = Phase.values();
	public static final int EMERGE_TICKS = 32;
	public static final int WINDUP_TICKS = 30;
	public static final int STRIKE_TICKS = 6;
	public static final int RECOVER_TICKS = 26;
	private static final int INITIAL_PURSUIT_TICKS = 12;
	private static final double REACH = 5.5;
	private static final double HALF_ANGLE = Math.PI / 6;
	private static final double MIN_DOT = Math.cos(HALF_ANGLE);
	private static final Mote ASH = Mote.Shape.ASH.of(0xb4b0a4, 1.4F);
	private static final Mote EMBER = Mote.Shape.CINDER.of(0xff9a5c, 1.15F);

	private static final EntityDataAccessor<Integer> PHASE = SynchedEntityData.defineId(DryWindSpirit.class, EntityDataSerializers.INT);
	private static final EntityDataAccessor<Long> PHASE_STARTED = SynchedEntityData.defineId(DryWindSpirit.class, EntityDataSerializers.LONG);
	private static final ResourceKey<EntityType<?>> KEY = ResourceKey.create(Registries.ENTITY_TYPE, Veldar.id("dry_wind_spirit"));
	public static final EntityType<DryWindSpirit> TYPE = Registry.register(BuiltInRegistries.ENTITY_TYPE, KEY,
		EntityType.Builder.of(DryWindSpirit::new, MobCategory.MONSTER).sized(.8F, 2.15F).clientTrackingRange(8).notInPeaceful().build(KEY));

	private float strikeYaw;

	private DryWindSpirit(EntityType<? extends DryWindSpirit> type, Level level) {
		super(type, level);
	}

	static void init() {
		FabricDefaultAttributeRegistry.register(TYPE, createMobAttributes()
			.add(Attributes.MAX_HEALTH, 42)
			.add(Attributes.MOVEMENT_SPEED, .26)
			.add(Attributes.ATTACK_DAMAGE, 7)
			.add(Attributes.KNOCKBACK_RESISTANCE, .55));
	}

	@Override
	protected void defineSynchedData(SynchedEntityData.Builder builder) {
		super.defineSynchedData(builder);
		builder.define(PHASE, Phase.PURSUE.ordinal());
		builder.define(PHASE_STARTED, 0L);
	}

	public Phase phase() {
		return PHASES[entityData.get(PHASE)];
	}

	public long phaseStarted() {
		return entityData.get(PHASE_STARTED);
	}

	void emerge(long now, ServerPlayer player) {
		face(yawTo(player));
		phase(Phase.EMERGE, now);
	}

	void stopFight(long now) {
		setTarget(null);
		getNavigation().stop();
		// Clearing the committed attack also makes returning during a windup safe.
		if (phase() == Phase.WINDUP || phase() == Phase.STRIKE) phase(Phase.RECOVER, now);
	}

	void fight(ServerLevel level, ServerPlayer target, List<ServerPlayer> players, long now) {
		if (phaseStarted() == 0) phase(Phase.PURSUE, now);
		long elapsed = now - phaseStarted();
		switch (phase()) {
			case EMERGE -> {
				if (elapsed < EMERGE_TICKS && elapsed % 4 == 0) {
					level.sendParticles(ASH, getX(), getY() + .25 + 1.5 * elapsed / EMERGE_TICKS, getZ(), 12, .45, .2, .45, .02);
				}
				if (elapsed == 1) playSound(SoundEvents.WITHER_SKELETON_AMBIENT, 1.2F, .72F);
				if (elapsed >= EMERGE_TICKS) phase(Phase.PURSUE, now);
			}
			case PURSUE -> {
				getLookControl().setLookAt(target, 30F, 30F);
				if (elapsed >= INITIAL_PURSUIT_TICKS && distanceToSqr(target) <= 4.2 * 4.2 && hasLineOfSight(target)) {
					strikeYaw = yawTo(target);
					face(strikeYaw);
					getNavigation().stop();
					phase(Phase.WINDUP, now);
					showSector(level, EMBER, false);
					playSound(SoundEvents.WITHER_SKELETON_AMBIENT, 1.2F, 1.15F);
				} else if (elapsed % 6 == 0) {
					getNavigation().moveTo(target, 1.05);
				}
			}
			case WINDUP -> {
				face(strikeYaw);
				if (elapsed >= WINDUP_TICKS) {
					phase(Phase.STRIKE, now);
					strike(level, players);
				} else if (elapsed % 5 == 0) {
					showSector(level, EMBER, false);
				}
			}
			case STRIKE -> {
				face(strikeYaw);
				if (elapsed == 3) showSector(level, ASH, true);
				if (elapsed >= STRIKE_TICKS) phase(Phase.RECOVER, now);
			}
			case RECOVER -> {
				if (elapsed >= RECOVER_TICKS) phase(Phase.PURSUE, now);
			}
		}
	}

	private void strike(ServerLevel level, List<ServerPlayer> players) {
		showSector(level, ASH, true);
		playSound(SoundEvents.BREEZE_SHOOT, 1.15F, .7F);
		var forward = Vec3.directionFromRotation(0, strikeYaw);
		var damage = level.damageSources().mobAttack(this);
		for (ServerPlayer player : players) {
			var difference = player.position().subtract(position());
			if (Math.abs(difference.y) <= 1.8 && insideSector(difference, forward) && hasLineOfSight(player)) {
				player.hurtServer(level, damage, (float) getAttributeValue(Attributes.ATTACK_DAMAGE));
			}
		}
	}

	static boolean insideSector(Vec3 difference, Vec3 forward) {
		double horizontal = difference.horizontalDistanceSqr();
		return horizontal <= REACH * REACH && difference.dot(forward) >= MIN_DOT * Math.sqrt(horizontal);
	}

	private void showSector(ServerLevel level, Mote particle, boolean fill) {
		float halfAngleDegrees = (float) Math.toDegrees(HALF_ANGLE);
		for (int i = -4; i <= 4; i++) {
			var ray = Vec3.directionFromRotation(0, strikeYaw + i * halfAngleDegrees / 4);
			show(level, particle, ray.scale(REACH));
			if (fill || Math.abs(i) == 4) {
				for (int distance = 1; distance <= 4; distance++) show(level, particle, ray.scale(distance));
			}
		}
	}

	private void show(ServerLevel level, Mote particle, Vec3 offset) {
		level.sendParticles(particle, getX() + offset.x, getY() + .25, getZ() + offset.z, 1, .07, .12, .07, .01);
	}

	private float yawTo(ServerPlayer player) {
		return (float) (Mth.atan2(player.getZ() - getZ(), player.getX() - getX()) * (180 / Math.PI)) - 90F;
	}

	private void face(float yaw) {
		setYRot(yaw);
		setYHeadRot(yaw);
		setYBodyRot(yaw);
	}

	private void phase(Phase phase, long now) {
		entityData.set(PHASE_STARTED, now);
		entityData.set(PHASE, phase.ordinal());
	}
}
