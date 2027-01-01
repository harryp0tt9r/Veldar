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
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBossEventPacket;
import net.minecraft.network.protocol.game.ClientboundCooldownPacket;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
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
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.entity.projectile.arrow.SpectralArrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class ShrineTrialGameTest {
	private static final BlockPos START = new BlockPos(1, 1, 1);
	private static final BlockPos SPAWN = new BlockPos(3, 1, 3);
	private static final BlockPos REWARD = new BlockPos(3, 1, 1);

	private record Scene(BlockPos reward, ShrineTrialData.Site site, BlockPos spawn) {
	}

	@GameTest(padding = 16, maxTicks = 80)
	public void pairCanWinAndOpenOnlyOnceIncludingAfterReload(GameTestHelper helper) {
		var scene = place(helper);
		var first = TestUtil.connect(helper);
		var second = TestUtil.connect(helper);
		equip(first.player());
		equip(second.player());
		helper.runAfterDelay(12, () -> {
			var level = helper.getLevel();
			helper.assertValueEqual(interact(first.player(), scene.reward()), InteractionResult.PASS, "empty hand cannot open the vault");
			var boss = boss(helper, scene);
			helper.assertValueEqual(boss.getMaxHealth(), 300F, "Dry Wind has the same 300 health for two players");
			helper.assertValueEqual(saved(helper).attempt(scene.site()).orElseThrow().boss(), boss.getUUID(), "active UUID survives serialization");
			boss.hurtServer(level, level.damageSources().playerAttack(first.player()), 12);
			var loaded = reload(helper, boss);
			helper.assertValueEqual(loaded.getHealth(), boss.getHealth(), "restored boss keeps the pair's battle progress");
			helper.assertValueEqual(loaded.phase(), DryWindSpirit.Phase.RECOVER, "the attack is cancelled on restart");
			helper.assertValueEqual(loaded, boss(helper, scene), "exactly the restored boss is current");
			finishDefeat(helper, second.player(), loaded, () -> {
				try {
					helper.assertTrue(ShrineTrials.completed(level, scene.site().starter()), "player kill unlocks the shrine");
					var master = loaded.masterId();
					helper.assertValueEqual(first.player().getInventory().countItem(MasterKey.ITEM), 0, "partner gets no second key");
					helper.assertValueEqual(second.player().getInventory().countItem(MasterKey.ITEM), 1, "winner gets the sole key");
					var target = scene.reward().east(2);
					var remoteSite = new ShrineTrialData.Site(level, target.east());
					ShrineTrials.placeDemoSite(level, remoteSite.starter(), target.east(3), target, master);
					var vault = (ShrineVault.Vault) level.getBlockEntity(target);
					helper.assertValueEqual(vault.master(), master, "master is assigned before combat");
					helper.assertTrue(saved(helper).attempt(remoteSite).isEmpty(), "the second shrine has not awakened");
					var wrong = MasterKey.create(ShrineMasters.WINDFALL.id());
					first.player().setItemInHand(InteractionHand.MAIN_HAND, wrong);
					helper.assertValueEqual(interact(first.player(), target), InteractionResult.PASS, "wrong master is refused");
					helper.assertTrue(ItemStack.matches(first.player().getMainHandItem(), wrong) && wrong.getCount() == 1,
						"the wrong key survives");
					var oldImprint = MasterImprint.create(master);
					first.player().setItemInHand(InteractionHand.MAIN_HAND, oldImprint);
					helper.assertValueEqual(interact(first.player(), target), InteractionResult.PASS, "even a matching imprint is refused");
					helper.assertTrue(ItemStack.matches(first.player().getMainHandItem(), oldImprint) && oldImprint.getCount() == 1,
						"the old imprint survives");
					var key = ShrineRewardChecks.takeKey(second.player(), master);
					first.player().setItemInHand(InteractionHand.MAIN_HAND, key);
					helper.assertValueEqual(interact(first.player(), target), InteractionResult.SUCCESS, "another player can redeem at an unbeaten shrine");
					helper.assertTrue(ShrineRewardChecks.isImprint(first.player().getMainHandItem(), master)
						&& first.player().getMainHandItem().getCount() == 1 && key.isEmpty(), "one key becomes one imprint");
					ShrineRewardChecks.assertSpent(second.player(), target, master);
					helper.assertFalse(ShrineTrials.completed(level, remoteSite.starter()), "opening a vault does not finish its trial");
					helper.assertFalse(level.getBlockState(scene.reward()).getValue(BlockStateProperties.OPEN), "the first vault stays closed");
					helper.assertValueEqual(saved(helper).imprint(scene.site()).orElseThrow(), master, "finished reward persists");
					helper.assertTrue(saved(helper).attempt(scene.site()).isEmpty(), "victory clears the active UUID");

					var state = level.getBlockState(target);
					var diskVault = vault.saveWithFullMetadata(level.registryAccess());
					var reloaded = (ShrineVault.Vault) BlockEntity.loadStatic(target, state, diskVault, level.registryAccess());
					helper.assertTrue(reloaded != null && master.equals(reloaded.master()), "vault master survives serialization");
					level.setBlockEntity(reloaded);
					ShrineRewardChecks.assertSpent(second.player(), target, master);
					helper.succeed();
				} finally {
					first.leave();
					second.leave();
				}
			});
		});
	}

	@GameTest(padding = 16)
	public void fullInventoryDropsOneKeyAndRedeemsOneFromAStack(GameTestHelper helper) {
		var scene = place(helper);
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		equip(player);
		var inventory = player.getInventory();
		for (int slot = 0; slot < inventory.getNonEquipmentItems().size(); slot++) {
			inventory.setItem(slot, new ItemStack(Items.STICK, 64));
		}
		helper.runAfterDelay(12, () -> {
			try {
				var level = helper.getLevel();
				var spirit = boss(helper, scene);
				var master = spirit.masterId();
				spirit.setHealth(1);
				spirit.hurtServer(level, level.damageSources().playerAttack(player), 12);
				var nearby = player.getBoundingBox().inflate(2);
				var dropped = level.getEntitiesOfClass(ItemEntity.class, nearby, item -> ShrineRewardChecks.isKey(item.getItem(), master));
				helper.assertValueEqual(dropped.size(), 1, "one key entity drops beside the credited player");
				var drop = dropped.getFirst();
				helper.assertValueEqual(drop.getItem().getCount(), 1, "the overflow contains one key");
				helper.assertValueEqual(inventory.countItem(MasterKey.ITEM), 0, "overflow does not duplicate the key in inventory");
				var keys = drop.getItem().copyWithCount(2);
				drop.discard();
				player.setItemInHand(InteractionHand.MAIN_HAND, keys);
				helper.assertValueEqual(interact(player, scene.reward()), InteractionResult.SUCCESS, "a stack can open a matching vault");
				helper.assertTrue(ShrineRewardChecks.isKey(player.getMainHandItem(), master) && keys.getCount() == 1,
					"the opened vault consumes only one key from the stack");
				var imprints = level.getEntitiesOfClass(ItemEntity.class, nearby, item -> ShrineRewardChecks.isImprint(item.getItem(), master));
				helper.assertValueEqual(imprints.stream().mapToInt(item -> item.getItem().getCount()).sum(), 1,
					"with no inventory space the vault drops one matching imprint");
				ShrineRewardChecks.assertSpent(player, scene.reward(), master);
				helper.succeed();
			} finally {
				connection.leave();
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
				redeemEarnedKey(helper, player, scene.reward(), boss.masterId());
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
				redeemEarnedKey(helper, player, scene.reward(), boss.masterId());
				helper.succeed();
			} finally {
				connection.leave();
			}
		});
	}

	@GameTest(padding = 32, maxTicks = 270)
	public void defeatedPlayerCanReturnToTheSameFullyHealedSpirit(GameTestHelper helper) {
		var scene = place(helper);
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		equip(player);
		helper.runAfterDelay(12, () -> {
			var original = boss(helper, scene);
			try {
				helper.assertValueEqual(original.getMaxHealth(), 300F, "solo Dry Wind has 300 health");
				original.hurtServer(helper.getLevel(), helper.getLevel().damageSources().genericKill(), 400);
				helper.assertValueEqual(original.getHealth(), 300F, "uncredited environmental damage cannot win the encounter");
				original.hurtServer(player.level(), player.level().damageSources().playerAttack(player), 168);
				helper.assertTrue(original.secondPhase(), "the lost attempt had reached the second phase");
				player.hurtServer(player.level(), player.level().damageSources().mobAttack(original), 200);
				helper.assertFalse(player.isAlive(), "player is defeated by the master");
			} finally {
				connection.leave();
			}
			helper.runAfterDelay(170, () -> {
				var retry = TestUtil.connect(helper);
				equip(retry.player());
				var current = boss(helper, scene);
				helper.assertValueEqual(current.getUUID(), original.getUUID(), "retry keeps the living master's UUID");
				helper.assertValueEqual(current.getHealth(), current.getMaxHealth(), "master heals after the arena empties");
				helper.assertValueEqual(current.phase(), DryWindSpirit.Phase.WAITING, "boss returns to its waiting position");
				helper.assertFalse(current.secondPhase(), "the reset also clears the awakened state");
				helper.assertFalse(ShrineTrials.completed(helper.getLevel(), scene.site().starter()), "player defeat leaves no reward");
				finishDefeat(helper, retry.player(), current, () -> {
					retry.leave();
					helper.succeed();
				});
			});
		});
	}

	@GameTest(padding = 32, maxTicks = 100)
	public void dryWindResumesWhenSurvivorReturnsBeforeReset(GameTestHelper helper) {
		var scene = place(helper);
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		equip(player);
		helper.runAfterDelay(12, () -> {
			var original = boss(helper, scene);
			original.setHealth(201);
			player.snapTo(Vec3.atBottomCenterOf(scene.spawn().east(18)));
			helper.runAfterDelay(30, () -> {
				player.snapTo(helper.absoluteVec(new Vec3(2.5, 1, 2.5)));
				helper.assertValueEqual(boss(helper, scene), original, "the short absence preserves the spirit");
				helper.assertValueEqual(original.getHealth(), 201F, "the short absence preserves the battle progress");
				finishDefeat(helper, player, original, () -> {
					connection.leave();
					helper.succeed();
				});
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
		defender.getAttribute(Attributes.MAX_HEALTH).setBaseValue(60);
		defender.setHealth(defender.getMaxHealth());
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
				first.sent();
				second.sent();
			}).thenWaitUntil(() -> helper.assertValueEqual(boss(helper, scene).phase(), DryWindSpirit.Phase.STRIKE, "windup releases a single strike"))
			.thenExecute(() -> {
				helper.assertFalse(defender.isBlocking(), "a successfully blocked sweep lowers the shield");
				helper.assertValueEqual(defender.getHealth(), defenderHealth, "ordinary shield blocks the strike");
				helper.assertTrue(defender.getOffhandItem().getDamageValue() > 0, "the blocked strike wears the ordinary shield");
				helper.assertValueEqual(partner.getHealth(), partnerHealth, "sidestepping the committed sector avoids the strike");
				var cooldowns = TestUtil.Connected.only(first.sent(), ClientboundCooldownPacket.class);
				helper.assertTrue(cooldowns.stream().anyMatch(packet -> packet.duration() == 120),
					"the blocking client receives a six-second cooldown");
				helper.assertTrue(TestUtil.Connected.only(second.sent(), ClientboundCooldownPacket.class).isEmpty(),
					"the second player receives no cooldown");
				helper.assertTrue(defender.getCooldowns().isOnCooldown(defender.getOffhandItem()), "the shield is temporarily unavailable");
				for (int tick = 0; tick < 119; tick++) defender.doTick();
				helper.assertTrue(defender.getCooldowns().isOnCooldown(defender.getOffhandItem()), "shield remains disabled through tick 119");
				defender.doTick();
				helper.assertFalse(defender.getCooldowns().isOnCooldown(defender.getOffhandItem()), "shield recovers after 120 ticks");
			}).thenWaitUntil(() -> helper.assertValueEqual(boss(helper, scene).phase(), DryWindSpirit.Phase.WINDUP, "spirit attacks again after recovery"))
			.thenWaitUntil(() -> helper.assertValueEqual(boss(helper, scene).phase(), DryWindSpirit.Phase.STRIKE, "second strike is released"))
			.thenExecute(() -> {
				helper.assertTrue(defender.getHealth() < defenderHealth, "standing unguarded in the sector takes damage");
				helper.assertFalse(defender.getCooldowns().isOnCooldown(defender.getOffhandItem()), "an unguarded hit does not disable a shield");
				helper.assertValueEqual(partner.getHealth(), partnerHealth, "second participant stays outside the sector");
				finishDefeat(helper, defender, boss(helper, scene), () -> {
					first.leave();
					second.leave();
					helper.succeed();
				});
			});
	}

	@GameTest(padding = 16, maxTicks = 80)
	public void otherSpiritTakesHalfDamageOnlyWhenHitAtOrBelowHalfHealth(GameTestHelper helper) {
		var scene = place(helper, ShrineMasters.WINDFALL);
		var first = TestUtil.connect(helper);
		var second = TestUtil.connect(helper);
		equip(first.player());
		equip(second.player());
		var level = helper.getLevel();
		helper.runAfterDelay(12, () -> {
			try {
				var spirit = boss(helper, scene);
				helper.assertValueEqual(spirit.getHealth(), 300F, "a pair still starts with 300 HP");
				var sword = level.damageSources().playerAttack(first.player());
				spirit.hurtServer(level, sword, 145);
				helper.assertValueEqual(spirit.getHealth(), 155F, "damage above half is unscaled");
				spirit.damageCooldownTime = 0;
				spirit.hurtServer(level, sword, 10);
				helper.assertValueEqual(spirit.getHealth(), 145F, "a crossing hit deals its full damage");
				spirit.hurtServer(level, level.damageSources().playerAttack(second.player()), 14);
				helper.assertValueEqual(spirit.getHealth(), 143F, "vanilla cooldown admits the stronger hit's extra four damage, then halves it");
				spirit.setHealth(150);
				var loaded = reload(helper, spirit);
				var arrow = new Arrow(level, second.player(), new ItemStack(Items.ARROW), new ItemStack(Items.BOW));
				helper.assertTrue(arrowHit(second.player(), loaded, arrow), "arrows still hit this spirit at half health");
				helper.assertValueEqual(loaded.getHealth(), 147.5F, "an arrow at exactly half health does half damage");
				helper.assertFalse(loaded.secondPhase() || loaded.phase() == DryWindSpirit.Phase.TRANSITION, "Windfall gains no transition");
				helper.succeed();
			} finally {
				first.leave();
				second.leave();
			}
		});
	}

	@GameTest(padding = 16, maxTicks = 80)
	public void dryWindMigrates093AtHalfHealthWithoutRepeatingTransition(GameTestHelper helper) {
		var scene = place(helper);
		var connection = TestUtil.connect(helper);
		equip(connection.player());
		var level = helper.getLevel();
		helper.runAfterDelay(12, () -> {
			try {
				var original = boss(helper, scene);
				original.getAttribute(Attributes.MAX_HEALTH).setBaseValue(100);
				original.setHealth(50);
				var link = original.getAttachedOrThrow(ShrineTrials.BOSS);
				var tag = saveEntity(helper, original);
				tag.remove("SpiritSecondPhase");
				tag.remove("SpiritNextAttack");
				var migrated = reload(helper, original, tag);
				helper.assertValueEqual(migrated.getMaxHealth(), 300F, "0.9.3 spirit loads with the updated maximum");
				helper.assertValueEqual(migrated.getHealth(), 150F, "half health from 0.9.3 remains half health");
				helper.assertTrue(migrated.secondPhase(), "old half-health Dry Wind is inferred to be awakened");
				helper.assertValueEqual(migrated.phase(), DryWindSpirit.Phase.RECOVER, "the fight resumes without a new transition");
				helper.assertValueEqual(migrated.getAttachedOrThrow(ShrineTrials.BOSS), link, "the active boss link survives migration");
				helper.assertValueEqual(boss(helper, scene), migrated, "the migrated boss is still current for the site");
				helper.assertFalse(ShrineTrials.completed(level, scene.site().starter()), "migration alone does not grant a reward");
				helper.succeed();
			} finally {
				connection.leave();
			}
		});
	}

	@GameTest(padding = 32, maxTicks = 180)
	public void dryWindClampsLethalDamageAndPreservesTransitionOnReload(GameTestHelper helper) {
		var scene = place(helper);
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		equip(player);
		var level = helper.getLevel();
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(boss(helper, scene).engaged(), "arena entry starts the encounter"))
			.thenExecute(() -> {
				var spirit = boss(helper, scene);
				var normal = new Arrow(level, player, new ItemStack(Items.ARROW), new ItemStack(Items.BOW));
				helper.assertTrue(arrowHit(player, spirit, normal), "ordinary arrows hurt in phase one");
				spirit.damageCooldownTime = 0;
				spirit.hurtServer(level, level.damageSources().playerAttack(player), 400);
				helper.assertValueEqual(spirit.getHealth(), 150F, "one lethal blow stops at 150 HP");
				helper.assertValueEqual(spirit.phase(), DryWindSpirit.Phase.TRANSITION, "the threshold starts the transition");
				helper.assertFalse(ShrineTrials.completed(level, scene.site().starter()), "the threshold does not unlock the reward");
			}).thenExecuteAfter(11, () -> {
				var spirit = boss(helper, scene);
				long start = spirit.phaseStarted();
				// 0.9.4 persisted the same transition at 50/100 HP.
				spirit.getAttribute(Attributes.MAX_HEALTH).setBaseValue(100);
				spirit.setHealth(50);
				var loaded = reload(helper, spirit);
				helper.assertValueEqual(loaded.getMaxHealth(), 300F, "an older transitioning boss gets the new maximum");
				helper.assertValueEqual(loaded.getHealth(), 150F, "restored Dry Wind retains the same health fraction");
				helper.assertTrue(loaded.secondPhase(), "the awakened state persists during the transition");
				helper.assertValueEqual(loaded.phase(), DryWindSpirit.Phase.TRANSITION, "transition resumes after reload");
				helper.assertValueEqual(loaded.phaseStarted(), start, "time already spent in the transition survives reload");
				loaded.damageCooldownTime = 0;
				helper.assertFalse(loaded.hurtServer(level, level.damageSources().playerAttack(player), 8),
					"melee cannot hurt the spirit during the transition");
			}).thenWaitUntil(() -> {
				var spirit = boss(helper, scene);
				helper.assertFalse(spirit.phase() == DryWindSpirit.Phase.TRANSITION, "the transition expires on schedule");
			}).thenExecute(() -> {
				var spirit = reload(helper, boss(helper, scene));
				helper.assertValueEqual(spirit.getHealth(), 150F, "subsequent reload keeps the new health");
				helper.assertTrue(spirit.secondPhase(), "the awakened state survives another restart at half health");
				helper.assertFalse(spirit.phase() == DryWindSpirit.Phase.TRANSITION, "the expired transition does not restart");
				var bow = new ItemStack(Items.BOW);
				var arrows = List.<AbstractArrow>of(
					new Arrow(level, player, new ItemStack(Items.ARROW), bow),
					new Arrow(level, player, new ItemStack(Items.TIPPED_ARROW), bow),
					new SpectralArrow(level, player, new ItemStack(Items.SPECTRAL_ARROW), bow));
				for (var arrow : arrows) {
					helper.assertFalse(arrowHit(player, spirit, arrow), "all arrow types are rejected after the transition");
				}
				helper.assertValueEqual(spirit.getHealth(), 150F, "rejected arrows cause no HP loss");
				helper.assertTrue(spirit.hurtServer(level, level.damageSources().playerAttack(player), 8), "melee works after the transition");
				helper.assertValueEqual(spirit.getHealth(), 146F, "melee removes half damage from 150 HP");
			}).thenWaitUntil(() -> helper.assertValueEqual(helpers(helper, scene).size(), 2, "the transition leads to the helper wave"))
			.thenExecute(() -> {
				try {
					var summoned = helpers(helper, scene).getFirst();
					helper.assertValueEqual(summoned.getMaxHealth(), 30F, "the ash helper has 30 HP");
					helper.assertTrue(arrowHit(player, summoned, new Arrow(level, player, new ItemStack(Items.ARROW), new ItemStack(Items.BOW))),
						"the ordinary arrow hurts an ash helper");
					helper.assertValueEqual(summoned.getHealth(), 25F, "the helper takes the full hit");
					summoned.setHealth(15F);
					helper.assertTrue(arrowHit(player, summoned, new Arrow(level, player, new ItemStack(Items.ARROW), new ItemStack(Items.BOW))),
						"the ordinary arrow still hurts a half-health ash helper");
					helper.assertValueEqual(summoned.getHealth(), 10F, "the half-health helper takes the full hit");
					var spirit = reload(helper, boss(helper, scene));
					helper.assertFalse(spirit.phase() == DryWindSpirit.Phase.TRANSITION, "reload after awakening cannot repeat the transition");
					hitUntilDead(helper, player, spirit);
				} finally {
					connection.leave();
				}
			}).thenSucceed();
	}

	@GameTest(padding = 32, maxTicks = 70)
	public void dryWindShieldCooldownDependsOnTheVanillaBlockAndMove(GameTestHelper helper) {
		var scene = place(helper);
		var first = TestUtil.connect(helper);
		var second = TestUtil.connect(helper);
		var defender = first.player();
		equip(defender);
		equip(second.player());
		var level = helper.getLevel();
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(boss(helper, scene).engaged(), "arena entry starts the encounter"))
			.thenExecute(() -> {
				try {
					var spirit = boss(helper, scene);
					var origin = Vec3.atBottomCenterOf(scene.spawn());
					spirit.snapTo(origin, 0, 0);
					spirit.secondPhase(true);
					defender.snapTo(origin.add(0, 0, 2));
					second.player().snapTo(origin.add(2, 0, 0));
					var damage = level.damageSources().mobAttack(spirit);
					var shield = defender.getOffhandItem();
					for (var move : DryWindSpirit.Attack.values()) {
						spirit.attack(move);
						spirit.phase(DryWindSpirit.Phase.STRIKE, level.getGameTime(), 6);
						defender.damageCooldownTime = 0;
						defender.setYRot(180);
						defender.startUsingItem(InteractionHand.OFF_HAND);
						for (int tick = 0; tick < 6; tick++) defender.doTick();
						helper.assertTrue(defender.isBlocking(), "the vanilla shield is ready");
						first.sent();
						float before = defender.getHealth();
						defender.hurtServer(level, damage, 7);
						helper.assertValueEqual(defender.getHealth(), before, "the shield absorbs " + move);
						helper.assertValueEqual(defender.getCooldowns().isOnCooldown(shield), move != DryWindSpirit.Attack.SPIN,
							"only sweep and thrust disable the shield");
						var cooldowns = TestUtil.Connected.only(first.sent(), ClientboundCooldownPacket.class);
						helper.assertValueEqual(cooldowns.stream().anyMatch(packet -> packet.duration() == 120),
							move != DryWindSpirit.Attack.SPIN, "sweep and thrust send a 120-tick cooldown to the blocker");
						helper.assertFalse(second.player().getCooldowns().isOnCooldown(second.player().getOffhandItem()), "the bystander keeps a usable shield");
						defender.stopUsingItem();
						for (int tick = 0; tick < 120; tick++) defender.doTick();
					}
					spirit.attack(DryWindSpirit.Attack.THRUST);
					defender.damageCooldownTime = 0;
					defender.snapTo(origin.add(0, 0, 2));
					defender.setYRot(0);
					defender.startUsingItem(InteractionHand.OFF_HAND);
					for (int tick = 0; tick < 6; tick++) defender.doTick();
					float before = defender.getHealth();
					defender.hurtServer(level, damage, 7);
					helper.assertTrue(defender.getHealth() < before, "a raised shield facing away from the spirit does not block");
					helper.assertFalse(defender.getCooldowns().isOnCooldown(shield), "an unsuccessful block never disables the shield");
					helper.assertTrue(DryWindSpirit.hitShape(new Vec3(0, 0, -3.8), new Vec3(0, 0, 1),
						DryWindSpirit.Attack.SPIN, false), "the spin reaches behind the spirit");
					helper.assertFalse(DryWindSpirit.hitShape(new Vec3(0, 0, 4.1), new Vec3(0, 0, 1),
						DryWindSpirit.Attack.SPIN, false), "stepping beyond the spin radius avoids it");
					helper.assertFalse(DryWindSpirit.hitShape(new Vec3(1.1, 0, 4), new Vec3(0, 0, 1),
						DryWindSpirit.Attack.THRUST, false), "stepping across the thrust line avoids it");
				} finally {
					first.leave();
					second.leave();
				}
			}).thenSucceed();
	}

	@GameTest(padding = 32, maxTicks = 430)
	public void dryWindUsesThreeDistinctWindupsAfterAwakening(GameTestHelper helper) {
		var scene = place(helper);
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		equip(player);
		player.getAttribute(Attributes.MAX_HEALTH).setBaseValue(500);
		player.setHealth(player.getMaxHealth());
		var level = helper.getLevel();
		var sequence = helper.startSequence()
			.thenWaitUntil(() -> {
				var spirit = boss(helper, scene);
				assertWindup(helper, spirit, DryWindSpirit.Attack.SWEEP);
				helper.assertFalse(spirit.secondPhase(), "the first phase uses the sweep");
			})
			.thenExecute(() -> boss(helper, scene).hurtServer(level, level.damageSources().playerAttack(player), 155))
			.thenWaitUntil(() -> helper.assertValueEqual(helpers(helper, scene).size(), 2, "the wave arrives after awakening"))
			.thenExecute(() -> helpers(helper, scene).forEach(Entity::discard));
		for (var move : DryWindSpirit.Attack.values()) {
			sequence.thenWaitUntil(() -> assertWindup(helper, boss(helper, scene), move))
				.thenWaitUntil(() -> helper.assertValueEqual(boss(helper, scene).phase(), DryWindSpirit.Phase.STRIKE, "the windup releases " + move))
				.thenWaitUntil(() -> helper.assertValueEqual(boss(helper, scene).phase(), DryWindSpirit.Phase.RECOVER, "recovery follows " + move))
				.thenExecute(() -> {
					var spirit = boss(helper, scene);
					helper.assertValueEqual(spirit.phaseDuration(), move == DryWindSpirit.Attack.THRUST
						? DryWindSpirit.THRUST_RECOVER_TICKS : 21, "Dry Wind gives a counterattack window");
					var destination = spirit.position().subtract(Vec3.atBottomCenterOf(scene.spawn())).normalize();
					player.snapTo(spirit.position().subtract(destination.scale(2)));
				}).thenWaitUntil(() -> {
					var spirit = boss(helper, scene);
					helper.assertValueEqual(spirit.phase(), DryWindSpirit.Phase.PURSUE, "pursuit follows recovery");
					helper.assertValueEqual(spirit.phaseDuration(), 10, "Dry Wind pursues for at least 10 ticks");
				});
		}
		sequence.thenExecute(connection::leave).thenSucceed();
	}

	@GameTest(padding = 32, maxTicks = 80)
	public void dryWindSweepAndThrustUseTheirOwnRawDamage(GameTestHelper helper) {
		var scene = place(helper);
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		prepareDamageTarget(player);
		var level = helper.getLevel();
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(boss(helper, scene).engaged(), "the boss is engaged"))
			.thenExecute(() -> {
				try {
					var spirit = boss(helper, scene);
					var now = level.getGameTime();
					for (var move : List.of(DryWindSpirit.Attack.SWEEP, DryWindSpirit.Attack.THRUST)) {
						player.snapTo(spirit.position().add(spirit.forward().scale(2)));
						player.damageCooldownTime = 0;
						player.setHealth(player.getMaxHealth());
						spirit.attack(move);
						spirit.phase(DryWindSpirit.Phase.WINDUP, now - 1, 1);
						spirit.fight(level, player, List.of(player), now);
						if (move == DryWindSpirit.Attack.THRUST) {
							for (int tick = 1; tick < DryWindSpirit.THRUST_STRIKE_TICKS; tick++) {
								spirit.fight(level, player, List.of(player), now + tick);
							}
						}
						helper.assertValueEqual(player.getMaxHealth() - player.getHealth(),
							move == DryWindSpirit.Attack.SWEEP ? 25F : 30F, "unarmored player takes the committed attack damage");
					}
				} finally {
					connection.leave();
				}
			}).thenSucceed();
	}

	@GameTest(padding = 32, maxTicks = 80)
	public void dryWindThrustMovesBeforeDamagingAndStopsOnUnsafeTerrain(GameTestHelper helper) {
		var scene = place(helper);
		var first = TestUtil.connect(helper);
		var second = TestUtil.connect(helper);
		var line = first.player();
		var dodge = second.player();
		prepareDamageTarget(line);
		prepareDamageTarget(dodge);
		var level = helper.getLevel();
		var arenaChunk = ChunkPos.containing(scene.spawn());
		int anchorX = (scene.reward().getX() & 15) == 6 ? 10 : 6;
		var anchor = new BlockPos(arenaChunk.getMinBlockX() + anchorX, scene.spawn().getY(), arenaChunk.getMinBlockZ() + 1);
		var centre = Vec3.atBottomCenterOf(anchor);
		var link = new ShrineTrials.BossLink(scene.site(), anchor, ShrineMasters.DRY_WIND.id());
		// The default structure has barrier blocks around it and may end before the next chunk.
		for (int x = -3; x <= 3; x++) {
			for (int z = 0; z <= 13; z++) {
				level.setBlockAndUpdate(anchor.offset(x, -1, z), Blocks.STONE.defaultBlockState());
				for (int y = 0; y <= 2; y++) {
					var position = anchor.offset(x, y, z);
					if (!position.equals(scene.reward())) level.setBlockAndUpdate(position, Blocks.AIR.defaultBlockState());
				}
			}
		}
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(boss(helper, scene).engaged(), "arena entry starts the encounter"))
			.thenExecute(() -> {
				var spirit = boss(helper, scene);
				var originalLink = spirit.getAttachedOrThrow(ShrineTrials.BOSS);
				try {
					spirit.setAttached(ShrineTrials.BOSS, link);
					var direction = spirit.forward();
					var side = new Vec3(-direction.z, 0, direction.x);
					var players = List.of(line, dodge);
					long now = level.getGameTime();
					spirit.secondPhase(true);
					spirit.attack(DryWindSpirit.Attack.THRUST);
					spirit.snapTo(centre);
					line.snapTo(centre.add(direction.scale(3)));
					dodge.snapTo(line.position().add(side.scale(1.5)));
					spirit.phase(DryWindSpirit.Phase.WINDUP, now - 1, 1);
					spirit.fight(level, line, players, now);
					helper.assertValueEqual(line.getHealth(), 60F, "distant player is safe while the thrust approaches");
					// The old target changes lanes. A different player remains on the original line.
					for (int tick = 1; tick < DryWindSpirit.THRUST_STRIKE_TICKS; tick++) {
						line.damageCooldownTime = 0;
						spirit.fight(level, dodge, players, now + tick);
					}
					helper.assertTrue(Math.abs(centre.distanceTo(spirit.position()) - 5) < .01, "the open thrust covers five blocks");
					helper.assertTrue(spirit.position().distanceTo(centre.add(direction.scale(5))) < .01, "changing targets cannot turn the thrust");
					helper.assertValueEqual(line.getHealth(), 30F, "the swept contact hits once despite cleared damage cooldown");
					helper.assertValueEqual(dodge.getHealth(), 60F, "the player outside the instant lane can counterattack");
					spirit.fight(level, dodge, players, now + DryWindSpirit.THRUST_STRIKE_TICKS);
					helper.assertValueEqual(spirit.phase(), DryWindSpirit.Phase.RECOVER, "the completed thrust has a counterattack pause");

					spirit.snapTo(centre);
					line.snapTo(centre.add(direction.scale(.7)));
					line.setYRot(spirit.strikeYaw() + 180);
					line.setHealth(60F);
					line.damageCooldownTime = 0;
					line.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
					line.startUsingItem(InteractionHand.OFF_HAND);
					for (int tick = 0; tick < 6; tick++) line.doTick();
					first.sent();
					now += 20;
					spirit.phase(DryWindSpirit.Phase.WINDUP, now - 1, 1);
					spirit.fight(level, line, players, now);
					helper.assertValueEqual(line.getHealth(), 60F, "a shield faces the spirit's approach even when it passes the defender");
					helper.assertTrue(TestUtil.Connected.only(first.sent(), ClientboundCooldownPacket.class).stream()
						.anyMatch(packet -> packet.duration() == 120), "the swept contact disables the blocked shield for six seconds");
					line.stopUsingItem();
					line.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);

					for (boolean wall : List.of(true, false)) {
						for (int offset = -2; offset <= 2; offset++) {
							var obstacle = BlockPos.containing(centre.add(direction.scale(2.4)).add(side.scale(offset)));
							if (wall) {
								level.setBlockAndUpdate(obstacle, Blocks.STONE.defaultBlockState());
								level.setBlockAndUpdate(obstacle.above(), Blocks.STONE.defaultBlockState());
							} else {
								level.setBlockAndUpdate(obstacle, Blocks.AIR.defaultBlockState());
								level.setBlockAndUpdate(obstacle.above(), Blocks.AIR.defaultBlockState());
								level.setBlockAndUpdate(obstacle.below(), Blocks.AIR.defaultBlockState());
							}
						}
						spirit.snapTo(centre);
						line.snapTo(centre.add(direction.scale(4)));
						line.setHealth(60F);
						now += 20;
						spirit.phase(DryWindSpirit.Phase.WINDUP, now - 1, 1);
						for (int tick = 0; tick < DryWindSpirit.THRUST_STRIKE_TICKS; tick++) {
							spirit.fight(level, line, players, now + tick);
						}
						helper.assertTrue(centre.distanceTo(spirit.position()) < 2.4, "the thrust stops at the wall or gap");
						helper.assertValueEqual(line.getHealth(), 60F, "the hit does not continue past a wall or gap");
					}
					spirit.snapTo(centre.add(direction.scale(ShrineTrials.arenaRadius(link) - 1.5)));
					now += 20;
					spirit.phase(DryWindSpirit.Phase.WINDUP, now - 1, 1);
					for (int tick = 0; tick < DryWindSpirit.THRUST_STRIKE_TICKS; tick++) {
						spirit.fight(level, line, players, now + tick);
					}
					helper.assertTrue(ShrineTrials.inArena(spirit, link), "the thrust cannot cross the arena boundary");
				} finally {
					spirit.setAttached(ShrineTrials.BOSS, originalLink);
					first.leave();
					second.leave();
				}
			}).thenSucceed();
	}

	@GameTest(padding = 32, maxTicks = 105)
	public void dryWindSpinLandsThreeWavesAndChecksTheRadiusEachTime(GameTestHelper helper) {
		var scene = place(helper);
		var first = TestUtil.connect(helper);
		var second = TestUtil.connect(helper);
		var stationary = first.player();
		var dodging = second.player();
		prepareDamageTarget(stationary);
		prepareDamageTarget(dodging);
		var centre = Vec3.atBottomCenterOf(scene.spawn());
		var level = helper.getLevel();
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(boss(helper, scene).engaged(), "the boss is engaged"))
			.thenExecute(() -> {
				var spirit = boss(helper, scene);
				spirit.snapTo(centre);
				stationary.snapTo(centre.add(2, 0, 0));
				dodging.snapTo(centre.add(0, 0, 2));
				spirit.secondPhase(true);
				spirit.attack(DryWindSpirit.Attack.SPIN);
				spirit.phase(DryWindSpirit.Phase.WINDUP, level.getGameTime(), 1);
			})
			.thenWaitUntil(() -> helper.assertValueEqual(boss(helper, scene).phase(), DryWindSpirit.Phase.STRIKE, "spin enters its strike phase"))
			.thenExecute(() -> {
				helper.assertValueEqual(boss(helper, scene).phaseDuration(), 32, "spin reserves time for all three waves");
				helper.assertValueEqual(stationary.getHealth(), 51F, "first wave hits the stationary player immediately");
				helper.assertValueEqual(dodging.getHealth(), 51F, "first wave reaches the second player as well");
				dodging.snapTo(centre.add(0, 0, 4.5));
			})
			.thenExecuteAfter(12, () -> {
				helper.assertValueEqual(stationary.getHealth(), 42F, "second wave hits through the normal damage cooldown");
				helper.assertValueEqual(dodging.getHealth(), 51F, "stepping out of range avoids wave two");
			})
			.thenExecuteAfter(12, () -> {
				helper.assertValueEqual(stationary.getHealth(), 33F, "third wave deals one more 9 HP hit");
				helper.assertValueEqual(dodging.getHealth(), 51F, "staying out of range avoids wave three");
				var restored = reload(helper, boss(helper, scene));
				helper.assertValueEqual(restored.phase(), DryWindSpirit.Phase.RECOVER, "reloading discards the in-progress spin");
			})
			.thenExecuteAfter(12, () -> {
				try {
					helper.assertValueEqual(stationary.getHealth(), 33F, "no spin impact repeats after reload");
				} finally {
					first.leave();
					second.leave();
				}
			}).thenSucceed();
	}

	@GameTest(padding = 32, maxTicks = 180)
	public void dryWindHelperTelegraphsBeforeItsUnarmoredHit(GameTestHelper helper) {
		var scene = place(helper);
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		prepareDamageTarget(player);
		var level = helper.getLevel();
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(boss(helper, scene).engaged(), "the boss is engaged"))
			.thenExecute(() -> boss(helper, scene).setHealth(149))
			.thenWaitUntil(() -> helper.assertValueEqual(helpers(helper, scene).size(), 2, "the helpers arrive"))
			.thenExecute(() -> {
				var wave = helpers(helper, scene);
				wave.getLast().discard();
				var ash = wave.getFirst();
				player.snapTo(ash.position().add(0, 0, 2));
				boss(helper, scene).phase(DryWindSpirit.Phase.RECOVER, level.getGameTime(), 80);
			})
			.thenWaitUntil(() -> helper.assertValueEqual(helpers(helper, scene).getFirst().phase(), DryWindSpirit.Phase.WINDUP, "helper signals its attack"))
			.thenExecute(() -> {
				helper.assertValueEqual(helpers(helper, scene).getFirst().phaseDuration(), 12, "helper telegraph is 12 ticks");
				helper.assertValueEqual(player.getHealth(), 60F, "telegraph precedes damage");
			})
			.thenWaitUntil(() -> helper.assertValueEqual(helpers(helper, scene).getFirst().phase(), DryWindSpirit.Phase.STRIKE, "helper releases its attack"))
			.thenExecute(() -> helper.assertValueEqual(player.getHealth(), 52.5F, "the helper hit deals exactly 7.5 HP"))
			.thenWaitUntil(() -> helper.assertValueEqual(helpers(helper, scene).getFirst().phase(), DryWindSpirit.Phase.RECOVER, "helper recovers after attacking"))
			.thenExecute(() -> {
				helper.assertValueEqual(helpers(helper, scene).getFirst().phaseDuration(), 14, "helper recovers for 14 ticks");
				helper.assertValueEqual(player.getHealth(), 52.5F, "only one hit lands per helper windup");
			})
			.thenWaitUntil(() -> helper.assertValueEqual(helpers(helper, scene).getFirst().phase(), DryWindSpirit.Phase.PURSUE, "helper must pursue again after recovery"))
			.thenExecute(() -> {
				try {
					helper.assertValueEqual(helpers(helper, scene).getFirst().phaseDuration(), 8, "helper pursues for at least 8 ticks");
				} finally {
					connection.leave();
				}
			}).thenSucceed();
	}

	private static void prepareDamageTarget(ServerPlayer player) {
		equip(player);
		player.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
		player.getAttribute(Attributes.MAX_HEALTH).setBaseValue(60);
		player.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
		player.setHealth(player.getMaxHealth());
	}

	private static void assertWindup(GameTestHelper helper, DryWindSpirit spirit, DryWindSpirit.Attack move) {
		helper.assertValueEqual(spirit.phase(), DryWindSpirit.Phase.WINDUP, "enter the attack windup");
		helper.assertValueEqual(spirit.attack(), move, "the expected attack is selected");
		int duration = switch (move) {
			case SWEEP -> spirit.secondPhase() ? 21 : 24;
			case SPIN -> 27;
			case THRUST -> 20;
		};
		helper.assertValueEqual(spirit.phaseDuration(), duration, "the faster windup duration for " + move);
	}

	private static boolean arrowHit(ServerPlayer player, DryWindSpirit spirit, AbstractArrow arrow) {
		var level = player.level();
		arrow.setPos(spirit.getX(), spirit.getY() + 1, spirit.getZ());
		spirit.damageCooldownTime = 0;
		return spirit.hurtServer(level, level.damageSources().arrow(arrow, player), 5);
	}

	@GameTest(padding = 32, maxTicks = 250)
	public void dryWindHelpersKeepTheirIdentitiesAndClearOnVictory(GameTestHelper helper) {
		var scene = place(helper);
		var first = TestUtil.connect(helper);
		var second = TestUtil.connect(helper);
		equip(first.player());
		equip(second.player());
		for (var player : List.of(first.player(), second.player())) {
			player.getAttribute(Attributes.MAX_HEALTH).setBaseValue(150);
			player.setHealth(player.getMaxHealth());
		}
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(boss(helper, scene).engaged(), "arena entry starts the encounter"))
			.thenExecute(() -> boss(helper, scene).setHealth(149))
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
				helper.assertValueEqual(interact(first.player(), scene.reward()), InteractionResult.PASS, "a helper gives no reward");
				hitUntilDead(helper, first.player(), boss(helper, scene));
			}).thenWaitUntil(() -> helper.assertTrue(helpers(helper, scene).isEmpty(), "victory removes the whole wave"))
			.thenExecute(() -> {
				first.leave();
				second.leave();
			}).thenSucceed();
	}

	@GameTest(padding = 32, maxTicks = 1160)
	public void dryWindHelpersHealAndRefillOnlyTheMissingSlot(GameTestHelper helper) {
		var scene = place(helper);
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		equip(player);
		player.getAttribute(Attributes.MAX_HEALTH).setBaseValue(3000);
		player.setHealth(player.getMaxHealth());
		var level = helper.getLevel();
		var centre = Vec3.atBottomCenterOf(scene.spawn());
		double x = (scene.spawn().getX() & 15) < 8 ? 1 : -1;
		double z = (scene.spawn().getZ() & 15) < 8 ? 1 : -1;
		var distantLane = new Vec3(x, 0, z).normalize();
		var outsideRange = centre.add(distantLane.scale(9.25));
		long[] waveAt = new long[1];
		java.util.UUID[] survivor = new java.util.UUID[1];
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(boss(helper, scene).engaged(), "arena entry starts the encounter"))
			.thenExecute(() -> boss(helper, scene).setHealth(149))
			.thenWaitUntil(() -> helper.assertValueEqual(helpers(helper, scene).size(), 2, "the helpers arrive"))
			.thenExecute(() -> {
				waveAt[0] = level.getGameTime();
				var owner = boss(helper, scene);
				var oldOwner = saveEntity(helper, owner);
				oldOwner.remove("SpiritNextSummonAt");
				reload(helper, owner, oldOwner);
				for (var spirit : helpers(helper, scene)) {
					spirit.getAttribute(Attributes.MAX_HEALTH).setBaseValue(10);
					spirit.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(3);
					spirit.setHealth(5);
					var oldHelper = saveEntity(helper, spirit);
					oldHelper.remove("SpiritHelperEpoch");
					oldHelper.remove("SpiritHealReadyAt");
					var migrated = reload(helper, spirit, oldHelper);
					helper.assertValueEqual(migrated.getMaxHealth(), 30F, "the old helper gets a 30 HP maximum");
					helper.assertValueEqual(migrated.getHealth(), 15F, "the old helper remains at half health");
					helper.assertValueEqual(migrated.getAttributeValue(Attributes.ATTACK_DAMAGE), 7.5, "old helper gets the updated attack strength");
				}
			})
			.thenExecuteAfter(DryWindSpirit.HELPER_HEAL_AGE - 2, () -> {
				var owner = boss(helper, scene);
				helper.assertValueEqual(owner.getHealth(), 149F, "helpers cannot heal before 15 seconds of life");
				var pair = helpers(helper, scene);
				helper.assertValueEqual(pair.size(), 2, "legacy helpers stay linked through the old expiry point");
				long now = level.getGameTime();
				owner.snapTo(centre);
				owner.getNavigation().stop();
				owner.setDeltaMovement(Vec3.ZERO);
				owner.phase(DryWindSpirit.Phase.RECOVER, now, 85);
				for (int index = 0; index < pair.size(); index++) {
					var spirit = pair.get(index);
					spirit.snapTo(centre.add(index == 0 ? -2 : 2, 0, 0));
					spirit.getNavigation().stop();
					spirit.setDeltaMovement(Vec3.ZERO);
					spirit.phase(DryWindSpirit.Phase.PURSUE, now, 10);
				}
			})
			.thenWaitUntil(() -> {
				var pair = helpers(helper, scene);
				helper.assertValueEqual(pair.stream().filter(spirit -> spirit.phase() == DryWindSpirit.Phase.CHANNEL).count(), 2L,
					"both helpers channel with a clear path to the boss");
			})
			.thenExecuteAfter(20, () -> {
				var owner = boss(helper, scene);
				helper.assertValueEqual(owner.getHealth(), 153F, "the pair heals four HP per second");
				helper.assertTrue(owner.secondPhase(), "healing above 150 HP cannot undo awakening");
				var pair = helpers(helper, scene);
				var interrupted = pair.getFirst();
				survivor[0] = pair.getLast().getUUID();
				interrupted.damageCooldownTime = 0;
				helper.assertTrue(interrupted.hurtServer(level, level.damageSources().playerAttack(player), 1), "damage lands on a channeling helper");
				helper.assertFalse(interrupted.phase() == DryWindSpirit.Phase.CHANNEL, "a hit immediately breaks the beam");
				reload(helper, interrupted);
			})
			.thenExecuteAfter(20, () -> {
				var owner = boss(helper, scene);
				helper.assertValueEqual(owner.getHealth(), 155F, "only the uninterrupted beam heals during the persisted grace period");
				var pair = helpers(helper, scene);
				var remaining = pair.stream().filter(spirit -> spirit.getUUID().equals(survivor[0])).findFirst().orElseThrow();
				var wall = BlockPos.containing(centre.lerp(remaining.position(), .5));
				level.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
				level.setBlockAndUpdate(wall.above(), Blocks.STONE.defaultBlockState());
				pair.stream().filter(spirit -> spirit != remaining).forEach(Entity::discard);
			})
			.thenExecuteAfter(2, () -> {
				var remaining = helpers(helper, scene).getFirst();
				helper.assertFalse(remaining.phase() == DryWindSpirit.Phase.CHANNEL, "losing sight breaks the other beam");
			})
			.thenExecuteAfter(DryWindSpirit.HELPER_HEAL_RETRY, () -> {
				var owner = reload(helper, boss(helper, scene));
				var remaining = helpers(helper, scene).getFirst();
				long now = level.getGameTime();
				owner.snapTo(centre);
				owner.getNavigation().stop();
				owner.setDeltaMovement(Vec3.ZERO);
				owner.phase(DryWindSpirit.Phase.RECOVER, now, 30);
				remaining.snapTo(centre.add(0, 0, 2));
				remaining.setDeltaMovement(Vec3.ZERO);
				remaining.phase(DryWindSpirit.Phase.PURSUE, now, 10);
			})
			.thenWaitUntil(() -> helper.assertValueEqual(helpers(helper, scene).getFirst().phase(),
				DryWindSpirit.Phase.CHANNEL, "a helper can channel again after the interruption grace"))
			.thenExecute(() -> {
				var remaining = helpers(helper, scene).getFirst();
				helper.assertTrue(level.isPositionEntityTicking(BlockPos.containing(outsideRange)),
					"the wounded helper remains in a ticking chunk after it leaves the beam range");
				for (int xOffset = -7; xOffset <= 7; xOffset++) {
					for (int zOffset = -7; zOffset <= 7; zOffset++) {
						var feet = scene.spawn().offset(xOffset, 0, zOffset);
						level.setBlockAndUpdate(feet.below(), Blocks.STONE.defaultBlockState());
						for (int y = 0; y <= 2; y++) {
							var block = feet.above(y);
							if (!block.equals(scene.reward())) level.setBlockAndUpdate(block, Blocks.AIR.defaultBlockState());
						}
					}
				}
				remaining.snapTo(outsideRange);
				remaining.getNavigation().stop();
				remaining.setDeltaMovement(Vec3.ZERO);
				var owner = boss(helper, scene);
				helper.assertTrue(remaining.hasLineOfSight(owner), "the distant helper still sees its owner");
				helper.assertTrue(remaining.distanceTo(owner) > 8, "the owner is outside the beam range");
				helper.assertTrue(ShrineTrials.inArena(remaining, owner.getAttachedOrThrow(ShrineTrials.BOSS)),
					"the helper can be outside beam range while still inside the arena");
			})
			.thenExecuteAfter(2, () -> helper.assertFalse(helpers(helper, scene).getFirst().phase() == DryWindSpirit.Phase.CHANNEL,
				"leaving the eight-block beam range interrupts the channel"))
			.thenWaitUntil(() -> helper.assertTrue(level.getGameTime() - waveAt[0] >= DryWindSpirit.SUMMON_INTERVAL - 5,
				"the first refill is still due at the original 40-second deadline"))
			.thenExecute(() -> helper.assertValueEqual(helpers(helper, scene).size(), 1, "no early replacement arrives"))
			.thenWaitUntil(() -> helper.assertValueEqual(helpers(helper, scene).size(), 2, "the refill adds only the missing helper"))
			.thenExecute(() -> {
				helper.assertTrue(helpers(helper, scene).stream().anyMatch(spirit -> spirit.getUUID().equals(survivor[0])),
					"the surviving helper keeps its identity");
				connection.leave();
			})
			.thenWaitUntil(() -> {
				helper.assertValueEqual(boss(helper, scene).phase(), DryWindSpirit.Phase.WAITING, "an abandoned attempt resets");
				helper.assertTrue(helpers(helper, scene).isEmpty(), "reset clears both helper generations");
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
			.thenExecute(() -> boss(helper, scene).setHealth(149))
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

	@GameTest(padding = 16, maxTicks = 180)
	public void ironHeartRewardsAFlankAndPersistsItsSecondPhase(GameTestHelper helper) {
		var scene = place(helper, ShrineMasters.IRON_HEART);
		var front = TestUtil.connect(helper);
		var partner = TestUtil.connect(helper);
		var level = helper.getLevel();
		equip(front.player());
		equip(partner.player());
		var centre = Vec3.atBottomCenterOf(scene.spawn());
		front.player().snapTo(centre.add(0, 0, 2));
		partner.player().snapTo(centre.add(3, 0, 0));
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertValueEqual(boss(helper, scene).phase(), DryWindSpirit.Phase.WINDUP, "Iron Heart braces"))
			.thenExecute(() -> {
				var spirit = boss(helper, scene);
				var facing = spirit.forward();
				var flank = new Vec3(-facing.z, 0, facing.x);
				front.player().snapTo(spirit.position().add(facing.scale(2)));
				partner.player().snapTo(spirit.position().add(flank.scale(2)));
				float initialHealth = spirit.getHealth();
				helper.assertFalse(spirit.hurtServer(level, level.damageSources().playerAttack(front.player()), initialHealth),
					"shield catches the frontal attack");
				helper.assertValueEqual(spirit.getHealth(), initialHealth, "shield preserves its health");
				helper.assertTrue(spirit.hurtServer(level, level.damageSources().playerAttack(partner.player()), initialHealth * 2),
					"the partner damages the exposed side");
				helper.assertValueEqual(spirit.getHealth(), spirit.getMaxHealth() * .5F, "a large flank hit opens the next phase");
				var restored = reload(helper, spirit);
				helper.assertTrue(restored.secondPhase(), "Iron Heart keeps its second phase after reload");
				helper.assertValueEqual(restored.phase(), DryWindSpirit.Phase.TRANSITION, "opening is resumed without repeating a hit");
			})
			.thenWaitUntil(() -> helper.assertTrue(boss(helper, scene).phase() == DryWindSpirit.Phase.STRIKE
				&& boss(helper, scene).phaseDuration() > 12, "second phase uses the follow-up"))
			.thenExecute(() -> {
				front.leave();
				partner.leave();
			}).thenSucceed();
	}

	@GameTest(padding = 16, maxTicks = 190)
	public void ironHeartCancelsItsEchoWhenDisplacedAfterFirstContact(GameTestHelper helper) {
		var scene = place(helper, ShrineMasters.IRON_HEART);
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		equip(player);
		player.snapTo(Vec3.atBottomCenterOf(scene.spawn()).add(0, 0, 2));
		var level = helper.getLevel();
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(boss(helper, scene).engaged(), "Iron Heart awakens"))
			.thenExecute(() -> {
				var spirit = boss(helper, scene);
				spirit.hurtServer(level, level.damageSources().playerAttack(player), spirit.getMaxHealth() * 2);
				helper.assertTrue(spirit.secondPhase(), "Iron Heart can prime its echo");
			})
			.thenWaitUntil(() -> helper.assertValueEqual(boss(helper, scene).phase(), DryWindSpirit.Phase.STRIKE, "the first shield contact resolves"))
			.thenExecute(() -> {
				var spirit = boss(helper, scene);
				var facing = spirit.forward();
				spirit.snapTo(spirit.position().add(-facing.z, 0, facing.x));
			})
			.thenExecuteAfter(2, () -> {
				try {
					helper.assertValueEqual(boss(helper, scene).phase(), DryWindSpirit.Phase.RECOVER,
						"displacement cancels the primed line before the delayed impact");
				} finally {
					connection.leave();
				}
			}).thenSucceed();
	}

	@GameTest(padding = 16, maxTicks = 220)
	public void starfallFollowsAPlayerOntoAOneBlockPerch(GameTestHelper helper) {
		var scene = place(helper, ShrineMasters.STARFALL);
		for (int x = -2; x <= 2; x++) {
			for (int z = 2; z <= 5; z++) {
				helper.getLevel().setBlockAndUpdate(scene.spawn().offset(x, 0, z), Blocks.STONE.defaultBlockState());
			}
		}
		verifyStarfallRepositions(helper, scene, new Vec3(0, 1, 4));
	}

	@GameTest(padding = 16, maxTicks = 220)
	public void starfallRepositionsWhenAFallbackImpactCannotReachItsTarget(GameTestHelper helper) {
		var scene = place(helper, ShrineMasters.STARFALL);
		for (int z = 1; z <= 2; z++) {
			helper.getLevel().setBlockAndUpdate(scene.spawn().offset(0, -1, z), Blocks.AIR.defaultBlockState());
		}
		verifyStarfallRepositions(helper, scene, new Vec3(0, 0, 4.5));
	}

	private static void verifyStarfallRepositions(GameTestHelper helper, Scene scene, Vec3 offset) {
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		equip(player);
		var centre = Vec3.atBottomCenterOf(scene.spawn());
		player.snapTo(centre.add(offset));
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertValueEqual(boss(helper, scene).phase(), DryWindSpirit.Phase.WINDUP, "Starfall finds a usable footprint"))
			.thenExecute(() -> {
				var spirit = boss(helper, scene);
				helper.assertTrue(spirit.position().distanceToSqr(centre) > .25, "Starfall repositions before committing to the mark");
			})
			.thenWaitUntil(() -> helper.assertValueEqual(boss(helper, scene).phase(), DryWindSpirit.Phase.RECOVER, "Starfall resolves the marked landing"))
			.thenExecute(() -> {
				try {
					helper.assertTrue(player.getHealth() < 20.0F, "a stationary player in the mark can take damage");
				} finally {
					connection.leave();
				}
			}).thenSucceed();
	}

	@GameTest(padding = 16, maxTicks = 150)
	public void ironHeartCancelsItsMarkedStrikeWhenReturnedToItsAnchor(GameTestHelper helper) {
		var scene = place(helper, ShrineMasters.IRON_HEART);
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		equip(player);
		var centre = Vec3.atBottomCenterOf(scene.spawn());
		player.snapTo(centre.add(0, 0, 2));
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertValueEqual(boss(helper, scene).phase(), DryWindSpirit.Phase.WINDUP, "Iron Heart marks its strike"))
			.thenExecute(() -> {
				var spirit = boss(helper, scene);
				player.snapTo(centre.add(spirit.forward().scale(2)));
				spirit.snapTo(centre.add(0, 5, 0));
			})
			.thenWaitUntil(() -> {
				var spirit = boss(helper, scene);
				helper.assertTrue(spirit.position().distanceToSqr(centre) < .02, "the anchor returns Iron Heart to the arena");
				helper.assertValueEqual(spirit.phase(), DryWindSpirit.Phase.RECOVER, "returning home cancels the marked strike");
			})
			.thenExecuteAfter(32, () -> {
				try {
					helper.assertValueEqual(player.getHealth(), 20.0F, "the marked strike does not hit from its new origin");
				} finally {
					connection.leave();
				}
			}).thenSucceed();
	}

	@GameTest(padding = 16, maxTicks = 150)
	public void starfallCancelsItsMarkedLeapWhenItsRouteIsBlocked(GameTestHelper helper) {
		var scene = place(helper, ShrineMasters.STARFALL);
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		equip(player);
		player.snapTo(Vec3.atBottomCenterOf(scene.spawn()).add(0, 0, 4));
		var level = helper.getLevel();
		var start = new Vec3[1];
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertValueEqual(boss(helper, scene).phase(), DryWindSpirit.Phase.WINDUP, "Starfall marks its route"))
			.thenExecute(() -> {
				var spirit = boss(helper, scene);
				start[0] = spirit.position();
				var obstruction = BlockPos.containing(start[0].add(spirit.forward().scale(1.25)));
				for (int height = 0; height <= 3; height++) {
					level.setBlockAndUpdate(obstruction.above(height), Blocks.STONE.defaultBlockState());
				}
			})
			.thenWaitUntil(() -> helper.assertValueEqual(boss(helper, scene).phase(), DryWindSpirit.Phase.RECOVER, "the blocked attack ends"))
			.thenExecute(() -> {
				try {
					var spirit = boss(helper, scene);
					helper.assertTrue(spirit.position().distanceToSqr(start[0]) < .09, "the spirit did not pass through the obstacle");
					helper.assertFalse(spirit.isNoGravity(), "a cancelled leap leaves ordinary gravity");
					helper.assertValueEqual(player.getHealth(), 20.0F, "no remote impact behind the obstacle");
				} finally {
					connection.leave();
				}
			}).thenSucceed();
	}

	@GameTest(padding = 16, maxTicks = 220)
	public void secondPhaseStarfallUsesALowerArcUnderACeiling(GameTestHelper helper) {
		var scene = place(helper, ShrineMasters.STARFALL);
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		equip(player);
		var centre = Vec3.atBottomCenterOf(scene.spawn());
		player.snapTo(centre.add(0, 0, 4));
		var level = helper.getLevel();
		for (int x = -2; x <= 2; x++) {
			for (int z = -1; z <= 5; z++) {
				level.setBlockAndUpdate(scene.spawn().offset(x, 3, z), Blocks.STONE.defaultBlockState());
			}
		}

		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(boss(helper, scene).engaged(), "Starfall awakens"))
			.thenExecute(() -> {
				var spirit = boss(helper, scene);
				spirit.hurtServer(level, level.damageSources().playerAttack(player), spirit.getMaxHealth() * 2);
				helper.assertTrue(spirit.secondPhase(), "Starfall switches to its second phase");
			})
			.thenWaitUntil(() -> helper.assertValueEqual(boss(helper, scene).phase(), DryWindSpirit.Phase.STRIKE, "the low arc launches"))
			.thenExecuteAfter(7, () -> {
				var spirit = boss(helper, scene);
				double rise = spirit.getY() - centre.y;
				helper.assertTrue(rise > .3 && rise < .65, "the arc clears both the floor and the ceiling");
				helper.assertTrue(level.noBlockCollision(spirit, spirit.getBoundingBox()), "the spirit remains clear of roof collision");
			})
			.thenWaitUntil(() -> helper.assertValueEqual(boss(helper, scene).phase(), DryWindSpirit.Phase.RECOVER, "the low arc lands"))
			.thenExecute(() -> {
				try {
					var spirit = boss(helper, scene);
					helper.assertTrue(Math.abs(spirit.getY() - centre.y) < .1, "the spirit lands on the original floor level");
					helper.assertFalse(spirit.isNoGravity(), "the grounded spirit uses normal gravity again");
					helper.assertTrue(player.getHealth() < 20F, "the landing still threatens the marked player");
				} finally {
					connection.leave();
				}
			}).thenSucceed();
	}

	@GameTest(padding = 16, maxTicks = 220)
	public void reloadedStarfallKeepsItsPhaseWithoutResumingAMidairStrike(GameTestHelper helper) {
		var scene = place(helper, ShrineMasters.STARFALL);
		var marked = TestUtil.connect(helper);
		var partner = TestUtil.connect(helper);
		equip(marked.player());
		equip(partner.player());
		var centre = Vec3.atBottomCenterOf(scene.spawn());
		marked.player().snapTo(centre.add(0, 0, 3));
		partner.player().snapTo(centre.add(4, 0, -1));
		var level = helper.getLevel();

		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(boss(helper, scene).engaged(), "the pair enters the arena"))
			.thenExecute(() -> {
				var spirit = boss(helper, scene);
				spirit.hurtServer(level, level.damageSources().playerAttack(marked.player()), spirit.getMaxHealth() * 2);
				helper.assertTrue(spirit.secondPhase(), "the pair advances the encounter");
			})
			.thenWaitUntil(() -> helper.assertValueEqual(boss(helper, scene).phase(), DryWindSpirit.Phase.STRIKE, "the second phase leap starts"))
			.thenExecuteAfter(6, () -> {
				var spirit = boss(helper, scene);
				helper.assertTrue(spirit.isNoGravity() && spirit.getY() > centre.y + .5, "Starfall is in flight when saved");
				var restored = reload(helper, spirit);
				helper.assertTrue(restored.secondPhase(), "the second phase survives reload");
				helper.assertValueEqual(restored.getHealth(), restored.getMaxHealth() * .5F, "reload preserves health");
				helper.assertValueEqual(restored.phase(), DryWindSpirit.Phase.RECOVER, "the old strike is cancelled");
				helper.assertFalse(restored.isNoGravity(), "reload restores ordinary gravity in midair");
			})
			.thenExecuteAfter(17, () -> {
				try {
					var restored = boss(helper, scene);
					helper.assertTrue(Math.abs(restored.getY() - centre.y) < .1, "the restored spirit descends to the floor");
					helper.assertValueEqual(marked.player().getHealth(), 20.0F, "the old mark does not attack its player");
					helper.assertValueEqual(partner.player().getHealth(), 20.0F, "the old trail does not hit the partner");
				} finally {
					marked.leave();
					partner.leave();
				}
			}).thenSucceed();
	}

	@GameTest(padding = 16, maxTicks = 220)
	public void starfallLeavesADelayedImpactAtTheStartOfItsSecondPhaseLeap(GameTestHelper helper) {
		var scene = place(helper, ShrineMasters.STARFALL);
		var marked = TestUtil.connect(helper);
		var partner = TestUtil.connect(helper);
		equip(marked.player());
		equip(partner.player());
		var centre = Vec3.atBottomCenterOf(scene.spawn());
		marked.player().snapTo(centre.add(0, 0, 4.5));
		partner.player().snapTo(centre.add(5, 0, 0));
		var level = helper.getLevel();
		var launch = new Vec3[1];

		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(boss(helper, scene).engaged(), "the pair enters the arena"))
			.thenExecute(() -> {
				var spirit = boss(helper, scene);
				spirit.hurtServer(level, level.damageSources().playerAttack(marked.player()), spirit.getMaxHealth() * 2);
				helper.assertTrue(spirit.secondPhase(), "Starfall can leave a delayed footprint");
			})
			.thenWaitUntil(() -> helper.assertValueEqual(boss(helper, scene).phase(), DryWindSpirit.Phase.STRIKE, "Mark releases a second phase leap"))
			.thenExecute(() -> launch[0] = boss(helper, scene).position())
			.thenExecuteAfter(TowerSpiritAttacks.landingTick(true) + 2, () -> {
				helper.assertTrue(launch[0].distanceToSqr(boss(helper, scene).position()) >= 9, "Starfall preserves room for its long arc");
				helper.assertTrue(marked.player().getHealth() < 20.0F, "the landed spirit threatens the first footprint");
				helper.assertValueEqual(partner.player().getHealth(), 20.0F, "the partner is outside the landing mark");
				partner.player().snapTo(launch[0]);
				partner.player().setDeltaMovement(Vec3.ZERO);
			})
			.thenWaitUntil(() -> helper.assertValueEqual(boss(helper, scene).phase(), DryWindSpirit.Phase.RECOVER, "the trail and arc have both resolved"))
			.thenExecute(() -> {
				try {
					helper.assertTrue(partner.player().getHealth() < 20.0F, "the old footprint resolves as a separate delayed attack");
					helper.assertTrue(partner.player().position().distanceToSqr(launch[0]) < .02, "the trail causes no lateral shove");
				} finally {
					marked.leave();
					partner.leave();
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


	@GameTest(padding = 16, maxTicks = 80)
	public void caveSerpentTravelsAlongThePassageAndStopsAtStone(GameTestHelper helper) {
		var scene = placeCave(helper, ShrineMasters.GREAT_SERPENT);
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		equip(player);
		var home = Vec3.atBottomCenterOf(scene.spawn());
		player.snapTo(home.add(0, 0, 2));
		var level = helper.getLevel();
		for (int z = 1; z <= 7; z++) {
			for (int x = -2; x <= 2; x++) {
				var floor = scene.spawn().offset(x, -1, z);
				level.setBlockAndUpdate(floor, Blocks.STONE.defaultBlockState());
				level.setBlockAndUpdate(floor.above(3), Blocks.STONE.defaultBlockState());
			}
		}
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(boss(helper, scene).engaged(), "the solo cave trial starts"))
			.thenExecute(() -> {
				try {
					var spirit = boss(helper, scene);
					var players = List.of(player);
					startCaveWindup(helper, spirit, players);
					var origin = spirit.attackOrigin();
					long impact = spirit.phaseStarted() + spirit.phaseDuration();
					player.snapTo(origin.add(2, 0, 2));
					spirit.fight(level, player, players, impact);
					helper.assertValueEqual(player.getHealth(), 20.0F, "a side step clears the first link");

					player.snapTo(origin.add(0, 0, 4));
					spirit.fight(level, player, players, impact + 7);
					helper.assertTrue(player.getHealth() < 20.0F, "the second link reaches the open passage");

					player.setInvulnerableTime(0);
					player.damageCooldownTime = 0;
					player.setHealth(20);
					player.snapTo(origin.add(0, 0, 6));
					var wall = scene.spawn().offset(0, 0, 5);
					level.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
					spirit.fight(level, player, players, impact + 14);
					helper.assertValueEqual(player.getHealth(), 20.0F, "the third link stops at a stone lip");

					player.snapTo(home.add(0, 0, 2));
					startCaveWindup(helper, spirit, players);
					impact = spirit.phaseStarted() + spirit.phaseDuration();
					player.snapTo(origin.add(2, 0, 2));
					spirit.fight(level, player, players, impact);
					level.setBlockAndUpdate(wall, Blocks.AIR.defaultBlockState());
					player.snapTo(origin.add(0, 0, 6));
					spirit.fight(level, player, players, impact + 14);
					helper.assertValueEqual(player.getHealth(), 20.0F, "removing cover does not add an unannounced link");

					spirit.setHealth(spirit.getMaxHealth() * .5F);
					spirit.fight(level, player, players, level.getGameTime());
					helper.assertValueEqual(spirit.phase(), DryWindSpirit.Phase.TRANSITION, "the vein lights at half health");
					level.setBlockAndUpdate(wall, Blocks.AIR.defaultBlockState());
					player.snapTo(home.add(0, 0, 2));
					startCaveWindup(helper, spirit, players);
					impact = spirit.phaseStarted() + spirit.phaseDuration();
					player.snapTo(origin.add(2, 0, 2));
					spirit.fight(level, player, players, impact);
					player.snapTo(origin.add(0, 0, 6));
					helper.assertValueEqual(spirit.phaseDuration(), 45, "the awakened strike reserves time to return");
					helper.assertTrue(level.isPositionEntityTicking(player.blockPosition()), "the far link is in a ticking chunk");
					helper.assertTrue(spirit.attackOrigin().add(spirit.forward().scale(6)).distanceTo(player.position()) < .1,
						"the return fixture stands in the far link");
					spirit.fight(level, player, players, impact + 15);
					helper.assertValueEqual(spirit.phase(), DryWindSpirit.Phase.STRIKE, "a far player does not trigger the side swing");
					spirit.fight(level, player, players, impact + 25);
					helper.assertTrue(player.getHealth() < 20.0F, "the awakened chain returns from its far end");

					player.setInvulnerableTime(0);
					player.damageCooldownTime = 0;
					player.setHealth(20);
					player.snapTo(home.add(0, 0, 1));
					startCaveWindup(helper, spirit, players);
					impact = spirit.phaseStarted() + spirit.phaseDuration();
					player.snapTo(home.add(0, 0, .4));
					spirit.fight(level, player, players, impact);
					helper.assertTrue(player.getHealth() < 20.0F, "a close target brings the first link into sword range");

					var pair = TestUtil.connect(helper);
					try {
						var partner = pair.player();
						equip(partner);
						player.setHealth(20);
						player.snapTo(home.add(0, 0, 2));
						partner.snapTo(home.add(2, 0, 2));
						var pairPlayers = List.of(player, partner);
						assertCaveParticipants(helper, spirit, pairPlayers);
						startCaveWindup(helper, spirit, pairPlayers);
						impact = spirit.phaseStarted() + spirit.phaseDuration();
						player.snapTo(home.add(2, 0, 2));
						partner.snapTo(home.add(0, 0, 2));
						spirit.fight(level, partner, pairPlayers, impact);
						helper.assertValueEqual(player.getHealth(), 20.0F, "the lead player can step out of the committed line");
						helper.assertTrue(partner.getHealth() < 20.0F, "the partner entering the same line is hit");
						assertCavePairReward(helper, scene, spirit, player, partner, ShrineMasters.GREAT_SERPENT);
					} finally {
						pair.leave();
					}
				} finally {
					connection.leave();
				}
			}).thenSucceed();
	}

	@GameTest(padding = 16, maxTicks = 80)
	public void caveSerpentAnnouncesASideSwingAndTheChipsStopAtCover(GameTestHelper helper) {
		var scene = placeCave(helper, ShrineMasters.GREAT_SERPENT);
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		equip(player);
		var home = Vec3.atBottomCenterOf(scene.spawn());
		player.snapTo(home.add(0, 0, 3));
		var level = helper.getLevel();
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(boss(helper, scene).engaged(), "the prospector awakens"))
			.thenExecute(() -> {
				try {
					var spirit = boss(helper, scene);
					var players = List.of(player);
					spirit.secondPhase(true);
					for (boolean covered : new boolean[]{true, false}) {
						player.snapTo(home.add(0, 0, 3));
						startCaveWindup(helper, spirit, players);
						float originalYaw = spirit.strikeYaw();
						long impact = spirit.phaseStarted() + spirit.phaseDuration();
						player.snapTo(home.add(2.45, 0, 0));
						for (int beat : new int[]{0, 7, 14}) {
							spirit.fight(level, player, players, impact + beat);
							helper.assertValueEqual(spirit.strikeYaw(), originalYaw, "the wave stays on its original line");
						}
						helper.assertValueEqual(player.getHealth(), 20F, "sidestepping clears the forward chain");
						spirit.fight(level, player, players, impact + 15);
						helper.assertValueEqual(spirit.phase(), DryWindSpirit.Phase.WINDUP, "position can cause a new windup");
						helper.assertValueEqual(spirit.phaseDuration(), CaveMasterAttacks.SIDE_WINDUP_TICKS, "the side swing has its own warning");
						helper.assertTrue(spirit.strikeYaw() != originalYaw, "the separate windup aims at the flank");
						helper.assertValueEqual(player.getHealth(), 20F, "turning does no damage");
						var cover = scene.spawn().east();
						if (covered) level.setBlockAndUpdate(cover, Blocks.STONE.defaultBlockState());
						spirit.fight(level, player, players, spirit.phaseStarted() + spirit.phaseDuration());
						helper.assertValueEqual(player.getHealth() < 20F, !covered, "only an exposed player is hit by the stone fan");
						level.setBlockAndUpdate(cover, Blocks.AIR.defaultBlockState());
					}
				} finally {
					connection.leave();
				}
			}).thenSucceed();
	}

	@GameTest(padding = 16, maxTicks = 80)
	public void caveRumbleRidgeBranchesAroundAGapAndAbortsAtCover(GameTestHelper helper) {
		var scene = placeCave(helper, ShrineMasters.EARTH_RUMBLE);
		var near = TestUtil.connect(helper);
		var far = TestUtil.connect(helper);
		var player = near.player();
		var partner = far.player();
		equip(player);
		equip(partner);
		var home = Vec3.atBottomCenterOf(scene.spawn());
		player.snapTo(home.add(0, 0, 3));
		partner.snapTo(home.add(0, 0, 6));
		var level = helper.getLevel();
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(boss(helper, scene).engaged(), "the digger awakens"))
			.thenExecute(() -> {
				try {
					var spirit = boss(helper, scene);
					var players = List.of(player, partner);
					spirit.secondPhase(true);
					for (boolean blocked : new boolean[]{true, false}) {
						player.snapTo(home.add(0, 0, 3));
						partner.snapTo(home.add(0, 0, 6));
						startCaveWindup(helper, spirit, players);
						long ring = spirit.phaseStarted() + spirit.phaseDuration();
						player.snapTo(home.add(5, 0, 4));
						spirit.fight(level, player, players, ring);
						spirit.fight(level, player, players, ring + spirit.phaseDuration());

						player.snapTo(home.add(0, 0, 3));
						startCaveWindup(helper, spirit, players);
						helper.assertValueEqual(spirit.phaseDuration(), CaveMasterAttacks.RIDGE_WINDUP_TICKS,
							"the ridge alternates with the ring");
						var origin = spirit.attackOrigin();
						var trunk = origin.add(spirit.forward().scale(.95 * 3));
						var left = Vec3.directionFromRotation(0, spirit.strikeYaw() + 43);
						var right = Vec3.directionFromRotation(0, spirit.strikeYaw() - 43);
						player.snapTo(trunk.add(left.scale(1.9)));
						partner.snapTo(trunk.add(left.add(right).scale(.95)));
						var cover = BlockPos.containing(origin.add(spirit.forward().scale(1.9)));
						long impact = spirit.phaseStarted() + spirit.phaseDuration();
						spirit.fight(level, player, players, impact);
						helper.assertValueEqual(player.getHealth(), 20F, "the far end does not hit all at once");
						if (blocked) level.setBlockAndUpdate(cover, Blocks.STONE.defaultBlockState());
						spirit.fight(level, player, players, impact + 4);
						level.setBlockAndUpdate(cover, Blocks.AIR.defaultBlockState());
						for (int beat : new int[]{8, 12, 16}) spirit.fight(level, player, players, impact + beat);
						helper.assertValueEqual(player.getHealth() < 20F, !blocked, "the branch reaches its end only with a clear path");
						helper.assertValueEqual(partner.getHealth(), 20F, "the gap between branches stays open");
						spirit.fight(level, player, players, impact + spirit.phaseDuration());
					}
				} finally {
					near.leave();
					far.leave();
				}
			}).thenSucceed();
	}

	@GameTest(padding = 16, maxTicks = 80)
	public void caveRumbleAllowsTwoPlayersToReadTheInversionAndShareOneReward(GameTestHelper helper) {
		var scene = placeCave(helper, ShrineMasters.EARTH_RUMBLE);
		var first = TestUtil.connect(helper);
		var second = TestUtil.connect(helper);
		var inner = first.player();
		var outer = second.player();
		equip(inner);
		equip(outer);
		var home = Vec3.atBottomCenterOf(scene.spawn());
		inner.snapTo(home.add(0, 0, 1));
		outer.snapTo(home.add(0, 0, 3));
		var level = helper.getLevel();
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(boss(helper, scene).engaged(), "the pair starts the cave trial"))
			.thenExecute(() -> {
				try {
					var spirit = boss(helper, scene);
					var players = List.of(outer, inner);
					assertCaveParticipants(helper, spirit, players);
					helper.assertValueEqual(interact(inner, scene.reward()), InteractionResult.PASS, "without a key the vault stays shut");
					startCaveWindup(helper, spirit, players);
					long impact = spirit.phaseStarted() + spirit.phaseDuration();
					spirit.fight(level, inner, players, impact);
					helper.assertValueEqual(inner.getHealth(), 20.0F, "the first ring leaves a refuge at the centre");
					helper.assertTrue(outer.getHealth() < 20.0F, "the first ring catches the player on the same tier");

					outer.setInvulnerableTime(0);
					outer.damageCooldownTime = 0;
					outer.setHealth(20);
					var ledge = scene.spawn().offset(0, 0, 3);
					level.setBlockAndUpdate(ledge, Blocks.STONE.defaultBlockState());
					outer.snapTo(Vec3.atBottomCenterOf(ledge.above()));
					spirit.setHealth(spirit.getMaxHealth() * .5F);
					spirit.fight(level, inner, players, level.getGameTime());
					helper.assertValueEqual(spirit.phase(), DryWindSpirit.Phase.TRANSITION, "the ring awakens at half health");
					startCaveWindup(helper, spirit, players);
					impact = spirit.phaseStarted() + spirit.phaseDuration();
					spirit.fight(level, inner, players, impact);
					helper.assertValueEqual(outer.getHealth(), 20.0F, "a one-block ledge clears the outer pulse");
					helper.assertValueEqual(inner.getHealth(), 20.0F, "the centre remains safe for the first pulse");
					spirit.fight(level, inner, players, impact + 19);
					helper.assertTrue(inner.getHealth() < 20.0F, "the warned inversion closes the central refuge");
					helper.assertValueEqual(outer.getHealth(), 20.0F, "the inversion spares the player on the ledge");

					inner.setInvulnerableTime(0);
					inner.damageCooldownTime = 0;
					inner.setHealth(20);
					level.setBlockAndUpdate(ledge, Blocks.AIR.defaultBlockState());
					outer.snapTo(home.add(0, 0, 3));
					startCaveWindup(helper, spirit, List.of(inner, outer));
					impact = spirit.phaseStarted() + spirit.phaseDuration();
					spirit.fight(level, inner, players, impact);
					helper.assertTrue(inner.getHealth() < 20.0F, "a target that stays close draws the announced core pulse");
					helper.assertValueEqual(outer.getHealth(), 20.0F, "the core cast leaves an exit through the outer lane");

					var cover = scene.spawn().offset(0, 0, 2);
					level.setBlockAndUpdate(cover, Blocks.STONE.defaultBlockState());
					inner.snapTo(home.add(3, 0, 0));
					startCaveWindup(helper, spirit, List.of(inner, outer));
					impact = spirit.phaseStarted() + spirit.phaseDuration();
					level.setBlockAndUpdate(cover, Blocks.AIR.defaultBlockState());
					spirit.fight(level, inner, players, impact);
					helper.assertValueEqual(outer.getHealth(), 20.0F, "the ring does not invade its initial stone shadow");

					outer.setGameMode(GameType.SPECTATOR);
					assertCaveParticipants(helper, spirit, List.of(inner));
					inner.setInvulnerableTime(0);
					inner.damageCooldownTime = 0;
					inner.setHealth(20);
					inner.snapTo(home.add(0, 0, 3));
					startCaveWindup(helper, spirit, List.of(inner));
					impact = spirit.phaseStarted() + spirit.phaseDuration();
					inner.snapTo(home.add(0, 0, 1));
					spirit.fight(level, inner, List.of(inner), impact);
					helper.assertValueEqual(inner.getHealth(), 20.0F, "the solo player can step inside the committed ring");
					inner.snapTo(home.add(0, 0, 3));
					spirit.fight(level, inner, List.of(inner), impact + 19);
					helper.assertValueEqual(inner.getHealth(), 20.0F, "the solo player can leave before the next pulse");

					for (int z = 1; z <= 5; z++) {
						level.setBlockAndUpdate(scene.spawn().offset(-1, 0, z), Blocks.STONE.defaultBlockState());
						level.setBlockAndUpdate(scene.spawn().offset(1, 0, z), Blocks.STONE.defaultBlockState());
					}
					spirit.snapTo(home.add(-.45, 0, 0));
					first.sent();
					startCaveWindup(helper, spirit, List.of(inner));
					var warning = TestUtil.Connected.only(first.sent(), ClientboundLevelParticlesPacket.class);
					helper.assertTrue(warning.stream().anyMatch(packet -> Math.abs(packet.x() - home.x) < .1
						&& Math.abs(packet.z() - home.z - 3) < .1), "the ring warns in the offset lane between its two radii");

					outer.setGameMode(GameType.SURVIVAL);
					assertCavePairReward(helper, scene, spirit, inner, outer, ShrineMasters.EARTH_RUMBLE);
				} finally {
					first.leave();
					second.leave();
				}
			}).thenSucceed();
	}

	@GameTest(padding = 16, maxTicks = 80)
	public void caveNightHagRevealsBeforeTheFixedMarkAndReloadCancelsIt(GameTestHelper helper) {
		var scene = placeCave(helper, ShrineMasters.NIGHT_HAG);
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		equip(player);
		var home = Vec3.atBottomCenterOf(scene.spawn());
		player.snapTo(home.add(0, 0, 2));
		var level = helper.getLevel();
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(boss(helper, scene).engaged(), "Night Hag starts by proximity"))
			.thenExecute(() -> {
				try {
					var spirit = boss(helper, scene);
					var players = List.of(player);
					var landing = home.add(0, 0, 2);
					player.snapTo(landing.add(0, 1.24, 0));
					startCaveWindup(helper, spirit, players);
					helper.assertTrue(spirit.markedGround().distanceTo(landing) < .001, "the jumping target is marked on the floor beneath them");
					long start = spirit.phaseStarted();
					long impact = start + spirit.phaseDuration();
					helper.assertFalse(spirit.isInvisible(), "the initial mark has a visible caster");
					spirit.fight(level, player, players, start + 6);
					helper.assertTrue(spirit.isInvisible(), "the lantern disappears after the mark appears");
					player.snapTo(spirit.markedGround().add(3, 0, 0));
					spirit.fight(level, player, players, impact - 8);
					helper.assertFalse(spirit.isInvisible(), "Night Hag is visible again eight ticks before the hit");
					spirit.fight(level, player, players, impact);
					helper.assertValueEqual(player.getHealth(), 20.0F, "moving away escapes the fixed mark");

					var absentFloor = BlockPos.containing(landing).below();
					level.setBlockAndUpdate(absentFloor, Blocks.AIR.defaultBlockState());
					player.snapTo(landing.add(0, 1.24, 0));
					long now = level.getGameTime();
					spirit.phase(DryWindSpirit.Phase.PURSUE, now - 1, 1);
					spirit.fight(level, player, players, now);
					helper.assertValueEqual(spirit.phase(), DryWindSpirit.Phase.PURSUE, "a mark without a floor delays windup");
					helper.assertFalse(spirit.isInvisible(), "a mark without a floor cannot hide Night Hag");
					level.setBlockAndUpdate(absentFloor, Blocks.STONE.defaultBlockState());

					spirit.setHealth(spirit.getMaxHealth() * .5F);
					spirit.fight(level, player, players, level.getGameTime());
					spirit = reload(helper, spirit);
					helper.assertTrue(spirit.secondPhase(), "the awakened state survives reloading");
					helper.assertValueEqual(spirit.phase(), DryWindSpirit.Phase.TRANSITION, "the short transition resumes on load");

					player.snapTo(home.add(0, 0, 2));
					startCaveWindup(helper, spirit, players);
					spirit.fight(level, player, players, spirit.phaseStarted() + 6);
					helper.assertTrue(spirit.isInvisible(), "the awakened mark also hides Night Hag");
					spirit = reload(helper, spirit);
					helper.assertFalse(spirit.isInvisible(), "loading cancels disappearance");
					helper.assertValueEqual(spirit.phase(), DryWindSpirit.Phase.RECOVER, "loading cannot replay an active mark");
					helper.assertTrue(spirit.secondPhase(), "discarding the mark preserves phase two");
					helper.assertValueEqual(boss(helper, scene), spirit, "the site resolves to the same restored spirit");

					startCaveWindup(helper, spirit, players);
					impact = spirit.phaseStarted() + spirit.phaseDuration();
					player.snapTo(spirit.markedGround().add(3, 0, 0));
					spirit.fight(level, player, players, impact);
					helper.assertValueEqual(player.getHealth(), 20.0F, "the inner mark does not chase a moving player");
					spirit.fight(level, player, players, impact + 17);
					helper.assertTrue(player.getHealth() < 20.0F, "the awakened mark echoes into the warned outer ring");

					player.setInvulnerableTime(0);
					player.damageCooldownTime = 0;
					player.setHealth(20);
					player.snapTo(home.add(0, 0, 2));
					startCaveWindup(helper, spirit, players);
					impact = spirit.phaseStarted() + spirit.phaseDuration();
					player.snapTo(spirit.markedGround().add(3, 0, 0));
					spirit.fight(level, player, players, impact);
					var echoCover = BlockPos.containing(spirit.markedGround()).east(2);
					level.setBlockAndUpdate(echoCover, Blocks.STONE.defaultBlockState());
					for (int warning = 1; warning < 17; warning += 4) {
						spirit.fight(level, player, players, impact + warning);
					}
					level.setBlockAndUpdate(echoCover, Blocks.AIR.defaultBlockState());
					spirit.fight(level, player, players, impact + 17);
					helper.assertValueEqual(player.getHealth(), 20.0F, "an echo cannot cross a wall that hid its warning");

					var pair = TestUtil.connect(helper);
					try {
						var partner = pair.player();
						equip(partner);
						player.setInvulnerableTime(0);
						player.damageCooldownTime = 0;
						player.setHealth(20);
						player.snapTo(home.add(0, 0, 2));
						partner.snapTo(home.add(3, 0, 2));
						var pairPlayers = List.of(player, partner);
						assertCaveParticipants(helper, spirit, pairPlayers);
						startCaveWindup(helper, spirit, pairPlayers);
						impact = spirit.phaseStarted() + spirit.phaseDuration();
						var mark = spirit.markedGround();
						player.snapTo(mark.add(3, 0, 0));
						partner.snapTo(mark);
						spirit.fight(level, player, pairPlayers, impact);
						helper.assertValueEqual(player.getHealth(), 20.0F, "the marked player moves away before the strike");
						float partnerHealth = partner.getHealth();
						helper.assertTrue(partnerHealth < 20.0F, "the partner can enter and be hit by the fixed mark");
						spirit.fight(level, player, pairPlayers, impact + 17);
						helper.assertTrue(player.getHealth() < 20.0F, "the first player is exposed in the separately warned echo");
						helper.assertValueEqual(partner.getHealth(), partnerHealth, "the echo spares the partner inside the mark");
						assertCavePairReward(helper, scene, spirit, player, partner, ShrineMasters.NIGHT_HAG);
					} finally {
						pair.leave();
					}
				} finally {
					connection.leave();
				}
			}).thenSucceed();
	}

	private static Scene placeCave(GameTestHelper helper, ShrineMasters master) {
		var level = helper.getLevel();
		var fixture = helper.absolutePos(SPAWN);
		var chunk = ChunkPos.containing(fixture);
		var home = new BlockPos(chunk.getMinBlockX() + 7, fixture.getY(), chunk.getMinBlockZ() + 5);
		// Keep the full passage in the boss's ticking chunk regardless of the GameTest origin.
		for (int x = -6; x <= 6; x++) {
			for (int z = -2; z <= 7; z++) {
				var floor = home.offset(x, -1, z);
				level.setBlockAndUpdate(floor, Blocks.STONE.defaultBlockState());
				for (int height = 1; height <= 3; height++) level.setBlockAndUpdate(floor.above(height), Blocks.AIR.defaultBlockState());
			}
		}
		var reward = home.north(2);
		level.setBlockAndUpdate(reward, Blocks.CHEST.defaultBlockState());
		ShrineTrials.placeDemoSite(level, home, home, reward, master.id());
		return new Scene(reward, new ShrineTrialData.Site(level, home), home);
	}

	private static void assertCaveParticipants(GameTestHelper helper, DryWindSpirit spirit, List<ServerPlayer> players) {
		var link = spirit.getAttachedOrThrow(ShrineTrials.BOSS);
		var name = Component.translatable(Masters.byId(link.master()).orElseThrow().nameKey());
		helper.assertValueEqual(spirit.getName(), name, "vanilla entity messages use the same name as the trial");
		helper.assertValueEqual(Set.copyOf(ShrineTrials.participants(helper.getLevel(), link)), Set.copyOf(players),
			"the active trial applies to the expected players");
	}

	private static void assertCavePairReward(GameTestHelper helper, Scene scene, DryWindSpirit spirit, ServerPlayer first,
			ServerPlayer second, ShrineMasters master) {
		var level = helper.getLevel();
		spirit.setInvulnerableTime(0);
		spirit.damageCooldownTime = 0;
		spirit.hurtServer(level, level.damageSources().playerAttack(second), 1000);
		helper.assertFalse(spirit.isAlive(), "the pair can defeat the awakened spirit");
		helper.assertValueEqual(first.getInventory().countItem(MasterKey.ITEM), 0, "the partner gets no duplicate key");
		redeemEarnedKey(helper, second, scene.reward(), master.id());
		ShrineRewardChecks.assertSpent(first, scene.reward(), master.id());
		helper.assertTrue(saved(helper).attempt(scene.site()).isEmpty(), "a saved victory has no active boss UUID");
	}

	private static void startCaveWindup(GameTestHelper helper, DryWindSpirit spirit, List<ServerPlayer> players) {
		var level = helper.getLevel();
		long now = level.getGameTime();
		spirit.phase(DryWindSpirit.Phase.PURSUE, now - 1, 1);
		spirit.fight(level, players.getFirst(), players, now);
		helper.assertValueEqual(spirit.phase(), DryWindSpirit.Phase.WINDUP, "the spirit commits to a windup");
	}

	@GameTest
	public void unopenedVaultSurvivesARealExplosion(GameTestHelper helper) {
		var scene = place(helper);
		var decoy = REWARD.offset(0, 0, 1);
		helper.setBlock(decoy, Blocks.OAK_PLANKS);
		var blast = Vec3.atCenterOf(helper.absolutePos(decoy).above()).add(0, -.35, 0);
		helper.getLevel().explode(null, blast.x, blast.y, blast.z, 3.0F, Level.ExplosionInteraction.TNT);
		helper.assertBlockPresent(ShrineVault.BLOCK, REWARD);
		helper.assertBlockNotPresent(Blocks.OAK_PLANKS, decoy);
		helper.assertTrue(ShrineTrials.protectReward(helper.getLevel().getBlockEntity(scene.reward())),
			"the sealed vault survives the explosion");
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
			scenes[index] = new Scene(reward, new ShrineTrialData.Site(level, spawn), spawn);
		}
		helper.startSequence().thenWaitUntil(() -> {
			for (int index = 0; index < profiles.length; index++) {
				var attempt = ShrineTrialData.get(level).attempt(scenes[index].site());
				helper.assertTrue(attempt.isPresent() && level.getEntity(attempt.orElseThrow().boss()) instanceof DryWindSpirit,
					"site has a loaded spirit for " + profiles[index].id());
			}
		}).thenExecute(() -> {
			for (int index = 0; index < profiles.length; index++) {
				if (profiles[index] == ShrineMasters.DRY_WIND || TowerSpiritAttacks.applies(profiles[index])) {
					swordDamage(connection.player(), boss(helper, scenes[index]));
				}
			}
		}).thenIdle(DryWindSpirit.TRANSITION_TICKS + 1).thenExecute(() -> {
			try {
				for (int index = 0; index < profiles.length; index++) {
					var profile = profiles[index];
					var scene = scenes[index];
					var boss = boss(helper, scene);
					helper.assertValueEqual(boss.masterId(), profile.id(), "fixed master ID");
					helper.assertValueEqual(boss.getMaxHealth(), 300F, "every spirit starts with a 300 HP maximum");
					hitUntilDead(helper, connection.player(), boss);
					helper.assertValueEqual(((ShrineVault.Vault) level.getBlockEntity(scene.reward())).master(), profile.id(),
						"assigned vault master agrees with the boss");
					redeemEarnedKey(helper, connection.player(), scene.reward(), profile.id());
					ShrineRewardChecks.assertSpent(connection.player(), scene.reward(), profile.id());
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
		data.started(active.site(), active.reward(), legacy.getUUID(), level.getGameTime());
		var original = legacy.getUUID();
		var savedLegacy = saveEntity(helper, legacy);
		legacy.setRemoved(Entity.RemovalReason.UNLOADED_TO_CHUNK);
		var loadedLegacy = EntityType.loadEntityRecursive(legacy.getType(), savedLegacy, level, EntitySpawnReason.LOAD, entity -> entity);
		helper.assertTrue(loadedLegacy != null && level.addFreshEntity(loadedLegacy), "active vanilla spirit loads its old attachment");
		var completed = UUID.randomUUID();
		data.started(finished.site(), finished.reward(), completed, level.getGameTime());
		data.resolves(finished.site(), completed, ShrineMasters.LODESTAR.id(), false);

		var connection = TestUtil.connect(helper);
		equip(connection.player());
		interact(connection.player(), finished.reward());
		var previouslyIssued = ((ChestBlockEntity) level.getBlockEntity(finished.reward())).removeItem(0, 1);
		helper.assertValueEqual(previouslyIssued.get(MasterImprint.MASTER), ShrineMasters.LODESTAR.id(),
			"a legacy reward can already have been delivered");
		helper.runAfterDelay(15, () -> {
			try {
				var migrated = boss(helper, active);
				helper.assertValueEqual(migrated.getUUID(), original, "migration preserves the live boss UUID");
				helper.assertValueEqual(migrated.masterId(), ShrineMasters.NIGHT_HAG.id(), "legacy entity master outranks the new location pool");
				helper.assertValueEqual(migrated.getHealth(), 225F, "migration preserves progress");
				helper.assertTrue(data.attempt(finished.site()).isEmpty(), "a finished old site does not reawaken");
				interact(connection.player(), finished.reward());
				helper.assertValueEqual(saved(helper).imprint(finished.site()).orElseThrow(), ShrineMasters.LODESTAR.id(),
					"the already issued legacy reward survives migration");
				ShrineRewardChecks.assertSpent(connection.player(), finished.reward(), ShrineMasters.LODESTAR.id());
				helper.succeed();
			} finally {
				connection.leave();
			}
		});
	}

	@GameTest(padding = 16, maxTicks = 80)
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
				helper.assertTrue(spirit.engaged(), "approach starts the encounter without pressing the old stone");
				finishDefeat(helper, player, spirit, () -> {
					connection.leave();
					helper.succeed();
				});
			});
		});
	}

	@GameTest(padding = 16, maxTicks = 245)
	public void windfallSweepsFrontThenRearAndRemembersItsAwakening(GameTestHelper helper) {
		var scene = place(helper, ShrineMasters.WINDFALL);
		var center = Vec3.atBottomCenterOf(scene.spawn());
		var first = TestUtil.connect(helper);
		var second = TestUtil.connect(helper);
		var front = first.player();
		var rear = second.player();
		equip(front);
		equip(rear);
		front.snapTo(center.add(2, 0, 0));
		rear.snapTo(center.add(0, 0, 2));
		var level = helper.getLevel();
		float frontHealth = front.getHealth();
		float rearHealth = rear.getHealth();
		helper.startSequence()
			.thenWaitUntil(() -> {
				var spirit = boss(helper, scene);
				helper.assertValueEqual(spirit.phase(), DryWindSpirit.Phase.WINDUP, "Windfall raises the axe");
			}).thenExecute(() -> {
				var spirit = boss(helper, scene);
				var aim = spirit.forward();
				front.snapTo(spirit.position().add(aim.scale(2)));
				rear.snapTo(spirit.position().add(aim.z * 2, 0, -aim.x * 2));
				helper.assertValueEqual(spirit.phaseDuration(), 32, "phase one gives the full overhead warning");
			}).thenWaitUntil(() -> {
				helper.assertValueEqual(boss(helper, scene).phase(), DryWindSpirit.Phase.STRIKE, "the first swing lands");
			}).thenExecute(() -> {
				var spirit = boss(helper, scene);
				helper.assertTrue(front.getHealth() < frontHealth, "the forward sector is damaged");
				helper.assertValueEqual(rear.getHealth(), rearHealth, "the side is outside the forward swing");
				rear.snapTo(spirit.position().subtract(spirit.forward().scale(2)));
			}).thenExecuteAfter(12, () -> {
				helper.assertValueEqual(rear.getHealth(), rearHealth, "the backswing telegraph leaves time to move");
			}).thenWaitUntil(() -> {
				helper.assertTrue(rear.getHealth() < rearHealth, "the backswing hits behind the spirit");
			}).thenWaitUntil(() -> {
				helper.assertValueEqual(boss(helper, scene).phase(), DryWindSpirit.Phase.RECOVER, "the axe needs time to recover");
			}).thenExecute(() -> {
				var spirit = boss(helper, scene);
				spirit.setHealth(spirit.getMaxHealth() * .5F);
			}).thenWaitUntil(() -> {
				helper.assertValueEqual(boss(helper, scene).phase(), DryWindSpirit.Phase.TRANSITION, "berserk awakening has a distinct pause");
			}).thenWaitUntil(() -> {
				helper.assertValueEqual(boss(helper, scene).phase(), DryWindSpirit.Phase.WINDUP, "Windfall attacks again when awakened");
			}).thenExecute(() -> {
				var spirit = boss(helper, scene);
				helper.assertTrue(spirit.secondPhase(), "the second phase is active");
				helper.assertValueEqual(spirit.phaseDuration(), 25, "berserk shortens the warning");
				var restored = reload(helper, spirit);
				helper.assertTrue(restored.secondPhase(), "berserk survives saving the spirit");
				helper.assertValueEqual(restored.phase(), DryWindSpirit.Phase.RECOVER, "reloading cancels the telegraphed swing");
				second.leave();
				front.snapTo(restored.position().add(2, 0, 0));
				hitUntilDead(helper, front, restored);
				redeemEarnedKey(helper, front, scene.reward(), ShrineMasters.WINDFALL.id());
				ShrineRewardChecks.assertSpent(front, scene.reward(), ShrineMasters.WINDFALL.id());
			}).thenExecuteAfter(10, () -> {
				try {
					var position = Vec3.atBottomCenterOf(scene.spawn());
					var zone = new AABB(position, position).inflate(10, 4, 10);
					helper.assertTrue(level.getEntitiesOfClass(DryWindSpirit.class, zone, DryWindSpirit::isAlive).isEmpty(),
						"Windfall remains defeated when the surviving player stays nearby");
				} finally {
					first.leave();
				}
			}).thenSucceed();
	}

	@GameTest(padding = 16, maxTicks = 140)
	public void windfallCancelsTheBackswingWhenReturnedHome(GameTestHelper helper) {
		assertForcedReturnCancelsAttack(helper, ShrineMasters.WINDFALL, DryWindSpirit.Phase.STRIKE, 16);
	}

	@GameTest(padding = 16, maxTicks = 140)
	public void stormPetrelCancelsTheDashWhenReturnedHome(GameTestHelper helper) {
		assertForcedReturnCancelsAttack(helper, ShrineMasters.STORM_PETREL, DryWindSpirit.Phase.WINDUP, -1);
	}

	private static void assertForcedReturnCancelsAttack(GameTestHelper helper, ShrineMasters master,
			DryWindSpirit.Phase phase, int lastWarningTick) {
		var scene = place(helper, master);
		var center = Vec3.atBottomCenterOf(scene.spawn());
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		equip(player);
		player.snapTo(center.add(2, 0, 0));
		float health = player.getHealth();
		var level = helper.getLevel();
		helper.startSequence()
			.thenWaitUntil(() -> {
				var spirit = boss(helper, scene);
				helper.assertValueEqual(spirit.phase(), DryWindSpirit.Phase.WINDUP, "the attack is aimed and telegraphed");
			}).thenExecute(() -> {
				// Stand beside the first swing until moving into the stale attack's reach.
				if (master == ShrineMasters.WINDFALL) player.snapTo(center.add(0, 0, 2));
			}).thenWaitUntil(() -> {
				var spirit = boss(helper, scene);
				helper.assertValueEqual(spirit.phase(), phase, "the attack is about to land");
				long elapsed = level.getGameTime() - spirit.phaseStarted();
				int expected = lastWarningTick < 0 ? spirit.phaseDuration() - 1 : lastWarningTick;
				helper.assertTrue(elapsed >= expected, "the final warning tick has arrived");
			}).thenExecute(() -> {
				var spirit = boss(helper, scene);
				var aim = master == ShrineMasters.WINDFALL ? spirit.forward().reverse() : spirit.forward();
				player.snapTo(center.add(aim.scale(2)));
				var chunk = ChunkPos.containing(scene.spawn());
				int x = center.x - chunk.getMinBlockX() < 8 ? chunk.getMaxBlockX() : chunk.getMinBlockX();
				int z = center.z - chunk.getMinBlockZ() < 8 ? chunk.getMaxBlockZ() : chunk.getMinBlockZ();
				spirit.snapTo(new Vec3(x + .5, center.y, z + .5));
				helper.assertTrue(level.isPositionEntityTicking(spirit.blockPosition()), "the displacement stays in the ticking chunk");
				helper.assertFalse(ShrineTrials.inArena(spirit, spirit.getAttachedOrThrow(ShrineTrials.BOSS)),
					"the spirit was displaced beyond the arena boundary");
			}).thenExecuteAfter(2, () -> {
				try {
					var spirit = boss(helper, scene);
					helper.assertValueEqual(spirit.phase(), DryWindSpirit.Phase.RECOVER, "the forced return cancels the telegraphed attack");
					helper.assertTrue(spirit.position().distanceToSqr(center) < .25, "the spirit returns to its anchor");
					helper.assertValueEqual(player.getHealth(), health, "the stale attack does not hit from the anchor");
				} finally {
					connection.leave();
				}
			}).thenSucceed();
	}

	@GameTest(padding = 32, maxTicks = 400)
	public void windfallSummons(GameTestHelper helper) {
		checkSummon(helper, ShrineMasters.WINDFALL);
	}

	@GameTest(padding = 32, maxTicks = 600)
	public void stormPetrelSummons(GameTestHelper helper) {
		checkSummon(helper, ShrineMasters.STORM_PETREL);
	}

	@GameTest(padding = 32, maxTicks = 400)
	public void greatSerpentSummons(GameTestHelper helper) {
		checkSummon(helper, ShrineMasters.GREAT_SERPENT);
	}

	@GameTest(padding = 32, maxTicks = 400)
	public void earthRumbleSummons(GameTestHelper helper) {
		checkSummon(helper, ShrineMasters.EARTH_RUMBLE);
	}

	@GameTest(padding = 32, maxTicks = 80)
	public void earthRumbleTrenchSlowsOnlyInsideAndClearsOnPause(GameTestHelper helper) {
		var scene = placeCave(helper, ShrineMasters.EARTH_RUMBLE);
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		equip(player);
		var home = Vec3.atBottomCenterOf(scene.spawn());
		player.snapTo(home.add(0, 0, 3));
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(boss(helper, scene).engaged(), "the trial starts"))
			.thenExecute(() -> {
				var level = helper.getLevel();
				var cast = new RelicAttacks(boss(helper, scene));
				long now = level.getGameTime();
				var players = List.of(player);
				double usual = player.getAttributeValue(Attributes.MOVEMENT_SPEED);
				try {
					helper.assertTrue(cast.begin(level, player, now, ShrineMasters.EARTH_RUMBLE), "the trench has a fixed warning");
					long release = now + RelicAttacks.WARNING_TICKS;
					cast.resolve(level, players, release, ShrineMasters.EARTH_RUMBLE);
					player.setOnGround(true);
					cast.tick(level, players, release + 1, ShrineMasters.EARTH_RUMBLE);
					helper.assertTrue(player.getAttributeValue(Attributes.MOVEMENT_SPEED) < usual, "crossing the trench slows the player");
					player.snapTo(home.add(0, 0, 5));
					cast.tick(level, players, release + 2, ShrineMasters.EARTH_RUMBLE);
					helper.assertValueEqual(player.getAttributeValue(Attributes.MOVEMENT_SPEED), usual, "walking around the trench avoids slow");
					player.snapTo(home.add(0, 0, 3));
					player.setOnGround(true);
					cast.tick(level, players, release + 3, ShrineMasters.EARTH_RUMBLE);
					cast.clear();
					helper.assertValueEqual(player.getAttributeValue(Attributes.MOVEMENT_SPEED), usual, "cancelling the attack clears the transient slow");
				} finally {
					cast.clear();
					connection.leave();
				}
			}).thenSucceed();
	}

	@GameTest(padding = 32, maxTicks = 400)
	public void nightHagSummons(GameTestHelper helper) {
		checkSummon(helper, ShrineMasters.NIGHT_HAG);
	}

	@GameTest(padding = 32, maxTicks = 400)
	public void ironHeartSummons(GameTestHelper helper) {
		checkSummon(helper, ShrineMasters.IRON_HEART);
	}

	@GameTest(padding = 32, maxTicks = 400)
	public void starfallSummons(GameTestHelper helper) {
		checkSummon(helper, ShrineMasters.STARFALL);
	}

	@GameTest(padding = 32, maxTicks = 400)
	public void snakeTongueSummons(GameTestHelper helper) {
		checkSummon(helper, ShrineMasters.SNAKE_TONGUE);
	}

	@GameTest(padding = 32, maxTicks = 400)
	public void lodestarSummons(GameTestHelper helper) {
		checkSummon(helper, ShrineMasters.LODESTAR);
	}

	private static void checkSummon(GameTestHelper helper, ShrineMasters master) {
		var scene = place(helper, master);
		var connection = TestUtil.connect(helper);
		prepareSummonPlayer(connection.player(), scene);
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(boss(helper, scene).engaged(), "Survival entry awakens " + master))
			.thenExecuteAfter(45, () -> {
				var owner = boss(helper, scene);
				helper.assertValueEqual(owner.getMaxHealth(), 300F, "baseline boss health");
				helper.assertTrue(helpers(helper, scene).isEmpty(), "first phase has no helpers");
				owner.setHealth(149);
			})
			.thenWaitUntil(() -> helper.assertValueEqual(helpers(helper, scene).size(), 1, master + " summons in phase II"))
			.thenExecuteAfter(45, () -> {
				var owner = boss(helper, scene);
				var summoned = helpers(helper, scene);
				helper.assertValueEqual(owner.getHealth(), 149F, "a newly summoned helper has not started healing");
				helper.assertValueEqual(summoned.size(), 1, "only one active helper");
				var spirit = summoned.getFirst();
				helper.assertTrue(ShrineTrials.inArena(spirit, owner.getAttachedOrThrow(ShrineTrials.BOSS)), "the summon stays inside");
				helper.assertValueEqual(spirit.helperRole(), master, "the helper takes its owner's role");
				helper.assertValueEqual(spirit.getMaxHealth(), 20F, "arena helper health");
				helper.assertValueEqual(spirit.getAttributeValue(Attributes.ATTACK_DAMAGE), 4.5, "arena helper attack strength");
				helper.assertFalse(spirit.secondPhase() || spirit.hasAttached(ShrineTrials.BOSS), "the summon is a regular target");
				var bars = new HashSet<UUID>();
				readBossBars(connection, bars);
				helper.assertValueEqual(bars, Set.of(owner.getUUID()), "only the master has a boss bar");
				if (master == ShrineMasters.IRON_HEART) checkShieldLink(helper, scene, owner, spirit, connection.player());
				if (master == ShrineMasters.EARTH_RUMBLE) checkSingleGuard(helper, scene, owner, spirit, connection.player());
			})
			.thenExecuteAfter(50, () -> {
				var owner = boss(helper, scene);
				var spirit = helpers(helper, scene).getFirst();
				long now = helper.getLevel().getGameTime();
				var home = Vec3.atBottomCenterOf(scene.spawn());
				owner.pauseRelic(now);
				owner.snapTo(home);
				owner.getNavigation().stop();
				owner.setDeltaMovement(Vec3.ZERO);
				owner.setHealth(140);
				owner.phase(DryWindSpirit.Phase.RECOVER, now, 100);
				spirit.snapTo(home.add(-2, 0, 0));
				spirit.getNavigation().stop();
				spirit.setDeltaMovement(Vec3.ZERO);
				spirit.phase(DryWindSpirit.Phase.RECOVER, now, 50);
			})
			.thenWaitUntil(() -> {
				helper.assertValueEqual(helpers(helper, scene).getFirst().phase(), DryWindSpirit.Phase.CHANNEL, "the helper channels a healing beam");
				helper.assertValueEqual(boss(helper, scene).getHealth(), 141F, "the beam restores its own master's health");
			})
			.thenExecute(() -> {
				var spirit = helpers(helper, scene).getFirst();
				var level = helper.getLevel();
				spirit.setInvulnerableTime(0);
				spirit.damageCooldownTime = 0;
				helper.assertTrue(spirit.hurtServer(level, level.damageSources().playerAttack(connection.player()), 1), "the player can hit the channeling spirit");
				helper.assertFalse(spirit.phase() == DryWindSpirit.Phase.CHANNEL, "damage breaks the beam");
			})
			.thenExecuteAfter(24, () -> {
				helper.assertValueEqual(boss(helper, scene).getHealth(), 141F, "the broken beam deals no further healing");
				var spirit = helpers(helper, scene).getFirst();
				hitUntilDead(helper, connection.player(), spirit);
				helper.assertValueEqual(connection.player().getInventory().countItem(MasterKey.ITEM), 0, "killing a helper gives no key");
				helper.assertFalse(ShrineTrials.completed(helper.getLevel(), scene.site().starter()), "killing a helper cannot win the trial");
				connection.leave();
			}).thenSucceed();
	}

	@GameTest(padding = 32, maxTicks = 2400)
	public void helperRefillStartsAfterLossAndSurvivesReload(GameTestHelper helper) {
		var scene = place(helper, ShrineMasters.WINDFALL);
		var connection = TestUtil.connect(helper);
		prepareSummonPlayer(connection.player(), scene);
		var level = helper.getLevel();
		UUID[] first = new UUID[1];
		long[] lostAt = new long[1];
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(boss(helper, scene).engaged(), "the trial starts"))
			.thenExecute(() -> boss(helper, scene).setHealth(149))
			.thenWaitUntil(() -> helper.assertValueEqual(helpers(helper, scene).size(), 1, "the helper arrives"))
			.thenExecute(() -> {
				var spirit = helpers(helper, scene).getFirst();
				first[0] = spirit.getUUID();
				reload(helper, boss(helper, scene));
				reload(helper, spirit);
			})
			.thenExecuteAfter(825, () -> {
				var active = helpers(helper, scene);
				helper.assertValueEqual(active.size(), 1, "old age and reload neither kill nor duplicate the helper");
				helper.assertValueEqual(active.getFirst().getUUID(), first[0], "the same helper survives reload");
				helper.assertValueEqual(active.getFirst().helperRole(), ShrineMasters.WINDFALL, "the role survives reload");
				hitUntilDead(helper, connection.player(), active.getFirst());
				lostAt[0] = level.getGameTime();
			})
			.thenExecuteAfter(300, () -> reload(helper, boss(helper, scene)))
			.thenExecuteAfter(495, () -> helper.assertTrue(helpers(helper, scene).isEmpty(), "reload and age do not bypass the loss cooldown"))
			.thenWaitUntil(() -> helper.assertValueEqual(helpers(helper, scene).size(), 1, "the missing helper is replaced"))
			.thenExecute(() -> {
				helper.assertTrue(level.getGameTime() - lostAt[0] >= DryWindSpirit.SUMMON_INTERVAL, "refill waits 40 seconds after loss");
				helper.assertFalse(helpers(helper, scene).getFirst().getUUID().equals(first[0]), "refill creates a new helper");
				connection.player().setGameMode(GameType.SPECTATOR);
			})
			.thenWaitUntil(() -> helper.assertFalse(boss(helper, scene).engaged(), "an empty arena resets"))
			.thenWaitUntil(() -> helper.assertTrue(helpers(helper, scene).isEmpty(), "reset clears the surviving helper"))
			.thenExecute(connection::leave)
			.thenSucceed();
	}

	private static void prepareSummonPlayer(ServerPlayer player, Scene scene) {
		equip(player);
		player.getAbilities().invulnerable = true;
		player.snapTo(Vec3.atBottomCenterOf(scene.spawn().east(3)));
	}

	@GameTest(padding = 32, maxTicks = 630)
	public void helperCompletesThreeHealingPulsesAndWaitsForAClearBeam(GameTestHelper helper) {
		var scene = place(helper, ShrineMasters.WINDFALL);
		var level = helper.getLevel();
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		prepareSummonPlayer(player, scene);
		var home = Vec3.atBottomCenterOf(scene.spawn());
		var wall = scene.spawn().west();
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(boss(helper, scene).engaged(), "the trial starts"))
			.thenExecute(() -> boss(helper, scene).setHealth(149))
			.thenWaitUntil(() -> helper.assertValueEqual(helpers(helper, scene).size(), 1, "the owner summons a helper"))
			.thenExecuteAfter(90, () -> {
				var owner = boss(helper, scene);
				var spirit = helpers(helper, scene).getFirst();
				long now = level.getGameTime();
				owner.pauseRelic(now);
				owner.snapTo(home);
				owner.setDeltaMovement(Vec3.ZERO);
				owner.getNavigation().stop();
				owner.setHealth(140);
				owner.phase(DryWindSpirit.Phase.RECOVER, now, 300);
				spirit.snapTo(home.add(-2.2, 0, 0));
				spirit.setDeltaMovement(Vec3.ZERO);
				spirit.getNavigation().stop();
				spirit.phase(DryWindSpirit.Phase.RECOVER, now, 120);
			})
			.thenWaitUntil(() -> helper.assertValueEqual(boss(helper, scene).getHealth(), 143F, "a complete beam heals three HP"))
			.thenExecute(() -> {
				var spirit = helpers(helper, scene).getFirst();
				helper.assertFalse(spirit.phase() == DryWindSpirit.Phase.CHANNEL, "the helper ends its beam after the third pulse");
				spirit.phase(DryWindSpirit.Phase.RECOVER, level.getGameTime(), 225);
			})
			.thenExecuteAfter(150, () -> {
				helper.assertValueEqual(boss(helper, scene).getHealth(), 143F, "the beam does not restart before its cooldown");
				level.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
				level.setBlockAndUpdate(wall.above(), Blocks.STONE.defaultBlockState());
			})
			.thenExecuteAfter(45, () -> {
				helper.assertValueEqual(boss(helper, scene).getHealth(), 143F, "a wall prevents healing after the cooldown");
				level.setBlockAndUpdate(wall, Blocks.AIR.defaultBlockState());
				level.setBlockAndUpdate(wall.above(), Blocks.AIR.defaultBlockState());
			})
			.thenWaitUntil(() -> helper.assertValueEqual(boss(helper, scene).getHealth(), 144F, "clearing the wall allows healing again"))
			.thenExecute(() -> reload(helper, helpers(helper, scene).getFirst()))
			.thenExecuteAfter(35, () -> helper.assertValueEqual(boss(helper, scene).getHealth(), 144F,
				"reloading an interrupted beam does not skip the next cooldown"))
			.thenExecute(connection::leave)
			.thenSucceed();
	}

	@GameTest(padding = 32, maxTicks = 780)
	public void windfallSweepCanBeOutranged(GameTestHelper helper) {
		checkTechniqueCounterplay(helper, ShrineMasters.WINDFALL, false);
	}

	@GameTest(padding = 32, maxTicks = 780)
	public void stormPetrelRingLeavesTheCentreOpen(GameTestHelper helper) {
		checkTechniqueCounterplay(helper, ShrineMasters.STORM_PETREL, false);
	}

	@GameTest(padding = 32, maxTicks = 780)
	public void earthRumbleThrustCanBeSidestepped(GameTestHelper helper) {
		checkTechniqueCounterplay(helper, ShrineMasters.EARTH_RUMBLE, false);
	}

	@GameTest(padding = 32, maxTicks = 780)
	public void earthRumbleThrustStopsAtNewCover(GameTestHelper helper) {
		checkTechniqueCounterplay(helper, ShrineMasters.EARTH_RUMBLE, true);
	}

	@GameTest(padding = 32, maxTicks = 780)
	public void ironHeartAnswersABrokenBondWithADodgeableShieldBlow(GameTestHelper helper) {
		checkTechniqueCounterplay(helper, ShrineMasters.IRON_HEART, false);
	}

	private static void checkTechniqueCounterplay(GameTestHelper helper, ShrineMasters master, boolean cover) {
		var scene = placeCave(helper, master);
		var level = helper.getLevel();
		var first = TestUtil.connect(helper);
		var second = TestUtil.connect(helper);
		var exposed = first.player();
		var evading = second.player();
		prepareSummonPlayer(exposed, scene);
		prepareSummonPlayer(evading, scene);
		var home = Vec3.atBottomCenterOf(scene.spawn());
		exposed.snapTo(home.add(0, 0, 3));
		evading.snapTo(home.add(1, 0, 3));
		var sequence = helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(boss(helper, scene).engaged(), "the trial starts"))
			.thenExecute(() -> boss(helper, scene).setHealth(149));
		if (master == ShrineMasters.IRON_HEART) {
			sequence
				.thenWaitUntil(() -> helper.assertTrue(boss(helper, scene).helperTransferRemaining() > 0, "the owner is protected by a bond"))
				.thenExecute(() -> hitUntilDead(helper, exposed, helpers(helper, scene).getFirst()));
		}
		sequence
			.thenWaitUntil(() -> helper.assertValueEqual(boss(helper, scene).phase(), DryWindSpirit.Phase.TECHNIQUE, master + " warns of the technique"))
			.thenExecute(() -> {
				var owner = boss(helper, scene);
				var origin = owner.techniqueOrigin();
				var axis = owner.techniqueDirection();
				var side = new Vec3(-axis.z, 0, axis.x);
				exposed.snapTo(switch (master) {
					case STORM_PETREL -> origin.add(toward(home, origin).scale(3.6));
					case EARTH_RUMBLE -> origin.add(axis.scale(3.5));
					case IRON_HEART -> origin.add(axis.scale(2));
					default -> origin.add(toward(home, origin).scale(1.7));
				});
				evading.snapTo(switch (master) {
					case STORM_PETREL -> origin.add(toward(home, origin).scale(1.15));
					case EARTH_RUMBLE, IRON_HEART -> origin.add(axis.scale(2).add(side.scale(1.6)));
					default -> origin.add(toward(home, origin).scale(4.2));
				});
				if (cover) {
					var wall = BlockPos.containing(origin.add(axis.scale(1.7)));
					level.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
					level.setBlockAndUpdate(wall.above(), Blocks.STONE.defaultBlockState());
				}
				for (var spirit : helpers(helper, scene)) {
					spirit.getNavigation().stop();
					spirit.phase(DryWindSpirit.Phase.RECOVER, level.getGameTime(), 50);
				}
				for (var player : List.of(exposed, evading)) {
					player.getAbilities().invulnerable = false;
					player.setInvulnerableTime(0);
					player.damageCooldownTime = 0;
					player.setHealth(player.getMaxHealth());
				}
			})
			.thenWaitUntil(() -> helper.assertFalse(boss(helper, scene).phase() == DryWindSpirit.Phase.TECHNIQUE, "the warned attack resolves"))
			.thenExecute(() -> {
				try {
					helper.assertValueEqual(exposed.getHealth() < exposed.getMaxHealth(), !cover, "the strike catches the exposed player and stops at cover");
					helper.assertValueEqual(evading.getHealth(), evading.getMaxHealth(), "the advertised escape avoids the technique");
				} finally {
					first.leave();
					second.leave();
				}
			}).thenSucceed();
	}

	private static Vec3 toward(Vec3 home, Vec3 origin) {
		var offset = home.subtract(origin).multiply(1, 0, 1);
		return offset.horizontalDistanceSqr() < .01 ? new Vec3(0, 0, 1) : offset.normalize();
	}

	@GameTest(padding = 32, maxTicks = 900)
	public void snakeTongueSummonsVulnerableSnakesAndClearsThemOnVictory(GameTestHelper helper) {
		var scene = placeCave(helper, ShrineMasters.SNAKE_TONGUE);
		var level = helper.getLevel();
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		prepareSummonPlayer(player, scene);
		player.snapTo(Vec3.atBottomCenterOf(scene.spawn()).add(0, 0, 4));
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(boss(helper, scene).engaged(), "the trial starts"))
			.thenExecute(() -> boss(helper, scene).setHealth(149))
			.thenWaitUntil(() -> helper.assertValueEqual(liveSnakes(level, boss(helper, scene)).size(), 2, "one pair of snakes joins the fight"))
			.thenExecute(() -> {
				var owner = boss(helper, scene);
				var snakes = liveSnakes(level, owner);
				var link = owner.getAttachedOrThrow(ShrineTrials.BOSS);
				for (var snake : snakes) {
					helper.assertValueEqual(snake.getMaxHealth(), 8F, "a summoned snake can be killed quickly");
					helper.assertTrue(ShrineTrials.inArena(snake, link), "the snake stays inside its owner's arena");
					helper.assertFalse(snake.hasAttached(ShrineTrials.BOSS), "a snake is not a master");
				}
				ShrineSnake.summon(level, owner);
				helper.assertValueEqual(liveSnakes(level, owner).size(), 2, "a second summon on a full encounter cannot duplicate snakes");
				var snake = snakes.getFirst();
				snake.hurtServer(level, level.damageSources().playerAttack(player), 20);
				helper.assertFalse(snake.isAlive(), "a player can destroy the summoned snake");
				helper.assertValueEqual(player.getInventory().countItem(MasterKey.ITEM), 0, "a snake awards no key");
				hitUntilDead(helper, player, owner);
				helper.assertValueEqual(player.getInventory().countItem(MasterKey.ITEM), 1, "the owner awards the usual key");
				helper.assertTrue(liveSnakes(level, owner).isEmpty(), "victory clears the remaining snake");
				connection.leave();
			}).thenSucceed();
	}

	private static List<ShrineSnake> liveSnakes(ServerLevel level, DryWindSpirit owner) {
		return level.getEntitiesOfClass(ShrineSnake.class, new AABB(owner.getAttachedOrThrow(ShrineTrials.BOSS).arena()).inflate(13),
			snake -> snake.isAlive() && snake.belongsTo(owner));
	}

	@GameTest(padding = 32, maxTicks = 220)
	public void shrineSnakeWarnsBeforeABiteAndCannotHitOutsideReach(GameTestHelper helper) {
		var scene = placeCave(helper, ShrineMasters.SNAKE_TONGUE);
		var level = helper.getLevel();
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		prepareSummonPlayer(player, scene);
		var home = Vec3.atBottomCenterOf(scene.spawn());
		player.snapTo(home.add(0, 0, 3));
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(boss(helper, scene).engaged(), "the trial starts"))
			.thenExecute(() -> {
				var owner = boss(helper, scene);
				long now = level.getGameTime();
				owner.setHealth(149);
				owner.secondPhase(true);
				owner.phase(DryWindSpirit.Phase.RECOVER, now, 160);
				ShrineSnake.summon(level, owner);
				var snakes = liveSnakes(level, owner);
				helper.assertValueEqual(snakes.size(), 2, "the owner summons two snakes");
				snakes.getLast().discard();
				player.snapTo(snakes.getFirst().position().add(0, 0, 1));
				player.getAbilities().invulnerable = false;
			})
			.thenWaitUntil(() -> helper.assertTrue(liveSnakes(level, boss(helper, scene)).getFirst().biteWindingUp(), "a snake visibly warns before biting"))
			.thenExecute(() -> player.snapTo(liveSnakes(level, boss(helper, scene)).getFirst().position().add(0, 0, 2.8)))
			.thenWaitUntil(() -> helper.assertFalse(liveSnakes(level, boss(helper, scene)).getFirst().biteWindingUp(), "the first bite resolves"))
			.thenExecute(() -> {
				helper.assertValueEqual(player.getHealth(), player.getMaxHealth(), "retreating after the warning avoids the bite");
				player.snapTo(liveSnakes(level, boss(helper, scene)).getFirst().position().add(0, 0, 1));
			})
			.thenWaitUntil(() -> helper.assertTrue(liveSnakes(level, boss(helper, scene)).getFirst().biteWindingUp(), "a new bite warns independently"))
			.thenWaitUntil(() -> helper.assertFalse(liveSnakes(level, boss(helper, scene)).getFirst().biteWindingUp(), "the second bite resolves"))
			.thenExecute(() -> {
				helper.assertTrue(player.getHealth() < player.getMaxHealth(), "staying at the head takes damage");
				helper.assertTrue(player.getActiveEffects().isEmpty(), "the bite applies no poison or control effect");
				connection.leave();
			}).thenSucceed();
	}

	private static void checkShieldLink(GameTestHelper helper, Scene scene, DryWindSpirit owner, DryWindSpirit shield,
			ServerPlayer player) {
		var level = helper.getLevel();
		owner.snapTo(Vec3.atBottomCenterOf(scene.spawn()));
		shield.snapTo(Vec3.atBottomCenterOf(scene.spawn().south(3)));
		player.snapTo(Vec3.atBottomCenterOf(scene.spawn().east(3)));
		var cast = new RelicAttacks(owner);
		var now = level.getGameTime();
		var release = now + RelicAttacks.WARNING_TICKS;
		helper.assertTrue(cast.begin(level, player, now, ShrineMasters.IRON_HEART), "the spirit warns before linking the shield");
		cast.resolve(level, List.of(player), release, ShrineMasters.IRON_HEART);
		float before = shield.getHealth();
		var source = level.damageSources().playerAttack(player);
		float absorbed = cast.transfer(level, source, 10);
		helper.assertTrue(absorbed > 0 && absorbed < 10, "the shield takes only part of the damage");
		helper.assertValueEqual(shield.getHealth(), before - absorbed, "the helper pays the absorbed amount");
		var wall = scene.spawn().south(1).above();
		level.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
		cast.tick(level, List.of(player), release + 1, ShrineMasters.IRON_HEART);
		helper.assertValueEqual(cast.transferRemaining(), 0F, "cover severs the link");
	}

	private static void checkSingleGuard(GameTestHelper helper, Scene scene, DryWindSpirit owner, DryWindSpirit wisp,
			ServerPlayer player) {
		var level = helper.getLevel();
		owner.snapTo(Vec3.atBottomCenterOf(scene.spawn()));
		wisp.snapTo(Vec3.atBottomCenterOf(scene.spawn().south(2)));
		player.snapTo(Vec3.atBottomCenterOf(scene.spawn().east(2)));
		var cast = new RelicAttacks(owner);
		var now = level.getGameTime();
		helper.assertTrue(cast.begin(level, player, now, ShrineMasters.EARTH_RUMBLE), "the wisp joins the trench attack");
		cast.resolve(level, List.of(player), now + RelicAttacks.WARNING_TICKS, ShrineMasters.EARTH_RUMBLE);
		var source = level.damageSources().playerAttack(player);
		helper.assertValueEqual(cast.transfer(level, source, 10), 4F, "the wisp absorbs part of one hit");
		wisp.setInvulnerableTime(0);
		wisp.damageCooldownTime = 0;
		helper.assertValueEqual(cast.transfer(level, source, 10), 0F, "a second hit gets through the spent guard");
	}

	@GameTest(padding = 32, maxTicks = 400)
	public void ironHeartLinkDoesNotUndoOverkill(GameTestHelper helper) {
		var scene = place(helper, ShrineMasters.IRON_HEART);
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		prepareSummonPlayer(player, scene);
		var level = helper.getLevel();
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(boss(helper, scene).engaged(), "the trial starts"))
			.thenExecute(() -> boss(helper, scene).setHealth(149))
			.thenWaitUntil(() -> {
				var owner = boss(helper, scene);
				helper.assertTrue(owner.phase() == DryWindSpirit.Phase.RECOVER && owner.helperTransferRemaining() == 16F,
					"the owner finishes warning and raises the linked shield");
			})
			.thenExecute(() -> {
				try {
					var owner = boss(helper, scene);
					var shield = helpers(helper, scene).getFirst();
					float before = shield.getHealth();
					var source = level.damageSources().playerAttack(player);
					owner.getAttribute(Attributes.MAX_ABSORPTION).setBaseValue(5);
					owner.setAbsorptionAmount(5);
					owner.hurtServer(level, source, 10);
					helper.assertValueEqual(owner.getHealth(), 149F, "absorption covers the ordinary hit");
					helper.assertValueEqual(shield.getHealth(), before, "the helper only pays for damage that would reach health");
					owner.setInvulnerableTime(0);
					owner.damageCooldownTime = 0;
					owner.setHealth(1);
					owner.hurtServer(level, source, 100);
					helper.assertTrue(shield.getHealth() < before, "the active shield takes its share of a lethal hit");
					helper.assertFalse(owner.isAlive(), "the remaining damage still defeats the master");
					helper.assertValueEqual(player.getInventory().countItem(MasterKey.ITEM), 1, "the lethal hit earns one key");
				} finally {
					connection.leave();
				}
			}).thenSucceed();
	}

	@GameTest(padding = 32, maxTicks = 80)
	public void droughtBurstCanBeEscaped(GameTestHelper helper) {
		var scene = place(helper);
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		equip(player);
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(boss(helper, scene).engaged(), "the trial starts"))
			.thenExecute(() -> {
				try {
					var level = helper.getLevel();
					var relic = new RelicAttacks(boss(helper, scene));
					var now = level.getGameTime();
					var marked = Vec3.atBottomCenterOf(scene.spawn().east(2));
					var escape = Vec3.atBottomCenterOf(scene.spawn().west(2));
					player.snapTo(marked);
					relic.mark(player, now);
					helper.assertTrue(relic.begin(level, player, now, ShrineMasters.DRY_WIND), "the marked point is announced");
					player.snapTo(escape);
					float before = player.getHealth();
					relic.resolve(level, List.of(player), now + RelicAttacks.WARNING_TICKS, ShrineMasters.DRY_WIND);
					helper.assertValueEqual(player.getHealth(), before, "leaving the circle avoids the pulse");
					relic.clear();
					player.snapTo(marked);
					relic.mark(player, now);
					helper.assertTrue(relic.begin(level, player, now, ShrineMasters.DRY_WIND), "the second trial marks the same spot");
					relic.resolve(level, List.of(player), now + RelicAttacks.WARNING_TICKS, ShrineMasters.DRY_WIND);
					helper.assertTrue(player.getHealth() < before, "standing on the mark takes damage");
					float after = player.getHealth();
					player.setInvulnerableTime(0);
					player.damageCooldownTime = 0;
					relic.resolve(level, List.of(player), now + RelicAttacks.WARNING_TICKS + 1, ShrineMasters.DRY_WIND);
					helper.assertValueEqual(player.getHealth(), after, "a mark resolves only once");
				} finally {
					connection.leave();
				}
			}).thenSucceed();
	}

	@GameTest(padding = 32, maxTicks = 80)
	public void snakeBoltStopsAtCover(GameTestHelper helper) {
		var scene = place(helper, ShrineMasters.SNAKE_TONGUE);
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		equip(player);
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(boss(helper, scene).engaged(), "the trial starts"))
			.thenExecute(() -> {
				var level = helper.getLevel();
				var owner = boss(helper, scene);
				var cast = new RelicAttacks(owner);
				var now = level.getGameTime();
				var wall = scene.spawn().east(1);
				try {
					owner.snapTo(Vec3.atBottomCenterOf(scene.spawn()));
					player.snapTo(Vec3.atBottomCenterOf(scene.spawn().east(4)));
					helper.assertTrue(cast.begin(level, player, now, ShrineMasters.SNAKE_TONGUE), "the bolthead is announced");
					for (int y = 0; y <= 2; y++) level.setBlockAndUpdate(wall.above(y), Blocks.STONE.defaultBlockState());
					float before = player.getHealth();
					tickBolt(level, player, cast, now);
					helper.assertValueEqual(player.getHealth(), before, "the wall catches the marked bolt");
					for (int y = 0; y <= 2; y++) level.setBlockAndUpdate(wall.above(y), Blocks.AIR.defaultBlockState());
					cast.clear();
					helper.assertTrue(cast.begin(level, player, now, ShrineMasters.SNAKE_TONGUE), "the warning repeats on a clear lane");
					tickBolt(level, player, cast, now);
					helper.assertTrue(player.getHealth() < before, "holding position in the open takes the bolt");
				} finally {
					connection.leave();
				}
			}).thenSucceed();
	}

	private static void tickBolt(ServerLevel level, ServerPlayer player, RelicAttacks cast, long now) {
		long release = now + RelicAttacks.WARNING_TICKS;
		var players = List.of(player);
		cast.resolve(level, players, release, ShrineMasters.SNAKE_TONGUE);
		for (int step = 1; step <= 16; step++) cast.tick(level, players, release + step, ShrineMasters.SNAKE_TONGUE);
	}

	@GameTest(padding = 32, maxTicks = 80)
	public void serpentCornerStopsWhenTheAnnouncedRouteIsBlocked(GameTestHelper helper) {
		var scene = placeCave(helper, ShrineMasters.GREAT_SERPENT);
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		equip(player);
		player.snapTo(Vec3.atBottomCenterOf(scene.spawn().south(3)));
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(boss(helper, scene).engaged(), "the trial starts"))
			.thenExecute(() -> {
				var level = helper.getLevel();
				var owner = boss(helper, scene);
				var cast = new RelicAttacks(owner);
				var now = level.getGameTime();
				try {
					helper.assertTrue(cast.begin(level, player, now, ShrineMasters.GREAT_SERPENT), "the corner route is warned");
					var warned = cast.points();
					var far = warned.getLast();
					var initial = warned.get(1).subtract(warned.getFirst()).normalize();
					var finalLeg = far.subtract(warned.get(warned.size() - 2)).normalize();
					helper.assertTrue(Math.abs(initial.dot(finalLeg)) < .9, "the crack turns a corner");
					var wall = BlockPos.containing(warned.get(4));
					level.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
					player.snapTo(far);
					float before = player.getHealth();
					cast.resolve(level, List.of(player), now + RelicAttacks.WARNING_TICKS, ShrineMasters.GREAT_SERPENT);
					helper.assertValueEqual(player.getHealth(), before, "the crack stops before a new obstacle");
					level.setBlockAndUpdate(wall, Blocks.AIR.defaultBlockState());
					cast.clear();
					player.snapTo(Vec3.atBottomCenterOf(scene.spawn().south(3)));
					helper.assertTrue(cast.begin(level, player, now, ShrineMasters.GREAT_SERPENT), "the open route is warned again");
					player.snapTo(cast.points().getLast());
					cast.resolve(level, List.of(player), now + RelicAttacks.WARNING_TICKS, ShrineMasters.GREAT_SERPENT);
					helper.assertTrue(player.getHealth() < before, "standing on the open crack takes damage");
				} finally {
					connection.leave();
				}
			}).thenSucceed();
	}

	@GameTest(padding = 32, maxTicks = 80)
	public void nightHagCandleCanBeOccupied(GameTestHelper helper) {
		checkAnchorOccupancy(helper, ShrineMasters.NIGHT_HAG);
	}

	@GameTest(padding = 32, maxTicks = 80)
	public void lodestarBeaconCanBeOccupied(GameTestHelper helper) {
		checkAnchorOccupancy(helper, ShrineMasters.LODESTAR);
	}

	private static void checkAnchorOccupancy(GameTestHelper helper, ShrineMasters master) {
		var scene = place(helper, master);
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		equip(player);
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(boss(helper, scene).engaged(), "the trial starts"))
			.thenExecute(() -> {
				var level = helper.getLevel();
				var owner = boss(helper, scene);
				var cast = new RelicAttacks(owner);
				var now = level.getGameTime();
				var home = Vec3.atBottomCenterOf(scene.spawn());
				try {
					owner.snapTo(home);
					player.snapTo(home.add(-2, 0, 0));
					helper.assertTrue(cast.begin(level, player, now, master), "the marker shows the return point");
					var marked = cast.points().getFirst();
					player.snapTo(marked);
					cast.resolve(level, List.of(player), now + RelicAttacks.WARNING_TICKS, master);
					helper.assertValueEqual(owner.position(), home, "occupying the marked point prevents the return");
					cast.clear();
					player.snapTo(home.add(-2, 0, 0));
					helper.assertTrue(cast.begin(level, player, now, master), "the same free anchor may be used again");
					cast.resolve(level, List.of(player), now + RelicAttacks.WARNING_TICKS, master);
					helper.assertValueEqual(owner.position(), marked, "the master returns to the warned point");
				} finally {
					connection.leave();
				}
			}).thenSucceed();
	}

	@GameTest(padding = 32, maxTicks = 80)
	public void starfallLaunchesOnlyOnContactAndConsumesTheStar(GameTestHelper helper) {
		var scene = place(helper, ShrineMasters.STARFALL);
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		equip(player);
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(boss(helper, scene).engaged(), "the trial starts"))
			.thenExecute(() -> {
				var level = helper.getLevel();
				var cast = new RelicAttacks(boss(helper, scene));
				var now = level.getGameTime();
				var start = Vec3.atBottomCenterOf(scene.spawn().east(3));
				try {
					player.snapTo(start);
					helper.assertTrue(cast.begin(level, player, now, ShrineMasters.STARFALL), "the landing mark is visible before activation");
					var marked = cast.points().getFirst();
					long release = now + RelicAttacks.WARNING_TICKS;
					var players = List.of(player);
					cast.resolve(level, players, release, ShrineMasters.STARFALL);
					player.setOnGround(true);
					player.setDeltaMovement(Vec3.ZERO);
					cast.tick(level, players, release + 1, ShrineMasters.STARFALL);
					helper.assertValueEqual(player.getDeltaMovement(), Vec3.ZERO, "walking around the mark does not launch");
					player.snapTo(marked);
					player.setOnGround(true);
					cast.tick(level, players, release + 2, ShrineMasters.STARFALL);
					helper.assertTrue(player.getDeltaMovement().y > 0 && player.getDeltaMovement().y <= .35, "contact causes one low launch");
					player.setDeltaMovement(Vec3.ZERO);
					cast.tick(level, players, release + 3, ShrineMasters.STARFALL);
					helper.assertValueEqual(player.getDeltaMovement(), Vec3.ZERO, "a spent mark cannot launch a second time");
				} finally {
					connection.leave();
				}
			}).thenSucceed();
	}

	@GameTest(padding = 44, maxTicks = 600)
	public void adjacentAttemptsKeepIndependentHelpers(GameTestHelper helper) {
		var firstScene = place(helper, ShrineMasters.WINDFALL);
		var level = helper.getLevel();
		var secondSpawn = firstScene.spawn().east(22);
		var secondVault = firstScene.reward().east(22);
		var firstChunk = ChunkPos.containing(firstScene.spawn());
		var secondChunk = ChunkPos.containing(secondSpawn);
		level.getChunkSource().addTicketWithRadius(TicketType.FORCED, firstChunk, 2);
		level.getChunkSource().addTicketWithRadius(TicketType.FORCED, secondChunk, 2);
		for (int x = -10; x <= 10; x++) {
			for (int z = -10; z <= 10; z++) {
				level.setBlockAndUpdate(secondSpawn.offset(x, -1, z), Blocks.STONE.defaultBlockState());
				for (int y = 0; y <= 3; y++) {
					level.setBlockAndUpdate(secondSpawn.offset(x, y, z), Blocks.AIR.defaultBlockState());
				}
			}
		}
		level.setBlockAndUpdate(secondVault, Blocks.CHEST.defaultBlockState());
		ShrineTrials.placeDemoSite(level, secondSpawn, secondSpawn, secondVault, ShrineMasters.WINDFALL.id());
		var secondScene = new Scene(secondVault, new ShrineTrialData.Site(level, secondSpawn), secondSpawn);
		var first = TestUtil.connect(helper);
		var second = TestUtil.connect(helper);
		prepareSummonPlayer(first.player(), firstScene);
		prepareSummonPlayer(second.player(), secondScene);
		UUID[] survivor = new UUID[1];
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(boss(helper, firstScene).engaged() && boss(helper, secondScene).engaged(),
				"both nearby arenas awaken"))
			.thenExecute(() -> {
				boss(helper, firstScene).setHealth(149);
				boss(helper, secondScene).setHealth(149);
			})
			.thenWaitUntil(() -> {
				helper.assertValueEqual(helpers(helper, firstScene).size(), 1, "the first nearby attempt has its own helper");
				var owner = boss(helper, secondScene);
				var link = owner.getAttachedOrThrow(ShrineTrials.BOSS);
				helper.assertValueEqual(helpers(helper, secondScene).size(), 1, "the second nearby attempt has its own helper (phase="
					+ owner.phase() + ", position=" + owner.position() + ", chunks=" + ShrineTrials.arenaEntitiesLoaded(level, link) + ")");
			})
			.thenExecute(() -> {
				survivor[0] = helpers(helper, secondScene).getFirst().getUUID();
				hitUntilDead(helper, first.player(), boss(helper, firstScene));
				redeemEarnedKey(helper, first.player(), firstScene.reward(), ShrineMasters.WINDFALL.id());
			})
			.thenWaitUntil(() -> helper.assertTrue(helpers(helper, firstScene).isEmpty(), "victory clears the defeated master's helper"))
			.thenExecute(() -> {
				helper.assertValueEqual(helpers(helper, secondScene).getFirst().getUUID(), survivor[0], "the other helper is untouched");
				helper.assertFalse(ShrineTrials.completed(level, secondScene.site().starter()), "the other attempt is still active");
				first.leave();
				second.leave();
				level.getChunkSource().removeTicketWithRadius(TicketType.FORCED, firstChunk, 2);
				level.getChunkSource().removeTicketWithRadius(TicketType.FORCED, secondChunk, 2);
			}).thenSucceed();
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
		return new Scene(reward, new ShrineTrialData.Site(level, spawn), spawn);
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
		return new Scene(chest.getBlockPos(), new ShrineTrialData.Site(level, start), helper.absolutePos(spawn));
	}

	private static DryWindSpirit reload(GameTestHelper helper, DryWindSpirit spirit) {
		return reload(helper, spirit, saveEntity(helper, spirit));
	}

	private static DryWindSpirit reload(GameTestHelper helper, DryWindSpirit spirit, CompoundTag tag) {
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

	private static InteractionResult interact(ServerPlayer player, BlockPos pos) {
		return ShrineRewardChecks.interact(player, pos);
	}

	private static void redeemEarnedKey(GameTestHelper helper, ServerPlayer player, BlockPos pos, Identifier master) {
		var held = player.getMainHandItem();
		player.setItemInHand(InteractionHand.MAIN_HAND, ShrineRewardChecks.takeKey(player, master));
		helper.assertValueEqual(interact(player, pos), InteractionResult.SUCCESS, "the earned key opens the matching vault");
		helper.assertTrue(ShrineRewardChecks.isImprint(player.getMainHandItem(), master)
			&& player.getMainHandItem().getCount() == 1, "the vault issues one matching imprint");
		var imprint = player.getMainHandItem();
		player.setItemInHand(InteractionHand.MAIN_HAND, held);
		player.getInventory().add(imprint);
	}

	private static DryWindSpirit boss(GameTestHelper helper, Scene scene) {
		var level = helper.getLevel();
		var attempt = ShrineTrialData.get(level).attempt(scene.site());
		helper.assertTrue(attempt.isPresent(), "site has an active spirit");
		var entity = level.getEntity(attempt.orElseThrow().boss());
		helper.assertTrue(entity instanceof DryWindSpirit, "the active spirit is loaded");
		return (DryWindSpirit) entity;
	}

	private static void finishDefeat(GameTestHelper helper, ServerPlayer player, DryWindSpirit boss, Runnable finish) {
		swordDamage(player, boss);
		if (boss.phase() == DryWindSpirit.Phase.TRANSITION) {
			helper.runAfterDelay(DryWindSpirit.TRANSITION_TICKS + 1, () -> {
				hitUntilDead(helper, player, boss);
				finish.run();
			});
		} else {
			helper.assertFalse(boss.isAlive(), "vanilla sword damage can defeat the Risen Master");
			finish.run();
		}
	}

	private static void hitUntilDead(GameTestHelper helper, ServerPlayer player, Mob boss) {
		swordDamage(player, boss);
		helper.assertFalse(boss.isAlive(), "vanilla sword damage can defeat the Risen Master");
	}

	private static void swordDamage(ServerPlayer player, Mob boss) {
		var level = player.level();
		for (int i = 0; i < 80 && boss.isAlive(); i++) {
			if (boss instanceof DryWindSpirit spirit && spirit.phase() == DryWindSpirit.Phase.TRANSITION) return;
			boss.setInvulnerableTime(0);
			boss.damageCooldownTime = 0;
			boss.hurtServer(level, level.damageSources().playerAttack(player), 6);
		}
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

	private static ShrineTrialData saved(GameTestHelper helper) {
		var source = ShrineTrialData.get(helper.getLevel());
		var tag = ShrineTrialData.CODEC.encodeStart(NbtOps.INSTANCE, source).getOrThrow();
		return ShrineTrialData.CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow();
	}
}
