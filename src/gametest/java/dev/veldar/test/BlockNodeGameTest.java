package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

import com.mojang.authlib.GameProfile;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundLevelEventPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.block.BlockBreaker;
import dev.veldar.block.PlacedBlocks;
import dev.veldar.item.VeldarTags;

/**
 * The block node (0.2.10, BlockBreaker) and the ring of placed blocks (mixin M8): every block goes through the player's own
 * break and is looked at again right before it breaks; a block changed after queuing, one outside the world's limits, a main
 * hand that holds something else, a player too far, one who left or died, each ends in a skip or in the end of the job, and
 * nothing is broken for them; 64 changes a tick for all the jobs together; a break of the node starts no power of its own;
 * the break effect reaches the breaker; the ring keeps 256 per player, looks across players and lets go of a broken block.
 * The jobs are plain plans written here, with creative players and dirt, so only the node is under test.
 */
public class BlockNodeGameTest {
	// AFTER events seen per position, and the positions whose AFTER came while the node was breaking
	private static final Map<BlockPos, Integer> AFTERS = new ConcurrentHashMap<>();
	private static final Set<BlockPos> FROM_NODE = ConcurrentHashMap.newKeySet();

	static {
		PlayerBlockBreakEvents.AFTER.register((level, player, pos, state, blockEntity) -> {
			AFTERS.merge(pos.immutable(), 1, Integer::sum);
			if (BlockBreaker.breaking()) FROM_NODE.add(pos.immutable());
		});
	}

	/** A plan that gives its batches one by one, judges blocks with a function, and remembers what happened. */
	private static final class Recorder implements BlockBreaker.Plan {
		final MinecraftServer server;
		final List<List<BlockBreaker.Target>> batches;
		final Function<BlockBreaker.Target, BlockBreaker.Verdict> judge;
		final Map<Long, Integer> perTick = new TreeMap<>();
		final List<Long> askedAt = new ArrayList<>();
		final List<Long> brokenAt = new ArrayList<>();
		// The blocks the plan was asked about right before breaking (the price of the Сердце жилы is taken there)
		final List<BlockPos> asked = new ArrayList<>();
		// The blocks the plan was told destroyBlock refused after it was asked
		final List<BlockPos> refused = new ArrayList<>();
		BlockBreaker.End ended;
		int next;

		Recorder(MinecraftServer server, List<List<BlockBreaker.Target>> batches, Function<BlockBreaker.Target, BlockBreaker.Verdict> judge) {
			this.server = server;
			this.batches = batches;
			this.judge = judge;
		}

		Recorder(MinecraftServer server, List<BlockBreaker.Target> all) {
			this(server, List.of(all), target -> BlockBreaker.Verdict.BREAK);
		}

		@Override
		public List<BlockBreaker.Target> next(BlockBreaker.Job job) {
			askedAt.add((long) server.getTickCount());
			if (next >= batches.size()) return null;
			List<BlockBreaker.Target> batch = batches.get(next++);
			if (next == batches.size()) job.last();
			return batch;
		}

		@Override
		public BlockBreaker.Verdict before(BlockBreaker.Job job, BlockBreaker.Target target) {
			asked.add(target.pos());
			return judge.apply(target);
		}

		@Override
		public void refused(BlockBreaker.Job job, BlockBreaker.Target target) {
			refused.add(target.pos());
		}

		@Override
		public void broken(BlockBreaker.Job job, BlockBreaker.Target target) {
			perTick.merge((long) server.getTickCount(), 1, Integer::sum);
			brokenAt.add((long) server.getTickCount());
		}

		@Override
		public void ended(BlockBreaker.Job job, BlockBreaker.End how) {
			ended = how;
		}
	}

	// A player with a framed diamond shovel in his main hand: the node asks only for an artifact instance, and a player artifact (not a
	// master) is no stranger to the break gate of StrangerGuard, which the master registry would decide at every tick
	private static FakePlayer digger(GameTestHelper helper, GameType mode) {
		FakePlayer p = TestUtil.fakePlayer(helper, mode);
		p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.framed(helper, Items.DIAMOND_SHOVEL, p.nameAndId()));
		return p;
	}

	private static List<BlockBreaker.Target> targets(BlockScene scene, List<BlockPos> positions) {
		return positions.stream().map(pos -> BlockBreaker.Target.of(scene.level, pos)).toList();
	}

	/** A block changed between queuing and breaking is left as it is; the others of the job break. */
	@GameTest(maxTicks = 20)
	public void aBlockChangedAfterQueuingIsSkipped(GameTestHelper helper) {
		BlockScene scene = new BlockScene(helper);
		FakePlayer p = digger(helper, GameType.CREATIVE);
		List<BlockPos> row = scene.line(1, 2, 5, Direction.EAST, 3, Blocks.DIRT);
		List<BlockBreaker.Target> queued = targets(scene, row);
		scene.setAbs(row.get(1), Blocks.STONE.defaultBlockState());
		Recorder plan = new Recorder(helper.getLevel().getServer(), queued);
		BlockBreaker.Job job = BlockBreaker.submit(p, BlockScene.instance(p.getMainHandItem()), 0, 1, plan);
		helper.runAfterDelay(3, () -> {
			try {
				helper.assertTrue(scene.air(row.get(0)) && scene.air(row.get(2)), "the two unchanged blocks broke");
				helper.assertTrue(scene.is(row.get(1), Blocks.STONE), "the changed block stayed: " + scene.at(row.get(1)));
				helper.assertValueEqual(job.broken(), 2, Component.literal("broken"));
				helper.assertValueEqual(job.skipped(), 1, Component.literal("skipped"));
				helper.assertValueEqual(plan.asked.size(), 2, Component.literal("the plan was asked about the two that passed the looks, not the changed one"));
				helper.assertValueEqual(plan.ended, BlockBreaker.End.DONE, Component.literal("the job ended by itself"));
				helper.assertValueEqual(BlockBreaker.jobsOf(p).size(), 0, Component.literal("and left the queue"));
			} finally {
				scene.close();
				ManaTestUtil.done(p);
			}
			helper.succeed();
		});
	}

	/**
	 * A block the world does not let the player act on (outside the world border: ServerLevel.mayInteract, which destroyBlock does not
	 * ask) is skipped. In the End, with the border closed round the first block for the one pass of the job, run by hand, and put back
	 * in the same step.
	 */
	@GameTest
	public void aBlockOutsideTheWorldBorderIsSkipped(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		ServerLevel end = server.getLevel(Level.END);
		helper.assertTrue(end != null, "the end exists");
		NameAndId who = TestUtil.player();
		FakePlayer p = FakePlayer.get(end, new GameProfile(who.id(), who.name()));
		p.setGameMode(GameType.CREATIVE);
		BlockPos base = new BlockPos(740, 99, 740);
		p.snapTo(base.getX() + 0.5, base.getY() + 1.0, base.getZ() + 0.5);
		p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.framed(helper, Items.DIAMOND_SHOVEL, who));
		int chunkX = base.getX() >> 4;
		int chunkZ = base.getZ() >> 4;
		end.getChunk(chunkX, chunkZ);
		end.setChunkForced(chunkX, chunkZ, true);
		BlockPos inside = base.east();
		BlockPos outside = base.east(6);
		BlockState insideBefore = end.getBlockState(inside);
		BlockState outsideBefore = end.getBlockState(outside);
		WorldBorder border = end.getWorldBorder();
		double centerX = border.getCenterX();
		double centerZ = border.getCenterZ();
		double size = border.getSize();
		boolean insideGone;
		boolean outsideStands;
		BlockBreaker.Job job;
		try {
			end.setBlock(inside, Blocks.DIRT.defaultBlockState(), Block.UPDATE_CLIENTS);
			end.setBlock(outside, Blocks.DIRT.defaultBlockState(), Block.UPDATE_CLIENTS);
			// x from 740 to 743, z from 739 to 742: the first block is in, the second is not
			border.setCenter(base.getX() + 2, base.getZ() + 1);
			border.setSize(4);
			job = BlockBreaker.submit(p, BlockScene.instance(p.getMainHandItem()), 0, 1,
				BlockBreaker.Plan.of(List.of(BlockBreaker.Target.of(end, inside), BlockBreaker.Target.of(end, outside))));
			BlockBreaker.runPasses(List.of(p), 1);
			insideGone = end.getBlockState(inside).isAir();
			outsideStands = end.getBlockState(outside).is(Blocks.DIRT);
		} finally {
			border.setCenter(centerX, centerZ);
			border.setSize(size);
			end.setBlock(inside, insideBefore, Block.UPDATE_CLIENTS);
			end.setBlock(outside, outsideBefore, Block.UPDATE_CLIENTS);
			end.setChunkForced(chunkX, chunkZ, false);
			ManaTestUtil.done(p);
		}
		helper.assertTrue(insideGone, "the block inside the border broke");
		helper.assertTrue(outsideStands, "the block outside it stayed");
		helper.assertValueEqual(job.broken(), 1, Component.literal("broken"));
		helper.assertValueEqual(job.skipped(), 1, Component.literal("skipped"));
		helper.assertValueEqual(border.getSize(), size, Component.literal("the border is back"));
		helper.succeed();
	}

	/**
	 * A break the world's BEFORE listeners refuse (a claim mod) is skipped, not broken: the plan was asked about the block (a price may have
	 * been taken there) and is told that it did not break, so that it can give the price back; the others of the job break.
	 */
	@GameTest(maxTicks = 20)
	public void aRefusedBreakIsSkippedAndTheJobIsTold(GameTestHelper helper) {
		BlockScene scene = new BlockScene(helper);
		FakePlayer p = digger(helper, GameType.CREATIVE);
		List<BlockPos> row = scene.line(1, 2, 5, Direction.EAST, 3, Blocks.DIRT);
		scene.refuse(row.get(1));
		Recorder plan = new Recorder(helper.getLevel().getServer(), targets(scene, row));
		BlockBreaker.Job job = BlockBreaker.submit(p, BlockScene.instance(p.getMainHandItem()), 0, 1, plan);
		helper.runAfterDelay(3, () -> {
			try {
				helper.assertTrue(scene.air(row.get(0)) && scene.air(row.get(2)), "the two allowed blocks broke");
				helper.assertTrue(scene.is(row.get(1), Blocks.DIRT), "the refused block stands");
				helper.assertValueEqual(plan.asked.size(), 3, Component.literal("the plan was asked about all three (they passed the looks)"));
				helper.assertValueEqual(plan.refused, List.of(row.get(1)), Component.literal("and was told which one did not break"));
				helper.assertValueEqual(job.broken(), 2, Component.literal("broken"));
				helper.assertValueEqual(job.skipped(), 1, Component.literal("skipped"));
				helper.assertValueEqual(plan.ended, BlockBreaker.End.DONE, Component.literal("the job went on to its end"));
			} finally {
				scene.close();
				ManaTestUtil.done(p);
			}
			helper.succeed();
		});
	}

	/**
	 * A player who goes to another world with a job waiting ends it: the plan hears GONE, is never asked about a block, and nothing is
	 * broken, in the world he left or in the one he came to at the same coordinates.
	 */
	@GameTest(maxTicks = 20)
	public void aPlayerWhoChangesWorldEndsTheJob(GameTestHelper helper) {
		BlockScene scene = new BlockScene(helper);
		MinecraftServer server = helper.getLevel().getServer();
		ServerLevel nether = server.getLevel(Level.NETHER);
		helper.assertTrue(nether != null, "the test world has a Nether");
		TestUtil.Connected c = TestUtil.connect(helper);
		ServerPlayer p = c.player();
		p.setGameMode(GameType.CREATIVE);
		p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.framed(helper, Items.DIAMOND_SHOVEL, p.nameAndId()));
		List<BlockPos> row = scene.line(1, 2, 5, Direction.EAST, 3, Blocks.DIRT);
		Recorder plan = new Recorder(server, targets(scene, row));
		BlockBreaker.Job job = BlockBreaker.submit(p, BlockScene.instance(p.getMainHandItem()), 0, 1, plan);
		Vec3 at = p.position();
		BlockState netherBefore = nether.getBlockState(row.get(1));
		try {
			p.teleportTo(nether, at.x, at.y, at.z, Set.of(), p.getYRot(), p.getXRot(), true);
			helper.assertTrue(p.level() == nether, "now in the Nether");
			BlockBreaker.runPasses(List.of(p), 1);
			helper.assertValueEqual(scene.count(row, Blocks.DIRT), 3, Component.literal("the blocks he left stand"));
			helper.assertValueEqual(nether.getBlockState(row.get(1)), netherBefore, Component.literal("and the Nether is as it was at the same place"));
			helper.assertValueEqual(plan.asked, List.of(), Component.literal("the plan was not asked about any block"));
			helper.assertValueEqual(plan.ended, BlockBreaker.End.GONE, Component.literal("the job ended GONE"));
			helper.assertTrue(job.over() && BlockBreaker.jobsOf(p).isEmpty(), "and left the queue");
		} finally {
			p.teleportTo(helper.getLevel(), at.x, at.y, at.z, Set.of(), p.getYRot(), p.getXRot(), true);
			scene.close();
			c.leave();
		}
		helper.succeed();
	}

	/**
	 * A block in a chunk that is not loaded is skipped and its chunk is not loaded for it (the look at the block would load, and even
	 * generate, the chunk): in the End, far from anything, 16 blocks from the player and so within his reach; the job is run by hand.
	 */
	@GameTest
	public void aBlockInAnUnloadedChunkIsSkippedAndNotLoaded(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		ServerLevel end = server.getLevel(Level.END);
		helper.assertTrue(end != null, "the end exists");
		NameAndId who = TestUtil.player();
		FakePlayer p = FakePlayer.get(end, new GameProfile(who.id(), who.name()));
		p.setGameMode(GameType.CREATIVE);
		BlockPos base = new BlockPos(-5000, 80, -5000);
		p.snapTo(base.getX() + 0.5, base.getY(), base.getZ() + 0.5);
		p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.framed(helper, Items.DIAMOND_SHOVEL, who));
		BlockPos target = base.east(16);
		helper.assertFalse(end.hasChunkAt(target), "the target's chunk is not loaded to begin with");
		try {
			// The state is made up: reading it from the world would load the chunk
			BlockBreaker.Job job = BlockBreaker.submit(p, BlockScene.instance(p.getMainHandItem()), 0, 1,
				BlockBreaker.Plan.of(List.of(new BlockBreaker.Target(target, Blocks.END_STONE.defaultBlockState()))));
			BlockBreaker.runPasses(List.of(p), 1);
			boolean loaded = end.hasChunkAt(target);
			helper.assertFalse(loaded, "the chunk is still not loaded: the node did not look into it");
			helper.assertValueEqual(job.skipped(), 1, Component.literal("skipped"));
			helper.assertValueEqual(job.broken(), 0, Component.literal("broken"));
		} finally {
			ManaTestUtil.done(p);
		}
		helper.succeed();
	}

	/** The player's other looks: the main hand holds another item, the player is more than 32 blocks away, he may not act there. */
	@GameTest(maxTicks = 20)
	public void theOtherLooksSkipABlock(GameTestHelper helper) {
		BlockScene scene = new BlockScene(helper);
		// Another item in the main hand: the job was made for the master in it
		FakePlayer swapper = digger(helper, GameType.CREATIVE);
		List<BlockPos> a = scene.line(1, 2, 1, Direction.EAST, 2, Blocks.DIRT);
		Recorder swappedPlan = new Recorder(helper.getLevel().getServer(), targets(scene, a));
		BlockBreaker.Job swapped = BlockBreaker.submit(swapper, BlockScene.instance(swapper.getMainHandItem()), 0, 1, swappedPlan);
		swapper.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.DIAMOND_SHOVEL));
		// Far away: 40 blocks off
		FakePlayer far = digger(helper, GameType.CREATIVE);
		List<BlockPos> b = scene.line(1, 2, 3, Direction.EAST, 2, Blocks.DIRT);
		far.snapTo(far.getX() + 40.0, far.getY(), far.getZ());
		Recorder distantPlan = new Recorder(helper.getLevel().getServer(), targets(scene, b));
		BlockBreaker.Job distant = BlockBreaker.submit(far, BlockScene.instance(far.getMainHandItem()), 0, 1, distantPlan);
		// An adventure player may not break what the item does not name (Player.blockActionRestricted)
		FakePlayer wanderer = digger(helper, GameType.ADVENTURE);
		List<BlockPos> c = scene.line(1, 2, 5, Direction.EAST, 2, Blocks.DIRT);
		Recorder restrictedPlan = new Recorder(helper.getLevel().getServer(), targets(scene, c));
		BlockBreaker.Job restricted = BlockBreaker.submit(wanderer, BlockScene.instance(wanderer.getMainHandItem()), 0, 1, restrictedPlan);
		// Control: an ordinary creative player breaks his
		FakePlayer plain = digger(helper, GameType.CREATIVE);
		List<BlockPos> d = scene.line(1, 2, 7, Direction.EAST, 2, Blocks.DIRT);
		Recorder controlPlan = new Recorder(helper.getLevel().getServer(), targets(scene, d));
		BlockBreaker.Job control = BlockBreaker.submit(plain, BlockScene.instance(plain.getMainHandItem()), 0, 1, controlPlan);
		helper.runAfterDelay(3, () -> {
			try {
				helper.assertValueEqual(scene.count(a, Blocks.DIRT), 2, Component.literal("a hand that changed: nothing broke"));
				helper.assertValueEqual(swapped.broken(), 0, Component.literal("swapped broken"));
				helper.assertValueEqual(swappedPlan.asked, List.of(), Component.literal("and the plan was not asked about them (a price would be taken there)"));
				helper.assertValueEqual(scene.count(b, Blocks.DIRT), 2, Component.literal("40 blocks away: nothing broke"));
				helper.assertValueEqual(distant.broken(), 0, Component.literal("distant broken"));
				helper.assertValueEqual(distantPlan.asked, List.of(), Component.literal("the distant plan was not asked"));
				helper.assertValueEqual(scene.count(c, Blocks.DIRT), 2, Component.literal("adventure: nothing broke"));
				helper.assertValueEqual(restricted.broken(), 0, Component.literal("restricted broken"));
				helper.assertValueEqual(restrictedPlan.asked, List.of(), Component.literal("the restricted plan was not asked: nothing is paid for a block he may not break"));
				helper.assertValueEqual(scene.count(d, Blocks.DIRT), 0, Component.literal("control: both broke"));
				helper.assertValueEqual(control.broken(), 2, Component.literal("control broken"));
				helper.assertValueEqual(controlPlan.asked.size(), 2, Component.literal("and the control plan was asked about both"));
			} finally {
				scene.close();
				for (FakePlayer p : List.of(swapper, far, wanderer, plain)) ManaTestUtil.done(p);
			}
			helper.succeed();
		});
	}

	/**
	 * A dead player and a player who left end their jobs and nothing is broken for them; the plan is told the job ended GONE. The
	 * leaver's job ends at once (the leave hook), the dead one's at the next pass.
	 */
	@GameTest(maxTicks = 20)
	public void aPlayerWhoLeftOrDiedEndsTheJob(GameTestHelper helper) {
		BlockScene scene = new BlockScene(helper);
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.Connected leaver = TestUtil.connect(helper);
		leaver.player().setGameMode(GameType.CREATIVE);
		leaver.player().setItemSlot(EquipmentSlot.MAINHAND, TestUtil.framed(helper, Items.DIAMOND_SHOVEL, leaver.player().nameAndId()));
		List<BlockPos> a = scene.line(1, 2, 5, Direction.EAST, 2, Blocks.DIRT);
		Recorder left = new Recorder(server, targets(scene, a));
		BlockBreaker.Job leaving = BlockBreaker.submit(leaver.player(), BlockScene.instance(leaver.player().getMainHandItem()), 1, 1, left);
		leaver.leave();
		helper.assertValueEqual(left.ended, BlockBreaker.End.GONE, Component.literal("told at once that the job is over"));
		helper.assertTrue(leaving.over(), "the job is over");

		FakePlayer dead = digger(helper, GameType.SURVIVAL);
		List<BlockPos> b = scene.line(1, 2, 3, Direction.EAST, 2, Blocks.DIRT);
		Recorder died = new Recorder(server, targets(scene, b));
		BlockBreaker.Job dying = BlockBreaker.submit(dead, BlockScene.instance(dead.getMainHandItem()), 0, 1, died);
		float health = dead.getHealth();
		dead.setHealth(0.0F);
		helper.runAfterDelay(3, () -> {
			try {
				helper.assertValueEqual(scene.count(a, Blocks.DIRT), 2, Component.literal("the leaver's blocks stand"));
				helper.assertValueEqual(scene.count(b, Blocks.DIRT), 2, Component.literal("the dead one's blocks stand"));
				helper.assertValueEqual(died.ended, BlockBreaker.End.GONE, Component.literal("the dead one's job ended GONE"));
				helper.assertTrue(dying.over(), "and is over");
			} finally {
				dead.setHealth(health);
				scene.close();
				ManaTestUtil.done(dead);
			}
			helper.succeed();
		});
	}

	/**
	 * The budget, exactly (the passes of two players' jobs run by hand, alone): 64 blocks a pass for both together, the first job
	 * first. Player A has 150 blocks, player B 50: A takes 64, 64 and 22; B gets nothing in the first two passes, 42 in the third
	 * (what A left) and its last 8 in the fourth.
	 */
	@GameTest
	public void theBudgetIsExactAndSharedByPlayers(GameTestHelper helper) {
		BlockScene scene = new BlockScene(helper);
		MinecraftServer server = helper.getLevel().getServer();
		FakePlayer a = digger(helper, GameType.CREATIVE);
		FakePlayer b = digger(helper, GameType.CREATIVE);
		try {
			List<BlockPos> big = scene.cube(0, 1, 0, 5, 6, 5, Blocks.DIRT);
			List<BlockPos> small = scene.cube(5, 1, 0, 2, 5, 5, Blocks.DIRT);
			Recorder first = new Recorder(server, targets(scene, big));
			Recorder second = new Recorder(server, targets(scene, small));
			BlockBreaker.submit(a, BlockScene.instance(a.getMainHandItem()), 0, 1, first);
			BlockBreaker.submit(b, BlockScene.instance(b.getMainHandItem()), 0, 1, second);
			int[][] left = {{86, 50, 64}, {22, 50, 64}, {0, 8, 64}, {0, 0, 8}};
			for (int pass = 0; pass < left.length; pass++) {
				BlockBreaker.runPasses(List.of(a, b), 1);
				helper.assertValueEqual(scene.count(big, Blocks.DIRT), left[pass][0], Component.literal("A's blocks left after pass " + (pass + 1)));
				helper.assertValueEqual(scene.count(small, Blocks.DIRT), left[pass][1], Component.literal("B's blocks left after pass " + (pass + 1)));
				helper.assertValueEqual(BlockBreaker.brokenThisPass(), left[pass][2], Component.literal("blocks broken in pass " + (pass + 1)));
			}
			helper.assertValueEqual(first.ended, BlockBreaker.End.DONE, Component.literal("A's job ended"));
			helper.assertValueEqual(second.ended, BlockBreaker.End.DONE, Component.literal("and B's"));
		} finally {
			scene.close();
			ManaTestUtil.done(a);
			ManaTestUtil.done(b);
		}
		helper.succeed();
	}

	/**
	 * A block broken by the node fires PlayerBlockBreakEvents.AFTER like any other, with BlockBreaker.breaking() true (so the powers
	 * that react to AFTER stay out of it); the player's own break fires it with breaking() false. Each position gets exactly one event.
	 */
	@GameTest(maxTicks = 20)
	public void aBreakOfTheNodeIsMarkedAndFiresOnce(GameTestHelper helper) {
		BlockScene scene = new BlockScene(helper);
		FakePlayer p = digger(helper, GameType.CREATIVE);
		List<BlockPos> row = scene.line(1, 2, 5, Direction.EAST, 4, Blocks.DIRT);
		BlockPos own = row.getFirst();
		List<BlockPos> byNode = row.subList(1, 4);
		for (BlockPos pos : row) {
			AFTERS.remove(pos);
			FROM_NODE.remove(pos);
		}
		helper.assertTrue(p.gameMode.destroyBlock(own), "the player breaks his own");
		BlockBreaker.submit(p, BlockScene.instance(p.getMainHandItem()), 0, 1, BlockBreaker.Plan.of(targets(scene, byNode)));
		helper.runAfterDelay(3, () -> {
			try {
				for (BlockPos pos : row) helper.assertValueEqual(AFTERS.get(pos), 1, Component.literal("one AFTER at " + pos));
				helper.assertFalse(FROM_NODE.contains(own), "the player's own break was no break of the node");
				for (BlockPos pos : byNode) helper.assertTrue(FROM_NODE.contains(pos), "the node's break is marked at " + pos);
				helper.assertFalse(BlockBreaker.breaking(), "and the mark is off outside the node");
			} finally {
				row.forEach(pos -> {
					AFTERS.remove(pos);
					FROM_NODE.remove(pos);
				});
				scene.close();
				ManaTestUtil.done(p);
			}
			helper.succeed();
		});
	}

	/**
	 * Vanilla's break effect (level event 2001 with the block's state id) leaves the breaker out because his client broke the block
	 * itself; the node's blocks he never saw break, so it sends him the effect: the node's break reaches his channel, his own does not.
	 */
	@GameTest(maxTicks = 20)
	public void theBreakEffectReachesTheBreaker(GameTestHelper helper) {
		BlockScene scene = new BlockScene(helper);
		TestUtil.Connected c = TestUtil.connect(helper);
		ServerPlayer p = c.player();
		p.setGameMode(GameType.SURVIVAL);
		p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.framed(helper, Items.DIAMOND_SHOVEL, p.nameAndId()));
		List<BlockPos> row = scene.line(1, 2, 5, Direction.EAST, 2, Blocks.DIRT);
		c.sent();
		helper.assertTrue(p.gameMode.destroyBlock(row.get(0)), "his own break");
		List<ClientboundLevelEventPacket> own = TestUtil.Connected.only(c.sent(), ClientboundLevelEventPacket.class).stream()
			.filter(event -> event.getPos().equals(row.get(0))).toList();
		helper.assertValueEqual(own.size(), 0, Component.literal("vanilla leaves the breaker out of the effect of his own break"));
		BlockBreaker.submit(p, BlockScene.instance(p.getMainHandItem()), 0, 1, BlockBreaker.Plan.of(targets(scene, List.of(row.get(1)))));
		helper.runAfterDelay(3, () -> {
			try {
				// The breaks of other tests near enough reach this channel too: only this block's
				List<ClientboundLevelEventPacket> events = TestUtil.Connected.only(c.sent(), ClientboundLevelEventPacket.class).stream()
					.filter(event -> event.getPos().equals(row.get(1))).toList();
				helper.assertValueEqual(events.size(), 1, Component.literal("one effect for the node's block"));
				helper.assertValueEqual(events.getFirst().getType(), 2001, Component.literal("a block break event"));
				helper.assertValueEqual(events.getFirst().getPos(), row.get(1), Component.literal("at the block"));
				helper.assertValueEqual(events.getFirst().getData(), Block.getId(Blocks.DIRT.defaultBlockState()), Component.literal("with its state"));
			} finally {
				scene.close();
				c.leave();
			}
			helper.succeed();
		});
	}

	/**
	 * The plan's own words: a period spaces the batches that many ticks apart, SKIP leaves a block alone (and counts it skipped), STOP
	 * ends the job at that block with the rest dropped, and the delay holds the first batch back.
	 */
	@GameTest(maxTicks = 40)
	public void thePlanDecidesWhenAndWhat(GameTestHelper helper) {
		BlockScene scene = new BlockScene(helper);
		MinecraftServer server = helper.getLevel().getServer();
		FakePlayer p = digger(helper, GameType.CREATIVE);
		List<BlockPos> row = scene.line(1, 2, 5, Direction.EAST, 5, Blocks.DIRT);
		List<List<BlockBreaker.Target>> batches = new ArrayList<>();
		for (BlockPos pos : row) batches.add(List.of(BlockBreaker.Target.of(scene.level, pos)));
		// The second block is passed over and the fourth stops the job
		Function<BlockBreaker.Target, BlockBreaker.Verdict> judge = target ->
			target.pos().equals(row.get(1)) ? BlockBreaker.Verdict.SKIP : target.pos().equals(row.get(3)) ? BlockBreaker.Verdict.STOP : BlockBreaker.Verdict.BREAK;
		Recorder plan = new Recorder(server, batches, judge);
		long start = server.getTickCount();
		BlockBreaker.Job job = BlockBreaker.submit(p, BlockScene.instance(p.getMainHandItem()), 2, 3, plan);
		helper.runAfterDelay(20, () -> {
			try {
				helper.assertTrue(scene.air(row.get(0)) && scene.air(row.get(2)), "the first and third broke");
				helper.assertTrue(scene.is(row.get(1), Blocks.DIRT), "the second was passed over");
				helper.assertTrue(scene.is(row.get(3), Blocks.DIRT) && scene.is(row.get(4), Blocks.DIRT), "the fourth stopped the job, the fifth was never asked");
				helper.assertValueEqual(job.broken(), 2, Component.literal("broken"));
				helper.assertValueEqual(job.skipped(), 1, Component.literal("skipped"));
				helper.assertValueEqual(plan.ended, BlockBreaker.End.STOPPED, Component.literal("ended by the plan's STOP"));
				List<Long> asked = plan.askedAt;
				helper.assertTrue(asked.getFirst() - start >= 2, "the delay held the first batch back: asked at " + asked + " from " + start);
				for (int i = 1; i < asked.size(); i++) helper.assertValueEqual(asked.get(i) - asked.get(i - 1), 3L, Component.literal("batch " + i + " came a period after the one before"));
			} finally {
				scene.close();
				ManaTestUtil.done(p);
			}
			helper.succeed();
		});
	}

	/** A cancelled job breaks nothing more and is out of the queue; the plan is told it was stopped. */
	@GameTest(maxTicks = 20)
	public void aCancelledJobBreaksNothingMore(GameTestHelper helper) {
		BlockScene scene = new BlockScene(helper);
		FakePlayer p = digger(helper, GameType.CREATIVE);
		List<BlockPos> row = scene.line(1, 2, 5, Direction.EAST, 3, Blocks.DIRT);
		Recorder plan = new Recorder(helper.getLevel().getServer(), targets(scene, row));
		BlockBreaker.Job job = BlockBreaker.submit(p, BlockScene.instance(p.getMainHandItem()), 1, 1, plan);
		helper.assertValueEqual(BlockBreaker.jobsOf(p).size(), 1, Component.literal("queued"));
		job.cancel();
		helper.assertTrue(job.over() && BlockBreaker.jobsOf(p).isEmpty(), "cancelled and out of the queue");
		helper.assertValueEqual(plan.ended, BlockBreaker.End.STOPPED, Component.literal("the plan was told"));
		helper.runAfterDelay(4, () -> {
			try {
				helper.assertValueEqual(scene.count(row, Blocks.DIRT), 3, Component.literal("nothing broke"));
			} finally {
				scene.close();
				ManaTestUtil.done(p);
			}
			helper.succeed();
		});
	}

	// ----- The ring of placed blocks

	// The item in the player's hand used on the top of a stone put under rel, as a right click does; the new block stands at rel
	private static void place(GameTestHelper helper, BlockScene scene, ServerPlayer player, ItemStack stack, int x, int y, int z) {
		scene.set(x, y - 1, z, Blocks.STONE);
		BlockPos below = scene.abs(x, y - 1, z);
		BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(below).add(0, 0.5, 0), Direction.UP, below, false);
		player.setItemSlot(EquipmentSlot.MAINHAND, stack);
		player.gameMode.useItemOn(player, helper.getLevel(), stack, InteractionHand.MAIN_HAND, hit);
	}

	/**
	 * A block a player puts down joins his ring (the mixin on BlockItem.placeBlock), and the lookup finds it for anyone; a block he did
	 * not place, or one a player broke, is not in it. A block placed by a player who is not on a server (a placement by a dispenser has no
	 * player) is not recorded: here, the same item used by nobody does not reach the ring.
	 */
	@GameTest(maxTicks = 20)
	public void aPlacedBlockJoinsTheRingAndLeavesWhenBroken(GameTestHelper helper) {
		BlockScene scene = new BlockScene(helper);
		FakePlayer anya = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		FakePlayer borya = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		scene.ringOwner(anya.getUUID());
		scene.ringOwner(borya.getUUID());
		try {
			place(helper, scene, anya, new ItemStack(Items.IRON_ORE), 3, 2, 3);
			BlockPos placed = scene.abs(3, 2, 3);
			helper.assertTrue(scene.is(placed, Blocks.IRON_ORE), "the ore stands");
			helper.assertTrue(PlacedBlocks.contains(helper.getLevel(), placed), "and is in the ring");
			helper.assertValueEqual(PlacedBlocks.size(anya.getUUID()), 1, Component.literal("Аня's ring"));
			helper.assertValueEqual(PlacedBlocks.size(borya.getUUID()), 0, Component.literal("Боря's ring is empty, the lookup spans both"));
			BlockPos natural = scene.set(5, 2, 3, Blocks.IRON_ORE);
			helper.assertFalse(PlacedBlocks.contains(helper.getLevel(), natural), "a natural ore is not in it");
			// Not the same dimension: the key has the level
			ServerLevel nether = helper.getLevel().getServer().getLevel(Level.NETHER);
			helper.assertFalse(PlacedBlocks.contains(nether, placed), "the same coordinates in another world are another block");
			// Breaking it takes it out of the ring
			helper.assertTrue(borya.gameMode.destroyBlock(placed), "Боря breaks Аня's ore");
			helper.assertFalse(PlacedBlocks.contains(helper.getLevel(), placed), "gone from the ring with the block");
			helper.assertValueEqual(PlacedBlocks.size(anya.getUUID()), 0, Component.literal("and from Аня's ring"));
			// A block put back at the same place is a placed block again
			place(helper, scene, borya, new ItemStack(Items.IRON_ORE), 3, 2, 3);
			helper.assertTrue(PlacedBlocks.contains(helper.getLevel(), placed) && PlacedBlocks.size(borya.getUUID()) == 1, "Боря's now");
		} finally {
			scene.close();
			ManaTestUtil.done(anya);
			ManaTestUtil.done(borya);
		}
		helper.succeed();
	}

	/**
	 * A ring keeps the last 256 positions of a player: the 257th pushes out the oldest, a position placed again moves to the end, and the
	 * lookup of a position another player placed later is not undone by the first player's ring pushing it out.
	 */
	@GameTest
	public void theRingKeeps256AndTheLookupFollowsTheLastPlacer(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		FakePlayer anya = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		FakePlayer borya = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		BlockPos far = new BlockPos(900, 250, 900);
		try {
			for (int i = 0; i < 300; i++) PlacedBlocks.placed(anya, level, far.offset(i, 0, 0));
			helper.assertValueEqual(PlacedBlocks.size(anya.getUUID()), PlacedBlocks.RING, Component.literal("256 kept"));
			helper.assertFalse(PlacedBlocks.contains(level, far), "the oldest is out");
			helper.assertFalse(PlacedBlocks.contains(level, far.offset(43, 0, 0)), "and the 44th");
			helper.assertTrue(PlacedBlocks.contains(level, far.offset(44, 0, 0)) && PlacedBlocks.contains(level, far.offset(299, 0, 0)), "the last 256 stand");
			// Placed again: moves to the end, so it outlives the ones placed after it
			PlacedBlocks.placed(anya, level, far.offset(44, 0, 0));
			for (int i = 300; i < 310; i++) PlacedBlocks.placed(anya, level, far.offset(i, 0, 0));
			helper.assertTrue(PlacedBlocks.contains(level, far.offset(44, 0, 0)), "a position placed again lives on");
			helper.assertFalse(PlacedBlocks.contains(level, far.offset(45, 0, 0)), "the next oldest went instead");
			// Боря places where Аня did last; Аня's ring pushing it out must not forget Боря's block
			BlockPos shared = far.offset(0, 0, 5);
			PlacedBlocks.placed(anya, level, shared);
			PlacedBlocks.placed(borya, level, shared);
			for (int i = 0; i < 300; i++) PlacedBlocks.placed(anya, level, far.offset(i, 1, 0));
			helper.assertTrue(PlacedBlocks.contains(level, shared), "Боря's block is still in the lookup");
			helper.assertValueEqual(PlacedBlocks.size(borya.getUUID()), 1, Component.literal("in his ring"));
		} finally {
			PlacedBlocks.release(anya.getUUID());
			PlacedBlocks.release(borya.getUUID());
			ManaTestUtil.done(anya);
			ManaTestUtil.done(borya);
		}
		helper.assertFalse(PlacedBlocks.contains(level, far.offset(299, 0, 0)), "released");
		helper.succeed();
	}

	// ----- The tags

	private static void inTag(GameTestHelper helper, TagKey<Block> tag, boolean expected, String... ids) {
		for (String id : ids) {
			Block block = BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace(id));
			helper.assertTrue(block.defaultBlockState().is(tag) == expected, id + (expected ? " is in " : " is not in ") + tag.location());
		}
	}

	/** The tags of the block powers hold what the cards say (a mistyped id would drop the whole tag at load). */
	@GameTest
	public void theTagsHoldWhatTheCardsSay(GameTestHelper helper) {
		inTag(helper, VeldarTags.VEIN_ORES, true, "coal_ore", "deepslate_coal_ore", "iron_ore", "deepslate_iron_ore", "copper_ore", "deepslate_copper_ore",
			"gold_ore", "deepslate_gold_ore", "nether_gold_ore", "redstone_ore", "deepslate_redstone_ore", "lapis_ore", "deepslate_lapis_ore", "diamond_ore",
			"deepslate_diamond_ore", "emerald_ore", "deepslate_emerald_ore", "nether_quartz_ore");
		inTag(helper, VeldarTags.VEIN_ORES, false, "ancient_debris", "stone", "iron_block", "raw_iron_block", "sculk");
		inTag(helper, VeldarTags.VEIN_NO_HEART, true, "diamond_ore", "deepslate_diamond_ore", "emerald_ore", "deepslate_emerald_ore");
		inTag(helper, VeldarTags.VEIN_NO_HEART, false, "iron_ore", "gold_ore", "coal_ore");
		inTag(helper, VeldarTags.DIG_GROUND, true, "dirt", "grass_block", "coarse_dirt", "rooted_dirt", "podzol", "mycelium", "mud", "muddy_mangrove_roots",
			"moss_block", "sand", "red_sand", "gravel", "clay", "snow_block", "snow", "soul_sand", "soul_soil");
		inTag(helper, VeldarTags.DIG_GROUND, false, "farmland", "dirt_path", "white_concrete_powder", "suspicious_sand", "suspicious_gravel", "stone", "netherrack");
		inTag(helper, VeldarTags.TRENCH_BUILT, true, "oak_planks", "oak_slab", "stone_brick_stairs", "cobblestone_wall", "oak_fence", "oak_door", "white_wool",
			"stone_bricks", "white_concrete", "glass", "bricks", "nether_bricks", "torch");
		inTag(helper, VeldarTags.TRENCH_BUILT, false, "stone", "dirt", "iron_ore", "oak_log");
		helper.succeed();
	}
}
