package dev.veldar.chase;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.SectionPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;

import dev.veldar.Veldar;
import dev.veldar.combat.CanAffect;
import dev.veldar.mana.DripService;
import dev.veldar.mana.ManaService;
import dev.veldar.power.Ambience;

/**
 * A single paid course correction after the master bow has launched the arrow. The unmodified flight must miss a
 * visible marked enemy by a short distance. The corrected dry-air flight keeps launch speed and shooter momentum.
 */
public final class ChaseSteer {
	// The most ticks the solved flight is walked; the arrow's life in the air is longer, the range is 32 blocks
	private static final int MAX_STEPS = 120;
	// The aim point is moved by the miss until it is under this (blocks), at most this many rounds; a miss left over MISS is no solution
	private static final double CONVERGED = 0.02;
	private static final double MISS = 0.25;
	private static final int ROUNDS = 16;
	// AbstractArrow: the drag per tick and the gravity (javap 26.3)
	private static final double DRAG = 0.99;
	private static final double GRAVITY = 0.05;
	private static final int TRAIL_TICKS = 12;
	private static final AttachmentType<Integer> TURNED_AT = AttachmentRegistry.create(Veldar.id("chase_turned_at"));
	private static final DustParticleOptions DUST = new DustParticleOptions(Chase.SWAMP, 0.8F);

	private ChaseSteer() {
	}

	/** What the solver made of one shot: the target, the new velocity, and how far it is turned from the vanilla one. */
	record Plan(Mob target, Vec3 velocity, double turnDegrees) {
	}

	/**
	 * The arrow has just been given its vanilla direction by the bow. Turns it if all the rules hold; true when it was turned.
	 * angle is the yaw offset of this projectile in the volley (0 for a bow).
	 */
	public static boolean steer(LivingEntity shooter, Projectile projectile, float angle) {
		if (!(shooter instanceof ServerPlayer player) || !(projectile instanceof AbstractArrow arrow) || !(player.level() instanceof ServerLevel level)) return false;
		if (!player.getUUID().equals(Chase.shooterOf(arrow)) || arrow.hasAttached(TURNED_AT)) return false;
		ChaseRules rules = Chase.rules();
		if (!rules.steer()) return false;
		Vec3 eye = player.getEyePosition();
		Vec3 look = direction(player.getXRot(), player.getYRot() + angle);
		Plan plan = plan(level, player, arrow, eye, look, rules);
		if (plan == null) return false;
		// A real turn asks for the drop; weak, the arrow flies as aimed
		if (ManaService.drip(player, Chase.POWER, Chase.TRIGGER) == DripService.Result.WEAK) return false;
		apply(level, arrow, plan);
		return true;
	}

	/**
	 * Finds the mob and solves the flight, or null when there is none to steer at. Nothing is changed and nothing is paid.
	 */
	static @Nullable Plan plan(ServerLevel level, ServerPlayer player, AbstractArrow arrow, Vec3 eye, Vec3 look, ChaseRules rules) {
		Vec3 start = arrow.position();
		Vec3 velocity = arrow.getDeltaMovement();
		List<Vec3> vanilla = null;
		List<Candidate> found = new ArrayList<>();
		for (Mob mob : Chase.carriers(level.getServer())) {
			if (mob.level() != level || !CanAffect.offensive(player, mob) || !mob.canBeHitByProjectile()) continue;
			AABB box = mob.getBoundingBox();
			Vec3 centre = box.getCenter();
			double distance = eye.distanceTo(centre);
			double facing = centre.subtract(eye).dot(look);
			if (distance < 1.0E-6 || distance > rules.steerRange() || facing <= 0.0) continue;
			double angle = angleBetween(centre.subtract(eye), look);
			if (angle > rules.coneDegrees() || !loaded(level, centre, centre)) continue;
			if (vanilla == null) vanilla = vanillaPath(level, player, start, velocity, look, rules.steerRange());
			double miss = missSquared(vanilla, box, rules.nearMiss());
			if (miss > rules.nearMiss() * rules.nearMiss()) continue;
			if (!clear(level, player, eye, centre, false)) continue;
			found.add(new Candidate(mob, centre, angle, distance));
		}
		if (found.isEmpty() || vanilla == null) return null;
		FlightHit direct = entityContact(level, player, arrow, vanilla);
		if (direct != null && found.stream().anyMatch(candidate -> candidate.mob() == direct.entity())) return null;
		found.sort(Comparator.comparingDouble(Candidate::angle).thenComparingDouble(Candidate::distance)
			.thenComparing(candidate -> candidate.mob().getUUID()));
		for (Candidate candidate : found) {
			if (direct != null && (direct.entity() == candidate.mob() || direct.distance() <= candidate.distance())) continue;
			Plan plan = solve(level, player, arrow, candidate, rules);
			if (plan != null) return plan;
		}
		return null;
	}

	private record Candidate(Mob mob, Vec3 centre, double angle, double distance) {
	}

	private static List<Vec3> vanillaPath(ServerLevel level, ServerPlayer player, Vec3 start, Vec3 velocity, Vec3 look, double range) {
		List<Vec3> path = new ArrayList<>();
		path.add(start);
		Vec3 at = start;
		for (int step = 0; step < MAX_STEPS; step++) {
			Vec3 to = at.add(velocity);
			if (!loaded(level, at, to)) break;
			HitResult hit = level.clipIncludingBorder(new ClipContext(at, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, player));
			path.add(hit.getLocation());
			if (hit.getType() != HitResult.Type.MISS || to.subtract(start).dot(look) > range + 2.0) break;
			at = to;
			velocity = afterTick(velocity);
		}
		return path;
	}

	private static double missSquared(List<Vec3> path, AABB box, double reach) {
		AABB nearby = box.inflate(reach);
		double best = Double.POSITIVE_INFINITY;
		for (int i = 1; i < path.size(); i++) {
			Vec3 from = path.get(i - 1);
			Vec3 to = path.get(i);
			if (touches(box, from, to)) return 0.0;
			if (!touches(nearby, from, to)) continue;
			// Distance to a convex box is convex along a segment. Bound a one-dimensional minimum.
			double left = 0.0;
			double right = 1.0;
			for (int round = 0; round < 24; round++) {
				double third = (right - left) / 3.0;
				double a = left + third;
				double b = right - third;
				if (box.distanceToSqr(from.lerp(to, a)) < box.distanceToSqr(from.lerp(to, b))) right = b;
				else left = a;
			}
			double distance = Math.min(box.distanceToSqr(from), box.distanceToSqr(to));
			best = Math.min(best, Math.min(distance, box.distanceToSqr(from.lerp(to, (left + right) * 0.5))));
		}
		return best;
	}

	private record FlightHit(Entity entity, double distance) {
	}

	private static @Nullable FlightHit entityContact(ServerLevel level, ServerPlayer player, AbstractArrow arrow, List<Vec3> path) {
		for (int step = 1; step < path.size(); step++) {
			Vec3 from = path.get(step - 1);
			Vec3 to = path.get(step);
			double margin = Math.clamp((arrow.tickCount + step - 2) / 20F, 0F, 0.3F);
			Entity nearest = null;
			double best = Double.POSITIVE_INFINITY;
			AABB area = new AABB(from, to).inflate(1.0);
			for (Entity entity : level.getEntities(arrow, area, candidate -> hittable(player, candidate))) {
				AABB box = entity.getBoundingBox();
				Vec3 contact = box.clip(from, to).orElse(null);
				if (contact == null && margin > 0) {
					Vec3 edge = box.inflate(margin).clip(from, to).orElse(null);
					if (edge != null && grazesBody(level, arrow, box, edge)) contact = edge;
				}
				if (contact == null) continue;
				double distance = from.distanceToSqr(contact);
				if (distance < best) {
					nearest = entity;
					best = distance;
				}
			}
			if (nearest != null) return new FlightHit(nearest, path.getFirst().distanceTo(from) + Math.sqrt(best));
		}
		return null;
	}

	// Vanilla only needs the lateral ray to reach the actual box before the obstruction.
	private static boolean grazesBody(ServerLevel level, AbstractArrow arrow, AABB box, Vec3 edge) {
		Vec3 centre = box.getCenter();
		if (!loaded(level, edge, centre)) return false;
		Vec3 reachable = level.clipIncludingBorder(new ClipContext(edge, centre, ClipContext.Block.COLLIDER,
			ClipContext.Fluid.NONE, arrow)).getLocation();
		return box.clip(edge, reachable).isPresent();
	}

	private static boolean hittable(ServerPlayer shooter, Entity candidate) {
		return candidate.canBeHitByProjectile() && !shooter.isPassengerOfSameVehicle(candidate)
			&& (!(candidate instanceof Player player) || shooter.canHarmPlayer(player));
	}

	private static boolean touches(AABB box, Vec3 from, Vec3 to) {
		return box.contains(from) || box.contains(to) || box.clip(from, to).isPresent();
	}

	/**
	 * The velocity that takes the arrow from where it is through the centre of the mob, with its vanilla speed and the
	 * shooter's momentum. The aim point starts at the centre and is moved by the miss of each trial flight, which is how a
	 * gun is laid for the drop of its shell; null when the arrow cannot get there or a block is in the way.
	 */
	private static @Nullable Plan solve(ServerLevel level, ServerPlayer player, AbstractArrow arrow, Candidate candidate, ChaseRules rules) {
		Vec3 start = arrow.position();
		Vec3 launched = arrow.getDeltaMovement();
		Vec3 momentum = momentum(player);
		double speed = launched.subtract(momentum).length();
		Vec3 target = candidate.centre();
		Vec3 line = target.subtract(start);
		double distance = line.length();
		if (speed < 0.1 || distance < 1.0E-6) return null;
		Vec3 along = line.scale(1.0 / distance);
		Vec3 aim = target;
		Vec3 velocity = launched;
		double lastMiss = Double.MAX_VALUE;
		for (int round = 0; round < ROUNDS; round++) {
			Vec3 direction = aim.subtract(start).normalize();
			velocity = direction.scale(speed).add(momentum);
			Vec3 crossing = crossing(start, velocity, along, distance, null);
			if (crossing == null) return null;
			Vec3 miss = target.subtract(crossing);
			lastMiss = miss.length();
			if (lastMiss < CONVERGED) break;
			aim = aim.add(miss);
		}
		if (lastMiss > MISS) return null;
		Vec3 direction = velocity.subtract(momentum);
		if (rules.steerSpread() > 0) {
			velocity = arrow.getMovementToShoot(direction.x, direction.y, direction.z, (float) speed, (float) rules.steerSpread())
				.normalize().scale(speed).add(momentum);
		}
		double turn = angleBetween(launched, velocity);
		if (turn <= rules.minTurnDegrees() || turn > rules.maxTurnDegrees()) return null;

		List<Vec3> path = new ArrayList<>();
		if (crossing(start, velocity, along, distance, path) == null) return null;
		AABB box = candidate.mob().getBoundingBox();
		for (int i = 1; i < path.size(); i++) {
			Vec3 from = path.get(i - 1);
			Vec3 to = path.get(i);
			if (!clear(level, player, from, to, true)) return null;
			if (touches(box, from, to)) {
				FlightHit first = entityContact(level, player, arrow, path.subList(0, i + 1));
				if (first != null && first.entity() == candidate.mob()) return new Plan(candidate.mob(), velocity, turn);
				return null;
			}
		}
		return null;
	}

	/**
	 * Walks the flight the way AbstractArrow.tick moves an arrow (the position takes the velocity, then drag, then gravity) and
	 * returns the point where it passes the plane through the mob, or null if it never gets there. path, if given, gets every
	 * position walked, the start and the crossing point included.
	 */
	private static @Nullable Vec3 crossing(Vec3 start, Vec3 velocity, Vec3 along, double distance, @Nullable List<Vec3> path) {
		Vec3 position = start;
		Vec3 v = velocity;
		if (path != null) path.add(position);
		for (int step = 0; step < MAX_STEPS; step++) {
			Vec3 next = position.add(v);
			double before = position.subtract(start).dot(along);
			double after = next.subtract(start).dot(along);
			if (after >= distance) {
				if (after - before < 1.0E-9) return null;
				Vec3 point = position.lerp(next, (distance - before) / (after - before));
				if (path != null) path.add(point);
				return point;
			}
			position = next;
			if (path != null) path.add(position);
			v = afterTick(v);
			// An arrow that has lost its way forward or fallen far under the start never gets there
			if (v.dot(along) <= 0.0 || position.y < start.y - 64.0) return null;
		}
		return null;
	}

	private static Vec3 afterTick(Vec3 velocity) {
		return new Vec3(velocity.x * DRAG, velocity.y * DRAG - GRAVITY, velocity.z * DRAG);
	}

	private static void apply(ServerLevel level, AbstractArrow arrow, Plan plan) {
		arrow.setAttached(TURNED_AT, arrow.tickCount);
		Vec3 velocity = plan.velocity();
		arrow.setDeltaMovement(velocity);
		arrow.setYRot((float) Math.toDegrees(Math.atan2(velocity.x, velocity.z)));
		arrow.setXRot((float) Math.toDegrees(Math.atan2(velocity.y, velocity.horizontalDistance())));
		arrow.yRotO = arrow.getYRot();
		arrow.xRotO = arrow.getXRot();
		Vec3 at = arrow.position();
		level.sendParticles(DUST, at.x, at.y, at.z, 4, 0.12, 0.12, 0.12, 0.0);
		Ambience.CHASE_STEER.playAt(level, at);
	}

	/** The first moments of the paid arrow show the turn with the same dust as its release. */
	public static void trail(AbstractArrow arrow, Vec3 from) {
		if (!(arrow.level() instanceof ServerLevel level) || from.equals(arrow.position()) || from.distanceToSqr(arrow.position()) > 64) return;
		Vec3 to = arrow.position();
		for (int i = 1; i <= 5; i++) {
			Vec3 at = from.lerp(to, i / 5.0);
			level.sendParticles(DUST, at.x, at.y, at.z, 1, 0.025, 0.025, 0.025, 0.0);
		}
	}

	public static boolean leavesTrail(AbstractArrow arrow) {
		Integer turnedAt = arrow.getAttached(TURNED_AT);
		return turnedAt != null && arrow.tickCount - turnedAt < TRAIL_TICKS;
	}

	// What shootFromRotation adds to the arrow: the shooter's own movement, his rise or fall only in the air
	private static Vec3 momentum(ServerPlayer player) {
		Vec3 known = player.getKnownMovement();
		return new Vec3(known.x, player.onGround() ? 0.0 : known.y, known.z);
	}

	// The way a bow's shot goes for a pitch and a yaw (Projectile.shootFromRotation with no roll)
	static Vec3 direction(float xRot, float yRot) {
		return new Vec3(-Mth.sin(yRot * Mth.DEG_TO_RAD) * Mth.cos(xRot * Mth.DEG_TO_RAD), -Mth.sin(xRot * Mth.DEG_TO_RAD),
			Mth.cos(yRot * Mth.DEG_TO_RAD) * Mth.cos(xRot * Mth.DEG_TO_RAD));
	}

	static double angleBetween(Vec3 a, Vec3 b) {
		double lengths = a.length() * b.length();
		if (lengths < 1.0E-12) return 0.0;
		return Math.toDegrees(Math.acos(Mth.clamp(a.dot(b) / lengths, -1.0, 1.0)));
	}

	private static boolean loaded(ServerLevel level, Vec3 from, Vec3 to) {
		return BlockGetter.traverseBlocks(from, to, level,
			(world, pos) -> world.getChunkSource().getChunkNow(SectionPos.blockToSectionCoord(pos.getX()),
				SectionPos.blockToSectionCoord(pos.getZ())) == null ? Boolean.FALSE : null,
			world -> Boolean.TRUE) && level.getChunkSource().getChunkNow(SectionPos.blockToSectionCoord(to.x),
				SectionPos.blockToSectionCoord(to.z)) != null;
	}

	private static boolean clear(ServerLevel level, ServerPlayer player, Vec3 from, Vec3 to, boolean dry) {
		if (!loaded(level, from, to)) return false;
		ClipContext.Fluid fluid = dry ? ClipContext.Fluid.ANY : ClipContext.Fluid.NONE;
		return level.clipIncludingBorder(new ClipContext(from, to, ClipContext.Block.COLLIDER, fluid, player)).getType() == HitResult.Type.MISS;
	}
}
