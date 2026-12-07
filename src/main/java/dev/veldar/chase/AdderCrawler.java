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
import dev.veldar.power.Ambience;

import org.jspecify.annotations.Nullable;

/** A loaded-only walk along the shared path service, with replanning at cell centers. */
final class AdderCrawler {
	private static final int SEARCH_TICKS = 200;
	private static final int RETRY_TICKS = 5;
	private static final int GROUND_DROP = 3;
	private static final double BITE_REACH_SQUARED = 1.0;
	private static final double MIN_MOVE = 1E-6;

	private enum Contact { NONE, BITTEN, BLOCKED }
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
	private final int spawned;
	private int nextSearch;
	private int lastPlan = Integer.MIN_VALUE;
	private int chasing;
	private int still;
	private boolean budgetBusy;

	AdderCrawler(ServerPlayer owner, UUID session, Vec3 impact, Adder.Rules rules) {
		this.owner = owner;
		this.level = owner.level();
		this.session = session;
		this.impact = impact;
		this.rules = rules;
		this.visual = new AdderVisual(level);
		this.position = impact;
		this.spawned = level.getServer().getTickCount();
	}

	boolean tick() {
		if (!Adder.ownerPresent(owner, level, session)) {
			visual.stop();
			return false;
		}
		int now = level.getServer().getTickCount();
		if (cell == null && !findOrigin()) return finish(false, 0);
		if (target == null) {
			int age = now - spawned;
			if (age >= SEARCH_TICKS) return finish(false, 0);
			if (now >= nextSearch || age == SEARCH_TICKS - 1) acquireTarget(now);
			if (target == null) {
				if (age <= 1) AdderEffects.searching(owner, SEARCH_TICKS - age);
				if (age <= 1 || age % 10 == 0) visual.publish(0, false, false);
				return true;
			}
			Adder.refreshSearchSign(owner, this);
		}
		if (!Adder.targetPresent(level, target)) return finish(false, 0);
		Contact contact = tryBite();
		if (contact != Contact.NONE) return finish(contact == Contact.BITTEN, 0);

		chasing++;
		budgetBusy = false;
		double distance = walk(target.blockPosition());
		if (distance > MIN_MOVE) {
			still = 0;
			AdderEffects.moved(level, position, chasing);
		} else if (!budgetBusy) {
			still++;
		}
		contact = tryBite();
		if (contact != Contact.NONE) return finish(contact == Contact.BITTEN, distance);
		if (still >= rules.stuckTicks() || chasing >= rules.crawlTicks()) return finish(false, distance);
		visual.publish(distance, false, false);
		return true;
	}

	int searchRemaining(ServerPlayer player, int tick) {
		if (owner != player || target != null || cell == null || !Adder.ownerPresent(owner, level, session)) return 0;
		return Math.max(0, SEARCH_TICKS - (tick - spawned));
	}

	private boolean finish(boolean struck, double distance) {
		visual.publish(distance, struck, true);
		if (Adder.ownerPresent(owner, level, session)) {
			if (target == null) Adder.refreshSearchSign(owner, this);
			AdderEffects.ended(owner, struck);
			if (!struck && cell != null) Ambience.ADDER_TIMEOUT.playAt(level, position);
		}
		return false;
	}

	private Contact tryBite() {
		if (cell == null || target == null || !cell.equals(target.blockPosition())
				|| position.distanceToSqr(target.position()) > BITE_REACH_SQUARED
				|| !PathCrawler.standable(level, cell)) return Contact.NONE;
		return Adder.bite(owner, level, session, target, rules) ? Contact.BITTEN : Contact.BLOCKED;
	}

	private boolean findOrigin() {
		if (rules.search() <= 0.0) return false;
		cell = ground(BlockPos.containing(impact));
		if (cell == null) return false;
		position = Vec3.atBottomCenterOf(cell);
		visual.append(position);
		Ambience.ADDER_RELEASE.playAt(level, position);
		return true;
	}

	private void acquireTarget(int now) {
		BlockPos from = cell;
		if (from == null) return;
		var search = PathCrawler.search(level, from, PathCrawler.MAX_NODES, () -> {
			double rangeSquared = rules.search() * rules.search();
			Mob found = level.getEntitiesOfClass(Mob.class, new AABB(impact, impact).inflate(rules.search()),
				mob -> Adder.targetPresent(level, mob) && mob.distanceToSqr(impact) <= rangeSquared)
				.stream().min(Comparator.comparingDouble(mob -> mob.distanceToSqr(impact))).orElse(null);
			if (found == null) return null;
			target = found;
			BlockPos feet = found.blockPosition();
			return candidate -> candidate.equals(feet) ? feet : null;
		}, null, found -> false);
		nextSearch = now + (search.busy() ? 1 : RETRY_TICKS);
		if (target != null) lastPlan = now;
		if (search.route() != null) follow(search.route());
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
		int now = level.getServer().getTickCount();
		if (lastPlan == now) return false;
		lastPlan = now;
		// The acquisition radius selects a target. The shared node cap bounds the search around obstacles.
		var search = PathCrawler.search(level, from, PathCrawler.MAX_NODES, candidate -> candidate.equals(targetCell) ? targetCell : null, null);
		budgetBusy = search.busy();
		if (search.route() == null) return false;
		follow(search.route());
		return true;
	}

	private void follow(PathCrawler.Route<BlockPos> planned) {
		destination = planned.target();
		route = planned.cells();
		nextCell = 1;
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
