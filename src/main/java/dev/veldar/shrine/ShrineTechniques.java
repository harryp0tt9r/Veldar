package dev.veldar.shrine;

import java.util.List;

import dev.veldar.fx.Mote;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

final class ShrineTechniques {
	static final int WARNING_TICKS = 24;
	static final int RECOVERY_TICKS = 24;
	private static final int COOLDOWN_TICKS = 180;
	private static final double AXE_RADIUS = 3.25;
	private static final double WIND_INNER_RADIUS = 2.5;
	private static final double WIND_OUTER_RADIUS = 5.5;
	private static final double LANCE_REACH = 5;
	private static final double LANCE_HALF_WIDTH = .7;
	private static final double SHIELD_REACH = 3;
	private static final double SHIELD_HALF_WIDTH = .85;
	private static final int SHIELD_REPLY_TICKS = 160;

	private final DryWindSpirit spirit;
	private Vec3 origin = Vec3.ZERO;
	private Vec3 direction = Vec3.ZERO;
	private double lanceLength;
	private long readyAt;
	private long shieldReplyUntil;

	ShrineTechniques(DryWindSpirit spirit) {
		this.spirit = spirit;
	}

	Vec3 origin() {
		return origin;
	}

	Vec3 direction() {
		return direction;
	}

	void reset() {
		readyAt = 0;
		clearShieldReply();
	}

	void armShieldReply(long now) {
		shieldReplyUntil = now + SHIELD_REPLY_TICKS;
	}

	void clearShieldReply() {
		shieldReplyUntil = 0;
	}

	boolean begin(ServerLevel level, ServerPlayer player, long now, ShrineMasters master) {
		double range = switch (master) {
			case WINDFALL -> AXE_RADIUS;
			case STORM_PETREL -> WIND_OUTER_RADIUS;
			case EARTH_RUMBLE -> LANCE_REACH;
			case IRON_HEART -> now < shieldReplyUntil ? SHIELD_REACH : 0;
			case SNAKE_TONGUE -> 9;
			default -> 0;
		};
		var offset = player.position().subtract(spirit.position());
		if (range == 0 || now < readyAt || Math.abs(offset.y) > 2
				|| offset.horizontalDistanceSqr() > range * range
				|| !spirit.hasLineOfSight(player)) return false;
		if (master == ShrineMasters.SNAKE_TONGUE && !ShrineSnake.canSummon(level, spirit)) return false;
		origin = spirit.position();
		direction = offset.multiply(1, 0, 1).normalize();
		if (direction.lengthSqr() < .5) direction = Vec3.directionFromRotation(0, spirit.getYRot());
		if (master == ShrineMasters.EARTH_RUMBLE || master == ShrineMasters.IRON_HEART) faceDirection();
		lanceLength = master == ShrineMasters.EARTH_RUMBLE ? measureLance(level) : 0;
		if (master == ShrineMasters.EARTH_RUMBLE && lanceLength < 1) return false;
		readyAt = now + COOLDOWN_TICKS;
		if (master == ShrineMasters.IRON_HEART) clearShieldReply();
		spirit.getNavigation().stop();
		spirit.phase(DryWindSpirit.Phase.TECHNIQUE, now, WARNING_TICKS);
		draw(level, master, false);
		spirit.playSound(cue(master), 1.35F, .72F);
		return true;
	}

	boolean tick(ServerLevel level, List<ServerPlayer> players, long elapsed, ShrineMasters master) {
		spirit.setDeltaMovement(0, spirit.getDeltaMovement().y, 0);
		if (spirit.position().distanceToSqr(origin) > .75 * .75) return true;
		if (master == ShrineMasters.EARTH_RUMBLE || master == ShrineMasters.IRON_HEART) faceDirection();
		if (elapsed < WARNING_TICKS) {
			if (elapsed % 4 == 0) draw(level, master, false);
			return false;
		}
		draw(level, master, true);
		spirit.playSound(cue(master), 1.4F, 1.18F);
		if (master == ShrineMasters.SNAKE_TONGUE) {
			ShrineSnake.summon(level, spirit);
			return true;
		}
		double reach = master == ShrineMasters.EARTH_RUMBLE ? Math.min(lanceLength, measureLance(level)) : 0;
		for (var player : players) {
			var offset = player.position().subtract(origin);
			if (Math.abs(offset.y) > 1.5 || !clear(level, origin.add(0, .8, 0), player.getEyePosition())) continue;
			double flat = offset.horizontalDistanceSqr();
			double along = offset.dot(direction);
			double across = offset.dot(new Vec3(-direction.z, 0, direction.x));
			float damage = switch (master) {
				case WINDFALL -> flat <= AXE_RADIUS * AXE_RADIUS ? 10 : 0;
				case STORM_PETREL -> flat >= WIND_INNER_RADIUS * WIND_INNER_RADIUS
					&& flat <= WIND_OUTER_RADIUS * WIND_OUTER_RADIUS ? 8 : 0;
				case EARTH_RUMBLE -> along >= 0 && along <= reach && Math.abs(across) <= LANCE_HALF_WIDTH ? 10 : 0;
				case IRON_HEART -> along >= 0 && along <= SHIELD_REACH && Math.abs(across) <= SHIELD_HALF_WIDTH ? 8 : 0;
				default -> 0;
			};
			if (damage > 0) player.hurtServer(level, spirit.damageSources().mobAttack(spirit), damage);
		}
		return true;
	}

	private void faceDirection() {
		spirit.face((float) Math.toDegrees(Mth.atan2(direction.z, direction.x)) - 90F);
	}

	private double measureLance(ServerLevel level) {
		var start = origin.add(0, .8, 0);
		return level.clipIncludingBorder(new ClipContext(start, start.add(direction.scale(LANCE_REACH)),
			ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, spirit)).getLocation().distanceTo(start);
	}

	private boolean clear(ServerLevel level, Vec3 from, Vec3 to) {
		return level.clipIncludingBorder(new ClipContext(from, to, ClipContext.Block.COLLIDER,
			ClipContext.Fluid.NONE, spirit)).getType() == HitResult.Type.MISS;
	}

	private void draw(ServerLevel level, ShrineMasters master, boolean strike) {
		var mote = (strike ? Mote.Shape.SPARK : Mote.Shape.CINDER).of(master.color, strike ? 1.5F : 1.2F);
		switch (master) {
			case WINDFALL -> ring(level, mote, AXE_RADIUS, 24);
			case STORM_PETREL -> {
				ring(level, mote, WIND_INNER_RADIUS, 20);
				ring(level, mote, WIND_OUTER_RADIUS, 32);
			}
			case EARTH_RUMBLE -> lane(level, mote, Math.min(lanceLength, measureLance(level)), LANCE_HALF_WIDTH);
			case IRON_HEART -> lane(level, mote, SHIELD_REACH, SHIELD_HALF_WIDTH);
			case SNAKE_TONGUE -> ring(level, mote, 1.8, 14);
			default -> { }
		}
	}

	private void lane(ServerLevel level, Mote mote, double reach, double halfWidth) {
		var side = new Vec3(-direction.z, 0, direction.x).scale(halfWidth);
		for (double distance = .5; distance < reach; distance += .65) {
			var middle = origin.add(direction.scale(distance));
			show(level, mote, middle.add(side));
			show(level, mote, middle.subtract(side));
		}
		show(level, mote, origin.add(direction.scale(reach)));
	}

	private void ring(ServerLevel level, Mote mote, double radius, int samples) {
		for (int i = 0; i < samples; i++) {
			double angle = i * 2 * Math.PI / samples;
			show(level, mote, origin.add(radius * Math.cos(angle), 0, radius * Math.sin(angle)));
		}
	}

	private void show(ServerLevel level, Mote mote, Vec3 point) {
		var link = spirit.getAttached(ShrineTrials.BOSS);
		if (link != null && ShrineTrials.inArena(point, link)
				&& clear(level, origin.add(0, .25, 0), point.add(0, .25, 0))) {
			DryWindSpirit.show(level, mote, point);
		}
	}

	private static SoundEvent cue(ShrineMasters master) {
		return switch (master) {
			case WINDFALL -> SoundEvents.PLAYER_ATTACK_SWEEP;
			case STORM_PETREL -> SoundEvents.BREEZE_INHALE;
			case EARTH_RUMBLE -> SoundEvents.DEEPSLATE_BREAK;
			case IRON_HEART -> SoundEvents.SHIELD_BLOCK.value();
			default -> SoundEvents.SPIDER_AMBIENT;
		};
	}
}
