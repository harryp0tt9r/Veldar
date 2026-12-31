package dev.veldar.shrine;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.Optional;
import java.util.UUID;

import dev.veldar.master.Masters;
import dev.veldar.test.TestUtil;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBossEventPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.BossEvent;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

public final class ShrineTrialGameTest {
	private static final BlockPos START = new BlockPos(1, 1, 1);
	private static final BlockPos SPAWN = new BlockPos(3, 1, 3);
	private static final BlockPos REWARD = new BlockPos(3, 1, 1);

	private record Scene(ChestBlockEntity chest, ShrineTrialData.Site site, BlockPos spawn) {
	}

	@GameTest(padding = 16)
	public void pairCanWinAndOpenOnlyOnceIncludingAfterReload(GameTestHelper helper) {
		var scene = place(helper);
		var first = TestUtil.connect(helper);
		var second = TestUtil.connect(helper);
		equip(first.player());
		equip(second.player());
		helper.runAfterDelay(12, () -> {
			try {
				var level = helper.getLevel();
				helper.assertValueEqual(interact(first.player(), scene.chest()), InteractionResult.FAIL, "early chest stays shut");
				var boss = boss(helper, scene);
				helper.assertValueEqual(boss.getMaxHealth(), 100.0F, "Dry Wind has the same 100 health for two players");
				helper.assertValueEqual(saved(helper).attempt(scene.site()).orElseThrow().boss(), boss.getUUID(), "active UUID survives serialization");
				boss.hurtServer(level, level.damageSources().playerAttack(first.player()), 12);
				var loaded = reload(helper, boss);
				helper.assertValueEqual(loaded.getHealth(), boss.getHealth(), "restored boss keeps the pair's battle progress");
				helper.assertValueEqual(loaded.phase(), DryWindSpirit.Phase.RECOVER, "the attack is cancelled on restart");
				helper.assertValueEqual(loaded, boss(helper, scene), "exactly the restored boss is current");
				hitUntilDead(helper, second.player(), loaded);
				helper.assertTrue(ShrineTrials.completed(level, scene.site().starter()), "player kill unlocks the shrine");
				helper.assertValueEqual(interact(first.player(), scene.chest()), InteractionResult.PASS, "first player reaches vanilla chest");
				helper.assertValueEqual(interact(second.player(), scene.chest()), InteractionResult.PASS, "second player reaches the same inventory");
				helper.assertValueEqual(count(scene.chest()), 1, "two opens supply one imprint");
				var stack = scene.chest().removeItem(0, 1);
				helper.assertValueEqual(stack.get(MasterImprint.MASTER), loaded.masterId(), "the reward belongs to the defeated spirit");
				helper.assertValueEqual(saved(helper).imprint(scene.site()).orElseThrow(), loaded.masterId(), "finished reward persists");
				helper.assertTrue(saved(helper).attempt(scene.site()).isEmpty(), "victory clears the active UUID");

				var diskChest = scene.chest().saveWithFullMetadata(level.registryAccess());
				var reloadedChest = (ChestBlockEntity) BlockEntity.loadStatic(scene.chest().getBlockPos(), scene.chest().getBlockState(),
					diskChest, level.registryAccess());
				helper.assertTrue(reloadedChest != null, "reward chest deserializes");
				level.setBlockEntity(reloadedChest);
				interact(second.player(), reloadedChest);
				helper.assertValueEqual(count(reloadedChest), 0, "persisted chest receipt prevents a refill");
				helper.succeed();
			} finally {
				first.leave();
				second.leave();
			}
		});
	}

	@GameTest(padding = 32, maxTicks = 80)
	public void activeSpiritCanRemainTemporarilyUnloaded(GameTestHelper helper) {
		var scene = place(helper);
		var connection = TestUtil.connect(helper);
		equip(connection.player());
		var level = helper.getLevel();
		helper.runAfterDelay(12, () -> {
			var original = boss(helper, scene);
			var id = original.getUUID();
			var tag = saveEntity(helper, original);
			original.setRemoved(Entity.RemovalReason.UNLOADED_TO_CHUNK);
			helper.runAfterDelay(25, () -> {
				try {
					var active = ShrineTrialData.get(level).attempt(scene.site()).orElseThrow();
					helper.assertValueEqual(active.boss(), id, "the saved attempt remains reserved during the load grace");
					helper.assertTrue(level.getEntity(id) == null, "the site has not recreated a duplicate with the same UUID");
					var restored = EntityType.loadEntityRecursive(original.getType(), tag, level, EntitySpawnReason.LOAD, entity -> entity);
					helper.assertTrue(restored instanceof DryWindSpirit && level.addFreshEntity(restored), "the original spirit can rejoin");
					helper.assertValueEqual(boss(helper, scene), restored, "the loaded original is the active spirit");
					helper.succeed();
				} finally {
					connection.leave();
				}
			});
		});
	}

	@GameTest(padding = 32, maxTicks = 80)
	public void bossBarTracksEachPlayersArenaMembership(GameTestHelper helper) {
		var scene = place(helper);
		var first = TestUtil.connect(helper);
		var second = TestUtil.connect(helper);
		equip(first.player());
		equip(second.player());
		var firstBars = new HashSet<UUID>();
		var secondBars = new HashSet<UUID>();
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(boss(helper, scene).engaged(), "arena entry starts the encounter"))
			.thenExecuteAfter(2, () -> {
				var id = boss(helper, scene).getUUID();
				readBossBars(first, firstBars);
				readBossBars(second, secondBars);
				helper.assertTrue(firstBars.contains(id) && secondBars.contains(id), "both players receive the same boss bar");
				second.player().snapTo(Vec3.atBottomCenterOf(scene.spawn().east(18)));
			}).thenExecuteAfter(2, () -> {
				var id = boss(helper, scene).getUUID();
				readBossBars(first, firstBars);
				readBossBars(second, secondBars);
				helper.assertTrue(firstBars.contains(id), "staying in the arena keeps the bar");
				helper.assertFalse(secondBars.contains(id), "the departing player loses the bar");
				first.player().snapTo(Vec3.atBottomCenterOf(scene.spawn().east(18)));
			}).thenExecuteAfter(2, () -> {
				try {
					var id = boss(helper, scene).getUUID();
					readBossBars(first, firstBars);
					readBossBars(second, secondBars);
					helper.assertFalse(firstBars.contains(id) || secondBars.contains(id), "an empty arena has no viewers");
				} finally {
					first.leave();
					second.leave();
				}
			}).thenSucceed();
	}

	@GameTest(padding = 16)
	public void ongoingFireCreditsTheRecentPlayerHit(GameTestHelper helper) {
		var scene = place(helper);
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		equip(player);
		helper.runAfterDelay(12, () -> {
			try {
				var level = helper.getLevel();
				var boss = boss(helper, scene);
				helper.assertTrue(boss.hurtServer(level, level.damageSources().playerAttack(player), 6), "sword lands");
				boss.setHealth(1);
				boss.damageCooldownTime = 0;
				boss.hurtServer(level, level.damageSources().onFire(), 4);
				helper.assertFalse(boss.isAlive(), "ongoing fire finishes the master");
				interact(player, scene.chest());
				helper.assertValueEqual(count(scene.chest()), 1, "recent player credit unlocks one imprint");
				helper.succeed();
			} finally {
				connection.leave();
			}
		});
	}

	@GameTest(padding = 16)
	public void tameWolfCreditsItsPlayerOwner(GameTestHelper helper) {
		var scene = place(helper);
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		equip(player);
		helper.runAfterDelay(12, () -> {
			try {
				var level = helper.getLevel();
				var wolf = helper.spawn(EntityTypes.WOLF, SPAWN.west(2));
				wolf.tame(player);
				var boss = boss(helper, scene);
				boss.setHealth(1);
				boss.hurtServer(level, level.damageSources().mobAttack(wolf), 4);
				helper.assertFalse(boss.isAlive(), "tame wolf finishes the master");
				interact(player, scene.chest());
				helper.assertValueEqual(count(scene.chest()), 1, "wolf's owner unlocks one imprint");
				helper.succeed();
			} finally {
				connection.leave();
			}
		});
	}

	@GameTest(padding = 32, maxTicks = 230)
	public void defeatedPlayerCanReturnToTheSameFullyHealedSpirit(GameTestHelper helper) {
		var scene = place(helper);
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		equip(player);
		helper.runAfterDelay(12, () -> {
			var original = boss(helper, scene);
			try {
				helper.assertValueEqual(original.getMaxHealth(), 100.0F, "solo Dry Wind has 100 health");
				original.hurtServer(helper.getLevel(), helper.getLevel().damageSources().genericKill(), 200);
				helper.assertTrue(original.isAlive(), "the environment cannot win the encounter");
				original.setHealth(33);
				player.hurtServer(player.level(), player.level().damageSources().mobAttack(original), 200);
				helper.assertFalse(player.isAlive(), "player is defeated by the master");
			} finally {
				connection.leave();
			}
			helper.runAfterDelay(170, () -> {
				var retry = TestUtil.connect(helper);
				equip(retry.player());
				try {
					var current = boss(helper, scene);
					helper.assertValueEqual(current.getUUID(), original.getUUID(), "retry keeps the living master's UUID");
					helper.assertValueEqual(current.getHealth(), current.getMaxHealth(), "master heals after the arena empties");
					helper.assertValueEqual(current.phase(), DryWindSpirit.Phase.WAITING, "boss returns to its waiting position");
					helper.assertFalse(ShrineTrials.completed(helper.getLevel(), scene.site().starter()), "player defeat leaves no reward");
					hitUntilDead(helper, retry.player(), current);
					helper.succeed();
				} finally {
					retry.leave();
				}
			});
		});
	}

	@GameTest(padding = 32, maxTicks = 70)
	public void dryWindResumesWhenSurvivorReturnsBeforeReset(GameTestHelper helper) {
		var scene = place(helper);
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		equip(player);
		helper.runAfterDelay(12, () -> {
			var original = boss(helper, scene);
			original.setHealth(67);
			player.snapTo(Vec3.atBottomCenterOf(scene.spawn().east(18)));
			helper.runAfterDelay(30, () -> {
				try {
					player.snapTo(helper.absoluteVec(new Vec3(2.5, 1, 2.5)));
					helper.assertValueEqual(boss(helper, scene), original, "the short absence preserves the spirit");
					helper.assertValueEqual(original.getHealth(), 67.0F, "the short absence preserves the battle progress");
					hitUntilDead(helper, player, original);
					helper.succeed();
				} finally {
					connection.leave();
				}
			});
		});
	}

	@GameTest(padding = 32, maxTicks = 230)
	public void dryWindAttackAllowsShieldOrSidestepDuringWindup(GameTestHelper helper) {
		var scene = place(helper);
		var first = TestUtil.connect(helper);
		var second = TestUtil.connect(helper);
		var defender = first.player();
		var partner = second.player();
		equip(defender);
		equip(partner);
		defender.snapTo(helper.absoluteVec(new Vec3(3.5, 1, 6.5)));
		defender.setYRot(180);
		partner.snapTo(helper.absoluteVec(new Vec3(3.5, 1, 7.5)));
		float defenderHealth = defender.getHealth();
		float partnerHealth = partner.getHealth();
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertValueEqual(boss(helper, scene).phase(), DryWindSpirit.Phase.WINDUP, "visible windup begins"))
			.thenExecute(() -> {
				helper.assertValueEqual(defender.getHealth(), defenderHealth, "the windup deals no damage");
				defender.startUsingItem(InteractionHand.OFF_HAND);
				for (int tick = 0; tick < 6; tick++) defender.doTick();
				partner.snapTo(helper.absoluteVec(new Vec3(7.5, 1, 3.5)));
			}).thenWaitUntil(() -> helper.assertValueEqual(boss(helper, scene).phase(), DryWindSpirit.Phase.STRIKE, "windup releases a single strike"))
			.thenExecute(() -> {
				helper.assertTrue(defender.isBlocking(), "raised shield is active at impact");
				helper.assertValueEqual(defender.getHealth(), defenderHealth, "ordinary shield blocks the strike");
				helper.assertTrue(defender.getOffhandItem().getDamageValue() > 0, "the blocked strike wears the ordinary shield");
				helper.assertValueEqual(partner.getHealth(), partnerHealth, "sidestepping the committed sector avoids the strike");
				defender.stopUsingItem();
			}).thenWaitUntil(() -> helper.assertValueEqual(boss(helper, scene).phase(), DryWindSpirit.Phase.WINDUP, "spirit attacks again after recovery"))
			.thenWaitUntil(() -> helper.assertValueEqual(boss(helper, scene).phase(), DryWindSpirit.Phase.STRIKE, "second strike is released"))
			.thenExecute(() -> {
				try {
					helper.assertTrue(defender.getHealth() < defenderHealth, "standing unguarded in the sector takes damage");
					helper.assertValueEqual(partner.getHealth(), partnerHealth, "second participant stays outside the sector");
					hitUntilDead(helper, defender, boss(helper, scene));
				} finally {
					first.leave();
					second.leave();
				}
			}).thenSucceed();
	}

	@GameTest(padding = 32, maxTicks = 250)
	public void dryWindSummonsOnePersistentWaveAndClearsItOnVictory(GameTestHelper helper) {
		var scene = place(helper);
		var first = TestUtil.connect(helper);
		var second = TestUtil.connect(helper);
		equip(first.player());
		equip(second.player());
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(boss(helper, scene).engaged(), "arena entry starts the encounter"))
			.thenExecute(() -> boss(helper, scene).setHealth(49))
			.thenWaitUntil(() -> helper.assertValueEqual(boss(helper, scene).phase(), DryWindSpirit.Phase.SUMMON, "half health starts the visible ritual"))
			.thenWaitUntil(() -> helper.assertValueEqual(helpers(helper, scene).size(), 2, "one pair of helpers is summoned"))
			.thenExecute(() -> {
				var owner = reload(helper, boss(helper, scene));
				var before = helpers(helper, scene).stream().map(Entity::getUUID).collect(Collectors.toSet());
				for (var spirit : helpers(helper, scene)) reload(helper, spirit);
				var after = helpers(helper, scene).stream().map(Entity::getUUID).collect(Collectors.toSet());
				helper.assertValueEqual(after, before, "both helper UUIDs persist after reload");
				helper.assertValueEqual(boss(helper, scene), owner, "owner UUID persists through the same reload");
			}).thenExecuteAfter(100, () -> {
				var summoned = helpers(helper, scene);
				helper.assertValueEqual(summoned.size(), 2, "neither participant starts a second wave");
				hitUntilDead(helper, first.player(), summoned.getFirst());
				helper.assertValueEqual(interact(first.player(), scene.chest()), InteractionResult.FAIL, "a helper gives no reward");
				hitUntilDead(helper, first.player(), boss(helper, scene));
			}).thenWaitUntil(() -> helper.assertTrue(helpers(helper, scene).isEmpty(), "victory removes the whole wave"))
			.thenExecute(() -> {
				first.leave();
				second.leave();
			}).thenSucceed();
	}

	@GameTest(padding = 32, maxTicks = 470)
	public void dryWindHelpersExpireDuringAnUnfinishedBattle(GameTestHelper helper) {
		var scene = place(helper);
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		equip(player);
		player.getAttribute(Attributes.MAX_HEALTH).setBaseValue(500);
		player.setHealth(player.getMaxHealth());
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(boss(helper, scene).engaged(), "arena entry starts the encounter"))
			.thenExecute(() -> boss(helper, scene).setHealth(49))
			.thenWaitUntil(() -> helper.assertValueEqual(helpers(helper, scene).size(), 2, "the helpers arrive"))
			.thenExecuteAfter(DryWindSpirit.SUMMON_LIFETIME - 2, () ->
				helper.assertValueEqual(helpers(helper, scene).size(), 2, "helpers remain until their lifetime elapses"))
			.thenExecuteAfter(4, () -> {
				try {
					helper.assertTrue(helpers(helper, scene).isEmpty(), "the wave expires after 300 ticks");
					helper.assertTrue(boss(helper, scene).isAlive(), "expiry does not depend on winning the fight");
					helper.assertFalse(ShrineTrials.completed(helper.getLevel(), scene.site().starter()), "expiry grants no reward");
				} finally {
					connection.leave();
				}
			}).thenSucceed();
	}

	@GameTest(padding = 32, maxTicks = 190)
	public void dryWindSummonsInsideTheArenaWhenAtItsEdge(GameTestHelper helper) {
		var scene = place(helper);
		for (int x = -5; x <= 12; x++) {
			for (int z = -5; z <= 12; z++) {
				if (x >= 0 && x <= 8 && z >= 0 && z <= 8) continue;
				helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
				for (int y = 1; y <= 3; y++) helper.setBlock(new BlockPos(x, y, z), Blocks.AIR);
			}
		}
		var connection = TestUtil.connect(helper);
		equip(connection.player());
		var centre = Vec3.atBottomCenterOf(scene.spawn());
		// Choose the diagonal that stays inside the spawn chunk even across rotated test placements.
		double towardX = (scene.spawn().getX() & 15) < 8 ? 1 : -1;
		double towardZ = (scene.spawn().getZ() & 15) < 8 ? 1 : -1;
		var edge = centre.add(new Vec3(towardX, 0, towardZ).normalize().scale(9.99));
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(boss(helper, scene).engaged(), "arena entry starts the encounter"))
			.thenExecute(() -> boss(helper, scene).setHealth(49))
			.thenWaitUntil(() ->
				helper.assertValueEqual(boss(helper, scene).phase(), DryWindSpirit.Phase.SUMMON, "the ritual starts"))
			.thenExecute(() -> {
				var spirit = boss(helper, scene);
				spirit.snapTo(edge);
				helper.assertTrue(helper.getLevel().isPositionEntityTicking(spirit.blockPosition()), "the edge remains in the ticking chunk");
				spirit.getNavigation().stop();
				spirit.setDeltaMovement(Vec3.ZERO);
			}).thenWaitUntil(() -> {
				var summoned = helpers(helper, scene);
				helper.assertValueEqual(summoned.size(), 2, "both helpers spawn on the arena side of the edge");
				var link = boss(helper, scene).getAttachedOrThrow(ShrineTrials.BOSS);
				helper.assertTrue(summoned.stream().allMatch(spirit -> ShrineTrials.inArena(spirit, link)), "both helpers stay inside");
			}).thenExecute(connection::leave).thenSucceed();
	}

	@GameTest(padding = 16, maxTicks = 150)
	public void lodestarPullSendsVelocityToTheAffectedPlayer(GameTestHelper helper) {
		var scene = place(helper, ShrineMasters.LODESTAR);
		var marked = TestUtil.connect(helper);
		var pulled = TestUtil.connect(helper);
		equip(marked.player());
		equip(pulled.player());
		var mark = Vec3.atBottomCenterOf(scene.spawn()).add(0, 0, 2);
		marked.player().snapTo(mark);
		pulled.player().snapTo(mark.add(5, 0, 0));
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertValueEqual(boss(helper, scene).phase(), DryWindSpirit.Phase.WINDUP, "Lodestar marks the target"))
			.thenExecute(() -> {
				var spirit = boss(helper, scene);
				pulled.player().snapTo(spirit.markedGround().add(2.5, 0, 0));
				pulled.player().setDeltaMovement(Vec3.ZERO);
				pulled.sent();
			})
			.thenWaitUntil(() -> helper.assertValueEqual(boss(helper, scene).phase(), DryWindSpirit.Phase.STRIKE, "the pull starts"))
			.thenExecuteAfter(2, () -> {
				try {
					helper.assertValueEqual(pulled.player().getHealth(), 20.0F, "pull is observed before the delayed hit");
					helper.assertTrue(TestUtil.Connected.only(pulled.sent(), ClientboundSetEntityMotionPacket.class).stream()
						.anyMatch(packet -> packet.id() == pulled.player().getId() && packet.movement().x < -.34 && packet.movement().y > .02),
						"the affected player receives their own inward velocity packet");
				} finally {
					marked.leave();
					pulled.leave();
				}
			}).thenSucceed();
	}

	@GameTest(padding = 16, maxTicks = 150)
	public void starfallLaunchSendsVelocityToTheAffectedPlayer(GameTestHelper helper) {
		var scene = place(helper, ShrineMasters.STARFALL);
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		equip(player);
		player.snapTo(Vec3.atBottomCenterOf(scene.spawn()).add(0, 0, 2));
		player.setYRot(180);
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertValueEqual(boss(helper, scene).phase(), DryWindSpirit.Phase.WINDUP, "Starfall telegraphs the leap"))
			.thenExecute(() -> {
				player.startUsingItem(InteractionHand.OFF_HAND);
				for (int tick = 0; tick < 6; tick++) player.doTick();
				player.setDeltaMovement(Vec3.ZERO);
				connection.sent();
			})
			.thenWaitUntil(() -> helper.assertValueEqual(boss(helper, scene).phase(), DryWindSpirit.Phase.RECOVER, "Starfall has landed"))
			.thenExecute(() -> {
				try {
					helper.assertValueEqual(player.getHealth(), 20.0F, "the shield blocks the damage");
					helper.assertTrue(TestUtil.Connected.only(connection.sent(), ClientboundSetEntityMotionPacket.class).stream()
						.anyMatch(packet -> packet.id() == player.getId() && packet.movement().y >= .26),
						"the affected player receives their own upward velocity packet");
				} finally {
					connection.leave();
				}
			}).thenSucceed();
	}


	@GameTest
	public void unopenedRewardChestSurvivesARealExplosion(GameTestHelper helper) {
		var scene = place(helper);
		var decoy = REWARD.offset(0, 0, 1);
		helper.setBlock(decoy, Blocks.OAK_PLANKS);
		var blast = Vec3.atCenterOf(scene.chest().getBlockPos());
		helper.getLevel().explode(null, blast.x, blast.y, blast.z, 3.0F, Level.ExplosionInteraction.TNT);
		helper.assertBlockPresent(Blocks.CHEST, REWARD);
		helper.assertBlockNotPresent(Blocks.OAK_PLANKS, decoy);
		helper.assertTrue(ShrineTrials.protectReward(helper.getLevel().getBlockEntity(scene.chest().getBlockPos())),
			"the actual sealed reward chest survives, with its receipt information intact");
		helper.succeed();
	}

	@GameTest
	public void combatProfilesAndImprintsCoverTheMasterCatalogue(GameTestHelper helper) {
		var profiles = EnumSet.noneOf(ShrineMasters.class);
		var registries = helper.getLevel().registryAccess();
		var nbt = registries.createSerializationContext(NbtOps.INSTANCE);
		for (var master : Masters.all()) {
			profiles.add(ShrineMasters.byId(master.id()));
			var stack = MasterImprint.create(master.id());
			var saved = ItemStack.CODEC.encodeStart(nbt, stack).getOrThrow();
			var loaded = ItemStack.CODEC.parse(nbt, saved).getOrThrow();
			helper.assertValueEqual(MasterImprint.master(loaded), Optional.of(master), "canonical master id persists with the item");
		}
		helper.assertValueEqual(profiles.size(), 10, "ten distinct combat profiles");
		helper.succeed();
	}

	@GameTest(padding = 16, maxTicks = 140)
	public void eachDefeatedMasterSuppliesExactlyItsOwnImprint(GameTestHelper helper) {
		var connection = TestUtil.connect(helper);
		equip(connection.player());
		var profiles = ShrineMasters.values();
		var level = helper.getLevel();
		var scenes = new Scene[profiles.length];
		var fixtureSpawn = helper.absolutePos(SPAWN);
		var chunk = ChunkPos.containing(fixtureSpawn);
		var corner = new BlockPos(chunk.getMinBlockX(), fixtureSpawn.getY(), chunk.getMinBlockZ());
		helper.assertTrue(level.isPositionEntityTicking(fixtureSpawn), "the catalogue fixture starts in a ticking chunk");
		connection.player().snapTo(Vec3.atBottomCenterOf(corner.offset(7, 0, 9)));
		for (int x = 2; x <= 12; x++) {
			for (int z = 2; z <= 10; z++) {
				var floor = corner.offset(x, -1, z);
				level.setBlockAndUpdate(floor, Blocks.STONE.defaultBlockState());
				for (int y = 1; y <= 3; y++) level.setBlockAndUpdate(floor.above(y), Blocks.AIR.defaultBlockState());
			}
		}
		for (int index = 0; index < profiles.length; index++) {
			int x = 3 + index % 5 * 2;
			int z = index < 5 ? 3 : 6;
			var spawn = corner.offset(x, 0, z);
			var reward = spawn.south();
			level.setBlockAndUpdate(reward, Blocks.CHEST.defaultBlockState());
			ShrineTrials.placeDemoSite(level, spawn, spawn, reward, profiles[index].id());
			scenes[index] = new Scene((ChestBlockEntity) level.getBlockEntity(reward), new ShrineTrialData.Site(level, spawn), spawn);
		}
		helper.startSequence().thenWaitUntil(() -> {
			for (int index = 0; index < profiles.length; index++) {
				var attempt = ShrineTrialData.get(level).attempt(scenes[index].site());
				helper.assertTrue(attempt.isPresent() && level.getEntity(attempt.orElseThrow().boss()) instanceof DryWindSpirit,
					"site has a loaded spirit for " + profiles[index].id());
			}
		}).thenExecute(() -> {
			try {
				for (int index = 0; index < profiles.length; index++) {
					var profile = profiles[index];
					var scene = scenes[index];
					var boss = boss(helper, scene);
					helper.assertValueEqual(boss.masterId(), profile.id(), "fixed master ID");
					helper.assertValueEqual(boss.getMaxHealth(), (float) profile.health, "fixed profile HP");
					hitUntilDead(helper, connection.player(), boss);
					interact(connection.player(), scene.chest());
					interact(connection.player(), scene.chest());
					helper.assertValueEqual(count(scene.chest()), 1, "one reward per spirit");
					helper.assertValueEqual(scene.chest().getItem(0).get(MasterImprint.MASTER), profile.id(), "matching reward");
				}
			} finally {
				connection.leave();
			}
		}).thenSucceed();
	}

	@GameTest(padding = 16)
	public void legacyActiveSiteRetainsBossIdentityAndPreviouslyEarnedReward(GameTestHelper helper) {
		var active = placeLegacy(helper, START, SPAWN, REWARD);
		var finished = placeLegacy(helper, new BlockPos(5, 1, 5), new BlockPos(5, 1, 6), new BlockPos(6, 1, 5));
		var level = helper.getLevel();
		var data = ShrineTrialData.get(level);
		var legacy = helper.spawn(EntityTypes.HUSK, SPAWN);
		legacy.setPersistenceRequired();
		legacy.setHealth(legacy.getMaxHealth() * .75F);
		legacy.setAttached(ShrineTrials.BOSS, new ShrineTrials.BossLink(active.site(), active.spawn(), ShrineMasters.NIGHT_HAG.id()));
		data.started(active.site(), active.chest().getBlockPos(), legacy.getUUID(), level.getGameTime());
		var original = legacy.getUUID();
		var savedLegacy = saveEntity(helper, legacy);
		legacy.setRemoved(Entity.RemovalReason.UNLOADED_TO_CHUNK);
		var loadedLegacy = EntityType.loadEntityRecursive(legacy.getType(), savedLegacy, level, EntitySpawnReason.LOAD, entity -> entity);
		helper.assertTrue(loadedLegacy != null && level.addFreshEntity(loadedLegacy), "active vanilla spirit loads its old attachment");
		var completed = UUID.randomUUID();
		data.started(finished.site(), finished.chest().getBlockPos(), completed, level.getGameTime());
		data.resolves(finished.site(), completed, ShrineMasters.LODESTAR.id());

		var connection = TestUtil.connect(helper);
		equip(connection.player());
		interact(connection.player(), finished.chest());
		var previouslyIssued = finished.chest().removeItem(0, 1);
		helper.assertValueEqual(previouslyIssued.get(MasterImprint.MASTER), ShrineMasters.LODESTAR.id(),
			"a legacy reward can already have been delivered");
		helper.runAfterDelay(15, () -> {
			try {
				var migrated = boss(helper, active);
				helper.assertValueEqual(migrated.getUUID(), original, "migration preserves the live boss UUID");
				helper.assertValueEqual(migrated.masterId(), ShrineMasters.NIGHT_HAG.id(), "legacy entity master outranks the new location pool");
				helper.assertValueEqual(migrated.getHealth(), ShrineMasters.NIGHT_HAG.health * .75F, "migration preserves progress");
				helper.assertTrue(data.attempt(finished.site()).isEmpty(), "a finished old site does not reawaken");
				interact(connection.player(), finished.chest());
				helper.assertValueEqual(saved(helper).imprint(finished.site()).orElseThrow(), ShrineMasters.LODESTAR.id(),
					"the already issued legacy reward survives migration");
				helper.assertValueEqual(count(finished.chest()), 0, "an old reward chest is never refilled after collection");
				helper.succeed();
			} finally {
				connection.leave();
			}
		});
	}

	@GameTest(padding = 16)
	public void untouchedLegacySiteAwakensByProximityWithoutInteraction(GameTestHelper helper) {
		var scene = placeLegacy(helper, START, SPAWN, REWARD);
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		equip(player);
		player.snapTo(Vec3.atBottomCenterOf(scene.spawn().east(16)));
		helper.runAfterDelay(12, () -> {
			var spirit = boss(helper, scene);
			helper.assertValueEqual(spirit.phase(), DryWindSpirit.Phase.WAITING, "the spirit waits before the player enters");
			helper.assertValueEqual(spirit.blockPosition(), scene.spawn(), "waiting position uses the old layout");
			player.snapTo(helper.absoluteVec(new Vec3(2.5, 1, 2.5)));
			helper.runAfterDelay(2, () -> {
				try {
					helper.assertTrue(spirit.engaged(), "approach starts the encounter without pressing the old stone");
					hitUntilDead(helper, player, spirit);
					helper.succeed();
				} finally {
					connection.leave();
				}
			});
		});
	}

	private static Scene place(GameTestHelper helper) {
		return place(helper, ShrineMasters.DRY_WIND);
	}

	private static Scene place(GameTestHelper helper, ShrineMasters profile) {
		var level = helper.getLevel();
		for (int x = 0; x <= 8; x++) {
			for (int z = 0; z <= 8; z++) helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
		}
		helper.setBlock(REWARD, Blocks.CHEST);
		var spawn = helper.absolutePos(SPAWN);
		var reward = helper.absolutePos(REWARD);
		ShrineTrials.placeDemoSite(level, spawn, spawn, reward, profile.id());
		return new Scene((ChestBlockEntity) level.getBlockEntity(reward), new ShrineTrialData.Site(level, spawn), spawn);
	}

	private static Scene placeLegacy(GameTestHelper helper, BlockPos starter, BlockPos spawn, BlockPos reward) {
		helper.setBlock(starter, ShrineTrials.STARTER);
		helper.setBlock(spawn.below(), Blocks.STONE);
		helper.setBlock(reward, Blocks.CHEST);
		var level = helper.getLevel();
		var start = helper.absolutePos(starter);
		var chest = (ChestBlockEntity) level.getBlockEntity(helper.absolutePos(reward));
		ShrineTrials.linkStarter(level.getBlockEntity(start), helper.absolutePos(spawn), chest.getBlockPos());
		ShrineTrials.linkReward(chest, start);
		return new Scene(chest, new ShrineTrialData.Site(level, start), helper.absolutePos(spawn));
	}

	private static DryWindSpirit reload(GameTestHelper helper, DryWindSpirit spirit) {
		var tag = saveEntity(helper, spirit);
		spirit.setRemoved(Entity.RemovalReason.UNLOADED_TO_CHUNK);
		var level = helper.getLevel();
		var loaded = (DryWindSpirit) EntityType.loadEntityRecursive(spirit.getType(), tag, level, EntitySpawnReason.LOAD, entity -> entity);
		helper.assertTrue(loaded != null && level.addFreshEntity(loaded), "persisted spirit joins the level");
		helper.assertValueEqual(loaded.getUUID(), spirit.getUUID(), "restored spirit keeps its UUID");
		return loaded;
	}

	private static CompoundTag saveEntity(GameTestHelper helper, Entity entity) {
		var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, helper.getLevel().registryAccess());
		helper.assertTrue(entity.save(output), "spirit can persist with its chunk");
		return output.buildResult();
	}

	private static List<DryWindSpirit> helpers(GameTestHelper helper, Scene scene) {
		var point = Vec3.atCenterOf(scene.spawn());
		var zone = new AABB(point, point).inflate(10, 4, 10);
		return helper.getLevel().getEntitiesOfClass(DryWindSpirit.class, zone, spirit -> spirit.summoned() && spirit.isAlive());
	}

	private static void equip(ServerPlayer player) {
		player.setGameMode(GameType.SURVIVAL);
		player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
		player.setInvulnerableTime(0);
		player.damageCooldownTime = 0;
		player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
		player.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
		player.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
	}

	private static InteractionResult interact(ServerPlayer player, ChestBlockEntity chest) {
		var pos = chest.getBlockPos();
		return UseBlockCallback.EVENT.invoker().interact(player, player.level(), InteractionHand.MAIN_HAND,
			new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false));
	}

	private static DryWindSpirit boss(GameTestHelper helper, Scene scene) {
		var level = helper.getLevel();
		var attempt = ShrineTrialData.get(level).attempt(scene.site());
		helper.assertTrue(attempt.isPresent(), "site has an active spirit");
		var entity = level.getEntity(attempt.orElseThrow().boss());
		helper.assertTrue(entity instanceof DryWindSpirit, "the active spirit is loaded");
		return (DryWindSpirit) entity;
	}

	private static void hitUntilDead(GameTestHelper helper, ServerPlayer player, Mob boss) {
		var level = player.level();
		for (int i = 0; i < 22 && boss.isAlive(); i++) {
			boss.setInvulnerableTime(0);
			boss.damageCooldownTime = 0;
			boss.hurtServer(level, level.damageSources().playerAttack(player), 6);
		}
		helper.assertFalse(boss.isAlive(), "vanilla sword damage can defeat the Risen Master");
	}

	private static void readBossBars(TestUtil.Connected connection, Set<UUID> bars) {
		for (var packet : TestUtil.Connected.only(connection.sent(), ClientboundBossEventPacket.class)) {
			packet.dispatch(new ClientboundBossEventPacket.Handler() {
				@Override
				public void add(UUID id, Component name, float progress, BossEvent.BossBarColor color,
						BossEvent.BossBarOverlay overlay, boolean darken, boolean music, boolean fog) {
					bars.add(id);
				}

				@Override
				public void remove(UUID id) {
					bars.remove(id);
				}
			});
		}
	}

	private static int count(ChestBlockEntity chest) {
		int count = 0;
		for (int slot = 0; slot < chest.getContainerSize(); slot++) {
			var stack = chest.getItem(slot);
			if (stack.is(MasterImprint.ITEM)) count += stack.getCount();
		}
		return count;
	}

	private static ShrineTrialData saved(GameTestHelper helper) {
		var source = ShrineTrialData.get(helper.getLevel());
		var tag = ShrineTrialData.CODEC.encodeStart(NbtOps.INSTANCE, source).getOrThrow();
		return ShrineTrialData.CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow();
	}
}
