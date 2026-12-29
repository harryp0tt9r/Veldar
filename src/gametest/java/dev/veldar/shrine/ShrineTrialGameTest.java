package dev.veldar.shrine;

import java.util.EnumSet;
import java.util.Optional;
import java.util.UUID;

import dev.veldar.master.Masters;
import dev.veldar.test.TestUtil;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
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
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

public final class ShrineTrialGameTest {
	private static final BlockPos START = new BlockPos(1, 1, 1);
	private static final BlockPos SPAWN = new BlockPos(3, 1, 3);
	private static final BlockPos REWARD = new BlockPos(3, 1, 1);

	private record Scene(ShrineStarter.Anchor anchor, ChestBlockEntity chest, ShrineTrialData.Site site) {
	}

	@GameTest(padding = 16)
	public void pairCanWinAndOpenOnlyOnceIncludingAfterReload(GameTestHelper helper) {
		var scene = place(helper);
		var first = TestUtil.connect(helper);
		var second = TestUtil.connect(helper);
		try {
			equip(first.player());
			equip(second.player());
			var level = helper.getLevel();
			helper.assertValueEqual(interact(first.player(), scene.chest()), InteractionResult.FAIL, "early chest stays shut");
			helper.assertTrue(ShrineTrials.activate(first.player(), scene.anchor()), "first player starts the trial");
			helper.assertFalse(ShrineTrials.activate(second.player(), scene.anchor()), "second player cannot start another boss");
			var boss = boss(helper, scene);
			helper.assertValueEqual(boss.getMaxHealth(), 56.0F, "health accounts for the two nearby players");
			var liveOnDisk = saved(helper);
			helper.assertValueEqual(liveOnDisk.attempt(scene.site()).orElseThrow().boss(), boss.getUUID(), "active UUID survives serialization");
			boss.hurtServer(level, level.damageSources().playerAttack(first.player()), 12);
			var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
			helper.assertTrue(boss.save(output), "boss can persist with its chunk");
			var tag = output.buildResult();
			var currentHealth = boss.getHealth();
			boss.setRemoved(Entity.RemovalReason.UNLOADED_TO_CHUNK);
			helper.assertFalse(ShrineTrials.activate(second.player(), scene.anchor()), "missing UUID is held during the load grace");
			var loadedBoss = (Mob) EntityType.loadEntityRecursive(boss.getType(), tag, level, EntitySpawnReason.LOAD, entity -> entity);
			helper.assertTrue(loadedBoss != null && level.addFreshEntity(loadedBoss), "persisted boss joins the level");
			helper.assertValueEqual(loadedBoss.getUUID(), boss.getUUID(), "restored boss keeps its persisted UUID");
			helper.assertValueEqual(loadedBoss.getHealth(), currentHealth, "restored boss keeps the pair's battle progress");
			helper.assertFalse(ShrineTrials.activate(second.player(), scene.anchor()), "restored boss blocks duplicate activation");
			hitUntilDead(helper, second.player(), loadedBoss);
			helper.assertTrue(ShrineTrials.completed(level, scene.anchor().getBlockPos()), "player kill unlocks the shrine");
			helper.assertFalse(ShrineTrials.activate(first.player(), scene.anchor()), "completed trial cannot create another boss");
			helper.assertValueEqual(interact(first.player(), scene.chest()), InteractionResult.PASS, "first player reaches vanilla chest");
			helper.assertValueEqual(interact(second.player(), scene.chest()), InteractionResult.PASS, "second player reaches the same inventory");
			helper.assertValueEqual(count(scene.chest()), 1, "two opens supply one imprint");
			var stack = scene.chest().removeItem(0, 1);
			var master = MasterImprint.master(stack).orElseThrow();
			var victoryOnDisk = saved(helper);
			helper.assertTrue(victoryOnDisk.attempt(scene.site()).isEmpty(), "victory clears the active UUID");
			helper.assertValueEqual(victoryOnDisk.imprint(scene.site()).orElseThrow(), master.id(), "chosen master survives serialization");

			var diskChest = scene.chest().saveWithFullMetadata(level.registryAccess());
			var loaded = (ChestBlockEntity) BlockEntity.loadStatic(scene.chest().getBlockPos(), scene.chest().getBlockState(),
				diskChest, level.registryAccess());
			helper.assertTrue(loaded != null, "reward chest deserializes");
			level.setBlockEntity(loaded);
			interact(second.player(), loaded);
			helper.assertValueEqual(count(loaded), 0, "persisted chest receipt prevents a refill");
			helper.succeed();
		} finally {
			first.leave();
			second.leave();
		}
	}

	@GameTest(padding = 16)
	public void soloLossAllowsRetryAndOnlyPlayerVictoryRewards(GameTestHelper helper) {
		var scene = place(helper);
		var first = TestUtil.connect(helper);
		try {
			equip(first.player());
			helper.assertTrue(ShrineTrials.activate(first.player(), scene.anchor()), "solo player starts the trial");
			var level = helper.getLevel();
			var boss = boss(helper, scene);
			helper.assertValueEqual(boss.getMaxHealth(), 42.0F, "solo health matches the one-player encounter");
			UUID oldId = boss.getUUID();
			boss.hurtServer(level, level.damageSources().genericKill(), 1000);
			helper.assertFalse(ShrineTrials.completed(level, scene.anchor().getBlockPos()), "environmental death does not win");
			helper.assertTrue(ShrineTrials.activate(first.player(), scene.anchor()), "unfinished trial can begin again");
			var replacement = boss(helper, scene);
			helper.assertFalse(oldId.equals(replacement.getUUID()), "retry starts a fresh attempt");
			hitUntilDead(helper, first.player(), replacement);
			interact(first.player(), scene.chest());
			helper.assertValueEqual(count(scene.chest()), 1, "solo retry yields the one reward");
			helper.succeed();
		} finally {
			first.leave();
		}
	}

	@GameTest(padding = 16)
	public void ongoingFireCreditsTheRecentPlayerHit(GameTestHelper helper) {
		var scene = place(helper);
		var connection = TestUtil.connect(helper);
		try {
			var player = connection.player();
			equip(player);
			helper.assertTrue(ShrineTrials.activate(player, scene.anchor()), "player starts the trial");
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
	}

	@GameTest(padding = 16)
	public void tameWolfCreditsItsPlayerOwner(GameTestHelper helper) {
		var scene = place(helper);
		var connection = TestUtil.connect(helper);
		try {
			var player = connection.player();
			equip(player);
			helper.assertTrue(ShrineTrials.activate(player, scene.anchor()), "owner starts the trial");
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
	}

	@GameTest(padding = 16, maxTicks = 220)
	public void lossWhenNobodyRemainsOpensRetry(GameTestHelper helper) {
		var scene = place(helper);
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		try {
			equip(player);
			helper.assertTrue(ShrineTrials.activate(player, scene.anchor()), "player starts before being defeated");
			var boss = boss(helper, scene);
			player.hurtServer(player.level(), player.level().damageSources().mobAttack(boss), 200);
			helper.assertFalse(player.isAlive(), "player is defeated by the master");
		} finally {
			connection.leave();
		}
		helper.runAfterDelay(170, () -> {
			var retry = TestUtil.connect(helper);
			try {
				equip(retry.player());
				helper.assertTrue(ShrineTrialData.get(helper.getLevel()).attempt(scene.site()).isEmpty(), "vacant arena retires its boss");
				helper.assertFalse(ShrineTrials.completed(helper.getLevel(), scene.anchor().getBlockPos()), "player defeat leaves no reward");
				helper.assertTrue(ShrineTrials.activate(retry.player(), scene.anchor()), "new survivor can restart the trial");
				hitUntilDead(helper, retry.player(), boss(helper, scene));
				helper.succeed();
			} finally {
				retry.leave();
			}
		});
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
	public void combatPatternsAndImprintsCoverTheMasterCatalogue(GameTestHelper helper) {
		var patterns = EnumSet.noneOf(ShrineTrials.Pattern.class);
		var registries = helper.getLevel().registryAccess();
		var nbt = registries.createSerializationContext(NbtOps.INSTANCE);
		for (var master : Masters.all()) {
			patterns.add(ShrineTrials.Pattern.forMaster(master.id()));
			var stack = MasterImprint.create(master.id());
			var saved = ItemStack.CODEC.encodeStart(nbt, stack).getOrThrow();
			var loaded = ItemStack.CODEC.parse(nbt, saved).getOrThrow();
			helper.assertValueEqual(MasterImprint.master(loaded), Optional.of(master), "canonical master id persists with the item");
		}
		helper.assertValueEqual(Masters.all().size(), 10, "ten current masters");
		helper.assertValueEqual(patterns.size(), 3, "three combat patterns are reachable");
		helper.succeed();
	}

	private static Scene place(GameTestHelper helper) {
		helper.setBlock(START, ShrineTrials.STARTER);
		helper.setBlock(REWARD, Blocks.CHEST);
		var level = helper.getLevel();
		var start = helper.absolutePos(START);
		var reward = helper.absolutePos(REWARD);
		var anchor = (ShrineStarter.Anchor) level.getBlockEntity(start);
		var chest = (ChestBlockEntity) level.getBlockEntity(reward);
		ShrineTrials.linkStarter(anchor, helper.absolutePos(SPAWN), reward);
		ShrineTrials.linkReward(chest, start);
		return new Scene(anchor, chest, new ShrineTrialData.Site(level, start));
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

	private static Mob boss(GameTestHelper helper, Scene scene) {
		var level = helper.getLevel();
		var uuid = ShrineTrialData.get(level).attempt(scene.site()).orElseThrow().boss();
		return (Mob) level.getEntity(uuid);
	}

	private static void hitUntilDead(GameTestHelper helper, ServerPlayer player, Mob boss) {
		var level = player.level();
		for (int i = 0; i < 16 && boss.isAlive(); i++) {
			boss.setInvulnerableTime(0);
			boss.damageCooldownTime = 0;
			boss.hurtServer(level, level.damageSources().playerAttack(player), 6);
		}
		helper.assertFalse(boss.isAlive(), "vanilla sword damage can defeat the Risen Master");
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
