package dev.veldar.shrine;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import dev.veldar.Veldar;
import dev.veldar.fx.Mote;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

final class RelicAttacks {
	static final int WARNING_TICKS = 24;
	private static final int COOLDOWN = 255;
	private static final int TRAIL_TICKS = 48;
	private static final double BOLT_SPEED = .92;
	private static final double BOLT_TURN = Math.toRadians(7);
	private final DryWindSpirit spirit;

	private List<Vec3> plan = List.of();
	private @Nullable UUID planTarget;
	private @Nullable UUID anchorHelper;
	private @Nullable Mark ashMark;
	private @Nullable Mark boltMark;
	private long nextUse;
	private List<Vec3> trench = List.of();
	private long trenchEnds;
	private @Nullable AttributeModifier trenchSlow;
	private final Set<ServerPlayer> slowed = new HashSet<>();
	private List<Vec3> trail = List.of();
	private long trailEnds;
	private final List<Star> stars = new ArrayList<>();
	private long starsEnd;
	private @Nullable Bolt bolt;
	private @Nullable UUID protector;
	private float transferRemaining;
	private long protectionEnds;
	private boolean rageReady;
	private boolean raging;

	RelicAttacks(DryWindSpirit spirit) {
		this.spirit = spirit;
	}

	List<Vec3> points() {
		if (!plan.isEmpty()) return plan;
		if (!stars.isEmpty()) return stars.stream().map(Star::point).toList();
		if (!trench.isEmpty()) return trench;
		return trail;
	}

	float transferRemaining() {
		return transferRemaining;
	}

	void clear() {
		plan = List.of();
		planTarget = null;
		anchorHelper = null;
		ashMark = null;
		boltMark = null;
		nextUse = 0;
		clearTrench();
		trail = List.of();
		stars.clear();
		bolt = null;
		protector = null;
		transferRemaining = 0;
		rageReady = false;
		raging = false;
	}

	void mark(ServerPlayer player, long now) {
		if (ashMark == null && now >= nextUse) ashMark = new Mark(player.getUUID(), player.position(), now + 100);
	}

	void markForBolt(ServerPlayer player, long now) {
		if (boltMark == null || now >= boltMark.expires()) boltMark = new Mark(player.getUUID(), player.position(), now + 65);
	}

	boolean holdHelper(DryWindSpirit helper, DryWindSpirit.Phase phase) {
		if (helper.getUUID().equals(anchorHelper)) return true;
		return helper.helperRole() == ShrineMasters.WINDFALL && (phase == DryWindSpirit.Phase.ARTIFACT
			|| (phase == DryWindSpirit.Phase.WINDUP || phase == DryWindSpirit.Phase.STRIKE) && raging);
	}

	boolean waitForFlank(ServerLevel level) {
		if (!rageReady) return false;
		var helper = spirit.relicHelper(level);
		return helper != null && (helper.phase() == DryWindSpirit.Phase.WINDUP || helper.phase() == DryWindSpirit.Phase.STRIKE);
	}

	boolean begin(ServerLevel level, ServerPlayer player, long now, ShrineMasters master) {
		if (now < nextUse || master == ShrineMasters.STORM_PETREL) return false;
		var link = spirit.getAttached(ShrineTrials.BOSS);
		if (link == null) return false;
		if (master != ShrineMasters.DRY_WIND && (spirit.distanceToSqr(player) > 100 || !spirit.hasLineOfSight(player))) {
			return false;
		}
		var helper = spirit.relicHelper(level);
		var mark = master == ShrineMasters.DRY_WIND ? ashMark : master == ShrineMasters.SNAKE_TONGUE ? boltMark : null;
		if (mark != null) {
			var tagged = level.getServer().getPlayerList().getPlayer(mark.target());
			if (tagged != null && tagged.level() == level && tagged.isAlive() && !tagged.isCreative() && !tagged.isSpectator()
					&& ShrineTrials.inArena(tagged, link) && (master == ShrineMasters.DRY_WIND
						|| spirit.distanceToSqr(tagged) <= 100 && spirit.hasLineOfSight(tagged))) player = tagged;
		}
		plan = switch (master) {
			case DRY_WIND -> ashMark != null && ashMark.target().equals(player.getUUID()) && safeGround(level, link, ashMark.centre())
				? List.of(ashMark.centre()) : List.of();
			case WINDFALL -> spirit.distanceToSqr(player) <= 25 ? List.of(spirit.position()) : List.of();
			case GREAT_SERPENT -> crack(level, link, player, helper);
			case EARTH_RUMBLE -> trench(level, link, player);
			case NIGHT_HAG, LODESTAR -> anchor(level, link, player, helper);
			case IRON_HEART -> helper != null && linked(level, link, helper) ? List.of(helper.position()) : List.of();
			case STARFALL -> stars(level, link, player, helper);
			case SNAKE_TONGUE -> List.of(spirit.getEyePosition().add(0, -.2, 0), player.position().add(0, 1, 0));
			default -> List.of();
		};
		if (plan.isEmpty()) return false;
		planTarget = player.getUUID();
		anchorHelper = null;
		if (helper != null && (master == ShrineMasters.IRON_HEART
				|| (master == ShrineMasters.NIGHT_HAG || master == ShrineMasters.LODESTAR)
					&& helper.position().distanceToSqr(plan.getFirst()) <= 1)) anchorHelper = helper.getUUID();
		if (master == ShrineMasters.DRY_WIND) ashMark = null;
		if (master == ShrineMasters.SNAKE_TONGUE) boltMark = null;
		boltMark = null;
		nextUse = now + COOLDOWN;
		spirit.playSound(cue(master), 1.45F, master == ShrineMasters.WINDFALL ? .67F : 1.15F);
		showWarning(level, master);
		return true;
	}

	void resolve(ServerLevel level, List<ServerPlayer> players, long now, ShrineMasters master) {
		var link = spirit.getAttached(ShrineTrials.BOSS);
		if (link == null || plan.isEmpty()) return;
		var origin = plan.getFirst();
		var helper = spirit.relicHelper(level);
		boolean anchored = anchorHelper == null || helper != null && anchorHelper.equals(helper.getUUID())
			&& linked(level, link, helper) && within(helper.position(), origin, 2.8);
		switch (master) {
			case DRY_WIND -> {
				var marked = players.stream().filter(player -> player.getUUID().equals(planTarget)).findFirst();
				if (marked.isPresent() && exposed(level, marked.get(), origin, 2.25)) {
					damageZone(level, players, plan, 2.25, 4);
					impact(level, master, origin);
				}
			}
			case WINDFALL -> {
				rageReady = within(spirit.position(), origin, 1.5);
				if (rageReady) impact(level, master, spirit.position());
			}
			case GREAT_SERPENT -> {
				var reachable = recheckCrack(level, link);
				if (reachable.size() >= 2) {
					damageZone(level, players, reachable, .72, 7);
					showLine(level, Mote.Shape.SPARK.of(master.color, 1.65F), reachable);
					impact(level, master, reachable.getLast());
				}
			}
			case EARTH_RUMBLE -> {
				trench = recheckTrench(level, link, plan);
				if (trench.size() >= 3) {
					trenchSlow = new AttributeModifier(Veldar.id("shrine_trench/" + spirit.getUUID()), -.35,
						AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
					trenchEnds = now + 34;
				} else {
					clearTrench();
				}
				protect(level, link, helper, now + 72, 5);
			}
			case NIGHT_HAG, LODESTAR -> {
				if (anchored && validAnchor(level, link, origin) && players.stream().noneMatch(player ->
						player.getBoundingBox().intersects(spirit.getBoundingBox().move(origin.subtract(spirit.position()))))) {
					impact(level, master, spirit.position());
					spirit.snapTo(origin);
					spirit.setDeltaMovement(Vec3.ZERO);
					impact(level, master, origin);
				}
			}
			case IRON_HEART -> {
				if (anchored) protect(level, link, helper, now + 78, 16);
			}
			case STARFALL -> {
				stars.clear();
				stars.add(new Star(plan.getFirst(), .66, .35));
				if (plan.size() > 1) stars.add(new Star(plan.getLast(), .52, .28));
				starsEnd = now + 55;
			}
			case SNAKE_TONGUE -> {
				var target = planTarget;
				if (target != null && spirit.getEyePosition().distanceToSqr(origin) < 1
						&& clear(level, spirit.getEyePosition(), origin)) {
					var aim = plan.getLast().subtract(origin).normalize();
					bolt = new Bolt(target, origin, aim, now + 18);
				}
			}
			default -> { }
		}
		plan = List.of();
		planTarget = null;
		anchorHelper = null;
	}

	int windup(ShrineMasters master, int usual) {
		if (master != ShrineMasters.WINDFALL || !rageReady) return usual;
		rageReady = false;
		raging = true;
		return Math.min(usual, 17);
	}

	int strikeDuration(ShrineMasters master, int usual) {
		return master == ShrineMasters.WINDFALL && raging ? usual - 3 : usual;
	}

	int recovery(ShrineMasters master, int usual) {
		if (master != ShrineMasters.WINDFALL || !raging) return usual;
		raging = false;
		return 30;
	}

	void leaveTrail(ServerLevel level, Vec3 start, long now) {
		var link = spirit.getAttached(ShrineTrials.BOSS);
		if (link == null || now < nextUse || start.distanceToSqr(spirit.position()) < 2.25) return;
		var route = segment(level, link, start, spirit.position());
		if (route.size() < 3) return;
		trail = route;
		trailEnds = now + TRAIL_TICKS;
		nextUse = now + 155;
		spirit.playSound(cue(ShrineMasters.STORM_PETREL), 1.15F, 1.55F);
	}

	boolean onTrail(Vec3 position, long now) {
		return now < trailEnds && trail.stream().anyMatch(point -> within(position, point, 1.35));
	}

	void tick(ServerLevel level, List<ServerPlayer> players, long now, ShrineMasters master) {
		var link = spirit.getAttached(ShrineTrials.BOSS);
		if (link == null) return;
		if (ashMark != null) {
			if (now >= ashMark.expires()) ashMark = null;
			else if (now % 7 == 0) {
				players.stream().filter(player -> player.getUUID().equals(ashMark.target())).findFirst()
					.ifPresent(player -> DryWindSpirit.show(level, roleMote(master), player.position().add(0, 1.1, 0)));
			}
		}
		if (boltMark != null) {
			if (now >= boltMark.expires()) boltMark = null;
			else if (now % 7 == 0) {
				players.stream().filter(player -> player.getUUID().equals(boltMark.target())).findFirst()
					.ifPresent(player -> DryWindSpirit.show(level, Mote.Shape.SEAL.of(master.color, 1.25F),
						player.position().add(0, 1.35, 0)));
			}
		}
		if ((rageReady || raging) && now % 4 == 0) {
			level.sendParticles(roleMote(master), spirit.getX(), spirit.getY() + 1.1, spirit.getZ(),
				7, .35, .43, .35, .035);
		}
		if (!plan.isEmpty() && spirit.phase() == DryWindSpirit.Phase.ARTIFACT && now % 4 == 0) showWarning(level, master);
		if (!trail.isEmpty()) {
			if (now >= trailEnds) trail = List.of();
			else if (now % 5 == 0) showLine(level, Mote.Shape.FEATHER.of(master.color, 1.15F), trail);
		}
		if (!trench.isEmpty()) {
			if (now >= trenchEnds) clearTrench();
			else tickTrench(level, link, players, now);
		}
		if (!stars.isEmpty()) {
			if (now >= starsEnd) stars.clear();
			else tickStars(level, link, players, now);
		}
		if (bolt != null) tickBolt(level, link, players, now);
		if (protector != null) {
			var helper = spirit.relicHelper(level);
			if (now >= protectionEnds || helper == null || !protector.equals(helper.getUUID()) || !linked(level, link, helper)) {
				if (master == ShrineMasters.IRON_HEART && now < protectionEnds) spirit.shieldLinkBroken(now);
				protector = null;
				transferRemaining = 0;
			} else if (now % 4 == 0) {
				drawLink(level, roleMote(master), spirit.getEyePosition(), helper.getEyePosition());
			}
		}
	}

	float transfer(ServerLevel level, DamageSource source, float damage) {
		if (protector == null || transferRemaining <= 0 || level.getGameTime() >= protectionEnds) return 0;
		var link = spirit.getAttached(ShrineTrials.BOSS);
		var helper = spirit.relicHelper(level);
		if (link == null || helper == null || !protector.equals(helper.getUUID()) || !linked(level, link, helper)) return 0;
		boolean single = ShrineMasters.EARTH_RUMBLE.id().equals(spirit.masterId());
		float share = Math.min(transferRemaining, damage * (single ? .4F : .3F));
		float before = helper.getHealth();
		helper.hurtServer(level, source, share);
		float accepted = Math.min(share, before - helper.getHealth());
		if (accepted <= 0) return 0;
		transferRemaining = single ? 0 : Math.max(0, transferRemaining - accepted);
		if (transferRemaining == 0) {
			protector = null;
			if (!single) spirit.shieldLinkBroken(level.getGameTime());
		}
		impact(level, ShrineMasters.byId(spirit.masterId()), helper.position());
		return accepted;
	}

	private void protect(ServerLevel level, ShrineTrials.BossLink link, @Nullable DryWindSpirit helper, long expires, float budget) {
		if (helper == null || !linked(level, link, helper)) return;
		protector = helper.getUUID();
		transferRemaining = budget;
		protectionEnds = expires;
		drawLink(level, roleMote(ShrineMasters.byId(spirit.masterId())), spirit.getEyePosition(), helper.getEyePosition());
	}

	private boolean linked(ServerLevel level, ShrineTrials.BossLink link, DryWindSpirit helper) {
		return ShrineTrials.inArena(helper, link) && spirit.distanceToSqr(helper) <= 49
			&& clear(level, spirit.getEyePosition(), helper.getEyePosition());
	}

	private void tickTrench(ServerLevel level, ShrineTrials.BossLink link, List<ServerPlayer> players, long now) {
		if (trenchSlow == null) return;
		if (now % 4 == 0) {
			trench = recheckTrench(level, link, trench);
			if (trench.size() < 3) {
				clearTrench();
				return;
			}
			showLine(level, Mote.Shape.SMOKE.of(0xd8a06a, 1.35F), trench);
		}
		var affected = new HashSet<ServerPlayer>();
		for (var player : players) {
			if (!player.onGround() || trench.stream().noneMatch(point -> exposed(level, player, point, .8))) continue;
			affected.add(player);
			if (!slowed.contains(player)) player.getAttribute(Attributes.MOVEMENT_SPEED).addOrUpdateTransientModifier(trenchSlow);
		}
		for (var player : slowed) {
			if (!affected.contains(player)) player.getAttribute(Attributes.MOVEMENT_SPEED).removeModifier(trenchSlow.id());
		}
		slowed.clear();
		slowed.addAll(affected);
	}

	private void clearTrench() {
		if (trenchSlow != null) {
			for (var player : slowed) player.getAttribute(Attributes.MOVEMENT_SPEED).removeModifier(trenchSlow.id());
		}
		slowed.clear();
		trenchSlow = null;
		trench = List.of();
	}

	private void tickStars(ServerLevel level, ShrineTrials.BossLink link, List<ServerPlayer> players, long now) {
		var it = stars.iterator();
		while (it.hasNext()) {
			var star = it.next();
			if (now % 5 == 0) ring(level, link, roleMote(ShrineMasters.STARFALL), star.point(), star.radius());
			for (var player : players) {
				// Check the landing area again if the floor changed during the warning.
				if (!player.onGround() || !exposed(level, player, star.point(), star.radius()) || !launchGround(level, link, player.position())
						|| !level.noBlockCollision(player, player.getBoundingBox().expandTowards(0, 1.15, 0))) continue;
				adjustMotion(player, new Vec3(0, star.lift(), 0));
				impact(level, ShrineMasters.STARFALL, star.point());
				it.remove();
				return;
			}
		}
	}

	private void tickBolt(ServerLevel level, ShrineTrials.BossLink link, List<ServerPlayer> players, long now) {
		var flight = bolt;
		if (flight == null) return;
		var target = players.stream().filter(player -> player.getUUID().equals(flight.target())).findFirst().orElse(null);
		if (target == null || now >= flight.expires()) {
			bolt = null;
			return;
		}
		var direction = flight.direction();
		var desired = target.position().add(0, 1, 0).subtract(flight.position()).normalize();
		double dot = Math.max(-1, Math.min(1, direction.dot(desired)));
		// Near misses can bend. A bolt that has passed the player keeps going.
		if (dot > .65) {
			double turn = Math.min(BOLT_TURN, Math.acos(dot));
			var lateral = desired.subtract(direction.scale(dot)).normalize();
			direction = direction.scale(Math.cos(turn)).add(lateral.scale(Math.sin(turn))).normalize();
		}
		var end = flight.position().add(direction.scale(BOLT_SPEED));
		if (!ShrineTrials.inArena(end, link) || !clear(level, flight.position(), end)) {
			bolt = null;
			return;
		}
		drawLink(level, roleMote(ShrineMasters.SNAKE_TONGUE), flight.position(), end);
		for (var player : players) {
			if (player.getBoundingBox().inflate(.09).clip(flight.position(), end).isEmpty()) continue;
			player.hurtServer(level, spirit.damageSources().mobAttack(spirit), 6);
			bolt = null;
			return;
		}
		bolt = new Bolt(flight.target(), end, direction, flight.expires());
	}

	private List<Vec3> crack(ServerLevel level, ShrineTrials.BossLink link, ServerPlayer player,
			@Nullable DryWindSpirit helper) {
		var start = spirit.position();
		var towards = horizontal(start, player.position());
		if (towards.lengthSqr() < .5) return List.of();
		var lateral = new Vec3(-towards.z, 0, towards.x);
		if (helper != null && helper.position().subtract(start).dot(lateral) < 0) lateral = lateral.reverse();
		for (var side : List.of(lateral, lateral.reverse())) {
			var corner = start.add(side.scale(2.4));
			var first = segment(level, link, start, corner);
			if (first.getLast().distanceToSqr(corner) > .05) continue;
			var turn = horizontal(corner, player.position());
			var second = segment(level, link, corner, corner.add(turn.scale(5)));
			if (second.size() < 3) continue;
			var result = new ArrayList<>(first);
			result.addAll(second.subList(1, second.size()));
			return List.copyOf(result);
		}
		return List.of();
	}

	private List<Vec3> trench(ServerLevel level, ShrineTrials.BossLink link, ServerPlayer player) {
		var centre = player.position();
		var towards = horizontal(spirit.position(), centre);
		if (towards.lengthSqr() < .5 || !safeGround(level, link, centre)) return List.of();
		var lateral = new Vec3(-towards.z, 0, towards.x);
		var points = new ArrayList<>(segment(level, link, centre, centre.add(lateral.scale(2.2))));
		var other = segment(level, link, centre, centre.subtract(lateral.scale(2.2)));
		points.addAll(other.subList(1, other.size()));
		return points.size() >= 3 ? List.copyOf(points) : List.of();
	}

	private List<Vec3> recheckCrack(ServerLevel level, ShrineTrials.BossLink link) {
		if (!safeGround(level, link, plan.getFirst())) return List.of();
		int index = 1;
		while (index < plan.size() && canCarryLine(level, link, plan.get(index - 1), plan.get(index))) index++;
		return plan.subList(0, index);
	}

	private List<Vec3> recheckTrench(ServerLevel level, ShrineTrials.BossLink link, List<Vec3> points) {
		if (points.size() < 3) return List.of();
		var centre = points.getFirst();
		if (!safeGround(level, link, centre)) return List.of();
		var reachable = new ArrayList<Vec3>();
		reachable.add(centre);
		var axis = points.get(1).subtract(centre);
		var previous = centre;
		boolean otherSide = false;
		boolean blocked = false;
		for (var point : points.subList(1, points.size())) {
			// Each half is stored from the centre outwards. A gap on one side leaves the other side intact.
			if (!otherSide && point.subtract(centre).dot(axis) < 0) {
				otherSide = true;
				blocked = false;
				previous = centre;
			}
			if (blocked) continue;
			if (canCarryLine(level, link, previous, point)) {
				reachable.add(point);
				previous = point;
			} else {
				blocked = true;
			}
		}
		return List.copyOf(reachable);
	}

	private boolean canCarryLine(ServerLevel level, ShrineTrials.BossLink link, Vec3 from, Vec3 to) {
		return safeGround(level, link, to) && clear(level, from.add(0, .32, 0), to.add(0, .32, 0));
	}

	private List<Vec3> anchor(ServerLevel level, ShrineTrials.BossLink link, ServerPlayer player,
			@Nullable DryWindSpirit helper) {
		var start = spirit.position();
		var away = horizontal(player.position(), start);
		var side = new Vec3(-away.z, 0, away.x);
		var spots = new ArrayList<Vec3>();
		if (helper != null && linked(level, link, helper)) spots.add(helper.position().add(horizontal(helper.position(), start).scale(.7)));
		spots.add(start.add(away.scale(3.4)));
		spots.add(start.add(side.scale(3.8)));
		spots.add(start.subtract(side.scale(3.8)));
		spots.add(start.lerp(Vec3.atBottomCenterOf(link.arena()), .55));
		return spots.stream().filter(point -> point.distanceToSqr(start) >= 4
				&& point.distanceToSqr(player.position()) >= 2.25 && validAnchor(level, link, point))
			.findFirst().map(List::of).orElse(List.of());
	}

	private boolean validAnchor(ServerLevel level, ShrineTrials.BossLink link, Vec3 point) {
		var box = spirit.getBoundingBox().move(point.subtract(spirit.position()));
		if (!safeGround(level, link, point) || !level.noBlockCollision(spirit, box)
				|| !clear(level, spirit.position().add(0, 1, 0), point.add(0, 1, 0))) return false;
		for (int angle = 45; angle < 360; angle += 90) {
			if (!safeGround(level, link, point.add(Vec3.directionFromRotation(0, angle).scale(.46)))) return false;
		}
		return true;
	}

	private List<Vec3> stars(ServerLevel level, ShrineTrials.BossLink link, ServerPlayer player,
			@Nullable DryWindSpirit helper) {
		var at = player.position();
		var direction = horizontal(at, Vec3.atBottomCenterOf(link.arena()));
		var point = at.add(direction.scale(1.5));
		if (!launchGround(level, link, point) || !clear(level, spirit.getEyePosition(), point.add(0, .3, 0))) {
			return List.of();
		}
		if (helper != null) {
			var small = helper.position();
			if (small.distanceToSqr(point) > 4 && launchGround(level, link, small)
					&& clear(level, spirit.getEyePosition(), small.add(0, .3, 0))) return List.of(point, small);
		}
		return List.of(point);
	}

	private List<Vec3> segment(ServerLevel level, ShrineTrials.BossLink link, Vec3 from, Vec3 to) {
		var points = new ArrayList<Vec3>();
		points.add(from);
		int steps = Math.max(1, (int) Math.ceil(from.distanceTo(to) / .48));
		for (int step = 1; step <= steps; step++) {
			var point = from.lerp(to, (double) step / steps);
			if (!canCarryLine(level, link, points.getLast(), point)) break;
			points.add(point);
		}
		return List.copyOf(points);
	}

	private boolean launchGround(ServerLevel level, ShrineTrials.BossLink link, Vec3 point) {
		if (!safeGround(level, link, point)) return false;
		for (int angle = 0; angle < 360; angle += 45) {
			if (!safeGround(level, link, point.add(Vec3.directionFromRotation(0, angle).scale(1.2)))) return false;
		}
		return true;
	}

	private boolean safeGround(ServerLevel level, ShrineTrials.BossLink link, Vec3 point) {
		var feet = BlockPos.containing(point.add(0, .08, 0));
		var floor = feet.below();
		return ShrineTrials.inArena(point, link) && level.isPositionEntityTicking(feet)
			&& level.getBlockState(floor).isCollisionShapeFullBlock(level, floor)
			&& level.getFluidState(feet).isEmpty() && level.getBlockState(feet).getCollisionShape(level, feet).isEmpty();
	}

	private void damageZone(ServerLevel level, List<ServerPlayer> players, List<Vec3> points, double radius, float damage) {
		for (var player : players) {
			if (points.stream().anyMatch(point -> exposed(level, player, point, radius))) {
				player.hurtServer(level, spirit.damageSources().mobAttack(spirit), damage);
			}
		}
	}

	private boolean exposed(ServerLevel level, ServerPlayer player, Vec3 point, double radius) {
		return within(player.position(), point, radius)
			&& clear(level, point.add(0, .35, 0), player.position().add(0, .65, 0));
	}

	private boolean clear(ServerLevel level, Vec3 from, Vec3 to) {
		return level.clipIncludingBorder(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, spirit))
			.getType() == HitResult.Type.MISS;
	}

	private void showWarning(ServerLevel level, ShrineMasters master) {
		var link = spirit.getAttached(ShrineTrials.BOSS);
		if (link == null) return;
		var mote = roleMote(master);
		var origin = plan.getFirst();
		switch (master) {
			case GREAT_SERPENT, EARTH_RUMBLE -> showLine(level, mote, plan);
			case STARFALL -> plan.forEach(point -> ring(level, link, mote, point, .65));
			case NIGHT_HAG, LODESTAR -> {
				ring(level, link, mote, origin, .65);
				drawLink(level, mote, origin, origin.add(0, master == ShrineMasters.NIGHT_HAG ? 1.45 : 2.7, 0));
			}
			case IRON_HEART -> drawLink(level, mote, spirit.getEyePosition(), origin.add(0, 1, 0));
			case SNAKE_TONGUE -> {
				var from = plan.getFirst();
				var tip = from.add(plan.getLast().subtract(from).normalize().scale(3.5));
				drawLink(level, mote, from, tip);
				DryWindSpirit.show(level, Mote.Shape.SEAL.of(master.color, 1.35F), plan.getLast());
			}
			case DRY_WIND, WINDFALL -> ring(level, link, mote, origin, master == ShrineMasters.DRY_WIND ? 2.25 : 2);
			default -> { }
		}
	}

	private void ring(ServerLevel level, ShrineTrials.BossLink link, Mote mote, Vec3 centre, double radius) {
		for (int angle = 0; angle < 360; angle += 30) {
			var point = centre.add(Vec3.directionFromRotation(0, angle).scale(radius));
			if (safeGround(level, link, point) && clear(level, centre.add(0, .3, 0), point.add(0, .3, 0))) {
				DryWindSpirit.show(level, mote, point);
			}
		}
	}

	private void drawLink(ServerLevel level, Mote mote, Vec3 from, Vec3 to) {
		int length = Math.max(1, (int) Math.ceil(from.distanceTo(to) * 2.5));
		for (int step = 0; step <= length; step++) {
			var point = from.lerp(to, (double) step / length);
			if (!clear(level, from, point)) break;
			DryWindSpirit.show(level, mote, point);
		}
	}

	private void impact(ServerLevel level, ShrineMasters master, Vec3 position) {
		level.sendParticles(roleMote(master), position.x, position.y + .5, position.z, 18, .4, .45, .4, .08);
		spirit.playSound(cue(master), 1, .86F);
	}

	private static void showLine(ServerLevel level, Mote mote, List<Vec3> line) {
		for (var point : line) DryWindSpirit.show(level, mote, point);
	}

	private static void adjustMotion(ServerPlayer player, Vec3 motion) {
		player.setDeltaMovement(motion);
		player.syncVelocity = true;
	}

	private static boolean within(Vec3 position, Vec3 point, double radius) {
		var offset = position.subtract(point);
		return Math.abs(offset.y) <= .85 && offset.horizontalDistanceSqr() <= radius * radius;
	}

	private static Vec3 horizontal(Vec3 from, Vec3 to) {
		return to.subtract(from).multiply(1, 0, 1).normalize();
	}

	static Mote roleMote(ShrineMasters master) {
		var shape = switch (master) {
			case DRY_WIND -> Mote.Shape.ASH;
			case WINDFALL -> Mote.Shape.CINDER;
			case STORM_PETREL -> Mote.Shape.FEATHER;
			case GREAT_SERPENT -> Mote.Shape.CHIP;
			case EARTH_RUMBLE -> Mote.Shape.THORN;
			case NIGHT_HAG -> Mote.Shape.WISP;
			case IRON_HEART -> Mote.Shape.LINK;
			case STARFALL -> Mote.Shape.STAR;
			case SNAKE_TONGUE -> Mote.Shape.ETHER_BOLT;
			case LODESTAR -> Mote.Shape.FACET;
		};
		return shape.of(master.color, 1.3F);
	}

	static SoundEvent cue(ShrineMasters master) {
		return switch (master) {
			case DRY_WIND -> SoundEvents.BLAZE_SHOOT;
			case WINDFALL -> SoundEvents.ANVIL_LAND;
			case STORM_PETREL -> SoundEvents.BREEZE_INHALE;
			case GREAT_SERPENT -> SoundEvents.POINTED_DRIPSTONE_LAND;
			case EARTH_RUMBLE -> SoundEvents.ROOTED_DIRT_BREAK;
			case NIGHT_HAG -> SoundEvents.CANDLE_EXTINGUISH;
			case IRON_HEART -> SoundEvents.SHIELD_BLOCK.value();
			case STARFALL -> SoundEvents.AMETHYST_CLUSTER_BREAK;
			case SNAKE_TONGUE -> SoundEvents.ARROW_SHOOT;
			case LODESTAR -> SoundEvents.AMETHYST_BLOCK_CHIME;
		};
	}

	private record Mark(UUID target, Vec3 centre, long expires) { }
	private record Star(Vec3 point, double radius, double lift) { }
	private record Bolt(UUID target, Vec3 position, Vec3 direction, long expires) { }
}
