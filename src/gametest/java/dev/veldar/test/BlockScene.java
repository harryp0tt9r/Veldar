package dev.veldar.test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.phys.AABB;

import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;

import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Artifacts;
import dev.veldar.block.PlacedBlocks;

/**
 * What the tests of the block node and of the powers on it (0.2.10) share: blocks put into the test area by relative
 * position, every block remembered with the state it replaced and put back at close (the game test only clears its own box of
 * 8 blocks, and a scene may reach farther inside its slot of 15 by 17), the item entities the breaks dropped swept away, and the
 * ring of placed blocks of the players the scene names forgotten. A scene can also play a claim mod: refuse(pos) makes a BEFORE
 * listener say no to the break of that block, until the scene closes.
 */
final class BlockScene implements AutoCloseable {
	// The blocks whose break a BEFORE listener refuses (all scenes together; each removes its own at close)
	private static final Set<BlockPos> REFUSED = ConcurrentHashMap.newKeySet();

	static {
		PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, blockEntity) -> !REFUSED.contains(pos));
	}

	final GameTestHelper helper;
	final ServerLevel level;
	private final Map<BlockPos, BlockState> before = new LinkedHashMap<>();
	private final List<UUID> ringOwners = new ArrayList<>();
	private final List<BlockPos> refused = new ArrayList<>();

	BlockScene(GameTestHelper helper) {
		this.helper = helper;
		this.level = helper.getLevel();
	}

	BlockPos abs(int x, int y, int z) {
		return helper.absolutePos(new BlockPos(x, y, z));
	}

	BlockPos set(int x, int y, int z, Block block) {
		return set(x, y, z, block.defaultBlockState());
	}

	BlockPos set(int x, int y, int z, BlockState state) {
		return setAbs(abs(x, y, z), state);
	}

	BlockPos setAbs(BlockPos pos, BlockState state) {
		before.putIfAbsent(pos.immutable(), level.getBlockState(pos));
		level.setBlock(pos, state, Block.UPDATE_CLIENTS);
		return pos.immutable();
	}

	// n blocks in a row from (x, y, z) toward dir, as absolute positions in order
	List<BlockPos> line(int x, int y, int z, Direction dir, int n, Block block) {
		List<BlockPos> out = new ArrayList<>();
		BlockPos start = abs(x, y, z);
		for (int i = 0; i < n; i++) out.add(setAbs(start.relative(dir, i), block.defaultBlockState()));
		return out;
	}

	// A box of blocks: dx by dy by dz from (x, y, z)
	List<BlockPos> cube(int x, int y, int z, int dx, int dy, int dz, Block block) {
		List<BlockPos> out = new ArrayList<>();
		for (int i = 0; i < dx; i++) {
			for (int j = 0; j < dy; j++) {
				for (int k = 0; k < dz; k++) out.add(setAbs(abs(x + i, y + j, z + k), block.defaultBlockState()));
			}
		}
		return out;
	}

	BlockState at(BlockPos pos) {
		return level.getBlockState(pos);
	}

	boolean is(BlockPos pos, Block block) {
		return level.getBlockState(pos).is(block);
	}

	boolean air(BlockPos pos) {
		return level.getBlockState(pos).isAir();
	}

	// How many of the positions hold this block
	int count(List<BlockPos> positions, Block block) {
		int n = 0;
		for (BlockPos pos : positions) {
			if (is(pos, block)) n++;
		}
		return n;
	}

	// The items lying on the ground within this many blocks of the position, as a count of items
	int items(BlockPos pos, double radius) {
		int total = 0;
		for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(radius))) total += item.getItem().getCount();
		return total;
	}

	// The break of this block is refused by a BEFORE listener, as a claim mod would, until the scene closes
	void refuse(BlockPos pos) {
		BlockPos at = pos.immutable();
		refused.add(at);
		REFUSED.add(at);
	}

	/**
	 * Runs body with the level's world border moved to the square of this centre and size (a block is inside when its corner is in
	 * [centre - size / 2, centre + size / 2) on both axes: ServerLevel.mayInteract asks it, destroyBlock does not), and puts it back
	 * as it was after, also when an assertion fails. Everything in body is synchronous, so no tick sees the border moved.
	 */
	void withBorder(double centerX, double centerZ, double size, Runnable body) {
		WorldBorder border = level.getWorldBorder();
		double oldX = border.getCenterX();
		double oldZ = border.getCenterZ();
		double oldSize = border.getSize();
		try {
			border.setCenter(centerX, centerZ);
			border.setSize(size);
			body.run();
		} finally {
			border.setCenter(oldX, oldZ);
			border.setSize(oldSize);
		}
	}

	// A player whose entries of the ring of placed blocks are forgotten at close
	void ringOwner(UUID player) {
		ringOwners.add(player);
	}

	static UUID instance(ItemStack stack) {
		ArtifactData data = Artifacts.data(stack);
		if (data == null) throw new IllegalStateException("not an artifact: " + stack);
		return data.instance();
	}

	@Override
	public void close() {
		for (BlockPos pos : refused) REFUSED.remove(pos);
		refused.clear();
		if (before.isEmpty()) return;
		double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, minZ = Double.MAX_VALUE;
		double maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
		for (Map.Entry<BlockPos, BlockState> entry : before.entrySet()) {
			BlockPos pos = entry.getKey();
			level.setBlock(pos, entry.getValue(), Block.UPDATE_CLIENTS);
			minX = Math.min(minX, pos.getX());
			minY = Math.min(minY, pos.getY());
			minZ = Math.min(minZ, pos.getZ());
			maxX = Math.max(maxX, pos.getX() + 1);
			maxY = Math.max(maxY, pos.getY() + 1);
			maxZ = Math.max(maxZ, pos.getZ() + 1);
		}
		// Only this scene's own drops: the tests of a batch run side by side about 15 blocks apart and count items of their own
		for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, new AABB(minX, minY, minZ, maxX, maxY, maxZ).inflate(1.0))) item.discard();
		before.clear();
		for (UUID owner : ringOwners) PlacedBlocks.release(owner);
		ringOwners.clear();
	}
}
