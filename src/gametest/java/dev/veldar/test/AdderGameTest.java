package dev.veldar.test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.commons.io.FileUtils;

import net.minecraft.SharedConstants;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.metadata.pack.PackFormat;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.chase.Adder;
import dev.veldar.chase.Chase;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.ManaStats;
import dev.veldar.power.DispatchReport.Outcome;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerDispatcher;
import dev.veldar.power.PowerKey;
import dev.veldar.power.Powers;
import dev.veldar.sign.SignIds;
import dev.veldar.sign.SignService;

/** Exercises dispatch, both vanilla arrow callbacks, loaded ground routes and timed damage. */
public class AdderGameTest {
	private static final float HEALTH = 100F;
	private static final double SPEED = 0.25;

	@GameTest(setupTicks = 5, maxTicks = 240)
	public void chargeCostsEightLocksAndExpires(GameTestHelper helper) {
		Scene scene = new Scene(helper, 160);
		TestUtil.withMasters(helper, () -> {
			scene.equip(1);
			scene.press(Outcome.STAGE);
			helper.assertTrue(SignService.has(scene.player, SignIds.ADDER_REFUSED), "stage refusal shows its icon");
			helper.assertValueEqual(Adder.heldTicks(scene.player), 0, "stage one has no charge");
			scene.equip(2);
			ManaService.set(scene.player, 799);
			scene.press(Outcome.NO_MANA);
			helper.assertTrue(SignService.signs(scene.player).stream().anyMatch(sign -> sign.id().equals(SignIds.ADDER_REFUSED)
				&& sign.number() == 8), "the refusal icon shows the cost in Ether");
			helper.assertValueEqual(ManaService.centi(scene.player), 799, "an unaffordable press leaves Ether untouched");
			helper.assertTrue(CooldownService.ready(scene.player, Adder.POWER), "an unaffordable press starts no lock");
			helper.assertValueEqual(Adder.heldTicks(scene.player), 0, "an unaffordable press arms no arrow");

			scene.floor(2, 0);
			ManaService.fill(scene.player);
			scene.press(Outcome.FIRED);
			helper.assertTrue(SignService.has(scene.player, SignIds.ADDER), "charging shows its icon");
			helper.assertValueEqual(scene.spent(), 800L, "X takes eight Ether");
			helper.assertValueEqual(Adder.heldTicks(scene.player), 200, "X arms exactly ten seconds");
			helper.assertValueEqual(CooldownService.remainingTicks(scene.player, Adder.POWER), 200, "X locks exactly ten seconds");
			scene.press(Outcome.ON_COOLDOWN);
			helper.assertTrue(SignService.has(scene.player, SignIds.ADDER_WAIT), "the lock shows the wait icon");
			helper.assertValueEqual(scene.spent(), 800L, "a locked press takes nothing");
		}, "snake_tongue");
		helper.runAfterDelay(199, () -> helper.assertValueEqual(Adder.heldTicks(scene.player), 1, "the charge lasts up to the last tick"));
		helper.runAfterDelay(200, () -> {
			try (scene) {
				helper.assertValueEqual(Adder.heldTicks(scene.player), 0, "the charge expires at tick 200 without a shot");
				helper.assertTrue(CooldownService.ready(scene.player, Adder.POWER), "the lock has ended");
				TestUtil.withMasters(helper, () -> {
					scene.equip(2);
					int before = scene.crawlers();
					scene.groundShot(0, 0);
					helper.assertValueEqual(scene.crawlers(), before, "the first shot after expiry carries no snake");
				}, "snake_tongue");
			}
			helper.succeed();
		});
	}

	@GameTest(setupTicks = 8, maxTicks = 80)
	public void groundArrowUsesOneChargeAndCrawlsAroundTheWallAndOverTheStep(GameTestHelper helper) {
		Scene scene = new Scene(helper, 190);
		try {
			scene.floor(9, 1);
			scene.wall(2, 0);
			scene.block(2, 0, 1);
			Zombie near = scene.zombie(5, 0, 0);
			Zombie far = scene.zombie(8, 0, 0);
			Mob villager = scene.mob(EntityTypes.VILLAGER, 1, 0, 0);
			Mob wolf = scene.mob(EntityTypes.WOLF, 1, 0, 1);
			Mob boss = scene.mob(EntityTypes.WARDEN, 0, 0, 1);
			float villagerHealth = villager.getHealth();
			float wolfHealth = wolf.getHealth();
			float bossHealth = boss.getHealth();
			TestUtil.withMasters(helper, () -> {
				scene.equip(2);
				scene.press(Outcome.FIRED);
				int before = scene.crawlers();
				AbstractArrow first = scene.groundShot(0, 0);
				helper.assertValueEqual(Chase.shooterOf(first), scene.player.getUUID(), "the charged arrow still carries Гон");
				helper.assertValueEqual(Adder.heldTicks(scene.player), 0, "the shot consumes the charge");
				helper.assertValueEqual(scene.crawlers(), before + 1, "the floor releases one crawler");
				for (int i = 0; i < 3; i++) first.tick();
				Adder.impact(first, scene.at(0, 0, 0));
				scene.groundShot(0, 0);
				helper.assertValueEqual(scene.crawlers(), before + 1, "neither the same arrow nor the follow-up arrow releases another");
			}, "snake_tongue");
			helper.runAfterDelay(10, () -> helper.assertValueEqual(near.getHealth(), HEALTH, "the route takes time around the wall"));
			helper.runAfterDelay(34, () -> {
				try (scene) {
					helper.assertValueEqual(near.getHealth(), HEALTH - 10, "the closest enemy is bitten after the corner and both steps");
					helper.assertTrue(Chase.marked(near), "the bite lays След");
					helper.assertValueEqual(far.getHealth(), HEALTH, "the farther enemy is untouched");
					helper.assertValueEqual(villager.getHealth(), villagerHealth, "the closer villager is skipped");
					helper.assertValueEqual(wolf.getHealth(), wolfHealth, "the closer animal is skipped");
					helper.assertValueEqual(boss.getHealth(), bossHealth, "the closer boss is skipped");
				}
				helper.succeed();
			});
		} catch (RuntimeException | Error failure) {
			scene.close();
			throw failure;
		}
	}

	@GameTest(setupTicks = 12, maxTicks = 190)
	public void entityArrowKeepsItsDamageAndPoisonTicksAfterTheHoldEnds(GameTestHelper helper) {
		Scene scene = new Scene(helper, 210);
		try {
			scene.floor(4, 1);
			Zombie mob = scene.zombie(2, 0, 0);
			float arrowHealth = scene.fireAt(mob);
			helper.assertTrue(arrowHealth < HEALTH, "vanilla arrow damage resolves first");
			helper.assertFalse(mob.getAttribute(Attributes.MOVEMENT_SPEED).hasModifier(Adder.HOLD), "first impact only enqueues the crawler");
			helper.assertTrue(Chase.marked(mob), "Гон marks the real arrow hit");
			helper.runAfterDelay(8, () -> {
				helper.assertValueEqual(mob.getHealth(), arrowHealth - 10, "the crawler bite lands even during the arrow's hurt cooldown");
				helper.assertValueEqual(mob.getAttributeValue(Attributes.MOVEMENT_SPEED), SPEED / 2, "the transient hold halves movement speed");
				helper.assertTrue(mob.getActiveEffects().isEmpty(), "biting adds no vanilla status effects");
			});
			helper.runAfterDelay(25, () -> helper.assertValueEqual(mob.getHealth(), arrowHealth - 11, "poison damages a poison-immune zombie once in the first second"));
			helper.runAfterDelay(67, () -> {
				helper.assertValueEqual(mob.getHealth(), arrowHealth - 13, "three ticks of poison after three seconds");
				helper.assertValueEqual(mob.getAttributeValue(Attributes.MOVEMENT_SPEED), SPEED, "the hold expired after three seconds");
			});
			helper.runAfterDelay(140, () -> {
				try (scene) {
					helper.assertValueEqual(mob.getHealth(), arrowHealth - 16, "poison ran independently for exactly six hits");
					helper.assertTrue(mob.getActiveEffects().isEmpty(), "the custom poison stays out of the vanilla effect list");
				}
				helper.succeed();
			});
		} catch (RuntimeException | Error failure) {
			scene.close();
			throw failure;
		}
	}

	@GameTest(setupTicks = 16, maxTicks = 75)
	public void crawlerRetriesWhenAWallOpensAndUnloadingClearsTheHold(GameTestHelper helper) {
		Scene scene = new Scene(helper, 230);
		try {
			scene.floor(8, 0);
			scene.wall(2, 0);
			Zombie behind = scene.zombie(4, 0, 0);
			TestUtil.withMasters(helper, () -> {
				scene.equip(2);
				scene.press(Outcome.FIRED);
				scene.groundShot(0, 0);
			}, "snake_tongue");
			helper.runAfterDelay(10, () -> {
				helper.assertValueEqual(behind.getHealth(), HEALTH, "an impassable wall blocks the bite");
				helper.assertFalse(Chase.marked(behind), "the failed path lays no mark");
				CooldownService.resetAll(scene.player);
				scene.fireIntoGround();
				helper.runAfterDelay(2, () -> {
					scene.block(2, 0, 0, false);
					scene.block(2, 1, 0, false);
				});
				helper.runAfterDelay(17, () -> {
					helper.assertTrue(behind.getAttribute(Attributes.MOVEMENT_SPEED).hasModifier(Adder.HOLD), "the crawler retries during the five-tick wait and reaches the same target");
					behind.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
					helper.assertFalse(behind.getAttribute(Attributes.MOVEMENT_SPEED).hasModifier(Adder.HOLD), "unloading removes the transient modifier");
					scene.close();
					helper.succeed();
				});
			});
		} catch (RuntimeException | Error failure) {
			scene.close();
			throw failure;
		}
	}

	@GameTest(setupTicks = 24, maxTicks = 200)
	public void bitingAgainRefreshesHoldAndPoison(GameTestHelper helper) {
		Scene scene = new Scene(helper, 270);
		try {
			scene.floor(2, 0);
			Zombie target = scene.zombie(1, 0, 0);
			scene.fireIntoGround();
			helper.runAfterDelay(33, () -> {
				helper.assertValueEqual(target.getHealth(), HEALTH - 11, "the first bite and its first poison tick landed");
				CooldownService.resetAll(scene.player);
				scene.fireIntoGround();
			});
			helper.runAfterDelay(64, () -> {
				helper.assertValueEqual(target.getHealth(), HEALTH - 22, "the new poison clock replaced the old one");
				helper.assertValueEqual(target.getAttributeValue(Attributes.MOVEMENT_SPEED), SPEED / 2, "the hold refreshed without stacking");
			});
			helper.runAfterDelay(165, () -> {
				try (scene) {
					helper.assertValueEqual(target.getHealth(), HEALTH - 27, "six ticks after the refresh and only one before");
					helper.assertValueEqual(target.getAttributeValue(Attributes.MOVEMENT_SPEED), SPEED, "the refreshed hold eventually expires");
				}
				helper.succeed();
			});
		} catch (RuntimeException | Error failure) {
			scene.close();
			throw failure;
		}
	}

	@GameTest(setupTicks = 28, maxTicks = 165)
	public void crawlerLeavesAnUnloadedNeighborUnloaded(GameTestHelper helper) {
		BlockPos base = new BlockPos(340013, 215, 340008);
		Scene scene = new Scene(helper, base);
		var chunks = scene.level.getChunkSource();
		ChunkPos here = ChunkPos.containing(base);
		ChunkPos there = ChunkPos.containing(base.east(3));
		chunks.addTicketWithRadius(TicketType.FORCED, here, 0);
		scene.level.getChunk(there.x(), there.z());
		scene.floor(2, 0);
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(chunks.getChunkNow(there.x(), there.z()) == null, "the neighboring chunk can unload"))
			.thenExecute(() -> {
				Zombie target = scene.zombie(2, 0, 0);
				scene.fireIntoGround();
				helper.runAfterDelay(12, () -> {
					try (scene) {
						helper.assertTrue(chunks.getChunkNow(here.x(), here.z()) != null, "the origin remains loaded");
						helper.assertTrue(chunks.getChunkNow(there.x(), there.z()) == null, "the crawler adds no chunk ticket");
						helper.assertValueEqual(target.getHealth(), HEALTH, "a cell with unchecked neighbors is outside the path");
					} finally {
						chunks.removeTicketWithRadius(TicketType.FORCED, here, 0);
					}
					helper.succeed();
				});
			});
		helper.runAfterDelay(150, () -> {
			scene.close();
			chunks.removeTicketWithRadius(TicketType.FORCED, here, 0);
			helper.fail("the neighboring chunk did not unload");
		});
	}

	@GameTest(setupTicks = 230, maxTicks = 65)
	public void crawlerFollowsALongerDiagonalRouteUntilItsMovementTimeExpires(GameTestHelper helper) {
		Scene scene = new Scene(helper, 290, 13, 13);
		try {
			scene.floor(12, 12);
			Zombie target = scene.zombie(12, 0, 12);
			helper.assertTrue(scene.crawler() == null, "the owner has no other crawler");
			scene.fireIntoGround();

			// A crawler that has not moved for five ticks expires. Surviving this check requires a route.
			helper.runAfterDelay(6, () -> helper.assertTrue(scene.crawler() != null, "the crawler moves toward the diagonal target"));
			helper.runAfterDelay(59, () -> helper.assertTrue(scene.crawler() != null, "the crawler still moves on tick 59"));
			helper.runAfterDelay(60, () -> {
				try (scene) {
					helper.assertTrue(scene.crawler() == null, "the crawler expires after 60 ticks");
					helper.assertValueEqual(target.getHealth(), HEALTH, "the diagonal target is in search range but beyond 18 blocks of walking");
					helper.assertFalse(Chase.marked(target), "the crawler did not reach the target");
				}
				helper.succeed();
			});
		} catch (RuntimeException | Error failure) {
			scene.close();
			throw failure;
		}
	}

	@GameTest(setupTicks = 280, maxTicks = 70)
	public void rapidDimensionRoundTripInvalidatesTheArrowCrawlerAndWound(GameTestHelper helper) {
		TestUtil.Connected connected = TestUtil.connect(helper);
		ServerPlayer player = connected.player();
		player.setGameMode(GameType.SURVIVAL);
		player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
		Scene scene = new Scene(helper, 280, 13, 3, player);
		Runnable close = () -> {
			scene.close();
			connected.leave();
		};
		try {
			scene.floor(12, 2);
			Zombie bitten = scene.zombie(0, 0, 0);
			Zombie ahead = scene.zombie(11, 0, 2);
			scene.fireIntoGround(1, 0);
			helper.runAfterDelay(6, () -> {
				helper.assertValueEqual(bitten.getHealth(), HEALTH - 10, "the first crawler bit before the trip");
				helper.assertTrue(bitten.getAttribute(Attributes.MOVEMENT_SPEED).hasModifier(Adder.HOLD), "the first bite holds");
				CooldownService.resetAll(player);
				scene.fireIntoGround(8, 2);
				helper.assertValueEqual(scene.crawlers(), 1, "there is another crawler on the ground");

				TestUtil.withMasters(helper, () -> {
					CooldownService.resetAll(player);
					scene.equip(2);
					ManaService.fill(player);
					scene.press(Outcome.FIRED);
					AbstractArrow flying = scene.shoot();

					ServerLevel nether = scene.level.getServer().getLevel(Level.NETHER);
					Vec3 at = scene.at(-2, 0, 0);
					helper.assertTrue(player.teleportTo(nether, 0.5, 100, 0.5, Set.of(), 0, 0, false), "leave for the Nether");
					helper.assertTrue(player.teleportTo(scene.level, at.x, at.y, at.z, Set.of(), 0, 0, false), "return the same tick");
					helper.assertTrue(flying.getOwner() == player, "the vanilla arrow still has its original owner");
					scene.land(flying, 8, 2);
					helper.assertValueEqual(scene.crawlers(), 1, "the old flying arrow cannot create another crawler");
				}, "snake_tongue");
			});
			helper.runAfterDelay(9, () -> {
				helper.assertValueEqual(scene.crawlers(), 0, "returning before the next tick cannot preserve the old crawler");
				helper.assertFalse(bitten.getAttribute(Attributes.MOVEMENT_SPEED).hasModifier(Adder.HOLD), "returning cannot preserve the old hold");
			});
			helper.runAfterDelay(35, () -> {
				try {
					helper.assertValueEqual(ahead.getHealth(), HEALTH, "the old crawler never reached its target");
					helper.assertValueEqual(bitten.getHealth(), HEALTH - 10, "returning cannot preserve the old poison");
				} finally {
					close.run();
				}
				helper.succeed();
			});
		} catch (RuntimeException | Error failure) {
			close.run();
			throw failure;
		}
	}

	@GameTest(setupTicks = 320, maxTicks = 65)
	public void arrowCannotUseTheReloggedPlayersSession(GameTestHelper helper) {
		TestUtil.Connected original = TestUtil.connect(helper);
		ServerPlayer player = original.player();
		player.setGameMode(GameType.SURVIVAL);
		player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
		try (Scene scene = new Scene(helper, 280, 11, 3, player)) {
			scene.floor(5, 1);
			TestUtil.withMasters(helper, () -> {
				scene.equip(2);
				ManaService.fill(player);
				scene.press(Outcome.FIRED);
				AbstractArrow flying = scene.shoot();

				var fresh = ManaTestUtil.relog(helper, original);
				try {
					helper.assertTrue(flying.getOwner() == fresh.player(), "vanilla resolves the arrow owner to the new player entity");
					int before = scene.crawlers();
					scene.land(flying, 0, 0);
					helper.assertValueEqual(scene.crawlers(), before, "the arrow from the old session cannot start a crawl");
				} finally {
					fresh.leave();
				}
			}, "snake_tongue");
		}
		helper.succeed();
	}

	@GameTest(setupTicks = 20, maxTicks = 85)
	public void reloadReadsChargeBiteSearchHoldAndPoisonFromTheDataPack(GameTestHelper helper) throws IOException {
		Scene scene = new Scene(helper, 250);
		MinecraftServer server = scene.level.getServer();
		List<String> selectedPacks = List.copyOf(server.getPackRepository().getSelectedIds());
		Path pack = Files.createTempDirectory(Files.createDirectories(server.getWorldPath(LevelResource.DATAPACK_DIR)), "veldar-adder-");
		try {
			scene.floor(9, 1);
			Zombie outside = scene.zombie(5, 0, 0);
			Zombie inside = scene.zombie(3, 0, 0);
			PackFormat format = SharedConstants.getCurrentVersion().packVersion(PackType.SERVER_DATA);
			String version = "[%d,%d]".formatted(format.major(), format.minor());
			Files.writeString(pack.resolve("pack.mcmeta"),
				"{\"pack\":{\"description\":\"Adder GameTest\",\"min_format\":%s,\"max_format\":%s}}".formatted(version, version));
			Path def = pack.resolve("data/veldar/veldar/power/adder.json");
			Files.createDirectories(def.getParent());
			Files.writeString(def, """
				{"kind":"active","params":{"charge_ticks":25,"bite":4,"search":3.5,"crawl_speed":0.75,"hold_ticks":10,"hold_slow":0.25,
					"poison_damage":2,"poison_period":9,"poison_hits":2}}
				""");
			server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "reload");
			helper.assertValueEqual(Powers.def(Adder.POWER).orElseThrow().param("search", 0F), 3.5F, "/reload publishes the pack");
			TestUtil.withMasters(helper, () -> {
				scene.equip(2);
				scene.press(Outcome.FIRED);
				helper.assertValueEqual(Adder.heldTicks(scene.player), 25, "loaded charge window");
				scene.groundShot(9, 0);
				CooldownService.resetAll(scene.player);
				ManaService.fill(scene.player);
				scene.press(Outcome.FIRED);
				scene.groundShot(0, 0);
			}, "snake_tongue");

			helper.runAfterDelay(3, () -> helper.assertValueEqual(inside.getHealth(), HEALTH, "three ticks cover 2.25 blocks"));
			helper.runAfterDelay(4, () -> {
				helper.assertValueEqual(inside.getHealth(), HEALTH - 4, "four ticks cover three blocks at the reloaded speed");
			});
			helper.runAfterDelay(9, () -> {
				helper.assertValueEqual(inside.getHealth(), HEALTH - 4, "loaded bite value");
				helper.assertValueEqual(inside.getAttributeValue(Attributes.MOVEMENT_SPEED), SPEED * 0.75, "loaded hold fraction");
				helper.assertValueEqual(outside.getHealth(), HEALTH, "the mob four blocks from the first shot is beyond the loaded radius");
			});
			helper.runAfterDelay(18, () -> {
				helper.assertValueEqual(inside.getHealth(), HEALTH - 6, "loaded poison damage and period");
				helper.assertValueEqual(inside.getAttributeValue(Attributes.MOVEMENT_SPEED), SPEED, "loaded hold duration");
			});
			helper.runAfterDelay(35, () -> {
				try (scene) {
					helper.assertValueEqual(inside.getHealth(), HEALTH - 8, "loaded poison hit count");
				}
				helper.succeed();
			});
		} catch (RuntimeException | Error | IOException failure) {
			scene.close();
			throw failure;
		} finally {
			FileUtils.deleteDirectory(pack.toFile());
			server.getPackRepository().reload();
			server.reloadResources(selectedPacks).join();
		}
	}

	@GameTest(setupTicks = 36, maxTicks = 100)
	public void obstaclesSearchRadiusDoesNotLimitTheRouteAroundWalls(GameTestHelper helper) throws IOException {
		Scene scene = new Scene(helper, 290, 5, 20);
		MinecraftServer server = scene.level.getServer();
		List<String> selectedPacks = List.copyOf(server.getPackRepository().getSelectedIds());
		Path pack = Files.createTempDirectory(Files.createDirectories(server.getWorldPath(LevelResource.DATAPACK_DIR)), "veldar-adder-detour-");
		try {
			scene.floor(2, 3);
			for (int z = 0; z < 3; z++) scene.wall(1, z);
			Zombie near = scene.zombie(2, 0, 0);
			try {
				PackFormat format = SharedConstants.getCurrentVersion().packVersion(PackType.SERVER_DATA);
				Files.writeString(pack.resolve("pack.mcmeta"),
					"{\"pack\":{\"description\":\"Adder detour GameTest\",\"min_format\":[%d,%d],\"max_format\":[%d,%d]}}"
						.formatted(format.major(), format.minor(), format.major(), format.minor()));
				Path def = pack.resolve("data/veldar/veldar/power/adder.json");
				Files.createDirectories(def.getParent());
				Files.writeString(def, """
					{"kind":"active","params":{"search":3}}
					""");
				server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "reload");
				helper.assertValueEqual(Powers.def(Adder.POWER).orElseThrow().param("search", 0F), 3F, "/reload sets the enemy radius to three");
				scene.fireIntoGround();
			} finally {
				FileUtils.deleteDirectory(pack.toFile());
				server.getPackRepository().reload();
				server.reloadResources(selectedPacks).join();
			}

			helper.runAfterDelay(26, () -> helper.assertValueEqual(near.getHealth(), HEALTH, "the eight-step bypass takes more than 26 ticks"));
			helper.runAfterDelay(27, () -> helper.assertValueEqual(near.getHealth(), HEALTH - 10,
				"an enemy two blocks away is bitten after the eight-step bypass at search=3"));
			helper.runAfterDelay(28, () -> {
				near.discard();
				scene.floor(2, 18);
				for (int z = 3; z < 18; z++) scene.wall(1, z);
				Zombie behindLongWall = scene.zombie(2, 0, 0);
				helper.assertValueEqual(Powers.def(Adder.POWER).orElseThrow().param("search", 0F), 18F, "the default enemy radius is restored");
				CooldownService.resetAll(scene.player);
				scene.fireIntoGround();
				Object crawler = scene.crawler();
				helper.runAfterDelay(2, () -> helper.assertTrue(crawlerPosition(crawler).distanceTo(scene.at(0, 0, 0).add(0, 0, 0.6)) < 1E-5,
					"the crawler starts along the 38-step route even at the default radius"));
				helper.runAfterDelay(59, () -> {
					helper.assertTrue(scene.crawler() == crawler, "the crawler still follows the detour at tick 59");
					helper.assertTrue(crawlerPosition(crawler).distanceTo(scene.at(0, 0, 17).add(0, 0, 0.7)) < 1E-5, "the crawler uses each tick at 0.3 blocks");
				});
				helper.runAfterDelay(60, () -> {
					try (scene) {
						helper.assertTrue(scene.crawler() == null, "the crawler expires at tick 60");
						helper.assertValueEqual(behindLongWall.getHealth(), HEALTH, "the crawler expires before it can bite");
						helper.assertFalse(Chase.marked(behindLongWall), "the expired crawler lays no mark");
					}
					helper.succeed();
				});
			});
		} catch (RuntimeException | Error | IOException failure) {
			scene.close();
			throw failure;
		}
	}

	@GameTest(setupTicks = 40, maxTicks = 45)
	public void obstaclesCrawlerRetreatsFromACellBlockedMidStep(GameTestHelper helper) {
		Scene scene = new Scene(helper, 300);
		try {
			scene.floor(4, 1);
			Zombie target = scene.zombie(0, 0, 0);
			scene.fireIntoGround(4, 0);
			Object crawler = scene.crawler();
			helper.runAfterDelay(1, () -> {
				helper.assertTrue(crawlerPosition(crawler).distanceTo(scene.at(4, 0, 0).add(-0.3, 0, 0)) < 1E-5,
					"the crawler has left the origin center and has yet to reach the next center");
				scene.wall(3, 0);
			});
			helper.runAfterDelay(2, () -> helper.assertValueEqual(crawlerPosition(crawler), scene.at(4, 0, 0),
				"the crawler retreats to the origin center when the next cell closes"));
			for (int tick = 2; tick <= 22; tick++) {
				helper.runAfterDelay(tick, () -> helper.assertFalse(BlockPos.containing(crawlerPosition(crawler)).equals(scene.base.offset(3, 0, 0)),
					"the crawler stays out of the blocked cell"));
			}
			helper.runAfterDelay(4, () -> helper.assertTrue(crawlerPosition(crawler).distanceTo(scene.at(4, 0, 0).add(0, 0, 0.6)) < 1E-5,
				"the crawler replans through the open row"));
			helper.runAfterDelay(21, () -> helper.assertValueEqual(target.getHealth(), HEALTH, "the crawler must finish the bypass before biting"));
			helper.runAfterDelay(22, () -> {
				helper.assertValueEqual(target.getHealth(), HEALTH - 10, "the crawler bites after retreating and going around the wall");
				target.discard();
				for (int x = -2; x <= 4; x++) scene.block(x, -1, 1, false);
				scene.block(3, 0, 0, false);
				scene.block(3, 1, 0, false);
				Zombie unreachable = scene.zombie(0, 0, 0);
				CooldownService.resetAll(scene.player);
				scene.fireIntoGround(4, 0);
				Object stuck = scene.crawler();
				helper.runAfterDelay(1, () -> {
					helper.assertTrue(crawlerPosition(stuck).distanceTo(scene.at(4, 0, 0).add(-0.3, 0, 0)) < 1E-5, "the crawler starts down the only row");
					scene.wall(3, 0);
				});
				helper.runAfterDelay(2, () -> helper.assertValueEqual(crawlerPosition(stuck), scene.at(4, 0, 0),
					"the crawler retreats even if no alternate route remains"));
				helper.runAfterDelay(6, () -> {
					helper.assertTrue(scene.crawler() == stuck, "four stationary ticks leave the crawler active");
					helper.assertValueEqual(crawlerPosition(stuck), scene.at(4, 0, 0), "the crawler waits at the origin center");
				});
				helper.runAfterDelay(7, () -> {
					try (scene) {
						helper.assertTrue(scene.crawler() == null, "the crawler expires on the fifth stationary tick");
						helper.assertValueEqual(unreachable.getHealth(), HEALTH, "the closed passage prevents the bite");
					}
					helper.succeed();
				});
			});
		} catch (RuntimeException | Error failure) {
			scene.close();
			throw failure;
		}
	}

	@GameTest(setupTicks = 59, maxTicks = 30)
	public void aBlockedBiteEndsWithoutTheHitIcon(GameTestHelper helper) {
		Scene scene = new Scene(helper, 150);
		scene.floor(2, 0);
		Zombie target = scene.zombie(1, 0, 0);
		target.setPermanentlyInvulnerable(true);
		scene.fireIntoGround();
		helper.runAfterDelay(9, () -> {
			try (scene) {
				helper.assertValueEqual(target.getHealth(), HEALTH, "the enemy refused the bite damage");
				helper.assertTrue(scene.crawler() == null, "contact still ends the crawler");
				helper.assertFalse(SignService.has(scene.player, SignIds.ADDER_HIT), "a blocked bite displays no success icon");
				helper.assertTrue(SignService.has(scene.player, SignIds.ADDER_STOPPED), "a blocked bite displays the completion icon");
			}
			helper.succeed();
		});
	}

	@GameTest(setupTicks = 60, maxTicks = 250)
	public void lateTargetStartsItsOwnChaseClock(GameTestHelper helper) {
		// Keep the late target outside the search radius of the neighboring waiting-crawler tests.
		Scene scene = new Scene(helper, 120, 13, 3);
		scene.floor(12, 0);
		scene.fireIntoGround();
		helper.runAfterDelay(198, () -> {
			helper.assertTrue(scene.crawler() != null, "the crawler is still waiting for a target");
			helper.assertTrue(SignService.has(scene.player, SignIds.ADDER_SEARCH), "waiting shows the target search icon");
			Zombie target = scene.zombie(11, 0, 0);
			helper.runAfterDelay(3, () -> {
				helper.assertTrue(scene.crawler() != null, "the acquired target is still being chased at spawn plus 200 ticks");
				helper.assertValueEqual(target.getHealth(), HEALTH, "the target is still beyond biting distance");
			});
			helper.runAfterDelay(43, () -> {
				try (scene) {
					helper.assertValueEqual(target.getHealth(), HEALTH - 10, "the late target is bitten within its chase time");
					helper.assertTrue(SignService.has(scene.player, SignIds.ADDER_HIT), "the bite shows only its result icon");
				}
				helper.succeed();
			});
		});
	}

	@GameTest(setupTicks = 62, maxTicks = 240)
	public void crawlerWithoutATargetExpiresExactlyAtSpawnPlus200(GameTestHelper helper) {
		Scene scene = new Scene(helper, 315);
		scene.floor(2, 0);
		scene.fireIntoGround();
		// GameTest callbacks run before the end-of-server-tick crawler scheduler.
		helper.runAfterDelay(200, () -> helper.assertTrue(scene.crawler() != null, "the last waiting tick keeps the crawler"));
		helper.runAfterDelay(201, () -> {
			try (scene) {
				helper.assertTrue(scene.crawler() == null, "the no-target clock expires at 200 server ticks from impact");
				helper.assertFalse(SignService.has(scene.player, SignIds.ADDER_SEARCH), "expiry clears the searching icon");
				helper.assertTrue(SignService.has(scene.player, SignIds.ADDER_STOPPED), "expiry shows the end icon");
			}
			helper.succeed();
		});
	}

	@GameTest(setupTicks = 64, maxTicks = 240)
	public void searchSignSurvivesTheEarlierCrawlersExpiry(GameTestHelper helper) {
		Scene scene = new Scene(helper, 315);
		scene.floor(2, 0);
		scene.fireIntoGround();
		helper.runAfterDelay(15, () -> {
			CooldownService.resetAll(scene.player);
			scene.fireIntoGround(2, 0);
		});
		helper.runAfterDelay(201, () -> {
			helper.assertTrue(scene.crawler() != null, "the newer crawler still searches");
			helper.assertTrue(SignService.has(scene.player, SignIds.ADDER_SEARCH), "the search icon belongs to the newer crawler too");
		});
		helper.runAfterDelay(217, () -> {
			try (scene) {
				helper.assertTrue(scene.crawler() == null, "both crawlers have expired");
				helper.assertFalse(SignService.has(scene.player, SignIds.ADDER_SEARCH), "the last search clears the icon");
			}
			helper.succeed();
		});
	}

	private static Vec3 crawlerPosition(Object crawler) {
		return (Vec3) readField(crawler, crawler.getClass(), "position");
	}

	private static Object readField(Object instance, Class<?> type, String name) {
		try {
			Field field = type.getDeclaredField(name);
			field.setAccessible(true);
			return field.get(instance);
		} catch (ReflectiveOperationException failure) {
			throw new AssertionError(failure);
		}
	}

	private static final class Scene implements AutoCloseable {
		final GameTestHelper helper;
		final ServerLevel level;
		final ServerPlayer player;
		final BlockPos base;
		final List<Entity> spawned = new ArrayList<>();
		final List<BlockPos> blocks = new ArrayList<>();

		Scene(GameTestHelper helper, int elevation) {
			this(helper, elevation, 11, 3);
		}

		Scene(GameTestHelper helper, int elevation, int endX, int endZ) {
			this(helper, elevation, endX, endZ, ManaTestUtil.survivor(helper));
		}

		Scene(GameTestHelper helper, int elevation, int endX, int endZ, ServerPlayer player) {
			this(helper, helper.absolutePos(BlockPos.ZERO).atY(elevation), player);
			for (int x = (base.getX() - 3) >> 4; x <= (base.getX() + endX) >> 4; x++) {
				for (int z = (base.getZ() - 1) >> 4; z <= (base.getZ() + endZ) >> 4; z++) level.getChunk(x, z);
			}
		}

		Scene(GameTestHelper helper, BlockPos base) {
			this(helper, base, ManaTestUtil.survivor(helper));
		}

		Scene(GameTestHelper helper, BlockPos base, ServerPlayer player) {
			this.helper = helper;
			this.level = helper.getLevel();
			this.base = base;
			this.player = player;
			player.snapTo(at(-2, 0, 0), 0F, 0F);
		}

		Vec3 at(int x, int y, int z) {
			return Vec3.atBottomCenterOf(base.offset(x, y, z));
		}

		void equip(int stage) {
			player.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "snake_tongue", player.nameAndId(), stage));
			player.getInventory().setItem(9, new ItemStack(Items.ARROW, 16));
		}

		void press(Outcome expected) {
			var report = PowerDispatcher.dispatch(player, PowerKey.X, LoadoutService.verified(player));
			helper.assertValueEqual(report.outcome(Adder.POWER).orElseThrow(), expected, "X outcome");
			helper.assertTrue(report.actionBar().isEmpty() && report.chat().isEmpty(), "an Adder press has no automatic text");
		}

		long spent() {
			return ManaStats.spentCenti(player.getUUID(), Adder.POWER);
		}

		int crawlers() {
			return ownerCrawlers().size();
		}

		Object crawler() {
			return ownerCrawlers().stream().findFirst().orElse(null);
		}

		private List<?> ownerCrawlers() {
			Object state = ((Map<?, ?>) readField(null, Adder.class, "STATES")).get(level.getServer());
			if (state == null) return List.of();
			return ((List<?>) readField(state, state.getClass(), "crawlers")).stream()
				.filter(crawler -> readField(crawler, crawler.getClass(), "owner") == player).toList();
		}

		void floor(int endX, int endZ) {
			for (int x = -2; x <= endX; x++) {
				for (int z = 0; z <= endZ; z++) block(x, -1, z);
			}
		}

		void wall(int x, int z) {
			block(x, 0, z);
			block(x, 1, z);
		}

		void block(int x, int y, int z) {
			block(x, y, z, true);
		}

		void block(int x, int y, int z, boolean solid) {
			BlockPos pos = base.offset(x, y, z);
			level.setBlockAndUpdate(pos, solid ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState());
			blocks.add(pos);
		}

		<T extends Mob> T mob(EntityType<T> type, int x, int y, int z) {
			T mob = type.create(level, EntitySpawnReason.COMMAND);
			mob.setNoAi(true);
			mob.setPersistenceRequired();
			mob.snapTo(at(x, y, z), 0F, 0F);
			level.addFreshEntity(mob);
			EntityAccess.await(helper, level, mob);
			spawned.add(mob);
			return mob;
		}

		Zombie zombie(int x, int y, int z) {
			Zombie mob = mob(EntityTypes.ZOMBIE, x, y, z);
			mob.getAttribute(Attributes.MAX_HEALTH).setBaseValue(HEALTH);
			mob.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(SPEED);
			mob.getAttribute(Attributes.ARMOR).setBaseValue(0);
			mob.setHealth(HEALTH);
			mob.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.CARVED_PUMPKIN));
			return mob;
		}

		AbstractArrow shoot() {
			ItemStack bow = player.getMainHandItem();
			((BowItem) bow.getItem()).releaseUsing(bow, level, player, bow.getUseDuration(player) - 20);
			AbstractArrow arrow = level.getEntitiesOfClass(AbstractArrow.class, new AABB(player.position(), player.position()).inflate(4),
				candidate -> candidate.getOwner() == player && !spawned.contains(candidate)).getFirst();
			spawned.add(arrow);
			arrow.setCritArrow(false);
			return arrow;
		}

		AbstractArrow groundShot(int x, int z) {
			AbstractArrow arrow = shoot();
			land(arrow, x, z);
			return arrow;
		}

		void land(AbstractArrow arrow, int x, int z) {
			arrow.setPos(at(x, 0, z).add(0, 0.3, 0));
			arrow.setDeltaMovement(0, -1, 0);
			arrow.tick();
		}

		void fireIntoGround() {
			fireIntoGround(0, 0);
		}

		void fireIntoGround(int x, int z) {
			TestUtil.withMasters(helper, () -> {
				equip(2);
				ManaService.fill(player);
				press(Outcome.FIRED);
				groundShot(x, z);
			}, "snake_tongue");
		}

		float fireAt(Zombie mob) {
			TestUtil.withMasters(helper, () -> {
				equip(2);
				ManaService.fill(player);
				press(Outcome.FIRED);
				AbstractArrow arrow = shoot();
				arrow.setPos(mob.position().add(-1, 0.9, 0));
				arrow.setDeltaMovement(2, 0, 0);
				arrow.tick();
			}, "snake_tongue");
			return mob.getHealth();
		}

		@Override
		public void close() {
			spawned.forEach(Entity::discard);
			blocks.forEach(pos -> level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState()));
			ManaTestUtil.done(player);
		}
	}
}
