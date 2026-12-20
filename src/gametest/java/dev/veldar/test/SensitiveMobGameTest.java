package dev.veldar.test;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import net.minecraft.commands.arguments.EntityAnchorArgument.Anchor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.util.ProblemReporter;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.EntityProcessor;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.Vec3;

import dev.veldar.Veldar;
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
			SensitiveMob watchman = spawn(helper, SensitiveKind.WATCHMAN, new Vec3(5.5, 1, 2.5));
			SensitiveMob distant = spawn(helper, SensitiveKind.LOST, new Vec3(1.5, 13, 2.5));
			try {
				prepare(helper, caster, new Vec3(1.5, 1, 2.5));
				place(helper, bystander, new Vec3(3.5, 1, 4.5));
				first.sent();
				second.sent();

				helper.assertTrue(ManaService.spend(caster, 100, Atonement.POWER), "passive expenditure debited Ether");
				helper.assertTrue(faceless.reactionTicks() == 0, "passive expenditure is silent");
				helper.assertTrue(watchman.reactionTicks() == 0, "passive Ether is silent to the Watchman");
				press(helper, caster, PowerKey.H, Outcome.REFUSED);
				helper.assertTrue(faceless.reactionTicks() == 0, "an unsuccessful active power is silent");
				helper.assertTrue(watchman.reactionTicks() == 0, "a refused active power is silent to the Watchman");
				TestUtil.withStub(Berserk.POWER, () -> press(helper, caster, PowerKey.X, Outcome.FIRED));
				helper.assertTrue(faceless.reactionTicks() == 0, "a placeholder is silent even when the dispatcher returns FIRED");
				helper.assertTrue(watchman.reactionTicks() == 0, "a placeholder is silent to the Watchman");
				CooldownService.resetAll(caster);

				press(helper, caster, PowerKey.X, Outcome.FIRED);
				helper.assertTrue(faceless.reactionTicks() == 40, "a successful real power starts a reaction");
				helper.assertTrue(watchman.reactionTicks() == 40
					&& Mth.degreesDifferenceAbs(watchman.watchmanPulseYaw(), bearing(watchman, caster)) < 1,
					"the successful power sets the Watchman's plate direction to its caster, across two online players");
				faceless.setDeltaMovement(0.2, -0.1, 0.2);
				faceless.getGoalSelector().tick();
				for (int i = 0; i < 8; i++) faceless.getGoalSelector().tickRunningGoals(true);
				Vec3 direction = caster.position().subtract(faceless.position());
				float expectedYaw = (float) Math.toDegrees(Math.atan2(-direction.x, direction.z));
				helper.assertTrue(faceless.getDeltaMovement().horizontalDistanceSqr() == 0
					&& net.minecraft.util.Mth.degreesDifferenceAbs(faceless.getYRot(), expectedYaw) < 1,
					"Faceless halts and turns toward the pulse origin");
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
				watchman.discard();
				first.leave();
				second.leave();
			}
		}, "windfall");
		helper.succeed();
	}

	@GameTest(maxTicks = 120)
	public void watchmanCrossesTallGateAndLandsTelegraphedStrike(GameTestHelper helper) {
		watchmanGate(helper, 3, false);
		var connection = TestUtil.connect(helper);
		ServerPlayer player = connection.player();
		place(helper, player, new Vec3(6.55, 1, 3.5));
		helper.runBeforeTestEnd(connection::leave);
		var watchman = spawn(helper, SensitiveKind.WATCHMAN, new Vec3(1.5, 1, 3.5));
		helper.runBeforeTestEnd(watchman::discard);
		Vec3 start = watchman.position();
		Vec3 gate = helper.absoluteVec(new Vec3(4.5, 1, 3.5));
		Vec3 throughGate = gate.subtract(start).normalize();
		float health = player.getHealth();
		var bounds = watchman.getBoundingBox();
		helper.assertTrue(Math.abs(bounds.getXsize() - 0.9) < 1.0E-6 && Math.abs(bounds.getYsize() - 2.7) < 1.0E-6
			&& Math.abs(bounds.getZsize() - 0.9) < 1.0E-6 && watchman.getBbHeight() > player.getBbHeight(),
			"Watchman's actual collision box is 0.9 by 2.7 and taller than the player");
		helper.assertTrue(helper.getLevel().noCollision(watchman, bounds.move(gate.subtract(start))),
			"the full hitbox fits at the center of the one-wide, three-high gate");
		helper.runAfterDelay(2, () -> SensitivePulses.committed(player, helper.getLevel(), player.position(), 3));
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(watchman.reactionTicks() > 0, "Watchman hears the committed pulse"))
			.thenExecuteFor(7, () -> helper.assertTrue(watchman.distanceToSqr(start) < 0.02 && watchman.watchmanAttackTicks() == 0
				&& player.getHealth() == health, "Watchman holds its position for the opening gesture"))
			.thenWaitUntil(() -> helper.assertTrue(watchman.watchmanAttackTicks() == 1
				&& watchman.position().subtract(gate).dot(throughGate) > 0,
				"Watchman actually walks through the gate and begins the strike on the other side"))
			.thenExecuteFor(10, () -> helper.assertTrue(player.getHealth() == health,
				"the visible windup leaves time to move before damage"))
			.thenWaitUntil(() -> helper.assertTrue(watchman.watchmanAttackTicks() == SensitiveMob.WATCHMAN_IMPACT_TICK
				&& player.getHealth() < health, "damage is applied at the synchronized impact tick"))
			.thenExecute(() -> {
				var hit = player.getLastDamageSource();
				helper.assertTrue(hit != null && hit.getEntity() == watchman && hit.is(DamageTypes.MOB_ATTACK),
					"damage is a real melee hit from this Watchman");
			}).thenSucceed();
	}

	@GameTest(maxTicks = 110)
	public void watchmanRejectsLowGate(GameTestHelper helper) {
		assertWatchmanBlockedByGate(helper, 2, false);
	}

	@GameTest(maxTicks = 110)
	public void watchmanRejectsNarrowGate(GameTestHelper helper) {
		assertWatchmanBlockedByGate(helper, 3, true);
	}

	private static void assertWatchmanBlockedByGate(GameTestHelper helper, int height, boolean narrow) {
		watchmanGate(helper, height, narrow);
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		place(helper, player, new Vec3(6.55, 1, 3.5));
		helper.runBeforeTestEnd(connection::leave);
		var watchman = spawn(helper, SensitiveKind.WATCHMAN, new Vec3(1.5, 1, 3.5));
		helper.runBeforeTestEnd(watchman::discard);
		Vec3 gate = helper.absoluteVec(new Vec3(4.5, 1, 3.5));
		Vec3 normal = gate.subtract(watchman.position()).normalize();
		Vec3 playerPassage = gate;
		helper.assertTrue(helper.getLevel().noCollision(player, player.getBoundingBox().move(playerPassage.subtract(player.position()))),
			"the narrower or lower gateway physically admits the player");
		helper.assertTrue(!helper.getLevel().noCollision(watchman,
			watchman.getBoundingBox().move(playerPassage.subtract(watchman.position()))),
			"the full Watchman hitbox cannot occupy the opening");
		float health = player.getHealth();
		helper.runAfterDelay(2, () -> SensitivePulses.committed(player, helper.getLevel(), player.position(), 3));
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(watchman.reactionTicks() > 0, "Watchman hears a pulse past the opening"))
			.thenExecute(() -> watchman.setTarget(player))
			.thenExecuteFor(96, () -> helper.assertTrue(watchman.position().subtract(gate).dot(normal) < -0.4
				&& watchman.watchmanAttackTicks() == 0 && player.getHealth() == health,
				"Watchman cannot cross the unsuitable opening, and cannot attack through it"))
			.thenExecute(() -> helper.assertTrue(watchman.getTarget() == null,
				"Watchman gives up pursuing the target across the impassable gateway"))
			.thenSucceed();
	}

	@GameTest(maxTicks = 170)
	public void watchmanDropsOutOfRangeTargetAndNeedsFreshPulseAfterReturn(GameTestHelper helper) {
		for (BlockPos pos : BlockPos.betweenClosed(new BlockPos(0, 0, 0), new BlockPos(7, 0, 6))) {
			helper.setBlock(pos, Blocks.STONE);
		}
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		var near = new Vec3(3.2, 1, 3.5);
		place(helper, player, near);
		player.getAttribute(Attributes.MAX_HEALTH).setBaseValue(100);
		player.setHealth(100);
		player.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
		helper.runBeforeTestEnd(connection::leave);
		var watchman = spawn(helper, SensitiveKind.WATCHMAN, new Vec3(1.5, 1, 3.5));
		helper.runBeforeTestEnd(watchman::discard);
		Runnable pulse = () -> SensitivePulses.committed(player, helper.getLevel(), player.position(), 3);
		helper.runAfterDelay(2, pulse);
		helper.startSequence()
			.thenIdle(105)
			.thenWaitUntil(() -> helper.assertTrue(watchman.getTarget() == player && watchman.watchmanAttackTicks() == 0
				&& player.getHealth() < 100, "the Watchman has landed melee blows and is between strikes after the investigation window"))
			.thenExecute(() -> {
				place(helper, player, near.add(0, 26, 0));
				watchman.getGoalSelector().tick();
				helper.assertTrue(watchman.getTargetUnchecked() == null && watchman.getNavigation().isDone(),
					"leaving the pursuit radius clears the stored target and path on a full AI update");
				place(helper, player, near);
			})
			.thenExecuteFor(8, () -> helper.assertTrue(watchman.getTargetUnchecked() == null && watchman.watchmanAttackTicks() == 0,
				"returning without applying a power leaves the Watchman idle"))
			.thenExecute(pulse)
			.thenWaitUntil(() -> helper.assertTrue(watchman.reactionTicks() > 0 && watchman.getTarget() == player,
				"a fresh committed pulse starts pursuit again"))
			.thenExecute(() -> {
				player.setGameMode(GameType.CREATIVE);
				watchman.getGoalSelector().tick();
				helper.assertTrue(watchman.getTargetUnchecked() == null, "creative mode clears the stored target");
				place(helper, player, near);
			})
			.thenExecuteFor(8, () -> helper.assertTrue(watchman.getTargetUnchecked() == null && watchman.watchmanAttackTicks() == 0,
				"returning to survival does not restore the old target"))
			.thenSucceed();
	}

	@GameTest(maxTicks = 110)
	public void watchmanInvestigatesNewPulseFromHiddenCaster(GameTestHelper helper) {
		for (BlockPos pos : BlockPos.betweenClosed(new BlockPos(0, 0, 0), new BlockPos(7, 0, 6))) {
			helper.setBlock(pos, Blocks.STONE);
		}
		for (BlockPos pos : BlockPos.betweenClosed(new BlockPos(4, 1, 2), new BlockPos(4, 3, 4))) {
			helper.setBlock(pos, Blocks.STONE);
		}
		var first = TestUtil.connect(helper);
		var second = TestUtil.connect(helper);
		var visible = first.player();
		var hidden = second.player();
		place(helper, visible, new Vec3(2.5, 1, 5.5));
		place(helper, hidden, new Vec3(6.5, 1, 3.5));
		helper.runBeforeTestEnd(first::leave);
		helper.runBeforeTestEnd(second::leave);
		var watchman = spawn(helper, SensitiveKind.WATCHMAN, new Vec3(2.5, 1, 3.5));
		helper.runBeforeTestEnd(watchman::discard);
		Vec3 start = watchman.position();
		var level = helper.getLevel();
		helper.runAfterDelay(2, () -> SensitivePulses.committed(visible, level, visible.position(), 3));
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(watchman.getTarget() == visible && !watchman.hasLineOfSight(hidden),
				"the Watchman has a visible target and a second player is occluded"))
			.thenExecute(() -> SensitivePulses.committed(hidden, level, hidden.position(), 10))
			.thenWaitUntil(() -> helper.assertTrue(watchman.getTarget() == null && !watchman.hasLineOfSight(hidden),
				"the new pulse releases the old target and does not grant vision through the wall"))
			.thenWaitUntil(() -> helper.assertTrue(watchman.getTarget() == hidden && watchman.hasLineOfSight(hidden)
				&& watchman.distanceToSqr(start) > 1, "following the new pulse around the wall reveals its caster"))
			.thenSucceed();
	}

	private static void watchmanGate(GameTestHelper helper, int height, boolean narrow) {
		for (BlockPos pos : BlockPos.betweenClosed(new BlockPos(0, 0, 0), new BlockPos(7, 5, 6))) {
			boolean boundary = pos.getY() == 0 || pos.getX() == 0 || pos.getX() == 7 || pos.getZ() == 0 || pos.getZ() == 6;
			boolean gateWall = pos.getX() == 4 && (pos.getZ() != 3 || pos.getY() > height);
			helper.setBlock(pos, boundary || gateWall ? Blocks.STONE : Blocks.AIR);
		}
		if (narrow) {
			var open = Blocks.IRON_TRAPDOOR.defaultBlockState().setValue(TrapDoorBlock.OPEN, true)
				.setValue(TrapDoorBlock.FACING, Direction.NORTH);
			for (int y = 1; y <= height; y++) helper.setBlock(new BlockPos(4, y, 3), open);
		}
	}

	@GameTest(maxTicks = 75, padding = 24)
	public void watchmanSidestepAvoidsStrikeWhileSecondPulseTurnsPlates(GameTestHelper helper) {
		for (BlockPos pos : BlockPos.betweenClosed(new BlockPos(0, 0, 0), new BlockPos(7, 0, 6))) {
			helper.setBlock(pos, Blocks.STONE);
		}
		var first = TestUtil.connect(helper);
		var second = TestUtil.connect(helper);
		var caster = first.player();
		var other = second.player();
		place(helper, caster, new Vec3(5.2, 1, 3.5));
		place(helper, other, new Vec3(3.5, 1, 2.25));
		helper.runBeforeTestEnd(first::leave);
		helper.runBeforeTestEnd(second::leave);
		var watchman = spawn(helper, SensitiveKind.WATCHMAN, new Vec3(3.5, 1, 3.5));
		helper.runBeforeTestEnd(watchman::discard);
		float originalYaw = bearing(watchman, caster);
		float casterHealth = caster.getHealth();
		float otherHealth = other.getHealth();
		var level = helper.getLevel();
		helper.runAfterDelay(2, () -> SensitivePulses.committed(caster, level, caster.position(), 3));
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(watchman.watchmanAttackTicks() == 1 && watchman.getTarget() == caster,
				"a visible original caster is targeted and warned"))
			.thenExecute(() -> {
				// This leaves the fixed arc while staying inside the strike's radial reach.
				place(helper, caster, new Vec3(4.75, 1, 4.65));
				SensitivePulses.committed(other, level, other.position(), 3);
				helper.assertTrue(Mth.degreesDifferenceAbs(watchman.watchmanPulseYaw(), bearing(watchman, other)) < 1,
					"an equally strong pulse from the nearer second caster turns the plates");
				SensitivePulses.committed(caster, level, caster.position(), 10);
				helper.assertTrue(Mth.degreesDifferenceAbs(watchman.watchmanPulseYaw(), bearing(watchman, caster)) < 1,
					"a stronger pulse beats a nearer weak pulse");
				SensitivePulses.committed(other, level, other.position(), 10);
				helper.assertTrue(Mth.degreesDifferenceAbs(watchman.watchmanPulseYaw(), bearing(watchman, other)) < 1,
					"the second player's nearer strong pulse wins again");
			})
			.thenWaitUntil(() -> helper.assertTrue(watchman.watchmanAttackTicks() == SensitiveMob.WATCHMAN_IMPACT_TICK,
				"the fixed strike still follows through on the expected tick"))
			.thenExecute(() -> helper.assertTrue(caster.getHealth() == casterHealth && other.getHealth() == otherHealth
				&& Mth.degreesDifferenceAbs(watchman.getYRot(), originalYaw) < 1
				&& watchman.distanceTo(caster) < 1.9 && watchman.getTarget() == other,
				"the sidestep avoids damage in range and the second pulse cannot redirect the in-progress strike"))
			.thenSucceed();
	}

	@GameTest(maxTicks = 120, padding = 12)
	public void watchmanDischargeHitsOnceAtRangeLimit(GameTestHelper helper) {
		var fight = watchmanDischargeFight(helper);
		var watchman = fight.watchman;
		var player = fight.player;
		float health = player.getHealth();
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(watchman.watchmanAttackTicks() == 1, "Watchman starts with a fist"))
			.thenExecute(() -> place(helper, player, new Vec3(6.5, 1, 3.5)))
			.thenWaitUntil(() -> helper.assertTrue(watchman.watchmanDischargeTicks() == 1, "5-block retreat starts the warning"))
			.thenExecuteAfter(SensitiveMob.WATCHMAN_DISCHARGE_FIRE - 2, () -> helper.assertTrue(
				watchman.watchmanDischargeTicks() == SensitiveMob.WATCHMAN_DISCHARGE_FIRE - 1
					&& player.getHealth() == health && watchman.distanceToSqr(fight.start) < .01,
				"the complete warning holds position and deals no damage"))
			.thenExecuteAfter(1, () -> {
				helper.assertTrue(watchman.watchmanDischargeTicks() == SensitiveMob.WATCHMAN_DISCHARGE_FIRE
					&& player.getHealth() == health - 4, "both rays release together and damage the player once");
				Vec3 away = player.position().subtract(watchman.position()).normalize();
				helper.assertTrue(player.getDeltaMovement().dot(away) >= .65, "the discharge pushes away along the beam");
				helper.assertTrue(player.getLastDamageSource() != null && player.getLastDamageSource().getEntity() == watchman,
					"the damage is attributed to the Watchman");
			})
			.thenExecuteAfter(SensitiveMob.WATCHMAN_DISCHARGE_DURATION - SensitiveMob.WATCHMAN_DISCHARGE_FIRE,
				() -> helper.assertTrue(watchman.watchmanDischargeTicks() == SensitiveMob.WATCHMAN_DISCHARGE_DURATION
					&& watchman.watchmanAttackTicks() == 0 && watchman.distanceToSqr(fight.start) < .01
					&& player.getHealth() == health - 4, "recovery holds position and the beam does not repeat"))
			.thenExecuteAfter(1, () -> {
				helper.assertTrue(watchman.watchmanDischargeTicks() == 0, "recovery ends on schedule");
				place(helper, player, new Vec3(3.2, 1, 3.5));
			})
			.thenWaitUntil(() -> helper.assertTrue(watchman.watchmanAttackTicks() == 1, "the fist remains available during cooldown"))
			.thenExecute(() -> place(helper, player, new Vec3(5.5, 1, 3.5)))
			.thenExecuteFor(SensitiveMob.WATCHMAN_ATTACK_DURATION + 4, () -> helper.assertTrue(
				watchman.watchmanDischargeTicks() == 0, "a second retreat cannot immediately repeat the discharge"))
			.thenSucceed();
	}

	@GameTest(maxTicks = 80, padding = 12)
	public void watchmanDischargeMissesSidestepAndKeepsItsDirection(GameTestHelper helper) {
		var fight = watchmanDischargeFight(helper);
		var watchman = fight.watchman;
		var player = fight.player;
		var connection = TestUtil.connect(helper);
		helper.runBeforeTestEnd(connection::leave);
		var other = connection.player();
		place(helper, other, new Vec3(5.5, 1, 3.5));
		float health = player.getHealth();
		float otherHealth = other.getHealth();
		Vec3 warningPosition = helper.absoluteVec(new Vec3(5.5, 1, 3.5));
		float aim = (float) Math.toDegrees(Math.atan2(-(warningPosition.x - fight.start.x), warningPosition.z - fight.start.z));
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(watchman.watchmanAttackTicks() == 1, "the original player starts in reach"))
			.thenExecute(() -> {
				place(helper, other, new Vec3(3.5, 1, 1.5));
				place(helper, player, new Vec3(5.5, 1, 3.5));
			})
			.thenWaitUntil(() -> helper.assertTrue(watchman.watchmanDischargeTicks() == 1, "Watchman starts its discharge"))
			.thenExecute(() -> {
				place(helper, player, new Vec3(5.5, 1, 4.5));
				SensitivePulses.committed(other, helper.getLevel(), other.position(), 10);
			})
			.thenExecuteAfter(SensitiveMob.WATCHMAN_DISCHARGE_FIRE - 1, () -> helper.assertTrue(
				watchman.watchmanDischargeTicks() == SensitiveMob.WATCHMAN_DISCHARGE_FIRE
					&& player.getHealth() == health && other.getHealth() == otherHealth
					&& watchman.getTarget() == other && Mth.degreesDifferenceAbs(watchman.getYRot(), aim) < 1,
				"one block sideways avoids the locked beam and the second player's pulse cannot redirect it"))
			.thenSucceed();
	}

	@GameTest(maxTicks = 80, padding = 12)
	public void watchmanDischargeStopsAtWall(GameTestHelper helper) {
		var fight = watchmanDischargeFight(helper);
		var watchman = fight.watchman;
		var player = fight.player;
		float health = player.getHealth();
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(watchman.watchmanAttackTicks() == 1, "the player starts in fist range"))
			.thenExecute(() -> place(helper, player, new Vec3(5.5, 1, 3.5)))
			.thenWaitUntil(() -> helper.assertTrue(watchman.watchmanDischargeTicks() == 1, "clear sight triggers the warning"))
			.thenExecute(() -> {
				for (BlockPos pos : BlockPos.betweenClosed(new BlockPos(3, 1, 2), new BlockPos(3, 3, 4))) {
					helper.setBlock(pos, Blocks.STONE);
				}
			})
			.thenExecuteAfter(SensitiveMob.WATCHMAN_DISCHARGE_FIRE - 1, () -> helper.assertTrue(
				watchman.watchmanDischargeTicks() == SensitiveMob.WATCHMAN_DISCHARGE_FIRE && player.getHealth() == health
					&& player.getDeltaMovement().horizontalDistanceSqr() < .01, "a solid wall blocks both beams at release"))
			.thenSucceed();
	}

	@GameTest(maxTicks = 80, padding = 12)
	public void watchmanDischargeHitsJustOutsideFistReach(GameTestHelper helper) {
		// Keep the initial placement within one millionth of the boundary at GameTest world coordinates.
		var fight = watchmanDischargeFight(helper, 3.4 - 1.0E-6);
		var watchman = fight.watchman;
		var player = fight.player;
		float health = player.getHealth();
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(watchman.watchmanAttackTicks() == 1 && watchman.watchmanDischargeTicks() == 0,
				"the fist is selected at the lower edge"))
			.thenExecute(() -> place(helper, player, new Vec3(3.41, 1, 3.5)))
			.thenWaitUntil(() -> helper.assertTrue(watchman.watchmanDischargeTicks() == 1 && player.getHealth() == health,
				"at 1.91 blocks the fist misses and discharge warning starts"))
			.thenExecuteAfter(SensitiveMob.WATCHMAN_DISCHARGE_FIRE - 1, () -> helper.assertTrue(
				watchman.watchmanDischargeTicks() == SensitiveMob.WATCHMAN_DISCHARGE_FIRE
					&& player.getHealth() == health - 4, "the discharge hits just outside the fist range"))
			.thenSucceed();
	}

	@GameTest(maxTicks = 80, padding = 12)
	public void watchmanDischargeMissesRetreatPastRangeDuringWarning(GameTestHelper helper) {
		var fight = watchmanDischargeFight(helper);
		var watchman = fight.watchman;
		var player = fight.player;
		float health = player.getHealth();
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(watchman.watchmanAttackTicks() == 1, "the player starts in fist range"))
			.thenExecute(() -> place(helper, player, new Vec3(5.5, 1, 3.5)))
			.thenWaitUntil(() -> helper.assertTrue(watchman.watchmanDischargeTicks() == 1, "the player retreats within discharge range"))
			.thenExecute(() -> place(helper, player, new Vec3(6.51, 1, 3.5)))
			.thenExecuteAfter(SensitiveMob.WATCHMAN_DISCHARGE_FIRE - 1, () -> helper.assertTrue(
				watchman.watchmanDischargeTicks() == SensitiveMob.WATCHMAN_DISCHARGE_FIRE && player.getHealth() == health
					&& player.getDeltaMovement().horizontalDistanceSqr() < .01, "the discharge ends at five blocks during impact"))
			.thenSucceed();
	}

	@GameTest(maxTicks = 110, padding = 12)
	public void watchmanPursuesRetreatBeyondDischargeRange(GameTestHelper helper) {
		var fight = watchmanDischargeFight(helper);
		var watchman = fight.watchman;
		var player = fight.player;
		float health = player.getHealth();
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(watchman.watchmanAttackTicks() == 1, "the player starts in fist range"))
			.thenExecute(() -> place(helper, player, new Vec3(6.65, 1, 3.5)))
			.thenExecuteFor(SensitiveMob.WATCHMAN_ATTACK_DURATION + 5, () -> helper.assertTrue(
				watchman.watchmanDischargeTicks() == 0 && player.getHealth() == health,
				"out-of-range retreat cannot discharge even when pursuit closes the distance again"))
			.thenWaitUntil(() -> helper.assertTrue(watchman.watchmanAttackTicks() == 1
				&& watchman.distanceTo(player) <= 1.9, "Watchman closes the distance and uses a fist again"))
			.thenSucceed();
	}

	private record WatchmanFight(SensitiveMob watchman, ServerPlayer player, Vec3 start) {}

	private static WatchmanFight watchmanDischargeFight(GameTestHelper helper) {
		return watchmanDischargeFight(helper, 3.2);
	}

	private static WatchmanFight watchmanDischargeFight(GameTestHelper helper, double playerX) {
		for (BlockPos pos : BlockPos.betweenClosed(new BlockPos(0, 0, 1), new BlockPos(8, 0, 5))) {
			helper.setBlock(pos, Blocks.STONE);
		}
		var connection = TestUtil.connect(helper);
		helper.runBeforeTestEnd(connection::leave);
		var player = connection.player();
		place(helper, player, new Vec3(playerX, 1, 3.5));
		var watchman = spawn(helper, SensitiveKind.WATCHMAN, new Vec3(1.5, 1, 3.5));
		helper.runBeforeTestEnd(watchman::discard);
		watchman.setTarget(player);
		return new WatchmanFight(watchman, player, watchman.position());
	}

	private static float bearing(SensitiveMob mob, ServerPlayer player) {
		Vec3 offset = player.position().subtract(mob.position());
		return (float) Math.toDegrees(Math.atan2(-offset.x, offset.z));
	}

	@GameTest(maxTicks = 160)
	public void facelessApproachesAndHitsCasterAfterPulse(GameTestHelper helper) {
		for (BlockPos floor : BlockPos.betweenClosed(new BlockPos(0, 0, 1), new BlockPos(7, 0, 3))) {
			helper.setBlock(floor, Blocks.STONE);
		}
		var connection = TestUtil.connect(helper);
		ServerPlayer caster = connection.player();
		place(helper, caster, new Vec3(1.5, 1, 2.5));
		SensitiveMob faceless = spawn(helper, SensitiveKind.FACELESS, new Vec3(6.5, 1, 2.5));
		float initialHealth = caster.getHealth();
		double initialDistance = faceless.distanceTo(caster);

		helper.runBeforeTestEnd(connection::leave);
		SensitivePulses.committed(caster, helper.getLevel(), caster.position(), 3);
		helper.assertTrue(faceless.reactionTicks() > 0, "the power pulse reaches the Faceless");
		helper.startSequence()
			.thenExecuteFor(25, () -> {
				helper.assertTrue(faceless.distanceTo(caster) >= initialDistance - 0.1, "Faceless holds its position during the reaction");
				helper.assertTrue(caster.getHealth() == initialHealth, "the caster is not hit during the reaction");
			})
			.thenWaitUntil(() -> helper.assertTrue(caster.getHealth() < initialHealth, "Faceless reaches and hurts the caster"))
			.thenExecute(() -> {
				try {
					helper.assertTrue(faceless.reactionTicks() == 0 && faceless.distanceTo(caster) < initialDistance - 2,
						"the hit follows the pause and real movement toward the caster");
					var hit = caster.getLastDamageSource();
					helper.assertTrue(hit != null && hit.getEntity() == faceless, "the damage comes from the Faceless");
				} finally {
					faceless.discard();
					connection.leave();
				}
			}).thenSucceed();
	}

	@GameTest(maxTicks = 160)
	public void facelessInvestigatesPulseAroundWall(GameTestHelper helper) {
		for (BlockPos floor : BlockPos.betweenClosed(new BlockPos(0, 0, 0), new BlockPos(7, 0, 6))) {
			helper.setBlock(floor, Blocks.STONE);
		}
		for (BlockPos wall : BlockPos.betweenClosed(new BlockPos(4, 1, 2), new BlockPos(4, 3, 4))) {
			helper.setBlock(wall, Blocks.STONE);
		}
		var connection = TestUtil.connect(helper);
		helper.runBeforeTestEnd(connection::leave);
		ServerPlayer caster = connection.player();
		place(helper, caster, new Vec3(3.5, 1, 3.5));
		SensitiveMob faceless = spawn(helper, SensitiveKind.FACELESS, new Vec3(5.5, 1, 3.5));
		Vec3 start = faceless.position();
		float initialHealth = caster.getHealth();

		SensitivePulses.committed(caster, helper.getLevel(), caster.position(), 3);
		helper.assertTrue(faceless.reactionTicks() > 0 && !faceless.hasLineOfSight(caster),
			"the power pulse reaches the Faceless through the wall");
		helper.startSequence()
			.thenExecuteFor(25, () -> {
				helper.assertTrue(faceless.distanceToSqr(start) < 0.01 && faceless.getTarget() == null,
					"the unseen caster does not interrupt the freeze");
				helper.assertTrue(caster.getHealth() == initialHealth, "the caster takes no damage through the wall");
			})
			.thenWaitUntil(() -> {
				helper.assertTrue(caster.getHealth() == initialHealth, "investigation does not damage the caster");
				helper.assertTrue(faceless.getTarget() == null && faceless.distanceToSqr(start) > 0.1,
					"the Faceless starts moving toward the pulse without a combat target");
			})
			.thenWaitUntil(() -> helper.assertTrue(caster.getHealth() < initialHealth, "the Faceless goes around the wall and lands a melee hit"))
			.thenExecute(() -> {
				var hit = caster.getLastDamageSource();
				helper.assertTrue(hit != null && hit.getEntity() == faceless && faceless.hasLineOfSight(caster),
					"the Faceless hits the caster after regaining line of sight");
				faceless.discard();
			})
			.thenSucceed();
	}

	@GameTest(maxTicks = 160)
	public void facelessKnocksWithoutChangingDoor(GameTestHelper helper) {
		var level = helper.getLevel();
		BlockPos feet = helper.absolutePos(new BlockPos(2, 1, 2));
		BlockPos doorPos = feet.east();
		var lower = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.EAST);
		var upper = lower.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER);
		for (BlockPos floor : BlockPos.betweenClosed(feet.below().north().west(), feet.below().south().east())) {
			level.setBlockAndUpdate(floor, Blocks.STONE.defaultBlockState());
		}
		for (BlockPos wall : new BlockPos[] {feet.north(), feet.south(), feet.west()}) {
			level.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
			level.setBlockAndUpdate(wall.above(), Blocks.STONE.defaultBlockState());
		}
		int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
		level.setBlock(doorPos, lower, flags);
		level.setBlock(doorPos.above(), upper, flags);
		SensitiveMob faceless = spawn(helper, SensitiveKind.FACELESS, new Vec3(2.5, 1, 2.5));
		Vec3 strikePoint = Vec3.atLowerCornerOf(doorPos.above()).add(upper.getCollisionShape(level, doorPos.above()).bounds().getCenter());
		faceless.setPos(strikePoint.x - 0.55, feet.getY(), strikePoint.z);
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(faceless.knockTicks() > 0, "Faceless knocks on the nearby door"))
			.thenWaitUntil(() -> helper.assertTrue(faceless.knockTicks() == 5, "the gesture reaches the second tap"))
			.thenWaitUntil(() -> helper.assertTrue(faceless.knockTicks() == 0, "the knock finishes"))
			.thenExecute(() -> {
				helper.assertTrue(level.getBlockState(doorPos) == lower && level.getBlockState(doorPos.above()) == upper,
					"the knock leaves both halves of the door untouched");
				faceless.discard();
			}).thenSucceed();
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

	@GameTest(maxTicks = 70, padding = 20)
	public void crawlerHitsCasterInOneBlockWideCave(GameTestHelper helper) {
		crawlerArena(helper);
		for (int x = 0; x < 8; x++) {
			for (int y = 1; y <= 2; y++) {
				helper.setBlock(new BlockPos(x, y, 2), Blocks.STONE);
				helper.setBlock(new BlockPos(x, y, 4), Blocks.STONE);
			}
		}

		var connection = TestUtil.connect(helper);
		helper.runBeforeTestEnd(connection::leave);
		ServerPlayer caster = connection.player();
		place(helper, caster, new Vec3(5.5, 1, 3.5));
		SensitiveMob crawler = spawn(helper, SensitiveKind.CRAWLER, new Vec3(2.5, 1, 3.5));
		Vec3 start = crawler.position();
		float health = caster.getHealth();
		double width = crawler.getBbWidth();
		double height = crawler.getBbHeight();

		helper.runAfterDelay(2, () -> TestUtil.withMasters(helper, () -> {
			prepare(helper, caster, new Vec3(5.5, 1, 3.5));
			press(helper, caster, PowerKey.X, Outcome.FIRED);
		}, "windfall"));
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(crawler.crawlerAttackTicks() > 0, "shell starts to open"))
			.thenExecuteFor(10, () -> {
				helper.assertTrue(crawler.distanceToSqr(start) < 0.01 && caster.getHealth() == health,
					"the warning holds the Crawler in place before damage");
				helper.assertTrue(crawler.getBbWidth() == width && crawler.getBbHeight() == height,
					"opening the shell does not change the collision box");
			})
			.thenWaitUntil(() -> helper.assertTrue(crawler.getY() > start.y + 0.3 && crawler.distanceToSqr(start) > 0.25,
				"the Crawler leaves the cave floor and moves toward the pulse"))
			.thenWaitUntil(() -> helper.assertTrue(caster.getHealth() < health, "the leap hits the caster"))
			.thenExecute(() -> {
				var hit = caster.getLastDamageSource();
				helper.assertTrue(crawler.crawlerAttackTicks() > 0 && hit != null && hit.getEntity() == crawler,
					"damage during the attack comes from the lunging Crawler");
				helper.assertTrue(crawler.crawlerRecoveryTicks() == 0 && !crawler.crawlerStunned(),
					"the successful leap closes without an exposed recovery");
				crawler.discard();
			}).thenSucceed();
	}

	@GameTest(maxTicks = 85, padding = 20)
	public void crawlerMissesCasterAfterSidestepAndIgnoresFartherCaster(GameTestHelper helper) {
		crawlerArena(helper);
		var connection = TestUtil.connect(helper);
		var second = TestUtil.connect(helper);
		helper.runBeforeTestEnd(connection::leave);
		helper.runBeforeTestEnd(second::leave);
		ServerPlayer caster = connection.player();
		ServerPlayer other = second.player();
		place(helper, caster, new Vec3(1.5, 1, 3.5));
		place(helper, other, new Vec3(7.5, 1, 3.5));
		SensitiveMob crawler = spawn(helper, SensitiveKind.CRAWLER, new Vec3(4.25, 1, 3.5));
		Vec3 start = crawler.position();
		Vec3 origin = caster.position();
		Vec3 direction = origin.subtract(start).normalize();
		float health = caster.getHealth();
		float otherHealth = other.getHealth();

		helper.runAfterDelay(2, () -> {
			SensitivePulses.committed(caster, helper.getLevel(), origin, 10);
			SensitivePulses.committed(other, helper.getLevel(), other.position(), 10);
		});
		helper.runAfterDelay(10, () -> place(helper, caster, new Vec3(1.5, 1, 5.5)));
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(crawler.position().subtract(start).dot(direction) > 1.5,
				"the Crawler leaps toward the original, nearer pulse on its opposite side"))
			.thenWaitUntil(() -> helper.assertTrue(crawler.crawlerRecoveryTicks() == 20 && !crawler.crawlerStunned(),
				"the missed leap begins a 20-tick exposed recovery"))
			.thenExecute(() -> {
				helper.assertTrue(caster.getHealth() == health && other.getHealth() == otherHealth,
					"neither player has been hit when the missed leap opens the shell");
				Vec3 strikePosition = crawler.position().subtract(direction.scale(2));
				other.setPos(strikePosition.x, start.y, strikePosition.z);
				other.setOnGround(true);
				other.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(4);
				other.getAttribute(Attributes.ATTACK_SPEED).setBaseValue(100);
				other.lookAt(Anchor.EYES, crawler.position().add(0, 0.66, 0));
				float before = crawler.getHealth();
				other.attack(crawler);
				helper.assertTrue(Math.abs(before - crawler.getHealth() - 6) < 0.001,
					"the exposed core also takes increased damage after a missed leap");
				helper.assertTrue(crawler.crawlerRecoveryTicks() == 20 && !crawler.crawlerStunned(),
					"the strike does not replace or extend the missed-leap recovery");
			})
			.thenExecuteFor(20, () -> {
				helper.assertTrue(caster.getHealth() == health && other.getHealth() == otherHealth,
					"the leap misses the sidestepping caster and does not attack the second player");
				helper.assertTrue(crawler.crawlerRecoveryTicks() > 0 && !crawler.crawlerStunned(),
					"the Crawler remains exposed during recovery");
			})
			.thenExecute(() -> helper.assertTrue(crawler.crawlerRecoveryTicks() == 0
				&& crawler.crawlerAttackTicks() == 0, "the shell closes after exactly 20 ticks despite the strike"))
			.thenExecute(crawler::discard)
			.thenSucceed();
	}

	@GameTest(maxTicks = 70, padding = 20)
	public void crawlerHitsLowCeilingAndStopsAtWall(GameTestHelper helper) {
		crawlerArena(helper);
		for (int x = 2; x <= 3; x++) {
			helper.setBlock(new BlockPos(x, 2, 3), Blocks.STONE);
		}
		helper.setBlock(new BlockPos(4, 1, 3), Blocks.STONE);
		helper.setBlock(new BlockPos(4, 2, 3), Blocks.STONE);

		var connection = TestUtil.connect(helper);
		helper.runBeforeTestEnd(connection::leave);
		ServerPlayer caster = connection.player();
		place(helper, caster, new Vec3(5.5, 1, 3.5));
		SensitiveMob crawler = spawn(helper, SensitiveKind.CRAWLER, new Vec3(2.5, 1, 3.5));
		Vec3 start = crawler.position();
		Vec3 towardWall = helper.absoluteVec(new Vec3(4, 1, 3.5)).subtract(start).normalize();
		float health = caster.getHealth();

		helper.runAfterDelay(2, () -> SensitivePulses.committed(caster, helper.getLevel(), caster.position(), 10));
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(crawler.position().subtract(start).dot(towardWall) > 0.3,
				"the Crawler moves into the low passage"))
			.thenExecuteFor(15, () -> {
				var offset = crawler.position().subtract(start);
				helper.assertTrue(offset.y <= 0.251 && offset.dot(towardWall) <= 1.5 - crawler.getBbWidth() / 2 + 0.001,
					"collision clips the leap against the ceiling and wall");
				helper.assertTrue(caster.getHealth() == health, "the leap causes no damage through a wall");
			})
			.thenExecute(crawler::discard)
			.thenSucceed();
	}

	@GameTest(maxTicks = 70, padding = 20)
	public void crawlerCanBeHurtClosedAndCannotHitAfterDyingInFlight(GameTestHelper helper) {
		crawlerArena(helper);
		var connection = TestUtil.connect(helper);
		helper.runBeforeTestEnd(connection::leave);
		ServerPlayer caster = connection.player();
		place(helper, caster, new Vec3(6.5, 1, 3.5));
		var level = helper.getLevel();
		SensitiveMob crawler = spawn(helper, SensitiveKind.CRAWLER, new Vec3(2.5, 1, 3.5));
		float crawlerHealth = crawler.getHealth();
		float casterHealth = caster.getHealth();
		double floorY = crawler.getY();
		helper.assertTrue(crawler.crawlerAttackTicks() == 0
			&& crawler.hurtServer(level, level.damageSources().generic(), 1)
			&& crawler.getHealth() < crawlerHealth, "the closed shell can take a hit");

		helper.runAfterDelay(2, () -> SensitivePulses.committed(caster, level, caster.position(), 10));
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(crawler.getY() > floorY + 0.3
				&& crawler.crawlerAttackTicks() > 0, "the Crawler is airborne before contact"))
			.thenExecute(() -> {
				var velocity = crawler.getDeltaMovement();
				var ahead = crawler.position().add(velocity.multiply(1, 0, 1).normalize().scale(0.9));
				caster.setPos(ahead.x, floorY, ahead.z);
				helper.assertTrue(caster.getHealth() == casterHealth && !crawler.getBoundingBox().intersects(caster.getBoundingBox()),
					"the Crawler has not made contact");
				helper.assertTrue(crawler.hurtServer(level, level.damageSources().genericKill(), 100) && !crawler.isAlive(),
					"the Crawler dies in flight");
				crawler.setDeltaMovement(velocity);
			})
			.thenExecuteFor(8, () -> helper.assertTrue(caster.getHealth() == casterHealth, "a dead Crawler cannot hit"))
			.thenSucceed();
	}

	@GameTest(maxTicks = 85, padding = 20)
	public void crawlerCoreStrikeInterruptsOnFirstExposedTick(GameTestHelper helper) {
		checkCrawlerStrike(helper, 6, 0, true);
	}

	@GameTest(maxTicks = 85, padding = 20)
	public void crawlerCoreStrikeInterruptsOnLastWindupTick(GameTestHelper helper) {
		checkCrawlerStrike(helper, 15, 0, true);
	}

	@GameTest(maxTicks = 60, padding = 20)
	public void crawlerCoreAimBeforeExposureHitsShell(GameTestHelper helper) {
		checkCrawlerStrike(helper, 5, 0, false);
	}

	@GameTest(maxTicks = 60, padding = 20)
	public void crawlerStrikeOnShellEdgeDoesNotInterrupt(GameTestHelper helper) {
		checkCrawlerStrike(helper, 10, 0.30, false);
	}

	private static void checkCrawlerStrike(GameTestHelper helper, int strikeTick, double lateralOffset, boolean interrupts) {
		crawlerArena(helper);
		var connection = TestUtil.connect(helper);
		helper.runBeforeTestEnd(connection::leave);
		ServerPlayer player = connection.player();
		Vec3 startingPosition = new Vec3(4.75, 1, 3.5 + lateralOffset);
		place(helper, player, startingPosition);
		player.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(4);
		player.getAttribute(Attributes.ATTACK_SPEED).setBaseValue(100);
		SensitiveMob crawler = spawn(helper, SensitiveKind.CRAWLER, new Vec3(2.5, 1, 3.5));
		Vec3 origin = helper.absoluteVec(new Vec3(4.75, 1, 3.5));
		Vec3 towardCaster = origin.subtract(crawler.position()).normalize();
		Vec3 lateral = helper.absoluteVec(startingPosition).subtract(origin);
		Vec3 start = crawler.position();
		float playerHealth = player.getHealth();

		Runnable pulse = () -> SensitivePulses.committed(player, helper.getLevel(), origin, 10);
		helper.runAfterDelay(2, pulse);
		var sequence = helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(crawler.crawlerAttackTicks() == strikeTick,
				"the strike reaches the intended windup tick"))
			.thenExecute(() -> {
				Vec3 aim = crawler.position().add(lateral).add(0, 0.66, 0);
				player.lookAt(Anchor.EYES, aim);
				float health = crawler.getHealth();
				player.attack(crawler);
				float damage = health - crawler.getHealth();
				float expectedDamage = interrupts ? 6 : (lateralOffset == 0 ? 3 : 4);
				helper.assertTrue(Math.abs(damage - expectedDamage) < 0.001,
					"an aimed player strike uses the core or shell damage multiplier, actual damage " + damage);
				helper.assertTrue(crawler.crawlerStunned() == interrupts
					&& crawler.crawlerRecoveryTicks() == (interrupts ? 20 : 0),
					"only the vulnerable core strike interrupts the leap");
			});
		if (interrupts) {
			sequence.thenExecuteFor(20, () -> {
				pulse.run();
				helper.assertTrue(crawler.crawlerStunned() && crawler.crawlerAttackTicks() == 0
					&& crawler.distanceToSqr(start) < 0.01 && player.getHealth() == playerHealth,
					"during the stun the Crawler stays grounded, ignores pulses, and cannot hit the player");
			}).thenExecute(() -> helper.assertTrue(crawler.crawlerRecoveryTicks() == 0 && !crawler.crawlerStunned(),
				"the stun expires after exactly 20 ticks")).thenExecute(pulse)
				.thenWaitUntil(() -> helper.assertTrue(crawler.crawlerAttackTicks() > 0,
					"a new pulse starts another windup after the stun"));
		} else {
			sequence.thenWaitUntil(() -> helper.assertTrue(crawler.getY() > start.y + 0.3
				&& crawler.position().subtract(start).dot(towardCaster) > 0.25,
				"the shell strike leaves the real leap intact"));
		}
		sequence.thenExecute(crawler::discard).thenSucceed();
	}

	@GameTest(maxTicks = 90, padding = 20)
	public void crawlerReopensAfterFallingPastAttackDeadline(GameTestHelper helper) {
		crawlerArena(helper);
		helper.setBlock(new BlockPos(1, 23, 3), Blocks.STONE);
		var crawler = spawn(helper, SensitiveKind.CRAWLER, new Vec3(1.5, 24, 3.5));
		crawler.getAttribute(Attributes.SAFE_FALL_DISTANCE).setBaseValue(32);
		helper.runAfterDelay(2, () -> SensitivePulses.emit(helper.getLevel(),
			helper.absoluteVec(new Vec3(5.5, 24, 3.5)), java.util.UUID.randomUUID(), true));
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(crawler.crawlerAttackTicks() >= 16 && !crawler.onGround(),
				"the Crawler leaps off the ledge"))
			.thenWaitUntil(() -> helper.assertTrue(crawler.crawlerAttackTicks() == 0 && !crawler.onGround()
				&& crawler.crawlerRecoveryTicks() == 0, "the attack expires before landing"))
			.thenWaitUntil(() -> helper.assertTrue(crawler.onGround() && crawler.crawlerRecoveryTicks() == 20,
				"landing after the damage window still exposes the core"))
			.thenExecute(crawler::discard)
			.thenSucceed();
	}

	@GameTest(maxTicks = 45, padding = 20)
	public void crawlerStartsApproachLeapAtFourBlocks(GameTestHelper helper) {
		var player = approachPlayer(helper, new Vec3(6.25, 1, 3.5));
		var crawler = approachCrawler(helper);
		crawler.setTarget(player);
		helper.startSequence()
			.thenExecuteFor(10, () -> assertCrawlerIdle(helper, crawler, "closer than four blocks"))
			.thenExecute(() -> place(helper, player, new Vec3(6.5, 1, 3.5)))
			.thenWaitUntil(() -> helper.assertTrue(crawler.crawlerAttackTicks() > 0,
				"the visible target at exactly four horizontal blocks starts the windup"))
			.thenExecute(crawler::discard)
			.thenSucceed();
	}

	@GameTest(maxTicks = 55, padding = 20)
	public void crawlerStartsApproachLeapAtTwelveBlocksAndTwoAbove(GameTestHelper helper) {
		// Open a sightline through the standard eight-block test enclosure.
		for (int y = 1; y <= 4; y++) {
			var pos = new BlockPos(8, y, 3);
			if (helper.getBlockState(pos).is(Blocks.BARRIER)) {
				helper.setBlock(pos, Blocks.AIR);
				helper.runBeforeTestEnd(() -> helper.setBlock(pos, Blocks.BARRIER));
			}
		}
		var player = approachPlayer(helper, new Vec3(14.5, 4, 3.5));
		helper.runBeforeTestEnd(() -> {
			helper.setBlock(new BlockPos(14, 2, 3), Blocks.AIR);
			helper.setBlock(new BlockPos(14, 3, 3), Blocks.AIR);
		});
		helper.setBlock(new BlockPos(14, 3, 3), Blocks.STONE);
		var crawler = approachCrawler(helper);
		crawler.setTarget(player);
		helper.startSequence()
			.thenExecuteFor(10, () -> assertCrawlerIdle(helper, crawler, "target more than two blocks above"))
			.thenExecute(() -> {
				helper.setBlock(new BlockPos(14, 3, 3), Blocks.AIR);
				helper.setBlock(new BlockPos(14, 2, 3), Blocks.STONE);
				place(helper, player, new Vec3(14.75, 3, 3.5));
			})
			.thenExecuteFor(10, () -> assertCrawlerIdle(helper, crawler, "target farther than twelve horizontal blocks"))
			.thenExecute(() -> place(helper, player, new Vec3(14.5, 3, 3.5)))
			.thenWaitUntil(() -> helper.assertTrue(crawler.crawlerAttackTicks() > 0,
				"the visible target at exactly twelve horizontal blocks and two above starts the windup"))
			.thenExecute(crawler::discard)
			.thenSucceed();
	}

	@GameTest(maxTicks = 65, padding = 20)
	public void crawlerRequiresVisibleSurvivalCombatTargetForApproachLeap(GameTestHelper helper) {
		var player = approachPlayer(helper, new Vec3(7.5, 1, 3.5));
		var crawler = approachCrawler(helper);
		helper.startSequence()
			.thenExecuteFor(10, () -> assertCrawlerIdle(helper, crawler, "no combat target"))
			.thenExecute(() -> {
				for (int y = 1; y <= 3; y++) {
					helper.setBlock(new BlockPos(5, y, 3), Blocks.STONE);
				}
				crawler.setTarget(player);
			})
			.thenExecuteFor(10, () -> assertCrawlerIdle(helper, crawler, "target occluded by stone"))
			.thenExecute(() -> {
				for (int y = 1; y <= 3; y++) {
					helper.setBlock(new BlockPos(5, y, 3), Blocks.AIR);
				}
				player.setGameMode(GameType.CREATIVE);
				crawler.setTarget(player);
			})
			.thenExecuteFor(10, () -> assertCrawlerIdle(helper, crawler, "target in creative mode"))
			.thenExecute(() -> {
				player.setGameMode(GameType.SURVIVAL);
				crawler.setTarget(player);
			})
			.thenWaitUntil(() -> helper.assertTrue(crawler.crawlerAttackTicks() > 0,
				"the same visible target in survival starts the windup"))
			.thenExecute(crawler::discard)
			.thenSucceed();
	}

	@GameTest(maxTicks = 110, padding = 20)
	public void crawlerApproachLeapMissesSidestepAndRepeatsAfterEightyTicks(GameTestHelper helper) {
		checkCrawlerApproachRecovery(helper, false);
	}

	@GameTest(maxTicks = 90, padding = 20)
	public void committedPowerBypassesCrawlerApproachCooldown(GameTestHelper helper) {
		checkCrawlerApproachRecovery(helper, true);
	}

	private static void checkCrawlerApproachRecovery(GameTestHelper helper, boolean usePower) {
		var player = approachPlayer(helper, new Vec3(7.25, 1, 3.5));
		var crawler = approachCrawler(helper);
		Vec3 start = crawler.position();
		Vec3 direction = player.position().subtract(start).normalize();
		float health = player.getHealth();
		long[] startTick = new long[1];
		Vec3 dodgePosition = new Vec3(7.25, 1, 7.5);
		crawler.setTarget(player);
		var sequence = helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(crawler.crawlerAttackTicks() == 1,
				"a visible combat target triggers the warning without a power"))
			.thenExecute(() -> {
				startTick[0] = helper.getLevel().getGameTime();
				place(helper, player, dodgePosition);
			})
			.thenExecuteFor(10, () -> helper.assertTrue(crawler.distanceToSqr(start) < 0.01 && player.getHealth() == health,
				"the windup leaves time to sidestep before movement or damage"))
			.thenWaitUntil(() -> helper.assertTrue(crawler.getY() > start.y + 0.3
				&& crawler.position().subtract(start).dot(direction) > 1.5,
				"the Crawler jumps and closes the distance toward the original target position"))
			.thenWaitUntil(() -> helper.assertTrue(crawler.crawlerRecoveryTicks() == 20 && !crawler.crawlerStunned()
				&& player.getHealth() == health, "the sidestep avoids damage and opens a 20-tick recovery"))
			.thenExecuteFor(20, () -> helper.assertTrue(crawler.crawlerRecoveryTicks() > 0
				&& crawler.crawlerAttackTicks() == 0 && player.getHealth() == health,
				"the missed leap leaves the core exposed without a second attack"))
			.thenExecute(() -> {
				assertCrawlerIdle(helper, crawler, "recovery ended before the approach cooldown");
				crawler.setTarget(player);
			});
		if (usePower) {
			sequence.thenExecute(() -> TestUtil.withMasters(helper, () -> {
				prepare(helper, player, dodgePosition);
				press(helper, player, PowerKey.X, Outcome.FIRED);
				helper.assertTrue(crawler.crawlerAttackTicks() > 0 && helper.getLevel().getGameTime() - startTick[0] < 80,
					"the committed active power restarts the windup before the approach cooldown expires");
			}, "windfall"));
		} else {
			sequence.thenWaitUntil(() -> helper.assertTrue(crawler.crawlerAttackTicks() == 1,
				"the Crawler starts a second leap when the cooldown expires"))
				.thenExecute(() -> helper.assertTrue(helper.getLevel().getGameTime() - startTick[0] == 80,
					"the two autonomous windups start exactly 80 ticks apart"));
		}
		sequence.thenExecute(crawler::discard).thenSucceed();
	}

	private static ServerPlayer approachPlayer(GameTestHelper helper, Vec3 position) {
		crawlerArena(helper);
		helper.setBlock(new BlockPos(7, 0, 7), Blocks.STONE);
		var connection = TestUtil.connect(helper);
		helper.runBeforeTestEnd(connection::leave);
		place(helper, connection.player(), position);
		return connection.player();
	}

	private static SensitiveMob approachCrawler(GameTestHelper helper) {
		var crawler = spawn(helper, SensitiveKind.CRAWLER, new Vec3(2.5, 1, 3.5));
		crawler.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0);
		return crawler;
	}

	private static void assertCrawlerIdle(GameTestHelper helper, SensitiveMob crawler, String reason) {
		helper.assertTrue(crawler.crawlerAttackTicks() == 0 && crawler.crawlerRecoveryTicks() == 0, reason);
	}

	@GameTest(maxTicks = 65, padding = 24)
	public void crawlerApproachLeapCatchesPlayerRetreatingAtPoint22(GameTestHelper helper) {
		var player = longApproachPlayer(helper, new Vec3(12.5, 1, 3.5));
		var crawler = approachCrawler(helper);
		Vec3 east = helper.absoluteVec(new Vec3(1, 0, 0)).subtract(helper.absoluteVec(Vec3.ZERO));
		float health = player.getHealth();
		long[] launchTick = new long[1];
		crawler.setTarget(player);
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(crawler.crawlerAttackTicks() == 1,
				"the Crawler starts approaching a player ten blocks away"))
			.thenExecute(() -> launchTick[0] = helper.getTick())
			.thenWaitUntil(() -> {
				if (player.getHealth() < health) return;
				moveRetreatingPlayer(player, east.scale(0.22));
				helper.assertTrue(false, "the Crawler has not yet caught the retreating player");
			})
			.thenExecute(() -> {
				var damage = player.getLastDamageSource();
				helper.assertTrue(damage != null && damage.getEntity() == crawler
					&& damage.is(DamageTypes.MOB_ATTACK)
					&& Math.abs(health - player.getHealth() - 3) < 0.001,
					"the leap deals the Crawler's normal melee damage");
				helper.assertTrue(helper.getTick() - launchTick[0] >= 20 && crawler.crawlerAttackTicks() > 0,
					"the leap catches the player after at least 4.4 blocks of continuous retreat");
			})
			.thenExecute(crawler::discard)
			.thenSucceed();
	}

	@GameTest(maxTicks = 65, padding = 24)
	public void crawlerLongApproachLeapTravelsSixteenBlocksAndMissesSidestep(GameTestHelper helper) {
		var player = longApproachPlayer(helper, new Vec3(14.5, 1, 3.5));
		var crawler = approachCrawler(helper);
		Vec3 start = crawler.position();
		Vec3 origin = helper.absoluteVec(Vec3.ZERO);
		Vec3 forward = helper.absoluteVec(new Vec3(1, 0, 0)).subtract(origin);
		Vec3 sideways = helper.absoluteVec(new Vec3(0, 0, 1)).subtract(origin);
		float health = player.getHealth();
		long[] firstAirborneTick = new long[1];
		helper.runBeforeTestEnd(crawler::discard);
		crawler.setTarget(player);
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(crawler.crawlerAttackTicks() == 1,
				"the Crawler starts approaching a player twelve blocks away"))
			.thenWaitUntil(() -> {
				if (!crawler.onGround()) return;
				moveRetreatingPlayer(player, forward.scale(0.32));
				helper.assertTrue(false, "waiting for takeoff while the player runs straight away");
			})
			.thenExecute(() -> firstAirborneTick[0] = helper.getTick())
			.thenWaitUntil(() -> {
				if (crawler.onGround()) return;
				moveRetreatingPlayer(player, sideways.scale(0.32));
				helper.assertTrue(false, "waiting for landing while the player sidesteps");
			})
			.thenExecute(() -> {
				Vec3 displacement = crawler.position().subtract(start);
				double forwardDistance = displacement.dot(forward);
				long airborneTicks = helper.getTick() - firstAirborneTick[0];
				Veldar.LOGGER.info("Crawler pursuit landing: forward={} blocks, sideways={} blocks, airborne={} ticks",
					forwardDistance, displacement.dot(sideways), airborneTicks);
				helper.assertTrue(forwardDistance >= 15.8 && forwardDistance <= 16.1,
					"landing distance must be 15.8–16.1 blocks, measured " + forwardDistance);
				helper.assertTrue(airborneTicks >= 11 && airborneTicks <= 12 && Math.abs(displacement.dot(sideways)) < 0.05,
					"the fixed-direction leap lasts 11–12 airborne ticks");
				helper.assertTrue(player.getHealth() == health && crawler.crawlerRecoveryTicks() == 20,
					"the sidestep avoids damage and leaves the core exposed");
			})
			.thenSucceed();
	}

	@GameTest(maxTicks = 95, padding = 24)
	public void crawlerPursuitRequiresFortyConsecutiveTicksBeyondThirteenBlocks(GameTestHelper helper) {
		Vec3 beyondLimit = new Vec3(15.75, 1, 3.5);
		var player = longApproachPlayer(helper, beyondLimit);
		var crawler = approachCrawler(helper);
		helper.runBeforeTestEnd(crawler::discard);
		crawler.setTarget(player);
		Runnable assertPursuing = () -> {
			helper.assertTrue(crawler.getTarget() == player, "the Crawler retains its target before 40 consecutive ticks");
			assertCrawlerIdle(helper, crawler, "the target is too far to start a leap");
		};
		helper.startSequence()
			.thenExecuteFor(39, assertPursuing)
			.thenExecute(() -> {
				place(helper, player, new Vec3(15.5, 1, 3.5));
				crawler.setLastHurtByMob(player);
			})
			.thenExecuteAfter(1, () -> {
				assertPursuing.run();
				place(helper, player, beyondLimit);
			})
			.thenExecuteFor(40, assertPursuing)
			.thenExecute(() -> helper.assertTrue(crawler.getTarget() == null,
				"the Crawler clears its target after 40 consecutive ticks beyond thirteen blocks"))
			.thenExecuteFor(8, () -> helper.assertTrue(crawler.getTarget() == null,
				"the retaliation goal must not restore the escaped target"))
			.thenSucceed();
	}

	private static void moveRetreatingPlayer(ServerPlayer player, Vec3 step) {
		player.setPos(player.position().add(step));
		player.setOnGround(true);
	}

	private static ServerPlayer longApproachPlayer(GameTestHelper helper, Vec3 position) {
		var player = approachPlayer(helper, position);
		var floorStart = new BlockPos(8, 0, 2);
		var floorEnd = new BlockPos(23, 0, 7);
		var chunks = helper.getLevel().getChunkSource();
		var runwayChunks = ChunkPos.rangeClosed(ChunkPos.containing(helper.absolutePos(floorStart)),
			ChunkPos.containing(helper.absolutePos(floorEnd))).toList();
		// GameTest keeps the template ticking. The extended floor needs its own
		// temporary ticket in each chunk so a jump does not stop at a chunk border.
		var ticket = new TicketType(TicketType.NO_TIMEOUT,
			TicketType.FLAG_LOADING | TicketType.FLAG_SIMULATION | TicketType.FLAG_KEEP_DIMENSION_ACTIVE);
		int entityTickingRadius = 2;
		helper.runBeforeTestEnd(() ->
			runwayChunks.forEach(chunk -> chunks.removeTicketWithRadius(ticket, chunk, entityTickingRadius)));
		runwayChunks.forEach(chunk -> chunks.addTicketWithRadius(ticket, chunk, entityTickingRadius));
		for (BlockPos floor : BlockPos.betweenClosed(floorStart, floorEnd)) {
			setTemporaryBlock(helper, floor, Blocks.STONE);
		}
		for (BlockPos passage : BlockPos.betweenClosed(new BlockPos(8, 1, 3), new BlockPos(8, 3, 6))) {
			if (helper.getBlockState(passage).is(Blocks.BARRIER)) setTemporaryBlock(helper, passage, Blocks.AIR);
		}
		return player;
	}

	private static void setTemporaryBlock(GameTestHelper helper, BlockPos position, Block block) {
		BlockPos pos = position.immutable();
		var previous = helper.getBlockState(pos);
		helper.setBlock(pos, block);
		helper.runBeforeTestEnd(() -> helper.setBlock(pos, previous));
	}

	private static void crawlerArena(GameTestHelper helper) {
		for (BlockPos floor : BlockPos.betweenClosed(new BlockPos(0, 0, 0), new BlockPos(7, 0, 6))) {
			helper.setBlock(floor, Blocks.STONE);
		}
	}

	private static void prepare(GameTestHelper helper, ServerPlayer player, Vec3 position) {
		place(helper, player, position);
		player.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "windfall", player.nameAndId(), 2));
		ChillTestUtil.credits(player, 40);
		ManaService.fill(player);
	}

	@GameTest(maxTicks = 150, padding = 40)
	public void folderRepeatsRealShotsWithOpenFocus(GameTestHelper helper) {
		folderArena(helper);
		var fight = folderFight(helper, new Vec3(1.5, 1, 3.5), new Vec3(6.5, 1, 3.5));
		float health = fight.player.getHealth();
		fight.pulse(helper);
		helper.assertTrue(fight.folder.getMaxHealth() == 32, "Folder has 16 hearts");
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(fight.folder.folderOpen() && fight.folder.folderChargeTicks() >= 5,
				"committed Ether opens the focus and starts charging"))
			.thenExecuteFor(12, () -> helper.assertTrue(fight.player.getHealth() == health, "the windup deals no damage"))
			.thenWaitUntil(() -> helper.assertTrue(fight.folder.folderChargeTicks() == 0 && fight.player.getHealth() == health,
				"release precedes impact because the bolt travels"))
			.thenWaitUntil(() -> helper.assertTrue(fight.player.getHealth() < health, "the traveling bolt deals damage"))
			.thenExecute(() -> {
				var source = fight.player.getLastDamageSource();
				helper.assertTrue(source != null && source.getEntity() == fight.folder && source.is(DamageTypes.MOB_PROJECTILE),
					"the projectile damage is attributed to its caster");
				Vec3 away = fight.player.position().subtract(fight.folder.position());
				helper.assertTrue(fight.player.getDeltaMovement().dot(away) > 0, "the shot knocks its target away");
				float before = fight.folder.getHealth();
				fight.folder.hurtServer(helper.getLevel(), helper.getLevel().damageSources().playerAttack(fight.player), 4);
				helper.assertTrue(fight.folder.getHealth() == before - 4, "an open focus leaves incoming damage unchanged");
			})
			.thenExecuteFor(24, () -> helper.assertTrue(fight.folder.folderOpen() && fight.folder.folderChargeTicks() == 0,
				"the focus stays open during the pause"))
			.thenWaitUntil(() -> helper.assertTrue(fight.folder.folderChargeTicks() > 0, "the Folder shoots again without a second pulse"))
			.thenSucceed();
	}

	@GameTest(maxTicks = 100, padding = 40)
	public void folderLockedShotMissesSidestep(GameTestHelper helper) {
		folderAvoidsLockedShot(helper, false);
	}

	@GameTest(maxTicks = 100, padding = 40)
	public void folderWallStopsLaunchedBolt(GameTestHelper helper) {
		folderAvoidsLockedShot(helper, true);
	}

	private static void folderAvoidsLockedShot(GameTestHelper helper, boolean wall) {
		folderArena(helper);
		var fight = folderFight(helper, new Vec3(1.5, 1, 3.5), new Vec3(6.5, 1, 3.5));
		float health = fight.player.getHealth();
		fight.pulse(helper);
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(fight.folder.folderChargeTicks() == 23, "the aim is locked before release"))
			.thenExecute(() -> {
				if (!wall) place(helper, fight.player, new Vec3(6.5, 1, 5.5));
			})
			.thenWaitUntil(() -> helper.assertTrue(fight.folder.folderChargeTicks() == 0, "the bolt has been released"))
			.thenExecute(() -> {
				if (wall) {
					for (int y = 1; y <= 3; y++) helper.setBlock(5, y, 3, Blocks.STONE);
				}
			})
			.thenExecuteFor(28, () -> helper.assertTrue(fight.folder.getTarget() == fight.player
				&& fight.folder.folderOpen() && fight.player.getHealth() == health, "cover or a sidestep prevents bolt damage"))
			.thenSucceed();
	}

	@GameTest(maxTicks = 90, padding = 40)
	public void folderBackstepsFacingTargetAndPunchesAtContact(GameTestHelper helper) {
		folderArena(helper);
		var fight = folderFight(helper, new Vec3(3.5, 1, 3.5), new Vec3(7, 1, 3.5));
		Vec3 start = fight.folder.position();
		float health = fight.player.getHealth();
		fight.folder.setYRot(bearing(fight.folder, fight.player) + 180);
		fight.pulse(helper);
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(fight.folder.folderBacking()
				&& Mth.degreesDifferenceAbs(fight.folder.getYRot(), bearing(fight.folder, fight.player)) < 12,
				"the Folder turns before starting to retreat"))
			.thenExecuteFor(5, () -> helper.assertTrue(fight.folder.folderBacking()
				&& Mth.degreesDifferenceAbs(fight.folder.getYRot(), bearing(fight.folder, fight.player)) < 3,
				"the Folder retreats facing the player"))
			.thenExecute(() -> {
				helper.assertTrue(fight.folder.distanceToSqr(start) > .25, "backsteps move it more than half a block");
				fight.player.setPos(fight.folder.position().add(1.5, 0, 0));
			})
			.thenWaitUntil(() -> helper.assertTrue(fight.folder.folderMeleeTicks() > 0 && !fight.folder.folderBacking(),
				"contact stops the retreat and starts the punch"))
			.thenWaitUntil(() -> helper.assertTrue(fight.player.getHealth() < health && fight.folder.folderMeleeTicks() >= 8,
				"the animated punch deals melee damage"))
			.thenExecute(() -> place(helper, fight.player, new Vec3(7, 1, 3.5)))
			.thenWaitUntil(() -> helper.assertTrue(fight.folder.folderChargeTicks() > 0,
				"the Folder returns to ranged combat after separation"))
			.thenSucceed();
	}

	@GameTest(maxTicks = 65, padding = 40)
	public void folderDoesNotBackThroughWall(GameTestHelper helper) {
		folderBlockedRetreat(helper, true);
	}

	@GameTest(maxTicks = 65, padding = 40)
	public void folderDoesNotBackOverEdge(GameTestHelper helper) {
		folderBlockedRetreat(helper, false);
	}

	private static void folderBlockedRetreat(GameTestHelper helper, boolean wall) {
		folderArena(helper);
		for (int z = 2; z <= 4; z++) {
			if (wall) {
				helper.setBlock(2, 1, z, Blocks.STONE);
				helper.setBlock(2, 2, z, Blocks.STONE);
			} else {
				helper.setBlock(2, 0, z, Blocks.AIR);
			}
		}
		var fight = folderFight(helper, new Vec3(3.45, 1, 3.5), new Vec3(6.5, 1, 3.5));
		Vec3 start = fight.folder.position();
		fight.pulse(helper);
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(fight.folder.folderChargeTicks() > 0, "an unsafe backstep gives way to charging"))
			.thenExecuteFor(16, () -> helper.assertTrue(!fight.folder.folderBacking() && fight.folder.distanceToSqr(start) < .002,
				"the Folder stays on its tile when the next step is unsafe"))
			.thenSucceed();
	}

	@GameTest(maxTicks = 45, padding = 40)
	public void folderHearsCommittedPulseBeyondStrongPulseRange(GameTestHelper helper) {
		folderArena(helper);
		helper.setBlock(22, 0, 3, Blocks.STONE);
		var fight = folderFight(helper, new Vec3(2.5, 1, 3.5), new Vec3(22.5, 1, 3.5));
		helper.assertTrue(fight.folder.getTarget() == null && fight.folder.distanceTo(fight.player) > 16,
			"the player starts outside ordinary pulse range with no existing aggro");
		fight.pulse(helper);
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(fight.folder.getTarget() == fight.player && fight.folder.folderOpen(),
				"a confirmed Ether pulse directly engages the Folder at twenty blocks"))
			.thenSucceed();
	}

	@GameTest(maxTicks = 215, padding = 40)
	public void folderRetaliatesAgainstDistantArcherAndTimesOutInCover(GameTestHelper helper) {
		folderArena(helper);
		helper.setBlock(30, 0, 3, Blocks.STONE);
		var fight = folderFight(helper, new Vec3(2.5, 1, 3.5), new Vec3(30.5, 1, 3.5));
		var level = helper.getLevel();
		for (int y = 1; y <= 3; y++) {
			for (int x = 1; x <= 3; x++) {
				helper.setBlock(x, y, 2, Blocks.STONE);
				helper.setBlock(x, y, 4, Blocks.STONE);
				helper.setBlock(3, y, 3, Blocks.STONE);
				helper.setBlock(1, y, 3, Blocks.STONE);
			}
		}
		var arrow = new Arrow(level, fight.player, new ItemStack(Items.ARROW), new ItemStack(Items.BOW));
		helper.assertTrue(fight.folder.hurtServer(level, level.damageSources().arrow(arrow, fight.player), 2),
			"arrow damage from a player 28 blocks away is accepted");
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(fight.folder.getTarget() == fight.player && fight.folder.folderOpen(),
				"the Folder retaliates beyond the old follow range"))
			.thenExecuteFor(115, () -> helper.assertTrue(fight.folder.getTarget() == fight.player && fight.folder.folderOpen(),
				"the Folder keeps its target in cover beyond five seconds"))
			.thenWaitUntil(() -> helper.assertTrue(fight.folder.getTarget() == null && !fight.folder.folderOpen(),
				"when cover persists the target expires and the focus closes"))
			.thenSucceed();
	}

	@GameTest(maxTicks = 125, padding = 40)
	public void folderSeeksClearShotAroundCover(GameTestHelper helper) {
		folderArena(helper);
		for (int y = 1; y <= 3; y++) {
			for (int z = 2; z <= 4; z++) helper.setBlock(4, y, z, Blocks.STONE);
		}
		var fight = folderFight(helper, new Vec3(2.5, 1, 3.5), new Vec3(6.5, 1, 3.5));
		Vec3 start = fight.folder.position();
		helper.assertTrue(!fight.folder.hasLineOfSight(fight.player), "the stone screen hides the player");
		fight.pulse(helper);
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(fight.folder.folderChargeTicks() > 0 && fight.folder.hasLineOfSight(fight.player)
				&& fight.folder.distanceToSqr(start) > 1, "the Folder paths around the screen and begins shooting after finding a clear angle"))
			.thenSucceed();
	}

	@GameTest(maxTicks = 120, padding = 40)
	public void folderPrioritizesStrongThenNearPulseWithoutInterruptingShot(GameTestHelper helper) {
		folderArena(helper);
		var fight = folderFight(helper, new Vec3(1.5, 1, 3.5), new Vec3(7.25, 1, 3.5));
		var second = TestUtil.connect(helper);
		helper.runBeforeTestEnd(second::leave);
		var other = second.player();
		place(helper, other, new Vec3(3.5, 1, 6.5));
		var level = helper.getLevel();
		float health = fight.player.getHealth(), otherHealth = other.getHealth();
		SensitivePulses.committed(fight.player, level, fight.player.position(), 12);
		SensitivePulses.committed(other, level, other.position(), 2);
		helper.assertTrue(fight.folder.getTarget() == fight.player, "a nearby weak pulse cannot override a strong pulse");
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(fight.folder.folderChargeTicks() >= 21, "aim is locked"))
			.thenExecute(() -> {
				SensitivePulses.committed(other, level, other.position(), 12);
				SensitivePulses.committed(fight.player, level, fight.player.position(), 12);
				helper.assertTrue(fight.folder.getTarget() == fight.player && fight.folder.folderChargeTicks() >= 21,
					"even a stronger candidate waits for the ongoing shot");
			})
			.thenWaitUntil(() -> helper.assertTrue(fight.folder.getTarget() == other && fight.player.getHealth() < health
				&& other.getHealth() == otherHealth, "the original bolt lands and the newer, nearer equal pulse selects the next target"))
			.thenSucceed();
	}

	@GameTest(maxTicks = 100, padding = 40)
	public void folderKeepsPendingArcherWhenChargedTargetLeaves(GameTestHelper helper) {
		folderArena(helper);
		var fight = folderFight(helper, new Vec3(1.5, 1, 3.5), new Vec3(7.25, 1, 3.5));
		var archer = TestUtil.connect(helper);
		helper.runBeforeTestEnd(archer::leave);
		place(helper, archer.player(), new Vec3(6.75, 1, 6.75));
		fight.pulse(helper);
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(fight.folder.folderChargeTicks() >= 21, "the original shot has locked aim"))
			.thenExecute(() -> {
				var level = helper.getLevel();
				var arrow = new Arrow(level, archer.player(), new ItemStack(Items.ARROW), new ItemStack(Items.BOW));
				helper.assertTrue(fight.folder.hurtServer(level, level.damageSources().arrow(arrow, archer.player()), 2),
					"the second archer lands a shot during the charge");
				helper.assertTrue(fight.folder.getTarget() == fight.player, "the queued archer does not break the current shot");
				fight.player.setGameMode(GameType.CREATIVE);
			})
			.thenWaitUntil(() -> helper.assertTrue(fight.folder.getTarget() == archer.player() && fight.folder.folderOpen(),
				"when the original target becomes invalid, the active focus transfers to the queued archer"))
			.thenSucceed();
	}

	@GameTest(maxTicks = 150, padding = 40)
	public void folderBoltCanBeBlockedByFacingShield(GameTestHelper helper) {
		folderArena(helper);
		var fight = folderFight(helper, new Vec3(1.5, 1, 3.5), new Vec3(6.5, 1, 3.5));
		var shield = new ItemStack(Items.SHIELD);
		var player = fight.player;
		float health = player.getHealth();
		player.setItemSlot(EquipmentSlot.OFFHAND, shield);
		player.lookAt(Anchor.EYES, fight.folder.getEyePosition());
		player.startUsingItem(InteractionHand.OFF_HAND);
		// This test connection sends no movement packets to advance vanilla item use.
		for (int tick = 0; tick < 6; tick++) player.doTick();
		fight.pulse(helper);
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(player.getItemBlockingWith() != null, "the shield is fully raised"))
			.thenWaitUntil(() -> helper.assertTrue(shield.getDamageValue() > 0, "the shield absorbs the incoming bolt"))
			.thenExecute(() -> {
				helper.assertTrue(player.getHealth() == health, "a bolt striking the raised shield does no player damage");
				player.lookAt(Anchor.EYES, player.getEyePosition().add(player.position().subtract(fight.folder.position())));
			})
			.thenWaitUntil(() -> helper.assertTrue(player.getHealth() < health && player.getItemBlockingWith() != null,
				"the next bolt from behind hits even while the shield is raised"))
			.thenSucceed();
	}

	@GameTest(maxTicks = 60, padding = 40)
	public void folderKeepsFocusOpenWhileFloating(GameTestHelper helper) {
		folderArena(helper);
		for (BlockPos water : BlockPos.betweenClosed(new BlockPos(0, 1, 2), new BlockPos(3, 4, 5))) {
			helper.setBlock(water, Blocks.WATER);
		}
		var fight = folderFight(helper, new Vec3(1.5, 1, 3.5), new Vec3(6.5, 1, 3.5));
		helper.startSequence()
			.thenWaitUntil(() -> helper.assertTrue(folderFloats(fight.folder), "the vanilla float goal is active in deep water"))
			.thenExecute(() -> fight.pulse(helper))
			.thenWaitUntil(() -> helper.assertTrue(folderFloats(fight.folder) && fight.folder.folderOpen()
				&& fight.folder.folderChargeTicks() > 0, "the Folder charges with the focus open while swimming"))
			.thenSucceed();
	}

	private static boolean folderFloats(SensitiveMob folder) {
		return folder.getGoalSelector().getAvailableGoals().stream()
			.anyMatch(goal -> goal.isRunning() && goal.getGoal() instanceof FloatGoal);
	}

	private static void folderArena(GameTestHelper helper) {
		for (BlockPos floor : BlockPos.betweenClosed(new BlockPos(0, 0, 0), new BlockPos(7, 0, 7))) {
			helper.setBlock(floor, Blocks.STONE);
		}
	}

	private record FolderFight(SensitiveMob folder, ServerPlayer player) {
		void pulse(GameTestHelper helper) {
			SensitivePulses.committed(player, helper.getLevel(), player.position(), 4);
		}
	}

	private static FolderFight folderFight(GameTestHelper helper, Vec3 mobPos, Vec3 playerPos) {
		var connection = TestUtil.connect(helper);
		helper.runBeforeTestEnd(connection::leave);
		place(helper, connection.player(), playerPos);
		var folder = spawn(helper, SensitiveKind.FOLDER, mobPos);
		helper.runBeforeTestEnd(folder::discard);
		return new FolderFight(folder, connection.player());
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
