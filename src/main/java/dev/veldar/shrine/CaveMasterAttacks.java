package dev.veldar.shrine;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.List;

import dev.veldar.fx.Mote;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

public final class CaveMasterAttacks {
	static final int TRANSITION_TICKS = 28;
	static final int HAG_HIDE_AT = 6;
	public static final int RIDGE_WINDUP_TICKS = 24;
	public static final int RIDGE_STRIKE_TICKS = 19;
	public static final int LONG_RIDGE_STRIKE_TICKS = 23;
	public static final int SIDE_WINDUP_TICKS = 12;
	public static final int SIDE_STRIKE_TICKS = 6;
	static final int CHAIN_BRANCH_TICK = 15;
	static final int HAG_REVEAL_BEFORE = 8;
	private static final int CHAIN_STEP_TICKS = 7;
	private static final int CHAIN_RETURN = 25;
	private static final int RIDGE_STEP_TICKS = 4;
	private static final double RIDGE_SPACING = .95;
	private static final double RIDGE_DAMAGE_RADIUS = .62;
	private static final double SIDE_RANGE = 2.85;
	private static final double SIDE_HALF_ANGLE = 60;
	private static final Mote CRACK = Mote.Shape.CHIP.of(0xeb9d4b, 1.4F);
	private static final Mote ROCK_BASE = Mote.Shape.FACET.of(0x837366, 3.9F);
	private static final Mote ROCK_TIP = Mote.Shape.FACET.of(0xb39578, 2.4F);
	private static final int RUMBLE_RETURN = 19;
	private static final int HAG_RETURN = 17;
	private static final double CHAIN_RADIUS = 1.35;
	private static final double CHAIN_CLOSE_RANGE = 1.65;
	private static final double RUMBLE_INNER = 2;
	private static final double RUMBLE_OUTER = 5;
	private static final double HAG_MARK = 2.25;
	private static final double HAG_ECHO = 4;
	private static final double SURFACE_TOLERANCE = .55;

	private CaveMasterAttacks() {
	}

	static boolean applies(ShrineMasters master) {
		return switch (master) {
			case GREAT_SERPENT, EARTH_RUMBLE, NIGHT_HAG -> true;
			default -> false;
		};
	}

	static int windupTicks(ShrineMasters master) {
		return switch (master) {
			case GREAT_SERPENT -> 26;
			case EARTH_RUMBLE -> 32;
			case NIGHT_HAG -> 30;
			default -> throw new IllegalArgumentException(master.name());
		};
	}

	static int strikeTicks(ShrineMasters master, boolean secondPhase) {
		return switch (master) {
			case GREAT_SERPENT -> secondPhase ? 45 : 20;
			case EARTH_RUMBLE -> secondPhase ? 25 : 8;
			case NIGHT_HAG -> secondPhase ? 23 : 8;
			default -> throw new IllegalArgumentException(master.name());
		};
	}

	static int recoverTicks(ShrineMasters master) {
		return switch (master) {
			case GREAT_SERPENT -> 23;
			case EARTH_RUMBLE -> 29;
			case NIGHT_HAG -> 27;
			default -> throw new IllegalArgumentException(master.name());
		};
	}

	static SoundEvent cue(ShrineMasters master) {
		return switch (master) {
			case GREAT_SERPENT -> SoundEvents.DEEPSLATE_BREAK;
			case EARTH_RUMBLE -> SoundEvents.GRAVEL_BREAK;
			case NIGHT_HAG -> SoundEvents.AMETHYST_BLOCK_CHIME;
			default -> throw new IllegalArgumentException(master.name());
		};
	}

	static @Nullable Plan plan(DryWindSpirit spirit, ServerLevel level, ShrineMasters master, boolean ridgeNext) {
		var ground = new GroundCast(spirit, level);
		var marked = spirit.markedGround();
		var origin = ground.surface(spirit.attackOrigin());
		double range = marked.subtract(spirit.attackOrigin()).horizontalDistanceSqr();
		return switch (master) {
			case GREAT_SERPENT -> {
				if (origin == null) yield null;
				var links = new ArrayList<Field>();
				int first = range < CHAIN_CLOSE_RANGE * CHAIN_CLOSE_RANGE ? 1 : 2;
				for (int step = first; step <= first + 4; step += 2) {
					links.add(ground.capture(origin.add(spirit.forward().scale(step)), origin, 0, CHAIN_RADIUS));
				}
				yield new Plan(Move.CHAIN, List.copyOf(links), null, marked, null);
			}
			case EARTH_RUMBLE -> {
				if (origin == null) yield null;
				if (ridgeNext) {
					var paths = ridge(ground, origin);
					if (!paths.isEmpty()) yield new Plan(Move.RIDGE, List.of(), null, marked, new Ridge(paths));
				}
				var core = ground.capture(origin, null, 0, RUMBLE_INNER);
				var ring = ground.capture(origin, null, RUMBLE_INNER, RUMBLE_OUTER);
				boolean coreFirst = range < RUMBLE_INNER * RUMBLE_INNER;
				yield new Plan(Move.FIELD, List.of(coreFirst ? core : ring), coreFirst ? ring : core, marked, null);
			}
			case NIGHT_HAG -> {
				var mark = ground.surface(marked, 1.65);
				if (mark == null) yield null;
				var first = ground.capture(mark, null, 0, HAG_MARK);
				if (first.cells().length == 0) yield null;
				yield new Plan(Move.FIELD, List.of(first), ground.capture(mark, null, HAG_MARK, HAG_ECHO), mark, null);
			}
			default -> throw new IllegalArgumentException(master.name());
		};
	}

	private enum Move { FIELD, CHAIN, RIDGE, SIDE }

	static @Nullable ServerPlayer sideTarget(DryWindSpirit spirit, List<ServerPlayer> players) {
		return players.stream()
			.filter(player -> {
				var offset = player.position().subtract(spirit.position());
				double horizontal = offset.horizontalDistanceSqr();
				return horizontal > .35 && horizontal <= SIDE_RANGE * SIDE_RANGE && Math.abs(offset.y) <= 1
					&& Math.abs(offset.dot(spirit.forward())) <= .65 * Math.sqrt(horizontal)
					&& spirit.hasLineOfSight(player);
			})
			.min(Comparator.comparingDouble(spirit::distanceToSqr))
			.orElse(null);
	}

	static Plan sidePlan(DryWindSpirit spirit) {
		return new Plan(Move.SIDE, List.of(), null, spirit.position(), null);
	}

	private static List<RidgePath> ridge(GroundCast cast, Vec3 origin) {
		boolean split = cast.spirit.secondPhase();
		var trunk = cast.ridgePath(origin, cast.spirit.forward(), split ? 3 : 6, 0);
		if (trunk.points.isEmpty()) return List.of();
		if (!split || trunk.points.size() < 3) return List.of(trunk);
		var fork = trunk.points.getLast();
		float yaw = cast.spirit.strikeYaw();
		return List.of(trunk,
			cast.ridgePath(fork, Vec3.directionFromRotation(0, yaw - 43), 2, 3),
			cast.ridgePath(fork, Vec3.directionFromRotation(0, yaw + 43), 2, 3));
	}

	private record RidgePath(Vec3 origin, List<Vec3> points, int delay) {}

	private record Ridge(List<RidgePath> paths, Set<RidgePath> stopped, Set<UUID> hits) {
		Ridge(List<RidgePath> paths) {
			this(paths, new HashSet<>(), new HashSet<>());
		}
	}

	record Plan(Move move, List<Field> first, @Nullable Field echo, Vec3 markedGround, @Nullable Ridge ridgeEffect) {
		boolean ridge() {
			return ridgeEffect != null;
		}

		boolean chain() {
			return move == Move.CHAIN;
		}

		int windupTicks(ShrineMasters master) {
			return switch (move) {
				case RIDGE -> RIDGE_WINDUP_TICKS;
				case SIDE -> SIDE_WINDUP_TICKS;
				default -> CaveMasterAttacks.windupTicks(master);
			};
		}

		int strikeTicks(ShrineMasters master, boolean secondPhase) {
			return switch (move) {
				case RIDGE -> secondPhase ? RIDGE_STRIKE_TICKS : LONG_RIDGE_STRIKE_TICKS;
				case SIDE -> SIDE_STRIKE_TICKS;
				default -> CaveMasterAttacks.strikeTicks(master, secondPhase);
			};
		}

		void telegraph(DryWindSpirit spirit, ServerLevel level, ShrineMasters master) {
			var cast = new GroundCast(spirit, level);
			var marker = Mote.Shape.CINDER.of(master.color, 1.3F);
			if (ridgeEffect != null) {
				var trunk = ridgeEffect.paths.getFirst();
				for (var path : ridgeEffect.paths) {
					if (path.delay > 0 && !cast.ridgeOpen(trunk, trunk.points.size() - 1)) break;
					var previous = path.origin;
					for (var point : path.points) {
						if (!cast.ridgeConnected(previous, point)) break;
						DryWindSpirit.show(level, CRACK, previous.lerp(point, .5));
						DryWindSpirit.show(level, marker, point);
						previous = point;
					}
				}
			} else if (move == Move.SIDE) {
				cast.chipFan(spirit.attackOrigin(), false);
			} else {
				for (var field : first) cast.show(marker, field);
			}
		}

		void strike(DryWindSpirit spirit, ServerLevel level, List<ServerPlayer> players, ShrineMasters master, int elapsed) {
			var cast = new GroundCast(spirit, level);
			var impact = Mote.Shape.SPARK.of(master.color, 1.45F);
			var warning = Mote.Shape.WISP.of(master.color, 1.4F);
			boolean secondPhase = spirit.secondPhase();
			if (ridgeEffect != null) {
				if (elapsed == 0) spirit.playSound(cue(master), 1.3F, .55F);
				if (elapsed % RIDGE_STEP_TICKS == 0) strikeRidge(ridgeEffect, cast, players, elapsed / RIDGE_STEP_TICKS);
			} else if (move == Move.SIDE) {
				if (elapsed == 0) {
					var origin = spirit.attackOrigin();
					cast.chipFan(origin, true);
					spirit.playSound(SoundEvents.PLAYER_ATTACK_SWEEP, 1.1F, .85F);
					for (var player : players) {
						var offset = player.position().subtract(origin);
						double flat = offset.horizontalDistanceSqr();
						if (Math.abs(offset.y) <= 1.15 && flat <= SIDE_RANGE * SIDE_RANGE
								&& offset.dot(spirit.forward()) >= Math.cos(Math.toRadians(SIDE_HALF_ANGLE)) * Math.sqrt(flat)
								&& cast.chipLineClear(origin, player.position())) {
							spirit.hit(level, player);
						}
					}
				}
			} else if (chain()) {
				int returnEnd = CHAIN_RETURN + 2 * CHAIN_STEP_TICKS;
				if (elapsed <= 2 * CHAIN_STEP_TICKS && elapsed % CHAIN_STEP_TICKS == 0) {
					int link = elapsed / CHAIN_STEP_TICKS;
					cast.pulse(players, first.get(link), impact, master, 1.1F + .15F * link);
				} else if (secondPhase && elapsed >= CHAIN_RETURN && elapsed <= returnEnd
						&& (elapsed - CHAIN_RETURN) % CHAIN_STEP_TICKS == 0) {
					int link = (returnEnd - elapsed) / CHAIN_STEP_TICKS;
					cast.pulse(players, first.get(link), impact, master, .9F + .15F * link);
				} else if (secondPhase && elapsed >= 15 && elapsed < CHAIN_RETURN && (elapsed - 15) % 4 == 0) {
					var field = first.get(2 - (elapsed - 15) / 4);
					cast.narrow(field);
					cast.show(warning, field);
				}
			} else if (elapsed == 0) {
				var field = first.getFirst();
				cast.pulse(players, field, impact, master, pitch(master, field, false));
			} else if (secondPhase && echo != null) {
				int delay = master == ShrineMasters.EARTH_RUMBLE ? RUMBLE_RETURN : HAG_RETURN;
				if (elapsed == delay) cast.pulse(players, echo, impact, master, pitch(master, echo, true));
				else if (elapsed < delay && elapsed % 4 == 1) {
					if (elapsed == 1) cast.narrow(echo);
					cast.show(warning, echo);
				}
			}
		}

		private static void strikeRidge(Ridge ridge, GroundCast cast, List<ServerPlayer> players, int beat) {
			var trunk = ridge.paths.getFirst();
			for (var path : ridge.paths) {
				int index = beat - path.delay;
				if (index < 0 || index >= path.points.size() || ridge.stopped.contains(path)) continue;
				if (!cast.ridgeOpen(path, index) || path.delay > 0
						&& (ridge.stopped.contains(trunk) || !cast.ridgeOpen(trunk, trunk.points.size() - 1))) {
					ridge.stopped.add(path);
					continue;
				}
				var point = path.points.get(index);
				cast.rock(point);
				for (var player : players) {
					var offset = player.position().subtract(point);
					if (Math.abs(offset.y) <= .9 && offset.horizontalDistanceSqr() <= RIDGE_DAMAGE_RADIUS * RIDGE_DAMAGE_RADIUS
							&& cast.visible(point, player.position()) && ridge.hits.add(player.getUUID())) {
						player.hurtServer(cast.level, cast.level.damageSources().mobAttack(cast.spirit),
							(float) cast.spirit.getAttributeValue(Attributes.ATTACK_DAMAGE));
					}
				}
			}
		}

		private static float pitch(ShrineMasters master, Field field, boolean echo) {
			if (master == ShrineMasters.EARTH_RUMBLE) return field.inner() == 0 ? .55F : .7F;
			return echo ? .65F : .9F;
		}
	}

	private record Field(Vec3 centre, @Nullable Vec3 source, double inner, double outer, int gridRadius, boolean[] cells) {
		boolean contains(Vec3 point) {
			var offset = point.subtract(centre);
			double distance = offset.horizontalDistanceSqr();
			// Use a half-block grid. The radial bounds still apply at the player's exact position.
			int x = (int) Math.round(offset.x * 2);
			int z = (int) Math.round(offset.z * 2);
			return Math.abs(offset.y) <= SURFACE_TOLERANCE && distance >= inner * inner && distance < outer * outer
				&& announced(x, z);
		}

		boolean announced(int x, int z) {
			return cells.length > 0 && Math.abs(x) <= gridRadius && Math.abs(z) <= gridRadius
				&& cells[index(x, z, gridRadius)];
		}

		boolean edge(int x, int z) {
			return !announced(x - 1, z) || !announced(x + 1, z) || !announced(x, z - 1) || !announced(x, z + 1);
		}

		private static int index(int x, int z, int radius) {
			return (x + radius) * (2 * radius + 1) + z + radius;
		}
	}

	private record GroundCast(DryWindSpirit spirit, ServerLevel level) {
		@Nullable Vec3 surface(Vec3 point) {
			return surface(point, SURFACE_TOLERANCE);
		}

		@Nullable Vec3 surface(Vec3 point, double maxDrop) {
			var link = spirit.getAttached(ShrineTrials.BOSS);
			if (link == null || !level.isPositionEntityTicking(BlockPos.containing(point))) return null;
			// For an airborne mark search downward from the player's feet.
			double rise = maxDrop > SURFACE_TOLERANCE ? .01 : .65;
			var floor = trace(point.add(0, rise, 0), point.add(0, -maxDrop - .01, 0));
			if (floor.getType() == HitResult.Type.MISS) return null;
			var spot = floor.getLocation();
			return ShrineTrials.inArena(spot, link) && spot.y - point.y <= SURFACE_TOLERANCE
				&& point.y - spot.y <= maxDrop ? spot : null;
		}

		RidgePath ridgePath(Vec3 origin, Vec3 direction, int count, int delay) {
			var points = new ArrayList<Vec3>();
			var last = origin;
			for (int step = 1; step <= count; step++) {
				var horizontal = origin.add(direction.scale(step * RIDGE_SPACING));
				var next = surface(new Vec3(horizontal.x, last.y, horizontal.z));
				if (next == null || !ridgeConnected(last, next)) break;
				points.add(next);
				last = next;
			}
			return new RidgePath(origin, List.copyOf(points), delay);
		}

		boolean ridgeOpen(RidgePath path, int index) {
			var last = path.origin;
			for (int i = 0; i <= index; i++) {
				var next = path.points.get(i);
				if (!ridgeConnected(last, next)) return false;
				last = next;
			}
			return true;
		}

		boolean ridgeConnected(Vec3 from, Vec3 to) {
			var currentFrom = surface(from);
			var currentTo = surface(to);
			if (currentFrom == null || currentTo == null
					|| Math.abs(currentFrom.y - from.y) > .02 || Math.abs(currentTo.y - to.y) > .02
					|| trace(from.add(0, .65, 0), to.add(0, .65, 0)).getType() != HitResult.Type.MISS) return false;
			for (int step = 1; step <= 3; step++) {
				if (surface(from.lerp(to, step * .25)) == null) return false;
			}
			return true;
		}

		void rock(Vec3 point) {
			for (int layer = 0; layer < 4; layer++) {
				double width = .30 - .07 * layer;
				level.sendParticles(layer < 2 ? ROCK_BASE : ROCK_TIP,
					point.x + .05 * layer, point.y + .17 + layer * .22, point.z,
					layer < 3 ? 5 : 2, width, .06, width, .018);
			}
			level.sendParticles(CRACK, point.x, point.y + .15, point.z, 7, .2, .08, .2, .13);
			spirit.playSound(SoundEvents.DEEPSLATE_BREAK, .9F, .75F);
		}

		boolean chipLineClear(Vec3 origin, Vec3 target) {
			var source = origin.add(0, .65, 0);
			return trace(source, new Vec3(target.x, source.y, target.z)).getType() == HitResult.Type.MISS;
		}

		void chipFan(Vec3 origin, boolean impact) {
			var source = origin.add(0, .65, 0);
			for (int ray = -3; ray <= 3; ray++) {
				var direction = Vec3.directionFromRotation(0, spirit.strikeYaw() + (float) (ray * SIDE_HALF_ANGLE / 3));
				var limit = source.add(direction.scale(SIDE_RANGE));
				var edge = trace(source, limit).getLocation();
				if (impact) {
					for (int step = 1; step <= 3; step++) {
						var point = source.lerp(edge, step / 3.0);
						level.sendParticles(CRACK, point.x, point.y, point.z, 3, .11, .13, .11, .12);
					}
				} else {
					DryWindSpirit.show(level, CRACK, edge.subtract(0, .5, 0));
				}
			}
		}

		Field capture(Vec3 point, @Nullable Vec3 source, double inner, double outer) {
			var centre = surface(point);
			int radius = (int) Math.ceil(outer * 2);
			if (centre == null || (source != null && !visible(source, centre))) {
				return new Field(point, source, inner, outer, radius, new boolean[0]);
			}
			var cells = new boolean[(2 * radius + 1) * (2 * radius + 1)];
			for (int x = -radius; x <= radius; x++) {
				for (int z = -radius; z <= radius; z++) {
					double distance = Math.hypot(x, z) * .5;
					if (distance < inner - .36 || distance > outer + .36) continue;
					cells[Field.index(x, z, radius)] = openCell(centre, x, z);
				}
			}
			return new Field(centre, source, inner, outer, radius, cells);
		}

		void narrow(Field field) {
			if (!open(field)) {
				Arrays.fill(field.cells(), false);
				return;
			}
			int radius = field.gridRadius();
			for (int x = -radius; x <= radius; x++) {
				for (int z = -radius; z <= radius; z++) {
					int index = Field.index(x, z, radius);
					if (field.cells()[index]) field.cells()[index] = openCell(field.centre(), x, z);
				}
			}
		}

		private boolean openCell(Vec3 centre, int x, int z) {
			var sample = centre.add(x * .5, 0, z * .5);
			// Conservative corners keep cells bordering cover out of the committed area.
			return connected(centre, sample)
				&& connected(centre, sample.add(-.24, 0, -.24)) && connected(centre, sample.add(-.24, 0, .24))
				&& connected(centre, sample.add(.24, 0, -.24)) && connected(centre, sample.add(.24, 0, .24));
		}

		void show(Mote marker, Field field) {
			if (!open(field)) return;
			int radius = field.gridRadius();
			boolean emitted = false;
			Vec3 fallback = null;
			for (int x = -radius; x <= radius; x++) {
				for (int z = -radius; z <= radius; z++) {
					double distance = Math.hypot(x, z) * .5;
					if (distance < field.inner() || distance >= field.outer() || !field.announced(x, z)) continue;
					// The perimeter can be entirely inside the walls of a passage.
					boolean interior = x % 2 == 0 && z % 2 == 0;
					boolean rim = field.outer() - distance <= .35 || distance - field.inner() <= .35;
					boolean edge = (x % 2 == 0 || z % 2 == 0) && field.edge(x, z);
					boolean markerCell = interior || rim || edge;
					if (!markerCell && (emitted || fallback != null)) continue;
					var point = surface(field.centre().add(x * .5, 0, z * .5));
					if (point == null || !visible(field.centre(), point)) continue;
					if (markerCell) {
						DryWindSpirit.show(level, marker, point);
						emitted = true;
					} else {
						fallback = point;
					}
				}
			}
			if (!emitted && fallback != null) DryWindSpirit.show(level, marker, fallback);
		}

		void pulse(List<ServerPlayer> players, Field field, Mote particle, ShrineMasters master, float pitch) {
			if (!open(field)) return;
			show(particle, field);
			var centre = field.centre();
			level.sendParticles(particle, centre.x, centre.y + .3, centre.z, 7, .23, .12, .23, .025);
			spirit.playSound(cue(master), 1.15F, pitch);
			for (var player : players) {
				if (field.contains(player.position()) && connected(centre, player.position())) {
					float damage = (float) spirit.getAttributeValue(Attributes.ATTACK_DAMAGE);
					player.hurtServer(level, level.damageSources().mobAttack(spirit), damage);
				}
			}
		}

		private boolean open(Field field) {
			return field.cells().length > 0 && surface(field.centre()) != null
				&& (field.source() == null || surface(field.source()) != null && visible(field.source(), field.centre()));
		}

		private boolean connected(Vec3 centre, Vec3 point) {
			var floor = surface(point);
			return floor != null && visible(centre, floor);
		}

		private boolean visible(Vec3 from, Vec3 to) {
			return trace(from.add(0, .25, 0), to.add(0, .25, 0)).getType() == HitResult.Type.MISS;
		}

		private HitResult trace(Vec3 from, Vec3 to) {
			return level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, spirit));
		}
	}
}
