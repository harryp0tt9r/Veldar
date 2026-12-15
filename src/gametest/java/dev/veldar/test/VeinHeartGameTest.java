package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.ToLongFunction;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.entity.item.ItemEntity;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.block.BlockBreaker;
import dev.veldar.block.PlacedBlocks;
import dev.veldar.data.MasterRegistry;
import dev.veldar.mana.DripService;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.ManaStats;
import dev.veldar.power.Powers;
import dev.veldar.serpent.VeinHeart;
import dev.veldar.text.Cues.Cue;

/**
 * Сердце жилы (0.2.10): the vein a master pickaxe pulls when an ore is broken. A scene is a row of ore along x, the pickaxe
 * breaks the first block (a break of his own: PlayerBlockBreakEvents.AFTER) and the jobs of the block node run by hand, a pass
 * at a time (BlockBreaker.runPasses), with the master registry valid for the whole step (the master answers at every break:
 * StrangerGuard). Reserve 10: a drop costs 0.25 and the line is 3.00. The pause is moved with the power's clock.
 */
public class VeinHeartGameTest {
	private static final Identifier POWER = TestUtil.id("vein_heart");
	private static final int DROP = 25;

	private static FakePlayer miner(GameTestHelper helper, GameType mode) {
		FakePlayer p = TestUtil.fakePlayer(helper, mode);
		p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", p.nameAndId()));
		ManaService.fill(p);
		return p;
	}

	private static void done(BlockScene scene, ServerPlayer... players) {
		scene.close();
		for (ServerPlayer p : players) {
			for (BlockBreaker.Job job : BlockBreaker.jobsOf(p)) job.cancel();
			VeinHeart.forget(p);
			ManaTestUtil.done(p);
		}
	}

	// The jobs of the player run for this many passes
	private static void run(ServerPlayer p, int passes) {
		BlockBreaker.runPasses(List.of(p), passes);
	}

	@GameTest(skyAccess = true)
	public void everyBlockInALongVeinIsPulledAndAccounted(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer p = miner(helper, GameType.SURVIVAL);
			try {
				List<BlockPos> row = scene.line(0, 2, 3, Direction.EAST, 12, Blocks.IRON_ORE);
				p.getMainHandItem().remove(DataComponents.UNBREAKABLE);
				helper.assertTrue(p.gameMode.destroyBlock(row.getFirst()), "the pickaxe breaks the first");
				helper.assertValueEqual(BlockBreaker.jobsOf(p).size(), 1, "one active vein");
				List<Integer> left = new ArrayList<>();
				for (int pass = 0; pass < 24; pass++) {
					run(p, 1);
					left.add(scene.count(row, Blocks.IRON_ORE));
				}
				helper.assertValueEqual(left, List.of(11, 11, 10, 10, 9, 9, 8, 8, 7, 7, 6, 6, 5, 5, 4, 4, 3, 3, 2, 2, 1, 1, 0, 0),
					"one block per two passes, through the final block");
				helper.assertValueEqual(ManaService.centi(p), 1000 - 11 * DROP, "eleven paid pulls and a free origin");
				helper.assertValueEqual(ManaStats.spentCenti(p.getUUID(), POWER), 11L * DROP, "exact spending in the ledger");
				helper.assertValueEqual(p.getMainHandItem().getDamageValue(), 12, "one vanilla wear per block");
				run(p, 2);
				helper.assertValueEqual(BlockBreaker.jobsOf(p).size(), 0, "the exhausted job ends");
				helper.assertTrue(scene.items(row.get(5), 10.0) >= 12, "vanilla raw iron drops");
			} finally {
				done(scene, p);
			}
		}, "great_serpent");
		helper.succeed();
	}

	@GameTest(skyAccess = true)
	public void distantAndPreciousLastBlocksAreIncluded(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer p = miner(helper, GameType.SURVIVAL);
			try {
				List<BlockPos> diamond = scene.line(0, 2, 3, Direction.EAST, 12, Blocks.DIAMOND_ORE);
				p.gameMode.destroyBlock(diamond.getFirst());
				run(p, 26);
				helper.assertValueEqual(scene.count(diamond, Blocks.DIAMOND_ORE), 0, "every diamond was pulled");
				helper.assertValueEqual(ManaService.centi(p), 1000 - 11 * DROP, "all and only the extra diamonds were paid");
				VeinHeart.forget(p);
				List<BlockPos> pair = scene.line(0, 2, 5, Direction.EAST, 2, Blocks.DEEPSLATE_EMERALD_ORE);
				p.gameMode.destroyBlock(pair.getFirst());
				run(p, 5);
				helper.assertTrue(scene.air(pair.getLast()), "the only neighbour was pulled");
			} finally {
				done(scene, p);
			}
		}, "great_serpent");
		helper.succeed();
	}

	@GameTest(skyAccess = true)
	public void onlyTheManualBlockIsTakenFromALoneOre(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer p = miner(helper, GameType.SURVIVAL);
			try {
				BlockPos alone = scene.set(0, 2, 7, Blocks.COAL_ORE);
				p.gameMode.destroyBlock(alone);
				helper.assertValueEqual(BlockBreaker.jobsOf(p).size(), 0, "no job for a lone ore");
				helper.assertValueEqual(ManaService.centi(p), 1000, "only the free manual break");
			} finally {
				done(scene, p);
			}
		}, "great_serpent");
		helper.succeed();
	}

	@GameTest(skyAccess = true)
	public void silkTouchAppliesToEveryPulledBlock(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (BlockScene scene = new BlockScene(helper)) {
				FakePlayer p = miner(helper, GameType.SURVIVAL);
				try {
					ItemStack pickaxe = p.getMainHandItem();
					pickaxe.set(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY);
					pickaxe.enchant(TestUtil.regs(helper).lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SILK_TOUCH), 1);
					List<BlockPos> pair = scene.line(2, 2, 3, Direction.EAST, 2, Blocks.DIAMOND_ORE);
					p.gameMode.destroyBlock(pair.getFirst());
					run(p, 8);
					var drops = scene.level.getEntitiesOfClass(ItemEntity.class, new AABB(pair.getFirst()).inflate(2));
					helper.assertValueEqual(drops.stream().mapToInt(drop -> drop.getItem().is(Items.DIAMOND_ORE) ? drop.getItem().getCount() : 0).sum(),
						2, "the origin and paid pull both yield the ore block with Silk Touch");
					helper.assertValueEqual(ManaService.centi(p), 1000 - DROP, "only the extra ore costs a drop");
				} finally {
					VeinHeart.forget(p);
					ManaTestUtil.done(p);
				}
			}
		}, "great_serpent");
		helper.succeed();
	}

	@GameTest(setupTicks = 39, maxTicks = 160)
	public void followsALoadedChunkEdgeWithoutLoadingMissingChunks(GameTestHelper helper) {
		var level = helper.getLevel();
		var chunks = level.getChunkSource();
		BlockPos edge = new BlockPos(321503, 220, 321513);
		BlockPos across = edge.east();
		ChunkPos here = ChunkPos.containing(edge);
		ChunkPos there = ChunkPos.containing(across);
		chunks.addTicketWithRadius(TicketType.FORCED, here, 0);
		var ore = Blocks.IRON_ORE.defaultBlockState();
		level.getChunk(there.x(), there.z());
		level.setBlock(across, ore, Block.UPDATE_CLIENTS);
		helper.startSequence().thenWaitUntil(() -> helper.assertFalse(level.hasChunkAt(across), "the far chunk unloaded"))
			.thenExecute(() -> TestUtil.withMasters(helper, () -> {
				FakePlayer p = miner(helper, GameType.SURVIVAL);
				try {
					p.snapTo(edge.getX() - 0.5, edge.getY(), edge.getZ() + 0.5);
					// Observe the pull's chunk reads separately from vanilla block updates at the border.
					PlayerBlockBreakEvents.AFTER.invoker().afterBlockBreak(level, p, edge, ore, null);
					run(p, 8);
					helper.assertFalse(level.hasChunkAt(across), "the pull added no chunk ticket");
					helper.assertValueEqual(ManaService.centi(p), 1000, "an unloaded neighbour costs nothing");

					chunks.addTicketWithRadius(TicketType.FORCED, there, 0);
					level.getChunk(there.x(), there.z());
					level.setBlock(edge, ore, Block.UPDATE_CLIENTS);
					helper.assertTrue(p.gameMode.destroyBlock(edge), "break from the near side of the loaded edge");
					run(p, 8);
					helper.assertTrue(level.getBlockState(across).isAir(), "the ore across the loaded edge is removed");
					helper.assertValueEqual(ManaService.centi(p), 1000 - DROP, "the only automatic break is paid");
				} finally {
					VeinHeart.forget(p);
					ManaTestUtil.done(p);
					chunks.removeTicketWithRadius(TicketType.FORCED, here, 0);
					chunks.removeTicketWithRadius(TicketType.FORCED, there, 0);
				}
			}, "great_serpent")).thenSucceed();
	}

	/** On his knees the pickaxe breaks one block and pays nothing, at once and later. */
	@GameTest(skyAccess = true)
	public void sneakingTakesOneBlockForFree(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer p = miner(helper, GameType.SURVIVAL);
			try {
				List<BlockPos> row = scene.line(0, 2, 3, Direction.EAST, 9, Blocks.IRON_ORE);
				p.setShiftKeyDown(true);
				p.gameMode.destroyBlock(row.getFirst());
				helper.assertValueEqual(BlockBreaker.jobsOf(p).size(), 0, Component.literal("no job"));
				run(p, 20);
				helper.assertValueEqual(scene.count(row, Blocks.IRON_ORE), 8, Component.literal("only the broken one is gone"));
				helper.assertValueEqual(ManaService.centi(p), 1000, Component.literal("free"));
				// Standing up again, the same pickaxe pulls (no pause was started by the sneaking break)
				p.setShiftKeyDown(false);
				p.gameMode.destroyBlock(row.get(1));
				run(p, 20);
				helper.assertValueEqual(scene.count(row, Blocks.IRON_ORE), 0, Component.literal("standing up pulls the entire vein"));
			} finally {
				done(scene, p);
			}
		}, "great_serpent");
		helper.succeed();
	}

	/**
	 * Under the line the pickaxe pulls three blocks at most: the Ether at 3.20 cannot pay 0.25 and stay at 3.00, so the first
	 * drop is refused; three blocks are pulled for nothing, the Ether stays; the weak flag stands; the player hears the hourly
	 * NOT_ENOUGH cue once.
	 */
	@GameTest(skyAccess = true)
	public void belowTheLinePullsThree(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			TestUtil.Connected c = TestUtil.connect(helper);
			ServerPlayer p = c.player();
			p.setGameMode(GameType.SURVIVAL);
			p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", p.nameAndId()));
			try {
				ManaService.set(p, 320);
				List<BlockPos> row = scene.line(0, 2, 3, Direction.EAST, 9, Blocks.IRON_ORE);
				c.sent();
				CueLog.heard(p);
				p.gameMode.destroyBlock(row.getFirst());
				run(p, 20);
				helper.assertValueEqual(scene.count(row, Blocks.IRON_ORE), 5, Component.literal("the broken block and three pulled: five of nine left"));
				helper.assertTrue(scene.air(row.get(1)) && scene.air(row.get(2)) && scene.air(row.get(3)), "the first three after it");
				helper.assertTrue(scene.is(row.get(8), Blocks.IRON_ORE), "the last one stands, as the rest");
				helper.assertValueEqual(ManaService.centi(p), 320, Component.literal("nothing paid"));
				helper.assertTrue(DripService.isWeak(p, POWER), "weak");
				helper.assertTrue(TestUtil.Connected.only(c.sent(), ClientboundSystemChatPacket.class).stream().noneMatch(ClientboundSystemChatPacket::overlay),
					"no line on the action bar");
				helper.assertValueEqual(CueLog.heard(p), List.of(Cue.NOT_ENOUGH), Component.literal("the hourly cue"));
				// A vein of four: three extra blocks are pulled
				VeinHeart.forget(p);
				List<BlockPos> three = scene.line(0, 2, 5, Direction.EAST, 4, Blocks.IRON_ORE);
				p.gameMode.destroyBlock(three.getFirst());
				run(p, 20);
				helper.assertValueEqual(scene.count(three, Blocks.IRON_ORE), 0, Component.literal("a vein of four weak: the broken block and all three, the last one too"));
			} finally {
				done(scene, p);
				c.leave();
			}
		}, "great_serpent");
		helper.succeed();
	}

	/**
	 * A vein that goes weak in the middle: 4.00 pays four drops (3.75, 3.50, 3.25, 3.00) and refuses the fifth; four blocks are pulled
	 * by then, past the cap of three, so the vein stops there.
	 */
	@GameTest(skyAccess = true)
	public void aVeinThatGoesWeakInTheMiddleStops(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer p = miner(helper, GameType.SURVIVAL);
			try {
				ManaService.set(p, 400);
				List<BlockPos> row = scene.line(0, 2, 3, Direction.EAST, 9, Blocks.IRON_ORE);
				p.gameMode.destroyBlock(row.getFirst());
				run(p, 20);
				helper.assertValueEqual(scene.count(row, Blocks.IRON_ORE), 4, Component.literal("the broken block and four pulled, then the fifth refused: four left"));
				helper.assertValueEqual(ManaService.centi(p), 300, Component.literal("four drops to the line"));
				helper.assertTrue(scene.is(row.get(8), Blocks.IRON_ORE), "the furthest block was never reached");
				helper.assertTrue(DripService.isWeak(p, POWER), "and the pickaxe is weak now");
			} finally {
				done(scene, p);
			}
		}, "great_serpent");
		helper.succeed();
	}

	/**
	 * The way back: weak at 3.99, still weak (the Ether stays), at 4.00 (the line plus 10% of the reserve) it pays again, so the next vein
	 * pulls past three blocks.
	 */
	@GameTest(skyAccess = true)
	public void backToFullPullingAtTheLinePlusTheWakeMargin(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer p = miner(helper, GameType.SURVIVAL);
			MinecraftServer server = helper.getLevel().getServer();
			long[] shift = {0};
			ToLongFunction<MinecraftServer> real = VeinHeart.setClock(s -> s.getTickCount() + shift[0]);
			try {
				ManaService.set(p, 320);
				helper.assertValueEqual(ManaService.drip(p, POWER, "vein_block"), DripService.Result.WEAK, Component.literal("weak at 3.20"));
				ManaService.set(p, 399);
				List<BlockPos> first = scene.line(0, 2, 3, Direction.EAST, 9, Blocks.IRON_ORE);
				p.gameMode.destroyBlock(first.getFirst());
				run(p, 20);
				helper.assertValueEqual(scene.count(first, Blocks.IRON_ORE), 5, Component.literal("at 3.99 still three pulled"));
				helper.assertValueEqual(ManaService.centi(p), 399, Component.literal("and nothing paid"));
				shift[0] += 100;
				ManaService.set(p, 400);
				List<BlockPos> second = scene.line(0, 2, 5, Direction.EAST, 9, Blocks.IRON_ORE);
				p.gameMode.destroyBlock(second.getFirst());
				run(p, 20);
				helper.assertValueEqual(ManaService.centi(p), 300, Component.literal("at 4.00 it pays again: four drops"));
				helper.assertValueEqual(scene.count(second, Blocks.IRON_ORE), 4, Component.literal("four pulled, one more than weak"));
			} finally {
				VeinHeart.setClock(real);
				done(scene, p);
			}
		}, "great_serpent");
		helper.succeed();
	}

	/** A refused break returns its drop and does not connect the search to ore behind it. */
	@GameTest(skyAccess = true)
	public void aBlockRefusedByAClaimGivesItsDropBack(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer p = miner(helper, GameType.SURVIVAL);
			try {
				List<BlockPos> row = scene.line(0, 2, 3, Direction.EAST, 9, Blocks.IRON_ORE);
				scene.refuse(row.get(3));
				p.gameMode.destroyBlock(row.getFirst());
				run(p, 20);
				helper.assertTrue(scene.is(row.get(3), Blocks.IRON_ORE), "the refused ore stands");
				helper.assertTrue(scene.air(row.get(1)) && scene.air(row.get(2)), "the reachable blocks were pulled");
				helper.assertValueEqual(scene.count(row, Blocks.IRON_ORE), 6, Component.literal("the refused ore and everything behind it are left"));
				helper.assertValueEqual(ManaService.centi(p), 1000 - 2 * DROP, Component.literal("two drops kept: the refused block's came back"));
				helper.assertValueEqual(ManaStats.spentCenti(p.getUUID(), POWER), 2L * DROP, Component.literal("and the accounting forgot it"));
				helper.assertFalse(DripService.isWeak(p, POWER), "a refusal is no weakness");
				// Every pulled block refused: the whole vein is taken back, nothing is kept
				ManaService.fill(p);
				ManaStats.forget(p.getUUID());
				VeinHeart.forget(p);
				List<BlockPos> second = scene.line(0, 2, 5, Direction.EAST, 5, Blocks.IRON_ORE);
				for (BlockPos pos : second.subList(1, 5)) scene.refuse(pos);
				p.gameMode.destroyBlock(second.getFirst());
				run(p, 20);
				helper.assertValueEqual(scene.count(second, Blocks.IRON_ORE), 4, Component.literal("nothing was pulled"));
				helper.assertValueEqual(ManaService.centi(p), 1000, Component.literal("and nothing was paid"));
				helper.assertValueEqual(ManaStats.spentCenti(p.getUUID(), POWER), 0L, Component.literal("accounted as nothing"));
			} finally {
				done(scene, p);
			}
		}, "great_serpent");
		helper.succeed();
	}

	/** Creative and spectator pay nothing (the core's rule): the vein is pulled in full and the Ether stays. */
	@GameTest(skyAccess = true)
	public void creativePaysNothing(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer p = miner(helper, GameType.CREATIVE);
			try {
				ManaService.set(p, 320);
				List<BlockPos> row = scene.line(0, 2, 3, Direction.EAST, 9, Blocks.IRON_ORE);
				p.gameMode.destroyBlock(row.getFirst());
				run(p, 20);
				helper.assertValueEqual(scene.count(row, Blocks.IRON_ORE), 0, Component.literal("the whole vein"));
				helper.assertValueEqual(ManaService.centi(p), 320, Component.literal("free, even under the line"));
				helper.assertFalse(DripService.isWeak(p, POWER), "and never weak");
			} finally {
				done(scene, p);
			}
		}, "great_serpent");
		helper.succeed();
	}

	/**
	 * The pause (2.5 s): from a vein that pulls, an ore broken is just that block (no search, no price); one tick before the pause ends
	 * it still is, at its end the pickaxe pulls again. And a vein being pulled holds another off even with no pause (the pause set to 0).
	 */
	@GameTest(skyAccess = true)
	public void thePauseKeepsTheNextBreakSingle(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer p = miner(helper, GameType.SURVIVAL);
			long[] shift = {0};
			ToLongFunction<MinecraftServer> real = VeinHeart.setClock(s -> s.getTickCount() + shift[0]);
			try {
				List<BlockPos> first = scene.line(0, 2, 3, Direction.EAST, 5, Blocks.IRON_ORE);
				List<BlockPos> second = scene.line(0, 2, 5, Direction.EAST, 5, Blocks.IRON_ORE);
				List<BlockPos> third = scene.line(0, 2, 7, Direction.EAST, 5, Blocks.IRON_ORE);
				p.gameMode.destroyBlock(first.getFirst());
				run(p, 20);
				helper.assertValueEqual(scene.count(first, Blocks.IRON_ORE), 0, Component.literal("the first vein pulled"));
				helper.assertTrue(VeinHeart.paused(p, VeinHeart.Rules.of(Powers.def(POWER).orElseThrow())), "the pause runs");
				p.gameMode.destroyBlock(second.getFirst());
				helper.assertValueEqual(BlockBreaker.jobsOf(p).size(), 0, Component.literal("inside the pause: no job"));
				run(p, 20);
				helper.assertValueEqual(scene.count(second, Blocks.IRON_ORE), 4, Component.literal("just that block"));
				int paid = ManaService.centi(p);
				helper.assertValueEqual(paid, 1000 - 4 * DROP, Component.literal("no price for it"));
				shift[0] += 49;
				p.gameMode.destroyBlock(second.get(1));
				helper.assertValueEqual(BlockBreaker.jobsOf(p).size(), 0, Component.literal("49 ticks later it still is"));
				shift[0] += 1;
				p.gameMode.destroyBlock(third.getFirst());
				run(p, 20);
				helper.assertValueEqual(scene.count(third, Blocks.IRON_ORE), 0, Component.literal("50 ticks after the first vein: pulling again"));
				helper.assertValueEqual(ManaService.centi(p), 1000 - 8 * DROP, Component.literal("and paying"));
			} finally {
				VeinHeart.setClock(real);
				done(scene, p);
			}
		}, "great_serpent");
		helper.succeed();
	}

	@GameTest(skyAccess = true)
	public void aVeinBeingPulledHoldsAnotherOff(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer p = miner(helper, GameType.SURVIVAL);
			try {
				TestUtil.withTable(table -> TestUtil.withParams(table, "vein_heart", Map.of("pause_ticks", 0F)), () -> {
					List<BlockPos> first = scene.line(0, 2, 3, Direction.EAST, 5, Blocks.IRON_ORE);
					List<BlockPos> second = scene.line(0, 2, 5, Direction.EAST, 5, Blocks.IRON_ORE);
					List<BlockPos> third = scene.line(0, 2, 7, Direction.EAST, 5, Blocks.IRON_ORE);
					p.gameMode.destroyBlock(first.getFirst());
					helper.assertValueEqual(BlockBreaker.jobsOf(p).size(), 1, Component.literal("the first is being pulled"));
					p.gameMode.destroyBlock(second.getFirst());
					helper.assertValueEqual(BlockBreaker.jobsOf(p).size(), 1, Component.literal("the second starts no vein while the first is pulled"));
					run(p, 20);
					helper.assertValueEqual(scene.count(second, Blocks.IRON_ORE), 4, Component.literal("the second is only its block"));
					// With no pause and no vein in progress, the next one pulls at once
					p.gameMode.destroyBlock(third.getFirst());
					run(p, 20);
					helper.assertValueEqual(scene.count(third, Blocks.IRON_ORE), 0, Component.literal("the third pulls"));
				});
			} finally {
				done(scene, p);
			}
		}, "great_serpent");
		helper.succeed();
	}

	@GameTest(skyAccess = true)
	public void droppingTheMasterStageStopsTheCurrentVein(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer p = miner(helper, GameType.SURVIVAL);
			try {
				List<BlockPos> row = scene.line(0, 2, 3, Direction.EAST, 4, Blocks.IRON_ORE);
				p.gameMode.destroyBlock(row.getFirst());
				run(p, 4);
				helper.assertTrue(scene.air(row.get(1)), "the first neighbor was pulled");
				MasterRegistry.get(scene.level.getServer()).setStage(TestUtil.id("great_serpent"), 0);
				run(p, 10);
				helper.assertValueEqual(scene.count(row, Blocks.IRON_ORE), 2, "queued ore stays after the passive is lost");
				helper.assertValueEqual(ManaService.centi(p), 1000 - DROP, "the canceled pulls cost nothing");
				helper.assertTrue(BlockBreaker.jobsOf(p).isEmpty(), "the job ended");
			} finally {
				done(scene, p);
			}
		}, "great_serpent");
		helper.succeed();
	}

	@GameTest(skyAccess = true)
	public void lightingQueuedRedstoneDoesNotCutOffTheVein(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer p = miner(helper, GameType.SURVIVAL);
			try {
				List<BlockPos> row = scene.line(0, 2, 3, Direction.EAST, 3, Blocks.REDSTONE_ORE);
				p.gameMode.destroyBlock(row.getFirst());
				scene.setAbs(row.get(1), Blocks.REDSTONE_ORE.defaultBlockState().setValue(BlockStateProperties.LIT, true));
				run(p, 10);
				helper.assertValueEqual(scene.count(row, Blocks.REDSTONE_ORE), 0, "the lit ore and its neighbor were pulled");
				helper.assertValueEqual(ManaService.centi(p), 1000 - 2 * DROP, "the two actual pulls were paid");
			} finally {
				done(scene, p);
			}
		}, "great_serpent");
		helper.succeed();
	}

	/**
	 * What is not part of a vein: ancient debris is no ore of the tag (broken alone, and not pulled by a vein it touches); another ore
	 * touching the vein is not pulled; the stone and the deepslate form are one family, and a lit redstone ore is a redstone ore.
	 */
	@GameTest(skyAccess = true)
	public void onlyTheSameOreIsPulled(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer p = miner(helper, GameType.SURVIVAL);
			try {
				List<BlockPos> debris = scene.line(0, 2, 1, Direction.EAST, 5, Blocks.ANCIENT_DEBRIS);
				p.gameMode.destroyBlock(debris.getFirst());
				helper.assertValueEqual(BlockBreaker.jobsOf(p).size(), 0, Component.literal("ancient debris starts no vein"));
				run(p, 20);
				helper.assertValueEqual(scene.count(debris, Blocks.ANCIENT_DEBRIS), 4, Component.literal("one debris broken, four stand"));

				// An iron vein with gold and debris touching it, and a deepslate iron ore among the iron
				List<BlockPos> iron = scene.line(0, 2, 3, Direction.EAST, 5, Blocks.IRON_ORE);
				scene.setAbs(iron.get(2), Blocks.DEEPSLATE_IRON_ORE.defaultBlockState());
				BlockPos gold = scene.set(1, 2, 4, Blocks.GOLD_ORE);
				BlockPos nether = scene.set(2, 2, 4, Blocks.NETHER_GOLD_ORE);
				BlockPos touching = scene.set(3, 2, 4, Blocks.ANCIENT_DEBRIS);
				VeinHeart.forget(p);
				p.gameMode.destroyBlock(iron.getFirst());
				run(p, 20);
				helper.assertTrue(scene.air(iron.get(1)) && scene.air(iron.get(2)) && scene.air(iron.get(3)), "iron and the deepslate iron among it are pulled");
				helper.assertTrue(scene.air(iron.get(4)), "the last iron ore");
				helper.assertTrue(scene.is(gold, Blocks.GOLD_ORE) && scene.is(nether, Blocks.NETHER_GOLD_ORE) && scene.is(touching, Blocks.ANCIENT_DEBRIS),
					"gold, nether gold and debris touching the vein stand");
				helper.assertValueEqual(ManaService.centi(p), 1000 - 4 * DROP, Component.literal("four drops for the four pulled"));

				// A lit redstone ore is redstone: unlit and lit in one vein
				ManaService.fill(p);
				VeinHeart.forget(p);
				List<BlockPos> red = scene.line(0, 2, 6, Direction.EAST, 4, Blocks.REDSTONE_ORE);
				scene.setAbs(red.get(1), Blocks.REDSTONE_ORE.defaultBlockState().setValue(BlockStateProperties.LIT, true));
				p.gameMode.destroyBlock(red.getFirst());
				run(p, 20);
				helper.assertTrue(scene.air(red.get(1)) && scene.air(red.get(2)), "a lit redstone ore is pulled with the rest");
				helper.assertTrue(scene.air(red.get(3)), "the last redstone ore");
			} finally {
				done(scene, p);
			}
		}, "great_serpent");
		helper.succeed();
	}

	/**
	 * Placed blocks are not part of a vein: a placed ore (by any player) is neither pulled nor charged, the natural ores of the same vein
	 * are, and a placed ore broken by a player is just that block (and leaves the ring).
	 */
	@GameTest(skyAccess = true)
	public void aPlacedOreIsNeitherPulledNorCharged(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer borya = miner(helper, GameType.SURVIVAL);
			FakePlayer anya = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			scene.ringOwner(anya.getUUID());
			scene.ringOwner(borya.getUUID());
			try {
				// x = 0..3 natural, x = 4 placed by Аня, x = 5 natural behind it
				List<BlockPos> row = scene.line(0, 2, 3, Direction.EAST, 6, Blocks.IRON_ORE);
				PlacedBlocks.placed(anya, helper.getLevel(), row.get(4));
				borya.gameMode.destroyBlock(row.getFirst());
				run(borya, 20);
				helper.assertTrue(scene.air(row.get(1)) && scene.air(row.get(2)), "the natural ones are pulled");
				helper.assertTrue(scene.air(row.get(3)), "the last accessible natural ore is pulled");
				helper.assertTrue(scene.is(row.get(4), Blocks.IRON_ORE) && scene.is(row.get(5), Blocks.IRON_ORE), "the placed ore and the one behind it stand");
				helper.assertValueEqual(ManaService.centi(borya), 1000 - 3 * DROP, Component.literal("three drops: the placed ore was not charged"));

				// A placed ore broken by a player starts no vein, and it leaves the ring
				VeinHeart.forget(borya);
				List<BlockPos> second = scene.line(0, 2, 5, Direction.EAST, 4, Blocks.IRON_ORE);
				PlacedBlocks.placed(anya, helper.getLevel(), second.getFirst());
				borya.gameMode.destroyBlock(second.getFirst());
				helper.assertValueEqual(BlockBreaker.jobsOf(borya).size(), 0, Component.literal("a placed ore is just that block"));
				run(borya, 20);
				helper.assertValueEqual(scene.count(second, Blocks.IRON_ORE), 3, Component.literal("the natural ones next to it stand"));
				helper.assertFalse(PlacedBlocks.contains(helper.getLevel(), second.getFirst()), "and it left the ring");
			} finally {
				done(scene, borya, anya);
			}
		}, "great_serpent");
		helper.succeed();
	}

	/** Only the master pickaxe in the main hand: an ordinary pickaxe, or the master in the off hand, breaks one block. */
	@GameTest(skyAccess = true)
	public void onlyTheMasterPickaxeInTheMainHandPulls(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer p = miner(helper, GameType.SURVIVAL);
			try {
				ItemStack master = p.getMainHandItem();
				List<BlockPos> row = scene.line(0, 2, 3, Direction.EAST, 9, Blocks.IRON_ORE);
				p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.DIAMOND_PICKAXE));
				p.setItemSlot(EquipmentSlot.OFFHAND, master);
				p.gameMode.destroyBlock(row.getFirst());
				run(p, 20);
				helper.assertValueEqual(scene.count(row, Blocks.IRON_ORE), 8, Component.literal("a diamond pickaxe, the master in the off hand: one block"));
				p.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
				p.getInventory().setItem(20, master);
				p.gameMode.destroyBlock(row.get(1));
				run(p, 20);
				helper.assertValueEqual(scene.count(row, Blocks.IRON_ORE), 7, Component.literal("the master in the bag: one block"));
				helper.assertValueEqual(ManaService.centi(p), 1000, Component.literal("nothing paid"));
				// And the master pickaxe in the hand again pulls
				p.setItemSlot(EquipmentSlot.MAINHAND, master);
				p.gameMode.destroyBlock(row.get(2));
				run(p, 20);
				helper.assertValueEqual(scene.count(row, Blocks.IRON_ORE), 0, Component.literal("the master in the main hand pulls the rest"));
			} finally {
				done(scene, p);
			}
		}, "great_serpent");
		helper.succeed();
	}

	// The chime notes heard round a row of blocks, in the order they came, each as a pitch. A sound packet tells its place in floats,
	// which are only good to a couple of blocks at these coordinates: the row is told by a box round it, wide enough for the error and
	// narrower than the 15 blocks to the next test's area
	private static List<Float> notes(List<Object> sent, List<BlockPos> row) {
		BlockPos first = row.getFirst();
		BlockPos last = row.getLast();
		List<Float> pitches = new ArrayList<>();
		for (ClientboundSoundPacket packet : TestUtil.Connected.only(sent, ClientboundSoundPacket.class)) {
			boolean chime = packet.getSound().value().location().toString().equals("minecraft:block.note_block.chime");
			if (chime && packet.getX() > Math.min(first.getX(), last.getX()) - 3.0 && packet.getX() < Math.max(first.getX(), last.getX()) + 4.0
					&& Math.abs(packet.getY() - (first.getY() + 0.5)) < 0.2 && Math.abs(packet.getZ() - (first.getZ() + 0.5)) < 3.0) {
				pitches.add(packet.getPitch());
			}
		}
		return pitches;
	}

	/**
	 * A note for each pulled block, a semitone higher than the last (a ratio of 2^(1/12)), and the first one higher for diamond than for
	 * coal; a paid drop is a quiet chime (volume 0.5) near the player: heard by the players within 8 blocks and not by one 12 blocks
	 * away, who still hears the notes (volume 1, 16 blocks).
	 */
	@GameTest(skyAccess = true)
	public void everyPulledBlockSingsASemitoneHigher(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			TestUtil.Connected c = TestUtil.connect(helper);
			TestUtil.Connected far = TestUtil.connect(helper);
			ServerPlayer p = c.player();
			p.setGameMode(GameType.SURVIVAL);
			p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", p.nameAndId()));
			ManaService.fill(p);
			try {
				List<BlockPos> coal = scene.line(0, 2, 3, Direction.EAST, 9, Blocks.COAL_ORE);
				far.player().snapTo(p.getX() + 12.0, p.getY(), p.getZ());
				c.sent();
				far.sent();
				p.gameMode.destroyBlock(coal.getFirst());
				run(p, 20);
				List<Object> sent = c.sent();
				List<Float> coalNotes = notes(sent, coal);
				helper.assertValueEqual(coalNotes.size(), 8, Component.literal("a note for each of the eight pulled blocks; sounds sent: "
					+ TestUtil.Connected.only(sent, ClientboundSoundPacket.class).stream().map(packet -> packet.getSound().value().location() + "@" + packet.getX() + "," + packet.getY()
						+ "," + packet.getZ() + " p" + packet.getPitch()).toList() + "; blocks " + coal));
				for (int i = 1; i < coalNotes.size(); i++) {
					helper.assertTrue(Math.abs(coalNotes.get(i) / coalNotes.get(i - 1) - Math.pow(2.0, 1.0 / 12.0)) < 0.002,
						"a semitone between note " + (i - 1) + " and " + i + ": " + coalNotes);
				}
				List<ClientboundSoundPacket> drops = TestUtil.Connected.only(sent, ClientboundSoundPacket.class).stream()
					.filter(packet -> packet.getSound().value().location().toString().equals("minecraft:block.copper_bulb.turn_on")
						&& Math.abs(packet.getX() - p.getX()) < 3.0 && Math.abs(packet.getZ() - p.getZ()) < 3.0 && Math.abs(packet.getY() - p.getY()) < 0.2).toList();
				helper.assertValueEqual(drops.size(), 8, Component.literal("a quiet chime for each paid drop"));
				helper.assertTrue(drops.stream().allMatch(packet -> packet.getVolume() == 0.5F), "at volume 0.5");
				// Twelve blocks away: the notes arrive (16 blocks), the quiet chime does not (8)
				List<Object> farSent = far.sent();
				helper.assertValueEqual(notes(farSent, coal).size(), 8, Component.literal("the player 12 blocks away hears the eight notes"));
				long farChimes = TestUtil.Connected.only(farSent, ClientboundSoundPacket.class).stream()
					.filter(packet -> packet.getSound().value().location().toString().equals("minecraft:block.copper_bulb.turn_on")
						&& Math.abs(packet.getX() - p.getX()) < 3.0 && Math.abs(packet.getZ() - p.getZ()) < 3.0 && Math.abs(packet.getY() - p.getY()) < 0.2).count();
				helper.assertValueEqual(farChimes, 0L, Component.literal("and none of the quiet chimes of the drops"));
				helper.assertTrue(coalNotes.stream().allMatch(note -> note > 0.0F), "notes have a pitch");

				// Diamond starts higher than coal
				VeinHeart.forget(p);
				ManaService.fill(p);
				List<BlockPos> diamond = scene.line(0, 2, 5, Direction.EAST, 5, Blocks.DIAMOND_ORE);
				c.sent();
				p.gameMode.destroyBlock(diamond.getFirst());
				run(p, 20);
				List<Float> diamondNotes = notes(c.sent(), diamond);
				helper.assertValueEqual(diamondNotes.size(), 4, Component.literal("four pulled diamonds, four notes"));
				helper.assertTrue(diamondNotes.getFirst() > coalNotes.getFirst(), "diamond sings higher than coal: " + diamondNotes + " against " + coalNotes);
			} finally {
				done(scene, p);
				c.leave();
				far.leave();
			}
		}, "great_serpent");
		helper.succeed();
	}

	/** The ores the pickaxe pulls are the whole tag: a vein of every one of them is pulled (a single block of each is not a vein). */
	@GameTest(skyAccess = true)
	public void everyOreOfTheTagMakesAVein(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer p = miner(helper, GameType.CREATIVE);
			try {
				List<Block> ores = List.of(Blocks.COAL_ORE, Blocks.DEEPSLATE_COAL_ORE, Blocks.IRON_ORE, Blocks.DEEPSLATE_IRON_ORE, Blocks.COPPER_ORE,
					Blocks.DEEPSLATE_COPPER_ORE, Blocks.GOLD_ORE, Blocks.DEEPSLATE_GOLD_ORE, Blocks.NETHER_GOLD_ORE, Blocks.REDSTONE_ORE, Blocks.DEEPSLATE_REDSTONE_ORE,
					Blocks.LAPIS_ORE, Blocks.DEEPSLATE_LAPIS_ORE, Blocks.DIAMOND_ORE, Blocks.DEEPSLATE_DIAMOND_ORE, Blocks.EMERALD_ORE, Blocks.DEEPSLATE_EMERALD_ORE,
					Blocks.NETHER_QUARTZ_ORE);
				for (Block ore : ores) {
					VeinHeart.forget(p);
					List<BlockPos> trio = scene.line(0, 2, 3, Direction.EAST, 4, ore);
					p.gameMode.destroyBlock(trio.getFirst());
					run(p, 20);
					int left = scene.count(trio, ore);
					helper.assertValueEqual(left, 0, Component.literal(ore.getDescriptionId() + ": a vein of four"));
					for (BlockPos pos : trio) scene.setAbs(pos, Blocks.AIR.defaultBlockState());
				}
			} finally {
				done(scene, p);
			}
		}, "great_serpent");
		helper.succeed();
	}
}
