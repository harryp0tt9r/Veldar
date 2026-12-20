package dev.veldar.sensitive;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dev.veldar.artifact.Grant;
import dev.veldar.data.HearthData;
import dev.veldar.drought.Census;
import dev.veldar.memory.MemoryCounter;
import dev.veldar.memory.MemoryHooks;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.sensitive.SensitiveMob.LostPhase;
import dev.veldar.test.TestUtil;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.util.ProblemReporter;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntityProcessor;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.goal.RandomStrollGoal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.pools.EmptyPoolElement;
import net.minecraft.world.level.levelgen.structure.structures.SwampHutPiece;
import net.minecraft.world.level.levelgen.structure.templatesystem.LiquidSettings;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class LostGameTest {
	private static final long FLEE_SEED = 8721L;
	private static final int ESCAPE_SETUP_TICKS = 80;
	private static final int ESCAPE_TEST_TICKS = ESCAPE_SETUP_TICKS + 90;

	@GameTest(maxTicks = 300, padding = 32)
	public void lostFindsAndVisitsTaggedHome(GameTestHelper helper) {
		checkHome(helper, true, false);
	}

	@GameTest(maxTicks = 300, padding = 32)
	public void lostWandersWithoutTaggedHome(GameTestHelper helper) {
		checkHome(helper, false, false);
	}

	@GameTest(maxTicks = 300, padding = 32)
	public void lostWandersWhenDoorIsInaccessible(GameTestHelper helper) {
		checkHome(helper, true, true);
	}

	private static void checkHome(GameTestHelper helper, boolean tagged, boolean blocked) {
		var scene = new Scene(helper);
		var door = scene.origin.east(5);
		Runnable restoreStructure = tagged ? installHome(scene.level, door) : () -> {};
		var lower = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.WEST);
		scene.set(door, lower);
		scene.set(door.above(), lower.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
		if (blocked) {
			for (var pos : BlockPos.betweenClosed(door.offset(-2, 0, -2), door.offset(2, 2, 2))) {
				if (Math.abs(pos.getX() - door.getX()) == 2 || Math.abs(pos.getZ() - door.getZ()) == 2
						|| pos.getY() == door.getY() + 2) {
					scene.set(pos, Blocks.STONE.defaultBlockState());
				}
			}
		}
		var lost = scene.lost();
		var start = lost.position();
		boolean[] observed = new boolean[5];
		var stroll = lost.getGoalSelector().getAvailableGoals().stream()
			.map(wrapped -> wrapped.getGoal())
			.filter(RandomStrollGoal.class::isInstance)
			.map(RandomStrollGoal.class::cast)
			.findFirst().orElseThrow();
		for (int tick = 1; tick <= 240; tick++) {
			boolean retryStroll = tick % 10 == 0;
			helper.runAfterDelay(tick, () -> {
				if ((!tagged || blocked) && retryStroll && !observed[4]) stroll.trigger();
				observed[0] |= lost.lostPhase() == LostPhase.GUIDE;
				if (lost.lostPhase() == LostPhase.DOOR) {
					observed[1] = true;
					observed[2] |= lost.distanceToSqr(Vec3.atBottomCenterOf(door)) <= 6.25;
				}
				observed[3] |= observed[1] && lost.lostPhase() == LostPhase.WANDER
					&& lost.distanceToSqr(Vec3.atBottomCenterOf(door)) > 6.25;
				observed[4] |= lost.distanceToSqr(start) > 1;
			});
		}
		helper.runAfterDelay(241, () -> {
			try {
				if (tagged && !blocked) {
					helper.assertTrue(observed[0] && observed[1] && observed[2] && observed[3],
						"Lost guided to the actual door, paused in its lantern gesture, then resumed wandering");
				} else {
					helper.assertTrue(!observed[0] && !observed[1] && observed[4],
						"Lost moved as a wanderer without guiding to an untagged or inaccessible door");
				}
			} finally {
				restoreStructure.run();
				scene.close();
			}
			helper.succeed();
		});
	}

	@GameTest(padding = 32)
	public void lostFindsOnlyAnOpenVanillaHutEntrance(GameTestHelper helper) {
		var scene = new Scene(helper);
		var lost = scene.lost();
		lost.setOnGround(true);
		var hut = new HutFixture(scene.origin.west(3).south(2));
		var threshold = hut.local(4, 2, 2);
		var porch = hut.local(4, 2, 1);
		Runnable restoreStructure = installHome(scene.level, threshold, hut);
		try {
			var open = LostHomes.find(scene.level, lost);
			helper.assertTrue(open != null && open.threshold().equals(threshold) && open.feet().equals(porch)
				&& open.path().canReach(), "the real SwampHutPiece offers the open porch at the entrance");
			scene.set(porch.below(), Blocks.DIRT_PATH.defaultBlockState());
			var trail = LostHomes.find(scene.level, lost);
			helper.assertTrue(trail != null && trail.feet().equals(porch) && trail.path().canReach(),
				"a generated dirt path one pixel below a full block supports the approach");
			scene.set(threshold, Blocks.SPRUCE_PLANKS.defaultBlockState());
			scene.set(threshold.above(), Blocks.SPRUCE_PLANKS.defaultBlockState());
			helper.assertTrue(LostHomes.find(scene.level, lost) == null,
				"boarding up the actual entrance rejects the porch despite open space nearby");
		} finally {
			restoreStructure.run();
			scene.close();
		}
		helper.succeed();
	}

	@GameTest(maxTicks = ESCAPE_TEST_TICKS, padding = 32)
	public void lostDistinguishesWeakAndStrongEther(GameTestHelper helper) {
		var scene = new Scene(helper);
		scene.withEscapeGround(helper, () -> checkEtherFlee(helper, scene));
	}

	private static void checkEtherFlee(GameTestHelper helper, Scene scene) {
		var player = scene.escapePlayer(4, "LostPulse").player();
		var lost = scene.lost();
		lost.getRandom().setSeed(FLEE_SEED);
		Vec3 threat = player.position();
		double originalDistance = lost.position().distanceTo(threat);
		SensitivePulses.committed(player, scene.level, player.position(), 9);
		SensitiveMob.LostPhase weak = lost.lostPhase();
		SensitivePulses.committed(player, scene.level, player.position(), 10);
		SensitiveMob.LostPhase strong = lost.lostPhase();
		boolean[] fled = {false};
		observeFlee(helper, lost, threat, originalDistance, fled);
		helper.runAfterDelay(71, () -> {
			try {
				helper.assertTrue(weak == LostPhase.CURIOUS && strong == LostPhase.STARTLED,
					"committed weak ether piques curiosity and strong ether startles the Lost");
				helper.assertTrue(fled[0], "after the fright, the Lost runs away from the caster");
			} finally {
				scene.close();
			}
			helper.succeed();
		});
	}

	@GameTest(maxTicks = ESCAPE_TEST_TICKS, padding = 32)
	public void calledFacelessProtectAgainstOnlyTheAttacker(GameTestHelper helper) {
		var scene = new Scene(helper);
		scene.withEscapeGround(helper, () -> checkCalledFaceless(helper, scene));
	}

	private static void checkCalledFaceless(GameTestHelper helper, Scene scene) {
		var attacker = scene.escapePlayer(5, "LostAttacker");
		var companion = scene.escapePlayer(-2, "LostCompanion");
		var lost = scene.lost();
		Vec3 threat = attacker.player().position();
		double originalDistance = lost.position().distanceTo(threat);
		float companionHealth = companion.player().getHealth();
		lost.hurtServer(scene.level, scene.level.damageSources().playerAttack(attacker.player()), 1);
		var call = lost.lostPhase();
		var first = scene.defenders();
		// The summon keeps its own randomness. Only the Lost's subsequent route search is seeded.
		lost.getRandom().setSeed(FLEE_SEED);
		var firstDistances = first.stream().map(mob -> mob.distanceToSqr(attacker.player())).toList();
		float attackerHealth = attacker.player().getHealth();
		SensitivePulses.committed(companion.player(), scene.level, companion.player().position(), 10);
		boolean companionHit = !first.isEmpty() && first.getFirst().hurtServer(scene.level,
			scene.level.damageSources().playerAttack(companion.player()), 1);
		boolean[] encounter = new boolean[4];
		boolean[] fled = {false};
		observeFlee(helper, lost, threat, originalDistance, fled);
		helper.runAfterDelay(42, () -> scene.closeOnFailure(() -> {
			encounter[0] = first.stream().allMatch(mob -> mob.kind() == SensitiveKind.FACELESS
				&& mob.getTarget() == attacker.player() && scene.level.noCollision(mob));
			encounter[1] = companion.player().getHealth() == companionHealth;
			encounter[2] = attacker.player().getHealth() < attackerHealth;
			for (int i = 0; i < first.size(); i++) {
				encounter[2] |= first.get(i).distanceToSqr(attacker.player()) < firstDistances.get(i) - 1;
			}
		}));
		helper.runAfterDelay(71, () -> scene.closeOnFailure(() -> {
			boolean hurtAgain = lost.hurtServer(scene.level, scene.level.damageSources().playerAttack(attacker.player()), 1);
			var repeated = scene.defenders();
			encounter[3] = hurtAgain && repeated.size() == first.size() && repeated.containsAll(first);
			attacker.leave();
		}));
		helper.runAfterDelay(77, () -> {
			try {
				helper.assertTrue(call == LostPhase.CALL && first.size() >= 1 && first.size() <= 3,
					"player attack triggers the call and creates one to three live defenders");
				helper.assertTrue(encounter[0], "each called Faceless is in free space and targets the attacker");
				helper.assertTrue(fled[0], "the Lost runs away during combat");
				helper.assertTrue(companionHit && encounter[1],
					"the companion hits a defender and emits strong ether without taking over the defender's target");
				helper.assertTrue(encounter[2], "at least one defender closes in on or hits the attacker");
				helper.assertTrue(encounter[3], "a second successful hit produces no additional defenders");
				helper.assertTrue(first.stream().noneMatch(SensitiveMob::isAlive)
					&& companion.player().getHealth() == companionHealth,
					"defenders despawn when the attacker leaves instead of retargeting the bystander");
			} finally {
				scene.close();
			}
			helper.succeed();
		});
	}

	private static void observeFlee(GameTestHelper helper, SensitiveMob lost, Vec3 threat,
			double originalDistance, boolean[] fled) {
		double[] distanceAtFleeStart = {-1};
		for (int tick = 1; tick <= 70; tick++) {
			helper.runAfterDelay(tick, () -> {
				if (!lost.isAlive() || lost.getTarget() != null || lost.lostPhase() != LostPhase.FLEE) return;
				double distance = lost.position().distanceTo(threat);
				if (distanceAtFleeStart[0] < 0) distanceAtFleeStart[0] = distance;
				fled[0] |= distance > Math.max(originalDistance, distanceAtFleeStart[0]) + 0.2;
			});
		}
	}

	@GameTest(padding = 32)
	public void lostSavePreservesCallCooldownAndExcludesDefenders(GameTestHelper helper) {
		var scene = new Scene(helper);
		var attacker = scene.player(5, "LostSave");
		try {
			var lost = scene.lost();
			lost.hurtServer(scene.level, scene.level.damageSources().playerAttack(attacker.player()), 1);
			var defenders = scene.defenders();
			helper.assertTrue(!defenders.isEmpty(), "fixture establishes an active call before saving");
			for (var defender : defenders) {
				helper.assertTrue(!defender.save(output(scene.level)), "temporary defenders are excluded from entity saves");
				defender.discard();
			}

			var save = output(scene.level);
			helper.assertTrue(lost.save(save), "Lost can be saved normally during an active encounter");
			lost.discard();
			var input = TagValueInput.create(ProblemReporter.DISCARDING, scene.level.registryAccess(), save.buildResult());
			var restored = (SensitiveMob) EntityType.loadEntityRecursive(input, scene.level,
				EntitySpawnReason.LOAD, EntityProcessor.NOP);
			helper.assertTrue(restored != null, "Lost restores through Minecraft's entity loader");
			scene.level.addFreshEntity(restored);
			helper.assertTrue(restored.hurtServer(scene.level, scene.level.damageSources().playerAttack(attacker.player()), 1)
				&& scene.defenders().isEmpty(), "the save round trip preserves the summon cooldown across a new hit");
		} finally {
			attacker.leave();
			scene.close();
		}
		helper.succeed();
	}

	@GameTest(padding = 32)
	public void calledFacelessCannotFollowThroughPortals(GameTestHelper helper) {
		var scene = new Scene(helper);
		var attacker = scene.player(5, "LostPortal");
		try {
			var lost = scene.lost();
			lost.hurtServer(scene.level, scene.level.damageSources().playerAttack(attacker.player()), 1);
			var defenders = scene.defenders();
			helper.assertTrue(!defenders.isEmpty(), "the portal fixture has summoned defenders");
			var nether = scene.level.getServer().getLevel(Level.NETHER);
			helper.assertTrue(nether != null, "the destination dimension exists");
			for (var defender : defenders) {
				helper.assertTrue(!defender.canUsePortal(false) && !defender.canUsePortal(true),
					"the defender is ineligible for portal entry");
				var destination = new TeleportTransition(nether, new Vec3(0.5, 100, 0.5),
					Vec3.ZERO, 0, 0, TeleportTransition.DO_NOTHING);
				helper.assertTrue(defender.teleport(destination) == null && defender.level() == scene.level,
					"the defender also cannot be transferred directly to another dimension");
			}
		} finally {
			attacker.leave();
			scene.close();
		}
		helper.succeed();
	}

	@GameTest(padding = 32)
	public void calledFacelessGiveNoCensusOrSwordMemory(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var scene = new Scene(helper);
			var attacker = scene.player(5, "LostCensus");
			try {
				var player = attacker.player();
				var sword = TestUtil.master(helper, "dry_wind", player.nameAndId(), 3);
				player.setItemSlot(EquipmentSlot.MAINHAND, sword);
				var lost = scene.lost();
				var blow = scene.level.damageSources().playerAttack(player);
				lost.hurtServer(scene.level, blow, 1);
				var defenders = scene.defenders();
				helper.assertTrue(!defenders.isEmpty(), "the reward fixture has summoned defenders");
				for (var defender : defenders) {
					helper.assertTrue(defender.hurtServer(scene.level, blow, 100) && !defender.isAlive(),
						"a direct sword blow killed the defender");
				}
				helper.assertTrue(Census.counts(sword).isEmpty() && MemoryHooks.pending(player, MemoryCounter.KILLS) == 0,
					"summoned defenders award neither Census entries nor sword memory");

				var natural = SensitiveKind.FACELESS.type().create(scene.level, EntitySpawnReason.COMMAND);
				natural.setPos(Vec3.atBottomCenterOf(scene.origin.south(5)));
				scene.level.addFreshEntity(natural);
				natural.hurtServer(scene.level, blow, 100);
				helper.assertTrue(Census.counts(sword).values().stream().mapToInt(Integer::intValue).sum() == 1
					&& MemoryHooks.pending(player, MemoryCounter.KILLS) == 1,
					"an ordinary Faceless still grants both rewards with the same sword");
			} finally {
				attacker.leave();
				scene.close();
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest(maxTicks = 100, padding = 32)
	public void calledFacelessGiveNoDropsOrExperience(GameTestHelper helper) {
		var scene = new Scene(helper);
		var attacker = scene.player(5, "LostRewards");
		var lost = scene.lost();
		lost.hurtServer(scene.level, scene.level.damageSources().playerAttack(attacker.player()), 1);
		var defenders = scene.defenders();
		boolean killed = !defenders.isEmpty();
		for (var defender : defenders) {
			killed &= defender.hurtServer(scene.level, scene.level.damageSources().playerAttack(attacker.player()), 100)
				&& !defender.isAlive();
		}
		boolean confirmedKills = killed;
		helper.runAfterDelay(26, () -> {
			try {
				helper.assertTrue(confirmedKills, "the player killed the summoned defenders");
				helper.assertTrue(scene.level.getEntitiesOfClass(ItemEntity.class, scene.area).isEmpty()
					&& scene.level.getEntitiesOfClass(ExperienceOrb.class, scene.area).isEmpty(),
					"summoned defenders award no items or experience when killed");
			} finally {
				attacker.leave();
				scene.close();
			}
			helper.succeed();
		});
	}

	@GameTest(padding = 32)
	public void callCannotSpawnInSpaceWithoutFreeGround(GameTestHelper helper) {
		var scene = new Scene(helper);
		var attacker = scene.player(0, "LostCramped");
		try {
			var lost = scene.lost();
			for (var pos : BlockPos.betweenClosed(scene.origin.offset(-4, 0, -4), scene.origin.offset(4, 2, 4))) {
				if (Math.abs(pos.getX() - scene.origin.getX()) > 1 || Math.abs(pos.getZ() - scene.origin.getZ()) > 1
						|| pos.getY() == scene.origin.getY() + 2) {
					scene.set(pos, Blocks.STONE.defaultBlockState());
				}
			}
			helper.assertTrue(lost.hurtServer(scene.level, scene.level.damageSources().playerAttack(attacker.player()), 1),
				"the player hit the Lost in a space with no viable defender footing");
			helper.assertTrue(scene.defenders().isEmpty(), "a call cannot put defenders inside the stone walls or ceiling");
		} finally {
			attacker.leave();
			scene.close();
		}
		helper.succeed();
	}

	@GameTest(padding = 32)
	public void boundHearthBlocksSummonedDefenders(GameTestHelper helper) {
		var scene = new Scene(helper);
		var attacker = scene.player(5, "LostHearth");
		var hearth = HearthData.get(scene.level.getServer());
		var oldPoint = hearth.point();
		var oldKeeper = hearth.keeper();
		try {
			var hearthPos = scene.origin.north(3);
			scene.set(hearthPos, VeldarBlocks.LAST_HEARTH.defaultBlockState());
			hearth.set(GlobalPos.of(scene.level.dimension(), hearthPos), Grant.of(attacker.player()));
			var lost = scene.lost();
			lost.hurtServer(scene.level, scene.level.damageSources().playerAttack(attacker.player()), 1);
			helper.assertTrue(scene.defenders().isEmpty(), "the bound Hearth protects the site from summoned Faceless");
		} finally {
			hearth.restore(oldPoint, oldKeeper);
			attacker.leave();
			scene.close();
		}
		helper.succeed();
	}

	static Runnable installHome(ServerLevel level, BlockPos door) {
		var piece = new PoolElementStructurePiece(level.getStructureTemplateManager(), EmptyPoolElement.INSTANCE,
			door, 0, Rotation.NONE, new BoundingBox(door), LiquidSettings.IGNORE_WATERLOGGING);
		return installHome(level, door, piece);
	}

	private static Runnable installHome(ServerLevel level, BlockPos pos, StructurePiece piece) {
		var chunk = level.getChunkAt(pos);
		var starts = Map.copyOf(chunk.getAllStarts());
		var references = Map.copyOf(chunk.getAllReferences());
		var structure = level.registryAccess().getOrThrow(BuiltinStructures.SWAMP_HUT).value();
		chunk.setStartForStructure(structure, new StructureStart(structure, chunk.getPos(), 0,
			new PiecesContainer(List.of(piece))));
		var fixtureReferences = new LinkedHashMap<>(references);
		fixtureReferences.put(structure, new LongOpenHashSet(new long[] {chunk.getPos().pack()}));
		chunk.setAllReferences(fixtureReferences);
		return () -> {
			chunk.setAllStarts(starts);
			chunk.setAllReferences(references);
		};
	}

	private static TagValueOutput output(ServerLevel level) {
		return TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
	}

	private static final class HutFixture extends SwampHutPiece {
		HutFixture(BlockPos anchor) {
			super(RandomSource.create(23), anchor.getX(), anchor.getZ());
			move(0, anchor.getY() - local(4, 2, 2).getY(), 0);
		}

		BlockPos local(int x, int y, int z) {
			return getWorldPos(x, y, z).immutable();
		}
	}

	private static final class Scene implements AutoCloseable {
		final ServerLevel level;
		final BlockPos origin;
		final AABB area;
		final Map<BlockPos, BlockState> originals = new LinkedHashMap<>();
		final Set<ChunkPos> escapeChunks = new LinkedHashSet<>();
		final List<TestUtil.Connected> escapePlayers = new ArrayList<>();
		final TicketType escapeTicket = new TicketType(TicketType.NO_TIMEOUT,
			TicketType.FLAG_LOADING | TicketType.FLAG_SIMULATION | TicketType.FLAG_KEEP_DIMENSION_ACTIVE);
		private static final int ENTITY_TICKING_RADIUS = 2;

		Scene(GameTestHelper helper) {
			level = helper.getLevel();
			origin = helper.absolutePos(new BlockPos(1, 1, 1)).above(10);
			area = new AABB(origin).inflate(14, 6, 14);
			closeOnFailure(() -> {
				for (var pos : BlockPos.betweenClosed(origin.offset(-9, -1, -9), origin.offset(9, -1, 9))) {
					set(pos, Blocks.STONE.defaultBlockState());
				}
			});
		}

		void withEscapeGround(GameTestHelper helper, Runnable test) {
			helper.runBeforeTestEnd(this::close);
			closeOnFailure(() -> {
				for (BlockPos floor : BlockPos.betweenClosed(origin.offset(-12, -1, -12), origin.offset(12, -1, 12))) {
					escapeChunks.add(ChunkPos.containing(floor));
					set(floor, Blocks.STONE.defaultBlockState());
					for (int height = 1; height <= 3; height++) {
						BlockPos clearance = floor.above(height);
						if (!level.getBlockState(clearance).isAir()) set(clearance, Blocks.AIR.defaultBlockState());
					}
				}
				escapeChunks.forEach(chunk ->
					level.getChunkSource().addTicketWithRadius(escapeTicket, chunk, ENTITY_TICKING_RADIUS));
			});
			boolean[] started = {false};
			helper.runAfterDelay(ESCAPE_SETUP_TICKS, () -> {
				if (started[0]) return;
				closeOnFailure(() -> assertEscapeGroundReady(helper));
			});
			helper.startSequence().thenWaitUntil(() -> assertEscapeGroundReady(helper)).thenExecute(() -> {
				started[0] = true;
				closeOnFailure(test);
			});
		}

		private void assertEscapeGroundReady(GameTestHelper helper) {
			for (ChunkPos chunk : escapeChunks) {
				helper.assertTrue(level.isPositionEntityTicking(chunk.getMiddleBlockPosition(origin.getY())),
					"the escape ground is entity ticking in " + chunk);
			}
		}

		void closeOnFailure(Runnable action) {
			try {
				action.run();
			} catch (RuntimeException | Error failure) {
				close();
				throw failure;
			}
		}

		TestUtil.Connected escapePlayer(int east, String name) {
			var connection = TestUtil.connect(level, Vec3.atBottomCenterOf(origin.east(east)), name);
			escapePlayers.add(connection);
			connection.player().setGameMode(GameType.SURVIVAL);
			return connection;
		}

		void set(BlockPos pos, BlockState state) {
			originals.putIfAbsent(pos.immutable(), level.getBlockState(pos));
			level.setBlockAndUpdate(pos, state);
		}

		SensitiveMob lost() {
			var mob = SensitiveKind.LOST.type().create(level, EntitySpawnReason.COMMAND);
			mob.setPersistenceRequired();
			mob.setPos(Vec3.atBottomCenterOf(origin));
			level.addFreshEntity(mob);
			return mob;
		}

		TestUtil.Connected player(int east, String name) {
			var connection = TestUtil.connect(level, Vec3.atBottomCenterOf(origin.east(east)), name);
			connection.player().setGameMode(GameType.SURVIVAL);
			return connection;
		}

		List<SensitiveMob> defenders() {
			return level.getEntitiesOfClass(SensitiveMob.class, area,
				mob -> mob.isAlive() && mob.isLostDefender());
		}

		@Override
		public void close() {
			try {
				for (var connection : escapePlayers) {
					if (!connection.player().isRemoved()) connection.leave();
				}
			} finally {
				try {
					level.getEntitiesOfClass(SensitiveMob.class, area).forEach(SensitiveMob::discard);
					level.getEntitiesOfClass(ItemEntity.class, area).forEach(ItemEntity::discard);
					level.getEntitiesOfClass(ExperienceOrb.class, area).forEach(ExperienceOrb::discard);
					originals.forEach(level::setBlockAndUpdate);
				} finally {
					escapeChunks.forEach(chunk ->
						level.getChunkSource().removeTicketWithRadius(escapeTicket, chunk, ENTITY_TICKING_RADIUS));
				}
			}
		}
	}
}
