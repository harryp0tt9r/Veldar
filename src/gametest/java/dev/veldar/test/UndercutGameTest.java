package dev.veldar.test;

import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.Veldar;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.mana.ManaService;
import dev.veldar.power.Toggles;
import dev.veldar.windfall.Side;
import dev.veldar.block.PlacedBlocks;
import dev.veldar.windfall.TreeScan;
import dev.veldar.windfall.Undercut;

/**
 * Подруб (0.2.11, docs/powers/windfall.md «Ступень 1», docs/dev/powers/windfall.md «Подруб»), the break: which trees it takes
 * (one upright column of at least four natural logs on natural ground with a crown of eight natural leaves, at most two
 * foreign blocks beside it, no branches), what must hold before it acts (the toggle, a standing owner with the genuine axe, the
 * pause, the Ether, the world), what the commit does (the bottom log gone with no item, the price, the pause, the creak, the
 * warning) and the whole fall once. The scenes are real survival players of the player list and a structure with a floor of
 * grass (WindfallScene); the fall runs on a clock the test moves. The numbers of the card are written out here again, not read
 * from the code. The sides, the landing cells, the events of a fall and the quicker chop are in UndercutFallGameTest.
 */
public class UndercutGameTest {
	private static final Identifier UNDERCUT = TestUtil.id("undercut");
	private static final String WARN = "[Наследие] Берегись! Бурелом валит дерево на ";

	// A claim of another mod: it vetoes the break of one block, and it sits in a phase between the default one and the late one of the
	// Подруб, so it speaks before the Подруб whenever the Подруб is late, and after it whenever the Подруб is in the default phase.
	private static final Identifier CLAIM = Veldar.id("test_claim");
	private static volatile BlockPos claimed;

	static {
		PlayerBlockBreakEvents.BEFORE.addPhaseOrdering(Event.DEFAULT_PHASE, CLAIM);
		PlayerBlockBreakEvents.BEFORE.addPhaseOrdering(CLAIM, Veldar.id("undercut_late"));
		PlayerBlockBreakEvents.BEFORE.register(CLAIM, (level, player, pos, state, blockEntity) -> !pos.equals(claimed));
	}

	private interface Case {
		void run(WindfallScene s);
	}

	// A scene of its own for each case, with the registry put back after
	private static void scene(GameTestHelper helper, Case body) {
		TestUtil.withMasters(helper, () -> {
			try (WindfallScene s = new WindfallScene(helper)) {
				body.run(s);
			}
		}, "windfall");
	}

	/** The break was taken over: the log is gone with no item, 2 Ether are paid, a tree is on its way down. */
	static void assertTaken(GameTestHelper helper, WindfallScene s, BlockPos base, String what) {
		int ether = ManaService.centi(s.player());
		int falls = Undercut.pending();
		s.owner.sent();
		helper.assertFalse(s.chop(base), what + ": the Подруб took the break over");
		helper.assertTrue(s.level.getBlockState(base).isAir(), what + ": the bottom log is gone");
		helper.assertTrue(s.items().isEmpty(), what + ": and left no item: " + s.items());
		helper.assertValueEqual(ManaService.centi(s.player()), ether - 200, Component.literal(what + ": the price of 2 is paid"));
		helper.assertValueEqual(Undercut.pending(), falls + 1, Component.literal(what + ": a tree is on its way down"));
	}

	/** A break that stays vanilla: the item drops as always, nothing is paid, no pause starts, no word is said, no tree falls. */
	static void assertVanilla(GameTestHelper helper, WindfallScene s, BlockPos base, String what) {
		int ether = ManaService.centi(s.player());
		int falls = Undercut.pending();
		int running = CooldownService.remainingTicks(s.player(), UNDERCUT);
		s.owner.sent();
		helper.assertTrue(s.chop(base), what + ": the break is vanilla");
		helper.assertTrue(s.level.getBlockState(base).isAir(), what + ": the log is broken");
		helper.assertValueEqual(s.items().size(), 1, Component.literal(what + ": one item drops as usual"));
		helper.assertTrue(s.items().getFirst().getItem().is(Items.OAK_LOG), what + ": the log itself");
		helper.assertValueEqual(ManaService.centi(s.player()), ether, Component.literal(what + ": nothing is paid"));
		helper.assertValueEqual(CooldownService.remainingTicks(s.player(), UNDERCUT), running, Component.literal(what + ": no pause starts"));
		helper.assertValueEqual(Undercut.pending(), falls, Component.literal(what + ": no tree falls"));
		List<Object> sent = s.owner.sent();
		helper.assertTrue(FallScene.overlays(sent).isEmpty(), what + ": no word is said: " + FallScene.overlays(sent));
		helper.assertTrue(creaks(sent).isEmpty(), what + ": and no creak");
	}

	static List<ClientboundSoundPacket> creaks(List<Object> sent) {
		return TestUtil.Connected.only(sent, ClientboundSoundPacket.class).stream()
			.filter(packet -> packet.getSound().value().location().equals(SoundEvents.CREAKING_AMBIENT.location())).toList();
	}

	static int logsAt(WindfallScene s, int x, int z, int fromY, int toY) {
		int n = 0;
		for (int y = fromY; y <= toY; y++) {
			if (s.get(x, y, z).is(BlockTags.LOGS)) n++;
		}
		return n;
	}

	// Sounds are sent at a precision of an eighth of a block, and far from the origin of the world at one of half a block
	static void near(GameTestHelper helper, double actual, double expected, String what) {
		helper.assertTrue(Math.abs(actual - expected) <= 1.0, what + ": " + actual + ", expected " + expected);
	}

	// ----- The fall once

	/**
	 * The card in one scene: the owner west of an oak of five logs breaks the bottom log, with the toggle on. The log goes with
	 * no item, 2 of his 10 Ether are paid and the pause of 8 s runs. The rest of the column stands for 0.6 s, then every two
	 * ticks one log goes from the column and lies down east along the ground, from the stump on: five logs on five cells in 20
	 * ticks, none dropped, none left standing, the crown untouched.
	 */
	@GameTest(skyAccess = true, padding = 4)
	public void theTreeLiesDownInARow(GameTestHelper helper) {
		scene(helper, s -> {
			int falls = Undercut.pending();
			BlockPos base = s.tree();
			helper.assertValueEqual(s.leaves(), 8, Component.literal("the crown"));
			assertTaken(helper, s, base, "oak");
			helper.assertValueEqual(CooldownService.remainingTicks(s.player(), UNDERCUT), 160, Component.literal("the pause of 8 s"));
			helper.assertValueEqual(logsAt(s, 3, 3, 1, 5), 4, Component.literal("the rest of the column stands"));
			s.advance(11);
			helper.assertValueEqual(s.logs(), 4, Component.literal("11 ticks after the break nothing has moved"));
			s.advance(1);
			helper.assertValueEqual(s.logs(), 5, Component.literal("the first log lies down at 12 ticks (0.6 s)"));
			BlockState first = s.get(4, 1, 3);
			helper.assertTrue(first.is(Blocks.OAK_LOG) && first.getValue(RotatedPillarBlock.AXIS) == Direction.Axis.X, "an oak log along x on the first cell: " + first);
			helper.assertValueEqual(logsAt(s, 3, 3, 1, 5), 4, Component.literal("step one takes nothing from the column: the bottom log was taken at the break"));
			s.advance(1);
			helper.assertValueEqual(s.logs(), 5, Component.literal("13 ticks: not yet"));
			s.advance(1);
			helper.assertValueEqual(logsAt(s, 3, 3, 1, 5), 3, Component.literal("step two (14 ticks) takes the next log of the column"));
			helper.assertTrue(s.get(5, 1, 3).is(Blocks.OAK_LOG), "and lays it two cells from the stump");
			s.advance(2);
			s.advance(2);
			helper.assertValueEqual(Undercut.pending(), falls + 1, Component.literal("18 ticks: one log to go"));
			s.advance(2);
			helper.assertValueEqual(Undercut.pending(), falls, Component.literal("20 ticks: the tree is down"));
			for (int x = 4; x <= 8; x++) {
				BlockState lying = s.get(x, 1, 3);
				helper.assertTrue(lying.is(Blocks.OAK_LOG) && lying.getValue(RotatedPillarBlock.AXIS) == Direction.Axis.X, "a log at x " + x + ": " + lying);
			}
			helper.assertValueEqual(logsAt(s, 3, 3, 1, 8), 0, Component.literal("nothing is left standing"));
			helper.assertValueEqual(s.logs(), 5, Component.literal("as many logs as the trunk had: none lost, none from nothing"));
			helper.assertTrue(s.items().isEmpty(), "none dropped");
			helper.assertValueEqual(s.leaves(), 8, Component.literal("the crown stays and the leaves are not forced to decay"));
		});
		helper.succeed();
	}

	/**
	 * What the break says: the creak at the owner (volume 1.5 for 24 blocks, pitch 0.6) and, on the action bar of the owner, the
	 * line of the card with the mod's prefix, east for an owner standing west; nothing in the chat.
	 */
	@GameTest(skyAccess = true, padding = 4)
	public void theBreakIsAnnounced(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree();
			s.owner.sent();
			helper.assertFalse(s.chop(base), "taken");
			List<Object> sent = s.owner.sent();
			helper.assertValueEqual(FallScene.overlays(sent), List.of(WARN + "восток"), Component.literal("the warning, as the card words it"));
			helper.assertValueEqual(TestUtil.Connected.only(sent, ClientboundSystemChatPacket.class).stream().filter(packet -> !packet.overlay()).count(), 0L,
				Component.literal("and nothing in the chat"));
			List<ClientboundSoundPacket> creak = creaks(sent);
			helper.assertValueEqual(creak.size(), 1, Component.literal("one creak"));
			helper.assertValueEqual(creak.getFirst().getVolume(), 1.5F, Component.literal("heard as far as the warning reads"));
			helper.assertValueEqual(creak.getFirst().getPitch(), 0.6F, Component.literal("low"));
			near(helper, creak.getFirst().getX(), s.player().getX(), "at the owner's place");
		});
		helper.succeed();
	}

	// ----- Where the break stays vanilla

	@GameTest(skyAccess = true, padding = 4)
	public void crouchingChopsAsUsual(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree();
			s.player().setShiftKeyDown(true);
			assertVanilla(helper, s, base, "crouching");
		});
		helper.succeed();
	}

	@GameTest(skyAccess = true, padding = 4)
	public void theToggleOffChopsAsUsual(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree();
			Toggles.set(s.player(), UNDERCUT, false);
			assertVanilla(helper, s, base, "toggle off");
		});
		helper.succeed();
	}

	/** Never flipped, Подруб reads off: a fresh player with the axe chops as usual. */
	@GameTest(skyAccess = true, padding = 4)
	public void anUntouchedToggleChopsAsUsual(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree();
			s.player().setAttached(VeldarAttachments.TOGGLES, null);
			assertVanilla(helper, s, base, "never flipped");
		});
		helper.succeed();
	}

	@GameTest(skyAccess = true, padding = 4)
	public void anotherToolChopsAsUsual(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree();
			s.player().setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.DIAMOND_AXE));
			assertVanilla(helper, s, base, "a plain axe");
		});
		helper.succeed();
	}

	/** The axe of another player does not answer, so the break is refused by the guard before the Подруб is asked: the log stays. */
	@GameTest(skyAccess = true, padding = 4)
	public void aStrangersAxeDoesNothing(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree();
			s.player().setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "windfall", TestUtil.player(), 1));
			int ether = ManaService.centi(s.player());
			int falls = Undercut.pending();
			helper.assertFalse(s.chop(base), "the guard refused the break");
			helper.assertTrue(s.level.getBlockState(base).is(Blocks.OAK_LOG), "the log stands");
			helper.assertValueEqual(ManaService.centi(s.player()), ether, Component.literal("nothing paid"));
			helper.assertValueEqual(Undercut.pending(), falls, Component.literal("no tree falls"));
			helper.assertTrue(CooldownService.ready(s.player(), UNDERCUT), "no pause");
		});
		helper.succeed();
	}

	/** The second log has a log under it, not ground. */
	@GameTest(skyAccess = true, padding = 4)
	public void onlyTheBottomLogIsTheTrigger(GameTestHelper helper) {
		scene(helper, s -> {
			s.tree();
			assertVanilla(helper, s, s.at(3, 2, 3), "the second log");
		});
		helper.succeed();
	}

	/** Not a log at all: nothing happens (the crown and the ground are broken as always). */
	@GameTest(skyAccess = true, padding = 4)
	public void otherBlocksAreNotTheTrigger(GameTestHelper helper) {
		scene(helper, s -> {
			s.tree();
			int ether = ManaService.centi(s.player());
			helper.assertTrue(s.chop(s.at(2, 5, 3)), "a leaf block breaks as usual");
			helper.assertTrue(s.chop(s.at(0, 0, 0)), "and a block of grass");
			helper.assertValueEqual(ManaService.centi(s.player()), ether, Component.literal("nothing paid"));
			helper.assertTrue(CooldownService.ready(s.player(), UNDERCUT), "no pause");
		});
		helper.succeed();
	}

	/** A creative player with the axe fells like anyone: the Подруб is the axe's, not the game mode's. */
	@GameTest(skyAccess = true, padding = 4)
	public void creativeFellsToo(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree();
			s.player().setGameMode(GameType.CREATIVE);
			s.owner.sent();
			helper.assertFalse(s.chop(base), "a creative break is taken over as well");
			helper.assertTrue(s.level.getBlockState(base).isAir(), "the log is gone");
			s.finish();
			helper.assertValueEqual(s.logs(), 5, Component.literal("five logs lie"));
			helper.assertTrue(s.items().isEmpty(), "no item");
		});
		helper.succeed();
	}

	// ----- Which trees

	/** Acacia, dark oak 2x2, cherry, mangrove, a spruce or jungle of 2x2 and an oak with branches have logs beside the column. */
	@GameTest(skyAccess = true, padding = 4)
	public void aBranchedTreeIsChoppedAsUsual(GameTestHelper helper) {
		// Beside the column of x 3, z 3, y 1 to 5: next to it, on a diagonal, above its top, level with its stump
		for (int[] branch : new int[][] {{4, 2, 3}, {2, 3, 4}, {4, 4, 4}, {2, 1, 2}, {4, 6, 4}, {2, 6, 2}}) {
			scene(helper, s -> {
				BlockPos base = s.tree();
				s.set(branch[0], branch[1], branch[2], WindfallScene.LOG);
				assertVanilla(helper, s, base, "a log beside the column at " + java.util.Arrays.toString(branch));
			});
		}
		helper.succeed();
	}

	/** A log of another kind, a stripped one, one on its side, a wood block or a stem beside the column counts as a branch too. */
	@GameTest(skyAccess = true, padding = 4)
	public void anyOtherLogBesideTheColumnCounts(GameTestHelper helper) {
		for (BlockState other : List.of(Blocks.BIRCH_LOG.defaultBlockState(), Blocks.STRIPPED_OAK_LOG.defaultBlockState(),
			WindfallScene.LOG.setValue(RotatedPillarBlock.AXIS, Direction.Axis.X), Blocks.OAK_WOOD.defaultBlockState(), Blocks.CRIMSON_STEM.defaultBlockState())) {
			scene(helper, s -> {
				BlockPos base = s.tree();
				s.set(4, 3, 4, other);
				assertVanilla(helper, s, base, "beside the column: " + other.getBlock());
			});
		}
		helper.succeed();
	}

	/** A log of another kind over the top log is a log beside the column; the same kind over it is only a taller trunk. */
	@GameTest(skyAccess = true, padding = 4)
	public void aLogOverTheTopDependsOnItsKind(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree();
			s.set(3, 6, 3, Blocks.BIRCH_LOG);
			assertVanilla(helper, s, base, "a birch log over the top");
		});
		scene(helper, s -> {
			BlockPos base = s.tree();
			s.set(3, 6, 3, WindfallScene.LOG);
			TreeScan.Trunk taller = TreeScan.scan(s.level, base, Undercut.rules());
			helper.assertTrue(taller != null && taller.length() == 6, "an oak log over it makes the trunk six logs: " + taller);
		});
		helper.succeed();
	}

	/** Two trees that touch (the second column next to the first, also on a diagonal) are chopped as usual. */
	@GameTest(skyAccess = true, padding = 4)
	public void twoTouchingTreesAreChoppedAsUsual(GameTestHelper helper) {
		for (int dx = -1; dx <= 1; dx++) {
			for (int dz = -1; dz <= 1; dz++) {
				if (dx == 0 && dz == 0) continue;
				int x = dx;
				int z = dz;
				scene(helper, s -> {
					BlockPos base = s.tree();
					s.tree(3 + x, 3 + z, 5);
					assertVanilla(helper, s, base, "a second tree at " + x + " " + z);
				});
			}
		}
		helper.succeed();
	}

	/** Two trees two blocks apart (not touching) are two trees: each is felled alone. */
	@GameTest(skyAccess = true, padding = 4)
	public void treesApartAreEachFelled(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree();
			s.tree(3, 6, 5);
			s.stand(3.5, 7.5);
			assertTaken(helper, s, base, "the first of two");
		});
		helper.succeed();
	}

	/** Eight natural leaves are a crown, seven are not; eight persistent ones (placed by a player) are not either. */
	@GameTest(skyAccess = true, padding = 4)
	public void theCrownNeedsEightNaturalLeaves(GameTestHelper helper) {
		scene(helper, s -> assertVanilla(helper, s, s.tree(3, 3, 5, 7, false), "seven natural leaves"));
		scene(helper, s -> assertTaken(helper, s, s.tree(3, 3, 5, 8, false), "eight natural leaves"));
		scene(helper, s -> assertVanilla(helper, s, s.tree(3, 3, 5, 8, true), "eight persistent leaves"));
		scene(helper, s -> {
			BlockPos base = s.tree(3, 3, 5, 8, false);
			// Two leaves of the ring are a player's: six natural leaves are left
			s.set(2, 5, 2, WindfallScene.LEAF.setValue(LeavesBlock.PERSISTENT, true));
			s.set(2, 5, 3, WindfallScene.LEAF.setValue(LeavesBlock.PERSISTENT, true));
			helper.assertValueEqual(s.leaves(), 8, Component.literal("still eight leaf blocks"));
			assertVanilla(helper, s, base, "six natural leaves and two persistent ones");
		});
		scene(helper, s -> {
			BlockPos base = s.tree(3, 3, 5, 8, true);
			// One natural leaf over seven persistent ones is not a crown either; eight natural ones among them would be
			s.set(2, 5, 2, WindfallScene.LEAF);
			assertVanilla(helper, s, base, "one natural leaf");
		});
		helper.succeed();
	}

	/** Leaves count within two blocks of the column, no farther. */
	@GameTest(skyAccess = true, padding = 4)
	public void theCrownIsWithinTwoBlocks(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree(3, 3, 5, 0, false);
			// Eight leaves in the ring two blocks out (x 1 to 5, z 1 to 5): inside
			int[][] ring = {{1, 3}, {5, 3}, {3, 1}, {3, 5}, {1, 1}, {5, 5}, {1, 5}, {5, 1}};
			for (int[] cell : ring) s.set(cell[0], 5, cell[1], WindfallScene.LEAF);
			assertTaken(helper, s, base, "leaves two blocks out");
		});
		scene(helper, s -> {
			BlockPos base = s.tree(3, 3, 5, 0, false);
			// ...and the ring three out (x 0 to 6): outside
			int[][] ring = {{0, 3}, {6, 3}, {3, 0}, {3, 6}, {0, 0}, {6, 6}, {0, 6}, {6, 0}};
			for (int[] cell : ring) s.set(cell[0], 5, cell[1], WindfallScene.LEAF);
			assertVanilla(helper, s, base, "leaves three blocks out");
		});
		scene(helper, s -> {
			BlockPos base = s.tree(3, 3, 5, 0, false);
			// Leaves two blocks above the top log and two below the stump's height count as well
			for (int[] cell : new int[][] {{2, 7, 2}, {4, 7, 4}, {3, 7, 2}, {2, 7, 3}, {4, 7, 3}, {3, 7, 4}, {2, 7, 4}, {4, 7, 2}}) {
				s.set(cell[0], cell[1], cell[2], WindfallScene.LEAF);
			}
			assertTaken(helper, s, base, "leaves two blocks above the top log");
		});
		helper.succeed();
	}

	/** A column of four logs is a tree, three is not. */
	@GameTest(skyAccess = true, padding = 4)
	public void theTrunkNeedsFourLogs(GameTestHelper helper) {
		scene(helper, s -> assertVanilla(helper, s, s.tree(3, 3, 3, 8, false), "three logs"));
		scene(helper, s -> {
			BlockPos base = s.tree(3, 3, 4, 8, false);
			assertTaken(helper, s, base, "four logs");
			s.finish();
			helper.assertValueEqual(s.logs(), 4, Component.literal("four logs lie down"));
			for (int x = 4; x <= 7; x++) helper.assertTrue(s.get(x, 1, 3).is(Blocks.OAK_LOG), "log at x " + x);
			helper.assertTrue(s.get(8, 1, 3).isAir(), "and no fifth");
		});
		helper.succeed();
	}

	/** A log a player placed himself (the ring of PlacedBlocks, 0.2.10) is no tree: the break is vanilla; a natural column falls. */
	@GameTest(skyAccess = true, padding = 4)
	public void aPlacedLogIsNoTree(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree(3, 3, 5, 8, false);
			PlacedBlocks.placed(s.player(), s.level, base.above(2));
			try {
				helper.assertTrue(TreeScan.scan(s.level, base, Undercut.rules()) == null, "a log of the ring in the column: no tree");
				assertVanilla(helper, s, base, "a placed log in the column");
			} finally {
				PlacedBlocks.forget(s.level, base.above(2));
			}
		});
		scene(helper, s -> {
			BlockPos base = s.tree(3, 3, 5, 8, false);
			helper.assertTrue(TreeScan.scan(s.level, base, Undercut.rules()) != null, "the same tree without the ring is one");
		});
		helper.succeed();
	}

	/** Forty logs are a tree, forty-one are chopped as usual with no pause. */
	@GameTest(skyAccess = true, padding = 4)
	public void aTrunkOfMoreThanFortyLogsIsChoppedAsUsual(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree(3, 3, 40, 8, false);
			helper.assertTrue(TreeScan.scan(s.level, base, Undercut.rules()) != null, "forty logs are a tree");
			s.set(3, 41, 3, WindfallScene.LOG);
			helper.assertTrue(TreeScan.scan(s.level, base, Undercut.rules()) == null, "forty-one are not");
			assertVanilla(helper, s, base, "forty-one logs");
			// What the scene cannot clear: the column and the crown over y 12
			for (int y = 2; y <= 41; y++) s.put(3, y, 3, Blocks.AIR);
			for (int dx = -1; dx <= 1; dx++) {
				for (int dz = -1; dz <= 1; dz++) s.put(3 + dx, 40, 3 + dz, Blocks.AIR);
			}
		});
		helper.succeed();
	}

	/** At most two foreign blocks beside the column; the things trees grow among do not count, however many. */
	@GameTest(skyAccess = true, padding = 4)
	public void atMostTwoForeignBlocksBesideTheTrunk(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree();
			s.set(2, 1, 2, Blocks.STONE);
			s.set(4, 2, 4, Blocks.COBBLESTONE);
			assertTaken(helper, s, base, "two foreign blocks");
		});
		scene(helper, s -> {
			BlockPos base = s.tree();
			s.set(2, 1, 2, Blocks.STONE);
			s.set(4, 2, 4, Blocks.COBBLESTONE);
			s.set(3, 3, 4, Blocks.OAK_PLANKS);
			assertVanilla(helper, s, base, "three foreign blocks");
		});
		scene(helper, s -> {
			BlockPos base = s.tree();
			s.put(2, 1, 2, Blocks.POPPY);
			s.put(2, 1, 3, Blocks.SHORT_GRASS);
			s.put(3, 1, 4, Blocks.FERN);
			s.put(4, 1, 4, Blocks.VINE.defaultBlockState().setValue(VineBlock.NORTH, true));
			s.put(2, 1, 4, Blocks.DEAD_BUSH);
			s.put(3, 0, 2, Blocks.MYCELIUM);
			s.put(3, 1, 2, Blocks.RED_MUSHROOM);
			s.put(4, 1, 2, Blocks.SNOW);
			s.put(2, 2, 2, Blocks.OAK_SAPLING);
			s.put(2, 3, 3, Blocks.MOSS_CARPET);
			s.put(2, 2, 4, Blocks.WATER);
			assertTaken(helper, s, base, "flowers, grass, fern, vine, dead bush, mushroom, snow, sapling, moss carpet and water");
		});
		helper.succeed();
	}

	/** The list of the blocks that may stand beside a trunk (the Skript list), as the tag holds it. */
	@GameTest(skyAccess = true, padding = 4)
	public void theNearbyListIsTheSkriptOne(GameTestHelper helper) {
		for (Block allowed : List.of(Blocks.GRASS_BLOCK, Blocks.DIRT, Blocks.COARSE_DIRT, Blocks.PODZOL, Blocks.ROOTED_DIRT, Blocks.MYCELIUM, Blocks.MUD,
			Blocks.MOSS_BLOCK, Blocks.SAND, Blocks.RED_SAND, Blocks.SHORT_GRASS, Blocks.TALL_GRASS, Blocks.FERN, Blocks.LARGE_FERN, Blocks.VINE, Blocks.CAVE_VINES,
			Blocks.CAVE_VINES_PLANT, Blocks.MOSS_CARPET, Blocks.SNOW, Blocks.SNOW_BLOCK, Blocks.DEAD_BUSH, Blocks.BROWN_MUSHROOM, Blocks.RED_MUSHROOM,
			Blocks.SUGAR_CANE, Blocks.LILY_PAD, Blocks.SEAGRASS, Blocks.TALL_SEAGRASS, Blocks.OAK_LEAVES, Blocks.OAK_LOG, Blocks.OAK_SAPLING, Blocks.POPPY,
			Blocks.DANDELION, Blocks.BLUE_ORCHID, Blocks.ALLIUM, Blocks.AZURE_BLUET, Blocks.RED_TULIP, Blocks.OXEYE_DAISY, Blocks.CORNFLOWER,
			Blocks.LILY_OF_THE_VALLEY, Blocks.SUNFLOWER, Blocks.LILAC, Blocks.ROSE_BUSH, Blocks.PEONY, Blocks.CHERRY_LEAVES, Blocks.AZALEA_LEAVES)) {
			helper.assertTrue(allowed.defaultBlockState().is(TreeScan.NEARBY), allowed + " is not on the nearby list");
		}
		for (Block foreign : List.of(Blocks.STONE, Blocks.COBBLESTONE, Blocks.OAK_PLANKS, Blocks.TORCH, Blocks.COBWEB, Blocks.GLASS, Blocks.CHEST, Blocks.COCOA,
			Blocks.BEE_NEST, Blocks.OAK_FENCE, Blocks.DIAMOND_BLOCK, Blocks.OAK_SLAB, Blocks.POWDER_SNOW, Blocks.CACTUS, Blocks.PUMPKIN, Blocks.GRAVEL,
			Blocks.DIRT_PATH, Blocks.FARMLAND)) {
			helper.assertFalse(foreign.defaultBlockState().is(TreeScan.NEARBY), foreign + " is on the nearby list");
		}
		helper.succeed();
	}

	/** A stripped log, a log on its side and a column that changes kind are no natural trunk. */
	@GameTest(skyAccess = true, padding = 4)
	public void onlyAnUprightNaturalLogIsATrunk(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree(3, 3, 5, 8, false, Blocks.STRIPPED_OAK_LOG.defaultBlockState());
			helper.assertTrue(TreeScan.scan(s.level, base, Undercut.rules()) == null, "a stripped trunk is not a tree");
			s.owner.sent();
			helper.assertTrue(s.chop(base), "and is chopped as usual");
			helper.assertValueEqual(Undercut.pending(), 0, Component.literal("no fall"));
		});
		scene(helper, s -> {
			BlockPos base = s.tree();
			helper.assertTrue(TreeScan.scan(s.level, base, Undercut.rules()) != null, "an oak of five");
			s.set(3, 1, 3, WindfallScene.LOG.setValue(RotatedPillarBlock.AXIS, Direction.Axis.X));
			helper.assertTrue(TreeScan.scan(s.level, base, Undercut.rules()) == null, "a bottom log on its side is not a trunk");
		});
		scene(helper, s -> {
			BlockPos base = s.tree();
			s.set(3, 4, 3, WindfallScene.LOG.setValue(RotatedPillarBlock.AXIS, Direction.Axis.Z));
			helper.assertTrue(TreeScan.scan(s.level, base, Undercut.rules()) == null, "a log on its side in the column ends the column at three logs, and is a log beside it");
		});
		scene(helper, s -> {
			BlockPos base = s.tree(3, 3, 5, 8, false, Blocks.BIRCH_LOG.defaultBlockState());
			TreeScan.Trunk birch = TreeScan.scan(s.level, base, Undercut.rules());
			helper.assertTrue(birch != null && birch.length() == 5 && birch.log() == Blocks.BIRCH_LOG, "a birch is a tree as well");
		});
		scene(helper, s -> {
			BlockPos base = s.tree();
			s.set(3, 3, 3, Blocks.BIRCH_LOG);
			helper.assertTrue(TreeScan.scan(s.level, base, Undercut.rules()) == null, "two kinds of log in a column: two logs of oak, then a birch log: too short");
		});
		helper.succeed();
	}

	/** Natural ground under the stump: dirt, grass, coarse dirt, podzol, rooted dirt, mycelium, mud, moss, sand, red sand; not stone, gravel, planks. */
	@GameTest(skyAccess = true, padding = 4)
	public void theStumpNeedsNaturalGround(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree();
			for (Block ground : List.of(Blocks.GRASS_BLOCK, Blocks.DIRT, Blocks.COARSE_DIRT, Blocks.PODZOL, Blocks.ROOTED_DIRT, Blocks.MYCELIUM, Blocks.MUD,
				Blocks.MOSS_BLOCK, Blocks.SAND, Blocks.RED_SAND)) {
				s.put(3, 0, 3, ground);
				helper.assertTrue(TreeScan.scan(s.level, base, Undercut.rules()) != null, ground + " is natural ground");
			}
			for (Block ground : List.of(Blocks.STONE, Blocks.GRAVEL, Blocks.OAK_PLANKS, Blocks.NETHERRACK, Blocks.CLAY, Blocks.GLASS, Blocks.AIR, Blocks.DIRT_PATH,
				Blocks.FARMLAND, Blocks.SUSPICIOUS_SAND)) {
				s.put(3, 0, 3, ground);
				helper.assertTrue(TreeScan.scan(s.level, base, Undercut.rules()) == null, ground + " is no natural ground");
			}
		});
		helper.succeed();
	}

	// ----- The gates

	/** The pause: a second tree right after the first is chopped as usual, and the first one's pause runs on; once it is over the next falls. */
	@GameTest(skyAccess = true, padding = 4)
	public void thePauseHoldsTheNextTree(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos first = s.tree();
			assertTaken(helper, s, first, "the first tree");
			int left = CooldownService.remainingTicks(s.player(), UNDERCUT);
			BlockPos second = s.tree(3, 7, 5);
			s.stand(3.5, 8.5);
			assertVanilla(helper, s, second, "the second tree inside the pause");
			helper.assertValueEqual(CooldownService.remainingTicks(s.player(), UNDERCUT), left, Component.literal("the first pause runs on"));
			s.finish();
			s.clear();
			s.sweepItems();
			CooldownService.resetAll(s.player());
			ManaService.fill(s.player());
			s.stand(0.5, 3.5);
			assertTaken(helper, s, s.tree(), "a tree once the pause is over");
		});
		helper.succeed();
	}

	/** The price is 2 Ether: with 1.99 the break is vanilla and nothing is said, with exactly 2 the tree falls and the flask is empty. */
	@GameTest(skyAccess = true, padding = 4)
	public void theEtherMustHoldThePrice(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree();
			ManaService.set(s.player(), 199);
			assertVanilla(helper, s, base, "1.99 Ether");
		});
		scene(helper, s -> {
			BlockPos base = s.tree();
			ManaService.set(s.player(), 0);
			assertVanilla(helper, s, base, "an empty flask");
		});
		scene(helper, s -> {
			BlockPos base = s.tree();
			ManaService.set(s.player(), 200);
			assertTaken(helper, s, base, "exactly the price");
			helper.assertValueEqual(ManaService.centi(s.player()), 0, Component.literal("the flask is empty"));
		});
		helper.succeed();
	}

	/**
	 * The remainder rule of the work class is the dispatcher's: with a ready event power in the loadout (the Железное Сердце at
	 * stage 2 has the Заслон, 14 Ether, cut to the reserve of 10) a work power may not take the Ether under what that event
	 * needs, so only a full flask lets the tree fall.
	 */
	@GameTest(skyAccess = true, padding = 4)
	public void theRemainderRuleKeepsTheEventsEther(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (WindfallScene s = new WindfallScene(helper)) {
				s.player().setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", s.player().nameAndId(), 2));
				BlockPos base = s.tree();
				ManaService.set(s.player(), 999);
				assertVanilla(helper, s, base, "9.99 Ether with the Заслон to keep");
			}
			try (WindfallScene s = new WindfallScene(helper)) {
				s.player().setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", s.player().nameAndId(), 2));
				BlockPos base = s.tree();
				ManaService.fill(s.player());
				assertTaken(helper, s, base, "a full flask with the Заслон to keep");
			}
		}, "windfall", "iron_heart");
		helper.succeed();
	}

	/**
	 * A break that another mod's claim vetoes is heard before the Подруб acts: the log stands, nothing is paid, no pause starts,
	 * no word is said, no tree falls. Without the claim the same tree falls (so the veto, not a gate, stopped it).
	 */
	@GameTest(skyAccess = true, padding = 4)
	public void aVetoedBreakFellsNothing(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree();
			int ether = ManaService.centi(s.player());
			int falls = Undercut.pending();
			s.owner.sent();
			claimed = base;
			try {
				helper.assertFalse(s.chop(base), "the claim cancels the break");
			} finally {
				claimed = null;
			}
			helper.assertTrue(s.get(3, 1, 3).is(Blocks.OAK_LOG), "the log stands");
			helper.assertValueEqual(logsAt(s, 3, 3, 1, 5), 5, Component.literal("and so does the rest of the column"));
			helper.assertTrue(s.items().isEmpty(), "no item");
			helper.assertValueEqual(ManaService.centi(s.player()), ether, Component.literal("nothing is paid"));
			helper.assertValueEqual(CooldownService.remainingTicks(s.player(), UNDERCUT), 0, Component.literal("no pause starts"));
			helper.assertValueEqual(Undercut.pending(), falls, Component.literal("no tree falls"));
			List<Object> sent = s.owner.sent();
			helper.assertTrue(FallScene.overlays(sent).isEmpty() && creaks(sent).isEmpty(), "no word and no creak");
			assertTaken(helper, s, base, "the same tree without the claim");
		});
		helper.succeed();
	}

	/** The pause is a lock: the memory tier that shortens events does not shorten it. */
	@GameTest(skyAccess = true, padding = 4)
	public void theMemoryTierDoesNotCutThePause(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (WindfallScene s = new WindfallScene(helper)) {
				s.player().setItemSlot(EquipmentSlot.MAINHAND, ManaTestUtil.tiered(helper, "windfall", s.player().nameAndId(), 1, 2));
				ManaService.fill(s.player());
				BlockPos base = s.tree();
				s.owner.sent();
				helper.assertFalse(s.chop(base), "taken");
				helper.assertValueEqual(CooldownService.remainingTicks(s.player(), UNDERCUT), 160, Component.literal("8 s at memory tier 2, not 6"));
			}
		}, "windfall");
		helper.succeed();
	}

	// The world border for the step, put back after
	private static void withBorder(WindfallScene s, double centerX, double centerZ, double size, Runnable body) {
		WorldBorder border = s.level.getWorldBorder();
		double x = border.getCenterX();
		double z = border.getCenterZ();
		double was = border.getSize();
		try {
			border.setCenter(centerX, centerZ);
			border.setSize(size);
			body.run();
		} finally {
			border.setSize(was);
			border.setCenter(x, z);
		}
	}

	/** A column outside the world border is not the owner's to touch: the break is vanilla. */
	@GameTest(skyAccess = true, padding = 4)
	public void aColumnOutsideTheBorderIsChoppedAsUsual(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree();
			withBorder(s, base.getX() + 200.5, base.getZ() + 0.5, 100.0, () -> {
				helper.assertFalse(s.level.getWorldBorder().isWithinBounds(base), "the stump is outside the border");
				assertVanilla(helper, s, base, "a stump outside the border");
			});
		});
		helper.succeed();
	}

	/** A stump just outside the border with a free line inside it: the owner may not touch the column, so the break is vanilla. */
	@GameTest(skyAccess = true, padding = 4)
	public void aStumpOutsideTheBorderIsChoppedAsUsual(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree();
			// The border runs from one block east of the stump to ten, and from four blocks north of it to five south
			withBorder(s, base.getX() + 5.5, base.getZ() + 0.5, 9.0, () -> {
				helper.assertFalse(s.level.getWorldBorder().isWithinBounds(base), "the stump is outside the border");
				helper.assertTrue(s.level.getWorldBorder().isWithinBounds(base.east(2)), "the cells east of it are inside");
				assertVanilla(helper, s, base, "a stump just outside the border");
			});
		});
		helper.succeed();
	}

	/** Every side of a stump near the border runs out of it: the break is vanilla. */
	@GameTest(skyAccess = true, padding = 4)
	public void noSideInsideTheBorderIsChoppedAsUsual(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree();
			withBorder(s, base.getX() + 0.5, base.getZ() + 0.5, 3.0, () -> {
				helper.assertTrue(s.level.getWorldBorder().isWithinBounds(base), "the stump is inside the border");
				assertVanilla(helper, s, base, "a border round the stump");
			});
		});
		helper.succeed();
	}

	/** The line is looked at cell by cell: where the border cuts the preferred side off, the next free one is used. */
	@GameTest(skyAccess = true, padding = 4)
	public void theBorderTurnsTheTreeAway(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree();
			// The owner stands east of the tree, so the trunk would lie west. A border that ends one block west of the stump cuts west,
			// north-west and south-west off; north runs along the border and is first in the order of a tie
			s.stand(6.5, 3.5);
			withBorder(s, base.getX() + 5.5, base.getZ() + 0.5, 13.0, () -> {
				helper.assertTrue(s.level.getWorldBorder().isWithinBounds(base), "the stump is inside the border");
				Undercut.Plan plan = Undercut.choose(s.level, s.player(), TreeScan.scan(s.level, base, Undercut.rules()));
				helper.assertTrue(plan != null, "a side is free");
				helper.assertValueEqual(plan.side(), Side.NORTH, Component.literal("west is out of the border: the first free side in order"));
			});
			Undercut.Plan plan = Undercut.choose(s.level, s.player(), TreeScan.scan(s.level, base, Undercut.rules()));
			helper.assertValueEqual(plan.side(), Side.WEST, Component.literal("without the border the preferred side is free"));
		});
		helper.succeed();
	}
}
