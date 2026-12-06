package dev.veldar.chase;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import dev.veldar.path.PathCrawler;

import org.jspecify.annotations.Nullable;

/** A loaded-only walk along the shared path service, with replanning at cell centers. */
final class AdderCrawler {
	private static final int GROUND_DROP = 3;
	private static final double BITE_REACH_SQUARED = 1.0;
	private static final double MIN_MOVE = 1E-6;
	private final ServerPlayer owner;
	private final ServerLevel level;
	private final UUID session;
	private final Vec3 impact;
	private final Adder.Rules rules;
	private final AdderVisual visual;
	private @Nullable Mob target;
	private @Nullable BlockPos cell;
	private @Nullable BlockPos destination;
	private List<BlockPos> route = List.of();
	private int nextCell;
	private Vec3 position;
	private int age;
	private int still;

	AdderCrawler(ServerPlayer owner, UUID session, Vec3 impact, Adder.Rules rules) {
		this.owner = owner;
		this.level = owner.level();
		this.session = session;
		this.impact = impact;
		this.rules = rules;
		this.visual = new AdderVisual(level);
		this.position = impact;
	}

	boolean tick() {
		if (!Adder.ownerPresent(owner, level, session) || age >= rules.crawlTicks()) return stop();
		if (age++ == 0 && !findOriginAndTarget()) return stop();
		if (target == null || cell == null || !Adder.targetPresent(level, target)) return stop();
		if (tryBite()) {
			visual.publish(0, true, true);
			return false;
		}

		double distance = walk(target.blockPosition());
		if (distance > MIN_MOVE) {
			still = 0;
			AdderEffects.hiss(level, position, age);
		} else {
			still++;
		}
		boolean struck = tryBite();
		boolean active = !struck && still < rules.stuckTicks() && age < rules.crawlTicks();
		if (active || struck || distance > MIN_MOVE) visual.publish(distance, struck, !active);
		else visual.stop();
		return active;
	}

	private boolean stop() {
		visual.stop();
		return false;
	}

	private boolean tryBite() {
		if (cell == null || target == null || !cell.equals(target.blockPosition())
				|| position.distanceToSqr(target.position()) > BITE_REACH_SQUARED
				|| !PathCrawler.standable(level, cell)) return false;
		Adder.bite(owner, level, session, target, rules);
		return true;
	}

	private boolean findOriginAndTarget() {
		if (rules.search() <= 0.0) return false;
		cell = ground(BlockPos.containing(impact));
		if (cell == null) return false;
		position = Vec3.atBottomCenterOf(cell);
		visual.append(position);
		double rangeSquared = rules.search() * rules.search();
		target = level.getEntitiesOfClass(Mob.class, new AABB(impact, impact).inflate(rules.search()),
			mob -> Adder.targetPresent(level, mob) && mob.distanceToSqr(impact) <= rangeSquared)
			.stream().min(Comparator.comparingDouble(mob -> mob.distanceToSqr(impact))).orElse(null);
		return target != null;
	}

	private @Nullable BlockPos ground(BlockPos top) {
		for (int drop = 0; drop <= GROUND_DROP; drop++) {
			BlockPos feet = top.below(drop);
			if (!PathCrawler.isAir(level, feet)) return null;
			if (PathCrawler.standable(level, feet)) return feet;
		}
		return null;
	}

	private double walk(BlockPos targetCell) {
		double remaining = rules.speed();
		while (remaining > MIN_MOVE) {
			BlockPos from = cell;
			if (from == null || !PathCrawler.standable(level, from)) break;
			Vec3 start = Vec3.atBottomCenterOf(from);
			boolean atCenter = position.equals(start);
			if (atCenter && !targetCell.equals(destination) && !plan(from, targetCell)) break;
			if (nextCell >= route.size()) break;

			BlockPos to = route.get(nextCell);
			if (destination != null && (!PathCrawler.standable(level, to) || !PathCrawler.clearsStep(level, from, to))) {
				destination = null;
				if (atCenter) continue;
			}
			Vec3 end = Vec3.atBottomCenterOf(to);
			// Until the center is reached, retrace the same horizontal and vertical legs of the old edge.
			boolean retreating = destination == null;
			Vec3 waypoint = retreating ? nextWaypoint(end, start) : nextWaypoint(start, end);
			if (retreating && !retreatClear(waypoint)) break;
			double distance = position.distanceTo(waypoint);
			if (distance <= remaining) {
				position = waypoint;
				remaining -= distance;
			} else {
				position = position.lerp(waypoint, remaining / distance);
				remaining = 0;
			}
			visual.append(position);
			if (!retreating && position.equals(end)) {
				cell = to;
				nextCell++;
				if (cell.equals(targetCell)) break;
			}
		}
		return rules.speed() - remaining;
	}

	private boolean plan(BlockPos from, BlockPos targetCell) {
		// The acquisition radius selects a target. The shared node cap bounds the search around obstacles.
		var search = PathCrawler.search(level, from, PathCrawler.MAX_NODES, candidate -> candidate.equals(targetCell) ? targetCell : null, null);
		if (search.busy() || search.route() == null) return false;
		destination = targetCell;
		route = search.route().cells();
		nextCell = 1;
		return true;
	}

	private Vec3 nextWaypoint(Vec3 start, Vec3 end) {
		// Keep the vertical leg on the lower side's column so a step never cuts through a block.
		if (end.y > start.y && position.y < end.y) return new Vec3(start.x, end.y, start.z);
		if (end.y < start.y && (position.x != end.x || position.z != end.z)) return new Vec3(end.x, start.y, end.z);
		return end;
	}

	private boolean retreatClear(Vec3 waypoint) {
		// An axis-aligned leg spans at most one block. An obstruction at either end stops the retreat.
		// At a shared face, the retreat starts on the side it moves into.
		BlockPos first = BlockPos.containing(Math.nextAfter(position.x, waypoint.x),
			Math.nextAfter(position.y, waypoint.y), Math.nextAfter(position.z, waypoint.z));
		BlockPos last = BlockPos.containing(waypoint);
		return PathCrawler.isAir(level, first) && PathCrawler.isAir(level, first.above())
			&& (first.equals(last) || PathCrawler.isAir(level, last) && PathCrawler.isAir(level, last.above()));
	}

}
