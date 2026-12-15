package dev.veldar.test;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import eu.pb4.graves.GravesApi;
import eu.pb4.graves.grave.Grave;
import eu.pb4.graves.grave.GraveManager;
import eu.pb4.graves.grave.GraveState;
import eu.pb4.graves.registry.GravesRegistry;

import dev.veldar.Veldar;
import dev.veldar.artifact.Artifacts;
import dev.veldar.grave.ObeliskSeams;

/**
 * What the later steps plug into (0.2.7 run 2, docs/dev/MASTER_POWERS.md «Hooks»): removeStack by master instance (an emptied FRESH
 * or OPEN obelisk goes with it, also when its chunk is not loaded; a ROOTED one stays), the capture hook of the master stacks
 * with the obelisk's id, dimension, position and the stack's instance, the use event on both halves, the replaceable XP function
 * and the event of a take. The listeners are gated by the records the test itself makes (events cannot be taken out again).
 */
public class ObeliskSeamsGameTest {
	private static final List<ObeliskSeams.MasterCapture> CAPTURES = new CopyOnWriteArrayList<>();
	private static final List<String> REMOVED = new CopyOnWriteArrayList<>();
	private static final List<String> USES = new CopyOnWriteArrayList<>();
	private static final List<String> TAKES = new CopyOnWriteArrayList<>();

	static {
		ObeliskSeams.MASTER_CAPTURED.register(CAPTURES::add);
		GravesApi.REMOVED.register((grave, reason) -> REMOVED.add(grave.getId() + ":" + reason));
		ObeliskSeams.USE.register((player, grave, pos) -> USES.add(grave.getId() + ":" + pos.toShortString()));
		GravesApi.TAKEN.register((grave, player, stack) -> TAKES.add(grave.getId() + ":" + player.getUUID() + ":" + stack.getItem() + ":" + stack.getCount()));
	}

	private static BlockPos at(GameTestHelper helper, int x, int y, int z) {
		return helper.absolutePos(new BlockPos(x, y, z));
	}

	private static UUID instance(ItemStack stack) {
		return Artifacts.data(stack).instance();
	}

	private static long removed(Grave grave, String reason) {
		return REMOVED.stream().filter((grave.getId() + ":" + reason)::equals).count();
	}

	// ----- removeStack

	/**
	 * removeStack takes the stack of one instance and nothing else: an unknown instance takes nothing; the obelisk stays while
	 * anything else is in it; when the last stack goes an obelisk that is FRESH or OPEN is removed (EMPTIED, record and blocks).
	 */
	@GameTest
	public void removeStackRemovesAnEmptiedObelisk(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		ServerLevel level = helper.getLevel();
		TestUtil.withMasters(helper, () -> {
			TestUtil.Connected c = TestUtil.connect(helper);
			try {
				ServerPlayer p = c.player();
				ItemStack axe = TestUtil.master(helper, "windfall", p.nameAndId());
				ItemStack heart = TestUtil.master(helper, "iron_heart", p.nameAndId());
				Grave grave = ObeliskTestUtil.make(level, p, at(helper, 3, 1, 3), axe.copy(), heart.copy(), ObeliskTestUtil.stack(Items.APPLE, 2));
				BlockPos lower = grave.getLocation().blockPos();
				helper.assertFalse(ObeliskSeams.removeStack(server, grave.getId(), UUID.randomUUID()), "an unknown instance takes nothing");
				helper.assertFalse(ObeliskSeams.removeStack(server, grave.getId() + 1000, instance(axe)), "and so does an unknown obelisk");
				helper.assertValueEqual(grave.stackCount(), 3, Component.literal("all three still inside"));
				helper.assertTrue(ObeliskSeams.removeStack(server, grave.getId(), instance(axe)), "the axe's instance is taken");
				helper.assertValueEqual(grave.stackCount(), 2, Component.literal("the other two stay"));
				helper.assertFalse(ObeliskSeams.removeStack(server, grave.getId(), instance(axe)), "once");
				helper.assertFalse(grave.isRemoved(), "the obelisk stays while something is in it");
				helper.assertTrue(grave.getItems().stream().noneMatch(entry -> !entry.isEmpty() && Artifacts.isMaster(entry.stack()) && instance(entry.stack()).equals(instance(axe))),
					"no stack of that instance is left");
				// The last stack: only the ordinary apples remain, so the heart's instance does not empty it; removing the apples by hand does
				helper.assertTrue(ObeliskSeams.removeStack(server, grave.getId(), instance(heart)), "the heart's instance is taken");
				helper.assertFalse(grave.isRemoved(), "the apples are still inside");
				grave.removeStack(stack -> stack.is(Items.APPLE), server);
				helper.assertTrue(grave.isRemoved(), "emptied: removed");
				helper.assertValueEqual(removed(grave, "EMPTIED"), 1L, Component.literal("REMOVED(EMPTIED) once"));
				helper.assertTrue(level.getBlockState(lower).isAir() && level.getBlockState(lower.above()).isAir(), "both halves are gone");
				helper.assertTrue(GravesApi.getGraveById(grave.getId()).isEmpty(), "and the record");

				// An obelisk with a master and nothing else: the removal of that master removes the obelisk
				ItemStack lone = TestUtil.master(helper, "dry_wind", p.nameAndId());
				Grave single = ObeliskTestUtil.make(level, p, at(helper, 5, 1, 5), lone.copy());
				helper.assertTrue(ObeliskSeams.removeStack(server, single.getId(), instance(lone)), "taken");
				helper.assertTrue(single.isRemoved(), "the emptied obelisk is removed");
				helper.assertValueEqual(removed(single, "EMPTIED"), 1L, Component.literal("with EMPTIED"));

				// An OPEN one is removed just the same, a ROOTED one stays
				ItemStack another = TestUtil.master(helper, "starfall", p.nameAndId());
				Grave open = ObeliskTestUtil.make(level, p, at(helper, 1, 1, 5), another.copy());
				open.setState(GraveState.OPEN, 100);
				helper.assertTrue(ObeliskSeams.removeStack(server, open.getId(), instance(another)), "taken");
				helper.assertTrue(open.isRemoved(), "an emptied OPEN obelisk is removed");
				ItemStack rooted = TestUtil.master(helper, "night_hag", p.nameAndId());
				Grave kept = ObeliskTestUtil.make(level, p, at(helper, 5, 1, 1), rooted.copy());
				kept.setState(GraveState.ROOTED, 100);
				helper.assertTrue(ObeliskSeams.removeStack(server, kept.getId(), instance(rooted)), "taken");
				helper.assertFalse(kept.isRemoved(), "an emptied ROOTED obelisk stays");
				helper.assertTrue(kept.isEmpty(), "and is empty");
			} finally {
				c.leave();
			}
		}, "windfall", "iron_heart", "dry_wind", "starfall", "night_hag");
		helper.succeed();
	}

	/**
	 * With the chunk not loaded the record is what changes: the stack is taken from the record now, an emptied obelisk is removed
	 * from the registry at once, and the block that stands in the chunk goes when the chunk loads (a note is kept for it). The
	 * blocks are put into the chunk after the removal, as the chunk's own saved data would bring them when it loads.
	 */
	@GameTest(maxTicks = 60)
	public void removeStackWorksInAnUnloadedChunk(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		ServerLevel level = helper.getLevel();
		BlockPos far = ObeliskTestUtil.far(11);
		ChunkPos chunk = ChunkPos.containing(far);
		helper.assertFalse(level.hasChunkAt(far), "the far chunk is not loaded");
		TestUtil.Connected c = TestUtil.connect(helper);
		boolean[] failed = {true};
		try {
			ServerPlayer p = c.player();
			ItemStack axe = TestUtil.master(helper, "windfall", p.nameAndId());
			ItemStack apple = ObeliskTestUtil.stack(Items.APPLE, 1);
			Grave grave = ObeliskTestUtil.record(level, p, far, server.overworld().getGameTime(), axe.copy(), apple);
			helper.assertTrue(ObeliskSeams.removeStack(server, grave.getId(), instance(axe)), "the master is taken from the record");
			helper.assertFalse(grave.isRemoved(), "the apple is still inside");
			helper.assertTrue(grave.removeStack(stack -> stack.is(Items.APPLE), server), "and the apple");
			helper.assertTrue(grave.isRemoved(), "emptied: removed now, with the chunk unloaded");
			helper.assertValueEqual(removed(grave, "EMPTIED"), 1L, Component.literal("REMOVED(EMPTIED) once"));
			helper.assertTrue(GravesApi.getGraveById(grave.getId()).isEmpty(), "the registry has no record");
			helper.assertTrue(GraveManager.INSTANCE.tombstoneIds().contains(grave.getId()), "a note is kept for the block");
			failed[0] = false;
			// The chunk loads with the obelisk's blocks in it
			level.getChunk(chunk.x(), chunk.z());
			level.setChunkForced(chunk.x(), chunk.z(), true);
			var base = GravesRegistry.GRAVE_BLOCK.defaultBlockState();
			level.setBlock(far, base.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER), Block.UPDATE_ALL);
			level.setBlock(far.above(), base.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER), Block.UPDATE_ALL);
			helper.runAtTickTime(40, () -> {
				try {
					helper.assertTrue(level.getBlockState(far).isAir() && level.getBlockState(far.above()).isAir(), "the block went when the chunk loaded");
					helper.assertFalse(GraveManager.INSTANCE.tombstoneIds().contains(grave.getId()), "and the note is gone");
				} finally {
					level.setChunkForced(chunk.x(), chunk.z(), false);
					c.leave();
				}
				helper.succeed();
			});
		} catch (RuntimeException e) {
			level.setChunkForced(chunk.x(), chunk.z(), false);
			c.leave();
			throw e;
		}
	}

	// ----- The capture hook

	/**
	 * The capture hook reports every master stack that goes into an obelisk, including an older issued stack, with the obelisk's id, the dimension
	 * and the position and the stack's own instance; ordinary stacks are not reported, and the module reads no registry of ours.
	 */
	@GameTest
	public void theCaptureHookReportsEachMasterStack(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withMasters(helper, () -> {
			TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
			try {
				ServerPlayer p = c.player();
				ItemStack oldAxe = TestUtil.master(helper, "windfall", p.nameAndId());
				ItemStack axe = TestUtil.master(helper, "windfall", p.nameAndId());
				ItemStack heart = TestUtil.master(helper, "iron_heart", p.nameAndId());
				p.getInventory().setItem(1, oldAxe.copy());
				p.getInventory().setItem(2, axe.copy());
				// In the inventory, not on the chest: a worn Железное Сердце puts him on the Набат edge instead of letting him die
				p.getInventory().setItem(3, heart.copy());
				ObeliskTestUtil.load(p);
				ObeliskTestUtil.die(p);
				Grave grave = ObeliskTestUtil.only(helper, p);
				List<ObeliskSeams.MasterCapture> mine = CAPTURES.stream().filter(capture -> capture.obelisk() == grave.getId()).toList();
				helper.assertValueEqual(mine.size(), 3, Component.literal("three master stacks reported: the older axe, the new axe and the heart"));
				for (ObeliskSeams.MasterCapture capture : mine) {
					helper.assertValueEqual(capture.dimension(), helper.getLevel().dimension().identifier(), Component.literal("the dimension"));
					helper.assertValueEqual(capture.pos(), grave.getLocation().blockPos(), Component.literal("the position"));
				}
				helper.assertTrue(mine.stream().anyMatch(capture -> capture.instance().equals(instance(oldAxe)) && capture.master().equals(Veldar.id("windfall"))), "the old axe");
				helper.assertTrue(mine.stream().anyMatch(capture -> capture.instance().equals(instance(axe)) && capture.master().equals(Veldar.id("windfall"))), "the genuine axe");
				helper.assertTrue(mine.stream().anyMatch(capture -> capture.instance().equals(instance(heart)) && capture.master().equals(Veldar.id("iron_heart"))), "the heart");
				// The reported instance is what removeStack takes
				helper.assertTrue(ObeliskSeams.removeStack(server, mine.get(0).obelisk(), mine.get(0).instance()), "removeStack takes a reported instance");
			} finally {
				c.leave();
			}
		}, "windfall", "iron_heart");
		helper.succeed();
	}

	// ----- The use event

	/** A use of either half with the main hand is told to the listeners before the module answers; the off hand and other blocks are not. */
	@GameTest
	public void theUseEventSeesBothHalves(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 5.5, 1, 5.5);
		TestUtil.Connected owner = TestUtil.connect(helper);
		try {
			ServerPlayer p = c.player();
			// Someone else's obelisk: its owner's use would restore the apple and the emptied obelisk would be gone before the second half
			Grave grave = ObeliskTestUtil.make(level, owner.player(), at(helper, 3, 1, 3), ObeliskTestUtil.stack(Items.APPLE, 1));
			BlockPos lower = grave.getLocation().blockPos();
			USES.clear();
			for (BlockPos half : List.of(lower, lower.above())) {
				InteractionResult result = UseBlockCallback.EVENT.invoker().interact(p, level, InteractionHand.MAIN_HAND,
					new BlockHitResult(Vec3.atCenterOf(half), net.minecraft.core.Direction.UP, half, false));
				helper.assertTrue(result.consumesAction(), "the module still answers the use of " + half);
				p.closeContainer();
			}
			helper.assertTrue(USES.contains(grave.getId() + ":" + lower.toShortString()), "the lower half was told: " + USES);
			helper.assertTrue(USES.contains(grave.getId() + ":" + lower.above().toShortString()), "the upper half was told: " + USES);
			helper.assertValueEqual(USES.stream().filter(use -> use.startsWith(grave.getId() + ":")).count(), 2L, Component.literal("once each"));
			UseBlockCallback.EVENT.invoker().interact(p, level, InteractionHand.OFF_HAND, new BlockHitResult(Vec3.atCenterOf(lower), net.minecraft.core.Direction.UP, lower, false));
			helper.assertValueEqual(USES.stream().filter(use -> use.startsWith(grave.getId() + ":")).count(), 2L, Component.literal("the off hand is not told"));
			BlockPos plain = at(helper, 1, 1, 1);
			UseBlockCallback.EVENT.invoker().interact(p, level, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(plain), net.minecraft.core.Direction.UP, plain, false));
			helper.assertValueEqual(USES.stream().filter(use -> use.startsWith(grave.getId() + ":")).count(), 2L, Component.literal("and nothing else"));
			// Fabric fires the callback before the spectator check and for a dead player: the module does nothing for either, nobody is told
			p.setGameMode(GameType.SPECTATOR);
			UseBlockCallback.EVENT.invoker().interact(p, level, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(lower), net.minecraft.core.Direction.UP, lower, false));
			helper.assertValueEqual(USES.stream().filter(use -> use.startsWith(grave.getId() + ":")).count(), 2L, Component.literal("a spectator is not told"));
			p.setGameMode(GameType.SURVIVAL);
			ObeliskTestUtil.optOut(p);
			ObeliskTestUtil.die(p);
			helper.assertFalse(p.isAlive(), "he is dead");
			UseBlockCallback.EVENT.invoker().interact(p, level, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(lower), net.minecraft.core.Direction.UP, lower, false));
			helper.assertValueEqual(USES.stream().filter(use -> use.startsWith(grave.getId() + ":")).count(), 2L, Component.literal("nor a dead player"));
		} finally {
			c.leave();
			owner.leave();
		}
		helper.succeed();
	}

	// ----- The XP function and the take event

	/** The XP that goes in is one replaceable function (Морион 0.7 and Заложный 0.11 plug in there); the default is min(level x 7, 100). */
	@GameTest
	public void theXpThatGoesInIsOneFunction(GameTestHelper helper) {
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		TestUtil.Connected d = ObeliskTestUtil.survivor(helper, 5.5, 1, 5.5);
		try {
			c.player().experienceLevel = 5;
			d.player().experienceLevel = 30;
			ObeliskTestUtil.load(c.player());
			ObeliskTestUtil.load(d.player());
			ObeliskTestUtil.die(c.player());
			helper.assertValueEqual(ObeliskTestUtil.only(helper, c.player()).getXp(), 35, Component.literal("5 levels: 35"));
			ObeliskTestUtil.die(d.player());
			helper.assertValueEqual(ObeliskTestUtil.only(helper, d.player()).getXp(), 100, Component.literal("30 levels: capped at 100"));
			TestUtil.Connected e = ObeliskTestUtil.survivor(helper, 1.5, 1, 1.5);
			try {
				e.player().experienceLevel = 10;
				ObeliskTestUtil.load(e.player());
				GravesApi.setXpCalculation(player -> 3);
				ObeliskTestUtil.die(e.player());
				helper.assertValueEqual(ObeliskTestUtil.only(helper, e.player()).getXp(), 3, Component.literal("a replaced function decides"));
			} finally {
				GravesApi.setXpCalculation(null);
				e.leave();
			}
		} finally {
			c.leave();
			d.leave();
		}
		helper.succeed();
	}

	/** Every take is reported with who took what and how much: a click on the whole stack, a shift-click, a partial take. */
	@GameTest
	public void everyTakeIsReported(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		TestUtil.Connected owner = TestUtil.connect(helper);
		TestUtil.Connected s = TestUtil.connect(helper, "Боря");
		try {
			s.player().setGameMode(GameType.SURVIVAL);
			ServerPlayer who = s.player();
			Grave grave = ObeliskTestUtil.make(level, owner.player(), at(helper, 3, 1, 3), ObeliskTestUtil.stack(Items.DIAMOND, 8), ObeliskTestUtil.stack(Items.COAL, 4),
				ObeliskTestUtil.stack(Items.APPLE, 2));
			BlockPos lower = grave.getLocation().blockPos();
			TAKES.clear();
			UseBlockCallback.EVENT.invoker().interact(who, level, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(lower), net.minecraft.core.Direction.UP, lower, false));
			AbstractContainerMenu menu = who.containerMenu;
			menu.clicked(0, 0, ContainerInput.QUICK_MOVE, who);
			String prefix = grave.getId() + ":" + who.getUUID() + ":";
			helper.assertTrue(TAKES.contains(prefix + Items.DIAMOND + ":8"), "the shift-click on the diamonds: " + TAKES);
			menu.clicked(1, 1, ContainerInput.PICKUP, who);
			helper.assertTrue(TAKES.contains(prefix + Items.COAL + ":2"), "a right click takes half of the coal: " + TAKES);
			helper.assertValueEqual(TAKES.stream().filter(take -> take.startsWith(prefix)).count(), 2L, Component.literal("two takes, two reports"));
			helper.assertValueEqual(ObeliskTestUtil.counts(grave).get(Items.COAL), 2, Component.literal("and half the coal is still inside"));
		} finally {
			owner.leave();
			s.leave();
		}
		helper.succeed();
	}
}
