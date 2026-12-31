package dev.veldar.shrine;

import java.util.List;

import dev.veldar.fx.Mote;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

public final class TowerSpiritAttacks {
	private static final double GUARD_SECTOR = Math.acos(.65);
	public static final int SHIELD_ECHO_TICK = 12;
	private static final int SHIELD_ECHO_REACH = 6;
	private static final double SHIELD_ECHO_WIDTH = .9;
	private static final double LANDING_RADIUS = 3.2;
	private static final double TRAIL_RADIUS = 2.25;
	private static final double FLOOR_TOLERANCE = .75;
	public static final int TRAIL_TICK = 24;
	private static final Mote WARM_IRON = Mote.Shape.SPARK.of(0xe27445, 1.25F);
	private static final Mote GOLD = Mote.Shape.SPARK.of(0xffe7a0, 1.35F);

	private final DryWindSpirit spirit;
	private @Nullable Leap leap;
	private @Nullable Vec3 shieldOrigin;
	private boolean airborne;

	TowerSpiritAttacks(DryWindSpirit spirit) {
		this.spirit = spirit;
	}

	static boolean applies(ShrineMasters master) {
		return master == ShrineMasters.IRON_HEART || master == ShrineMasters.STARFALL;
	}

	int initiationRange(ShrineMasters master) {
		return master == ShrineMasters.IRON_HEART ? 4 : spirit.secondPhase() ? 6 : 5;
	}

	int strikeTicks(ShrineMasters master) {
		if (master == ShrineMasters.IRON_HEART) return spirit.secondPhase() ? 16 : 6;
		return hasTrail() ? 29 : landingTick(spirit.secondPhase()) + (spirit.secondPhase() ? 4 : 5);
	}

	public static int landingTick(boolean secondPhase) {
		return secondPhase ? 15 : 11;
	}

	boolean planLeap(ServerLevel level, ServerPlayer player, float yaw, boolean commit) {
		var start = spirit.position();
		var target = player.position();
		if (Math.abs(target.y - start.y) > FLOOR_TOLERANCE) return false;

		var forward = Vec3.directionFromRotation(0, yaw);
		double reach = spirit.secondPhase() ? 4.8 : 3.2;
		double distance = Math.min(reach, target.subtract(start).horizontalDistance() - .85);
		double peak = spirit.secondPhase() ? 2.6 : 1.75;
		for (double travel = distance; travel >= .75; travel -= .8) {
			var destination = start.add(forward.scale(travel));
			if (!inFootprint(target, destination, LANDING_RADIUS) || !exposedTo(level, player, destination)) continue;
			for (double lift : new double[]{peak, .55}) {
				var candidate = new Leap(start, destination, lift);
				if (routeClear(level, candidate)) {
					if (commit) leap = candidate;
					return true;
				}
			}
		}

		// Spring in place only if the marked footprint could still reach the player.
		if (!inFootprint(target, start, LANDING_RADIUS) || !exposedTo(level, player, start)) return false;
		var hop = new Leap(start, start, .55);
		if (!routeClear(level, hop)) {
			hop = new Leap(start, start, 0);
			if (!routeClear(level, hop)) return false;
		}
		if (commit) leap = hop;
		return true;
	}

	void telegraph(ServerLevel level, ShrineMasters master, Mote particle) {
		var origin = spirit.position();
		if (master == ShrineMasters.IRON_HEART) {
			ShrineAttacks.sector(level, particle, origin, spirit.strikeYaw(), GUARD_SECTOR);
			if (spirit.secondPhase()) shieldEcho(level, origin);
		} else if (leap != null) {
			ShrineAttacks.ring(level, GOLD, leap.destination(), LANDING_RADIUS, 18);
			for (int step = 1; step <= 6; step++) {
				var point = leap.point(step / 6.0);
				DryWindSpirit.show(level, particle, point);
			}
			if (hasTrail()) ShrineAttacks.ring(level, particle, leap.start(), TRAIL_RADIUS, 14);
		}
	}

	void strike(ServerLevel level, List<ServerPlayer> players, ShrineMasters master, int elapsed) {
		if (master == ShrineMasters.IRON_HEART) {
			strikeWithShield(level, players, elapsed);
		} else {
			strikeFromAbove(level, players, elapsed);
		}
	}

	private void strikeWithShield(ServerLevel level, List<ServerPlayer> players, int elapsed) {
		var origin = spirit.position();
		if (elapsed == 0) {
			shieldOrigin = origin;
			spirit.playSound(SoundEvents.SHIELD_BLOCK.value(), 1.2F, .72F);
			ShrineAttacks.sector(level, WARM_IRON, origin, spirit.strikeYaw(), GUARD_SECTOR);
			for (var player : players) {
				if (ShrineAttacks.inSector(player, origin, spirit.forward(), GUARD_SECTOR)) hitWithoutShove(level, player, false);
			}
		}
		if (!spirit.secondPhase()) return;
		if (shieldOrigin == null || shieldOrigin.distanceToSqr(origin) > .25) {
			abortStrike(level);
			return;
		}
		if (elapsed > 0 && elapsed <= SHIELD_ECHO_TICK && elapsed % 4 == 0) shieldEcho(level, shieldOrigin);
		if (elapsed == SHIELD_ECHO_TICK) {
			spirit.playSound(SoundEvents.ANVIL_LAND, .9F, 1.3F);
			for (var player : players) {
				if (ShrineAttacks.inLine(player, shieldOrigin, spirit.forward(), SHIELD_ECHO_REACH, SHIELD_ECHO_WIDTH)
						&& exposedTo(level, player, shieldOrigin)) {
					hitWithoutShove(level, player, false);
				}
			}
		}
	}

	private void shieldEcho(ServerLevel level, Vec3 origin) {
		ShrineAttacks.line(level, WARM_IRON, origin, spirit.forward(), SHIELD_ECHO_REACH, SHIELD_ECHO_WIDTH);
	}

	private void strikeFromAbove(ServerLevel level, List<ServerPlayer> players, int elapsed) {
		var route = leap;
		if (route == null) return;
		if (elapsed == 0) {
			if (spirit.position().distanceToSqr(route.start()) > .25 || !routeClear(level, route)) {
				abortStrike(level);
				return;
			}
			spirit.setNoGravity(true);
			airborne = true;
			spirit.setDeltaMovement(Vec3.ZERO);
			spirit.playSound(SoundEvents.BREEZE_SHOOT, .9F, 1.38F);
		}

		int landingTick = landingTick(spirit.secondPhase());
		if (elapsed > 0 && elapsed <= landingTick) {
			var next = route.point(elapsed / (double) landingTick);
			if (!moveSafely(level, next)) {
				abortStrike(level);
				return;
			}
			if (elapsed == landingTick) {
				endFlight();
				land(level, players, route.destination(), LANDING_RADIUS, true, GOLD);
			} else if (elapsed % 2 == 0) {
				DryWindSpirit.show(level, GOLD, next);
				ShrineAttacks.ring(level, GOLD, route.destination(), LANDING_RADIUS, 12);
			}
		}
		if (hasTrail() && elapsed > landingTick && elapsed <= TRAIL_TICK) {
			var cinder = Mote.Shape.CINDER.of(ShrineMasters.STARFALL.color, 1.2F);
			if (elapsed % 4 == 0) ShrineAttacks.ring(level, cinder, route.start(), TRAIL_RADIUS, 14);
			if (elapsed == TRAIL_TICK && stableFloor(level, spirit, route.start())) {
				land(level, players, route.start(), TRAIL_RADIUS, false, cinder);
			}
		}
	}

	private boolean hasTrail() {
		return spirit.secondPhase() && leap != null && leap.start().distanceToSqr(leap.destination()) >= 9;
	}

	private void land(ServerLevel level, List<ServerPlayer> players, Vec3 origin, double radius, boolean lift, Mote particle) {
		ShrineAttacks.ring(level, particle, origin, radius, 22);
		level.sendParticles(particle, origin.x, origin.y + .3, origin.z, 16, .6, .28, .6, .025);
		spirit.playSound(SoundEvents.AMETHYST_BLOCK_CHIME, 1.2F, lift ? .85F : 1.4F);
		for (var player : players) {
			if (inFootprint(player.position(), origin, radius) && exposedTo(level, player, origin)) {
				hitWithoutShove(level, player, lift);
			}
		}
	}

	private static boolean inFootprint(Vec3 point, Vec3 centre, double radius) {
		var difference = point.subtract(centre);
		return Math.abs(difference.y) <= FLOOR_TOLERANCE && difference.horizontalDistanceSqr() <= radius * radius;
	}

	private boolean exposedTo(ServerLevel level, ServerPlayer player, Vec3 origin) {
		// The aftershock originates at the old footprint, on the other side of any intervening pillars.
		var ray = new ClipContext(origin.add(0, .35, 0), player.position().add(0, .6, 0),
			ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player);
		return level.clip(ray).getType() == HitResult.Type.MISS;
	}

	private void hitWithoutShove(ServerLevel level, ServerPlayer player, boolean lift) {
		if (!spirit.hasLineOfSight(player)) return;
		var motion = player.getDeltaMovement();
		boolean canLift = lift && player.onGround() && stableFloor(level, player, player.position())
			&& clear(level, player, player.getBoundingBox().expandTowards(0, .7, 0));
		spirit.hit(level, player);
		// Keep shieldable melee damage and the separate vertical spring, without melee knockback.
		player.setDeltaMovement(canLift ? motion.add(0, .27, 0) : motion);
		player.syncVelocity = true;
	}

	private boolean routeClear(ServerLevel level, Leap route) {
		var previous = route.start();
		int ticks = landingTick(spirit.secondPhase());
		for (int i = 1; i <= ticks; i++) {
			var next = route.point(i / (double) ticks);
			if (!safeSegment(level, previous, next, route.start().y)) return false;
			previous = next;
		}
		return true;
	}

	private boolean moveSafely(ServerLevel level, Vec3 next) {
		var route = leap;
		if (route == null || !safeSegment(level, spirit.position(), next, route.start().y)) return false;
		spirit.move(MoverType.SELF, next.subtract(spirit.position()));
		spirit.setDeltaMovement(Vec3.ZERO);
		return spirit.position().distanceToSqr(next) < .01;
	}

	private boolean safeSegment(ServerLevel level, Vec3 from, Vec3 to, double floorY) {
		var link = spirit.getAttached(ShrineTrials.BOSS);
		if (link == null || !ShrineTrials.inArena(to, link)) return false;
		var box = spirit.getBoundingBox().move(from.subtract(spirit.position())).expandTowards(to.subtract(from));
		return clear(level, spirit, box) && stableFloor(level, spirit, new Vec3(to.x, floorY, to.z));
	}

	private static boolean stableFloor(ServerLevel level, LivingEntity entity, Vec3 feet) {
		var floor = BlockPos.containing(feet.add(0, -.07, 0));
		return level.isPositionEntityTicking(floor)
			&& level.getBlockState(floor).isCollisionShapeFullBlock(level, floor)
			&& !entity.getType().isBlockDangerous(level.getBlockState(floor));
	}

	private static boolean clear(ServerLevel level, LivingEntity entity, AABB box) {
		return level.getWorldBorder().isWithinBounds(box)
			&& level.hasChunksAt(BlockPos.containing(box.minX, box.minY, box.minZ), BlockPos.containing(box.maxX, box.maxY, box.maxZ))
			&& level.noBlockCollision(entity, box);
	}

	private void abortStrike(ServerLevel level) {
		spirit.phase(DryWindSpirit.Phase.RECOVER, level.getGameTime(), DryWindSpirit.RECOVER_TICKS);
	}

	void cancel() {
		endFlight();
		leap = null;
		shieldOrigin = null;
	}

	private void endFlight() {
		if (!airborne) return;
		spirit.setNoGravity(false);
		spirit.setDeltaMovement(Vec3.ZERO);
		airborne = false;
	}

	private record Leap(Vec3 start, Vec3 destination, double lift) {
		Vec3 point(double fraction) {
			return start.lerp(destination, fraction).add(0, 4 * lift * fraction * (1 - fraction), 0);
		}
	}
}
