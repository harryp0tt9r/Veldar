package dev.veldar.test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.mojang.serialization.JsonOps;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.artifact.Artifacts;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.data.RuntimeState;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.master.MasterService;
import dev.veldar.net.AbilityViewPayload;
import dev.veldar.power.AbilityPreferencesService;
import dev.veldar.power.KeyPressHandler;
import dev.veldar.power.PowerKey;
import dev.veldar.power.PowerPreferences;
import dev.veldar.power.PowerPreferences.Choice;

public class AbilityPreferencesGameTest {
	@GameTest
	public void screenAllowsImmediateClicksAndLimitsFloods(GameTestHelper helper) {
		RuntimeState state = new RuntimeState();
		for (int i = 0; i < 6; i++) helper.assertTrue(state.admitAbilityRequest(10), "opening and immediate edits can share a tick");
		helper.assertFalse(state.admitAbilityRequest(10), "excess requests are dropped");
		helper.assertTrue(state.admitAbilityRequest(11), "next tick restores one request");
		helper.assertFalse(state.admitAbilityRequest(11), "only one request restored");
		helper.succeed();
	}

	@GameTest
	public void validatesChoicesAgainstCurrentEquipmentAndAccess(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			ServerPlayer player = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			ItemStack bow = TestUtil.master(helper, "snake_tongue", player.nameAndId(), 2);
			Choice adder = choice(bow, "adder");
			Choice atonement = choice(bow, "atonement");
			Choice chase = choice(bow, "chase");
			helper.assertTrue(view(player).artifacts().isEmpty(), "empty equipment shows no artifacts");
			helper.assertTrue(view(player).preferences().choices().isEmpty(), "players without a saved choice use automatic order");
			helper.assertTrue(select(player, PowerKey.X, adder).rejected(), "a client cannot choose an absent artifact");

			player.setItemSlot(EquipmentSlot.MAINHAND, bow);
			helper.assertTrue(select(player, PowerKey.H, atonement).rejected(), "locked stages cannot be assigned");
			helper.assertTrue(select(player, PowerKey.X, chase).rejected(), "passives cannot be assigned to a key");
			helper.assertTrue(select(player, PowerKey.Z, adder).rejected(), "a client cannot change a grant's native key");
			helper.assertTrue(select(player, PowerKey.X, new Choice(UUID.randomUUID(), adder.power())).rejected(), "a forged instance is rejected");
			helper.assertFalse(select(player, PowerKey.X, adder).rejected(), "the legal held power can be assigned");

			PowerPreferences original = VeldarAttachments.preferences(player);
			var encoded = PowerPreferences.CODEC.encodeStart(JsonOps.INSTANCE, original).getOrThrow();
			var decoded = PowerPreferences.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow();
			helper.assertValueEqual(decoded, original, Component.literal("saved assignment survives the persistence codec"));
			player.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
			player.setItemSlot(EquipmentSlot.OFFHAND, bow);
			AbilityViewPayload view = view(player);
			helper.assertValueEqual(view.artifacts().getFirst().slot(), EquipmentSlot.OFFHAND, Component.literal("offhand appears in the list"));
			helper.assertTrue(view.artifacts().getFirst().actions().isEmpty(), "second hand has no native grants");
			helper.assertTrue(select(player, PowerKey.X, adder).rejected(), "an old submission after swapping hands is rejected");
			helper.assertTrue(KeyPressHandler.handle(player, PowerKey.X).steps().isEmpty(), "offhand never wins from a saved assignment");
			helper.assertValueEqual(view.preference(PowerKey.X), Optional.of(adder), Component.literal("offhand shows the inactive saved choice"));

			player.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
			player.setItemSlot(EquipmentSlot.MAINHAND, bow);
			MasterService.deny(helper.getLevel().getServer(), TestUtil.id("snake_tongue"), player.getUUID());
			helper.assertTrue(view(player).artifacts().isEmpty(), "the projection excludes a revoked artifact");
			helper.assertTrue(select(player, PowerKey.X, adder).rejected(), "after revocation the server rejects the same selection");
			helper.assertTrue(KeyPressHandler.handle(player, PowerKey.X).fired().isEmpty(), "revocation takes effect on the next press");
			AbilityPreferencesService.request(player, PowerKey.X, Optional.empty());
			helper.assertTrue(VeldarAttachments.preferences(player).choices().isEmpty(), "automatic order removes the saved choice");
		}, "snake_tongue");
		helper.succeed();
	}

	@GameTest
	public void prefersOneThenUsesTheExistingWalk(GameTestHelper helper) {
		TestUtil.withStub(TestUtil.id("candle"), () -> TestUtil.withStub(TestUtil.id("patrol"), () ->
			TestUtil.withFreePowers(() -> TestUtil.withMasters(helper, () -> {
				ServerPlayer player = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
				try {
					ItemStack bow = TestUtil.master(helper, "snake_tongue", player.nameAndId(), 3);
					ItemStack helmet = TestUtil.master(helper, "night_hag", player.nameAndId(), 3);
					player.setItemSlot(EquipmentSlot.MAINHAND, bow);
					player.setItemSlot(EquipmentSlot.HEAD, helmet);
					helper.assertValueEqual(KeyPressHandler.handle(player, PowerKey.H).fired(), List.of(TestUtil.id("atonement")),
						Component.literal("H still chooses the main hand by default"));

					select(player, PowerKey.H, choice(helmet, "candle"));
					helper.assertValueEqual(KeyPressHandler.handle(player, PowerKey.H).fired(), List.of(TestUtil.id("candle")),
						Component.literal("H prefers the chosen armor grant"));
					MasterService.deny(helper.getLevel().getServer(), TestUtil.id("night_hag"), player.getUUID());
					helper.assertValueEqual(KeyPressHandler.handle(player, PowerKey.H).fired(), List.of(TestUtil.id("atonement")),
						Component.literal("H falls back when the preference loses access"));

					MasterService.allow(helper.getLevel().getServer(), TestUtil.id("night_hag"), player.nameAndId());
					select(player, PowerKey.X, choice(helmet, "patrol"));
					var press = KeyPressHandler.handle(player, PowerKey.X);
					helper.assertTrue(press.steps().stream().anyMatch(step -> step.power().equals(TestUtil.id("adder"))),
						"the armor preference's empty-hand requirement still applies and X falls back to the bow");
					var held = KeyPressHandler.handleHeld(player, TestUtil.id("adder"));
					helper.assertTrue(held.steps().stream().allMatch(step -> step.power().equals(TestUtil.id("adder")))
						&& !held.steps().isEmpty(), "held use follows its own main-hand route");
				} finally {
					CooldownService.resetAll(player);
					ManaTestUtil.done(player);
				}
			}, "snake_tongue", "night_hag"))));
		helper.succeed();
	}

	@GameTest
	public void zPreferenceKeepsTwoFiresAndFallsBackOnRemoval(GameTestHelper helper) {
		TestUtil.withStub(TestUtil.id("bulwark"), () -> TestUtil.withStub(TestUtil.id("waymarks"), () ->
			TestUtil.withFreePowers(() -> TestUtil.withMasters(helper, () -> {
				ServerPlayer player = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
				try {
					player.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", player.nameAndId(), 2));
					player.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", player.nameAndId(), 2));
					ItemStack boots = TestUtil.master(helper, "storm_petrel", player.nameAndId(), 2);
					player.setItemSlot(EquipmentSlot.LEGS, boots);
					select(player, PowerKey.Z, choice(boots, "waymarks"));
					helper.assertValueEqual(KeyPressHandler.handle(player, PowerKey.Z).fired(),
						List.of(TestUtil.id("waymarks"), TestUtil.id("wicket")), Component.literal("preferred Z runs first and leaves one use"));
					CooldownService.resetAll(player);
					player.setItemSlot(EquipmentSlot.LEGS, ItemStack.EMPTY);
					helper.assertValueEqual(KeyPressHandler.handle(player, PowerKey.Z).fired(),
						List.of(TestUtil.id("wicket"), TestUtil.id("bulwark")), Component.literal("stale preferences retain default order"));
				} finally {
					CooldownService.resetAll(player);
					ManaTestUtil.done(player);
				}
			}, "night_hag", "iron_heart", "storm_petrel"))));
		helper.succeed();
	}

	private static AbilityViewPayload view(ServerPlayer player) {
		return AbilityPreferencesService.request(player, PowerKey.NONE, Optional.empty());
	}

	private static AbilityViewPayload select(ServerPlayer player, PowerKey key, Choice choice) {
		return AbilityPreferencesService.request(player, key, Optional.of(choice));
	}

	private static Choice choice(ItemStack stack, String power) {
		return new Choice(Artifacts.data(stack).instance(), TestUtil.id(power));
	}
}
