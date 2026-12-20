package dev.veldar.sensitive;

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

final class LostDefenders {
	static final int LIFETIME = 600;
	private static final double RANGE_SQUARED = 32 * 32;

	record Assignment(UUID owner, UUID attacker, long expiry) {
		boolean accepts(SensitiveMob defender, LivingEntity target) {
			return target instanceof ServerPlayer player && attacker.equals(player.getUUID())
				&& eligible(player) && player.level() == defender.level()
				&& defender.distanceToSqr(player) <= RANGE_SQUARED
				&& SensitiveSpawning.hearthFactor(player.level(), player.blockPosition()) > 0;
		}

		boolean tick(ServerLevel level, SensitiveMob defender) {
			if (level.getGameTime() >= expiry || level.getDifficulty() == Difficulty.PEACEFUL
					|| !(level.getEntity(owner) instanceof SensitiveMob lost) || !lost.isAlive()
					|| !(level.getEntity(attacker) instanceof ServerPlayer player) || !accepts(defender, player)
					|| lost.distanceToSqr(player) > RANGE_SQUARED
					|| SensitiveSpawning.hearthFactor(level, defender.blockPosition()) == 0
					|| SensitiveSpawning.hearthFactor(level, lost.blockPosition()) == 0) return false;
			if (defender.isAlive() && defender.getTarget() != player) defender.setTarget(player);
			return true;
		}
	}

	private LostDefenders() {}

	static boolean eligible(ServerPlayer player) {
		return player.isAlive() && !player.isCreative() && !player.isSpectator();
	}

	static int call(ServerLevel level, SensitiveMob lost, ServerPlayer attacker) {
		if (level.getDifficulty() == Difficulty.PEACEFUL || lost.distanceToSqr(attacker) > RANGE_SQUARED
				|| SensitiveSpawning.hearthFactor(level, lost.blockPosition()) == 0
				|| SensitiveSpawning.hearthFactor(level, attacker.blockPosition()) == 0) return 0;
		var assignment = new Assignment(lost.getUUID(), attacker.getUUID(), level.getGameTime() + LIFETIME);
		int desired = 1 + lost.getRandom().nextInt(3);
		int added = 0;
		BlockPos center = lost.blockPosition();
		for (BlockPos feet : BlockPos.withinManhattan(center, 6)) {
			double distance = center.distSqr(feet);
			if (distance < 4 || distance > 16 || Math.abs(feet.getY() - center.getY()) > 2 || !canSpawn(level, feet)) continue;
			var defender = SensitiveKind.FACELESS.type().create(level, EntitySpawnReason.MOB_SUMMONED);
			if (defender == null) break;
			defender.snapTo(Vec3.atBottomCenterOf(feet), lost.getYRot(), 0);
			defender.finalizeSpawn(level, level.getCurrentDifficultyAt(feet), EntitySpawnReason.MOB_SUMMONED, null);
			defender.assignLostDefense(assignment, attacker);
			if (level.addFreshEntity(defender) && ++added == desired) break;
		}
		return added;
	}

	private static boolean canSpawn(ServerLevel level, BlockPos feet) {
		AABB box = SensitiveKind.FACELESS.type().getSpawnAABB(Vec3.atBottomCenterOf(feet));
		if (!level.isInWorldBounds(feet.below()) || box.maxY >= level.getMaxY() + 1
				|| !level.getWorldBorder().isWithinBounds(box) || !level.isPositionEntityTicking(feet)
				|| SensitiveSpawning.hearthFactor(level, feet) == 0) return false;
		for (int x = (int) Math.floor(box.minX) >> 4; x <= (int) Math.floor(box.maxX) >> 4; x++) {
			for (int z = (int) Math.floor(box.minZ) >> 4; z <= (int) Math.floor(box.maxZ) >> 4; z++) {
				if (level.getChunkSource().getChunkNow(x, z) == null) return false;
			}
		}
		return level.getBlockState(feet.below()).isFaceSturdy(level, feet.below(), Direction.UP)
			&& level.noCollision(box) && !level.containsAnyLiquid(box)
			&& level.getEntities(null, box).isEmpty();
	}
}
