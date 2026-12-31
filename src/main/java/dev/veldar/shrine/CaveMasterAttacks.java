package dev.veldar.shrine;

import java.util.ArrayList;
import java.util.Arrays;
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

final class CaveMasterAttacks {
	static final int TRANSITION_TICKS = 28;
	static final int HAG_HIDE_AT = 6;
	static final int HAG_REVEAL_BEFORE = 8;
	private static final int CHAIN_STEP_TICKS = 7;
	private static final int CHAIN_RETURN = 25;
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

	static @Nullable Plan plan(DryWindSpirit spirit, ServerLevel level, ShrineMasters master) {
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
				yield new Plan(List.copyOf(links), null, marked);
			}
			case EARTH_RUMBLE -> {
				if (origin == null) yield null;
				var core = ground.capture(origin, null, 0, RUMBLE_INNER);
				var ring = ground.capture(origin, null, RUMBLE_INNER, RUMBLE_OUTER);
				boolean coreFirst = range < RUMBLE_INNER * RUMBLE_INNER;
				yield new Plan(List.of(coreFirst ? core : ring), coreFirst ? ring : core, marked);
			}
			case NIGHT_HAG -> {
				var mark = ground.surface(marked, 1.65);
				if (mark == null) yield null;
				var first = ground.capture(mark, null, 0, HAG_MARK);
				if (first.cells().length == 0) yield null;
				yield new Plan(List.of(first), ground.capture(mark, null, HAG_MARK, HAG_ECHO), mark);
			}
			default -> throw new IllegalArgumentException(master.name());
		};
	}

	record Plan(List<Field> first, @Nullable Field echo, Vec3 markedGround) {
		void telegraph(DryWindSpirit spirit, ServerLevel level, ShrineMasters master) {
			var cast = new GroundCast(spirit, level);
			var marker = Mote.Shape.CINDER.of(master.color, 1.3F);
			for (var field : first) cast.show(marker, field);
		}

		void strike(DryWindSpirit spirit, ServerLevel level, List<ServerPlayer> players, ShrineMasters master, int elapsed) {
			var cast = new GroundCast(spirit, level);
			var impact = Mote.Shape.SPARK.of(master.color, 1.45F);
			var warning = Mote.Shape.WISP.of(master.color, 1.4F);
			boolean secondPhase = spirit.secondPhase();
			if (master == ShrineMasters.GREAT_SERPENT) {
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
