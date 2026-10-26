package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.ToLongFunction;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.block.BlockBreaker;
import dev.veldar.block.PlacedBlocks;
import dev.veldar.mana.DripService;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.ManaStats;
import dev.veldar.power.Powers;
import dev.veldar.serpent.VeinHeart;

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

	/**
	 * A vein of nine takes eight and leaves the last as the heart: the broken block and seven pulled, one every two passes (the
	 * first two after the break), seven drops of 0.25 (17.5% of the reserve), the drops of normal mining, a thread of dust to the heart.
	 */
	@GameTest(skyAccess = true)
	public void aVeinOfNineTakesEightAndLeavesTheHeart(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer p = miner(helper, GameType.SURVIVAL);
			try {
				List<BlockPos> row = scene.line(0, 2, 3, Direction.EAST, 9, Blocks.IRON_ORE);
				int threads = VeinHeart.threads();
				helper.assertTrue(p.gameMode.destroyBlock(row.getFirst()), "the pickaxe breaks the first");
				helper.assertValueEqual(BlockBreaker.jobsOf(p).size(), 1, Component.literal("a vein is being pulled"));
				List<Integer> left = new ArrayList<>();
				for (int pass = 0; pass < 16; pass++) {
					run(p, 1);
					left.add(scene.count(row, Blocks.IRON_ORE));
				}
				helper.assertValueEqual(left, List.of(8, 8, 7, 7, 6, 6, 5, 5, 4, 4, 3, 3, 2, 2, 1, 1), Component.literal("ore left after each pass: one block every 2 passes"));
				helper.assertTrue(scene.is(row.get(8), Blocks.IRON_ORE), "the heart stands");
				helper.assertTrue(scene.air(row.getFirst()) && scene.count(row.subList(1, 8), Blocks.IRON_ORE) == 0, "the rest is gone");
				helper.assertValueEqual(ManaService.centi(p), 1000 - 7 * DROP, Component.literal("seven drops, 17.5% of the reserve"));
				helper.assertValueEqual(ManaStats.spentCenti(p.getUUID(), POWER), 7L * DROP, Component.literal("and the accounting has them"));
				run(p, 2);
				helper.assertValueEqual(BlockBreaker.jobsOf(p).size(), 0, Component.literal("the job is over: it asks once more, finds nothing and ends"));
				helper.assertValueEqual(VeinHeart.threads(), threads + 1, Component.literal("a thread of dust runs to the heart"));
				helper.assertTrue(scene.items(row.get(4), 10.0) >= 8, "the drops of normal mining (at least one raw iron a block): " + scene.items(row.get(4), 10.0));
			} finally {
				done(scene, p);
			}
		}, "great_serpent");
		helper.succeed();
	}

	/**
	 * A long vein is stopped at eight: of twelve ores in a row the broken block and seven pulled go, the ninth found is the heart and
	 * the rest stand, seven drops; of twelve diamonds (no heart) the same eight go and four stand.
	 */
	@GameTest(skyAccess = true)
	public void aLongVeinStopsAtEight(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer p = miner(helper, GameType.SURVIVAL);
			try {
				List<BlockPos> iron = scene.line(0, 2, 3, Direction.EAST, 12, Blocks.IRON_ORE);
				p.gameMode.destroyBlock(iron.getFirst());
				run(p, 20);
				helper.assertTrue(iron.subList(0, 8).stream().allMatch(scene::air), "the first eight are gone");
				helper.assertTrue(iron.subList(8, 12).stream().allMatch(pos -> scene.is(pos, Blocks.IRON_ORE)), "the ninth (the heart) and the rest stand");
				helper.assertValueEqual(ManaService.centi(p), 1000 - 7 * DROP, Component.literal("seven drops"));
				VeinHeart.forget(p);
				ManaService.fill(p);
				List<BlockPos> diamond = scene.line(0, 2, 5, Direction.EAST, 12, Blocks.DIAMOND_ORE);
				p.gameMode.destroyBlock(diamond.getFirst());
				run(p, 20);
				helper.assertTrue(diamond.subList(0, 8).stream().allMatch(scene::air), "eight diamonds are gone");
				helper.assertTrue(diamond.subList(8, 12).stream().allMatch(pos -> scene.is(pos, Blocks.DIAMOND_ORE)), "and four stand");
				helper.assertValueEqual(ManaService.centi(p), 1000 - 7 * DROP, Component.literal("seven drops"));
			} finally {
				done(scene, p);
			}
		}, "great_serpent");
		helper.succeed();
	}

	/** A vein of five takes four (the broken block and three pulled) and leaves one: three drops. */
	@GameTest(skyAccess = true)
	public void aVeinOfFiveTakesFourAndLeavesOne(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer p = miner(helper, GameType.SURVIVAL);
			try {
				List<BlockPos> row = scene.line(0, 2, 3, Direction.EAST, 5, Blocks.COAL_ORE);
				p.gameMode.destroyBlock(row.getFirst());
				run(p, 20);
				helper.assertValueEqual(scene.count(row, Blocks.COAL_ORE), 1, Component.literal("one left"));
				helper.assertTrue(scene.is(row.get(4), Blocks.COAL_ORE), "the heart");
				helper.assertValueEqual(ManaService.centi(p), 1000 - 3 * DROP, Component.literal("three drops"));
				// A vein of two is the broken block and its heart: nothing to pull, nothing to pay
				List<BlockPos> pair = scene.line(0, 2, 5, Direction.EAST, 2, Blocks.COAL_ORE);
				VeinHeart.forget(p);
				int threads = VeinHeart.threads();
				p.gameMode.destroyBlock(pair.getFirst());
				run(p, 20);
				helper.assertTrue(scene.is(pair.get(1), Blocks.COAL_ORE), "the neighbour is the heart");
				helper.assertValueEqual(ManaService.centi(p), 1000 - 3 * DROP, Component.literal("nothing paid"));
				helper.assertValueEqual(VeinHeart.threads(), threads + 1, Component.literal("and its thread is drawn"));
				// A single ore: just that block
				BlockPos alone = scene.set(0, 2, 7, Blocks.COAL_ORE);
				VeinHeart.forget(p);
				p.gameMode.destroyBlock(alone);
				helper.assertValueEqual(BlockBreaker.jobsOf(p).size(), 0, Component.literal("no job for a lone ore"));
			} finally {
				done(scene, p);
			}
		}, "great_serpent");
		helper.succeed();
	}

	/** Diamond and emerald have no heart: a vein of nine takes eight (the broken block and seven), a vein of five takes all five. */
	@GameTest(skyAccess = true)
	public void diamondAndEmeraldHaveNoHeart(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer p = miner(helper, GameType.SURVIVAL);
			try {
				List<BlockPos> nine = scene.line(0, 2, 3, Direction.EAST, 9, Blocks.DIAMOND_ORE);
				int threads = VeinHeart.threads();
				p.gameMode.destroyBlock(nine.getFirst());
				run(p, 20);
				helper.assertValueEqual(scene.count(nine, Blocks.DIAMOND_ORE), 1, Component.literal("eight taken of nine"));
				helper.assertTrue(scene.is(nine.get(8), Blocks.DIAMOND_ORE), "the ninth is out of reach, not a heart");
				helper.assertValueEqual(ManaService.centi(p), 1000 - 7 * DROP, Component.literal("seven drops"));
				helper.assertValueEqual(VeinHeart.threads(), threads, Component.literal("no thread"));
				List<BlockPos> five = scene.line(0, 2, 5, Direction.EAST, 5, Blocks.DEEPSLATE_EMERALD_ORE);
				ManaService.fill(p);
				VeinHeart.forget(p);
				p.gameMode.destroyBlock(five.getFirst());
				run(p, 20);
				helper.assertValueEqual(scene.count(five, Blocks.DEEPSLATE_EMERALD_ORE), 0, Component.literal("all five taken"));
				helper.assertValueEqual(ManaService.centi(p), 1000 - 4 * DROP, Component.literal("four drops"));
				helper.assertValueEqual(VeinHeart.threads(), threads, Component.literal("still no thread"));
			} finally {
				done(scene, p);
			}
		}, "great_serpent");
		helper.succeed();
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
				helper.assertValueEqual(scene.count(row, Blocks.IRON_ORE), 1, Component.literal("a vein of eight: the broken, six pulled, and the heart"));
			} finally {
				done(scene, p);
			}
		}, "great_serpent");
		helper.succeed();
	}

	/**
	 * Under the line the vein is three blocks at most and has no heart: the Ether at 3.20 cannot pay 0.25 and stay at 3.00, so the first
	 * drop is refused; three blocks are pulled for nothing, the Ether stays, no thread; the weak flag stands; the player reads the hourly
	 * «Сердце жилы: ниже черты, вполсилы» once.
	 */
	@GameTest(skyAccess = true)
	public void belowTheLinePullsThreeAndNoHeart(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			TestUtil.Connected c = TestUtil.connect(helper);
			ServerPlayer p = c.player();
			p.setGameMode(GameType.SURVIVAL);
			p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", p.nameAndId()));
			try {
				ManaService.set(p, 320);
				List<BlockPos> row = scene.line(0, 2, 3, Direction.EAST, 9, Blocks.IRON_ORE);
				int threads = VeinHeart.threads();
				c.sent();
				p.gameMode.destroyBlock(row.getFirst());
				run(p, 20);
				helper.assertValueEqual(scene.count(row, Blocks.IRON_ORE), 5, Component.literal("the broken block and three pulled: five of nine left"));
				helper.assertTrue(scene.air(row.get(1)) && scene.air(row.get(2)) && scene.air(row.get(3)), "the first three after it");
				helper.assertTrue(scene.is(row.get(8), Blocks.IRON_ORE), "the last one stands, as the rest");
				helper.assertValueEqual(ManaService.centi(p), 320, Component.literal("nothing paid"));
				helper.assertTrue(DripService.isWeak(p, POWER), "weak");
				helper.assertValueEqual(VeinHeart.threads(), threads, Component.literal("no thread"));
				List<String> lines = new ArrayList<>();
				for (ClientboundSystemChatPacket packet : TestUtil.Connected.only(c.sent(), ClientboundSystemChatPacket.class)) {
					if (packet.overlay()) lines.add(packet.content().getString());
				}
				helper.assertTrue(lines.contains("[Наследие] Сердце жилы: ниже черты, вполсилы"), "the hourly line: " + lines);
				// A vein of three: all three are pulled, the heart with them (there is no heart under the line)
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
	 * by then, past the cap of three, so the vein stops there, the heart never pulled.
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
				helper.assertTrue(scene.is(row.get(8), Blocks.IRON_ORE), "the heart was never pulled");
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

	/**
	 * A block that destroyBlock refuses after its drop was taken (a claim mod's BEFORE listener says no for one position) gives the drop
	 * back: of a vein of nine with the fourth block refused, seven drops are asked and one comes back, so six are kept (the Ether and
	 * the accounting agree), the refused ore stands with the heart, and the pickaxe is not made weak by it.
	 */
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
				helper.assertTrue(scene.air(row.get(1)) && scene.air(row.get(2)) && scene.count(row.subList(4, 8), Blocks.IRON_ORE) == 0, "the others but the heart were pulled");
				helper.assertValueEqual(scene.count(row, Blocks.IRON_ORE), 2, Component.literal("the refused ore and the heart are left"));
				helper.assertValueEqual(ManaService.centi(p), 1000 - 6 * DROP, Component.literal("six drops kept: the refused block's came back"));
				helper.assertValueEqual(ManaStats.spentCenti(p.getUUID(), POWER), 6L * DROP, Component.literal("and the accounting forgot it"));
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
				helper.assertValueEqual(scene.count(row, Blocks.IRON_ORE), 1, Component.literal("the whole vein but the heart"));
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
				helper.assertValueEqual(scene.count(first, Blocks.IRON_ORE), 1, Component.literal("the first vein pulled"));
				helper.assertTrue(VeinHeart.paused(p, VeinHeart.Rules.of(Powers.def(POWER).orElseThrow())), "the pause runs");
				p.gameMode.destroyBlock(second.getFirst());
				helper.assertValueEqual(BlockBreaker.jobsOf(p).size(), 0, Component.literal("inside the pause: no job"));
				run(p, 20);
				helper.assertValueEqual(scene.count(second, Blocks.IRON_ORE), 4, Component.literal("just that block"));
				int paid = ManaService.centi(p);
				helper.assertValueEqual(paid, 1000 - 3 * DROP, Component.literal("no price for it"));
				shift[0] += 49;
				p.gameMode.destroyBlock(second.get(1));
				helper.assertValueEqual(BlockBreaker.jobsOf(p).size(), 0, Component.literal("49 ticks later it still is"));
				shift[0] += 1;
				p.gameMode.destroyBlock(third.getFirst());
				run(p, 20);
				helper.assertValueEqual(scene.count(third, Blocks.IRON_ORE), 1, Component.literal("50 ticks after the first vein: pulling again"));
				helper.assertValueEqual(ManaService.centi(p), 1000 - 6 * DROP, Component.literal("and paying"));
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
					helper.assertValueEqual(scene.count(third, Blocks.IRON_ORE), 1, Component.literal("the third pulls"));
				});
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
				helper.assertTrue(scene.is(iron.get(4), Blocks.IRON_ORE), "the heart");
				helper.assertTrue(scene.is(gold, Blocks.GOLD_ORE) && scene.is(nether, Blocks.NETHER_GOLD_ORE) && scene.is(touching, Blocks.ANCIENT_DEBRIS),
					"gold, nether gold and debris touching the vein stand");
				helper.assertValueEqual(ManaService.centi(p), 1000 - 3 * DROP, Component.literal("three drops for the three pulled"));

				// A lit redstone ore is redstone: unlit and lit in one vein
				ManaService.fill(p);
				VeinHeart.forget(p);
				List<BlockPos> red = scene.line(0, 2, 6, Direction.EAST, 4, Blocks.REDSTONE_ORE);
				scene.setAbs(red.get(1), Blocks.REDSTONE_ORE.defaultBlockState().setValue(BlockStateProperties.LIT, true));
				p.gameMode.destroyBlock(red.getFirst());
				run(p, 20);
				helper.assertTrue(scene.air(red.get(1)) && scene.air(red.get(2)), "a lit redstone ore is pulled with the rest");
				helper.assertTrue(scene.is(red.get(3), Blocks.REDSTONE_ORE), "the heart");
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
				helper.assertTrue(scene.is(row.get(3), Blocks.IRON_ORE), "the last natural one is the heart");
				helper.assertTrue(scene.is(row.get(4), Blocks.IRON_ORE) && scene.is(row.get(5), Blocks.IRON_ORE), "the placed ore and the one behind it stand");
				helper.assertValueEqual(ManaService.centi(borya), 1000 - 2 * DROP, Component.literal("two drops: the placed ore was not charged"));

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
				helper.assertValueEqual(scene.count(row, Blocks.IRON_ORE), 1, Component.literal("the master in the main hand: the rest but the heart"));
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
				helper.assertValueEqual(coalNotes.size(), 7, Component.literal("a note for each of the seven pulled blocks; sounds sent: "
					+ TestUtil.Connected.only(sent, ClientboundSoundPacket.class).stream().map(packet -> packet.getSound().value().location() + "@" + packet.getX() + "," + packet.getY()
						+ "," + packet.getZ() + " p" + packet.getPitch()).toList() + "; blocks " + coal));
				for (int i = 1; i < coalNotes.size(); i++) {
					helper.assertTrue(Math.abs(coalNotes.get(i) / coalNotes.get(i - 1) - Math.pow(2.0, 1.0 / 12.0)) < 0.002,
						"a semitone between note " + (i - 1) + " and " + i + ": " + coalNotes);
				}
				List<ClientboundSoundPacket> drops = TestUtil.Connected.only(sent, ClientboundSoundPacket.class).stream()
					.filter(packet -> packet.getSound().value().location().toString().equals("minecraft:block.copper_bulb.turn_on")
						&& Math.abs(packet.getX() - p.getX()) < 3.0 && Math.abs(packet.getZ() - p.getZ()) < 3.0 && Math.abs(packet.getY() - p.getY()) < 0.2).toList();
				helper.assertValueEqual(drops.size(), 7, Component.literal("a quiet chime for each paid drop"));
				helper.assertTrue(drops.stream().allMatch(packet -> packet.getVolume() == 0.5F), "at volume 0.5");
				// Twelve blocks away: the notes arrive (16 blocks), the quiet chime does not (8)
				List<Object> farSent = far.sent();
				helper.assertValueEqual(notes(farSent, coal).size(), 7, Component.literal("the player 12 blocks away hears the seven notes"));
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
					boolean heartless = ore == Blocks.DIAMOND_ORE || ore == Blocks.DEEPSLATE_DIAMOND_ORE || ore == Blocks.EMERALD_ORE || ore == Blocks.DEEPSLATE_EMERALD_ORE;
					helper.assertValueEqual(left, heartless ? 0 : 1, Component.literal(ore.getDescriptionId() + ": a vein of four"));
					for (BlockPos pos : trio) scene.setAbs(pos, Blocks.AIR.defaultBlockState());
				}
			} finally {
				done(scene, p);
			}
		}, "great_serpent");
		helper.succeed();
	}
}
