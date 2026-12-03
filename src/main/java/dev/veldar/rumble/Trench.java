package dev.veldar.rumble;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import dev.veldar.Veldar;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Artifacts;
import dev.veldar.block.BlockBreaker;
import dev.veldar.block.Columns;
import dev.veldar.block.Columns.Stop;
import dev.veldar.item.VeldarTags;
import dev.veldar.power.Ambience;
import dev.veldar.power.EffectResult;
import dev.veldar.power.Notice;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerDef;
import dev.veldar.power.PowerEffect;
import dev.veldar.power.PowerEffects;
import dev.veldar.power.PowerKind;
import dev.veldar.power.Powers;
import dev.veldar.text.Texts;

/**
 * Ров, stage 1 of the Гул Земли shovel, X (docs/powers/earth_rumble.md, docs/dev/powers/earth_rumble.md): a trench of 8
 * columns in one press, 2 wide (the aimed column and the one to the player's right) and 2 deep (the top ground block of
 * the column and the one under it), following the ground up or down by at most 3. Price 3 and the 8-second lock come from
 * the grant (the dispatcher, like every X power).
 * <p>
 * The checks, in order: the shovel in the main hand and the combat hours (the grant and the flag silent_in_combat: the
 * dispatcher), then here, in precheck, before the cooldown and the Ether: the ray from the eyes (range 6; plants are looked
 * through, a fluid is hit as a fluid) hits a block of #veldar:dig_ground, else «нужна земля в прицеле»; the first column can be
 * cut, else a refusal that names the reason. A refusal spends nothing and starts no lock. Then the dispatcher takes the price
 * and starts the lock and apply wears the shovel once and starts the job.
 * <p>
 * The job is a plan of the block node (BlockBreaker): one column a tick, asked at the moment it is cut, so the ground, the
 * people and the claims are looked at then. A column is the cells of its 2x2 and the cover over its top (a replaceable plant,
 * a snow layer, a flower), which goes first. Only blocks of #veldar:dig_ground are cut; a cell of air or a plant inside the
 * 2x2 is passed over. The cut ends at the first column it cannot take and says why with the number of columns cut («Ров: камень,
 * 5 из 8»); a whole trench says nothing (the dust and the sound are the answer). The reasons are Columns.Stop: stone (anything
 * solid not named below), ore, logs, a fluid, a building block, a block entity, farmland, a path, the Hearth's circle, a claim,
 * a person within people_margin blocks of the column (another player, a villager, a trader, a tamed pet), and a cliff (no ground
 * within follow blocks of the last). The wear (8) is the vanilla wear once, at the press; the master shovels are unbreakable, so
 * it is nothing for them (on a shovel that can wear, each block cut through destroyBlock wears it by the vanilla 1 besides).
 * Nobody is hurt, and a mob that falls in is left alone. Seen and heard: slate dust (0x5C6B7A) down the line and the
 * crumble of rooted dirt at each column, a ring of dust at the feet and a heavier crumble (24 blocks) on the press. Server thread
 * only.
 */
public final class Trench implements PowerEffect {
	public static final Identifier POWER = Veldar.id("trench");
	// The dust colour of the Гул Земли (docs/MASTER_POWERS.md): slate
	public static final int SLATE = 0x5C6B7A;

	/** The numbers of the power in the table now (trench.json); the documented ones when the table has none. */
	public record Rules(double range, int length, int width, int depth, int follow, int wear, double peopleMargin) {
		public static Rules of(PowerDef def) {
			return new Rules(def.param("range", 6F), Math.max(1, Math.round(def.param("length", 8F))), Math.max(1, Math.round(def.param("width", 2F))),
				Math.max(1, Math.round(def.param("depth", 2F))), Math.max(0, Math.round(def.param("follow", 3F))), Math.max(0, Math.round(def.param("wear", 8F))),
				def.param("people_margin", 2F));
		}
	}

	/** What the cut of one column is: its top height and the blocks to break, the cover first. */
	public sealed interface Column permits Cut, Halt {
	}

	public record Cut(int top, List<BlockPos> cells) implements Column {
	}

	public record Halt(Stop stop) implements Column {
	}

	/** The start of a cut: the first column and where the line runs, or the line to say instead. */
	record Start(@Nullable Component refusal, Direction dir, BlockPos line, int around) {
		static Start refused(Component line) {
			return new Start(line, Direction.NORTH, BlockPos.ZERO, 0);
		}
	}

	private Trench() {
	}

	public static void init() {
		PowerEffects.register(POWER, new Trench());
	}

	private static Rules rules() {
		return Rules.of(Powers.def(POWER).orElseGet(() -> new PowerDef(POWER, PowerKind.ACTIVE, Map.of())));
	}

	// ----- The effect

	@Override
	public EffectResult precheck(PowerContext ctx) {
		Start start = open(ctx.player(), rules());
		return start.refusal() == null ? EffectResult.PROCEED : EffectResult.refused(Notice.actionBar(start.refusal()));
	}

	@Override
	public EffectResult apply(PowerContext ctx) {
		ServerPlayer player = ctx.player();
		Rules rules = rules();
		Start start = open(player, rules);
		if (start.refusal() != null) return EffectResult.refused(Notice.actionBar(start.refusal()));
		ArtifactData data = Artifacts.data(ctx.stack());
		if (data == null) return EffectResult.refused(Notice.actionBar(refusal(Texts.TRENCH_NO_GROUND)));
		UUID instance = data.instance();
		// The vanilla wear, once per use: nothing for an unbreakable master shovel
		ctx.stack().hurtAndBreak(rules.wear(), player, EquipmentSlot.MAINHAND);
		BlockBreaker.submit(player, instance, 0, 1, new Dig(player, rules, start));
		pressEffect(player);
		return EffectResult.success();
	}

	// ----- Aim and first column

	/**
	 * The ray from the eyes and the first column: a refusal line when there is no ground in the aim or the first column cannot be
	 * cut, else where the line starts (the aimed column, the direction snapped to an axis, the height to look for the ground
	 * around).
	 */
	static Start open(ServerPlayer player, Rules rules) {
		ServerLevel level = player.level();
		BlockPos aimed = aimed(player, rules.range());
		if (aimed == null) return Start.refused(refusal(Texts.TRENCH_NO_GROUND));
		Direction dir = facing(player);
		Start start = new Start(null, dir, aimed, aimed.getY());
		Column first = column(level, player, rules, start.line(), start.around(), dir.getClockWise());
		if (first instanceof Halt halt) {
			return Start.refused(Component.translatable(Texts.TRENCH_FIRST, PowerDef.name(POWER).withStyle(ChatFormatting.AQUA), halt.stop().word())
				.withStyle(ChatFormatting.RED));
		}
		return start;
	}

	private static Component refusal(String key) {
		return Component.translatable(key, PowerDef.name(POWER).withStyle(ChatFormatting.AQUA)).withStyle(ChatFormatting.RED);
	}

	/** The block of the ground the eyes look at within range, or null: a miss, a fluid, or a block that is not diggable ground. */
	public static @Nullable BlockPos aimed(ServerPlayer player, double range) {
		Vec3 from = player.getEyePosition();
		Vec3 to = from.add(player.getViewVector(1.0F).scale(range));
		BlockHitResult hit = player.level().clip(new GroundClip(from, to, player));
		if (hit.getType() != HitResult.Type.BLOCK) return null;
		BlockState state = player.level().getBlockState(hit.getBlockPos());
		if (!state.getFluidState().isEmpty() || !state.is(VeldarTags.DIG_GROUND)) return null;
		return hit.getBlockPos();
	}

	/** The look direction snapped to the nearest horizontal axis; straight up or down, the way the player faces. */
	public static Direction facing(ServerPlayer player) {
		Vec3 look = player.getViewVector(1.0F);
		if (look.x * look.x + look.z * look.z < 1.0E-6) return player.getDirection();
		return Direction.getApproximateNearest(look.x, 0.0, look.z);
	}

	/** A ray that looks through cover (plants, snow layers): the ground under it is what the player means. Fluids are hit. */
	private static final class GroundClip extends ClipContext {
		GroundClip(Vec3 from, Vec3 to, ServerPlayer player) {
			super(from, to, ClipContext.Block.OUTLINE, ClipContext.Fluid.ANY, player);
		}

		@Override
		public VoxelShape getBlockShape(BlockState state, BlockGetter level, BlockPos pos) {
			return Columns.cover(state) ? Shapes.empty() : super.getBlockShape(state, level, pos);
		}
	}

	// ----- One column

	/**
	 * The column whose A line runs through line (x and z), the ground searched around the height around, the width running to
	 * right: what to cut, or why the cut stops here. The surface follows the A line; the other lines use its two heights. The
	 * checks per cell are Columns.protect (claim, circle, seams, block entity, farmland, path, fluid), then what the block is;
	 * the people last. Reusable for the Западня (0.3.12): the same column and the same stops.
	 */
	public static Column column(ServerLevel level, ServerPlayer player, Rules rules, BlockPos line, int around, Direction right) {
		Columns.Surface surface = Columns.surface(level, line.getX(), line.getZ(), around, rules.follow());
		if (!surface.found()) return new Halt(surface.fluid() ? Stop.LIQUID : Stop.CLIFF);
		int top = surface.y();
		List<BlockPos> covers = new ArrayList<>();
		List<BlockPos> cells = new ArrayList<>();
		for (int k = 0; k < rules.width(); k++) {
			int x = line.getX() + right.getStepX() * k;
			int z = line.getZ() + right.getStepZ() * k;
			// What lies on the ground goes with the column: a plant, a snow layer, a flower
			BlockPos coverPos = new BlockPos(x, top + 1, z);
			BlockState cover = level.getBlockState(coverPos);
			if (!cover.getFluidState().isEmpty()) return new Halt(Stop.LIQUID);
			if (!cover.isAir() && Columns.cover(cover)) {
				Stop stop = Columns.protect(level, player, coverPos, cover);
				if (stop != null) return new Halt(stop);
				covers.add(coverPos);
			}
			for (int j = 0; j < rules.depth(); j++) {
				BlockPos pos = new BlockPos(x, top - j, z);
				BlockState state = level.getBlockState(pos);
				if (state.is(VeldarTags.DIG_GROUND)) {
					Stop stop = Columns.protect(level, player, pos, state);
					if (stop != null) return new Halt(stop);
					cells.add(pos);
				} else if (!Columns.cover(state)) {
					Stop stop = Columns.protect(level, player, pos, state);
					return new Halt(stop != null ? stop : Columns.kind(state));
				}
			}
		}
		int last = rules.width() - 1;
		AABB region = new AABB(Math.min(line.getX(), line.getX() + right.getStepX() * last), top - rules.depth() + 1,
			Math.min(line.getZ(), line.getZ() + right.getStepZ() * last), Math.max(line.getX(), line.getX() + right.getStepX() * last) + 1, top + 2,
			Math.max(line.getZ(), line.getZ() + right.getStepZ() * last) + 1);
		if (Columns.peopleNear(level, player, region, rules.peopleMargin())) return new Halt(Stop.PEOPLE);
		List<BlockPos> order = new ArrayList<>(covers);
		order.addAll(cells);
		return new Cut(top, order);
	}

	// ----- The job

	/** The plan of the block node: a column a tick until the length is cut or a column stops it. */
	private static final class Dig implements BlockBreaker.Plan {
		private final ServerPlayer player;
		private final Rules rules;
		private final Direction dir;
		private BlockPos line;
		private int around;
		private int cut;
		private @Nullable Stop halt;

		Dig(ServerPlayer player, Rules rules, Start start) {
			this.player = player;
			this.rules = rules;
			this.dir = start.dir();
			this.line = start.line();
			this.around = start.around();
		}

		@Override
		public @Nullable List<BlockBreaker.Target> next(BlockBreaker.Job job) {
			if (cut >= rules.length()) {
				job.last();
				return List.of();
			}
			ServerLevel level = job.level();
			Column column = column(level, player, rules, line, around, dir.getClockWise());
			if (column instanceof Halt stopped) {
				halt = stopped.stop();
				job.last();
				return List.of();
			}
			Cut next = (Cut) column;
			List<BlockBreaker.Target> targets = new ArrayList<>();
			for (BlockPos pos : next.cells()) targets.add(BlockBreaker.Target.of(level, pos));
			columnEffect(level, line, next.top(), dir.getClockWise(), rules.width());
			around = next.top();
			line = line.relative(dir);
			cut++;
			return targets;
		}

		@Override
		public void ended(BlockBreaker.Job job, BlockBreaker.End how) {
			if (how != BlockBreaker.End.DONE || halt == null) return;
			player.sendOverlayMessage(Texts.prefixed(Component.translatable(Texts.TRENCH_STOP, PowerDef.name(POWER).withStyle(ChatFormatting.AQUA),
				halt.word(), cut, rules.length()).withStyle(ChatFormatting.YELLOW)));
		}
	}

	// ----- Look and sound

	// Slate dust over the columns' tops and the crumble of rooted dirt, heard about 16 blocks
	private static void columnEffect(ServerLevel level, BlockPos line, int top, Direction right, int width) {
		DustParticleOptions dust = new DustParticleOptions(SLATE, 1.1F);
		for (int k = 0; k < width; k++) {
			double x = line.getX() + right.getStepX() * k + 0.5;
			double z = line.getZ() + right.getStepZ() * k + 0.5;
			level.sendParticles(dust, x, top + 1.1, z, 6, 0.3, 0.1, 0.3, 0.0);
		}
		Ambience.TRENCH_COLUMN.playAt(level, new Vec3(line.getX() + 0.5, top + 0.5, line.getZ() + 0.5));
	}

	// A ring of slate dust at the feet and the heavier crumble, heard about 24 blocks
	private static void pressEffect(ServerPlayer player) {
		ServerLevel level = player.level();
		DustParticleOptions dust = new DustParticleOptions(SLATE, 1.2F);
		int points = 16;
		for (int i = 0; i < points; i++) {
			double angle = Math.PI * 2.0 * i / points;
			level.sendParticles(dust, player.getX() + Math.cos(angle) * 1.1, player.getY() + 0.1, player.getZ() + Math.sin(angle) * 1.1, 1, 0.05, 0.02, 0.05, 0.0);
		}
		Ambience.TRENCH_PRESS.playAt(level, player.position());
	}
}
