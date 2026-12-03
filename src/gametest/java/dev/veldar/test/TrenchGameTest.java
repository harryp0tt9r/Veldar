package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.IntBinaryOperator;

import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.animal.wolf.Wolf;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.artifact.Grant;
import dev.veldar.block.BlockBreaker;
import dev.veldar.block.Columns;
import dev.veldar.combat.CombatClock;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.data.HearthData;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.mana.ManaService;
import dev.veldar.power.DispatchReport;
import dev.veldar.power.KeyPressHandler;
import dev.veldar.power.PowerKey;
import dev.veldar.power.Powers;
import dev.veldar.text.Cues.Cue;
import dev.veldar.rumble.Trench;

/**
 * Ров (0.2.10): the trench the master shovel cuts in one press of X. The scene is a field of ground: stone at the bottom, dirt over
 * it, a top at each place; the player stands at its west end looking at the first column; the press goes through the real
 * dispatcher and the node's job runs by hand (BlockBreaker.runPasses), with the master registry valid for the whole step. The
 * trench runs east from x = 3: line A at z = 3 (the aimed column), line B at z = 4 (its right neighbour), and the top ground block
 * and the one under it. Reserve 10: the price is 3, the lock 160 ticks.
 */
public class TrenchGameTest {
	private static final Identifier TRENCH = TestUtil.id("trench");

	/** A field of ground x 0..12, z 0..6 (or more), stone at the bottom, dirt up to the top at each place. */
	static final class Field {
		final BlockScene scene;
		final int maxX;
		final int maxZ;
		final IntBinaryOperator top;

		Field(BlockScene scene, int maxX, int maxZ, IntBinaryOperator top) {
			this.scene = scene;
			this.maxX = maxX;
			this.maxZ = maxZ;
			this.top = top;
			// The test area is walled with barriers one block outside its 8 by 8 box (x = 8, z = 8): the trench runs through them
			for (int y = -1; y <= 9; y++) {
				for (int i = -1; i <= 9; i++) {
					for (int[] wall : new int[][] {{8, i}, {i, 8}}) {
						BlockPos at = scene.abs(wall[0], y, wall[1]);
						if (scene.is(at, Blocks.BARRIER)) scene.setAbs(at, Blocks.AIR.defaultBlockState());
					}
				}
			}
			for (int x = 0; x <= maxX; x++) {
				for (int z = 0; z <= maxZ; z++) {
					scene.set(x, 0, z, Blocks.STONE);
					for (int y = 1; y <= top.applyAsInt(x, z); y++) scene.set(x, y, z, Blocks.DIRT);
				}
			}
		}

		static Field flat(BlockScene scene) {
			return new Field(scene, 12, 6, (x, z) -> 2);
		}

		// The state a position of the field had when it was built
		BlockState built(int x, int y, int z) {
			if (x < 0 || x > maxX || z < 0 || z > maxZ || y < 0 || y > top.applyAsInt(x, z)) return Blocks.AIR.defaultBlockState();
			return y == 0 ? Blocks.STONE.defaultBlockState() : Blocks.DIRT.defaultBlockState();
		}
	}

	/** A connected player in survival with the master shovel, standing on the field at x = 1.5, looking at the top of the column (3, 3). */
	static final class Digger {
		final TestUtil.Connected connected;
		final ServerPlayer player;

		Digger(GameTestHelper helper, GameType mode) {
			connected = TestUtil.connect(helper);
			player = connected.player();
			player.setGameMode(mode);
			player.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "earth_rumble", player.nameAndId()));
			ManaService.fill(player);
		}

		void stand(BlockScene scene, int x, int y, int z, int aimX, int aimY, int aimZ) {
			BlockPos feet = scene.abs(x, y, z);
			player.snapTo(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5);
			BlockPos aim = scene.abs(aimX, aimY, aimZ);
			player.lookAt(EntityAnchorArgument.Anchor.EYES, new Vec3(aim.getX() + 0.5, aim.getY() + 1.0, aim.getZ() + 0.5));
		}

		void close() {
			for (BlockBreaker.Job job : BlockBreaker.jobsOf(player)) job.cancel();
			CombatClock.clear(player);
			ManaTestUtil.done(player);
			connected.leave();
		}

		// The cues the player has heard since the last call (and no line on the action bar: the packets are read for that)
		List<Cue> cues() {
			for (ClientboundSystemChatPacket packet : TestUtil.Connected.only(connected.sent(), ClientboundSystemChatPacket.class)) {
				if (packet.overlay()) throw new AssertionError("a line on the action bar: " + packet.content().getString());
			}
			return CueLog.heard(player);
		}

		DispatchReport press(GameTestHelper helper) {
			DispatchReport report = KeyPressHandler.handle(player, PowerKey.X);
			if (report == null) helper.fail("press of X was not dispatched");
			return report;
		}

		void run(int passes) {
			BlockBreaker.runPasses(List.of(player), passes);
		}
	}

	// Turns the player's body and head (the look is the head's)
	private static void look(ServerPlayer player, float yaw) {
		player.setYRot(yaw);
		player.setYHeadRot(yaw);
	}

	private static boolean cutAt(int x, int y, int z, int lastColumn) {
		return x >= 3 && x <= 3 + lastColumn && z >= 3 && z <= 4 && y >= 1 && y <= 2;
	}

	/** Every block of the field is as built, but the cut: columns 0..lastColumn of the trench, two wide, two deep, are air. */
	private static String fieldAfter(Field f, int lastColumn) {
		for (int x = 0; x <= f.maxX; x++) {
			for (int z = 0; z <= f.maxZ; z++) {
				for (int y = 0; y <= 3; y++) {
					BlockState want = cutAt(x, y, z, lastColumn) ? Blocks.AIR.defaultBlockState() : f.built(x, y, z);
					BlockState have = f.scene.at(f.scene.abs(x, y, z));
					if (have != want) return "(" + x + ", " + y + ", " + z + ") is " + have + ", wanted " + want;
				}
			}
		}
		return "";
	}

	/**
	 * A press on flat ground cuts 8 columns, 2 wide and 2 deep: the 32 blocks of x = 3..10, z = 3..4, the top ground block and the
	 * one under it, and nothing else (the stone under, the columns before and after, the rows beside); each block drops as an item;
	 * the price 3 and the lock of 160 ticks are taken, and a whole trench says nothing.
	 */
	@GameTest(skyAccess = true)
	public void aFlatTrenchIsEightByTwoByTwo(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			Digger d = new Digger(helper, GameType.SURVIVAL);
			try {
				Field f = Field.flat(scene);
				d.stand(scene, 1, 3, 3, 3, 2, 3);
				d.cues();
				DispatchReport report = d.press(helper);
				helper.assertValueEqual(report.fired(), List.of(TRENCH), Component.literal("X fired the Ров"));
				helper.assertValueEqual(ManaService.centi(d.player), 1000 - 300, Component.literal("the price of 3"));
				helper.assertValueEqual(CooldownService.remainingTicks(d.player, TRENCH), 160, Component.literal("the lock of 8 seconds"));
				helper.assertValueEqual(scene.count(List.of(scene.abs(3, 2, 3)), Blocks.DIRT), 1, Component.literal("nothing is cut at the press: the job does it, a column a tick"));
				d.run(1);
				helper.assertTrue(scene.air(scene.abs(3, 2, 3)) && scene.air(scene.abs(3, 1, 4)) && scene.is(scene.abs(4, 2, 3), Blocks.DIRT), "one column in the first pass");
				d.run(1);
				helper.assertTrue(scene.air(scene.abs(4, 2, 3)) && scene.is(scene.abs(5, 2, 3), Blocks.DIRT), "and one more in the second");
				d.run(10);
				helper.assertValueEqual(fieldAfter(f, 7), "", Component.literal("the 32 blocks and no other"));
				// The digger stands two blocks before the trench, and a drop of the first column can drift to him and be picked up (the flaky 28 of 32,
				// one column of 2 by 2): the dirt on the ground and the dirt in his pockets together are the 32
				helper.assertValueEqual(scene.items(scene.abs(7, 2, 3), 5.0) + d.player.getInventory().countItem(Items.DIRT), 32,
					Component.literal("a dirt for each, on the ground or picked up by the digger"));
				helper.assertValueEqual(d.cues(), List.of(), Component.literal("a whole trench says nothing"));
				helper.assertValueEqual(BlockBreaker.jobsOf(d.player).size(), 0, Component.literal("the job is over"));
				helper.assertValueEqual(ManaService.centi(d.player), 700, Component.literal("the price was taken once"));
			} finally {
				d.close();
				scene.close();
			}
		}, "earth_rumble");
		helper.succeed();
	}

	/** The cut ends at the first column it cannot take: stone in the sixth column stops it after five, the line says so, the price and the lock stand. */
	@GameTest(skyAccess = true)
	public void stoneInTheSixthColumnStopsItAfterFive(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			Digger d = new Digger(helper, GameType.SURVIVAL);
			try {
				Field f = Field.flat(scene);
				scene.set(8, 2, 3, Blocks.STONE);
				d.stand(scene, 1, 3, 3, 3, 2, 3);
				d.cues();
				d.press(helper);
				d.run(12);
				for (int x = 3; x <= 7; x++) {
					helper.assertTrue(scene.air(scene.abs(x, 2, 3)) && scene.air(scene.abs(x, 1, 4)), "column " + (x - 2) + " is cut");
				}
				helper.assertTrue(scene.is(scene.abs(8, 2, 3), Blocks.STONE) && scene.is(scene.abs(8, 2, 4), Blocks.DIRT) && scene.is(scene.abs(9, 2, 3), Blocks.DIRT),
					"the sixth column is whole: the stone and the dirt beside it");
				helper.assertValueEqual(d.cues(), List.of(Cue.INTERRUPT), Component.literal("the interrupt sounds: it stopped short"));
				helper.assertValueEqual(ManaService.centi(d.player), 700, Component.literal("a partial trench costs the price"));
				helper.assertValueEqual(CooldownService.remainingTicks(d.player, TRENCH), 160, Component.literal("and the lock"));
			} finally {
				d.close();
				scene.close();
			}
		}, "earth_rumble");
		helper.succeed();
	}

	/**
	 * The refusals spend nothing and start no lock: no ground in the aim (the sky, a fluid, out of range of 6, stone, a block that is no
	 * ground), a first column that cannot be cut, the combat hours. Each says its line and leaves the Ether, the cooldown and the field alone.
	 */
	@GameTest(skyAccess = true)
	public void refusalsSpendNothingAndStartNoLock(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			Digger d = new Digger(helper, GameType.SURVIVAL);
			try {
				Field f = Field.flat(scene);
				// The sky
				d.stand(scene, 1, 3, 3, 3, 2, 3);
				d.player.setXRot(-30.0F);
				d.cues();
				DispatchReport sky = d.press(helper);
				refused(helper, d, sky, "no ground in the aim: the sky");
				// Out of range: the ground 9 blocks away is out of reach of 6
				d.stand(scene, 1, 3, 3, 10, 2, 3);
				refused(helper, d, d.press(helper), "out of range");
				// Stone in the aim
				scene.set(3, 2, 3, Blocks.STONE);
				d.stand(scene, 1, 3, 3, 3, 2, 3);
				refused(helper, d, d.press(helper), "stone in the aim");
				// A fluid in the aim: the ray hits the water, not the bed under it
				scene.set(3, 2, 3, Blocks.WATER);
				refused(helper, d, d.press(helper), "water in the aim");
				// A block that is no ground
				scene.set(3, 2, 3, Blocks.FARMLAND);
				refused(helper, d, d.press(helper), "farmland in the aim");
				// Ground in the aim but the first column cannot be cut: stone in the right neighbour
				scene.set(3, 2, 3, Blocks.DIRT);
				scene.set(3, 2, 4, Blocks.STONE);
				refused(helper, d, d.press(helper), "the first column cannot be cut");
				// ...or under the top
				scene.set(3, 2, 4, Blocks.DIRT);
				scene.set(3, 1, 3, Blocks.IRON_ORE);
				refused(helper, d, d.press(helper), "ore under the top");
				scene.set(3, 1, 3, Blocks.DIRT);
				// The combat hours: the clock of the player runs
				CombatClock.startAt(d.player, d.player.level().getServer().getTickCount());
				refused(helper, d, d.press(helper), "combat hours");
				CombatClock.clear(d.player);
				helper.assertValueEqual(scene.items(scene.abs(5, 2, 3), 6.0), 0, Component.literal("nothing was dug in all that"));
				// And with all of that put right, the press works
				DispatchReport ok = d.press(helper);
				helper.assertValueEqual(ok.fired(), List.of(TRENCH), Component.literal("fired at last"));
				helper.assertValueEqual(ManaService.centi(d.player), 700, Component.literal("and paid"));
			} finally {
				d.close();
				scene.close();
			}
		}, "earth_rumble");
		helper.succeed();
	}

	private static void refused(GameTestHelper helper, Digger d, DispatchReport report, String what) {
		helper.assertValueEqual(report.fired(), List.of(), Component.literal(what + ": nothing fired"));
		helper.assertValueEqual(report.cues(), List.of(Cue.REFUSE), Component.literal(what + ": the refusal sounds"));
		helper.assertValueEqual(report.line(), "", Component.literal(what + ": and no line"));
		helper.assertValueEqual(ManaService.centi(d.player), 1000, Component.literal(what + ": nothing spent"));
		helper.assertTrue(CooldownService.ready(d.player, TRENCH), what + ": no lock");
		helper.assertValueEqual(BlockBreaker.jobsOf(d.player).size(), 0, Component.literal(what + ": no job"));
		d.cues();
	}

	/**
	 * The ground is followed up or down by at most 3: a rise of 3 and a drop of 3 are followed (the whole trench is cut), a rise of 4 and a
	 * drop of 4 stop it with «обрыв» after the columns before.
	 */
	@GameTest(skyAccess = true)
	public void theGroundIsFollowedByThree(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			// A rise of 3 at the second column (x = 4) and a drop of 3 at the fifth (x = 7), back to the level of the start
			followed(helper, (x, z) -> x < 4 ? 2 : x < 7 ? 5 : 2, 8, false, 2);
			// A rise of 4 at the fourth column (x = 6): stopped after three
			followed(helper, (x, z) -> x < 6 ? 2 : 6, 3, true, 2);
			// A drop of 4 at the fourth column
			followed(helper, (x, z) -> x < 6 ? 5 : 1, 3, true, 5);
			// A drop of 3 at the fourth column is followed
			followed(helper, (x, z) -> x < 6 ? 5 : 2, 8, false, 5);
		}, "earth_rumble");
		helper.succeed();
	}

	private static void followed(GameTestHelper helper, IntBinaryOperator top, int columns, boolean stopped, int startTop) {
		BlockScene scene = new BlockScene(helper);
		Digger d = new Digger(helper, GameType.CREATIVE);
		try {
			Field f = new Field(scene, 12, 6, top);
			d.stand(scene, 1, startTop + 1, 3, 3, startTop, 3);
			d.cues();
			d.press(helper);
			d.run(12);
			String where = " (profile after column 1: " + top.applyAsInt(3, 3) + ", " + top.applyAsInt(4, 3) + ", " + top.applyAsInt(5, 3) + ", " + top.applyAsInt(6, 3) + ")";
			int cut = 0;
			for (int x = 3; x <= 10; x++) {
				int h = top.applyAsInt(x, 3);
				boolean gone = scene.air(scene.abs(x, h, 3)) && scene.air(scene.abs(x, h - 1, 3)) && scene.air(scene.abs(x, h, 4)) && scene.air(scene.abs(x, h - 1, 4));
				if (gone) cut++;
				helper.assertTrue(gone == (x - 3 < columns), "column " + (x - 2) + (gone ? " is cut" : " stands") + where);
				if (gone) helper.assertTrue(scene.is(scene.abs(x, h - 2, 3), f.built(x, h - 2, 3).getBlock()), "two deep and no deeper at column " + (x - 2));
			}
			helper.assertValueEqual(cut, columns, Component.literal("columns cut" + where));
			List<Cue> heard = d.cues();
			if (!stopped) {
				helper.assertValueEqual(heard, List.of(), Component.literal("nothing said" + where));
			} else {
				helper.assertValueEqual(heard, List.of(Cue.INTERRUPT), Component.literal("the interrupt sounds" + where));
			}
		} finally {
			d.close();
			scene.close();
		}
	}

	/**
	 * The words of the reasons, put to the first column directly (Trench.column): the reason of each kind of block, at each of the four
	 * cells of the first column (the top and the one under it, in the aimed line and in the line to the right). Air and a plant inside the
	 * 2x2 are passed over, and the cover on top goes with the column.
	 */
	@GameTest(skyAccess = true)
	public void everyObstacleHasItsWord(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "earth_rumble", p.nameAndId()));
			try {
				Field.flat(scene);
				Trench.Rules rules = Trench.Rules.of(Powers.def(TRENCH).orElseThrow());
				Map<Block, Columns.Stop> words = Map.ofEntries(Map.entry(Blocks.STONE, Columns.Stop.STONE), Map.entry(Blocks.COBBLESTONE, Columns.Stop.STONE),
					Map.entry(Blocks.SANDSTONE, Columns.Stop.STONE), Map.entry(Blocks.NETHERRACK, Columns.Stop.STONE), Map.entry(Blocks.BEDROCK, Columns.Stop.STONE),
					Map.entry(Blocks.IRON_ORE, Columns.Stop.ORE), Map.entry(Blocks.ANCIENT_DEBRIS, Columns.Stop.ORE), Map.entry(Blocks.DEEPSLATE_DIAMOND_ORE, Columns.Stop.ORE),
					Map.entry(Blocks.OAK_LOG, Columns.Stop.LOGS), Map.entry(Blocks.STRIPPED_OAK_LOG, Columns.Stop.LOGS),
					Map.entry(Blocks.OAK_PLANKS, Columns.Stop.BUILT), Map.entry(Blocks.GLASS, Columns.Stop.BUILT), Map.entry(Blocks.BRICKS, Columns.Stop.BUILT),
					Map.entry(Blocks.WOOL.white(), Columns.Stop.BUILT), Map.entry(Blocks.OAK_FENCE, Columns.Stop.BUILT), Map.entry(Blocks.TORCH, Columns.Stop.BUILT),
					Map.entry(Blocks.CHEST, Columns.Stop.CHEST), Map.entry(Blocks.FURNACE, Columns.Stop.CHEST), Map.entry(Blocks.FARMLAND, Columns.Stop.BED),
					Map.entry(Blocks.DIRT_PATH, Columns.Stop.PATH), Map.entry(Blocks.WATER, Columns.Stop.LIQUID), Map.entry(Blocks.LAVA, Columns.Stop.LIQUID));
				BlockPos line = scene.abs(3, 2, 3);
				int[][] cells = {{3, 2, 3}, {3, 1, 3}, {3, 2, 4}, {3, 1, 4}};
				for (int[] cell : cells) {
					BlockState original = scene.at(scene.abs(cell[0], cell[1], cell[2]));
					for (Map.Entry<Block, Columns.Stop> word : words.entrySet()) {
						scene.set(cell[0], cell[1], cell[2], word.getKey());
						Trench.Column column = Trench.column(scene.level, p, rules, line, line.getY(), Direction.EAST.getClockWise());
						helper.assertValueEqual(column, new Trench.Halt(word.getValue()), Component.literal(word.getKey().getDescriptionId() + " at " + List.of(cell[0], cell[1], cell[2])));
					}
					scene.setAbs(scene.abs(cell[0], cell[1], cell[2]), original);
				}
				// Whole ground: the four cells, nothing else
				Trench.Column whole = Trench.column(scene.level, p, rules, line, line.getY(), Direction.EAST.getClockWise());
				helper.assertTrue(whole instanceof Trench.Cut cut && cut.top() == line.getY() && cut.cells().size() == 4, "four blocks of whole ground: " + whole);
				// Air under the top and a plant on the right's top, passed over; a plant on top, a snow layer and a flower go with the column
				scene.set(3, 1, 3, Blocks.AIR);
				scene.set(3, 2, 4, Blocks.SHORT_GRASS);
				Trench.Column passed = Trench.column(scene.level, p, rules, line, line.getY(), Direction.EAST.getClockWise());
				helper.assertTrue(passed instanceof Trench.Cut skipped && skipped.cells().size() == 2, "air and a plant inside the 2x2 are passed over, two blocks left: " + passed);
				scene.set(3, 1, 3, Blocks.DIRT);
				scene.set(3, 2, 4, Blocks.DIRT);
				scene.set(3, 3, 3, Blocks.SHORT_GRASS);
				scene.set(3, 3, 4, Blocks.SNOW);
				Trench.Column covered = Trench.column(scene.level, p, rules, line, line.getY(), Direction.EAST.getClockWise());
				helper.assertTrue(covered instanceof Trench.Cut withCover && withCover.cells().size() == 6
					&& withCover.cells().subList(0, 2).containsAll(List.of(scene.abs(3, 3, 3), scene.abs(3, 3, 4))), "a plant and a snow layer on top go first: " + covered);
				scene.set(3, 3, 3, Blocks.POPPY);
				helper.assertTrue(Trench.column(scene.level, p, rules, line, line.getY(), Direction.EAST.getClockWise()) instanceof Trench.Cut, "a flower on top goes with the column");
			} finally {
				scene.close();
				ManaTestUtil.done(p);
			}
		}, "earth_rumble");
		helper.succeed();
	}

	/** The reasons keep their documented words, all twelve, which the log and the tests name them by (a swap of two keys or a misspelling would pass the other tests). */
	@GameTest
	public void theReasonsHaveTheirDocumentedWords(GameTestHelper helper) {
		Map<Columns.Stop, String> words = Map.ofEntries(Map.entry(Columns.Stop.STONE, "stone"), Map.entry(Columns.Stop.ORE, "ore"),
			Map.entry(Columns.Stop.LOGS, "logs"), Map.entry(Columns.Stop.LIQUID, "liquid"), Map.entry(Columns.Stop.BUILT, "built"),
			Map.entry(Columns.Stop.CHEST, "chest"), Map.entry(Columns.Stop.BED, "bed"), Map.entry(Columns.Stop.PATH, "path"),
			Map.entry(Columns.Stop.HEARTH, "hearth"), Map.entry(Columns.Stop.CLAIM, "claim"), Map.entry(Columns.Stop.PEOPLE, "people"),
			Map.entry(Columns.Stop.CLIFF, "cliff"));
		helper.assertValueEqual(words.size(), 12, Component.literal("a word for each of the twelve reasons"));
		for (Map.Entry<Columns.Stop, String> word : words.entrySet()) {
			helper.assertValueEqual(word.getKey().key(), word.getValue(), Component.literal("the word of " + word.getValue()));
		}
		helper.assertValueEqual(Columns.Stop.OBELISK.key(), "obelisk", Component.literal("the obelisk's word"));
		helper.succeed();
	}

	/**
	 * What lies on the ground is plants and snow, and only those: short grass, ferns, a snow layer, small flowers, the tall ones, the saplings
	 * of trees go with a column; leaf blocks (cherry, azalea), bushes and a spore blossom, which #minecraft:flowers also lists, are blocks
	 * that stop it, and so is water.
	 */
	@GameTest(skyAccess = true)
	public void coverIsPlantsAndSnowNotLeavesOrBushes(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "earth_rumble", p.nameAndId()));
			try {
				for (Block plant : List.of(Blocks.SHORT_GRASS, Blocks.FERN, Blocks.SNOW, Blocks.DEAD_BUSH, Blocks.POPPY, Blocks.DANDELION, Blocks.SUNFLOWER, Blocks.LILAC,
					Blocks.OAK_SAPLING, Blocks.CHERRY_SAPLING, Blocks.AIR)) {
					helper.assertTrue(Columns.cover(plant.defaultBlockState()), plant.getDescriptionId() + " is cover");
				}
				for (Block block : List.of(Blocks.CHERRY_LEAVES, Blocks.OAK_LEAVES, Blocks.FLOWERING_AZALEA_LEAVES, Blocks.FLOWERING_AZALEA, Blocks.AZALEA,
					Blocks.SPORE_BLOSSOM, Blocks.CHORUS_FLOWER, Blocks.MANGROVE_PROPAGULE, Blocks.SWEET_BERRY_BUSH, Blocks.WATER, Blocks.STONE, Blocks.DIRT)) {
					helper.assertFalse(Columns.cover(block.defaultBlockState()), block.getDescriptionId() + " is not cover");
				}
				// A cherry hedge on the first column is a block in the way (the ground under it is not the top), not a plant cut with the column
				Field.flat(scene);
				Trench.Rules rules = Trench.Rules.of(Powers.def(TRENCH).orElseThrow());
				BlockPos line = scene.abs(3, 2, 3);
				scene.set(3, 3, 3, Blocks.CHERRY_LEAVES);
				helper.assertValueEqual(Trench.column(scene.level, p, rules, line, line.getY(), Direction.EAST.getClockWise()), new Trench.Halt(Columns.Stop.STONE),
					Component.literal("cherry leaves on the ground stop the column"));
				scene.set(3, 3, 3, Blocks.POPPY);
				helper.assertTrue(Trench.column(scene.level, p, rules, line, line.getY(), Direction.EAST.getClockWise()) instanceof Trench.Cut, "a poppy goes with it");
			} finally {
				scene.close();
				ManaTestUtil.done(p);
			}
		}, "earth_rumble");
		helper.succeed();
	}

	/**
	 * The ray of the aim looks through what lies on the ground: short grass, a snow layer, a poppy, a fern or a sapling over the aimed dirt
	 * do not stop it, the ground under is what is aimed at (a field of grass is most of the ground there is), and the press cuts the plants
	 * with their columns; a leaf block over the ground is a block and is aimed at instead (no ground).
	 */
	@GameTest(skyAccess = true)
	public void theAimLooksThroughPlantsAndSnow(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			Digger d = new Digger(helper, GameType.SURVIVAL);
			try {
				Field f = Field.flat(scene);
				d.stand(scene, 1, 3, 3, 3, 2, 3);
				BlockPos ground = scene.abs(3, 2, 3);
				for (Block cover : List.of(Blocks.SHORT_GRASS, Blocks.SNOW, Blocks.POPPY, Blocks.FERN, Blocks.OAK_SAPLING)) {
					scene.set(3, 3, 3, cover);
					helper.assertValueEqual(Trench.aimed(d.player, 6.0), ground, Component.literal(cover.getDescriptionId() + " over the aimed ground: the ground is aimed at"));
				}
				scene.set(3, 3, 3, Blocks.CHERRY_LEAVES);
				helper.assertTrue(Trench.aimed(d.player, 6.0) == null, "leaves over it are a block: no ground in the aim");
				// The press: grass on the aimed column, a snow layer on its right line and a poppy in the fifth column go with their columns
				scene.set(3, 3, 3, Blocks.SHORT_GRASS);
				scene.set(3, 3, 4, Blocks.SNOW);
				scene.set(7, 3, 3, Blocks.POPPY);
				d.cues();
				DispatchReport report = d.press(helper);
				helper.assertValueEqual(report.fired(), List.of(TRENCH), Component.literal("fired with the plants on the ground"));
				helper.assertValueEqual(ManaService.centi(d.player), 700, Component.literal("the price of 3"));
				d.run(12);
				helper.assertValueEqual(fieldAfter(f, 7), "", Component.literal("the 32 blocks and the three plants, no other"));
				helper.assertValueEqual(d.cues(), List.of(), Component.literal("and nothing is said"));
			} finally {
				d.close();
				scene.close();
			}
		}, "earth_rumble");
		helper.succeed();
	}

	/**
	 * What the world lets the digger do counts, whatever the game mode: with the world border closed over the first column the press is
	 * refused with «приват» and nothing is spent; closed over the fourth column the cut ends there, three columns cut. (The border is what
	 * ServerLevel.mayInteract asks; the adventure mode of aClaimStopsIt is the other half of the claim check.)
	 */
	@GameTest(skyAccess = true)
	public void theWorldBorderStopsItAsAClaimDoes(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			Digger d = new Digger(helper, GameType.SURVIVAL);
			try {
				Field f = Field.flat(scene);
				d.stand(scene, 1, 3, 3, 3, 2, 3);
				// Inside while x is less than the edge: the border runs from far west to the block corner of the first column
				BlockPos first = scene.abs(3, 2, 3);
				scene.withBorder(first.getX() - 1000.0, first.getZ() + 0.5, 2000.0, () -> {
					helper.assertTrue(!scene.level.mayInteract(d.player, first) && scene.level.mayInteract(d.player, scene.abs(2, 2, 3)), "the border ends at the first column");
					refused(helper, d, d.press(helper), "the first column outside the border");
				});
				BlockPos fourth = scene.abs(6, 2, 3);
				scene.withBorder(fourth.getX() - 1000.0, fourth.getZ() + 0.5, 2000.0, () -> {
					helper.assertTrue(!scene.level.mayInteract(d.player, fourth) && scene.level.mayInteract(d.player, scene.abs(5, 2, 4)), "the border ends at the fourth column");
					d.cues();
					d.press(helper);
					d.run(12);
					helper.assertValueEqual(fieldAfter(f, 2), "", Component.literal("three columns cut and no other"));
					helper.assertValueEqual(d.cues(), List.of(Cue.INTERRUPT), Component.literal("the interrupt sounds: it stopped short"));
					helper.assertValueEqual(ManaService.centi(d.player), 700, Component.literal("the price stands"));
				});
			} finally {
				d.close();
				scene.close();
			}
		}, "earth_rumble");
		helper.succeed();
	}

	/**
	 * People: another player, a villager, a tamed pet within 2 blocks of the column stop the cut before it; a wild wolf, a spectator, the
	 * digger himself and anyone farther do not. Put to a column directly, and a whole press with a villager: the cut ends two blocks
	 * short of him.
	 */
	@GameTest(skyAccess = true)
	public void peopleStopTheCutTwoBlocksBefore(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			Digger d = new Digger(helper, GameType.SURVIVAL);
			List<net.minecraft.world.entity.Entity> spawned = new ArrayList<>();
			try {
				Field.flat(scene);
				Trench.Rules rules = Trench.Rules.of(Powers.def(TRENCH).orElseThrow());
				BlockPos line = scene.abs(3, 2, 3);
				Direction right = Direction.EAST.getClockWise();
				// The digger himself standing on the first column is no one
				d.stand(scene, 3, 3, 3, 4, 2, 3);
				helper.assertTrue(Trench.column(scene.level, d.player, rules, line, line.getY(), right) instanceof Trench.Cut, "the digger is no one");
				d.stand(scene, 1, 3, 3, 3, 2, 3);

				// A villager 3 blocks from the column's edge is far enough; 2 is not (the box of the villager is within 2 of the column)
				Villager villager = helper.spawn(EntityTypes.VILLAGER, new BlockPos(6, 3, 3));
				spawned.add(villager);
				villager.setNoAi(true);
				// Column 3 (x = 3) spans 3..4; the villager's box x 6.2..6.8: the gap is 2.2
				helper.assertTrue(Trench.column(scene.level, d.player, rules, line, line.getY(), right) instanceof Trench.Cut, "2.2 blocks from the villager: cut");
				villager.snapTo(scene.abs(5, 3, 3).getX() + 0.5, scene.abs(5, 3, 3).getY(), scene.abs(5, 3, 3).getZ() + 0.5);
				helper.assertValueEqual(Trench.column(scene.level, d.player, rules, line, line.getY(), right), new Trench.Halt(Columns.Stop.PEOPLE),
					Component.literal("a gap of 0.7 blocks: stopped"));
				villager.snapTo(scene.abs(6, 3, 3).getX() + 0.25, scene.abs(6, 3, 3).getY(), scene.abs(6, 3, 3).getZ() + 0.5);
				helper.assertValueEqual(Trench.column(scene.level, d.player, rules, line, line.getY(), right), new Trench.Halt(Columns.Stop.PEOPLE),
					Component.literal("a gap just under 2 blocks: stopped"));
				villager.discard();

				// A tamed wolf stops, a wild one does not
				Wolf wolf = helper.spawn(EntityTypes.WOLF, new BlockPos(5, 3, 3));
				spawned.add(wolf);
				wolf.setNoAi(true);
				helper.assertTrue(Trench.column(scene.level, d.player, rules, line, line.getY(), right) instanceof Trench.Cut, "a wild wolf is no one");
				wolf.tame(d.player);
				helper.assertValueEqual(Trench.column(scene.level, d.player, rules, line, line.getY(), right), new Trench.Halt(Columns.Stop.PEOPLE), Component.literal("a tamed wolf"));
				wolf.discard();

				// Another player stops; a spectator does not
				TestUtil.Connected otherPlayer = TestUtil.connect(helper);
				ServerPlayer other = otherPlayer.player();
				other.setGameMode(GameType.SURVIVAL);
				other.snapTo(scene.abs(5, 3, 4).getX() + 0.5, scene.abs(5, 3, 4).getY(), scene.abs(5, 3, 4).getZ() + 0.5);
				helper.assertValueEqual(Trench.column(scene.level, d.player, rules, line, line.getY(), right), new Trench.Halt(Columns.Stop.PEOPLE), Component.literal("another player"));
				other.setGameMode(GameType.SPECTATOR);
				helper.assertTrue(Trench.column(scene.level, d.player, rules, line, line.getY(), right) instanceof Trench.Cut, "a spectator is no one");
				ManaTestUtil.done(other);
				otherPlayer.leave();

				// A hostile mob is not a person: the cut goes on, and the zombie in the line is not hurt
				Zombie zombie = helper.spawn(EntityTypes.ZOMBIE, new BlockPos(5, 3, 3));
				spawned.add(zombie);
				zombie.setNoAi(true);
				helper.assertTrue(Trench.column(scene.level, d.player, rules, line, line.getY(), right) instanceof Trench.Cut, "a zombie does not stop it");
				zombie.discard();

				// A whole press with a villager standing in column 5 (x = 7): the columns whose two-block margin reaches him are refused
				Villager standing = helper.spawn(EntityTypes.VILLAGER, new BlockPos(7, 3, 3));
				spawned.add(standing);
				standing.setNoAi(true);
				d.cues();
				d.press(helper);
				d.run(12);
				helper.assertTrue(scene.air(scene.abs(3, 2, 3)) && scene.air(scene.abs(4, 2, 4)), "the first two columns are cut");
				helper.assertTrue(scene.is(scene.abs(5, 2, 3), Blocks.DIRT), "and the third is not: the villager is within 2 blocks of it");
				helper.assertValueEqual(d.cues(), List.of(Cue.INTERRUPT), Component.literal("the interrupt sounds"));
				helper.assertValueEqual(standing.getHealth(), standing.getMaxHealth(), Component.literal("nobody is hurt"));
				helper.assertValueEqual(ManaService.centi(d.player), 700, Component.literal("a trench stopped by people costs the price"));
			} finally {
				for (net.minecraft.world.entity.Entity e : spawned) e.discard();
				d.close();
				scene.close();
			}
		}, "earth_rumble");
		helper.succeed();
	}

	/**
	 * A mob in the line is left alone: a zombie standing in column 4 is neither hurt nor in the way, and a cow beside the line too.
	 */
	@GameTest(skyAccess = true)
	public void mobsInTheLineAreLeftAlone(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			Digger d = new Digger(helper, GameType.SURVIVAL);
			Zombie zombie = null;
			try {
				Field f = Field.flat(scene);
				zombie = helper.spawn(EntityTypes.ZOMBIE, new BlockPos(6, 3, 3));
				zombie.setNoAi(true);
				d.stand(scene, 1, 3, 3, 3, 2, 3);
				d.cues();
				d.press(helper);
				d.run(12);
				helper.assertValueEqual(fieldAfter(f, 7), "", Component.literal("the whole trench"));
				helper.assertValueEqual(zombie.getHealth(), zombie.getMaxHealth(), Component.literal("the zombie over the line is untouched"));
				helper.assertValueEqual(d.cues(), List.of(), Component.literal("and nothing is said"));
			} finally {
				if (zombie != null) zombie.discard();
				d.close();
				scene.close();
			}
		}, "earth_rumble");
		helper.succeed();
	}

	/**
	 * The lit Последний Очаг's circle (24 blocks from its block): a trench into it stops, and one that begins in it is refused. The
	 * Hearth stands 23 blocks over the trench and 9 columns ahead, so the circle takes the line from the fourth column on: three
	 * columns are cut. The Hearth data and the block are put back in the same step.
	 */
	@GameTest(skyAccess = true)
	public void theHearthsCircleStopsIt(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			Digger d = new Digger(helper, GameType.SURVIVAL);
			try {
				TestUtil.withHearth(helper, () -> {
					Field f = Field.flat(scene);
					BlockPos hearth = scene.set(12, 25, 3, VeldarBlocks.LAST_HEARTH.defaultBlockState());
					HearthData.get(helper.getLevel().getServer()).set(GlobalPos.of(helper.getLevel().dimension(), hearth), Grant.of(d.player));
					d.stand(scene, 1, 3, 3, 3, 2, 3);
					d.cues();
					d.press(helper);
					d.run(12);
					helper.assertTrue(scene.air(scene.abs(5, 2, 3)) && scene.is(scene.abs(6, 2, 3), Blocks.DIRT), "three columns are cut: the fourth is in the circle");
					helper.assertValueEqual(d.cues(), List.of(Cue.INTERRUPT), Component.literal("the interrupt sounds"));
					helper.assertValueEqual(ManaService.centi(d.player), 700, Component.literal("the price stands"));
					// The circle is 24 blocks: the cell at 24 is in, the one at 25 out (by the centres)
					BlockPos point = hearth;
					helper.assertTrue(Columns.inHearthZone(scene.level, point.offset(24, 0, 0)), "24 blocks from the Hearth's block: in the circle");
					helper.assertFalse(Columns.inHearthZone(scene.level, point.offset(25, 0, 0)), "25: out");
					helper.assertFalse(Columns.inHearthZone(scene.level, point.offset(0, 0, 24).atY(point.getY() + 1)), "24 blocks and one up: out");
					// An unlit Hearth block (the point forgotten) is no circle
					HearthData.get(helper.getLevel().getServer()).clear();
					helper.assertFalse(Columns.inHearthZone(scene.level, point.offset(3, 0, 0)), "no circle without a lit Hearth");
					HearthData.get(helper.getLevel().getServer()).set(GlobalPos.of(helper.getLevel().dimension(), hearth), Grant.of(d.player));
					// A Hearth near: the first column is in the circle, the press is refused
					CooldownService.resetAll(d.player);
					ManaService.fill(d.player);
					BlockPos near = scene.set(2, 3, 5, VeldarBlocks.LAST_HEARTH.defaultBlockState());
					HearthData.get(helper.getLevel().getServer()).set(GlobalPos.of(helper.getLevel().dimension(), near), Grant.of(d.player));
					for (int x = 3; x <= 10; x++) {
						scene.set(x, 2, 3, Blocks.DIRT);
						scene.set(x, 1, 3, Blocks.DIRT);
						scene.set(x, 2, 4, Blocks.DIRT);
						scene.set(x, 1, 4, Blocks.DIRT);
					}
					DispatchReport refused = d.press(helper);
					helper.assertValueEqual(refused.cues(), List.of(Cue.REFUSE), Component.literal("refused in the circle"));
					helper.assertValueEqual(ManaService.centi(d.player), 1000, Component.literal("nothing spent"));
					helper.assertTrue(CooldownService.ready(d.player, TRENCH), "no lock");
					});
			} finally {
				d.close();
				scene.close();
			}
		}, "earth_rumble");
		helper.succeed();
	}

	/** A claim stops it: a player who may not act there (adventure mode: Player.blockActionRestricted) is refused at the first column. */
	@GameTest(skyAccess = true)
	public void aClaimStopsIt(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			Digger d = new Digger(helper, GameType.ADVENTURE);
			try {
				Field.flat(scene);
				d.stand(scene, 1, 3, 3, 3, 2, 3);
				DispatchReport report = d.press(helper);
				helper.assertValueEqual(report.cues(), List.of(Cue.REFUSE), Component.literal("refused: a claim"));
				helper.assertValueEqual(ManaService.centi(d.player), 1000, Component.literal("nothing spent"));
				helper.assertTrue(CooldownService.ready(d.player, TRENCH), "no lock");
			} finally {
				d.close();
				scene.close();
			}
		}, "earth_rumble");
		helper.succeed();
	}

	/**
	 * The wear is the vanilla one, once per use: 8 on a damageable shovel (the master shovel is unbreakable, so it takes none), the same
	 * for a trench that stopped short.
	 */
	@GameTest(skyAccess = true)
	public void theShovelWearsByEightOncePerUse(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			Digger d = new Digger(helper, GameType.SURVIVAL);
			try {
				Field.flat(scene);
				ItemStack shovel = d.player.getMainHandItem();
				d.stand(scene, 1, 3, 3, 3, 2, 3);
				d.press(helper);
				d.run(12);
				helper.assertValueEqual(shovel.getDamageValue(), 0, Component.literal("an unbreakable master shovel takes no wear, not for the press and not for the 32 blocks"));
				shovel.remove(DataComponents.UNBREAKABLE);
				CooldownService.resetAll(d.player);
				// A second field further on, stone in column 3: the press wears it by 8 at once, whatever the trench will be
				for (int x = 3; x <= 10; x++) {
					for (int z = 3; z <= 4; z++) {
						scene.set(x, 2, z, Blocks.DIRT);
						scene.set(x, 1, z, Blocks.DIRT);
					}
				}
				scene.set(5, 2, 3, Blocks.STONE);
				d.press(helper);
				helper.assertValueEqual(shovel.getDamageValue(), 8, Component.literal("eight for the use, at the press"));
				d.run(12);
				helper.assertValueEqual(shovel.getDamageValue(), 8 + 8, Component.literal("and the vanilla wear of the 8 blocks cut (two columns): destroyBlock's, not the power's"));
			} finally {
				d.close();
				scene.close();
			}
		}, "earth_rumble");
		helper.succeed();
	}

	/** The way he faces decides the direction (snapped to an axis) and the right-hand line is on his right. */
	@GameTest(skyAccess = true)
	public void theDirectionIsTheLooksNearestAxis(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			Digger d = new Digger(helper, GameType.SURVIVAL);
			try {
				ServerPlayer p = d.player;
				p.setXRot(10.0F);
				look(p, -90.0F);
				helper.assertValueEqual(Trench.facing(p), Direction.EAST, Component.literal("yaw -90"));
				look(p, 0.0F);
				helper.assertValueEqual(Trench.facing(p), Direction.SOUTH, Component.literal("yaw 0"));
				look(p, 90.0F);
				helper.assertValueEqual(Trench.facing(p), Direction.WEST, Component.literal("yaw 90"));
				look(p, 180.0F);
				helper.assertValueEqual(Trench.facing(p), Direction.NORTH, Component.literal("yaw 180"));
				look(p, -70.0F);
				helper.assertValueEqual(Trench.facing(p), Direction.EAST, Component.literal("yaw -70 snaps to east"));
				look(p, -40.0F);
				helper.assertValueEqual(Trench.facing(p), Direction.SOUTH, Component.literal("yaw -40 snaps to south"));
				p.setXRot(90.0F);
				look(p, 90.0F);
				helper.assertValueEqual(Trench.facing(p), Direction.WEST, Component.literal("straight down, the way he faces"));

				// A whole press facing south: the line runs south from the aimed column, the second line on his right, the west one
				Field f = new Field(scene, 6, 12, (x, z) -> 2);
				d.stand(scene, 3, 3, 1, 3, 2, 3);
				d.cues();
				d.press(helper);
				d.run(12);
				for (int z = 3; z <= 10; z++) {
					helper.assertTrue(scene.air(scene.abs(3, 2, z)) && scene.air(scene.abs(2, 2, z)) && scene.air(scene.abs(3, 1, z)) && scene.air(scene.abs(2, 1, z)),
						"column " + (z - 2) + " of the southward trench: the aimed line and the one to the west");
					helper.assertTrue(scene.is(scene.abs(4, 2, z), Blocks.DIRT) && scene.is(scene.abs(1, 2, z), Blocks.DIRT), "and no wider at z = " + z);
				}
			} finally {
				d.close();
				scene.close();
			}
		}, "earth_rumble");
		helper.succeed();
	}

	/** The shovel in the main hand and no other: the Ров of a pickaxe or of an empty hand is not there (the dispatcher answers nothing). */
	@GameTest(skyAccess = true)
	public void onlyTheMasterShovelInTheMainHandCuts(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			Digger d = new Digger(helper, GameType.SURVIVAL);
			try {
				Field.flat(scene);
				ItemStack master = d.player.getMainHandItem();
				d.player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.DIAMOND_SHOVEL));
				d.player.setItemSlot(EquipmentSlot.OFFHAND, master);
				d.stand(scene, 1, 3, 3, 3, 2, 3);
				DispatchReport report = d.press(helper);
				helper.assertValueEqual(report.fired(), List.of(), Component.literal("a diamond shovel and the master in the off hand: nothing"));
				helper.assertValueEqual(ManaService.centi(d.player), 1000, Component.literal("nothing spent"));
				helper.assertValueEqual(BlockBreaker.jobsOf(d.player).size(), 0, Component.literal("no job"));
			} finally {
				d.close();
				scene.close();
			}
		}, "earth_rumble");
		helper.succeed();
	}
}
