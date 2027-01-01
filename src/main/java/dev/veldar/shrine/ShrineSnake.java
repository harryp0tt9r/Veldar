package dev.veldar.shrine;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import dev.veldar.Veldar;
import dev.veldar.fx.Mote;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.minecraft.core.BlockPos;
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
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

public final class ShrineSnake extends PathfinderMob {
	static final int MAX_SNAKES = 2;
	static final int MAX_HEALTH = 8;
	static final int BITE_WINDUP_TICKS = 12;
	static final int BITE_RECOVERY_TICKS = 30;
	static final float BITE_DAMAGE = 3;
	private static final double BITE_REACH = 1.65;
	private static final Mote WARNING = Mote.Shape.THORN.of(0x75e7ae, 1.2F);
	private static final ResourceKey<EntityType<?>> KEY = ResourceKey.create(Registries.ENTITY_TYPE, Veldar.id("shrine_snake"));
	public static final EntityType<ShrineSnake> TYPE = Registry.register(BuiltInRegistries.ENTITY_TYPE, KEY,
		EntityType.Builder.of(ShrineSnake::new, MobCategory.MONSTER).sized(.65F, .34F).clientTrackingRange(8).noSave().build(KEY));
	private static final EntityDataAccessor<Boolean> BITING = SynchedEntityData.defineId(ShrineSnake.class, EntityDataSerializers.BOOLEAN);

	private @Nullable UUID ownerId;
	private ShrineTrials.@Nullable BossLink site;
	private @Nullable ServerPlayer biteTarget;
	private long strikeAt;
	private long nextBiteAt;

	private ShrineSnake(EntityType<? extends ShrineSnake> type, Level level) {
		super(type, level);
	}

	static void init() {
		FabricDefaultAttributeRegistry.register(TYPE, createMobAttributes()
			.add(Attributes.MAX_HEALTH, MAX_HEALTH)
			.add(Attributes.ATTACK_DAMAGE, BITE_DAMAGE)
			.add(Attributes.MOVEMENT_SPEED, .26));
	}

	@Override
	protected void defineSynchedData(SynchedEntityData.Builder builder) {
		super.defineSynchedData(builder);
		builder.define(BITING, false);
	}

	public boolean biteWindingUp() {
		return entityData.get(BITING);
	}

	boolean belongsTo(DryWindSpirit owner) {
		return owner.getUUID().equals(ownerId);
	}

	static boolean canSummon(ServerLevel level, DryWindSpirit owner) {
		var link = owner.getAttached(ShrineTrials.BOSS);
		return link != null && ShrineTrials.arenaEntitiesLoaded(level, link)
			&& snakes(level, owner, link).stream().filter(ShrineSnake::isAlive).count() < MAX_SNAKES;
	}

	static void clear(ServerLevel level, DryWindSpirit owner) {
		var link = owner.getAttached(ShrineTrials.BOSS);
		if (link != null) snakes(level, owner, link).forEach(Entity::discard);
	}

	private static List<ShrineSnake> snakes(ServerLevel level, DryWindSpirit owner, ShrineTrials.BossLink link) {
		return level.getEntitiesOfClass(ShrineSnake.class, new AABB(link.arena()).inflate(ShrineTrials.arenaRadius(link) + 2),
			snake -> snake.belongsTo(owner));
	}

	static void summon(ServerLevel level, DryWindSpirit owner) {
		var link = owner.getAttached(ShrineTrials.BOSS);
		if (link == null || !ShrineTrials.arenaEntitiesLoaded(level, link)) return;
		long count = snakes(level, owner, link).stream().filter(ShrineSnake::isAlive).count();
		for (int yaw : new int[]{90, 270, 45, 225, 135, 315, 0, 180}) {
			if (count >= MAX_SNAKES) return;
			var direction = Vec3.directionFromRotation(0, owner.getYRot() + yaw);
			var candidate = owner.position().add(direction.scale(1.8));
			var snake = TYPE.create(level, EntitySpawnReason.EVENT);
			if (snake == null) return;
			for (int adjustment : new int[]{0, 1, -1}) {
				var spot = candidate.add(0, adjustment, 0);
				var feet = BlockPos.containing(spot);
				var floor = feet.below();
				if (!ShrineTrials.inArena(spot, link) || !level.isPositionEntityTicking(feet)
						|| !level.getFluidState(feet).isEmpty()
						|| !level.getBlockState(floor).isCollisionShapeFullBlock(level, floor)) continue;
				snake.snapTo(spot);
				if (!level.noCollision(snake)) continue;
				snake.ownerId = owner.getUUID();
				snake.site = link;
				snake.nextBiteAt = level.getGameTime() + BITE_WINDUP_TICKS;
				if (level.addFreshEntity(snake)) {
					count++;
					DryWindSpirit.show(level, WARNING, spot);
					snake.playSound(SoundEvents.SPIDER_AMBIENT, .9F, 1.5F);
					break;
				}
			}
		}
	}

	@Override
	public void tick() {
		super.tick();
		if (!isAlive() || !(level() instanceof ServerLevel level)) return;
		if (ownerId == null || site == null || level.getDifficulty() == Difficulty.PEACEFUL
				|| !ShrineTrials.inArena(this, site) || !(level.getEntity(ownerId) instanceof DryWindSpirit owner)
				|| !owner.isAlive() || !owner.engaged() || !owner.secondPhase() || !site.equals(owner.getAttached(ShrineTrials.BOSS))
				|| ShrineTrialData.get(level).attempt(site.site()).filter(attempt -> attempt.boss().equals(ownerId)).isEmpty()) {
			discard();
			return;
		}
		var players = ShrineTrials.participants(level, site);
		if (players.isEmpty()) {
			discard();
			return;
		}
		long now = level.getGameTime();
		if (biteTarget != null) {
			if (now >= strikeAt) {
				if (players.contains(biteTarget) && inBiteRange(biteTarget)) {
					biteTarget.hurtServer(level, damageSources().mobAttack(this), BITE_DAMAGE);
				}
				biteTarget = null;
				entityData.set(BITING, false);
				nextBiteAt = now + BITE_RECOVERY_TICKS;
			} else if (now % 4 == 0) {
				DryWindSpirit.show(level, WARNING, position());
			}
			return;
		}
		if (now < nextBiteAt) return;
		var target = players.stream().min(Comparator.comparingDouble(this::distanceToSqr)).orElseThrow();
		getLookControl().setLookAt(target, 40, 30);
		if (inBiteRange(target)) {
			getNavigation().stop();
			setDeltaMovement(0, getDeltaMovement().y, 0);
			biteTarget = target;
			strikeAt = now + BITE_WINDUP_TICKS;
			entityData.set(BITING, true);
			playSound(SoundEvents.SPIDER_AMBIENT, 1F, 1.75F);
			DryWindSpirit.show(level, WARNING, position());
		} else if (now % 6 == 0) {
			var navigation = getNavigation();
			var path = navigation.createPath(target, 0);
			if (path == null) return;
			for (int index = 0; index < path.getNodeCount(); index++) {
				var node = Vec3.atBottomCenterOf(path.getNodePos(index));
				if (!ShrineTrials.inArena(node, site)) {
					navigation.stop();
					return;
				}
			}
			navigation.moveTo(path, 1.2);
		}
	}

	private boolean inBiteRange(ServerPlayer target) {
		return distanceToSqr(target) <= BITE_REACH * BITE_REACH && hasLineOfSight(target);
	}
}
