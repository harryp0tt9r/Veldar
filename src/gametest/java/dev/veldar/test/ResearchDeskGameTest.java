package dev.veldar.test;

import dev.veldar.izbornik.Izbornik;
import dev.veldar.izbornik.ResearchTableBlock;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

public final class ResearchDeskGameTest {
	private static final BlockPos ANCHOR = new BlockPos(2, 1, 2);

	@GameTest
	public void creativeDeskFacesAllFourDirections(GameTestHelper helper) {
		var connection = TestUtil.connect(helper);
		try {
			var player = connection.player();
			player.setGameMode(GameType.CREATIVE);
			player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Izbornik.TABLE_ITEM));
			BlockPos anchor = helper.absolutePos(ANCHOR);
			for (Direction facing : Direction.Plane.HORIZONTAL) {
				BlockPos second = anchor.relative(facing.getClockWise());
				setAir(helper, anchor, second);
				helper.assertTrue(place(player, anchor, facing).consumesAction(), "placing the research desk succeeds");
				assertPair(helper, anchor, second, facing);
				helper.assertTrue(player.gameMode.destroyBlock(second), "creative can destroy the right half");
				assertGone(helper, anchor, second);
				helper.assertItemEntityCountIs(Izbornik.TABLE_ITEM, ANCHOR, 3, 0);
			}
			helper.assertValueEqual(player.getMainHandItem().getCount(), 1, "creative keeps its desk item");
			helper.succeed();
		} finally {
			connection.leave();
		}
	}

	@GameTest
	public void blockedSecondHalfLeavesFirstPositionAndItemAlone(GameTestHelper helper) {
		var connection = TestUtil.connect(helper);
		try {
			var player = connection.player();
			player.setGameMode(GameType.SURVIVAL);
			player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Izbornik.TABLE_ITEM));
			BlockPos anchor = helper.absolutePos(ANCHOR);
			BlockPos second = anchor.east();
			helper.getLevel().setBlockAndUpdate(anchor, Blocks.AIR.defaultBlockState());
			helper.getLevel().setBlockAndUpdate(second, Blocks.STONE.defaultBlockState());
			helper.assertFalse(place(player, anchor, Direction.NORTH).consumesAction(), "the obstruction blocks placement");
			helper.assertTrue(helper.getLevel().getBlockState(anchor).isAir(), "the first half was never installed");
			helper.assertTrue(helper.getLevel().getBlockState(second).is(Blocks.STONE), "the obstruction stays intact");
			helper.assertValueEqual(player.getMainHandItem().getCount(), 1, "the item was never consumed");
			helper.succeed();
		} finally {
			connection.leave();
		}
	}

	@GameTest
	public void breakingEitherHalfInSurvivalDropsOneDesk(GameTestHelper helper) {
		var connection = TestUtil.connect(helper);
		try {
			var player = connection.player();
			player.setGameMode(GameType.SURVIVAL);
			BlockPos anchor = helper.absolutePos(ANCHOR);
			BlockPos second = anchor.east();
			setAir(helper, anchor, second);
			int breaks = 0;
			for (BlockPos broken : new BlockPos[] {anchor, second}) {
				player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Izbornik.TABLE_ITEM));
				helper.assertTrue(place(player, anchor, Direction.NORTH).consumesAction(), "survival placement succeeds");
				helper.assertTrue(player.getMainHandItem().isEmpty(), "two halves use one desk item");
				assertPair(helper, anchor, second, Direction.NORTH);
				helper.assertTrue(player.gameMode.destroyBlock(broken), "the selected half can be broken");
				assertGone(helper, anchor, second);
				helper.assertItemEntityCountIs(Izbornik.TABLE_ITEM, ANCHOR, 3, ++breaks);
			}
			helper.succeed();
		} finally {
			connection.leave();
		}
	}

	@GameTest
	public void legacyDeskKeepsItsItemBesideAnObstruction(GameTestHelper helper) {
		var connection = TestUtil.connect(helper);
		try {
			var player = connection.player();
			player.setGameMode(GameType.SURVIVAL);
			BlockPos anchor = helper.absolutePos(ANCHOR);
			BlockPos second = anchor.east();
			helper.getLevel().setBlockAndUpdate(anchor, Izbornik.TABLE.defaultBlockState());
			helper.getLevel().setBlockAndUpdate(second, Blocks.STONE.defaultBlockState());
			helper.assertTrue(player.gameMode.destroyBlock(anchor), "the legacy desk can be recovered");
			helper.assertTrue(helper.getLevel().getBlockState(second).is(Blocks.STONE), "the legacy break preserves its neighbor");
			helper.assertItemEntityCountIs(Izbornik.TABLE_ITEM, ANCHOR, 3, 1);
			helper.succeed();
		} finally {
			connection.leave();
		}
	}

	private static InteractionResult place(ServerPlayer player, BlockPos anchor, Direction facing) {
		player.snapTo(anchor.getX() + 0.5, anchor.getY(), anchor.getZ() + 2.5);
		player.setYRot(facing.getOpposite().toYRot());
		var hit = new BlockHitResult(Vec3.atCenterOf(anchor), Direction.UP, anchor, false);
		return Izbornik.TABLE_ITEM.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit));
	}

	private static void setAir(GameTestHelper helper, BlockPos anchor, BlockPos second) {
		helper.getLevel().setBlockAndUpdate(anchor, Blocks.AIR.defaultBlockState());
		helper.getLevel().setBlockAndUpdate(second, Blocks.AIR.defaultBlockState());
	}

	private static void assertPair(GameTestHelper helper, BlockPos anchor, BlockPos second, Direction facing) {
		helper.assertTrue(helper.getLevel().getBlockState(anchor) == ResearchTableBlock.state(facing, ResearchTableBlock.Part.LEFT),
			"the clicked position holds the left half");
		helper.assertTrue(helper.getLevel().getBlockState(second) == ResearchTableBlock.state(facing, ResearchTableBlock.Part.RIGHT),
			"the matching right half sits clockwise of the facing");
	}

	private static void assertGone(GameTestHelper helper, BlockPos anchor, BlockPos second) {
		helper.assertTrue(helper.getLevel().getBlockState(anchor).isAir(), "the left half is gone");
		helper.assertTrue(helper.getLevel().getBlockState(second).isAir(), "the right half is gone");
	}
}
