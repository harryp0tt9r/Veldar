package dev.veldar.shrine;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

final class StormPursuit {
	private static final int SHOT_WINDOW = 80;
	private static final int LOCK_DURATION = 100;
	private static final int REACQUIRE_DELAY = 60;
	private static final int PATH_INTERVAL = 12;
	private static final int PATH_FAILURE_LIMIT = 3;
	private static final int PATH_DETOUR_ALLOWANCE = 8;
	private static final double FAR_RANGE_SQUARED = 7.5 * 7.5;

	private final DryWindSpirit spirit;
	private final Map<UUID, Long> firstShot = new HashMap<>();
	private @Nullable UUID target;
	private long expires;
	private long canAcquireAt;
	private long nextPath;
	private int pathFailures;

	StormPursuit(DryWindSpirit spirit) {
		this.spirit = spirit;
	}

	@Nullable UUID target() {
		return target;
	}

	void record(ServerPlayer shooter, long now) {
		var link = spirit.getAttached(ShrineTrials.BOSS);
		if (target != null || now < canAcquireAt || link == null || !ShrineTrials.inArena(shooter, link)
				|| spirit.distanceToSqr(shooter) <= FAR_RANGE_SQUARED) return;
		firstShot.values().removeIf(tick -> now - tick > SHOT_WINDOW);
		var previous = firstShot.put(shooter.getUUID(), now);
		if (previous == null) return;
		target = shooter.getUUID();
		spirit.getNavigation().setRequiredPathLength(2 * ShrineTrials.arenaRadius(link) + PATH_DETOUR_ALLOWANCE);
		expires = now + LOCK_DURATION;
		nextPath = now;
		pathFailures = 0;
		firstShot.clear();
	}

	ServerPlayer select(List<ServerPlayer> participants, ServerPlayer fallback, long now) {
		if (target == null) return fallback;
		if (now < expires) {
			for (var player : participants) {
				if (target.equals(player.getUUID())) return player;
			}
		}
		release(now);
		return fallback;
	}

	void navigate(ServerPlayer player, long now) {
		if (now < nextPath) return;
		nextPath = now + PATH_INTERVAL;
		var link = spirit.getAttached(ShrineTrials.BOSS);
		if (link == null) return;
		var navigation = spirit.getNavigation();
		var path = pathTo(player, link);
		boolean reachable = path != null && path.canReach();
		if (reachable) {
			for (int index = 0; index < path.getNodeCount(); index++) {
				if (!ShrineTrials.inArena(Vec3.atBottomCenterOf(path.getNodePos(index)), link)) {
					reachable = false;
					break;
				}
			}
		}
		if (reachable && navigation.moveTo(path, target != null ? 1.24 : 1.05)) {
			pathFailures = 0;
		} else {
			navigation.stop();
			if (target != null && ++pathFailures >= PATH_FAILURE_LIMIT) release(now);
		}
	}

	private @Nullable Path pathTo(ServerPlayer player, ShrineTrials.BossLink link) {
		var navigation = spirit.getNavigation();
		var feet = player.blockPosition();
		if (ShrineTrials.inArena(Vec3.atBottomCenterOf(feet), link)) return navigation.createPath(player, 0);

		// The player can stand inside the arena while the center of their block is outside.
		var adjacent = new HashSet<BlockPos>();
		for (var direction : Direction.Plane.HORIZONTAL) {
			var position = feet.relative(direction);
			if (ShrineTrials.inArena(Vec3.atBottomCenterOf(position), link)) adjacent.add(position);
		}
		return adjacent.isEmpty() ? null : navigation.createPath(adjacent, 0);
	}

	void release(long now) {
		if (target == null) return;
		target = null;
		firstShot.clear();
		canAcquireAt = now + REACQUIRE_DELAY;
		nextPath = now;
		pathFailures = 0;
		spirit.getNavigation().setRequiredPathLength(16);
		spirit.getNavigation().stop();
	}

	void reset() {
		target = null;
		firstShot.clear();
		canAcquireAt = 0;
		nextPath = 0;
		pathFailures = 0;
	}
}
