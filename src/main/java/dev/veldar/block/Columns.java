package dev.veldar.block;

import java.util.Optional;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.npc.Npc;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.tag.convention.v2.ConventionalBlockTags;

import dev.veldar.hearth.HearthService;
import dev.veldar.hearth.HearthStatus;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarTags;
import dev.veldar.mana.ManaRules;

/**
 * The column checks that every power cutting a column of blocks shares (docs/dev/powers/earth_rumble.md): the Ров now, the
 * Западня in 0.3.12 and the Обкоп in 0.3.14 later. What a block is to such a power: cover (air, a replaceable plant, a snow
 * layer, a flower: it is cut with the column or passed over), the surface of a column near a height (followed up or down), and
 * what stops a cut at a block (a Stop: a reason with a word of its own). protect is the check that holds for any block of a
 * column, ground or not: the claim (ServerLevel.mayInteract and blockActionRestricted), the Hearth's circle, the seams of the
 * obelisk and of the Оберег (BlockGuards), block entities, farmland, paths and fluids; kind names what a block is that the
 * shovel does not dig. A person near a column stops the cut before it (people).
 */
public final class Columns {
	/** The reason a cut stops: its word, «камень» or «Очаг» (the player hears a cue; the word is for the log and the tests). */
	public record Stop(String key) {
		public static final Stop STONE = new Stop("stone");
		public static final Stop ORE = new Stop("ore");
		public static final Stop LOGS = new Stop("logs");
		public static final Stop LIQUID = new Stop("liquid");
		public static final Stop BUILT = new Stop("built");
		public static final Stop CHEST = new Stop("chest");
		public static final Stop BED = new Stop("bed");
		public static final Stop PATH = new Stop("path");
		public static final Stop HEARTH = new Stop("hearth");
		public static final Stop CLAIM = new Stop("claim");
		public static final Stop PEOPLE = new Stop("people");
		public static final Stop CLIFF = new Stop("cliff");
		public static final Stop OBELISK = new Stop("obelisk");
	}

	/** The surface of a column: its height, or none; fluid is true when the range held a fluid (then none means «жидкость»). */
	public record Surface(boolean found, int y, boolean fluid) {
	}

	private Columns() {
	}

	/**
	 * Air, a replaceable plant (short grass, ferns, a snow layer: the vanilla tag), a flower or a sapling: what lies on the
	 * ground and is cut with it, or passed over inside a cut. Fluids are not cover. #minecraft:flowers is not used, since it also
	 * holds cherry and azalea leaves, a spore blossom and a chorus flower: those are blocks, not plants lying on the ground.
	 */
	public static boolean cover(BlockState state) {
		if (state.isAir()) return true;
		if (!state.getFluidState().isEmpty()) return false;
		return state.is(BlockTags.REPLACEABLE) || state.is(BlockTags.SMALL_FLOWERS) || tallFlower(state) || sapling(state);
	}

	// The flowers two blocks tall (the lower half is the block in the way; the upper half goes with it)
	private static boolean tallFlower(BlockState state) {
		return state.is(Blocks.SUNFLOWER) || state.is(Blocks.LILAC) || state.is(Blocks.ROSE_BUSH) || state.is(Blocks.PEONY);
	}

	// The saplings of trees; the azaleas and the mangrove propagule are in the tag too and are bushes, which stop the cut as blocks do
	private static boolean sapling(BlockState state) {
		return state.is(BlockTags.SAPLINGS) && !state.is(Blocks.AZALEA) && !state.is(Blocks.FLOWERING_AZALEA) && !state.is(Blocks.MANGROVE_PROPAGULE);
	}

	/**
	 * The surface of the column at (x, z) near the height around: the nearest height, trying around, then one up, one down, two
	 * up and so on up to follow blocks each way, where a block that is not cover has cover or a fluid over it. No such height is
	 * a missing surface (a drop, or a wall higher than follow); fluid says a fluid was in the range, for the reason of the stop.
	 */
	public static Surface surface(ServerLevel level, int x, int z, int around, int follow) {
		boolean fluid = false;
		for (int i = 0; i <= 2 * follow; i++) {
			int y = around + (i + 1) / 2 * (i % 2 == 1 ? 1 : -1);
			if (!level.isInsideBuildHeight(y) || !level.hasChunkAt(new BlockPos(x, y, z))) continue;
			BlockState state = level.getBlockState(new BlockPos(x, y, z));
			if (!state.getFluidState().isEmpty()) {
				fluid = true;
				continue;
			}
			if (cover(state)) continue;
			BlockState above = level.getBlockState(new BlockPos(x, y + 1, z));
			if (cover(above) || !above.getFluidState().isEmpty()) return new Surface(true, y, fluid);
		}
		return new Surface(false, 0, fluid);
	}

	/**
	 * What stops any power that cuts a column at this cell, whatever the block, or null: a claim or the spawn protection (the
	 * world does not let this player act there), the Hearth's circle, a seam (the obelisk, the Оберег), a block entity, farmland,
	 * a path, a fluid.
	 */
	public static @Nullable Stop protect(ServerLevel level, ServerPlayer player, BlockPos pos, BlockState state) {
		return protect(level, player, pos, state, false);
	}

	/** Queue-safe protection. Treat the saved Hearth as lit until its unloaded chunk can be verified. */
	public static @Nullable Stop protectLoaded(ServerLevel level, ServerPlayer player, BlockPos pos, BlockState state) {
		return protect(level, player, pos, state, true);
	}

	private static @Nullable Stop protect(ServerLevel level, ServerPlayer player, BlockPos pos, BlockState state, boolean loadedOnly) {
		if (!level.mayInteract(player, pos) || player.blockActionRestricted(level, pos, player.gameMode.getGameModeForPlayer())) return Stop.CLAIM;
		if (inHearthZone(level, pos, loadedOnly)) return Stop.HEARTH;
		String closed = BlockGuards.closedToColumns(level, player, pos, state);
		if (closed != null) return new Stop(closed);
		if (state.hasBlockEntity()) return Stop.CHEST;
		if (state.is(Blocks.FARMLAND)) return Stop.BED;
		if (state.is(Blocks.DIRT_PATH)) return Stop.PATH;
		if (!state.getFluidState().isEmpty()) return Stop.LIQUID;
		return null;
	}

	/** What a block is that the shovel does not dig and protect found nothing against: ore, logs, a building block, else stone. */
	public static Stop kind(BlockState state) {
		if (state.is(VeldarTags.VEIN_ORES) || state.is(Blocks.ANCIENT_DEBRIS) || state.is(ConventionalBlockTags.ORES)) return Stop.ORE;
		if (state.is(BlockTags.LOGS)) return Stop.LOGS;
		if (state.is(VeldarTags.TRENCH_BUILT)) return Stop.BUILT;
		return Stop.STONE;
	}

	/**
	 * Whether the cell lies in the circle of the lit Последний Очаг: 24 blocks from the middle of its block, in its world. The
	 * circle is looked at only near the kept point (a point far away costs nothing), and only a burning Hearth counts.
	 */
	public static boolean inHearthZone(ServerLevel level, BlockPos pos) {
		return inHearthZone(level, pos, false);
	}

	private static boolean inHearthZone(ServerLevel level, BlockPos pos, boolean loadedOnly) {
		MinecraftServer server = level.getServer();
		Optional<GlobalPos> point = HearthService.point(server);
		if (point.isEmpty() || !point.get().dimension().equals(level.dimension())) return false;
		double radius = ManaRules.HEARTH_RADIUS;
		if (Vec3.atCenterOf(pos).distanceToSqr(Vec3.atCenterOf(point.get().pos())) > radius * radius) return false;
		if (!loadedOnly) return HearthService.status(server) instanceof HearthStatus.Valid;
		BlockPos hearth = point.get().pos();
		if (!level.isInWorldBounds(hearth)) return false;
		var chunk = level.getChunkSource().getChunkNow(hearth.getX() >> 4, hearth.getZ() >> 4);
		return chunk == null || chunk.getBlockState(hearth).is(VeldarBlocks.LAST_HEARTH);
	}

	/** Whether the entity is someone the cut leaves room for: another player, a villager or a trader, a tamed pet. */
	public static boolean person(Entity entity, ServerPlayer digger) {
		if (entity == digger || !entity.isAlive()) return false;
		if (entity instanceof ServerPlayer other) return !other.isSpectator();
		if (entity instanceof Npc) return true;
		return entity instanceof OwnableEntity pet && pet.getOwnerReference() != null;
	}

	/** Whether a person is within margin blocks of the box (the cells of a column, the box's own edges included). */
	public static boolean peopleNear(ServerLevel level, ServerPlayer digger, AABB cells, double margin) {
		return !level.getEntitiesOfClass(Entity.class, cells.inflate(margin), entity -> person(entity, digger)).isEmpty();
	}
}
