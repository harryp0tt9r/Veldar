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

/** A loaded-only walk along the shared path service, with replanning at cell centers for moving targets. */
final class AdderCrawler {
	private static final int GROUND_DROP = 3;
	private static final double BITE_REACH_SQUARED = 1.0;
	private static final double MIN_MOVE = 1E-6;
	private final ServerPlayer owner;
	private final ServerLevel level;
	private final UUID session;
	private final Vec3 impact;
	private final Adder.Rules rules;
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
		this.position = impact;
	}

	boolean tick() {
		if (!Adder.ownerPresent(owner, level, session) || age >= rules.crawlTicks()) return false;
		if (age++ == 0 && !findOriginAndTarget()) return false;
		if (target == null || cell == null || !Adder.targetPresent(level, target)) return false;
		if (tryBite()) return false;

		Vec3 before = position;
		double distance = walk(target.blockPosition());
		if (distance > MIN_MOVE) {
			still = 0;
			AdderEffects.movement(level, position, position.subtract(before).normalize(), age);
		} else {
			still++;
		}
		return !tryBite() && still < rules.stuckTicks() && age < rules.crawlTicks();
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
			if (position.equals(Vec3.atBottomCenterOf(from)) && !targetCell.equals(destination) && !plan(from, targetCell)) break;
			if (nextCell >= route.size()) break;

			BlockPos to = route.get(nextCell);
			if (!PathCrawler.standable(level, to) || !PathCrawler.clearsStep(level, from, to)) {
				destination = null;
				break;
			}
			Vec3 end = Vec3.atBottomCenterOf(to);
			Vec3 waypoint = nextWaypoint(from, end);
			double distance = position.distanceTo(waypoint);
			if (distance <= remaining) {
				position = waypoint;
				remaining -= distance;
			} else {
				position = position.lerp(waypoint, remaining / distance);
				remaining = 0;
			}
			if (position.equals(end)) {
				cell = to;
				nextCell++;
				if (cell.equals(targetCell)) break;
			}
		}
		return rules.speed() - remaining;
	}

	private boolean plan(BlockPos from, BlockPos targetCell) {
		// The crawler can follow part of a longer route before its movement timer runs out.
		int maxSteps = (int) Math.ceil(rules.search() * 2.0);
		var search = PathCrawler.search(level, from, maxSteps, candidate -> candidate.equals(targetCell) ? targetCell : null, null);
		if (search.busy() || search.route() == null) return false;
		destination = targetCell;
		route = search.route().cells();
		nextCell = 1;
		return true;
	}

	private Vec3 nextWaypoint(BlockPos from, Vec3 end) {
		// Keep the vertical leg on the lower side's column so a step never cuts through a block.
		if (end.y > from.getY() && position.y < end.y) return new Vec3(from.getX() + 0.5, end.y, from.getZ() + 0.5);
		if (end.y < from.getY() && (position.x != end.x || position.z != end.z)) return new Vec3(end.x, from.getY(), end.z);
		return end;
	}

}
