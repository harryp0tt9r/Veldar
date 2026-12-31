package dev.veldar.shrine;

import dev.veldar.test.TestUtil;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class WaterShrineAttacksGameTest {
	@GameTest(padding = 16, maxTicks = 130)
	public void aimedFanSeparatesTwoHeights(GameTestHelper helper) {
		var scene = place(helper, ShrineMasters.SNAKE_TONGUE);
		var elevated = connect(helper, helper.absoluteVec(new Vec3(4.5, 3.65, 7.5)));
		var lower = connect(helper, helper.absoluteVec(new Vec3(8.5, 1, 8.5)));
		ironArmor(elevated.player());
		helper.startSequence()
			.thenWaitUntil(() -> assertPhase(helper, scene, DryWindSpirit.Phase.WINDUP))
			.thenExecute(() -> {
				var spirit = spirit(helper, scene);
				helper.assertValueEqual(spirit.markedGround(), elevated.player().position(), "the fan locks the higher player");
				helper.assertValueEqual(spirit.phaseDuration(), 28, "the first fan gives 28 ticks to react");
				var mark = spirit.markedGround();
				stopAt(lower.player(), new Vec3(mark.x, scene.starter().getY(), mark.z));
			})
			.thenWaitUntil(() -> assertPhase(helper, scene, DryWindSpirit.Phase.STRIKE))
			.thenExecute(() -> {
				assertIronDamage(helper, elevated.player(), 20F, 9.52F, "the middle ray hits the elevation it marked");
				helper.assertValueEqual(lower.player().getHealth(), 20F, "the ray passes safely above the lower player");
			})
			.thenWaitUntil(() -> assertPhase(helper, scene, DryWindSpirit.Phase.RECOVER))
			.thenExecute(() -> {
				try {
					helper.assertValueEqual(spirit(helper, scene).phaseDuration(), 18, "the first fan gives 18 ticks for a counterattack");
				} finally {
					elevated.leave();
					lower.leave();
				}
			}).thenSucceed();
	}

	@GameTest(padding = 16, maxTicks = 170)
	public void awakenedSnakeFanEchoCrossesTheFirstGap(GameTestHelper helper) {
		var scene = place(helper, ShrineMasters.SNAKE_TONGUE);
		var connection = connect(helper, helper.absoluteVec(new Vec3(6.5, 1.3, 6.5)));
		var player = connection.player();
		ironArmor(player);
		helper.startSequence()
			.thenWaitUntil(() -> assertPhase(helper, scene, DryWindSpirit.Phase.PURSUE))
			.thenExecute(() -> {
				var spirit = spirit(helper, scene);
				spirit.setHealth(spirit.getMaxHealth() * .5F);
			})
			.thenWaitUntil(() -> assertPhase(helper, scene, DryWindSpirit.Phase.TRANSITION))
			.thenWaitUntil(() -> assertPhase(helper, scene, DryWindSpirit.Phase.PURSUE))
			.thenExecute(() -> {
				var spirit = spirit(helper, scene);
				spirit.returnHome(helper.absolutePos(new BlockPos(2, 1, 2)), helper.getLevel().getGameTime());
				// Start at a fixed distance so pursuit cannot aim the warning through the floor.
				spirit.phase(DryWindSpirit.Phase.PURSUE, helper.getLevel().getGameTime(), 1);
			})
			.thenWaitUntil(() -> assertPhase(helper, scene, DryWindSpirit.Phase.WINDUP))
			.thenExecute(() -> {
				var spirit = spirit(helper, scene);
				helper.assertTrue(spirit.secondPhase(), "the archer awakens at half health");
				// At this range the full hitbox clears both initial rays, even on the diagonal.
				var gap = Vec3.directionFromRotation(0, spirit.strikeYaw() + 12).scale(4.75);
				var origin = spirit.waterAttackOrigin();
				var aim = spirit.markedGround().add(0, .8, 0).subtract(origin);
				helper.assertTrue(aim.horizontalDistance() >= 2 && Math.abs(aim.y) < .1, "the locked fan aims across the arena at chest height");
				double rise = aim.y / aim.horizontalDistance() * gap.horizontalDistance();
				stopAt(player, origin.add(gap.x, rise - .8, gap.z));
				helper.assertTrue(ShrineTrials.inArena(player, spirit.getAttachedOrThrow(ShrineTrials.BOSS)), "the echo target stays in the arena");
			})
			.thenWaitUntil(() -> assertPhase(helper, scene, DryWindSpirit.Phase.STRIKE))
			.thenExecute(() -> helper.assertValueEqual(player.getHealth(), 20F, "between the initial lines is safe on the first beat"))
			.thenExecuteAfter(WaterShrineAttacks.SNAKE_ECHO_TICK + 1, () -> {
				try {
					var spirit = spirit(helper, scene);
					var detail = "the warned echo reaches the gap on the second beat (player " + player.position()
						+ ", origin " + spirit.waterAttackOrigin() + ", mark " + spirit.markedGround() + ", phase "
						+ spirit.phase() + " at " + (helper.getLevel().getGameTime() - spirit.phaseStarted()) + ")";
					assertIronDamage(helper, player, 20F, 6.82F, detail);
				} finally {
					connection.leave();
				}
			}).thenSucceed();
	}

	@GameTest(padding = 16, maxTicks = 200)
	public void awakenedLodestarWarnsAndHitsTheOuterBand(GameTestHelper helper) {
		var scene = place(helper, ShrineMasters.LODESTAR);
		var marked = connect(helper, helper.absoluteVec(new Vec3(4.5, 1, 6.5)));
		var partner = connect(helper, helper.absoluteVec(new Vec3(7.5, 3, 8.5)));
		ironArmor(partner.player());
		var healthBeforePulse = new float[1];
		helper.startSequence()
			.thenWaitUntil(() -> assertPhase(helper, scene, DryWindSpirit.Phase.PURSUE))
			.thenExecute(() -> {
				var spirit = spirit(helper, scene);
				spirit.setHealth(spirit.getMaxHealth() * .5F);
			})
			.thenWaitUntil(() -> assertPhase(helper, scene, DryWindSpirit.Phase.TRANSITION))
			.thenWaitUntil(() -> assertPhase(helper, scene, DryWindSpirit.Phase.WINDUP))
			.thenExecute(() -> {
				var spirit = spirit(helper, scene);
				helper.assertTrue(spirit.secondPhase(), "the beacon changes at half health");
				stopAt(marked.player(), spirit.markedGround().add(0, 2, 0));
			})
			.thenWaitUntil(() -> assertPhase(helper, scene, DryWindSpirit.Phase.STRIKE))
			.thenExecuteAfter(WaterShrineAttacks.LODESTAR_COLLAPSE_TICK + 1, () -> {
				var mark = spirit(helper, scene).markedGround();
				helper.assertValueEqual(marked.player().getHealth(), 20F, "the inner collapse passes below the elevated player");
				stopAt(marked.player(), mark.add(2.4, 0, 0));
				stopAt(partner.player(), mark.add(-3.4, 0, 0));
			})
			.thenExecuteAfter(WaterShrineAttacks.LODESTAR_OUTER_PULSE_TICK - WaterShrineAttacks.LODESTAR_COLLAPSE_TICK - 2,
				() -> healthBeforePulse[0] = partner.player().getHealth())
			.thenExecuteAfter(2, () -> {
				try {
					helper.assertValueEqual(marked.player().getHealth(), 20F, "the gap stays safe after the pull");
					assertIronDamage(helper, partner.player(), healthBeforePulse[0], 7.68F, "the delayed pulse hits the marked outer band");
				} finally {
					marked.leave();
					partner.leave();
				}
			}).thenSucceed();
	}

	@GameTest(padding = 16, maxTicks = 150)
	public void lodestarInnerCollapseDamageAndCounterattackWindow(GameTestHelper helper) {
		var scene = place(helper, ShrineMasters.LODESTAR);
		var connection = connect(helper, helper.absoluteVec(new Vec3(4.5, 1, 6.5)));
		var player = connection.player();
		ironArmor(player);
		helper.startSequence()
			.thenWaitUntil(() -> assertPhase(helper, scene, DryWindSpirit.Phase.WINDUP))
			.thenExecute(() ->
				helper.assertValueEqual(spirit(helper, scene).phaseDuration(), 32, "the first beacon charges for 32 ticks"))
			.thenWaitUntil(() -> assertPhase(helper, scene, DryWindSpirit.Phase.STRIKE))
			.thenExecuteAfter(WaterShrineAttacks.LODESTAR_COLLAPSE_TICK - 1, () ->
				helper.assertValueEqual(player.getHealth(), 20F, "the marked centre remains safe before the collapse"))
			.thenExecuteAfter(2, () -> assertIronDamage(helper, player, 20F, 11.52F, "the inner collapse hits its marked centre"))
			.thenWaitUntil(() -> assertPhase(helper, scene, DryWindSpirit.Phase.RECOVER))
			.thenExecute(() -> {
				try {
					helper.assertValueEqual(spirit(helper, scene).phaseDuration(), 18, "the collapse gives 18 ticks for a counterattack");
				} finally {
					connection.leave();
				}
			}).thenSucceed();
	}

	@GameTest(padding = 16, maxTicks = 150)
	public void lodestarShieldFacesTheBeaconInsteadOfTheCaster(GameTestHelper helper) {
		var scene = place(helper, ShrineMasters.LODESTAR);
		var towardBeacon = connect(helper, helper.absoluteVec(new Vec3(4.5, 1, 6.5)));
		var towardCaster = connect(helper, helper.absoluteVec(new Vec3(7.5, 1, 7.5)));
		var first = towardBeacon.player();
		var second = towardCaster.player();
		helper.startSequence()
			.thenWaitUntil(() -> assertPhase(helper, scene, DryWindSpirit.Phase.WINDUP))
			.thenExecute(() -> {
				var spirit = spirit(helper, scene);
				var mark = spirit.markedGround();
				spirit.snapTo(mark.add(0, 0, -3));
				spirit.setDeltaMovement(Vec3.ZERO);
				raiseShield(first, mark.add(-.6, 0, -1.1), 0);
				raiseShield(second, mark.add(.6, 0, -1.1), 180);
				helper.assertTrue(first.isBlocking() && second.isBlocking(), "both shields are raised before the pulse");
			})
			.thenWaitUntil(() -> assertPhase(helper, scene, DryWindSpirit.Phase.STRIKE))
			.thenExecuteAfter(WaterShrineAttacks.LODESTAR_COLLAPSE_TICK + 1, () -> {
				try {
					helper.assertValueEqual(first.getHealth(), 20F, "a shield facing the beacon blocks the collapse");
					helper.assertTrue(first.getItemBySlot(EquipmentSlot.OFFHAND).getDamageValue() > 0,
						"the forward shield absorbs the pulse");
					helper.assertValueEqual(second.getHealth(), 4F, "a shield facing the caster leaves the beacon behind the player");
				} finally {
					towardBeacon.leave();
					towardCaster.leave();
				}
			}).thenSucceed();
	}

	@GameTest(padding = 16, maxTicks = 140)
	public void snakeFanStopsAtSolidCover(GameTestHelper helper) {
		var scene = place(helper, ShrineMasters.SNAKE_TONGUE);
		var behindCover = connect(helper, helper.absoluteVec(new Vec3(4.5, 1.3, 7.5)));
		var exposed = connect(helper, helper.absoluteVec(new Vec3(7.5, 1, 7.5)));
		helper.startSequence()
			.thenWaitUntil(() -> assertPhase(helper, scene, DryWindSpirit.Phase.PURSUE))
			.thenExecute(() -> {
				var spirit = spirit(helper, scene);
				spirit.returnHome(helper.absolutePos(new BlockPos(4, 1, 2)), helper.getLevel().getGameTime());
				spirit.phase(DryWindSpirit.Phase.PURSUE, helper.getLevel().getGameTime(), 1);
			})
			.thenWaitUntil(() -> assertPhase(helper, scene, DryWindSpirit.Phase.WINDUP))
			.thenExecute(() -> {
				helper.assertValueEqual(spirit(helper, scene).markedGround(), behindCover.player().position(), "the archer locks the centre lane");
				helper.setBlock(new BlockPos(4, 1, 5), Blocks.STONE);
				helper.setBlock(new BlockPos(4, 2, 5), Blocks.STONE);
				stopAt(exposed.player(), helper.absoluteVec(new Vec3(4.5, 1.3, 4.5)));
			})
			.thenWaitUntil(() -> assertPhase(helper, scene, DryWindSpirit.Phase.STRIKE))
			.thenExecute(() -> {
				try {
					helper.assertValueEqual(behindCover.player().getHealth(), 20F, "the warned ray cannot damage a player through the wall");
					helper.assertValueEqual(exposed.player().getHealth(), 6F, "the same ray still hits its exposed lane before the wall");
				} finally {
					behindCover.leave();
					exposed.leave();
				}
			}).thenSucceed();
	}

	private static void raiseShield(ServerPlayer player, Vec3 point, float yaw) {
		stopAt(player, point);
		player.setYRot(yaw);
		player.setXRot(0);
		player.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
		player.startUsingItem(InteractionHand.OFF_HAND);
		for (int tick = 0; tick < 6; tick++) player.doTick();
		stopAt(player, point);
	}

	@GameTest(padding = 16, maxTicks = 215)
	public void snakeTongueSoloKeepsOneRewardAfterReload(GameTestHelper helper) {
		fightSurvivesReload(helper, ShrineMasters.SNAKE_TONGUE, false);
	}

	@GameTest(padding = 16, maxTicks = 215)
	public void snakeTonguePairSharesOneRewardAfterReload(GameTestHelper helper) {
		fightSurvivesReload(helper, ShrineMasters.SNAKE_TONGUE, true);
	}

	@GameTest(padding = 16, maxTicks = 215)
	public void lodestarSoloKeepsOneRewardAfterReload(GameTestHelper helper) {
		fightSurvivesReload(helper, ShrineMasters.LODESTAR, false);
	}

	@GameTest(padding = 16, maxTicks = 215)
	public void lodestarPairSharesOneRewardAfterReload(GameTestHelper helper) {
		fightSurvivesReload(helper, ShrineMasters.LODESTAR, true);
	}

	private static void fightSurvivesReload(GameTestHelper helper, ShrineMasters master, boolean paired) {
		var level = helper.getLevel();
		var scene = place(helper, master);
		var first = connect(helper, helper.absoluteVec(new Vec3(4.5, 1, 6.5)));
		var second = paired ? connect(helper, helper.absoluteVec(new Vec3(6.5, 1, 4.5))) : first;
		var chest = (ChestBlockEntity) level.getBlockEntity(helper.absolutePos(new BlockPos(4, 1, 1)));
		helper.startSequence()
			.thenWaitUntil(() -> assertPhase(helper, scene, DryWindSpirit.Phase.PURSUE))
			.thenExecute(() -> {
				var spirit = spirit(helper, scene);
				helper.assertValueEqual(ShrineTrials.open(first.player(), chest), InteractionResult.FAIL,
					"the reward chest is locked in combat");
				spirit.hurtServer(level, level.damageSources().playerAttack(first.player()), spirit.getMaxHealth() * .6F);
				helper.assertTrue(spirit.isAlive() && spirit.getHealth() <= spirit.getMaxHealth() * .5F,
					"an in-arena player hit crosses half health");
			})
			.thenWaitUntil(() -> assertPhase(helper, scene, DryWindSpirit.Phase.TRANSITION))
			.thenWaitUntil(() -> assertPhase(helper, scene, DryWindSpirit.Phase.WINDUP))
			.thenExecute(() -> {
				var current = spirit(helper, scene);
				var loaded = reload(helper, scene, current);
				helper.assertValueEqual(loaded.getHealth(), current.getHealth(), "saved health is retained");
				helper.assertTrue(loaded.secondPhase(), "saved second phase is retained");
				helper.assertValueEqual(loaded.phase(), DryWindSpirit.Phase.RECOVER, "windup does not replay after loading");
				loaded.setInvulnerableTime(0);
				loaded.damageCooldownTime = 0;
				loaded.hurtServer(level, level.damageSources().playerAttack(second.player()), loaded.getMaxHealth() * 2);
				helper.assertFalse(loaded.isAlive(), "a credited player defeats the restored spirit");
				helper.assertValueEqual(ShrineTrials.open(first.player(), chest), InteractionResult.PASS, "victory opens the chest");
				helper.assertValueEqual(chest.getItem(0).get(MasterImprint.MASTER), master.id(), "one imprint belongs to this master");
				helper.assertValueEqual(chest.getItem(0).getCount(), 1, "the stack contains one imprint");
				chest.removeItem(0, 1);
				helper.assertValueEqual(ShrineTrials.open(second.player(), chest), InteractionResult.PASS, "the next player can open the same chest");
				helper.assertTrue(chest.isEmpty(), "opening it again grants no duplicate reward");
			})
			.thenExecuteAfter(60, () -> {
				try {
					var data = saved(helper);
					helper.assertTrue(data.attempt(scene).isEmpty(), "victory clears the saved active attempt");
					helper.assertValueEqual(data.imprint(scene).orElseThrow(), master.id(), "victory survives saving");
					var centre = Vec3.atBottomCenterOf(scene.starter());
					var arena = new AABB(centre, centre).inflate(10, 4, 10);
					helper.assertTrue(level.getEntitiesOfClass(DryWindSpirit.class, arena,
						spirit -> spirit.isAlive() && master.id().equals(spirit.masterId())).isEmpty(), "victory prevents respawn");
				} finally {
					first.leave();
					if (paired) second.leave();
				}
			}).thenSucceed();
	}

	private static DryWindSpirit reload(GameTestHelper helper, ShrineTrialData.Site scene, DryWindSpirit spirit) {
		var level = helper.getLevel();
		var data = saved(helper);
		helper.assertValueEqual(data.attempt(scene).orElseThrow().boss(), spirit.getUUID(), "saving preserves the active UUID");
		var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
		helper.assertTrue(spirit.save(output), "the spirit writes persistent entity data");
		spirit.setRemoved(Entity.RemovalReason.UNLOADED_TO_CHUNK);
		var loaded = (DryWindSpirit) EntityType.loadEntityRecursive(spirit.getType(), output.buildResult(), level,
			EntitySpawnReason.LOAD, entity -> entity);
		helper.assertTrue(loaded != null && level.addFreshEntity(loaded), "the existing spirit reloads into the arena");
		helper.assertValueEqual(loaded.getUUID(), spirit.getUUID(), "loading restores the original spirit");
		helper.assertValueEqual(spirit(helper, scene), loaded, "the active attempt resolves to the same restored spirit");
		return loaded;
	}

	private static ShrineTrialData saved(GameTestHelper helper) {
		var source = ShrineTrialData.get(helper.getLevel());
		var tag = ShrineTrialData.CODEC.encodeStart(NbtOps.INSTANCE, source).getOrThrow();
		return ShrineTrialData.CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow();
	}

	private static ShrineTrialData.Site place(GameTestHelper helper, ShrineMasters master) {
		for (int x = 0; x <= 8; x++) {
			for (int z = 0; z <= 8; z++) helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
		}
		var level = helper.getLevel();
		var spawn = helper.absolutePos(new BlockPos(4, 1, 4));
		var rewardLocal = new BlockPos(4, 1, 1);
		helper.setBlock(rewardLocal, Blocks.CHEST);
		var reward = helper.absolutePos(rewardLocal);
		ShrineTrials.placeDemoSite(level, spawn, spawn, reward, master.id());
		return new ShrineTrialData.Site(level, spawn);
	}

	private static TestUtil.Connected connect(GameTestHelper helper, Vec3 point) {
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		player.setGameMode(GameType.SURVIVAL);
		player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
		player.setInvulnerableTime(0);
		player.damageCooldownTime = 0;
		player.setNoGravity(true);
		stopAt(player, point);
		return connection;
	}

	private static void ironArmor(ServerPlayer player) {
		player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
		player.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
		player.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.IRON_LEGGINGS));
		player.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS));
		player.doTick();
		player.getFoodData().setSaturation(0);
	}

	private static void assertIronDamage(GameTestHelper helper, ServerPlayer player, float baseline, float expected, String message) {
		helper.assertValueEqual(player.getArmorValue(), 15, "the unenchanted iron set provides 15 armor");
		float measured = baseline - player.getHealth();
		helper.assertTrue(Math.abs(measured - expected) < .02F, message + " (expected " + expected + ", measured " + measured + ")");
	}

	private static void stopAt(ServerPlayer player, Vec3 point) {
		player.snapTo(point);
		player.setDeltaMovement(Vec3.ZERO);
		player.resetFallDistance();
	}

	private static DryWindSpirit spirit(GameTestHelper helper, ShrineTrialData.Site scene) {
		var level = helper.getLevel();
		var attempt = ShrineTrialData.get(level).attempt(scene).orElse(null);
		helper.assertTrue(attempt != null, "the water shrine has an active spirit");
		var spirit = level.getEntity(attempt.boss());
		helper.assertTrue(spirit instanceof DryWindSpirit, "the spirit is loaded");
		return (DryWindSpirit) spirit;
	}

	private static void assertPhase(GameTestHelper helper, ShrineTrialData.Site scene, DryWindSpirit.Phase phase) {
		helper.assertValueEqual(spirit(helper, scene).phase(), phase, "the spirit reaches " + phase);
	}
}
