package dev.veldar.shrine;

import java.util.ArrayList;
import java.util.List;

import dev.veldar.fx.Mote;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

public final class WaterShrineAttacks {
	static final int TRANSITION_TICKS = 28;
	public static final int SNAKE_ECHO_TICK = 14;
	public static final int LODESTAR_COLLAPSE_TICK = 16;
	public static final int LODESTAR_OUTER_PULSE_TICK = 30;

	private static final int[] FAN_ANGLES = {-24, 0, 24};
	private static final int[] ECHO_ANGLES = {-36, -12, 12, 36};
	private static final double FAN_LENGTH = 8.5;
	private static final double FAN_RADIUS = .36;
	private static final double BEACON_RADIUS = 2;
	private static final double FIELD_RADIUS = 4.6;
	private static final double OUTER_INNER_RADIUS = 2.85;
	private static final double BEACON_HALF_HEIGHT = 1.15;

	private static final Mote FAN = Mote.Shape.THORN.of(0xdfff94, 1.3F);
	private static final Mote FAN_HIT = Mote.Shape.SPARK.of(0xeaffbb, 1.65F);
	private static final Mote ECHO = Mote.Shape.THORN.of(0xffbe6e, 1.35F);
	private static final Mote ECHO_HIT = Mote.Shape.SPARK.of(0xff9451, 1.65F);
	private static final Mote BEACON = Mote.Shape.STAR.of(0xfff2d9, 1.55F);
	private static final Mote FIELD = Mote.Shape.LINK.of(0xbc9bff, 1.15F);
	private static final Mote OUTER = Mote.Shape.FACET.of(0xffc478, 1.35F);

	private WaterShrineAttacks() {}

	static boolean hasSecondPhase(ShrineMasters master) {
		return master == ShrineMasters.SNAKE_TONGUE || master == ShrineMasters.LODESTAR;
	}

	static int strikeTicks(ShrineMasters master, boolean secondPhase) {
		return master == ShrineMasters.SNAKE_TONGUE ? (secondPhase ? 22 : 9) : (secondPhase ? 38 : 24);
	}

	static void telegraph(DryWindSpirit spirit, ServerLevel level, ShrineMasters master) {
		if (master == ShrineMasters.SNAKE_TONGUE) {
			fan(spirit, level, List.of(), FAN_ANGLES, FAN, 0);
			if (spirit.secondPhase()) fan(spirit, level, List.of(), ECHO_ANGLES, ECHO, 0);
		} else {
			beacon(spirit, level);
			ring(spirit, level, BEACON_RADIUS, 0, BEACON, 16);
			ring(spirit, level, FIELD_RADIUS, 0, FIELD, 24);
			if (spirit.secondPhase()) ring(spirit, level, OUTER_INNER_RADIUS, 0, OUTER, 18);
		}
	}

	static void strike(DryWindSpirit spirit, ServerLevel level, List<ServerPlayer> players, ShrineMasters master, int elapsed) {
		if (master == ShrineMasters.SNAKE_TONGUE) {
			if (elapsed == 0) {
				fan(spirit, level, players, FAN_ANGLES, FAN_HIT, 14);
				spirit.playSound(SoundEvents.TRIDENT_THROW.value(), 1.05F, 1.25F);
			}
			if (spirit.secondPhase()) {
				if (elapsed == SNAKE_ECHO_TICK) {
					fan(spirit, level, players, ECHO_ANGLES, ECHO_HIT, 11);
					spirit.playSound(SoundEvents.TRIDENT_THROW.value(), 1F, .8F);
				} else if (elapsed < SNAKE_ECHO_TICK && elapsed % 4 == 2) {
					fan(spirit, level, List.of(), ECHO_ANGLES, ECHO, 0);
				}
			}
			return;
		}

		if (elapsed < LODESTAR_COLLAPSE_TICK && elapsed % 4 == 0) {
			for (var player : players) pull(spirit, level, player, elapsed == 0);
			beacon(spirit, level);
			ring(spirit, level, BEACON_RADIUS, 0, BEACON, 16);
			ring(spirit, level, FIELD_RADIUS - elapsed * .14, 0, FIELD, 24);
		} else if (elapsed == LODESTAR_COLLAPSE_TICK) {
			pulse(spirit, level, players, 0, BEACON_RADIUS, BEACON, 16);
		}
		if (spirit.secondPhase()) {
			if (elapsed == LODESTAR_OUTER_PULSE_TICK) {
				pulse(spirit, level, players, OUTER_INNER_RADIUS, FIELD_RADIUS, OUTER, 12);
			} else if (elapsed < LODESTAR_OUTER_PULSE_TICK && elapsed % 5 == 0) {
				ring(spirit, level, OUTER_INNER_RADIUS, 0, OUTER, 18);
				ring(spirit, level, FIELD_RADIUS, 0, OUTER, 24);
			}
		}
	}

	private static void fan(DryWindSpirit spirit, ServerLevel level, List<ServerPlayer> players, int[] angles,
			Mote particle, float damage) {
		var start = spirit.waterAttackOrigin();
		var aim = spirit.markedGround().add(0, .8, 0).subtract(start);
		double slope = aim.y / Math.max(.25, aim.horizontalDistance());
		var ends = new ArrayList<Vec3>(angles.length);
		for (int angle : angles) {
			var heading = Vec3.directionFromRotation(0, spirit.strikeYaw() + angle);
			var direction = new Vec3(heading.x, slope, heading.z).normalize();
			var end = trace(spirit, level, start, start.add(direction.scale(FAN_LENGTH))).getLocation();
			double length = start.distanceTo(end);
			for (double distance = .45; distance < length; distance += damage == 0 ? .8 : .45) {
				mote(level, particle, start.add(direction.scale(distance)));
			}
			if (length > .45) mote(level, particle, start.lerp(end, .98));
			if (length >= .1) ends.add(end);
		}
		for (var player : players) {
			if (ends.stream().anyMatch(end -> fanTouches(spirit, level, player, start, end))) {
				player.hurtServer(level, new PositionedHit(spirit, start), damage);
			}
		}
	}

	private static boolean fanTouches(DryWindSpirit spirit, ServerLevel level, ServerPlayer player, Vec3 start, Vec3 end) {
		var bounds = player.getBoundingBox();
		var volume = bounds.inflate(FAN_RADIUS);
		var contact = volume.contains(start) ? start : volume.clip(start, end).orElse(null);
		if (contact == null) return false;
		var point = new Vec3(Math.clamp(contact.x, bounds.minX, bounds.maxX),
			Math.clamp(contact.y, bounds.minY, bounds.maxY), Math.clamp(contact.z, bounds.minZ, bounds.maxZ));
		return clear(spirit, level, contact, point);
	}

	private static void pull(DryWindSpirit spirit, ServerLevel level, ServerPlayer player, boolean opening) {
		if (!inField(spirit, level, player, .65, FIELD_RADIUS)) return;
		var inward = centre(spirit).subtract(player.position()).multiply(1, 0, 1).normalize();
		double strength = opening ? .38 : .11;
		player.push(inward.x * strength, opening ? .04 : 0, inward.z * strength);
		player.syncVelocity = true;
	}

	private static void pulse(DryWindSpirit spirit, ServerLevel level, List<ServerPlayer> players,
			double inner, double outer, Mote particle, float damage) {
		for (double radius = inner == 0 ? .75 : inner; radius < outer; radius += .7) {
			ring(spirit, level, radius, 0, particle, 16);
		}
		ring(spirit, level, outer, 0, particle, 24);
		level.playSound(null, centre(spirit).x, centre(spirit).y, centre(spirit).z,
			SoundEvents.AMETHYST_BLOCK_CHIME, spirit.getSoundSource(), 1.7F, inner == 0 ? .75F : 1.3F);
		for (var player : players) {
			if (inField(spirit, level, player, inner, outer)) {
				player.hurtServer(level, new PositionedHit(spirit, centre(spirit)), damage);
			}
		}
	}

	private static boolean inField(DryWindSpirit spirit, ServerLevel level, ServerPlayer player, double inner, double outer) {
		var point = player.position().add(0, .8, 0);
		var offset = point.subtract(centre(spirit));
		return Math.abs(offset.y) <= BEACON_HALF_HEIGHT
			&& offset.horizontalDistanceSqr() >= inner * inner && offset.horizontalDistanceSqr() <= outer * outer
			&& clear(spirit, level, centre(spirit), point);
	}

	private static void beacon(DryWindSpirit spirit, ServerLevel level) {
		var centre = centre(spirit);
		var tip = trace(spirit, level, centre, centre.add(0, 3.2, 0)).getLocation();
		for (double height = 0; height < tip.y - centre.y; height += .36) {
			mote(level, BEACON, centre.add(0, height, 0));
		}
		ring(spirit, level, BEACON_RADIUS, BEACON_HALF_HEIGHT, FIELD, 12);
		ring(spirit, level, BEACON_RADIUS, -BEACON_HALF_HEIGHT, FIELD, 12);
	}

	private static Vec3 centre(DryWindSpirit spirit) {
		return spirit.markedGround().add(0, .8, 0);
	}

	private static void ring(DryWindSpirit spirit, ServerLevel level, double radius, double y, Mote particle, int samples) {
		var centre = centre(spirit);
		for (int sample = 0; sample < samples; sample++) {
			double angle = sample * Math.TAU / samples;
			var point = centre.add(radius * Math.cos(angle), y, radius * Math.sin(angle));
			if (clear(spirit, level, centre, point)) mote(level, particle, point);
		}
	}

	private static boolean clear(DryWindSpirit spirit, ServerLevel level, Vec3 from, Vec3 to) {
		return trace(spirit, level, from, to).getType() == HitResult.Type.MISS;
	}

	private static HitResult trace(DryWindSpirit spirit, ServerLevel level, Vec3 from, Vec3 to) {
		return level.clipIncludingBorder(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, spirit));
	}

	private static void mote(ServerLevel level, Mote particle, Vec3 point) {
		level.sendParticles(particle, point.x, point.y, point.z, 1, 0, 0, 0, 0);
	}
	// Shields face the visible source while the spirit remains the credited attacker.
	private static final class PositionedHit extends DamageSource {
		private final Vec3 origin;

		private PositionedHit(DryWindSpirit spirit, Vec3 origin) {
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

}
