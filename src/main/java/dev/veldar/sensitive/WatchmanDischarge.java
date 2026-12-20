package dev.veldar.sensitive;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Shoulder emitter positions and their shared discharge geometry. */
final class WatchmanDischarge {
	private static final double RAY_RADIUS = .14;
	private static final float DAMAGE = 4;
	private static final double KNOCKBACK = .7;

	private WatchmanDischarge() {}

	static Vec3 start(Vec3 feet, float yaw, int side) {
		return point(feet, yaw, .485 * side, 2.432, .15);
	}

	static Vec3 end(Vec3 feet, float yaw, int side) {
		return point(feet, yaw, .16 * side, 1.15, SensitiveMob.WATCHMAN_DISCHARGE_RANGE);
	}

	private static Vec3 point(Vec3 feet, float yaw, double side, double height, double distance) {
		Vec3 forward = Vec3.directionFromRotation(0, yaw);
		return feet.add(forward.x * distance + forward.z * side, height, forward.z * distance - forward.x * side);
	}

	static boolean canHit(ServerLevel level, SensitiveMob watchman, ServerPlayer target, float yaw) {
		double range = SensitiveMob.WATCHMAN_DISCHARGE_RANGE;
		return target.position().subtract(watchman.position()).horizontalDistanceSqr() <= range * range
			&& (touches(level, watchman, target, yaw, -1) || touches(level, watchman, target, yaw, 1));
	}

	static void hit(ServerLevel level, SensitiveMob watchman, ServerPlayer target, float yaw) {
		if (!canHit(level, watchman, target, yaw)) return;
		var source = watchman.damageSources().mobAttack(watchman);
		Vec3 forward = Vec3.directionFromRotation(0, yaw);
		if (target.hurtServer(level, source, DAMAGE)) {
			target.knockback(KNOCKBACK, -forward.x, -forward.z, source, 0);
		}
	}

	private static boolean touches(ServerLevel level, SensitiveMob watchman, ServerPlayer target, float yaw, int side) {
		Vec3 start = start(watchman.position(), yaw, side);
		Vec3 limit = level.clipIncludingBorder(new ClipContext(start, end(watchman.position(), yaw, side),
			ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, watchman)).getLocation();
		var bounds = target.getBoundingBox();
		var volume = bounds.inflate(RAY_RADIUS);
		Vec3 contact = volume.contains(start) ? start : volume.clip(start, limit).orElse(null);
		if (contact == null) return false;
		// The beam's thickness may touch a player around a corner, but cannot reach through it.
		Vec3 point = new Vec3(Math.clamp(contact.x, bounds.minX, bounds.maxX),
			Math.clamp(contact.y, bounds.minY, bounds.maxY), Math.clamp(contact.z, bounds.minZ, bounds.maxZ));
		return level.clipIncludingBorder(new ClipContext(contact, point,
			ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, watchman)).getType() == HitResult.Type.MISS;
	}
}
