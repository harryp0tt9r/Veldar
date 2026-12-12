package dev.veldar.chase;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
	private enum Acquisition { BUSY, EMPTY, FOUND }
	private record Candidate(Mob mob, BlockPos feet, int priority) {
	}
	private final ServerPlayer owner;
	private final ServerLevel level;
	private final UUID session;
	private final Vec3 impact;
	private final Adder.Rules rules;
	private final AdderVisual visual;
	private final Set<UUID> reserved;
	private final boolean secondary;
	private @Nullable Mob direct;
	private boolean releaseSecond;
	private boolean reacquiring;
	private int chaseUntil;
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

	AdderCrawler(ServerPlayer owner, UUID session, Vec3 impact, Adder.Rules rules, @Nullable Mob direct,
			Set<UUID> reserved, boolean releaseSecond, boolean secondary) {
		this.owner = owner;
		this.level = owner.level();
		this.session = session;
		this.impact = impact;
		this.rules = rules;
		this.direct = direct;
		this.reserved = reserved;
		this.releaseSecond = releaseSecond;
		this.secondary = secondary;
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
		// If impact ran before this end-of-tick pass, defer direct-target validation to the next tick.
		if (direct != null && now == spawned) return true;
		if (cell == null && !findOrigin()) return !secondary && finish(false, 0);
		if (target != null && !Adder.targetPresent(level, target)) {
			if (reacquiring || !target.isDeadOrDying()) return finish(false, 0);
			reacquiring = true;
			target = null;
			destination = null;
			still = 0;
		}
		if (target == null) {
			if (reacquiring) {
				if (now >= chaseUntil) return finish(false, 0);
				// Return along the existing edge to a valid cell center before planning the new route.
				double retreat = walk(null);
				if (retreat > MIN_MOVE || !position.equals(Vec3.atBottomCenterOf(cell))) {
					if (retreat <= MIN_MOVE && ++still >= rules.stuckTicks()) return finish(false, 0);
					if (retreat > MIN_MOVE) still = 0;
					visual.publish(retreat, false, false);
					return true;
				}
				Acquisition result = acquireTarget(now);
				if (result == Acquisition.BUSY) return true;
				if (result == Acquisition.EMPTY) return finish(false, 0);
			} else {
				int age = now - spawned;
				if (age >= SEARCH_TICKS) return secondary ? false : finish(false, 0);
				Acquisition result = now >= nextSearch || age == SEARCH_TICKS - 1 ? acquireTarget(now) : Acquisition.EMPTY;
				if (result != Acquisition.FOUND) {
					if (secondary) return result == Acquisition.BUSY;
					if (age <= 1) AdderEffects.searching(owner, SEARCH_TICKS - age);
					if (age <= 1 || age % 10 == 0) visual.publish(0, false, false);
					return true;
				}
				chaseUntil = now + rules.crawlTicks();
				if (secondary) showRelease();
				else Adder.refreshSearchSign(owner, this);
			}
		}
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
		if (still >= rules.stuckTicks() || now + 1 >= chaseUntil) return finish(false, distance);
		visual.publish(distance, false, false);
		return true;
	}

	int searchRemaining(ServerPlayer player, int tick) {
		if (owner != player || target != null || secondary || reacquiring || cell == null || !Adder.ownerPresent(owner, level, session)) return 0;
		return Math.max(0, SEARCH_TICKS - (tick - spawned));
	}

	private boolean finish(boolean struck, double distance) {
		visual.publish(distance, struck, true);
		if (Adder.ownerPresent(owner, level, session)) {
			if (target == null && !secondary && !reacquiring) Adder.refreshSearchSign(owner, this);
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
		if (!secondary) showRelease();
		return true;
	}

	private void showRelease() {
		visual.append(position);
		Ambience.ADDER_RELEASE.playAt(level, position);
	}

	private Acquisition acquireTarget(int now) {
		BlockPos from = cell;
		if (from == null) return Acquisition.EMPTY;
		Map<BlockPos, Candidate> byFeet = new HashMap<>();
		List<Mob> candidates = new ArrayList<>();
		var search = PathCrawler.search(level, from, PathCrawler.MAX_NODES, () -> {
			double rangeSquared = rules.search() * rules.search();
			candidates.addAll(level.getEntitiesOfClass(Mob.class, new AABB(impact, impact).inflate(rules.search()),
				mob -> !reserved.contains(mob.getUUID()) && Adder.targetPresent(level, mob) && mob.distanceToSqr(impact) <= rangeSquared));
			if (candidates.isEmpty()) return null;
			candidates.sort(Comparator.comparing((Mob mob) -> mob != direct)
				.thenComparingDouble(mob -> mob.distanceToSqr(impact)).thenComparing(Mob::getUUID));
			for (int i = 0; i < candidates.size(); i++) {
				Mob mob = candidates.get(i);
				BlockPos feet = mob.blockPosition();
				byFeet.putIfAbsent(feet, new Candidate(mob, feet, -i));
			}
			return byFeet::get;
		}, Candidate::priority, candidate -> candidate.priority() == 0);
		nextSearch = now + (search.busy() ? 1 : RETRY_TICKS);
		if (search.busy()) return Acquisition.BUSY;
		if (search.route() == null) return Acquisition.EMPTY;
		lastPlan = now;
		Candidate found = search.route().target();
		target = found.mob();
		reserved.add(target.getUUID());
		direct = null;
		follow(search.route().cells(), found.feet());
		if (releaseSecond) {
			releaseSecond = false;
			if (candidates.size() > 1) {
				Adder.secondCrawler(new AdderCrawler(owner, session, impact, rules, null, reserved, false, true), level);
			}
		}
		return Acquisition.FOUND;
	}

	private @Nullable BlockPos ground(BlockPos top) {
		for (int drop = 0; drop <= GROUND_DROP; drop++) {
			BlockPos feet = top.below(drop);
			if (!PathCrawler.isAir(level, feet)) return null;
			if (PathCrawler.standable(level, feet)) return feet;
		}
		return null;
	}

	private double walk(@Nullable BlockPos targetCell) {
		double remaining = rules.speed();
		while (remaining > MIN_MOVE) {
			BlockPos from = cell;
			if (from == null || !PathCrawler.standable(level, from)) break;
			Vec3 start = Vec3.atBottomCenterOf(from);
			boolean atCenter = position.equals(start);
			if (atCenter && (targetCell == null || !targetCell.equals(destination) && !plan(from, targetCell))) break;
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
		follow(search.route().cells(), search.route().target());
		return true;
	}

	private void follow(List<BlockPos> cells, BlockPos feet) {
		destination = feet;
		route = cells;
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
