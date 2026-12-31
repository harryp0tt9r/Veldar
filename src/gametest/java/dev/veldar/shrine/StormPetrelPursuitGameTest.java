package dev.veldar.shrine;

import dev.veldar.test.TestUtil;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.Vec3;

public final class StormPetrelPursuitGameTest {
	@GameTest(padding = 32, maxTicks = 140)
	public void followsTheConfirmedShooterAndKeepsTheOriginalDash(GameTestHelper helper) {
		var scene = place(helper);
		var connection = connect(helper, scene.center().add(9, 0, 0));
		var player = connection.player();
		Vec3 corner = player.position();
		helper.startSequence()
			.thenWaitUntil(() -> assertPresent(helper, scene))
			.thenExecute(() -> {
				var spirit = spirit(helper, scene);
				arrowHit(helper, spirit, player, 3);
				helper.assertTrue(spirit.stormTarget() == null, "one hit cannot lock");
				arrowHit(helper, spirit, player, 6);
				helper.assertValueEqual(spirit.stormTarget(), player.getUUID(), "two confirmed distant hits lock on the shooter");
			})
			.thenWaitUntil(() -> {
				var spirit = spirit(helper, scene);
				helper.assertValueEqual(spirit.phase(), DryWindSpirit.Phase.WINDUP, "Storm Petrel reaches dash preparation");
				helper.assertTrue(spirit.getX() > scene.center().x + .75, "the boss moved towards the far corner");
				helper.assertTrue(spirit.markedGround().distanceToSqr(corner) < 1, "the dash marks the shooter's corner");
				helper.assertTrue(spirit.stormTarget() == null, "preparing the dash ends pursuit");
			})
			.thenWaitUntil(() -> helper.assertValueEqual(spirit(helper, scene).phase(), DryWindSpirit.Phase.STRIKE, "the existing dash fires"))
			.thenExecute(() -> {
				try {
					var spirit = spirit(helper, scene);
					var level = helper.getLevel();
					var link = spirit.getAttachedOrThrow(ShrineTrials.BOSS);
					helper.assertTrue(ShrineTrials.inArena(spirit, link), "the dash stays in the arena");
					spirit.hurtServer(level, level.damageSources().playerAttack(player), 300);
					var chest = (ChestBlockEntity) level.getBlockEntity(scene.reward());
					ShrineTrials.open(player, chest);
					helper.assertValueEqual(chest.getItem(0).get(MasterImprint.MASTER), ShrineMasters.STORM_PETREL.id(),
						"the defeated Storm Petrel grants its own imprint");
					chest.removeItem(0, 1);
					ShrineTrials.open(player, chest);
					helper.assertTrue(chest.isEmpty(), "the reward is granted once");
				} finally {
					connection.leave();
				}
			}).thenSucceed();
	}

	@GameTest(padding = 32, maxTicks = 100)
	public void alternatingShootersCannotRedirectPursuit(GameTestHelper helper) {
		var scene = place(helper);
		var first = connect(helper, scene.center().add(9, 0, 0));
		var second = connect(helper, scene.center().add(-9, 0, 0));
		helper.startSequence()
			.thenWaitUntil(() -> assertPresent(helper, scene))
			.thenExecute(() -> {
				var spirit = spirit(helper, scene);
				arrowHit(helper, spirit, first.player(), 3);
				arrowHit(helper, spirit, second.player(), 6);
				helper.assertTrue(spirit.stormTarget() == null, "hits by different players do not combine");
				arrowHit(helper, spirit, first.player(), 9);
				helper.assertValueEqual(spirit.stormTarget(), first.player().getUUID(), "A/B/A locks on A");
				arrowHit(helper, spirit, second.player(), 12);
				helper.assertValueEqual(spirit.stormTarget(), first.player().getUUID(), "A/B/A/B cannot switch the lock");
			})
			.thenWaitUntil(() -> {
				var spirit = spirit(helper, scene);
				helper.assertTrue(spirit.getX() > scene.center().x, "the boss moves toward A");
				helper.assertTrue(spirit.getNavigation().isInProgress(), "the boss is following the path to A");
				helper.assertTrue(spirit.stormTarget() != null, "the lock remains active on the way");
			}).thenExecute(() -> {
				first.player().snapTo(scene.center().add(13, 0, 0));
			})
			.thenExecuteAfter(3, () -> {
				try {
					var spirit = spirit(helper, scene);
					helper.assertTrue(spirit.stormTarget() == null, "leaving the arena releases A");
					arrowHit(helper, spirit, second.player(), 15);
					arrowHit(helper, spirit, second.player(), 18);
					helper.assertTrue(spirit.stormTarget() == null, "the cooldown prevents immediate reacquisition");
				} finally {
					first.leave();
					second.leave();
				}
			}).thenSucceed();
	}

	@GameTest(padding = 32, maxTicks = 140)
	public void followsTheShooterFromTheOppositeEdgeOfTheWideArena(GameTestHelper helper) {
		var scene = place(helper, 4);
		// Keep both corners in the ticking chunk used by the GameTest fixture.
		var west = scene.center().add(-6.5, 0, -6.5);
		var east = scene.center().add(6.5, 0, 6.5);
		var connection = connect(helper, west);
		var player = connection.player();
		helper.startSequence()
			.thenWaitUntil(() -> {
				assertPresent(helper, scene);
				helper.assertTrue(spirit(helper, scene).engaged(), "arena entry starts the encounter");
			})
			.thenExecute(() -> {
				var spirit = spirit(helper, scene);
				var link = spirit.getAttachedOrThrow(ShrineTrials.BOSS);
				helper.assertValueEqual(ShrineTrials.arenaRadius(link), 12, "this layout has the larger shrine arena");
				spirit.snapTo(east);
				spirit.getNavigation().stop();
				spirit.phase(DryWindSpirit.Phase.PURSUE, helper.getLevel().getGameTime(), 1);
				helper.assertTrue(ShrineTrials.inArena(player, link) && ShrineTrials.inArena(spirit, link), "both opposite edges are inside the arena");
				helper.assertTrue(spirit.distanceToSqr(player) > 16 * 16, "the route exceeds the vanilla search range");
				helper.assertTrue(helper.getLevel().isPositionEntityTicking(spirit.blockPosition()), "the boss's end of the route is ticking");
				arrowHit(helper, spirit, player, 3);
				arrowHit(helper, spirit, player, 6);
				helper.assertValueEqual(spirit.stormTarget(), player.getUUID(), "the shooter across the arena is locked");
			}).thenExecuteAfter(32, () -> {
				var spirit = spirit(helper, scene);
				helper.assertValueEqual(spirit.stormTarget(), player.getUUID(), "a valid long path does not count as failed attempts");
				Vec3 towardShooter = west.subtract(east).normalize();
				double progress = spirit.position().subtract(east).dot(towardShooter);
				helper.assertTrue(progress > 3, "the boss walks toward the opposite edge (moved " + progress + " blocks)");
				helper.assertTrue(ShrineTrials.inArena(spirit, spirit.getAttachedOrThrow(ShrineTrials.BOSS)), "the route stays inside the arena");
			}).thenWaitUntil(() -> {
				var spirit = spirit(helper, scene);
				helper.assertValueEqual(spirit.phase(), DryWindSpirit.Phase.WINDUP, "the boss reaches striking distance across the arena");
				helper.assertTrue(spirit.markedGround().distanceToSqr(west) < 1, "the dash still aims at the locked shooter");
			}).thenExecute(connection::leave).thenSucceed();
	}

	@GameTest(padding = 32, maxTicks = 130)
	public void followsTheShooterWhoseBlockCenterIsOutsideTheArena(GameTestHelper helper) {
		var scene = place(helper);
		var corner = scene.center().add(-7.55, 0, 6.51);
		var connection = connect(helper, corner);
		var player = connection.player();
		helper.startSequence()
			.thenWaitUntil(() -> {
				assertPresent(helper, scene);
				helper.assertTrue(spirit(helper, scene).engaged(), "arena entry starts the encounter");
			})
			.thenExecute(() -> {
				var spirit = spirit(helper, scene);
				var link = spirit.getAttachedOrThrow(ShrineTrials.BOSS);
				helper.assertTrue(ShrineTrials.inArena(player, link), "the shooter's real position is inside the arena");
				helper.assertFalse(ShrineTrials.inArena(Vec3.atBottomCenterOf(player.blockPosition()), link),
					"the center of the shooter's block is outside the arena");
				helper.assertValueEqual(player.chunkPosition(), spirit.chunkPosition(), "the whole route is in the ticking chunk");
				arrowHit(helper, spirit, player, 3);
				arrowHit(helper, spirit, player, 6);
				helper.assertTrue(player.getUUID().equals(spirit.stormTarget()), "the shooter at the boundary is locked");
			}).thenWaitUntil(() -> {
				var spirit = spirit(helper, scene);
				helper.assertTrue(player.getUUID().equals(spirit.stormTarget()), "the lock remains on the shooter while navigating");
				var navigation = spirit.getNavigation();
				helper.assertTrue(navigation.isInProgress(), "the boss walks to a nearby reachable point");
				var path = navigation.getPath();
				var link = spirit.getAttachedOrThrow(ShrineTrials.BOSS);
				for (int index = 0; index < path.getNodeCount(); index++) {
					helper.assertTrue(ShrineTrials.inArena(Vec3.atBottomCenterOf(path.getNodePos(index)), link),
						"every point in the route stays inside the arena");
				}
			}).thenWaitUntil(() -> {
				var spirit = spirit(helper, scene);
				helper.assertValueEqual(spirit.phase(), DryWindSpirit.Phase.WINDUP, "the boss approaches and prepares the dash");
				helper.assertTrue(spirit.markedGround().distanceToSqr(corner) < 1, "the dash aims at the player at the edge");
			}).thenExecute(connection::leave).thenSucceed();
	}

	private static void arrowHit(GameTestHelper helper, DryWindSpirit spirit, ServerPlayer shooter, float amount) {
		var level = helper.getLevel();
		var arrow = new Arrow(level, shooter, new ItemStack(Items.ARROW), new ItemStack(Items.BOW));
		arrow.setPos(spirit.getX(), spirit.getY() + 1, spirit.getZ());
		helper.assertTrue(spirit.hurtServer(level, level.damageSources().arrow(arrow, shooter), amount), "the arrow damage was accepted");
	}

	private static Scene place(GameTestHelper helper) {
		return place(helper, 0);
	}

	private static Scene place(GameTestHelper helper, int siteOffset) {
		var level = helper.getLevel();
		var fixture = helper.absolutePos(new BlockPos(2, 1, 2));
		var chunk = ChunkPos.containing(fixture);
		var center = new BlockPos(chunk.getMinBlockX() + 8, fixture.getY(), chunk.getMinBlockZ() + 8);
		for (int x = -13; x <= 13; x++) {
			for (int z = -10; z <= 10; z++) {
				var floor = center.offset(x, -1, z);
				level.setBlockAndUpdate(floor, Blocks.STONE.defaultBlockState());
				for (int y = 1; y <= 3; y++) level.setBlockAndUpdate(floor.above(y), Blocks.AIR.defaultBlockState());
			}
		}
		var reward = center.offset(1, 0, 7);
		level.setBlockAndUpdate(reward, Blocks.CHEST.defaultBlockState());
		var site = center.east(siteOffset);
		ShrineTrials.placeDemoSite(level, site, center, reward, ShrineMasters.STORM_PETREL.id());
		return new Scene(new ShrineTrialData.Site(level, site), Vec3.atBottomCenterOf(center), reward);
	}

	private static TestUtil.Connected connect(GameTestHelper helper, Vec3 point) {
		var player = TestUtil.connect(helper);
		player.player().setGameMode(GameType.SURVIVAL);
		player.player().connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
		player.player().snapTo(point);
		return player;
	}

	private static void assertPresent(GameTestHelper helper, Scene scene) {
		helper.assertTrue(spirit(helper, scene) != null, "the untouched platform spawns Storm Petrel");
	}

	private static DryWindSpirit spirit(GameTestHelper helper, Scene scene) {
		var level = helper.getLevel();
		var attempt = ShrineTrialData.get(level).attempt(scene.site()).orElse(null);
		return attempt == null ? null : (DryWindSpirit) level.getEntity(attempt.boss());
	}

	private record Scene(ShrineTrialData.Site site, Vec3 center, BlockPos reward) {
	}
}
