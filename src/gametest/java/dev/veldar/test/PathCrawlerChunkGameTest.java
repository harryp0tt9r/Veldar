package dev.veldar.test;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.cooldown.CooldownService;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.ManaStats;
import dev.veldar.path.PathCrawler;
import dev.veldar.power.KeyPressHandler;
import dev.veldar.power.PowerKey;
import dev.veldar.serpent.Bindweed;
import dev.veldar.sign.SignIds;
import dev.veldar.sign.SignService;

public class PathCrawlerChunkGameTest {
	@GameTest(setupTicks = 39, maxTicks = 160)
	public void routeCrossesLoadedEdgeAndEndsWhenNextChunkUnloads(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		ServerChunkCache chunks = level.getChunkSource();
		BlockPos start = new BlockPos(320014, 220, 320008);
		BlockPos across = start.east(4);
		BlockPos edge = start.east().south(2);
		BlockPos lava = edge.east();
		ChunkPos here = ChunkPos.containing(start);
		ChunkPos there = ChunkPos.containing(across);
		chunks.addTicketWithRadius(TicketType.FORCED, here, 0);
		FakePlayer player = ManaTestUtil.survivor(helper);
		Runnable close = () -> {
			Bindweed.cancel(player);
			SignService.forget(player.getUUID());
			ManaTestUtil.done(player);
			chunks.removeTicketWithRadius(TicketType.FORCED, here, 0);
			chunks.removeTicketWithRadius(TicketType.FORCED, there, 0);
		};

		try {
			level.getChunk(here.x(), here.z());
			level.getChunk(there.x(), there.z());
			floor(level, start, 0, 1, 0, 2);
			level.setBlock(lava, Blocks.LAVA.defaultBlockState(), Block.UPDATE_CLIENTS);
			level.setBlock(start.east(10), Blocks.IRON_ORE.defaultBlockState(), Block.UPDATE_CLIENTS);
		} catch (RuntimeException | Error failure) {
			close.run();
			throw failure;
		}

		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(chunks.getChunkNow(there.x(), there.z()) == null, "only the starting chunk remains loaded"))
			.thenExecute(() -> {
				try {
					var blocked = PathCrawler.search(level, start, 32, cell -> cell.equals(across) ? cell : null, null);
					helper.assertFalse(blocked.busy(), "the search was admitted");
					helper.assertTrue(blocked.route() == null, "a route cannot cross the unloaded chunk edge");
					var along = PathCrawler.search(level, start, 32, cell -> cell.equals(edge) ? cell : null, null);
					helper.assertFalse(along.busy(), "the search along the edge was admitted");
					helper.assertTrue(along.route() == null, "the route cannot enter a cell with an unchecked lava neighbor");
					helper.assertTrue(chunks.getChunkNow(there.x(), there.z()) == null, "search added no chunk ticket");

					player.snapTo(start.getX() + 0.5, start.getY(), start.getZ() + 0.5);
					TestUtil.withMasters(helper, () -> {
						player.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", player.nameAndId(), 2));
						player.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.RAW_IRON));
						ManaService.fill(player);
						KeyPressHandler.handle(player, PowerKey.X);
						helper.assertTrue(SignService.has(player, SignIds.BINDWEED_EMPTY), "ore discovery ignores the unloaded destination");
						helper.assertTrue(chunks.getChunkNow(there.x(), there.z()) == null, "ore discovery added no chunk ticket");
						CooldownService.resetAll(player);

						chunks.addTicketWithRadius(TicketType.FORCED, there, 0);
						level.getChunk(there.x(), there.z());
						helper.assertTrue(level.getBlockState(lava).is(Blocks.LAVA), "the unloaded chunk hid a lava neighbor");
						level.setBlock(lava, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
						floor(level, start, 2, 10, 0, 0);
						KeyPressHandler.handle(player, PowerKey.X);
						helper.assertTrue(Bindweed.active(player), "with both chunks loaded, X starts the trail across the edge");
					}, "great_serpent");
					chunks.removeTicketWithRadius(TicketType.FORCED, there, 0);
				} catch (RuntimeException | Error failure) {
					close.run();
					throw failure;
				}
			})
			.thenWaitUntil(() -> helper.assertTrue(chunks.getChunkNow(there.x(), there.z()) == null, "destination chunk unloaded"))
			.thenExecute(() -> {
				long spent = ManaStats.spentCenti(player.getUUID(), Bindweed.POWER);
				helper.runAfterDelay(11, () -> {
					try {
						helper.assertTrue(chunks.getChunkNow(here.x(), here.z()) != null, "the starting chunk stayed loaded");
						helper.assertTrue(chunks.getChunkNow(there.x(), there.z()) == null, "the trail did not reload the destination");
						helper.assertFalse(Bindweed.active(player), "unloading ends the session");
						helper.assertFalse(SignService.has(player, SignIds.BINDWEED), "unloading clears the sign");
						helper.assertTrue(CooldownService.ready(player, Bindweed.POWER), "unloading leaves the next search available");
						helper.assertTrue(spent >= 600, "search payment remains accounted for");
						helper.assertValueEqual(ManaStats.spentCenti(player.getUUID(), Bindweed.POWER), spent,
							"no further road payment after unload");
					} finally {
						close.run();
					}
					helper.succeed();
				});
			});
		helper.runAfterDelay(145, () -> {
			close.run();
			helper.fail("destination chunk did not unload in time");
		});
	}

	@GameTest(setupTicks = 47)
	public void nodeAndDistanceLimitsAreHard(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		BlockPos start = new BlockPos(321000, 220, 321000);
		floor(level, start, -48, 48, -48, 48);
		int[] visited = {0};
		var empty = PathCrawler.search(level, start, 48, cell -> {
			visited[0]++;
			return null;
		}, null);
		helper.assertFalse(empty.busy(), "the search was admitted");
		helper.assertValueEqual(visited[0], 4000, "search stops at the 4,000-node cap");

		BlockPos outside = start.east(33);
		var limited = PathCrawler.search(level, start, 32, cell -> cell.equals(outside) ? cell : null, null);
		helper.assertFalse(limited.busy(), "the second search was admitted");
		helper.assertTrue(limited.route() == null, "the 33rd step is outside the stage-two path limit");
		helper.succeed();
	}

	@GameTest(setupTicks = 51)
	public void pathDetoursAndStepsUpAndDown(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		BlockPos start = new BlockPos(321250, 220, 321250);
		BlockPos goal = start.east(5);
		BlockPos wall = start.east(2);
		BlockPos step = wall.south();
		floor(level, start, 0, 5, 0, 1);
		level.setBlock(wall, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
		level.setBlock(wall.above(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
		level.setBlock(step, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);

		var result = PathCrawler.search(level, start, 32, cell -> cell.equals(goal) ? cell : null, null);
		var route = result.route();
		helper.assertTrue(route != null && !result.busy(), "there is a route around the wall");
		helper.assertTrue(route.cells().contains(step.above()), "the detour takes the one-block step up");
		helper.assertValueEqual(route.cells().getLast(), goal, "the route steps down to the goal");
		helper.assertValueEqual(route.length(), 7, "the wall adds two horizontal moves to the shortest path");
		helper.succeed();
	}

	private static void floor(ServerLevel level, BlockPos start, int xMin, int xMax, int zMin, int zMax) {
		for (int x = xMin; x <= xMax; x++) {
			for (int z = zMin; z <= zMax; z++) {
				level.setBlock(start.offset(x, -1, z), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
			}
		}
	}
}
