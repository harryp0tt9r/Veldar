package dev.veldar.serpent;

import java.util.HashSet;
import java.util.Set;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import dev.veldar.data.ManaGrowth;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.mana.ManaService;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/** A cutaway test seam. The only alternative to the straight is the three-cell southern turn. */
record TunnelScene(ServerLevel level, BlockPos start) {
	static void fillExperiencedReserve(ServerPlayer player) {
		player.setAttached(VeldarAttachments.MANA_GROWTH, new ManaGrowth(true, true, true, false));
		ManaService.fill(player);
	}

	void build(boolean bypass) {
		for (BlockPos pos : BlockPos.betweenClosed(at(-2, -1, -2), at(9, 2, 2))) {
			level.setBlockAndUpdate(pos, Blocks.BEDROCK.defaultBlockState());
		}
		for (int x = -1; x <= 6; x++) column(x, 0, x <= 0 ? Blocks.AIR : Blocks.STONE);
		if (bypass) for (int x = 2; x <= 4; x++) column(x, 1, Blocks.TUFF);
		set(ore(), Blocks.IRON_ORE);
	}

	BlockPos at(int x, int y, int z) {
		return start.offset(x, y, z);
	}

	BlockPos ore() {
		return at(7, 0, 0);
	}

	void column(int x, int z, Block block) {
		for (int y = 0; y < 2; y++) set(at(x, y, z), block);
	}

	boolean is(BlockPos pos, Block block) {
		return level.getBlockState(pos).is(block);
	}

	void set(BlockPos pos, Block block) {
		level.setBlockAndUpdate(pos, block.defaultBlockState());
	}

	Set<BlockPos> cleared() {
		Set<BlockPos> result = new HashSet<>();
		for (BlockPos block : BlockPos.betweenClosed(at(1, 0, -2), at(7, 1, 2))) {
			if (is(block, Blocks.AIR)) result.add(block.immutable());
		}
		return result;
	}

	Set<BlockPos> expected(boolean detour) {
		Set<BlockPos> result = new HashSet<>();
		for (int y = 0; y <= 1; y++) {
			for (int x = 1; x <= 6; x++) if (x != 3 || !detour) result.add(at(x, y, 0));
			if (detour) for (int x = 2; x <= 4; x++) result.add(at(x, y, 1));
		}
		return result;
	}
}
