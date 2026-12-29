package dev.veldar.sensitive;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.mojang.serialization.JsonOps;

import dev.veldar.artifact.Grant;
import dev.veldar.artifact.OpalData;
import dev.veldar.data.HearthData;
import dev.veldar.grave.ObeliskCorruption;
import dev.veldar.test.ObeliskTestUtil;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.test.TestUtil;
import dev.veldar.ward.WardBlock;
import dev.veldar.ward.WardMenu;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import eu.pb4.graves.grave.Grave;
import eu.pb4.graves.grave.GraveManager;
import eu.pb4.graves.grave.GraveState;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.pools.EmptyPoolElement;
import net.minecraft.world.level.levelgen.structure.templatesystem.LiquidSettings;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.Vec3;

public final class SensitiveSpawningGameTest {
	@GameTest(padding = 32)
	public void facelessAndLostUseSharedCaps(GameTestHelper helper) {
		var level = helper.getLevel();
		var server = level.getServer();
		BlockPos pos = helper.absolutePos(new BlockPos(1, 1, 1)).above(8);
		var feet = Vec3.atBottomCenterOf(pos);
		var a = TestUtil.connect(level, feet.add(26, 0, 0), "SensitiveA");
		var b = TestUtil.connect(level, feet.add(29, 0, 0), "SensitiveB");
		a.player().setGameMode(GameType.SURVIVAL);
		b.player().setGameMode(GameType.SURVIVAL);
		var population = new ArrayList<SensitiveMob>();
		var players = List.of(b.player(), a.player());
		var difficulty = level.getDifficulty();
		var rules = level.getGameRules();
		boolean monsters = rules.get(GameRules.SPAWN_MONSTERS);
		boolean mobSpawning = rules.get(GameRules.SPAWN_MOBS);
		var hearthData = HearthData.get(server);
		var oldPoint = hearthData.point();
		var oldKeeper = hearthData.keeper();
		BlockPos hearth = pos.east(3);
		var oldHearth = level.getBlockState(hearth);
		var oldMiddle = level.getBlockState(hearth.above());
		var oldEye = level.getBlockState(hearth.above(2));
		var oldFloor = level.getBlockState(pos.below());
		try {
			server.setDifficulty(Difficulty.NORMAL, true);
			rules.set(GameRules.SPAWN_MONSTERS, true, server);
			rules.set(GameRules.SPAWN_MOBS, true, server);
			hearthData.clear();
			level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
			helper.assertTrue(SensitiveSpawning.ownerAt(feet, players) == a.player(),
				"only the nearest player owns overlapping candidates");
			helper.assertTrue(SensitiveSpawning.tryAt(level, pos, b.player(), players, population, 0, 0) == null,
				"the other player's attempt cannot spawn at the same point");
			helper.assertTrue(SensitiveSpawning.tryAt(level, pos, a.player(), players, population, 0.99, 0) == null,
				"a natural attempt must pass the chance roll");

			level.setBlockAndUpdate(hearth, VeldarBlocks.LAST_HEARTH.defaultBlockState());
			hearthData.set(GlobalPos.of(level.dimension(), hearth), Grant.of(a.player()));
			helper.assertTrue(SensitiveSpawning.tryAt(level, pos, a.player(), players, population, 0, 0) == null,
				"a lit Hearth rejects a successful roll");
			level.setBlockAndUpdate(hearth, Blocks.AIR.defaultBlockState());
			var faceless = SensitiveSpawning.tryAt(level, pos, a.player(), players, population, 0, 0);
			if (faceless != null) population.add(faceless);
			helper.assertTrue(faceless != null && faceless.kind() == SensitiveKind.FACELESS && level.getEntity(faceless.getUUID()) == faceless,
				"a successful natural attempt creates a separate Faceless");
			faceless.discard();

			level.setBlockAndUpdate(hearth, VeldarBlocks.WARD.defaultBlockState());
			level.setBlockAndUpdate(hearth.above(), VeldarBlocks.WARD.defaultBlockState().setValue(WardBlock.PART, WardBlock.Part.MIDDLE));
			level.setBlockAndUpdate(hearth.above(2), VeldarBlocks.WARD.defaultBlockState().setValue(WardBlock.PART, WardBlock.Part.EYE));
			var ward = level.getBlockEntity(hearth);
			var fuel = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
			fuel.putInt("settings", WardMenu.SPAWN);
			fuel.store("primary", ItemStack.OPTIONAL_CODEC, OpalData.CLEAN.charged().toItem());
			ward.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), fuel.buildResult()));
			var protectedSpawn = SensitiveSpawning.tryAt(level, pos, a.player(), players, List.of(), 0, 0);
			if (protectedSpawn != null) population.add(protectedSpawn);
			helper.assertTrue(protectedSpawn == null || protectedSpawn.kind() == SensitiveKind.LOST,
				"an active Ward filters out the Faceless even when the roll selects the first eligible kind");
			if (protectedSpawn != null) protectedSpawn.discard();
			level.setBlockAndUpdate(pos.below(), Blocks.DIRT_PATH.defaultBlockState());
			var protectedLost = SensitiveSpawning.tryAt(level, pos, a.player(), players, List.of(), 0, 0);
			if (protectedLost != null) population.add(protectedLost);
			helper.assertTrue(protectedLost != null && protectedLost.kind() == SensitiveKind.LOST,
				"a Ward permits a natural neutral Lost on a road");
			protectedLost.discard();
			level.setBlockAndUpdate(hearth, Blocks.AIR.defaultBlockState());

			server.setDifficulty(Difficulty.PEACEFUL, true);
			level.setBlockAndUpdate(pos.below(), Blocks.DIRT_PATH.defaultBlockState());
			var lost = SensitiveSpawning.tryAt(level, pos, a.player(), players, List.of(), 0, 0);
			if (lost != null) population.add(lost);
			helper.assertTrue(lost != null && lost.kind() == SensitiveKind.LOST && lost.getY() == pos.getY() - 1.0 / 16,
				"the neutral Lost appears on the road surface in Peaceful");
			lost.discard();
			rules.set(GameRules.SPAWN_MOBS, false, server);
			helper.assertTrue(SensitiveSpawning.tryAt(level, pos, a.player(), players, List.of(), 0, 0) == null,
				"disabling natural spawns also prevents neutral mobs from appearing");

			for (int i = 0; i < 3; i++) {
				var neighbor = SensitiveKind.LOST.type().create(level, EntitySpawnReason.COMMAND);
				neighbor.snapTo(feet.add(1 + i, 0, 0));
				population.add(neighbor);
			}
			var local = population.subList(population.size() - 3, population.size());
			helper.assertTrue(!SensitiveSpawning.hasRoom(feet, players, local),
				"overlapping players share the same three neighbors and limit");
		} finally {
			population.forEach(Entity::discard);
			level.setBlockAndUpdate(pos.below(), oldFloor);
			level.setBlockAndUpdate(hearth, oldHearth);
			level.setBlockAndUpdate(hearth.above(), oldMiddle);
			level.setBlockAndUpdate(hearth.above(2), oldEye);
			hearthData.restore(oldPoint, oldKeeper);
			rules.set(GameRules.SPAWN_MONSTERS, monsters, server);
			rules.set(GameRules.SPAWN_MOBS, mobSpawning, server);
			server.setDifficulty(difficulty, true);
			b.leave();
			a.leave();
		}
		helper.succeed();
	}

	@GameTest(padding = 32)
	public void watchmanSpawnsOnTaggedOutpostAndTrialChamberPieces(GameTestHelper helper) {
		var level = helper.getLevel();
		var server = level.getServer();
		BlockPos feet = helper.absolutePos(new BlockPos(2, 1, 2)).above(8);
		BlockPos outside = feet.east();
		var chunk = level.getChunkAt(feet);
		var outsideChunk = level.getChunkAt(outside);
		var originals = new LinkedHashMap<BlockPos, BlockState>();
		var starts = Map.copyOf(chunk.getAllStarts());
		var references = Map.copyOf(chunk.getAllReferences());
		var outsideReferences = Map.copyOf(outsideChunk.getAllReferences());
		var rules = level.getGameRules();
		boolean monsters = rules.get(GameRules.SPAWN_MONSTERS);
		boolean mobSpawning = rules.get(GameRules.SPAWN_MOBS);
		var difficulty = level.getDifficulty();
		var hearth = HearthData.get(server);
		var oldPoint = hearth.point();
		var oldKeeper = hearth.keeper();
		var connection = TestUtil.connect(level, Vec3.atBottomCenterOf(feet.north(28)), "WatchmanHabitat");
		var player = connection.player();
		try {
			player.setGameMode(GameType.SURVIVAL);
			server.setDifficulty(Difficulty.NORMAL, true);
			rules.set(GameRules.SPAWN_MONSTERS, true, server);
			rules.set(GameRules.SPAWN_MOBS, true, server);
			hearth.clear();
			placeFixtureBlock(level, originals, feet.below(), Blocks.STONE.defaultBlockState());
			placeFixtureBlock(level, originals, outside.below(), Blocks.STONE.defaultBlockState());
			for (var key : List.of(BuiltinStructures.PILLAGER_OUTPOST, BuiltinStructures.TRIAL_CHAMBERS, BuiltinStructures.STRONGHOLD)) {
				var structure = level.registryAccess().getOrThrow(key).value();
				// Install the structure's start and reference as the generator would. The
				// second piece leaves the neighboring column inside the start but outside every piece.
				var pieces = new PiecesContainer(List.of(militaryFixturePiece(level, feet.below()),
					militaryFixturePiece(level, outside.east().below())));
				var start = new StructureStart(structure, chunk.getPos(), 0, pieces);
				chunk.setStartForStructure(structure, start);
				var fixtureRefs = new LinkedHashMap<>(references);
				fixtureRefs.put(structure, new LongOpenHashSet(new long[] {chunk.getPos().pack()}));
				chunk.setAllReferences(fixtureRefs);
				if (outsideChunk != chunk) {
					var fixtureOutsideRefs = new LinkedHashMap<>(outsideReferences);
					fixtureOutsideRefs.put(structure, fixtureRefs.get(structure));
					outsideChunk.setAllReferences(fixtureOutsideRefs);
				}
				if (key.equals(BuiltinStructures.STRONGHOLD)) {
					helper.assertTrue(SensitiveHabitat.at(level, chunk, feet, false, 0).magicalRuin()
						&& !SensitiveHabitat.at(level, outsideChunk, outside, false, 0).magicalRuin(),
						"only positions inside a piece count as magical ruins");
					assertFolderSpawn(helper, feet, player, true);
					assertFolderSpawn(helper, outside, player, false);
					continue;
				}
				helper.assertTrue(SensitiveHabitat.at(level, chunk, feet, false, 0).militaryRuin()
					&& !SensitiveHabitat.at(level, outsideChunk, outside, false, 0).militaryRuin(),
					"only positions inside a piece count as military ruins for " + key.identifier());
				assertWatchmanSpawn(helper, feet, player, true);
				assertWatchmanSpawn(helper, outside, player, false);
				placeFixtureBlock(level, originals, feet.above(2), Blocks.STONE.defaultBlockState());
				assertWatchmanSpawn(helper, feet, player, false);
				level.setBlockAndUpdate(feet.above(2), originals.get(feet.above(2)));
			}
		} finally {
			chunk.setAllStarts(starts);
			chunk.setAllReferences(references);
			if (outsideChunk != chunk) outsideChunk.setAllReferences(outsideReferences);
			originals.forEach(level::setBlockAndUpdate);
			hearth.restore(oldPoint, oldKeeper);
			rules.set(GameRules.SPAWN_MONSTERS, monsters, server);
			rules.set(GameRules.SPAWN_MOBS, mobSpawning, server);
			server.setDifficulty(difficulty, true);
			connection.leave();
		}
		helper.succeed();
	}

	private static PoolElementStructurePiece militaryFixturePiece(ServerLevel level, BlockPos floor) {
		return new PoolElementStructurePiece(level.getStructureTemplateManager(), EmptyPoolElement.INSTANCE,
			floor, 0, Rotation.NONE, new BoundingBox(floor), LiquidSettings.IGNORE_WATERLOGGING);
	}

	private static void assertFolderSpawn(GameTestHelper helper, BlockPos pos, ServerPlayer player, boolean expected) {
		var mob = SensitiveSpawning.tryAt(helper.getLevel(), pos, player, List.of(player), List.of(), 0, .99);
		try {
			helper.assertTrue((mob != null && mob.kind() == SensitiveKind.FOLDER) == expected,
				"Folder natural spawn eligibility at " + pos + " should be " + expected);
		} finally {
			if (mob != null) mob.discard();
		}
	}

	private static void assertWatchmanSpawn(GameTestHelper helper, BlockPos pos, ServerPlayer player, boolean expected) {
		var mob = SensitiveSpawning.tryAt(helper.getLevel(), pos, player, List.of(player), List.of(), 0.03, 0.5);
		try {
			helper.assertTrue((mob != null && mob.kind() == SensitiveKind.WATCHMAN) == expected,
				"natural selection must " + (expected ? "spawn" : "exclude") + " the Watchman at " + pos);
		} finally {
			if (mob != null) mob.discard();
		}
	}

	@GameTest(maxTicks = 240, padding = 64)
	public void crawlerUsesCaveSurfaceNightAndActiveObelisk(GameTestHelper helper) {
		var level = helper.getLevel();
		var server = level.getServer();
		BlockPos origin = helper.absolutePos(new BlockPos(1, 1, 1)).above(12);
		BlockPos cave = origin.south(8);
		BlockPos obelisk = origin.west(48);
		BlockPos outside = origin.east();
		BlockPos soil = obelisk.east().below();
		Map<BlockPos, BlockState> originalBlocks = new LinkedHashMap<>();
		var connection = TestUtil.connect(level, Vec3.atBottomCenterOf(origin).add(0, 0, -30), "CrawlerHabitat");
		var player = connection.player();
		var fixtureChunks = new LinkedHashSet<ChunkPos>();
		for (BlockPos pos : List.of(origin, cave, outside, obelisk, soil, origin.north(30))) {
			fixtureChunks.add(ChunkPos.containing(pos));
		}
		var chunks = level.getChunkSource();
		var ticket = new TicketType(TicketType.NO_TIMEOUT,
			TicketType.FLAG_LOADING | TicketType.FLAG_SIMULATION | TicketType.FLAG_KEEP_DIMENSION_ACTIVE);
		int entityTickingRadius = 2;
		Runnable cleanup = () -> {
			try {
				// Leaving also removes the obelisk if the test fails before the final assertions.
				connection.leave();
			} finally {
				try {
					if (originalBlocks.containsKey(soil)) ObeliskCorruption.forgetGround(level, soil);
					originalBlocks.forEach(level::setBlockAndUpdate);
				} finally {
					fixtureChunks.forEach(chunk -> chunks.removeTicketWithRadius(ticket, chunk, entityTickingRadius));
				}
			}
		};
		helper.runBeforeTestEnd(cleanup);
		try {
			fixtureChunks.forEach(chunk -> chunks.addTicketWithRadius(ticket, chunk, entityTickingRadius));
			player.setGameMode(GameType.SURVIVAL);
			for (BlockPos pos : List.of(origin, outside, origin.north(30))) {
				placeFixtureBlock(level, originalBlocks, pos.below(), Blocks.STONE.defaultBlockState());
				placeFixtureBlock(level, originalBlocks, pos, Blocks.AIR.defaultBlockState());
			}
			for (BlockPos pos : BlockPos.betweenClosed(cave.offset(-2, -1, -2), cave.offset(2, 2, 2))) {
				boolean shell = pos.getY() == cave.getY() - 1 || pos.getY() == cave.getY() + 2
					|| Math.abs(pos.getX() - cave.getX()) == 2 || Math.abs(pos.getZ() - cave.getZ()) == 2;
				placeFixtureBlock(level, originalBlocks, pos, (shell ? Blocks.STONE : Blocks.AIR).defaultBlockState());
			}
			placeFixtureBlock(level, originalBlocks, soil, Blocks.ROOTED_DIRT.defaultBlockState());
			placeFixtureBlock(level, originalBlocks, soil.above(), Blocks.AIR.defaultBlockState());
			originalBlocks.put(obelisk, level.getBlockState(obelisk));
			originalBlocks.put(obelisk.above(), level.getBlockState(obelisk.above()));
		} catch (RuntimeException | Error failure) {
			cleanup.run();
			throw failure;
		}
		var source = new Grave[1];
		helper.startSequence().thenWaitUntil(() -> {
			for (BlockPos pos : List.of(origin, outside, cave)) {
				helper.assertTrue(level.isPositionEntityTicking(pos), "fixture spawn position is entity ticking: " + pos);
			}
			helper.assertTrue(ObeliskCorruption.ticking(level, obelisk) && ObeliskCorruption.ticking(level, soil),
				"the obelisk and its soil are ticking");
		}).thenExecute(() -> {
			try {
				assertCrawlerSite(helper, origin, player, 6_000, false, "daylight surface without powered ground");
				assertCrawlerSite(helper, origin, player, 18_000, true, "nighttime surface");
				var grave = ObeliskTestUtil.make(level, player, obelisk, level.getGameTime() - 36_000, new ItemStack(Items.APPLE));
				source[0] = grave;
				grave.enableEngine();
				helper.assertTrue(GraveManager.INSTANCE.checkFresh(server, grave) && grave.getState() == GraveState.ROOTED,
					"the obelisk roots before it has blackened any ground");
			} catch (RuntimeException | Error failure) {
				cleanup.run();
				throw failure;
			}
		}).thenWaitUntil(() -> {
			helper.assertTrue(level.getBrightness(LightLayer.SKY, cave) < 8
				&& level.getBrightness(LightLayer.BLOCK, cave) <= 7, "cave lighting settled");
			helper.assertTrue(level.getBlockState(soil).is(VeldarBlocks.BLACKENED_EARTH), "the obelisk blackened nearby soil");
		}).thenExecute(() -> {
			try {
				assertCrawlerSite(helper, cave, player, 6_000, true, "dark cave during daylight");
				assertCrawlerSite(helper, origin, player, 6_000, true, "48 blocks from an active obelisk");
				assertCrawlerSite(helper, outside, player, 6_000, false, "49 blocks from an active obelisk");
				assertFolderSpawn(helper, origin, player, true);
				assertFolderSpawn(helper, outside, player, false);
				ObeliskCorruption.cleanse(level, source[0]);
				assertCrawlerSite(helper, origin, player, 6_000, false, "48 blocks from a cleansed obelisk");
				assertFolderSpawn(helper, origin, player, false);
			} finally {
				cleanup.run();
			}
		}).thenSucceed();
	}

	private static void placeFixtureBlock(ServerLevel level, Map<BlockPos, BlockState> originals, BlockPos pos, BlockState state) {
		originals.putIfAbsent(pos.immutable(), level.getBlockState(pos));
		level.setBlockAndUpdate(pos, state);
	}

	private static void assertCrawlerSite(GameTestHelper helper, BlockPos pos, ServerPlayer player,
										  long time, boolean expected, String condition) {
		var level = helper.getLevel();
		var server = level.getServer();
		var clocks = server.clockManager();
		var clock = level.dimensionType().defaultClock().orElseThrow();
		long savedTime = clocks.getInstance(clock).totalTicks();
		var rules = level.getGameRules();
		boolean monsters = rules.get(GameRules.SPAWN_MONSTERS);
		boolean mobSpawning = rules.get(GameRules.SPAWN_MOBS);
		var difficulty = level.getDifficulty();
		var hearth = HearthData.get(server);
		var oldPoint = hearth.point();
		var oldKeeper = hearth.keeper();
		var feet = Vec3.atBottomCenterOf(pos);
		var savedPosition = player.position();
		try {
			clocks.setTotalTicks(clock, time);
			level.updateSkyBrightness();
			server.setDifficulty(Difficulty.NORMAL, true);
			rules.set(GameRules.SPAWN_MONSTERS, true, server);
			rules.set(GameRules.SPAWN_MOBS, true, server);
			hearth.clear();
			for (int distance : new int[] {23, 24, 56, 57}) {
				player.snapTo(feet.add(0, 0, -distance));
				var mob = SensitiveSpawning.tryAt(level, pos, player, List.of(player), List.of(), 0.02, 0.25);
				try {
					boolean inRange = distance >= 24 && distance <= 56;
					helper.assertTrue(expected && inRange ? mob != null && mob.kind() == SensitiveKind.CRAWLER : mob == null,
						condition + " at player distance " + distance);
				} finally {
					if (mob != null) mob.discard();
				}
			}
		} finally {
			player.snapTo(savedPosition);
			hearth.restore(oldPoint, oldKeeper);
			rules.set(GameRules.SPAWN_MONSTERS, monsters, server);
			rules.set(GameRules.SPAWN_MOBS, mobSpawning, server);
			server.setDifficulty(difficulty, true);
			clocks.setTotalTicks(clock, savedTime);
			level.updateSkyBrightness();
		}
	}

	@GameTest
	public void worldSlotsSurviveUnloadAndRestart(GameTestHelper helper) {
		var data = new SensitivePopulation();
		long now = 100_000;
		UUID returning = UUID.randomUUID();
		helper.assertTrue(data.admit(returning, now), "the first spawn claims a slot");
		for (int i = 1; i < SensitivePopulation.CAP; i++) {
			helper.assertTrue(data.admit(UUID.randomUUID(), now), "fill all 32 slots");
		}
		data.unload(returning, now + 1, false);
		var encoded = SensitivePopulation.CODEC.encodeStart(JsonOps.INSTANCE, data).getOrThrow();
		var restarted = SensitivePopulation.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow();
		helper.assertTrue(!restarted.admit(UUID.randomUUID(), now + 2), "unloading or restarting does not free a fresh reservation");
		helper.assertTrue(restarted.admit(returning, now + 2), "the same individual returns without claiming a second slot");
		restarted.unload(returning, now + 3, true);
		helper.assertTrue(restarted.admit(UUID.randomUUID(), now + 3), "destruction immediately frees a slot");
		helper.assertTrue(restarted.hasRoom(now + SensitivePopulation.RESERVATION + 1), "expired unloaded individuals cannot block new spawns");
		helper.succeed();
	}

	@GameTest
	public void boatPassengerKeepsWorldSlotAfterDismount(GameTestHelper helper) {
		// The GameTest builder otherwise marks the mob permanent before it ever enters the boat.
		var mob = helper.spawnEntity(SensitiveKind.LOST.type(), new Vec3(1.5, 1, 1.5))
			.requirePersistence(false).spawn();
		var boat = helper.spawn(EntityTypes.OAK_BOAT, new Vec3(2.5, 1, 1.5));
		var slots = new SensitivePopulation();
		long now = helper.getLevel().getGameTime();
		try {
			helper.assertTrue(!SensitivePopulation.persists(mob), "ordinary natural mob starts without persistence");
			slots.onLoad(mob, now);
			for (int i = 1; i < SensitivePopulation.CAP; i++) slots.admit(UUID.randomUUID(), now);
			helper.assertTrue(mob.startRiding(boat, true, false), "the Lost boards the boat");
			helper.assertTrue(mob.requiresCustomPersistence(), "the vehicle grants temporary vanilla persistence");
			slots.releasePersistentSlot(mob, now + 1);
			helper.assertTrue(!slots.hasRoom(now + 1), "a passenger still occupies its original slot");
			mob.stopRiding();
			slots.releasePersistentSlot(mob, now + 2);
			helper.assertTrue(!slots.hasRoom(now + 2), "dismounting leaves the same full population");
			mob.setPersistenceRequired();
			slots.releasePersistentSlot(mob, now + 3);
			helper.assertTrue(slots.hasRoom(now + 3), "a permanently persistent mob can still release its slot");
		} finally {
			mob.discard();
			boat.discard();
		}
		helper.succeed();
	}

	@GameTest
	public void fatigueRoundTripsAndDecays(GameTestHelper helper) {
		BlockPos at = new BlockPos(-1, 70, -64);
		long start = 100_000;
		var data = new SensitiveFatigue(List.of());
		for (int i = 0; i < 8; i++) data.record(at, start);
		var json = SensitiveFatigue.CODEC.encodeStart(JsonOps.INSTANCE, data).getOrThrow();
		var reloaded = SensitiveFatigue.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
		helper.assertTrue(reloaded.multiplier(at, start) == 0.5, "eight kills halve the saved chance");
		helper.assertTrue(reloaded.multiplier(at.east(), start) == 1, "a neighboring 64x64 cell is fresh");
		helper.assertTrue(reloaded.multiplier(at.above(120), start) == 0.5, "altitude does not reset the same site");
		helper.assertTrue(reloaded.multiplier(at, start + 3600) == Math.pow(0.5, 7.0 / 8), "one kill fades every three minutes");
		helper.assertTrue(reloaded.multiplier(at, start + 72_000) == 1, "the site recovers within an hour");
		helper.assertTrue(SensitiveSpawning.spawnChance(0.34, 100) == 0.5, "the maximum Obelisk bonus keeps its probability ceiling");
		helper.succeed();
	}

	@GameTest
	public void speciesUseSeparateHabitatRules(GameTestHelper helper) {
		var ordinary = new SensitiveHabitat(false, false, false, false, false, false, false, true, 0);
		var ruins = new SensitiveHabitat(true, true, true, true, false, false, false, true, 0);
		var cave = new SensitiveHabitat(false, false, false, false, false, true, false, false, 0);
		var atNight = new SensitiveHabitat(false, false, false, false, false, false, true, true, 0);
		var coveredAtNight = new SensitiveHabitat(false, false, false, false, false, false, true, false, 0);
		var rooted = new SensitiveHabitat(false, false, false, false, false, false, false, true, 42);
		helper.assertTrue(ordinary.baseChance(SensitiveKind.FACELESS) > 0
			&& ruins.baseChance(SensitiveKind.FACELESS) > ordinary.baseChance(SensitiveKind.FACELESS), "Faceless favor settlement ruins");
		helper.assertTrue(ruins.baseChance(SensitiveKind.WATCHMAN) > 0 && ordinary.baseChance(SensitiveKind.WATCHMAN) == 0,
			"Watchmen require military ruins");
		helper.assertTrue(cave.baseChance(SensitiveKind.CRAWLER) > atNight.baseChance(SensitiveKind.CRAWLER)
			&& atNight.baseChance(SensitiveKind.CRAWLER) > 0 && rooted.baseChance(SensitiveKind.CRAWLER) > 0, "Crawlers can use three habitats");
		helper.assertTrue(coveredAtNight.baseChance(SensitiveKind.CRAWLER) == 0,
			"a roofed site that is too bright to be a cave is not nighttime surface");
		helper.assertTrue(ruins.baseChance(SensitiveKind.FOLDER) > 0 && rooted.baseChance(SensitiveKind.FOLDER) > 0
			&& ordinary.baseChance(SensitiveKind.FOLDER) == 0, "Folders require magic ruins or an active root");
		helper.assertTrue(ordinary.baseChance(SensitiveKind.LOST) == 0 && ruins.baseChance(SensitiveKind.LOST) > 0,
			"Lost can spawn in abandoned homes");
		helper.succeed();
	}
}
