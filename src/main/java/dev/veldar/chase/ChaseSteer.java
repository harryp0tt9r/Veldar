package dev.veldar.chase;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import dev.veldar.mana.DripService;
import dev.veldar.mana.ManaService;
import dev.veldar.power.Ambience;

/**
 * The course correction of the Гон (docs/powers/snake_tongue.md): when the owner shoots the genuine bow, an arrow tagged by the
 * bow (Chase.tag) is turned once, at the shot, toward the mob with a След that lies within the cone of the aim. The bow calls
 * it from its shootProjectile, after vanilla has given the arrow its direction (shootFromRotation overwrites any change made
 * earlier, docs/dev/powers/snake_tongue.md).
 * <ol>
 * <li><b>Who.</b> The mobs carrying a live След (anyone's) whose centre is within coneDegrees (6) of the direction the shooter
 * aims, within steerRange (32) blocks of his eyes, with a clear line from the eyes to the centre; the smallest angle wins. A
 * player is never found: only mobs carry a След.</li>
 * <li><b>How.</b> The arrow keeps its vanilla speed and the momentum the shooter gives it; only the direction is solved so that
 * the flight, with the arrow's own drag (0.99) and gravity (0.05) in the order AbstractArrow.tick applies them, passes through
 * the centre of the mob. The solved flight is walked in steps and refused if a block stands in its way, or if the arrow, drawn
 * too weakly, cannot get there at all. A turn of less than minTurnDegrees is no turn. The arrow then flies with the
 * steerSpread inaccuracy of its own (0.2 of the bow's), and is never steered again.</li>
 * <li><b>The price.</b> A real turn calls the drop once (ManaService.drip, trigger arrow). Paid, the arrow is turned, with a
 * spark of swamp dust and a faint hiss; weak (under the line), the arrow flies as aimed and nothing is taken. No target, no
 * turn, no drop. A creative or spectator shooter pays nothing (DripService).</li>
 * </ol>
 * Server thread only.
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
		if (!player.getUUID().equals(Chase.shooterOf(arrow))) return false;
		ChaseRules rules = Chase.rules();
		if (!rules.steer()) return false;
		Vec3 eye = player.getEyePosition();
		Vec3 look = direction(player.getXRot(), player.getYRot() + angle);
		Plan plan = plan(level, player, arrow, eye, look, rules);
		if (plan == null || plan.turnDegrees() <= rules.minTurnDegrees()) return false;
		// A real turn asks for the drop; weak, the arrow flies as aimed
		if (ManaService.drip(player, Chase.POWER, Chase.TRIGGER) == DripService.Result.WEAK) return false;
		apply(level, player, arrow, plan, rules);
		return true;
	}

	/**
	 * Finds the mob and solves the flight, or null when there is none to steer at. Nothing is changed and nothing is paid.
	 */
	static @Nullable Plan plan(ServerLevel level, ServerPlayer player, AbstractArrow arrow, Vec3 eye, Vec3 look, ChaseRules rules) {
		List<Candidate> found = new ArrayList<>();
		for (Mob mob : Chase.carriers(level.getServer())) {
			if (mob.level() != level) continue;
			Vec3 centre = mob.getBoundingBox().getCenter();
			Vec3 to = centre.subtract(eye);
			double distance = to.length();
			if (distance < 1.0E-6 || distance > rules.steerRange()) continue;
			double angle = Math.toDegrees(Math.acos(Mth.clamp(to.dot(look) / distance, -1.0, 1.0)));
			if (angle <= rules.coneDegrees()) found.add(new Candidate(mob, centre, angle, distance));
		}
		found.sort(Comparator.comparingDouble(Candidate::angle).thenComparingDouble(Candidate::distance));
		for (Candidate candidate : found) {
			if (!clear(level, player, eye, candidate.centre())) continue;
			Plan plan = solve(level, player, arrow, candidate);
			if (plan != null) return plan;
		}
		return null;
	}

	private record Candidate(Mob mob, Vec3 centre, double angle, double distance) {
	}

	/**
	 * The velocity that takes the arrow from where it is through the centre of the mob, with its vanilla speed and the
	 * shooter's momentum. The aim point starts at the centre and is moved by the miss of each trial flight, which is how a
	 * gun is laid for the drop of its shell; null when the arrow cannot get there or a block is in the way.
	 */
	private static @Nullable Plan solve(ServerLevel level, ServerPlayer player, AbstractArrow arrow, Candidate candidate) {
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
		// The solved flight must be free of blocks all the way to the mob
		List<Vec3> path = new ArrayList<>();
		if (crossing(start, velocity, along, distance, path) == null) return null;
		for (int i = 1; i < path.size(); i++) {
			if (!clear(level, player, path.get(i - 1), path.get(i))) return null;
		}
		return new Plan(candidate.mob(), velocity, angleBetween(launched, velocity));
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
			v = new Vec3(v.x * DRAG, v.y * DRAG - GRAVITY, v.z * DRAG);
			// An arrow that has lost its way forward or fallen far under the start never gets there
			if (v.dot(along) <= 0.0 || position.y < start.y - 64.0) return null;
		}
		return null;
	}

	// Turns the arrow: the solved direction with the steered arrow's spread, the vanilla speed, the shooter's momentum on top
	private static void apply(ServerLevel level, ServerPlayer player, AbstractArrow arrow, Plan plan, ChaseRules rules) {
		Vec3 momentum = momentum(player);
		Vec3 direction = plan.velocity().subtract(momentum);
		arrow.shoot(direction.x, direction.y, direction.z, (float) direction.length(), (float) rules.steerSpread());
		arrow.setDeltaMovement(arrow.getDeltaMovement().add(momentum));
		Vec3 at = arrow.position();
		level.sendParticles(new DustParticleOptions(Chase.SWAMP, 0.8F), at.x, at.y, at.z, 4, 0.12, 0.12, 0.12, 0.0);
		Ambience.CHASE_STEER.playAt(level, at);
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

	// Nothing solid between the points: the same clip the arrow's own flight is checked with
	static boolean clear(ServerLevel level, ServerPlayer player, Vec3 from, Vec3 to) {
		return level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)).getType() == HitResult.Type.MISS;
	}
}
