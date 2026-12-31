package dev.veldar.shrine;

import java.util.List;

import dev.veldar.fx.Mote;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;

final class ShrineAttacks {
	private static final int SWEEP_REACH = 5;
	private static final double WINDFALL_HALF_ANGLE = Math.acos(.45);
	private static final double IRON_HEART_HALF_ANGLE = Math.acos(.65);
	static final int DASH_REACH = 8;
	private static final double DASH_STEP = .9;
	private static final double DASH_CHECK_STEP = .25;
	private static final double DASH_HALF_WIDTH = .85;
	private static final double FISSURE_RADIUS = 1.35;
	private static final int FAN_REACH = 8;
	private static final int FAN_ANGLE = 23;
	private static final double FAN_HALF_WIDTH = .64;

	private ShrineAttacks() {
	}

	static int initiationRange(ShrineMasters master) {
		return switch (master) {
			case STORM_PETREL, SNAKE_TONGUE, LODESTAR -> 8;
			case GREAT_SERPENT, NIGHT_HAG -> 6;
			default -> 4;
		};
	}

	static int strikeTicks(ShrineMasters master) {
		return switch (master) {
			case WINDFALL -> 23;
			case GREAT_SERPENT, LODESTAR -> 20;
			case STARFALL -> 16;
			case STORM_PETREL -> 10;
			default -> DryWindSpirit.STRIKE_TICKS;
		};
	}

	static void telegraph(DryWindSpirit spirit, ServerLevel level, ShrineMasters master, Mote particle) {
		var origin = spirit.position();
		switch (master) {
			case WINDFALL -> axeSector(spirit, level, particle, spirit.strikeYaw());
			case IRON_HEART -> sector(level, particle, origin, spirit.strikeYaw(), IRON_HEART_HALF_ANGLE);
			case STORM_PETREL -> dashLane(spirit, level, particle, markedDashLength(spirit, level));
			case GREAT_SERPENT -> {
				for (int step = 2; step <= 6; step += 2) ring(level, particle, origin.add(spirit.forward().scale(step)), FISSURE_RADIUS, 10);
			}
			case EARTH_RUMBLE -> {
				ring(level, particle, origin, 2, 12);
				ring(level, particle, origin, 5, 20);
			}
			case NIGHT_HAG -> ring(level, particle, spirit.markedGround(), 2.5, 14);
			case STARFALL -> {
				for (int angle = 0; angle < 360; angle += 72) {
					line(level, particle, origin, Vec3.directionFromRotation(0, angle), 4, 0);
				}
				ring(level, particle, origin, 3.8, 15);
			}
			case SNAKE_TONGUE -> fan(spirit, level, particle, origin);
			case LODESTAR -> {
				ring(level, particle, spirit.markedGround(), 2, 12);
				for (int height = 0; height <= 3; height++) {
					DryWindSpirit.show(level, particle, spirit.markedGround().add(0, height, 0));
				}
			}
			case DRY_WIND -> throw new IllegalArgumentException("Dry Wind has its own sector");
		}
	}

	static void strike(DryWindSpirit spirit, ServerLevel level, List<ServerPlayer> players, ShrineMasters master, int elapsed) {
		var origin = spirit.position();
		var particle = Mote.Shape.SPARK.of(master.color, 1.35F);
		switch (master) {
			case WINDFALL -> {
				if (elapsed == 0 || elapsed == 17) {
					float yaw = spirit.strikeYaw() + (elapsed == 0 ? 0 : 180);
					var aim = Vec3.directionFromRotation(0, yaw);
					for (var player : players) if (inSector(player, origin, aim, WINDFALL_HALF_ANGLE)) spirit.hit(level, player);
					axeSector(spirit, level, particle, yaw);
					level.sendParticles(particle, origin.x, origin.y + .3, origin.z, 14, .75, .2, .75, .03);
					spirit.playSound(SoundEvents.PLAYER_ATTACK_SWEEP, 1.15F, elapsed == 0 ? .7F : .85F);
				} else if (elapsed < 17 && elapsed % 4 == 1) {
					axeSector(spirit, level, particle, spirit.strikeYaw() + 180);
				}
			}
			case STORM_PETREL -> {
				if (elapsed == 0) {
					double reach = markedDashLength(spirit, level);
					for (var player : players) {
						if (reach > 0 && inLine(player, spirit.stormDashOrigin(), spirit.forward(), reach, DASH_HALF_WIDTH)) {
							spirit.hit(level, player);
						}
					}
					dashLane(spirit, level, particle, reach);
					spirit.playSound(SoundEvents.BREEZE_SHOOT, 1F, 1.1F);
				}
				if (elapsed < 8) {
					double intended = Math.min(DASH_STEP, spirit.stormDashRemaining());
					double step = safeDashLength(spirit, level, spirit.forward(), intended);
					if (step < intended) spirit.capStormDash(step);
					if (step > 0) {
						spirit.move(MoverType.SELF, spirit.forward().scale(step));
						spirit.consumeStormDash(step);
						DryWindSpirit.show(level, particle, origin);
					}
				}
			}
			case GREAT_SERPENT -> {
				if (elapsed == 0 || elapsed == 7 || elapsed == 14) {
					var centre = origin.add(spirit.forward().scale(2 + elapsed * 2 / 7));
					ring(level, particle, centre, FISSURE_RADIUS, 10);
					impact(spirit, level, particle, centre);
					for (var player : players) if (inCircle(player, centre, 0, FISSURE_RADIUS)) spirit.hit(level, player);
				}
			}
			case EARTH_RUMBLE -> {
				if (elapsed == 0) {
					for (int radius = 2; radius <= 5; radius++) ring(level, particle, origin, radius, 16);
					impact(spirit, level, particle, origin);
					for (var player : players) if (inCircle(player, origin, 2, 5)) spirit.hit(level, player);
				}
			}
			case NIGHT_HAG -> {
				if (elapsed == 0) {
					var centre = spirit.markedGround();
					impact(spirit, level, particle, centre);
					ring(level, particle, centre, 2.5, 14);
					for (var player : players) if (inCircle(player, centre, 0, 2.5)) spirit.hit(level, player);
				}
			}
			case IRON_HEART -> {
				if (elapsed == 0) {
					impact(spirit, level, particle, origin);
					for (var player : players) if (inSector(player, origin, spirit.forward(), IRON_HEART_HALF_ANGLE)) spirit.hit(level, player);
				}
			}
			case STARFALL -> {
				if (elapsed == 0) spirit.setDeltaMovement(0, .32, 0);
				if (elapsed == 11) {
					impact(spirit, level, particle, origin);
					for (var player : players) {
						if (inCircle(player, origin, 0, 3.8) && spirit.hasLineOfSight(player)) {
							spirit.hit(level, player);
							player.push(0, .27, 0);
							player.syncVelocity = true;
						}
					}
				}
			}
			case SNAKE_TONGUE -> {
				if (elapsed == 0) {
					fan(spirit, level, particle, origin);
					impact(spirit, level, particle, origin);
					for (var player : players) {
						for (int angle = -FAN_ANGLE; angle <= FAN_ANGLE; angle += FAN_ANGLE) {
							if (inLine(player, origin, fanRay(spirit, angle), FAN_REACH, FAN_HALF_WIDTH)) {
								spirit.hit(level, player);
								break;
							}
						}
					}
				}
			}
			case LODESTAR -> {
				var centre = spirit.markedGround();
				if (elapsed == 0) {
					for (var player : players) {
						if (inCircle(player, centre, .5, 4) && spirit.hasLineOfSight(player)) {
							var inward = centre.subtract(player.position()).multiply(1, 0, 1).normalize().scale(.38);
							player.push(inward.x, .04, inward.z);
							player.syncVelocity = true;
						}
					}
				}
				if (elapsed % 4 == 0 && elapsed < 12) ring(level, particle, centre, 2, 12);
				if (elapsed == 12) {
					impact(spirit, level, particle, centre);
					for (var player : players) if (inCircle(player, centre, 0, 2)) spirit.hit(level, player);
				}
			}
			case DRY_WIND -> throw new IllegalArgumentException("Dry Wind has its own sector");
		}
	}

	private static void fan(DryWindSpirit spirit, ServerLevel level, Mote particle, Vec3 origin) {
		for (int angle = -FAN_ANGLE; angle <= FAN_ANGLE; angle += FAN_ANGLE) {
			line(level, particle, origin, fanRay(spirit, angle), FAN_REACH, FAN_HALF_WIDTH);
		}
	}

	private static Vec3 fanRay(DryWindSpirit spirit, int angle) {
		return Vec3.directionFromRotation(0, spirit.strikeYaw() + angle);
	}

	private static double markedDashLength(DryWindSpirit spirit, ServerLevel level) {
		double length = safeDashLength(spirit, level, spirit.stormDashOrigin(), spirit.forward(), spirit.stormDashRemaining());
		// Once a warning has shown a shorter lane, the strike cannot extend it again.
		spirit.capStormDash(length);
		return length;
	}

	static double safeDashLength(DryWindSpirit spirit, ServerLevel level, Vec3 direction, double limit) {
		return safeDashLength(spirit, level, spirit.position(), direction, limit);
	}

	private static double safeDashLength(DryWindSpirit spirit, ServerLevel level, Vec3 origin, Vec3 direction, double limit) {
		var link = spirit.getAttached(ShrineTrials.BOSS);
		if (link == null) return 0;
		var bounds = spirit.getBoundingBox().move(origin.subtract(spirit.position()));
		double safe = 0;
		while (safe < limit) {
			double distance = Math.min(safe + DASH_CHECK_STEP, limit);
			var offset = direction.scale(distance);
			var spot = origin.add(offset);
			var feet = BlockPos.containing(spot);
			var floor = feet.below();
			if (!ShrineTrials.inArena(spot, link)
					|| !level.isPositionEntityTicking(feet)
					|| !level.noBlockCollision(spirit, bounds.move(offset))
					|| level.getBlockState(floor).getCollisionShape(level, floor).isEmpty()) break;
			safe = distance;
		}
		return safe;
	}

	private static void dashLane(DryWindSpirit spirit, ServerLevel level, Mote particle, double length) {
		if (length <= 0) return;
		var direction = spirit.forward();
		var side = new Vec3(-direction.z * DASH_HALF_WIDTH, 0, direction.x * DASH_HALF_WIDTH);
		var origin = spirit.stormDashOrigin();
		var link = spirit.getAttachedOrThrow(ShrineTrials.BOSS);
		for (double distance = 0; distance < length; distance += 1) {
			var point = origin.add(direction.scale(distance));
			showInArena(level, particle, link, point.add(side));
			showInArena(level, particle, link, point.subtract(side));
		}
		var endpoint = origin.add(direction.scale(length));
		showInArena(level, particle, link, endpoint);
		showInArena(level, particle, link, endpoint.add(side));
		showInArena(level, particle, link, endpoint.subtract(side));
	}

	private static void axeSector(DryWindSpirit spirit, ServerLevel level, Mote particle, float yaw) {
		var link = spirit.getAttached(ShrineTrials.BOSS);
		if (link == null) return;
		var origin = spirit.position();
		float halfDegrees = (float) Math.toDegrees(WINDFALL_HALF_ANGLE);
		for (int sample = -5; sample <= 5; sample++) {
			var direction = Vec3.directionFromRotation(0, yaw + halfDegrees * sample / 5);
			showInArena(level, particle, link, origin.add(direction.scale(SWEEP_REACH)));
			if (Math.abs(sample) == 5) {
				for (int distance = 1; distance < SWEEP_REACH; distance++) {
					showInArena(level, particle, link, origin.add(direction.scale(distance)));
				}
			}
		}
	}

	private static void showInArena(ServerLevel level, Mote particle, ShrineTrials.BossLink link, Vec3 point) {
		if (ShrineTrials.inArena(point, link)) DryWindSpirit.show(level, particle, point);
	}

	private static boolean inCircle(ServerPlayer player, Vec3 centre, double minimum, double maximum) {
		var difference = player.position().subtract(centre);
		return Math.abs(difference.y) <= 1.8 && difference.horizontalDistanceSqr() >= minimum * minimum
			&& difference.horizontalDistanceSqr() <= maximum * maximum;
	}

	private static boolean inSector(ServerPlayer player, Vec3 origin, Vec3 direction, double halfAngle) {
		var difference = player.position().subtract(origin);
		return inCircle(player, origin, 0, SWEEP_REACH)
			&& difference.dot(direction) >= Math.cos(halfAngle) * Math.sqrt(difference.horizontalDistanceSqr());
	}

	private static boolean inLine(ServerPlayer player, Vec3 origin, Vec3 direction, double length, double width) {
		var difference = player.position().subtract(origin);
		double along = difference.dot(direction);
		double side = direction.x * difference.z - direction.z * difference.x;
		return Math.abs(difference.y) <= 1.8 && along >= 0 && along <= length && Math.abs(side) <= width;
	}

	private static void sector(ServerLevel level, Mote particle, Vec3 origin, float yaw, double halfAngle) {
		float halfDegrees = (float) Math.toDegrees(halfAngle);
		for (int sample = -5; sample <= 5; sample++) {
			var direction = Vec3.directionFromRotation(0, yaw + halfDegrees * sample / 5);
			DryWindSpirit.show(level, particle, origin.add(direction.scale(SWEEP_REACH)));
			if (Math.abs(sample) == 5) line(level, particle, origin, direction, SWEEP_REACH, 0);
		}
	}

	private static void line(ServerLevel level, Mote particle, Vec3 origin, Vec3 direction, int length, double width) {
		var side = new Vec3(-direction.z * width, 0, direction.x * width);
		for (int i = 1; i <= length; i++) {
			var point = origin.add(direction.scale(i));
			DryWindSpirit.show(level, particle, point.add(side));
			if (width != 0) DryWindSpirit.show(level, particle, point.subtract(side));
		}
	}

	private static void ring(ServerLevel level, Mote particle, Vec3 origin, double radius, int samples) {
		for (int i = 0; i < samples; i++) {
			double angle = i * Math.PI * 2 / samples;
			DryWindSpirit.show(level, particle, origin.add(radius * Math.cos(angle), 0, radius * Math.sin(angle)));
		}
	}

	private static void impact(DryWindSpirit spirit, ServerLevel level, Mote particle, Vec3 origin) {
		level.sendParticles(particle, origin.x, origin.y + .3, origin.z, 14, .75, .2, .75, .03);
		spirit.playSound(SoundEvents.BREEZE_SHOOT, 1F, .75F);
	}
}
