package dev.veldar.sensitive;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Temporary attackers belonging to a single small crucible attempt. */
public final class RitualRisen {
	public static final String TAG = "veldar:ritual_risen";
	public static final String FLAW_TAG = "veldar:crucible_flaw";

	record Assignment(UUID owner, long expiresAt) {
		boolean accepts(LivingEntity target) {
			return target instanceof ServerPlayer player && owner.equals(player.getUUID()) && player.isAlive()
				&& !player.isCreative() && !player.isSpectator();
		}

		boolean tick(ServerLevel level, SensitiveMob mob) {
			if (level.getGameTime() >= expiresAt || !(level.getPlayerByUUID(owner) instanceof ServerPlayer player) || !accepts(player)
				|| level.getDifficulty() == Difficulty.PEACEFUL) return false;
			if (mob.isAlive() && mob.getTarget() != player) mob.setTarget(player);
			return true;
		}
	}

	private RitualRisen() {
	}

	public static List<SensitiveMob> spawn(ServerLevel level, BlockPos centre, ServerPlayer owner) {
		return spawn(level, centre, owner, false);
	}

	public static List<SensitiveMob> spawnAfterFlaw(ServerLevel level, BlockPos centre, ServerPlayer owner) {
		return spawn(level, centre, owner, true);
	}

	private static List<SensitiveMob> spawn(ServerLevel level, BlockPos centre, ServerPlayer owner, boolean flaw) {
		Assignment assignment = new Assignment(owner.getUUID(), flaw ? level.getGameTime() + 400 : Long.MAX_VALUE);
		if (level.getDifficulty() == Difficulty.PEACEFUL || !assignment.accepts(owner)) return List.of();
		int desired = flaw ? 2 : level.getRandom().nextIntBetweenInclusive(3, 6);
		List<SensitiveMob> spawned = new ArrayList<>(desired);
		List<BlockPos> sites = new ArrayList<>();
		for (BlockPos feet : BlockPos.withinManhattan(centre, 10)) {
			double distance = centre.distSqr(feet);
			if (Math.abs(feet.getY() - centre.getY()) <= 2 && distance >= 25 && distance <= 64 && owner.distanceToSqr(Vec3.atBottomCenterOf(feet)) >= 16) {
				sites.add(feet.immutable());
			}
		}
		Collections.rotate(sites, sites.isEmpty() ? 0 : level.getRandom().nextInt(sites.size()));
		for (BlockPos feet : sites) {
			SensitiveKind kind = spawned.size() % 2 == 0 ? SensitiveKind.FACELESS : SensitiveKind.CRAWLER;
			if (!canSpawn(level, feet, kind) || flaw && !level.mayInteract(owner, feet)) continue;
			SensitiveMob mob = kind.type().create(level, EntitySpawnReason.MOB_SUMMONED);
			if (mob == null) continue;
			mob.snapTo(Vec3.atBottomCenterOf(feet), 0, 0);
			mob.finalizeSpawn(level, level.getCurrentDifficultyAt(feet), EntitySpawnReason.MOB_SUMMONED, null);
			mob.assignRitual(assignment, owner);
			mob.addTag(flaw ? FLAW_TAG : TAG);
			if (level.addFreshEntity(mob) && !mob.isRemoved()) spawned.add(mob);
			if (spawned.size() == desired) break;
		}
		return spawned;
	}

	private static boolean canSpawn(ServerLevel level, BlockPos feet, SensitiveKind kind) {
		AABB box = kind.type().getSpawnAABB(Vec3.atBottomCenterOf(feet));
		if (!level.isInWorldBounds(feet.below()) || box.maxY >= level.getMaxY() + 1
			|| !level.getWorldBorder().isWithinBounds(box) || !level.isPositionEntityTicking(feet)) return false;
		for (int x = (int) Math.floor(box.minX) >> 4; x <= (int) Math.floor(box.maxX) >> 4; x++) {
			for (int z = (int) Math.floor(box.minZ) >> 4; z <= (int) Math.floor(box.maxZ) >> 4; z++) {
				if (level.getChunkSource().getChunkNow(x, z) == null) return false;
			}
		}
		return level.getBlockState(feet.below()).isFaceSturdy(level, feet.below(), Direction.UP)
			&& level.noCollision(box) && !level.containsAnyLiquid(box) && level.getEntities(null, box).isEmpty();
	}
}
