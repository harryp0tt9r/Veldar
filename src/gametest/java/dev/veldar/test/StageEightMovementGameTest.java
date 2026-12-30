package dev.veldar.test;

import net.minecraft.core.BlockPos;
import net.minecraft.commands.arguments.EntityAnchorArgument.Anchor;
import net.minecraft.core.GlobalPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.resources.Identifier;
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
import dev.veldar.fx.Mote;
import dev.veldar.fx.VeldarSound;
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
import dev.veldar.sign.SignService;
import dev.veldar.trail.TrailMemory;

public class StageEightMovementGameTest {
	@GameTest
	public void relayRequiresPublishedRoadAndConsumesItsStock(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			ServerPlayer player = ManaTestUtil.survivor(helper);
			var relay = TestUtil.id("relay");
			player.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", player.nameAndId(), 3));
			try {
				tune(helper, "storm_petrel", "relay_ally_duration");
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
				helper.assertTrue(SignService.signs(player).stream().anyMatch(sign -> sign.id().equals(relay) && sign.total() == 100),
					"the tuned solo repeat still lasts five seconds");
				helper.assertFalse(press(player, PowerKey.H).fired().contains(relay), "doubled input does not replenish the road stock");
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

	@GameTest
	public void allyRelayDurationFollowsTheOriginalInstance(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var wearer = ObeliskTestUtil.survivor(helper, 1.5, 2, 2.5);
			ServerPlayer owner = wearer.player();
			var def = TestUtil.def("storm_petrel");
			var server = helper.getLevel().getServer();
			var registry = TestUtil.registry(helper);
			var untuned = MasterService.issueAdditional(server, def, owner.nameAndId(), 3);
			try {
				ItemStack revoked = TestUtil.master(helper, def.path(), owner.nameAndId(), 3);
				owner.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, def.path(), owner.nameAndId(), 3));
				tune(helper, def.path(), "relay_ally_duration");
				checkRelayDuration(helper, owner, 2400);
				owner.setItemSlot(EquipmentSlot.LEGS, TestUtil.roundTripNbt(helper, untuned.stack()));
				checkRelayDuration(helper, owner, 1200);

				owner.setItemSlot(EquipmentSlot.LEGS, TestUtil.roundTripNbt(helper, revoked));
				stand(helper, owner, 1);
				full(owner);
				helper.assertFalse(press(owner, PowerKey.Z).fired().contains(Waymarks.POWER), "revoked issuance cannot start a road");
				helper.assertFalse(owner.getItemBySlot(EquipmentSlot.LEGS).has(VeldarComponents.OPAL), "revoked issuance has no Opal");
			} finally {
				registry.discardAdditional(def.id(), untuned.entry().instance());
				wearer.leave();
			}
		}, "storm_petrel");
		helper.succeed();
	}

	private static void checkRelayDuration(GameTestHelper helper, ServerPlayer owner, int ticks) {
		var guest = ObeliskTestUtil.survivor(helper, 2.5, 2, 4.5);
		ServerPlayer ally = guest.player();
		var relay = TestUtil.id("relay");
		long now = helper.getLevel().getServer().getTickCount();
		var clock = TrailMemory.setClock(server -> now);
		try {
			stand(helper, owner, 1);
			full(owner);
			helper.assertTrue(press(owner, PowerKey.Z).fired().contains(Waymarks.POWER), "the owner's road begins");
			stand(helper, owner, 2);
			Waymarks.moved(owner);
			owner.lookAt(Anchor.EYES, ally.getEyePosition());
			full(owner);
			double before = ally.getAttributeValue(Attributes.MOVEMENT_SPEED);
			helper.assertTrue(press(owner, PowerKey.H).fired().contains(relay), "the road transfers its boost");
			helper.assertTrue(SignService.signs(ally).stream().anyMatch(sign -> sign.id().equals(relay) && sign.total() == ticks),
				"the recipient sees the exact transfer duration");
			helper.assertTrue(SignService.signs(owner).stream().anyMatch(sign -> sign.id().equals(relay) && sign.total() == 400),
				"the owner's sacrifice still lasts twenty seconds");
			TrailMemory.setClock(server -> now + ticks - 1);
			BeatenPath.pass(ally);
			helper.assertTrue(ally.getAttributeValue(Attributes.MOVEMENT_SPEED) > before, "the boost is still active on its last tick");
			TrailMemory.setClock(server -> now + ticks);
			BeatenPath.pass(ally);
			helper.assertValueEqual(ally.getAttributeValue(Attributes.MOVEMENT_SPEED), before, "the boost expires at the exact boundary");
		} finally {
			TrailMemory.setClock(clock);
			Waymarks.removeRoad(owner.getUUID());
			guest.leave();
		}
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
				if (!changeTeams) tune(helper, "storm_petrel", "relay_ally_duration");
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
					helper.assertTrue(press(player, PowerKey.H).fired().contains(Flare.POWER), "a tallied anchor guides even from outside its loaded area");
					helper.assertTrue(SignService.has(player, Flare.POWER.withSuffix("_anchor")), "the wearer receives the bearing");
				} finally {
					HearthData.get(level.getServer()).forget(GlobalPos.of(level.dimension(), anchor));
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
	public void flareGatherRadiusFollowsTheOriginalInstanceAndKeepsSoundLocal(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var call = ObeliskTestUtil.survivor(helper, 1.5, 2, 1.5);
			ServerPlayer caller = call.player();
			var gather = Flare.POWER.withSuffix("_gather");
			caller.snapTo(1_750_000.5, 180, 1_750_000.5);
			try {
				ItemStack old = TestUtil.roundTripNbt(helper, TestUtil.master(helper, "lodestar", caller.nameAndId(), 3));
				caller.setItemSlot(EquipmentSlot.MAINHAND,
					TestUtil.roundTripNbt(helper, TestUtil.master(helper, "lodestar", caller.nameAndId(), 3)));
				checkFlareRecipient(helper, caller, 192, true, true, gather);
				checkFlareRecipient(helper, caller, 192.125, false, false, gather);
				tune(helper, "lodestar", "flare_gather_reach");
				checkFlareRecipient(helper, caller, 192, true, true, gather);
				checkFlareRecipient(helper, caller, 288, true, false, gather);
				checkFlareRecipient(helper, caller, 288.125, false, false, gather);
				caller.setShiftKeyDown(true);
				checkFlareRecipient(helper, caller, 288, false, false, gather);
				checkFlareRecipient(helper, caller, 192, true, true, Flare.POWER.withSuffix("_alarm"));
				caller.setShiftKeyDown(false);
				caller.setItemSlot(EquipmentSlot.MAINHAND, old);
				checkFlareRecipient(helper, caller, 288, false, false, gather);
			} finally {
				call.leave();
			}
		}, "lodestar");
		helper.succeed();
	}

	@GameTest
	public void tunedFlareSendsItsArrowOnlyToAnEligibleDistantAlly(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var call = ObeliskTestUtil.survivor(helper, 1.5, 2, 1.5);
			var guest = ObeliskTestUtil.survivor(helper, 3.5, 2, 1.5);
			ServerPlayer caller = call.player();
			ServerPlayer ally = guest.player();
			caller.snapTo(1_760_000.5, 180, 1_760_000.5);
			ally.snapTo(1_760_288.5, 180, 1_760_000.5);
			var gather = Flare.POWER.withSuffix("_gather");
			var board = caller.level().getScoreboard();
			var home = board.addPlayerTeam(caller.getPlainTextName());
			var away = board.addPlayerTeam(ally.getPlainTextName());
			try {
				caller.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "lodestar", caller.nameAndId(), 3));
				tune(helper, "lodestar", "flare_gather_reach");
				full(caller);
				board.addPlayerToTeam(caller.getScoreboardName(), home);
				board.addPlayerToTeam(ally.getScoreboardName(), away);
				helper.assertFalse(press(caller, PowerKey.H).fired().contains(Flare.POWER), "an opposing player cannot receive a distant call");
				board.removePlayerFromTeam(ally.getScoreboardName(), away);
				CombatClock.start(ally);
				helper.assertFalse(press(caller, PowerKey.H).fired().contains(Flare.POWER), "combat excludes the distant ally from the call");
				helper.assertFalse(SignService.has(ally, gather), "excluded players receive no gathering sign");
				CombatClock.clear(ally);
				guest.sent();
				helper.assertTrue(press(caller, PowerKey.H).fired().contains(Flare.POWER), "the eligible ally receives the distant call");
				helper.runAfterDelay(17, () -> {
					try {
						var sent = guest.sent();
						var particles = TestUtil.Connected.only(sent, ClientboundLevelParticlesPacket.class);
						helper.assertTrue(particles.stream().anyMatch(packet -> packet.particle() instanceof Mote mote
							&& mote.shape() == Mote.Shape.FACET && mote.rgb() == 0xD1A6FF), "the distant ally receives the arrow particles");
						helper.assertTrue(TestUtil.Connected.only(sent, ClientboundSoundPacket.class).stream()
							.noneMatch(packet -> packet.getSound().value().equals(VeldarSound.HEARTH_FLARE.event())), "the distant ally hears no horn");
					} finally {
						guest.leave();
						call.leave();
					}
					helper.succeed();
				});
			} catch (RuntimeException | Error failure) {
				guest.leave();
				call.leave();
				throw failure;
			} finally {
				board.removePlayerTeam(home);
				board.removePlayerTeam(away);
			}
		}, "lodestar");
	}

	private static void checkFlareRecipient(GameTestHelper helper, ServerPlayer caller, double distance, boolean receivesSign,
											boolean hears, Identifier sign) {
		var guest = ObeliskTestUtil.survivor(helper, 3.5, 2, 1.5);
		ServerPlayer ally = guest.player();
		try {
			Vec3 at = caller.position().add(distance, 0, 0);
			ally.snapTo(at.x, at.y, at.z);
			guest.sent();
			full(caller);
			helper.assertValueEqual(press(caller, PowerKey.H).fired().contains(Flare.POWER), receivesSign,
				"the sole eligible listener determines whether the call fires at " + distance);
			helper.assertValueEqual(SignService.has(ally, sign), receivesSign, "recipient sign at " + distance);
			if (caller.isShiftKeyDown()) helper.assertFalse(SignService.has(ally, Flare.POWER.withSuffix("_gather")), "alarm never grants a bearing");
			var notes = TestUtil.Connected.only(guest.sent(), ClientboundSoundPacket.class).stream()
				.filter(packet -> packet.getSound().value().equals(VeldarSound.HEARTH_FLARE.event())).toList();
			helper.assertValueEqual(notes.size(), hears ? 1 : 0, "first horn note at " + distance);
			if (hears) helper.assertValueEqual(notes.getFirst().getVolume(), 12F, "the horn keeps its original volume");
		} finally {
			guest.leave();
		}
	}

	@GameTest
	public void soloFlareIgnoresLegacyTransferCooldownAtLoadedPersonalAnchor(GameTestHelper helper) {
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
				var previous = CooldownService.snapshot();
				try {
					var old = new java.util.HashMap<>(previous);
					old.put(player.getUUID(), new dev.veldar.data.CooldownState(java.util.Map.of(TestUtil.id("hearth_path"),
						player.level().getServer().overworld().getGameTime() + 6000)));
					CooldownService.restore(old);
					helper.assertTrue(press(player, PowerKey.H).fired().contains(Flare.POWER), "bearings ignore a legacy transfer lock");
				} finally {
					CooldownService.restore(previous);
				}
				helper.assertTrue(SignService.has(player, TestUtil.id("flare_anchor")), "direction sign");
			} finally {
				helper.getLevel().setBlockAndUpdate(anchor, Blocks.AIR.defaultBlockState());
				HearthData.get(player.level().getServer()).forget(GlobalPos.of(Level.NETHER, anchor));
				HearthData.get(player.level().getServer()).forget(GlobalPos.of(player.level().dimension(), anchor));
				ManaTestUtil.done(player);
			}
		}, "lodestar");
		helper.succeed();
	}

	private static DispatchReport press(ServerPlayer player, PowerKey key) {
		return KeyPressHandler.handle(player, key);
	}

	private static void tune(GameTestHelper helper, String master, String tuning) {
		helper.assertTrue(MasterService.promote(helper.getLevel().getServer(), TestUtil.id(master), TestUtil.id(tuning),
			MasterService.PromoteSource.ADMIN, false).changed(), "stage III unlocks " + tuning);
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
