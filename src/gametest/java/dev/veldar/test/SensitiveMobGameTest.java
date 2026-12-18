package dev.veldar.test;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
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
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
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
				first.leave();
				second.leave();
			}
		}, "windfall");
		helper.succeed();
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
				crawler.discard();
			}).thenSucceed();
	}

	@GameTest(maxTicks = 70, padding = 20)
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
			.thenExecuteFor(18, () -> {
				helper.assertTrue(caster.getHealth() == health && other.getHealth() == otherHealth,
					"the leap misses the sidestepping caster and does not attack the second player");
			})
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
