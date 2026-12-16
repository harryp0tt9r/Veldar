package dev.veldar.test;

import net.minecraft.core.BlockPos;
import net.minecraft.commands.arguments.EntityAnchorArgument.Anchor;
import net.minecraft.core.GlobalPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.channel.Flare;
import dev.veldar.channel.PersonalAnchor;
import dev.veldar.combat.CombatClock;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.data.HearthData;
import dev.veldar.item.VeldarComponents;
import dev.veldar.mana.ManaService;
import dev.veldar.master.MasterService;
import dev.veldar.petrel.BeatenPath;
import dev.veldar.petrel.Waymarks;
import dev.veldar.power.DispatchReport;
import dev.veldar.power.KeyPressHandler;
import dev.veldar.power.PowerKey;
import dev.veldar.power.PowerContext;
import dev.veldar.power.Powers;
import dev.veldar.sign.SignService;

public class StageEightMovementGameTest {
	@GameTest
	public void relayRequiresPublishedRoadAndConsumesItsStock(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			ServerPlayer player = ManaTestUtil.survivor(helper);
			var relay = TestUtil.id("relay");
			player.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", player.nameAndId(), 3));
			try {
				stand(helper, player, 1);
				full(player);
				helper.assertFalse(press(player, PowerKey.H).fired().contains(relay), "no road");
				helper.assertTrue(press(player, PowerKey.Z).fired().contains(Waymarks.POWER), "Z starts Waymarks");
				helper.assertFalse(press(player, PowerKey.H).fired().contains(relay), "starting in place does not publish a road");
				stand(helper, player, 2);
				Waymarks.moved(player);
				full(player);
				helper.assertTrue(press(player, PowerKey.H).fired().contains(relay), "one solo boost on published road");
				helper.assertTrue(SignService.has(player, relay), "boost sign");
				CooldownService.resetAll(player);
				helper.assertFalse(press(player, PowerKey.H).fired().contains(relay), "cooldown reset does not refill the road");
				stand(helper, player, 4);
				helper.assertFalse(press(player, PowerKey.H).fired().contains(relay), "leaving does not refill the road");
				full(player);
				helper.assertTrue(press(player, PowerKey.Z).fired().contains(Waymarks.POWER), "pay again for a new run");
				helper.assertFalse(press(player, PowerKey.H).fired().contains(relay), "that run has not published a road yet");
				stand(helper, player, 5);
				Waymarks.moved(player);
				full(player);
				helper.assertTrue(press(player, PowerKey.H).fired().contains(relay), "the first new cell replenishes the stock once");
			} finally {
				Waymarks.removeRoad(player.getUUID());
				ManaTestUtil.done(player);
			}
		}, "storm_petrel");
		helper.succeed();
	}

	@GameTest
	public void allyRelayRefusesCombatAndEndsWhenTheWearerRemovesLeggings(GameTestHelper helper) {
		allyRelay(helper, false);
	}

	@GameTest
	public void allyRelayEndsWhenTeamsBecomeOpposed(GameTestHelper helper) {
		allyRelay(helper, true);
	}

	private static void allyRelay(GameTestHelper helper, boolean changeTeams) {
		TestUtil.withMasters(helper, () -> {
			var relay = TestUtil.id("relay");
			var wearer = ObeliskTestUtil.survivor(helper, 1.5, 2, 2.5);
			var guest = ObeliskTestUtil.survivor(helper, 2.5, 2, 4.5);
			ServerPlayer owner = wearer.player();
			ServerPlayer ally = guest.player();
			try {
				owner.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", owner.nameAndId(), 3));
				stand(helper, owner, 1);
				full(owner);
				helper.assertTrue(press(owner, PowerKey.Z).fired().contains(Waymarks.POWER), "Z starts the owner's paid run");
				stand(helper, owner, 2);
				Waymarks.moved(owner);
				owner.lookAt(Anchor.EYES, ally.getEyePosition());
				full(owner);
				CombatClock.start(ally);
				int reserve = ManaService.centi(owner);
				helper.assertFalse(press(owner, PowerKey.H).fired().contains(relay), "an ally on combat clock cannot receive the bonus");
				helper.assertValueEqual(ManaService.centi(owner), reserve, Component.literal("no charge for combat refusal"));
				CombatClock.clear(ally);
				double before = ally.getAttributeValue(Attributes.MOVEMENT_SPEED);
				helper.assertTrue(press(owner, PowerKey.H).fired().contains(relay), "H transfers the road's stock to the aimed ally");
				helper.assertTrue(ally.getAttributeValue(Attributes.MOVEMENT_SPEED) > before && SignService.has(ally, relay),
					"the ally standing outside the road receives a speed modifier and the sign");
				var board = owner.level().getScoreboard();
				var home = changeTeams ? board.addPlayerTeam(owner.getPlainTextName()) : null;
				var away = changeTeams ? board.addPlayerTeam(ally.getPlainTextName()) : null;
				if (changeTeams) {
					board.addPlayerToTeam(owner.getScoreboardName(), home);
					board.addPlayerToTeam(ally.getScoreboardName(), away);
				} else {
					owner.setItemSlot(EquipmentSlot.LEGS, ItemStack.EMPTY);
				}
				BeatenPath.pass(ally);
				helper.assertValueEqual(ally.getAttributeValue(Attributes.MOVEMENT_SPEED), before, Component.literal("the invalid transfer stops affecting speed"));
				helper.runAfterDelay(12, () -> {
					try {
						helper.assertFalse(SignService.has(ally, relay), "loss of eligibility ends the transfer sign");
						helper.assertValueEqual(ally.getAttributeValue(Attributes.MOVEMENT_SPEED), before, Component.literal("speed returns to normal"));
					} finally {
						if (changeTeams) {
							board.removePlayerTeam(home);
							board.removePlayerTeam(away);
						}
						closeRelay(wearer, guest);
					}
					helper.succeed();
				});
			} catch (RuntimeException | Error failure) {
				closeRelay(wearer, guest);
				throw failure;
			}
		}, "storm_petrel");
	}

	@GameTest(maxTicks = 180)
	public void soloFlareChecksAnAnchorAfterItsChunkUnloads(GameTestHelper helper) {
		var level = helper.getLevel();
		BlockPos anchor = new BlockPos(1_780_008, 210, 1_780_008);
		level.setBlockAndUpdate(anchor, VeldarBlocks.LAST_HEARTH.defaultBlockState());
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertFalse(level.hasChunkAt(anchor), "the anchor's chunk is still unloading"))
			.thenExecute(() -> TestUtil.withMasters(helper, () -> {
				ServerPlayer player = ManaTestUtil.survivor(helper);
				try {
					Vec3 feet = Vec3.atBottomCenterOf(anchor.west(600));
					player.snapTo(feet.x, feet.y, feet.z);
					ItemStack lodestar = TestUtil.master(helper, "lodestar", player.nameAndId(), 3);
					player.setItemSlot(EquipmentSlot.MAINHAND, lodestar);
					helper.assertTrue(MasterService.promote(level.getServer(), PersonalAnchor.LODESTAR, PersonalAnchor.TUNING,
						MasterService.PromoteSource.ADMIN, false).changed(), "the Lodestar has its anchor tuning");
					HearthData.get(level.getServer()).register(new PersonalAnchor.Binding(player.getUUID(), GlobalPos.of(level.dimension(), anchor)));
					lodestar.set(VeldarComponents.PERSONAL_ANCHOR, new PersonalAnchor.Binding(player.getUUID(), GlobalPos.of(level.dimension(), anchor)));
					full(player);
					CooldownService.start(PowerContext.of(player, lodestar, Powers.grant(lodestar, TestUtil.id("hearth_path")).orElseThrow()));
					helper.assertTrue(press(player, PowerKey.H).fired().contains(Flare.POWER), "a tallied anchor guides even from outside its loaded area");
					helper.assertTrue(SignService.has(player, Flare.POWER.withSuffix("_anchor")), "the wearer receives the bearing");
				} finally {
					HearthData.get(level.getServer()).forget(player.getUUID());
					ManaTestUtil.done(player);
				}
			}, "lodestar"))
			.thenSucceed();
	}

	private static void closeRelay(TestUtil.Connected owner, TestUtil.Connected ally) {
		Waymarks.removeRoad(owner.player().getUUID());
		ally.leave();
		owner.leave();
	}

	@GameTest
	public void flareAlarmReplacesTheDirectionsFromItsPreviousGather(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var call = ObeliskTestUtil.survivor(helper, 1.5, 2, 1.5);
			var guest = ObeliskTestUtil.survivor(helper, 3.5, 2, 1.5);
			ServerPlayer caller = call.player();
			ServerPlayer ally = guest.player();
			var gather = Flare.POWER.withSuffix("_gather");
			var alarm = Flare.POWER.withSuffix("_alarm");
			try {
				caller.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "lodestar", caller.nameAndId(), 3));
				full(caller);
				helper.assertTrue(press(caller, PowerKey.H).fired().contains(Flare.POWER), "H sends a gathering call");
				helper.assertTrue(SignService.has(ally, gather), "an ally gets the bearing of the gathering call");
				CooldownService.resetAll(caller);
				caller.setShiftKeyDown(true);
				full(caller);
				helper.assertTrue(press(caller, PowerKey.H).fired().contains(Flare.POWER), "crouching sends a distinct alarm");
				helper.assertTrue(SignService.has(ally, alarm) && !SignService.has(ally, gather), "alarm clears the caller's prior bearing");
			} finally {
				guest.leave();
				call.leave();
			}
		}, "lodestar");
		helper.succeed();
	}

	@GameTest
	public void soloFlareRequiresLoadedPersonalAnchorButIgnoresTransferCooldown(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			ServerPlayer player = ManaTestUtil.survivor(helper);
			ItemStack star = TestUtil.master(helper, "lodestar", player.nameAndId(), 3);
			player.setItemSlot(EquipmentSlot.MAINHAND, star);
			// Other GameTests may retain connected survivors until their next server tick.
			BlockPos anchor = new BlockPos(1_740_008, 180, 1_740_008);
			try {
				helper.getLevel().setBlockAndUpdate(anchor, Blocks.AIR.defaultBlockState());
				Vec3 feet = Vec3.atBottomCenterOf(anchor.west(3));
				player.snapTo(feet.x, feet.y, feet.z);
				full(player);
				helper.assertFalse(press(player, PowerKey.H).fired().contains(Flare.POWER), "no anchor for solo");
				helper.assertTrue(MasterService.promote(player.level().getServer(), PersonalAnchor.LODESTAR, PersonalAnchor.TUNING,
					MasterService.PromoteSource.ADMIN, false).changed(), "personal anchor tuning");
				var data = HearthData.get(player.level().getServer());
				data.register(new PersonalAnchor.Binding(player.getUUID(), GlobalPos.of(Level.NETHER, anchor)));
				star.set(VeldarComponents.PERSONAL_ANCHOR, new PersonalAnchor.Binding(player.getUUID(), GlobalPos.of(Level.NETHER, anchor)));
				helper.assertFalse(press(player, PowerKey.H).fired().contains(Flare.POWER), "wrong dimension");
				data.register(new PersonalAnchor.Binding(player.getUUID(), GlobalPos.of(player.level().dimension(), anchor)));
				star.set(VeldarComponents.PERSONAL_ANCHOR, new PersonalAnchor.Binding(player.getUUID(), GlobalPos.of(player.level().dimension(), anchor)));
				helper.assertFalse(press(player, PowerKey.H).fired().contains(Flare.POWER), "broken anchor");
				helper.getLevel().setBlockAndUpdate(anchor, VeldarBlocks.LAST_HEARTH.defaultBlockState());
				CooldownService.start(PowerContext.of(player, star, Powers.grant(star, TestUtil.id("hearth_path")).orElseThrow()));
				helper.assertTrue(press(player, PowerKey.H).fired().contains(Flare.POWER), "separate from transfer");
				helper.assertTrue(SignService.has(player, TestUtil.id("flare_anchor")), "direction sign");
			} finally {
				helper.getLevel().setBlockAndUpdate(anchor, Blocks.AIR.defaultBlockState());
				HearthData.get(player.level().getServer()).forget(player.getUUID());
				ManaTestUtil.done(player);
			}
		}, "lodestar");
		helper.succeed();
	}

	private static DispatchReport press(ServerPlayer player, PowerKey key) {
		return KeyPressHandler.handle(player, key);
	}

	private static void full(ServerPlayer player) {
		ChillTestUtil.credits(player, 40);
		ManaService.fill(player);
	}

	private static void stand(GameTestHelper helper, ServerPlayer player, int x) {
		BlockPos at = helper.absolutePos(new BlockPos(x, 1, 2));
		helper.getLevel().setBlockAndUpdate(at, Blocks.STONE.defaultBlockState());
		Vec3 feet = Vec3.atBottomCenterOf(at.above());
		player.snapTo(feet.x, feet.y, feet.z);
		player.setOnGround(true);
	}
}
