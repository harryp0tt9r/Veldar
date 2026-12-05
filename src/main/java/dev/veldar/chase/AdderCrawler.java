package dev.veldar.chase;

import java.util.Comparator;
import java.util.List;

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

	AdderCrawler(ServerPlayer owner, Vec3 impact, Adder.Rules rules) {
		this.owner = owner;
		this.level = owner.level();
		this.impact = impact;
		this.rules = rules;
		this.position = impact;
	}

	boolean tick() {
		if (!Adder.ownerPresent(owner, level) || age >= rules.crawlTicks()) return false;
		if (age++ == 0 && !findOriginAndTarget()) return false;
		if (target == null || cell == null || !Adder.targetPresent(level, target)) return false;
		if (tryBite()) return false;

		Vec3 before = position;
		walk(target.blockPosition());
		Vec3 movement = position.subtract(before);
		if (movement.lengthSqr() > MIN_MOVE * MIN_MOVE) {
			still = 0;
			AdderEffects.movement(level, position, movement.normalize(), age);
		} else {
			still++;
		}
		return !tryBite() && still < rules.stuckTicks() && age < rules.crawlTicks();
	}

	private boolean tryBite() {
		if (cell == null || target == null || !cell.equals(target.blockPosition())
				|| position.distanceToSqr(target.position()) > BITE_REACH_SQUARED
				|| !PathCrawler.standable(level, cell)) return false;
		Adder.bite(owner, level, target, rules);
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

	private void walk(BlockPos targetCell) {
		BlockPos from = cell;
		if (from == null || !PathCrawler.standable(level, from)) return;
		if (position.equals(Vec3.atBottomCenterOf(from)) && !targetCell.equals(destination)) {
			int maxSteps = (int) Math.floor((rules.crawlTicks() - age + 1) * rules.speed());
			var search = PathCrawler.search(level, from, maxSteps, candidate -> candidate.equals(targetCell) ? targetCell : null, null);
			if (search.busy()) return;
			destination = targetCell;
			route = search.route() == null ? List.of() : search.route().cells();
			nextCell = 1;
		}
		if (nextCell >= route.size()) return;
		BlockPos to = route.get(nextCell);
		if (!PathCrawler.standable(level, to) || !PathCrawler.clearsStep(level, from, to)) {
			destination = null;
			return;
		}
		Vec3 end = Vec3.atBottomCenterOf(to);
		// Put the vertical leg on the lower side's column so a step never cuts through a block.
		Vec3 elbow = end.y > from.getY() ? new Vec3(from.getX() + 0.5, end.y, from.getZ() + 0.5)
			: new Vec3(end.x, from.getY(), end.z);
		double toElbow = position.distanceTo(elbow);
		boolean pastElbow = end.y >= from.getY() ? position.y == end.y : position.y < from.getY();
		if (pastElbow) {
			position = moveTowards(position, end, rules.speed());
		} else if (toElbow < rules.speed()) {
			position = moveTowards(elbow, end, rules.speed() - toElbow);
		} else {
			position = moveTowards(position, elbow, rules.speed());
		}
		if (position.equals(end)) {
			cell = to;
			nextCell++;
		}
	}

	private static Vec3 moveTowards(Vec3 from, Vec3 to, double speed) {
		double distance = from.distanceTo(to);
		return distance <= speed ? to : from.lerp(to, speed / distance);
	}
}
