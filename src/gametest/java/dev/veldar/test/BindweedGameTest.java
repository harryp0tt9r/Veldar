package dev.veldar.test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import org.apache.commons.io.FileUtils;
import org.jspecify.annotations.Nullable;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.server.packs.PackType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.fabric.impl.networking.RegistrationPayload;

import dev.veldar.artifact.Artifacts;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.data.MasterRegistry;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.mana.ManaHooks;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.ManaStats;
import dev.veldar.net.BindweedTargetRequestPayload;
import dev.veldar.net.BindweedTargetViewPayload;
import dev.veldar.net.BindweedTargetViewPayload.Status;
import dev.veldar.net.BindweedVisualPayload;
import dev.veldar.path.PathCrawler;
import dev.veldar.power.DispatchReport;
import dev.veldar.power.KeyPressHandler;
import dev.veldar.power.PowerKey;
import dev.veldar.power.PowerPreferences;
import dev.veldar.serpent.Bindweed;
import dev.veldar.serpent.BindweedTargetService;
import dev.veldar.sign.Sign;
import dev.veldar.sign.SignIds;
import dev.veldar.sign.SignService;
import dev.veldar.upgrade.UpgradeStep;
import dev.veldar.upgrade.Upgrades;

/** Server trail, accounting, and loaded-air traversal through the real X dispatcher. */
public class BindweedGameTest {
	@GameTest(setupTicks = 5, maxTicks = 140)
	public void routeBillsHalfSecondPassesThenStopsAtTheOre(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer player = miner(helper, 2);
			boolean started = false;
			try {
				tunnel(scene, 10);
				BlockPos target = scene.set(10, 1, 2, Blocks.DEEPSLATE_IRON_ORE);
				choose(helper, player, "iron");
				press(helper, player, DispatchReport.Outcome.FIRED, SignIds.BINDWEED);
				helper.assertValueEqual(spent(player), 600L, "the only charge on the activation tick is the search");
				helper.assertTrue(CooldownService.ready(player, Bindweed.POWER), "no lock while following the trail");
				Sign sign = SignService.signs(player).getFirst();
				helper.assertValueEqual(sign.id(), SignIds.BINDWEED, "the active sign");
				helper.assertValueEqual(sign.total(), 1200, "60-second ring");
				helper.assertTrue(sign.number() > 0, "live distance");

				helper.runAfterDelay(1, () -> helper.assertValueEqual(spent(player), 600L, "the first road debit waits half a second"));
				helper.runAfterDelay(101, () -> {
					helper.assertValueEqual(spent(player), 850L, "five seconds cost 2.50 after the search");
					move(helper, player, 8);
				});
				helper.runAfterDelay(111, () -> {
					try {
						helper.assertFalse(Bindweed.active(player), "arriving ends the trail");
						helper.assertFalse(SignService.has(player, SignIds.BINDWEED), "arrival clears the distance");
						helper.assertTrue(SignService.has(player, SignIds.BINDWEED_ARRIVED), "arrival shows the confirmation icon");
						helper.assertValueEqual(spent(player), 850L, "there is no debit on the arrival pass or afterwards");
						helper.assertTrue(scene.is(target, Blocks.DEEPSLATE_IRON_ORE), "arrival preserves the ore");
						helper.assertTrue(CooldownService.ready(player, Bindweed.POWER), "arrival leaves the next search available");
					} finally {
						done(scene, player);
					}
					helper.succeed();
				});
				started = true;
			} finally {
				if (!started) done(scene, player);
			}
		}, "great_serpent", "dry_wind");
	}

	@GameTest(setupTicks = 7, padding = 48)
	public void unknownAndUnaffordableLeaveManaAndLockUntouchedThenXAlwaysReleases(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer player = miner(helper, 2);
			try (BlockScene scene = new BlockScene(helper)) {
				tunnel(scene, 6);
				scene.set(6, 1, 2, Blocks.IRON_ORE);
				helper.assertValueEqual(target(player, true, "gold").status(), Status.ORE_UNAVAILABLE, "unknown gold is rejected on write");
				// A choice made earlier under a different loadout may still be in the player save.
				player.setAttached(VeldarAttachments.BINDWEED_TARGET, "gold");
				press(helper, player, DispatchReport.Outcome.REFUSED, SignIds.BINDWEED_UNAVAILABLE);
				choose(helper, player, "iron");
				ManaService.set(player, 601);
				press(helper, player, DispatchReport.Outcome.REFUSED, SignIds.BINDWEED_REFUSED);
				helper.assertValueEqual(ManaService.centi(player), 601, "neither refusal spends");
				helper.assertTrue(CooldownService.ready(player, Bindweed.POWER), "neither refusal locks");

				ManaService.fill(player);
				press(helper, player, DispatchReport.Outcome.FIRED, SignIds.BINDWEED);
				player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.STICK));
				for (int press = 0; press < KeyPressHandler.MAX_PRESSES; press++) KeyPressHandler.handle(player, PowerKey.H);
				press(helper, player, DispatchReport.Outcome.FIRED, SignIds.BINDWEED_STOPPED);
				helper.assertFalse(Bindweed.active(player), "X cancelled despite the hand change and throttle");
				helper.assertValueEqual(spent(player), 600L, "the cancelled search is not refunded");
				helper.assertValueEqual(CooldownService.remainingTicks(player, Bindweed.POWER), 0, "the next search is available immediately");
				helper.assertFalse(SignService.has(player, SignIds.BINDWEED), "release clears the sign");
			} finally {
				done(player);
			}
		}, "great_serpent", "dry_wind");
		helper.succeed();
	}

	@GameTest(setupTicks = 9, maxTicks = 50)
	public void nearerSealedOreWinsAndTheWallEndsTheTrailWithoutAnotherCharge(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer player = miner(helper, 2);
			boolean started = false;
			try {
				tunnel(scene, 10);
				BlockPos exposed = scene.set(10, 1, 2, Blocks.IRON_ORE);
				scene.cube(5, 0, 3, 3, 4, 4, Blocks.STONE);
				BlockPos sealed = scene.set(6, 1, 5, Blocks.DEEPSLATE_IRON_ORE);
				BlockPos wall = scene.abs(6, 1, 3);
				press(helper, player, DispatchReport.Outcome.FIRED, SignIds.BINDWEED);
				helper.assertValueEqual(SignService.signs(player).getFirst().number(), 6, "the nearer sealed iron is the target");
				helper.assertValueEqual(spent(player), 600L, "the target tier is charged once");

				move(helper, player, 6);
				helper.runAfterDelay(11, () -> {
					try {
						assertEnded(helper, player, 600L, "wall reached");
						Sign sign = SignService.signs(player).getFirst();
						helper.assertValueEqual(sign.id(), SignIds.BINDWEED_WALL, "the wall gets its own result");
						helper.assertValueEqual(sign.number(), 2, "two blocks from the marked wall to ore");
						helper.assertTrue(scene.is(wall, Blocks.STONE), "the trail preserves the barrier");
						helper.assertTrue(scene.is(sealed, Blocks.DEEPSLATE_IRON_ORE), "the trail preserves the buried ore");
						helper.assertTrue(scene.is(exposed, Blocks.IRON_ORE), "the farther ore is untouched");
					} finally {
						done(scene, player);
					}
					helper.succeed();
				});
				started = true;
			} finally {
				if (!started) done(scene, player);
			}
		}, "great_serpent", "dry_wind");
	}

	@GameTest(setupTicks = 13, maxTicks = 50)
	public void reachingTheCeilingFaceStopsTheTrailWithoutAnotherCharge(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer player = miner(helper, 2);
			boolean started = false;
			try {
				tunnel(scene, 10);
				scene.cube(5, 3, 1, 3, 3, 3, Blocks.STONE);
				BlockPos ceiling = scene.abs(6, 3, 2);
				BlockPos ore = scene.set(6, 4, 2, Blocks.IRON_ORE);
				choose(helper, player, "iron");
				press(helper, player, DispatchReport.Outcome.FIRED, SignIds.BINDWEED);
				move(helper, player, 6);
				helper.runAfterDelay(11, () -> {
					try {
						assertEnded(helper, player, 600L, "the miner reached the ceiling marker");
						Sign sign = SignService.signs(player).getFirst();
						helper.assertValueEqual(sign.id(), SignIds.BINDWEED_WALL, "the roof gets the barrier result");
						helper.assertValueEqual(sign.number(), 1, "one block from ceiling to ore");
						helper.assertTrue(scene.is(ceiling, Blocks.STONE), "the ceiling remains intact");
						helper.assertTrue(scene.is(ore, Blocks.IRON_ORE), "the ore remains intact");
					} finally {
						done(scene, player);
					}
					helper.succeed();
				});
				started = true;
			} finally {
				if (!started) done(scene, player);
			}
		}, "great_serpent", "dry_wind");
	}

	@GameTest(setupTicks = 17, maxTicks = 50)
	public void aDiagonalVeinMarksTheReachableSideWallBeforeTheDrop(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer player = miner(helper, 2);
			boolean started = false;
			try {
				scene.cube(1, -4, 1, 2, 7, 12, Blocks.AIR);
				scene.cube(2, 0, 2, 1, 1, 5, Blocks.STONE);
				scene.cube(3, 0, 1, 3, 4, 12, Blocks.STONE);
				BlockPos wall = scene.abs(3, 1, 6);
				BlockPos ore = scene.set(4, 1, 11, Blocks.IRON_ORE);
				choose(helper, player, "iron");
				press(helper, player, DispatchReport.Outcome.FIRED, SignIds.BINDWEED);
				Vec3 end = helper.absoluteVec(new Vec3(2.5, 1, 6.5));
				player.snapTo(end.x, end.y, end.z);
				helper.runAfterDelay(11, () -> {
					try {
						assertEnded(helper, player, 600L, "the miner reached the wall beside the ledge");
						Sign sign = SignService.signs(player).getFirst();
						helper.assertValueEqual(sign.id(), SignIds.BINDWEED_WALL, "the side wall gets the barrier result");
						helper.assertValueEqual(sign.number(), 6, "distance from the ledge wall to the vein");
						helper.assertTrue(scene.is(wall, Blocks.STONE), "the wall remains intact");
						helper.assertTrue(scene.is(ore, Blocks.IRON_ORE), "the ore remains intact");
					} finally {
						done(scene, player);
					}
					helper.succeed();
				});
				started = true;
			} finally {
				if (!started) done(scene, player);
			}
		}, "great_serpent", "dry_wind");
	}

	@GameTest(setupTicks = 31, padding = 48)
	public void savedTargetFiltersOutCloserOreDespiteAnOffhandSample(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer player = miner(helper, 2);
			try (BlockScene scene = new BlockScene(helper)) {
				tunnel(scene, 10);
				scene.set(5, 1, 3, Blocks.COAL_ORE);
				scene.set(10, 1, 2, Blocks.DEEPSLATE_IRON_ORE);
				choose(helper, player, "iron");
				player.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.COAL));
				press(helper, player, DispatchReport.Outcome.FIRED, SignIds.BINDWEED);
				helper.assertValueEqual(SignService.signs(player).getFirst().number(), 9, "saved iron selects the farther deepslate iron");
				choose(helper, player, "coal");
				helper.assertValueEqual(SignService.signs(player).getFirst().number(), 9, "changing the target leaves the active path in place");
				helper.assertValueEqual(spent(player), 600L, "neither choice spent any Ether");
				press(helper, player, DispatchReport.Outcome.FIRED, SignIds.BINDWEED_STOPPED);
				press(helper, player, DispatchReport.Outcome.FIRED, SignIds.BINDWEED);
				helper.assertValueEqual(SignService.signs(player).getFirst().number(), 4, "the next search picks coal");
			} finally {
				done(player);
			}
		}, "great_serpent", "dry_wind");
		helper.succeed();
	}

	@GameTest(setupTicks = 33, padding = 48)
	public void searchRadiusMeasuresTheOreFromTheCastRatherThanThePathToItsFace(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer player = miner(helper, 2);
			try (BlockScene scene = new BlockScene(helper)) {
				tunnel(scene, 35);
				scene.set(35, 1, 2, Blocks.IRON_ORE);
				choose(helper, player, "iron");
				press(helper, player, DispatchReport.Outcome.FIRED, SignIds.BINDWEED_EMPTY);
				helper.assertValueEqual(spent(player), 200L, "ore 33 blocks away is out of radius despite its reachable face");
				helper.assertValueEqual(CooldownService.remainingTicks(player, Bindweed.POWER), 0, "the empty search leaves the next search available");

				scene.set(34, 1, 2, Blocks.IRON_ORE);
				press(helper, player, DispatchReport.Outcome.FIRED, SignIds.BINDWEED);
				helper.assertValueEqual(spent(player), 800L, "ore exactly 32 blocks away starts the normal trail");
			} finally {
				done(player);
			}
		}, "great_serpent", "dry_wind");
		helper.succeed();
	}

	@GameTest(setupTicks = 37)
	public void unsafeStepsCutTheWalkableRoute(GameTestHelper helper) {
		try (BlockScene scene = new BlockScene(helper)) {
			tunnel(scene, 10);
			scene.set(6, 1, 3, Blocks.LAVA);
			BlockPos origin = scene.abs(2, 1, 2);
			BlockPos goal = scene.abs(8, 1, 2);
			var lava = PathCrawler.search(scene.level, origin, 32, cell -> cell.equals(goal) ? cell : null, null);
			helper.assertTrue(!lava.busy() && lava.route() == null, "an adjacent lava block cuts the only route");

			scene.set(6, 1, 3, Blocks.STONE);
			scene.set(6, 0, 2, Blocks.AIR);
			scene.set(6, -1, 2, Blocks.AIR);
			scene.set(6, -2, 2, Blocks.AIR);
			scene.set(6, -3, 2, Blocks.AIR);
			scene.set(6, -4, 2, Blocks.STONE);
			var drop = PathCrawler.search(scene.level, origin, 32, cell -> cell.equals(goal) ? cell : null, null);
			helper.assertTrue(!drop.busy() && drop.route() == null, "a drop over three blocks cuts the route");
		}
		helper.succeed();
	}

	@GameTest(setupTicks = 11)
	public void budgetIsSharedAndTheServiceNeverLoadsAnUnavailableCell(GameTestHelper helper) {
		BlockPos unavailable = new BlockPos(10000000, helper.getLevel().getSeaLevel(), 10000000);
		int chunkX = unavailable.getX() >> 4;
		int chunkZ = unavailable.getZ() >> 4;
		helper.assertTrue(helper.getLevel().getChunkSource().getChunkNow(chunkX, chunkZ) == null, "test starts with an unloaded chunk");
		for (int search = 0; search < PathCrawler.SEARCHES_PER_TICK; search++) {
			var result = PathCrawler.search(helper.getLevel(), unavailable, 32, cell -> cell, null);
			helper.assertFalse(result.busy(), "the first four searches are admitted");
			helper.assertTrue(result.route() == null, "an unavailable origin cannot become a route");
		}
		var refused = PathCrawler.search(helper.getLevel(), unavailable, 32, cell -> cell, null);
		helper.assertTrue(refused.busy() && refused.route() == null, "the fifth search in the same tick is refused");
		helper.assertTrue(helper.getLevel().getChunkSource().getChunkNow(chunkX, chunkZ) == null, "the searches did not load it");
		helper.succeed();
	}

	@GameTest(setupTicks = 13, maxTicks = 330, padding = 48)
	public void standingStillEndsAnActiveTrailWithoutRefund(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer player = miner(helper, 2);
			boolean started = false;
			try {
				tunnel(scene, 10);
				scene.set(10, 1, 2, Blocks.COAL_ORE);
				choose(helper, player, "coal");
				ManaService.set(player, ManaService.maxCenti(player));
				press(helper, player, DispatchReport.Outcome.FIRED, SignIds.BINDWEED);
				helper.runAfterDelay(301, () -> {
					try {
						helper.assertFalse(Bindweed.active(player), "15 seconds without progress ends the road");
						helper.assertTrue(CooldownService.ready(player, Bindweed.POWER), "idle leaves the next search available");
						helper.assertValueEqual(spent(player), 1325L, "only the prior 29 half-second passes were paid");
					} finally {
						done(scene, player);
					}
					helper.succeed();
				});
				started = true;
			} finally {
				if (!started) done(scene, player);
			}
		}, "great_serpent", "dry_wind");
	}

	@GameTest(setupTicks = 15, maxTicks = 65)
	public void priceMultiplierAppliesToBothSearchAndRoadAndAChangedPathStopsBeforePayment(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer player = miner(helper, 2);
			boolean started = false;
			var normal = ManaHooks.setCostMultiplier((owner, grant) -> owner == player && grant.power().equals(Bindweed.POWER) ? 1.5 : 1);
			try {
				tunnel(scene, 10);
				scene.set(10, 1, 2, Blocks.COPPER_ORE);
				press(helper, player, DispatchReport.Outcome.FIRED, SignIds.BINDWEED);
				helper.assertValueEqual(spent(player), 900L, "the search uses the multiplier");
				helper.runAfterDelay(21, () -> {
					helper.assertValueEqual(spent(player), 975L, "a second of road uses the same multiplier with carried hundredths");
					scene.set(6, 1, 2, Blocks.STONE);
				});
				helper.runAfterDelay(31, () -> {
					try {
						helper.assertFalse(Bindweed.active(player), "the trail stops on a newly blocked cell");
						helper.assertValueEqual(spent(player), 975L, "route safety is checked before the next debit");
						helper.assertTrue(CooldownService.ready(player, Bindweed.POWER), "a broken route leaves the next search available");
					} finally {
						ManaHooks.setCostMultiplier(normal);
						done(scene, player);
					}
					helper.succeed();
				});
				started = true;
			} finally {
				if (!started) {
					ManaHooks.setCostMultiplier(normal);
					done(scene, player);
				}
			}
		}, "great_serpent", "dry_wind");
	}

	@GameTest(setupTicks = 17, maxTicks = 85, padding = 48)
	public void stageThreeUsesItsLongerRouteAndCombinesAvailableUpgradeParams(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer player = miner(helper, 2);
			boolean started = false;
			var master = TestUtil.id("great_serpent");
			var tuning = TestUtil.id("test_bindweed_value");
			var saved = Upgrades.table();
			var stageStep = new UpgradeStep(master, Optional.of(2), Optional.empty(), 0, List.of(),
				Map.of("bindweed.ore.gold", 1F));
			var tuningStep = new UpgradeStep(master, Optional.empty(), Optional.of(tuning), 3, List.of(),
				Map.of("bindweed.ore.diamond", 1F, "bindweed.prefer_valuable", 1F));
			var chunks = scene.level.getChunkSource();
			var trailChunks = new LinkedHashSet<ChunkPos>();
			Runnable cleanUp = () -> {
				done(scene, player);
				for (ChunkPos chunk : trailChunks) chunks.removeTicketWithRadius(TicketType.FORCED, chunk, 0);
			};
			try {
				Upgrades.publish(UpgradeTestUtil.table(stageStep, tuningStep));
				MasterRegistry registry = TestUtil.registry(helper);
				registry.addTuning(master, tuning);
				// The long fixture extends beyond the test template's own loaded area.
				for (int x = 1; x <= 42; x++) {
					for (int z = 1; z <= 3; z++) trailChunks.add(ChunkPos.containing(scene.abs(x, 1, z)));
				}
				for (ChunkPos chunk : trailChunks) chunks.addTicketWithRadius(TicketType.FORCED, chunk, 0);
				tunnel(scene, 42);
				scene.set(5, 1, 3, Blocks.GOLD_ORE);
				scene.set(42, 1, 2, Blocks.DIAMOND_ORE);
				helper.assertValueEqual(target(player, true, "diamond").status(), Status.ORE_UNAVAILABLE,
					"the current stage cannot save diamond");
				player.setAttached(VeldarAttachments.BINDWEED_TARGET, "diamond");
				press(helper, player, DispatchReport.Outcome.REFUSED, SignIds.BINDWEED_UNAVAILABLE);
				helper.assertValueEqual(spent(player), 0L, "a tuning requiring stage three is unavailable at stage two");

				registry.setStage(master, 3);
				helper.assertValueEqual(target(player, true, "gold").status(), Status.OK, "the stage-two ore bonus remains available");
				choose(helper, player, null);
				player.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.DIAMOND));
				press(helper, player, DispatchReport.Outcome.FIRED, SignIds.BINDWEED);
				helper.assertValueEqual(SignService.signs(player).getFirst().number(), 41, "free search prefers the farther exposed diamond over nearby gold");
				helper.assertValueEqual(spent(player), 1200L, "the open search pays for the exposed high-tier destination");
				Bindweed.cancel(player);
				ManaService.fill(player);
				choose(helper, player, "diamond");
				press(helper, player, DispatchReport.Outcome.FIRED, SignIds.BINDWEED);
				helper.assertValueEqual(SignService.signs(player).getFirst().number(), 41, "stage three reaches diamond around 40 blocks away");
				helper.assertValueEqual(spent(player), 2400L, "the specific high-tier cast also costs twelve");
				helper.runAfterDelay(41, () -> {
					try {
						helper.assertTrue(Bindweed.active(player), "the long trail stays live");
						helper.assertValueEqual(spent(player), 2475L, "two seconds of stage-three road cost 0.75");
					} finally {
						cleanUp.run();
					}
					helper.succeed();
				});
				started = true;
			} finally {
				Upgrades.restore(saved);
				if (!started) cleanUp.run();
			}
		}, "great_serpent", "dry_wind");
	}

	@GameTest(setupTicks = 19, maxTicks = 255)
	public void pickaxeCanChangeHandsButAfterFiveSecondsWithoutOneTheRoadEnds(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer player = miner(helper, 2);
			boolean started = false;
			try {
				tunnel(scene, 10);
				scene.set(10, 1, 2, Blocks.IRON_ORE);
				ItemStack original = player.getMainHandItem();
				press(helper, player, DispatchReport.Outcome.FIRED, SignIds.BINDWEED);
				player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.STICK));
				player.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.IRON_PICKAXE));
				helper.runAfterDelay(111, () -> {
					helper.assertTrue(Bindweed.active(player), "off-hand pickaxe keeps the trail alive");
					original.setCount(0);
					player.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
				});
				helper.runAfterDelay(221, () -> {
					try {
						helper.assertFalse(Bindweed.active(player), "over five seconds with no pickaxe ends the road");
						helper.assertFalse(SignService.has(player, SignIds.BINDWEED), "the sign is cleared");
						helper.assertValueEqual(spent(player), 1125L, "only the prior half-second passes were paid");
					} finally {
						done(scene, player);
					}
					helper.succeed();
				});
				started = true;
			} finally {
				if (!started) done(scene, player);
			}
		}, "great_serpent", "dry_wind");
	}

	@GameTest(setupTicks = 35, padding = 48)
	public void oreAcrossTheWorldBorderDoesNotStartATrail(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer player = miner(helper, 2);
			var border = helper.getLevel().getWorldBorder();
			double oldX = border.getCenterX();
			double oldZ = border.getCenterZ();
			double oldSize = border.getSize();
			try (BlockScene scene = new BlockScene(helper)) {
				tunnel(scene, 10);
				BlockPos ore = scene.set(10, 1, 2, Blocks.IRON_ORE);
				choose(helper, player, "iron");
				border.setCenter(ore.getX() - 16, ore.getZ() + 0.5);
				border.setSize(32);
				helper.assertTrue(border.isWithinBounds(ore.west()), "the last air cell is inside the border");
				helper.assertFalse(border.isWithinBounds(ore), "only the ore is outside");
				press(helper, player, DispatchReport.Outcome.FIRED, SignIds.BINDWEED_EMPTY);
				helper.assertFalse(Bindweed.active(player), "the ore across the border cannot start a trail");
				helper.assertValueEqual(spent(player), 200L, "the unreachable ore costs only the empty search");
			} finally {
				border.setCenter(oldX, oldZ);
				border.setSize(oldSize);
				done(player);
			}
		}, "great_serpent", "dry_wind");
		helper.succeed();
	}

	@GameTest(setupTicks = 21, maxTicks = 50)
	public void aDryFlaskEndsTheTrailWithoutGoingNegative(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer player = miner(helper, 2);
			boolean started = false;
			try {
				tunnel(scene, 10);
				scene.set(10, 1, 2, Blocks.COPPER_ORE);
				press(helper, player, DispatchReport.Outcome.FIRED, SignIds.BINDWEED);
				ManaService.warm(player);
				ManaService.set(player, 10);
				helper.runAfterDelay(11, () -> {
					try {
						helper.assertValueEqual(ManaService.centi(player), 0, "a failed full debit takes only what was present");
						assertEnded(helper, player, 610L, "dry flask");
						helper.assertValueEqual(SignService.signs(player).stream().map(Sign::id).toList(), List.of(SignIds.BINDWEED_REFUSED),
							"a failed deduction uses only the refusal sign");
					} finally {
						done(scene, player);
					}
					helper.succeed();
				});
				started = true;
			} finally {
				if (!started) done(scene, player);
			}
		}, "great_serpent", "dry_wind");
	}

	@GameTest(setupTicks = 23, maxTicks = 50)
	public void oreTakenBySomeoneElseEndsBeforeTheNextDebit(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer player = miner(helper, 2);
			boolean started = false;
			try {
				tunnel(scene, 10);
				BlockPos ore = scene.set(10, 1, 2, Blocks.NETHER_QUARTZ_ORE);
				press(helper, player, DispatchReport.Outcome.FIRED, SignIds.BINDWEED);
				scene.level.setBlockAndUpdate(ore, Blocks.AIR.defaultBlockState());
				helper.runAfterDelay(11, () -> {
					try {
						assertEnded(helper, player, 600L, "ore removed");
						helper.assertTrue(SignService.has(player, SignIds.BINDWEED_EMPTY), "removing the ore shows the empty icon");
					} finally {
						done(scene, player);
					}
					helper.succeed();
				});
				started = true;
			} finally {
				if (!started) done(scene, player);
			}
		}, "great_serpent", "dry_wind");
	}

	@GameTest(setupTicks = 25)
	public void deathDropsTheTrailSilentlyWithoutRefund(GameTestHelper helper) {
		verifySilentEnd(helper, connected -> {
			ServerPlayer player = connected.player();
			player.kill(player.level());
			helper.assertFalse(player.isAlive(), "the connected player died");
		}, false, "death");
	}

	@GameTest(setupTicks = 27)
	public void disconnectDropsTheTrailSilentlyWithoutRefund(GameTestHelper helper) {
		verifySilentEnd(helper, TestUtil.Connected::leave, true, "disconnect");
	}

	@GameTest(setupTicks = 29)
	public void changingDimensionDropsTheTrailSilentlyWithoutRefund(GameTestHelper helper) {
		verifySilentEnd(helper, connected -> {
			ServerPlayer player = connected.player();
			var nether = helper.getLevel().getServer().getLevel(Level.NETHER);
			helper.assertTrue(player.teleportTo(nether, 0.5, 100, 0.5, Set.of(), 0, 0, false), "teleport succeeds");
			helper.assertTrue(player.level() == nether, "the connected player changed dimension");
		}, false, "world change");
	}

	@GameTest(setupTicks = 34, maxTicks = 45)
	public void returningObserverReceivesTheSameStationaryRoute(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer caster = miner(helper, 2);
			var connected = TestUtil.connect(helper);
			ServerPlayer observer = connected.player();
			var scene = new BlockScene(helper);
			Runnable cleanup = () -> {
				done(scene, caster);
				connected.leave();
			};
			boolean started = false;
			try {
				tunnel(scene, 10);
				scene.set(10, 1, 2, Blocks.IRON_ORE);
				observer.connection.handleCustomPayload(new ServerboundCustomPayloadPacket(new RegistrationPayload(
					RegistrationPayload.REGISTER, List.of(BindweedVisualPayload.TYPE.id()))));
				connected.sent();
				press(helper, caster, DispatchReport.Outcome.FIRED, SignIds.BINDWEED);
				var first = visibleRoutes(connected).stream()
					.filter(state -> state.cells().contains(caster.blockPosition())).findFirst().orElseThrow();
				helper.assertValueEqual(first.progress(), 0, "the initial route reaches the observer");
				var nether = helper.getLevel().getServer().getLevel(Level.NETHER);
				Vec3 at = observer.position();
				helper.assertTrue(observer.teleportTo(nether, 0.5, 100, 0.5, Set.of(), 0, 0, false), "the observer leaves the Overworld");
				helper.assertTrue(observer.teleportTo(helper.getLevel(), at.x, at.y, at.z, Set.of(), 0, 0, false), "the same observer returns");
				helper.runAfterDelay(11, () -> {
					try {
						var returned = visibleRoutes(connected).stream().filter(state -> state.id().equals(first.id())).findFirst();
						helper.assertTrue(returned.isPresent(), "the route survives the observer’s dimension round trip");
						helper.assertValueEqual(returned.orElseThrow().progress(), first.progress(), "the caster did not move to cause the snapshot");
					} finally {
						cleanup.run();
					}
					helper.succeed();
				});
				started = true;
			} finally {
				if (!started) cleanup.run();
			}
		}, "great_serpent", "dry_wind");
	}

	@GameTest
	public void choicesArePrivateValidatedAndIndependentOfAbilityPriorities(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer player = miner(helper, 2);
			try {
				ItemStack pickaxe = player.getMainHandItem();
				UUID instance = Artifacts.data(pickaxe).instance();
				int ether = ManaService.centi(player);
				var preferences = new PowerPreferences(Map.of(
					PowerKey.X, new PowerPreferences.Choice(instance, Bindweed.POWER),
					PowerKey.Z, new PowerPreferences.Choice(UUID.randomUUID(), TestUtil.id("legacy_z")),
					PowerKey.H, new PowerPreferences.Choice(UUID.randomUUID(), TestUtil.id("legacy_h"))));
				player.setAttached(VeldarAttachments.POWER_PREFERENCES, preferences);
				var view = target(player, false, null);
				helper.assertValueEqual(view.saved(), Optional.empty(), "old players start in Auto");
				helper.assertValueEqual(view.ores().stream().map(BindweedTargetViewPayload.Ore::id).toList(),
					List.of("coal", "copper", "iron", "quartz"), "only ores available at stage two, in table order");

				choose(helper, player, "iron");
				var forbidden = target(player, true, "diamond");
				helper.assertValueEqual(forbidden.status(), Status.ORE_UNAVAILABLE, "diamond is not unlocked");
				helper.assertValueEqual(forbidden.saved(), Optional.of("iron"), "a rejected update preserves the saved ore");

				player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_PICKAXE));
				var clear = new BindweedTargetRequestPayload(UUID.randomUUID(), instance, true, Optional.empty());
				var lost = BindweedTargetService.request(player, clear);
				helper.assertValueEqual(lost.requestId(), clear.requestId(), "the response echoes the request id");
				helper.assertValueEqual(lost.status(), Status.ARTIFACT_UNAVAILABLE, "Auto also requires the same equipped artifact");
				helper.assertTrue(lost.ores().isEmpty(), "an invalid loadout exposes no ore choices");
				helper.assertValueEqual(lost.saved(), Optional.of("iron"), "removing the axe does not erase the setting");

				player.setItemSlot(EquipmentSlot.MAINHAND, pickaxe);
				var wrong = new BindweedTargetRequestPayload(UUID.randomUUID(), UUID.randomUUID(), true, Optional.of("copper"));
				helper.assertValueEqual(BindweedTargetService.request(player, wrong).status(), Status.ARTIFACT_UNAVAILABLE,
					"the request cannot write against another artifact instance");
				player.setGameMode(GameType.SPECTATOR);
				helper.assertValueEqual(BindweedTargetService.request(player, clear).status(), Status.ARTIFACT_UNAVAILABLE,
					"spectators cannot write settings");
				player.setGameMode(GameType.SURVIVAL);
				choose(helper, player, "copper");
				choose(helper, player, null);
				helper.assertFalse(player.hasAttached(VeldarAttachments.BINDWEED_TARGET), "Auto clears the personal attachment");
				helper.assertValueEqual(ManaService.centi(player), ether, "reading and choosing ores costs no Ether");
				helper.assertValueEqual(VeldarAttachments.preferences(player), preferences, "X, Z and H preferences are unchanged");
				helper.assertFalse(Bindweed.active(player), "choosing a target never starts a trail");
				helper.assertTrue(CooldownService.ready(player, Bindweed.POWER), "choosing a target never starts a cooldown");
			} finally {
				done(player);
			}
		}, "great_serpent", "dry_wind");
		helper.succeed();
	}

	@GameTest(setupTicks = 37, padding = 48)
	public void reloadRefusesRemovedOreAndAllowsTheNewTarget(GameTestHelper helper) throws IOException {
		MinecraftServer server = helper.getLevel().getServer();
		List<String> selectedPacks = List.copyOf(server.getPackRepository().getSelectedIds());
		Path pack = Files.createTempDirectory(Files.createDirectories(server.getWorldPath(LevelResource.DATAPACK_DIR)), "veldar-bindweed-");
		try {
			var format = SharedConstants.getCurrentVersion().packVersion(PackType.SERVER_DATA);
			String version = "[%d,%d]".formatted(format.major(), format.minor());
			Files.writeString(pack.resolve("pack.mcmeta"),
				"{\"pack\":{\"description\":\"Bindweed GameTest\",\"min_format\":%s,\"max_format\":%s}}".formatted(version, version));
			Path table = pack.resolve("data/veldar/vyun/ores.json");
			Files.createDirectories(table.getParent());
			Files.writeString(table, """
				{
					"a_locked": {"items": [], "blocks": ["minecraft:copper_ore"], "tier": "high"},
					"rich_copper": {"items": [], "blocks": ["minecraft:copper_ore"], "tier": "mid", "known": true}
				}
				""");
			TestUtil.withMasters(helper, () -> {
				FakePlayer player = miner(helper, 2);
				try (BlockScene scene = new BlockScene(helper)) {
					tunnel(scene, 10);
					scene.set(10, 1, 2, Blocks.COPPER_ORE);
					choose(helper, player, "iron");
					server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "reload");

					var view = target(player, false, null);
					helper.assertValueEqual(view.saved(), Optional.of("iron"), "/reload preserves the now unavailable choice");
					helper.assertValueEqual(view.ores().stream().map(BindweedTargetViewPayload.Ore::id).toList(),
						List.of("rich_copper"), "/reload publishes the new eligible ore");
					helper.assertValueEqual(target(player, true, "iron").status(), Status.ORE_UNAVAILABLE, "an old wheel cannot write removed iron");
					press(helper, player, DispatchReport.Outcome.REFUSED, SignIds.BINDWEED_UNAVAILABLE);
					helper.assertValueEqual(spent(player), 0L, "a removed ore cannot charge Ether");
					helper.assertTrue(CooldownService.ready(player, Bindweed.POWER), "the refusal does not start a cooldown");

					choose(helper, player, "rich_copper");
					press(helper, player, DispatchReport.Outcome.FIRED, SignIds.BINDWEED);
					helper.assertValueEqual(SignService.signs(player).getFirst().number(), 9, "the newer key finds its ore even when another key shares its block");
					helper.assertValueEqual(spent(player), 800L, "the explicit search uses the new ore tier for pricing");
				} finally {
					done(player);
				}
			}, "great_serpent", "dry_wind");
		} finally {
			FileUtils.deleteDirectory(pack.toFile());
			server.getPackRepository().reload();
			server.reloadResources(selectedPacks).join();
		}
		helper.succeed();
	}

	private static BindweedTargetViewPayload target(ServerPlayer player, boolean write, @Nullable String ore) {
		return BindweedTargetService.request(player, new BindweedTargetRequestPayload(UUID.randomUUID(),
			Artifacts.data(player.getMainHandItem()).instance(), write, Optional.ofNullable(ore)));
	}

	private static void choose(GameTestHelper helper, ServerPlayer player, @Nullable String ore) {
		var view = target(player, true, ore);
		helper.assertValueEqual(view.status(), Status.OK, "the ore update was accepted");
		helper.assertValueEqual(view.saved(), Optional.ofNullable(ore), "the response confirms the saved choice");
	}

	private static List<BindweedVisualPayload> visibleRoutes(TestUtil.Connected connection) {
		return TestUtil.Connected.only(connection.sent(), ClientboundCustomPayloadPacket.class).stream()
			.map(ClientboundCustomPayloadPacket::payload).filter(BindweedVisualPayload.class::isInstance)
			.map(BindweedVisualPayload.class::cast).filter(state -> !state.cells().isEmpty()).toList();
	}

	private static void verifySilentEnd(GameTestHelper helper, Consumer<TestUtil.Connected> end, boolean leaves, String reason) {
		TestUtil.withMasters(helper, () -> {
			var connected = TestUtil.connect(helper);
			ServerPlayer player = connected.player();
			player.setGameMode(GameType.SURVIVAL);
			player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
			boolean departed = false;
			try (BlockScene scene = new BlockScene(helper)) {
				tunnel(scene, 10);
				scene.set(10, 1, 2, Blocks.COPPER_ORE);
				player.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", player.nameAndId(), 2));
				ManaService.fill(player);
				press(helper, player, DispatchReport.Outcome.FIRED, SignIds.BINDWEED);
				connected.sent();
				end.accept(connected);
				departed = leaves;
				assertEnded(helper, player, 600L, reason);
				var chat = TestUtil.Connected.only(connected.sent(), ClientboundSystemChatPacket.class);
				helper.assertFalse(chat.stream().anyMatch(ClientboundSystemChatPacket::overlay), reason + " has no action bar notice");
			} finally {
				Bindweed.cancel(player);
				if (!departed) connected.leave();
			}
		}, "great_serpent");
		helper.succeed();
	}

	private static void assertEnded(GameTestHelper helper, ServerPlayer player, long paid, String reason) {
		helper.assertFalse(Bindweed.active(player), reason + " removed the trail");
		helper.assertFalse(SignService.has(player, SignIds.BINDWEED), reason + " removed the sign");
		helper.assertValueEqual(spent(player), paid, reason + " honours completed payments");
		helper.assertTrue(CooldownService.ready(player, Bindweed.POWER), reason + " left the next search available");
	}

	private static FakePlayer miner(GameTestHelper helper, int stage) {
		FakePlayer player = ManaTestUtil.survivor(helper);
		player.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", player.nameAndId(), stage));
		player.getInventory().setItem(20, ManaTestUtil.tiered(helper, "dry_wind", player.nameAndId(), 1, 3));
		ManaService.fill(player);
		return player;
	}

	private static void tunnel(BlockScene scene, int end) {
		int length = end - 1;
		scene.cube(2, 0, 1, length, 1, 3, Blocks.STONE);
		scene.cube(2, 3, 1, length, 1, 3, Blocks.STONE);
		scene.cube(1, 1, 1, length + 1, 2, 1, Blocks.STONE);
		scene.cube(1, 1, 3, length + 1, 2, 1, Blocks.STONE);
		scene.cube(1, 1, 2, 1, 2, 1, Blocks.STONE);
		scene.cube(2, 1, 2, length, 2, 1, Blocks.AIR);
		scene.cube(end + 1, 1, 2, 1, 2, 1, Blocks.STONE);
	}

	private static void move(GameTestHelper helper, FakePlayer player, double x) {
		Vec3 there = helper.absoluteVec(new Vec3(x + 0.5, 1, 2.5));
		player.snapTo(there.x, there.y, there.z);
	}

	private static void press(GameTestHelper helper, ServerPlayer player, DispatchReport.Outcome outcome, @Nullable Identifier sign) {
		DispatchReport report = KeyPressHandler.handle(player, PowerKey.X);
		helper.assertTrue(report != null, "X reached the dispatcher");
		helper.assertValueEqual(report.outcome(Bindweed.POWER), Optional.of(outcome), "the dispatcher outcome");
		helper.assertTrue(report.actionBar().isEmpty() && report.chat().isEmpty(), "Bindweed never writes an on-screen line");
		var signs = SignService.signs(player).stream().map(Sign::id)
			.filter(id -> id.equals(SignIds.BINDWEED) || SignIds.BINDWEED_FEEDBACK.contains(id)).toList();
		helper.assertValueEqual(signs, sign == null ? List.of() : List.of(sign), "exactly the expected Bindweed sign");
	}

	private static long spent(ServerPlayer player) {
		return ManaStats.spentCenti(player.getUUID(), Bindweed.POWER);
	}

	private static void done(BlockScene scene, FakePlayer player) {
		done(player);
		scene.close();
	}

	private static void done(ServerPlayer player) {
		Bindweed.cancel(player);
		SignService.forget(player.getUUID());
		ManaTestUtil.done(player);
	}
}
