package dev.veldar.test;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.EntityProcessor;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.Vec3;

import dev.veldar.chase.Atonement;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.mana.ManaService;
import dev.veldar.power.DispatchReport.Outcome;
import dev.veldar.power.EffectResult;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerDispatcher;
import dev.veldar.power.PowerEffect;
import dev.veldar.power.PowerEffects;
import dev.veldar.power.PowerKey;
import dev.veldar.sensitive.SensitiveKind;
import dev.veldar.sensitive.SensitiveMob;
import dev.veldar.sensitive.SensitivePulses;
import dev.veldar.windfall.Berserk;

public final class SensitiveMobGameTest {
	@GameTest
	public void onlyCommittedActivePowerAlertsFaceless(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var first = TestUtil.connect(helper);
			var second = TestUtil.connect(helper);
			ServerPlayer caster = first.player();
			ServerPlayer bystander = second.player();
			SensitiveMob faceless = spawn(helper, SensitiveKind.FACELESS, new Vec3(3.5, 1, 2.5));
			SensitiveMob distant = spawn(helper, SensitiveKind.LOST, new Vec3(1.5, 13, 2.5));
			try {
				prepare(helper, caster, new Vec3(1.5, 1, 2.5));
				place(helper, bystander, new Vec3(3.5, 1, 4.5));
				first.sent();
				second.sent();

				helper.assertTrue(ManaService.spend(caster, 100, Atonement.POWER), "passive expenditure debited Ether");
				helper.assertTrue(faceless.reactionTicks() == 0, "passive expenditure is silent");
				press(helper, caster, PowerKey.H, Outcome.REFUSED);
				helper.assertTrue(faceless.reactionTicks() == 0, "an unsuccessful active power is silent");
				TestUtil.withStub(Berserk.POWER, () -> press(helper, caster, PowerKey.X, Outcome.FIRED));
				helper.assertTrue(faceless.reactionTicks() == 0, "a placeholder is silent even when the dispatcher returns FIRED");
				CooldownService.resetAll(caster);

				press(helper, caster, PowerKey.X, Outcome.FIRED);
				helper.assertTrue(faceless.reactionTicks() == 40, "a successful real power starts a reaction");
				faceless.getGoalSelector().tick();
				faceless.getGoalSelector().tickRunningGoals(true);
				helper.assertTrue(faceless.getTarget() == caster, "Faceless responds to the caster across two online players");
				helper.assertTrue(faceless.getNavigation().isDone(), "Faceless stops moving during its reaction");
				helper.assertTrue(TestUtil.Connected.only(first.sent(), ClientboundSystemChatPacket.class).isEmpty()
					&& TestUtil.Connected.only(second.sent(), ClientboundSystemChatPacket.class).isEmpty(),
					"neither player receives a chat or action bar message");
				helper.assertTrue(distant.reactionTicks() == 0, "a three-Ether Berserk is outside the weak pulse range");
				CooldownService.resetAll(caster);
				var normal = PowerEffects.register(Berserk.POWER, new PowerEffect() {
					@Override
					public boolean managesPrice() {
						return true;
					}

					@Override
					public EffectResult apply(PowerContext context) {
						return ManaService.spend(context.player(), 1000, Berserk.POWER) ? EffectResult.success() : EffectResult.refused();
					}
				});
				try {
					press(helper, caster, PowerKey.X, Outcome.FIRED);
					helper.assertTrue(distant.reactionTicks() == 40, "ten Ether actually spent reach beyond the base-price range");
				} finally {
					PowerEffects.register(Berserk.POWER, normal);
				}
			} finally {
				distant.discard();
				faceless.discard();
				first.leave();
				second.leave();
			}
		}, "windfall");
		helper.succeed();
	}

	@GameTest(maxTicks = 60)
	public void restoresFacelessFromEntitySave(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		SensitiveMob original = spawn(helper, SensitiveKind.FACELESS, new Vec3(3.5, 1, 2.5));
		original.setTrader(true);
		SensitivePulses.emit(level, original.position(), java.util.UUID.randomUUID(), false);
		TagValueOutput save = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
		boolean saved = original.save(save);
		original.discard();
		helper.assertTrue(saved, "entity originates from a save-enabled type");

		var input = TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), save.buildResult());
		var entity = EntityType.loadEntityRecursive(input, level, EntitySpawnReason.LOAD, EntityProcessor.NOP);
		helper.assertTrue(entity instanceof SensitiveMob faceless && faceless.kind() == SensitiveKind.FACELESS
			&& faceless.trader() && faceless.reactionTicks() == 40, "entity id, variant and unexpired reaction restore");
		helper.runAfterDelay(41, () -> {
			var lateInput = TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), save.buildResult());
			var late = EntityType.loadEntityRecursive(lateInput, level, EntitySpawnReason.LOAD, EntityProcessor.NOP);
			helper.assertTrue(late instanceof SensitiveMob faceless && faceless.trader() && faceless.reactionTicks() == 0,
				"loaded variant remains and unloaded reaction expires with world time");
			helper.succeed();
		});
	}

	private static void prepare(GameTestHelper helper, ServerPlayer player, Vec3 position) {
		place(helper, player, position);
		player.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "windfall", player.nameAndId(), 2));
		ChillTestUtil.credits(player, 40);
		ManaService.fill(player);
	}

	private static void place(GameTestHelper helper, ServerPlayer player, Vec3 position) {
		player.setGameMode(GameType.SURVIVAL);
		player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
		player.setPos(helper.absoluteVec(position));
		player.setOnGround(true);
	}

	private static void press(GameTestHelper helper, ServerPlayer player, PowerKey key, Outcome expected) {
		var report = PowerDispatcher.dispatch(player, key, LoadoutService.verified(player));
		helper.assertTrue(report.steps().stream().anyMatch(step -> step.outcome() == expected), "expected " + expected + " from " + key + ": " + report.steps());
	}

	private static SensitiveMob spawn(GameTestHelper helper, SensitiveKind kind, Vec3 position) {
		SensitiveMob mob = kind.type().create(helper.getLevel(), EntitySpawnReason.COMMAND);
		mob.setPos(helper.absoluteVec(position));
		helper.getLevel().addFreshEntity(mob);
		return mob;
	}
}
