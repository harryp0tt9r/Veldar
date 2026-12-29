package dev.veldar.test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import eu.pb4.graves.grave.Grave;
import eu.pb4.graves.grave.GraveManager;
import eu.pb4.graves.grave.GraveState;
import eu.pb4.graves.grave.PositionedItemStack;
import eu.pb4.graves.other.Location;
import eu.pb4.graves.other.VanillaInventoryMask;

import dev.veldar.artifact.Grant;
import dev.veldar.artifact.Artifacts;
import dev.veldar.data.HearthData;
import dev.veldar.grave.ObeliskCorruption;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.mana.ManaService;
import dev.veldar.power.AbilityPreferencesService;
import dev.veldar.power.KeyPressHandler;
import dev.veldar.power.PowerKey;
import dev.veldar.power.PowerPreferences.Choice;

public final class ObeliskCorruptionGameTest {
	@GameTest(maxTicks = 80, padding = 32, dimension = "minecraft:the_end")
	public void crucibleStainOnlyMarksExposedEarthAndCleansesToOriginalStates(GameTestHelper helper) {
		var level = helper.getLevel();
		var owner = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		// Keep the patches below the test structure's barrier ceiling and share no overworld edit budget.
		BlockPos centre = helper.absolutePos(new BlockPos(4, 4, 4));
		var corners = List.of(centre.offset(-4, 0, -4), centre.offset(-4, 0, 4),
			centre.offset(4, 0, -4), centre.offset(4, 0, 4));
		var chunks = corners.stream().map(ChunkPos::containing).distinct().toList();
		chunks.forEach(chunk -> level.getChunkSource().addTicketWithRadius(TicketType.FORCED, chunk, 1));
		BlockPos soil = centre.below();
		var patches = Map.of(
			soil.north(2), Blocks.PODZOL.defaultBlockState(),
			soil.east(2), Blocks.ROOTED_DIRT.defaultBlockState(),
			soil.south(2), Blocks.MYCELIUM.defaultBlockState(),
			soil.west(2), Blocks.COARSE_DIRT.defaultBlockState());
		BlockPos covered = soil.north(3);

		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(corners.stream().allMatch(pos -> ObeliskCorruption.ticking(level, pos)),
				"every chunk in the stain's radius is ticking"))
			.thenExecute(() -> {
				for (BlockPos pos : BlockPos.betweenClosed(soil.offset(-4, -1, -4), centre.offset(4, 1, 4))) {
					level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
				}
				patches.forEach(level::setBlockAndUpdate);
				level.setBlockAndUpdate(covered, Blocks.DIRT.defaultBlockState());
				level.setBlockAndUpdate(covered.above(), Blocks.CHEST.defaultBlockState());
				helper.assertTrue(patches.keySet().stream().allMatch(pos -> level.getBlockState(pos.above()).isAir()
					&& level.mayInteract(owner, pos) && !dev.veldar.block.Columns.inHearthZone(level, pos)),
					"each test patch is exposed and outside protected ground");
				helper.assertTrue(ObeliskCorruption.stainFromCrucible(level, centre, owner), "the rite stains exposed ground");
				var stained = patches.keySet().stream().filter(pos -> ObeliskCorruption.blackened(level.getBlockState(pos))).toList();
				helper.assertValueEqual(stained.size(), 3, "the stain is limited to three blocks");
				helper.assertTrue(level.getBlockState(covered).is(Blocks.DIRT)
					&& level.getBlockState(covered.above()).is(Blocks.CHEST), "covered soil and its block entity stay untouched");

				level.setBlockAndUpdate(stained.getFirst(), Blocks.COBBLESTONE.defaultBlockState());
				level.setBlockAndUpdate(soil, Blocks.DIRT.defaultBlockState());
				level.setBlockAndUpdate(centre, VeldarBlocks.CLEANSING_FLOWER.defaultBlockState());
			})
			.thenWaitUntil(() -> {
				int replacements = 0;
				for (var patch : patches.entrySet()) {
					var current = level.getBlockState(patch.getKey());
					if (current.is(Blocks.COBBLESTONE)) replacements++;
					else helper.assertValueEqual(current, patch.getValue(), "cleansing restores the exact soil state");
				}
				helper.assertValueEqual(replacements, 1, "cleansing respects the player replacement");
			})
			.thenExecute(() -> chunks.forEach(chunk -> level.getChunkSource().removeTicketWithRadius(TicketType.FORCED, chunk, 1)))
			.thenSucceed();
	}

	@GameTest(padding = 32)
	public void legacyEmptyPvpAndHearthObelisksStayOpen(GameTestHelper helper) {
		var level = helper.getLevel();
		var server = level.getServer();
		var connected = TestUtil.connect(helper);
		var owner = connected.player();
		BlockPos base = helper.absolutePos(new BlockPos(4, 5, 4));
		long due = server.overworld().getGameTime() - 36_000;
		try {
			Grave legacy = ObeliskTestUtil.make(level, owner, base, due, ObeliskTestUtil.stack(Items.APPLE, 1));
			assertOpens(helper, legacy, "a record from a world without corruption");
			Grave empty = ObeliskTestUtil.make(level, owner, base.east(3), due);
			empty.enableEngine();
			assertOpens(helper, empty, "an empty obelisk");

			var manager = GraveManager.INSTANCE;
			BlockPos pvpPos = base.west(3);
			var apple = new PositionedItemStack(ObeliskTestUtil.stack(Items.APPLE, 1), 0, VanillaInventoryMask.INSTANCE, null);
			Grave pvp = Grave.create(manager, owner, new Location(level.dimension().identifier(), pvpPos), 0,
				Component.literal("PvP"), true, List.of(apple), due);
			manager.add(pvp);
			helper.assertTrue(pvp.placeBlocks(level), "the PvP obelisk is placed");
			pvp.enableEngine();
			assertOpens(helper, pvp, "a death caused by a player");

			BlockPos hearth = base.south(4);
			var before = level.getBlockState(hearth);
			HearthData hearthData = HearthData.get(server);
			var oldPoint = hearthData.point();
			var oldKeeper = hearthData.keeper();
			try {
				level.setBlockAndUpdate(hearth, VeldarBlocks.LAST_HEARTH.defaultBlockState());
				hearthData.set(GlobalPos.of(level.dimension(), hearth), Grant.of(owner));
				Grave nearby = ObeliskTestUtil.make(level, owner, base.south(2), due, ObeliskTestUtil.stack(Items.APPLE, 1));
				nearby.enableEngine();
				assertOpens(helper, nearby, "an obelisk within range of the lit Hearth");
			} finally {
				hearthData.restore(oldPoint, oldKeeper);
				level.setBlockAndUpdate(hearth, before);
			}
		} finally {
			connected.leave();
		}
		helper.succeed();
	}

	private static void assertOpens(GameTestHelper helper, Grave grave, String condition) {
		helper.assertTrue(GraveManager.INSTANCE.checkFresh(helper.getLevel().getServer(), grave), condition + " reached minute 30");
		helper.assertValueEqual(grave.getState(), GraveState.OPEN, Component.literal(condition));
	}

	@GameTest(maxTicks = 120, padding = 48)
	public void cleansingOneSourceLeavesTheNextRootAndItsGroundAlone(GameTestHelper helper) {
		var level = helper.getLevel();
		var chunks = level.getChunkSource();
		var server = level.getServer();
		var connected = TestUtil.connect(helper);
		var owner = connected.player();
		owner.setGameMode(GameType.SURVIVAL);
		BlockPos origin = helper.absolutePos(new BlockPos(4, 5, 4));
		BlockPos first = new BlockPos((origin.getX() & ~15) + 6, origin.getY(), (origin.getZ() & ~15) + 6);
		BlockPos second = first.east(25);
		BlockPos earth = first.east().below();
		BlockPos stone = second.west().below();
		ChunkPos firstChunk = ChunkPos.containing(first);
		ChunkPos secondChunk = ChunkPos.containing(second);
		chunks.addTicketWithRadius(TicketType.FORCED, firstChunk, 1);
		chunks.addTicketWithRadius(TicketType.FORCED, secondChunk, 1);
		owner.snapTo(first.getX() + 0.5, first.getY(), first.getZ() + 2.5);
		level.setBlockAndUpdate(earth, Blocks.ROOTED_DIRT.defaultBlockState());
		level.setBlockAndUpdate(stone, Blocks.TUFF.defaultBlockState());
		for (BlockPos pos : List.of(earth, stone)) level.setBlockAndUpdate(pos.above(), Blocks.AIR.defaultBlockState());
		long due = server.overworld().getGameTime() - 36_000;
		Grave a = ObeliskTestUtil.make(level, owner, first, due, ObeliskTestUtil.stack(Items.APPLE, 1));
		Grave b = ObeliskTestUtil.make(level, owner, second, due, ObeliskTestUtil.stack(Items.APPLE, 1));
		for (Grave grave : List.of(a, b)) {
			grave.enableEngine();
			helper.assertTrue(GraveManager.INSTANCE.checkFresh(server, grave) && grave.getState() == GraveState.ROOTED, "grave at least 25 blocks apart roots");
		}
		helper.startSequence().thenWaitUntil(() -> helper.assertTrue(level.getBlockState(earth).is(VeldarBlocks.BLACKENED_EARTH)
			&& level.getBlockState(stone).is(VeldarBlocks.BLACKENED_STONE), "both sources blacken their own ground"))
			.thenExecute(() -> {
				helper.assertValueEqual(level.getBlockState(earth).getSoundType(), Blocks.ROOTED_DIRT.defaultBlockState().getSoundType(),
					Component.literal("the soil retains its sound"));
				helper.assertValueEqual(level.getBlockState(stone).getSoundType(), Blocks.TUFF.defaultBlockState().getSoundType(),
					Component.literal("the stone retains its sound"));
				helper.assertTrue(ObeliskCorruption.activePowerNear(level, Vec3.atCenterOf(first), 4) == 100,
					"a powered source with blackened ground can attract Sensitive mobs");
				ObeliskCorruption.cleanse(level, a);
				helper.assertTrue(ObeliskCorruption.activePowerNear(level, Vec3.atCenterOf(first), 4) == 0,
					"a cleansed source stops attracting Sensitive mobs immediately");
			})
			.thenWaitUntil(() -> helper.assertTrue(level.getBlockState(earth).is(Blocks.ROOTED_DIRT), "the first source restores only its record"))
			.thenExecute(() -> {
				helper.assertTrue(b.getState() == GraveState.ROOTED && b.getPower() == 100
					&& level.getBlockState(stone).is(VeldarBlocks.BLACKENED_STONE), "the other root retains its ground and power");
				connected.leave();
				chunks.removeTicketWithRadius(TicketType.FORCED, firstChunk, 1);
				chunks.removeTicketWithRadius(TicketType.FORCED, secondChunk, 1);
			}).thenSucceed();
	}

	@GameTest(maxTicks = 625, padding = 32)
	public void aWorkedFlowerWithersAndCleansingKeepsThePlayersReplacement(GameTestHelper helper) {
		var level = helper.getLevel();
		var server = level.getServer();
		var connected = TestUtil.connect(helper);
		var owner = connected.player();
		owner.setGameMode(GameType.SURVIVAL);
		BlockPos origin = helper.absolutePos(new BlockPos(4, 5, 4));
		BlockPos base = new BlockPos((origin.getX() & ~15) + 7, origin.getY(), (origin.getZ() & ~15) + 7);
		ChunkPos chunk = ChunkPos.containing(base);
		level.getChunkSource().addTicketWithRadius(TicketType.FORCED, chunk, 1);
		owner.snapTo(base.getX() + 0.5, base.getY(), base.getZ() + 2.5);
		BlockPos soil = base.east().below();
		BlockPos far = base.east(4);
		BlockPos first = base.north(2);
		BlockPos second = base.south(2);
		level.setBlockAndUpdate(soil, Blocks.COARSE_DIRT.defaultBlockState());
		level.setBlockAndUpdate(soil.above(), Blocks.AIR.defaultBlockState());
		for (BlockPos flower : List.of(far, first, second)) level.setBlockAndUpdate(flower.below(), Blocks.DIRT.defaultBlockState());
		Grave grave = ObeliskTestUtil.make(level, owner, base, server.overworld().getGameTime() - 36_000,
			ObeliskTestUtil.stack(Items.APPLE, 1));
		grave.enableEngine();
		helper.assertTrue(GraveManager.INSTANCE.checkFresh(server, grave) && grave.getState() == GraveState.ROOTED, "grave roots");
		helper.startSequence().thenWaitUntil(() -> helper.assertTrue(level.getBlockState(soil).is(VeldarBlocks.BLACKENED_EARTH), "inner ground blackens"))
			.thenExecute(() -> {
				helper.assertTrue(owner.gameMode.destroyBlock(soil), "the player can dig the blackened soil");
				level.setBlockAndUpdate(soil, Blocks.BRICKS.defaultBlockState());
				level.setBlockAndUpdate(far, VeldarBlocks.CLEANSING_FLOWER.defaultBlockState());
			})
			.thenWaitUntil(() -> helper.assertValueEqual(grave.getPower(), 99, Component.literal("the farther flower worked once")))
			.thenExecute(() -> {
				level.setBlockAndUpdate(first, VeldarBlocks.CLEANSING_FLOWER.defaultBlockState());
				level.setBlockAndUpdate(second, VeldarBlocks.CLEANSING_FLOWER.defaultBlockState());
			})
			.thenExecuteAfter(45, () -> ObeliskCorruption.cleanse(level, grave))
			.thenWaitUntil(() -> helper.assertTrue(level.getBlockState(far).isAir(), "the inactive but spent flower withers with its source"))
			.thenExecute(() -> {
				helper.assertTrue(level.getBlockState(first).is(VeldarBlocks.CLEANSING_FLOWER)
					&& level.getBlockState(second).is(VeldarBlocks.CLEANSING_FLOWER), "two unspent flowers remain");
				helper.assertTrue(level.getBlockState(soil).is(Blocks.BRICKS), "cleansing preserves the player's replacement");
				connected.leave();
				level.getChunkSource().removeTicketWithRadius(TicketType.FORCED, chunk, 1);
			}).thenSucceed();
	}

	@GameTest(maxTicks = 1400, padding = 48)
	public void edgeWaitsForTickingAndASurvivalPlayer(GameTestHelper helper) {
		var level = helper.getLevel();
		var chunks = level.getChunkSource();
		var server = level.getServer();
		BlockPos base = isolatedArea(helper, 2_000_000, 15);
		BlockPos inside = base.west().below();
		BlockPos edge = base.east().below();
		ChunkPos sourceChunk = ChunkPos.containing(base);
		ChunkPos edgeChunk = ChunkPos.containing(edge);
		chunks.addTicketWithRadius(TicketType.FORCED, sourceChunk, 1);
		var connected = TestUtil.connect(helper);
		var owner = connected.player();
		owner.setGameMode(GameType.SPECTATOR);
		owner.snapTo(base.getX() - 3.5, base.getY() + 1, base.getZ() + 0.5);
		level.setBlockAndUpdate(base.west(4), Blocks.COBBLESTONE.defaultBlockState());
		level.setBlockAndUpdate(base.below(), Blocks.COBBLESTONE.defaultBlockState());
		level.setBlockAndUpdate(inside, Blocks.PODZOL.defaultBlockState());
		level.setBlockAndUpdate(edge, Blocks.DIRT.defaultBlockState());
		helper.startSequence().thenWaitUntil(() -> helper.assertTrue(ObeliskCorruption.ticking(level, base), "the source chunk ticks"))
			.thenExecute(() -> {
				Grave grave = ObeliskTestUtil.make(level, owner, base, server.overworld().getGameTime() - 36_000,
					ObeliskTestUtil.stack(Items.APPLE, 1));
				grave.enableEngine();
				GraveManager.INSTANCE.checkFresh(server, grave);
				helper.assertValueEqual(grave.getState(), GraveState.ROOTED, Component.literal("grave roots in a ticking chunk"));
			})
			.thenExecuteAfter(60, () -> {
				helper.assertTrue(level.getBlockState(inside).is(Blocks.PODZOL), "a spectator does not drive corruption");
				owner.setGameMode(GameType.SURVIVAL);
			})
			.thenWaitUntil(() -> helper.assertTrue(level.getBlockState(inside).is(VeldarBlocks.BLACKENED_EARTH), "nearby survival starts growth"))
			.thenExecuteAfter(420, () -> {
				helper.assertFalse(ObeliskCorruption.ticking(level, edge), "the player's presence did not make the edge chunk tick");
				var loaded = chunks.getChunkNow(edgeChunk.x(), edgeChunk.z());
				helper.assertTrue(loaded == null || loaded.getBlockState(edge).is(Blocks.DIRT), "growth left the non-ticking edge intact");
				chunks.addTicketWithRadius(TicketType.FORCED, edgeChunk, 1);
			})
			.thenWaitUntil(() -> helper.assertTrue(ObeliskCorruption.ticking(level, edge) && level.getBlockState(edge).is(VeldarBlocks.BLACKENED_EARTH),
				"growth resumes at the edge when the chunk ticks"))
			.thenExecute(() -> {
				connected.leave();
				chunks.removeTicketWithRadius(TicketType.FORCED, sourceChunk, 1);
				chunks.removeTicketWithRadius(TicketType.FORCED, edgeChunk, 1);
			}).thenSucceed();
	}

	@GameTest(maxTicks = 1800, padding = 32)
	public void aHandDugTrenchHoldsUntilAFilledGapConnectsTheGround(GameTestHelper helper) {
		var level = helper.getLevel();
		var server = level.getServer();
		var connected = TestUtil.connect(helper);
		var owner = connected.player();
		owner.setGameMode(GameType.SURVIVAL);
		BlockPos origin = helper.absolutePos(new BlockPos(3, 5, 3));
		BlockPos base = new BlockPos((origin.getX() & ~15) + 7, origin.getY(), (origin.getZ() & ~15) + 7);
		owner.snapTo(base.getX() + 0.5, base.getY(), base.getZ() + 3.5);
		ChunkPos area = ChunkPos.containing(base);
		level.getChunkSource().addTicketWithRadius(TicketType.FORCED, area, 1);
		BlockPos outside = base.east(3).below();
		BlockPos seed = base.west().below();
		for (BlockPos pos : BlockPos.betweenClosed(base.offset(-4, -2, -4), base.offset(4, -1, 4))) {
			level.setBlockAndUpdate(pos, Blocks.COBBLESTONE.defaultBlockState());
		}
		for (BlockPos pos : BlockPos.betweenClosed(base.east().below(2), base.east(2).below())) {
			level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
		}
		level.setBlockAndUpdate(seed, Blocks.DIRT.defaultBlockState());
		level.setBlockAndUpdate(outside, Blocks.DIRT.defaultBlockState());
		for (BlockPos pos : BlockPos.betweenClosed(seed.above(), outside.above())) level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
		Grave grave = ObeliskTestUtil.make(level, owner, base, server.overworld().getGameTime() - 36_000,
			ObeliskTestUtil.stack(Items.APPLE, 1));
		grave.enableEngine();
		helper.assertTrue(GraveManager.INSTANCE.checkFresh(server, grave) && grave.getState() == GraveState.ROOTED, "grave roots");
		helper.startSequence().thenWaitUntil(() -> helper.assertTrue(level.getBlockState(seed).is(VeldarBlocks.BLACKENED_EARTH),
			"inner ground blackens (ticking " + ObeliskCorruption.ticking(level, seed) + ", owner at " + owner.blockPosition() + ")"))
			.thenExecuteAfter(425, () -> {
				helper.assertTrue(level.getBlockState(outside).is(Blocks.DIRT), "the gap in the natural ground held for another spread attempt");
				level.setBlockAndUpdate(base.east().below(), Blocks.DIRT.defaultBlockState());
				level.setBlockAndUpdate(base.east(2).below(), Blocks.DIRT.defaultBlockState());
			})
			.thenWaitUntil(() -> helper.assertTrue(level.getBlockState(outside).is(VeldarBlocks.BLACKENED_EARTH),
				"corruption follows the ground through the break in the trench"))
			.thenExecute(() -> {
				connected.leave();
				level.getChunkSource().removeTicketWithRadius(TicketType.FORCED, area, 1);
			}).thenSucceed();
	}

	@GameTest(maxTicks = 400, padding = 32)
	public void rootsAtDeadlineAndFlowerRestoresTheRecordedBlock(GameTestHelper helper) {
		var level = helper.getLevel();
		var server = level.getServer();
		var connected = TestUtil.connect(helper);
		var owner = connected.player();
		owner.setGameMode(GameType.SURVIVAL);
		BlockPos base = helper.absolutePos(new BlockPos(4, 4, 4));
		owner.snapTo(base.getX() + 0.5, base.getY() + 1, base.getZ() + 2.5);
		BlockPos first = base.offset(1, -1, 0);
		var initial = Blocks.COARSE_DIRT.defaultBlockState();
		level.setBlockAndUpdate(first, initial);
		boolean rooted = false;
		try {
			long now = server.overworld().getGameTime();
			Grave early = ObeliskTestUtil.make(level, owner, base.offset(0, 0, 3), now, ObeliskTestUtil.stack(Items.APPLE, 1));
			early.enableEngine();
			helper.assertFalse(GraveManager.INSTANCE.checkFresh(server, early), "creation is earlier than the 30-minute threshold");
			Grave grave = ObeliskTestUtil.make(level, owner, base, now - 36_000, ObeliskTestUtil.stack(Items.APPLE, 1));
			grave.enableEngine();
			helper.assertTrue(GraveManager.INSTANCE.checkFresh(server, grave), "the due record is checked");
			helper.assertValueEqual(grave.getState(), GraveState.ROOTED, Component.literal("the eligible record roots"));
			rooted = true;
			helper.startSequence().thenWaitUntil(() -> helper.assertTrue(level.getBlockState(first).is(VeldarBlocks.BLACKENED_EARTH),
				"the loaded adjacent cell blackens"))
				.thenExecute(() -> level.setBlockAndUpdate(first.above(), VeldarBlocks.CLEANSING_FLOWER.defaultBlockState()))
				.thenWaitUntil(() -> helper.assertValueEqual(grave.getPower(), 99, Component.literal("the flower removed one power")))
				.thenExecute(() -> {
					helper.assertValueEqual(level.getBlockState(first), initial, Component.literal("exact original returned"));
					connected.leave();
				}).thenSucceed();
		} finally {
			if (!rooted) connected.leave();
		}
	}

	@GameTest(maxTicks = 120, padding = 32)
	public void shiftXBuildsTheRingAndKeepsTheGrave(GameTestHelper helper) {
		var level = helper.getLevel();
		var server = level.getServer();
		var connected = TestUtil.connect(helper);
		var owner = connected.player();
		owner.setGameMode(GameType.SURVIVAL);
		// Keep the digger outside the working radius of the chunk-edge test's spectator-only scene.
		BlockPos base = isolatedArea(helper, 4_000_000, 7);
		ChunkPos ringChunk = ChunkPos.containing(base);
		level.getChunkSource().addTicketWithRadius(TicketType.FORCED, ringChunk, 1);
		boolean started = false;
		try {
			for (int x = -6; x <= 6; x++) {
				for (int z = -6; z <= 6; z++) {
					level.setBlockAndUpdate(base.offset(x, -1, z), Blocks.DIRT.defaultBlockState());
					level.setBlockAndUpdate(base.offset(x, -2, z), Blocks.DIRT.defaultBlockState());
					level.setBlockAndUpdate(base.offset(x, 0, z), Blocks.AIR.defaultBlockState());
				}
			}
			Grave grave = ObeliskTestUtil.make(level, owner, base, server.overworld().getGameTime() - 36_000, ObeliskTestUtil.stack(Items.APPLE, 1));
			grave.enableEngine();
			helper.assertTrue(GraveManager.INSTANCE.checkFresh(server, grave) && grave.getState() == GraveState.ROOTED, "rooted");
			owner.snapTo(base.getX() + 0.5, base.getY(), base.getZ() + 2.5);
			owner.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "earth_rumble", owner.nameAndId()));
			var trench = new Choice(Artifacts.data(owner.getMainHandItem()).instance(), TestUtil.id("trench"));
			helper.assertFalse(AbilityPreferencesService.request(owner, PowerKey.X, Optional.of(trench)).rejected(), "Ров is saved for ordinary X");
			ManaService.fill(owner);
			started = true;
			helper.startSequence().thenWaitUntil(() -> helper.assertTrue(ObeliskCorruption.ticking(level, base), "ring chunk ticks"))
				.thenExecute(() -> {
					owner.setShiftKeyDown(true);
					var report = KeyPressHandler.handle(owner, PowerKey.X);
					helper.assertTrue(report != null && report.fired().equals(List.of(TestUtil.id("obkop"))), "Shift+X starts Обкоп over the saved Ров");
				}).thenExecuteAfter(80, () -> {
				helper.assertTrue(level.getBlockState(base.offset(4, -1, 4)).isAir(), "corner is dug");
				helper.assertTrue(level.getBlockState(base.offset(5, -2, 5)).isAir(), "outer corner is two deep");
				helper.assertTrue(level.getBlockState(base.offset(6, -1, 6)).is(Blocks.DIRT), "ground outside the ring remains");
				helper.assertTrue(grave.hasBlocks(level), "grave remains");
				helper.assertValueEqual(grave.getPower(), 100, Component.literal("containment preserves power"));
				connected.leave();
				level.getChunkSource().removeTicketWithRadius(TicketType.FORCED, ringChunk, 1);
			}).thenSucceed();
		} finally {
			if (!started) {
				connected.leave();
				level.getChunkSource().removeTicketWithRadius(TicketType.FORCED, ringChunk, 1);
			}
		}
	}

	private static BlockPos isolatedArea(GameTestHelper helper, int region, int localX) {
		BlockPos origin = helper.absolutePos(BlockPos.ZERO);
		int x = (region + Math.floorMod(origin.getX(), 1_000_000)) & ~15;
		int z = (region + Math.floorMod(origin.getZ(), 1_000_000)) & ~15;
		return new BlockPos(x + localX, 80, z + 7);
	}
}
