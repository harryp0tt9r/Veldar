package dev.veldar.sensitive;

import java.nio.file.Files;
import java.util.UUID;
import java.util.function.BiPredicate;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

@SuppressWarnings("UnstableApiUsage")
public final class WatchmanClientGameTest implements FabricClientGameTest {
	private static final int GALLERY_FOV = 37;

	@Override
	public void runTest(ClientGameTestContext context) {
		try (var world = context.worldBuilder().create()) {
			world.getConnection().waitForChunksRender();
			var origin = makeScene(world);
			world.getConnection().waitForChunksRender();
			int fov = context.computeOnClient(mc -> mc.options.fov().get());
			var cameraType = context.computeOnClient(mc -> mc.options.getCameraType());
			context.getInput().pressKey(InputConstants.KEY_F1);
			try {
				encounter(context, world, origin, "original", 0, 0);
				encounter(context, world, origin, "tainted", 1, 4);
				encounter(context, world, origin, "warped", 2, 7);
			} finally {
				context.getInput().pressKey(InputConstants.KEY_F1);
				context.runOnClient(mc -> {
					mc.setCameraEntity(mc.player);
					mc.options.setCameraType(cameraType);
					mc.options.fov().set(fov);
				});
			}
		}
	}

	private static Vec3 makeScene(TestSingleplayerContext world) {
		return world.getServer().computeOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			var level = player.level();
			var origin = player.blockPosition().above(26);
			server.setDifficulty(Difficulty.NORMAL, true);
			server.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
			var source = server.createCommandSourceStack().withSuppressedOutput();
			server.getCommands().performPrefixedCommand(source, "time set 6000");
			server.getCommands().performPrefixedCommand(source, "weather clear");
			for (var pos : BlockPos.betweenClosed(origin.offset(-8, -1, -7), origin.offset(9, -1, 13))) {
				level.setBlockAndUpdate(pos, Blocks.SMOOTH_STONE.defaultBlockState());
			}
			for (var pos : BlockPos.betweenClosed(origin.offset(-8, 0, -7), origin.offset(-8, 4, 13))) {
				level.setBlockAndUpdate(pos, Blocks.STONE_BRICKS.defaultBlockState());
			}
			for (var pos : BlockPos.betweenClosed(origin.offset(-7, 0, -7), origin.offset(9, 4, -7))) {
				level.setBlockAndUpdate(pos, Blocks.STONE_BRICKS.defaultBlockState());
			}
			player.setGameMode(GameType.SPECTATOR);
			var feet = Vec3.atBottomCenterOf(origin.south(8));
			player.teleportTo(feet.x, feet.y, feet.z);
			return Vec3.atBottomCenterOf(origin);
		});
	}

	private static void encounter(ClientGameTestContext context, TestSingleplayerContext world, Vec3 origin,
			String variant, int stage, int uuidRoll) {
		String prefix = "watchman_" + variant + "_";
		var watchman = world.getServer().computeOnServer(server -> {
			var level = world.getConnection().getServerPlayer().level();
			var mob = SensitiveKind.WATCHMAN.type().create(level, EntitySpawnReason.COMMAND);
			var id = mob.getUUID();
			mob.setUUID(new UUID(id.getMostSignificantBits(), (id.getLeastSignificantBits() & ~7L) | uuidRoll));
			mob.snapTo(origin, 0, 0);
			mob.setYHeadRot(0);
			mob.setYBodyRot(0);
			mob.setNoAi(true);
			mob.setPersistenceRequired();
			level.addFreshEntity(mob);
			return mob;
		});
		int id = watchman.getId();
		try {
			await(context, id, prefix + "spawn", 60, (mc, mob) -> true);
			var rest = context.computeOnClient(mc -> readPose(mc, (SensitiveMob) mc.level.getEntity(id), stage));
			var middle = origin.add(0, 1.36, 0);
			pointCamera(context, middle, new Vec3(2.64, .24, 4.23));
			// The camera interpolates from the player's eye height to the marker's eye height.
			context.waitTicks(8);
			shot(context, prefix + "front");
			pointCamera(context, middle, new Vec3(-3.19, .7, -3.92));
			shot(context, prefix + "rear");
			context.runOnClient(mc -> mc.setCameraEntity(mc.player));

			// A movement power can leave its pulse origin to one side of the caster's final position.
			var pulse = origin.add(3.5, 0, 3.25);
			float expectedYaw = (float) Math.toDegrees(Math.atan2(origin.x - pulse.x, pulse.z - origin.z));
			var feet = origin.add(0, 0, 8);
			world.getServer().runOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				player.setGameMode(GameType.SURVIVAL);
				// An absolute teleport also resets the client's velocity from the preceding encounter.
				player.connection.teleport(feet.x, feet.y, feet.z, 180, 0);
				player.resetFallDistance();
				player.setInvulnerableTime(0);
				player.damageCooldownTime = 0;
				player.setHealth(player.getMaxHealth());
			});
			context.waitFor(mc -> !mc.player.isSpectator() && mc.player.onGround()
				&& mc.player.position().distanceToSqr(feet) < .0001
				&& mc.player.getDeltaMovement().horizontalDistanceSqr() < .000001, 30);
			context.waitTicks(3);
			float initialHealth = world.getServer().computeOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				if (!player.onGround() || player.position().distanceToSqr(feet) >= .0001
						|| player.getDeltaMovement().horizontalDistanceSqr() >= .000001
						|| player.isInvulnerable() || player.damageCooldownTime != 0) {
					throw new AssertionError(prefix + "caster did not settle at " + feet + ": " + combatState(watchman, player));
				}
				watchman.setNoAi(false);
				SensitivePulses.committed(player, player.level(), pulse, 3);
				return player.getHealth();
			});

			await(context, id, prefix + "gesture", 30, (mc, mob) -> reactionElapsed(mob) >= 4 && mob.reactionTicks() > 0);
			context.runOnClient(mc -> {
				var mob = (SensitiveMob) mc.level.getEntity(id);
				var pose = readPose(mc, mob, stage);
				if (reactionElapsed(mob) >= SensitiveMob.WATCHMAN_GESTURE_DURATION || pose.signalArm() > -1
						|| Mth.degreesDifferenceAbs(mob.watchmanPulseYaw(), expectedYaw) > 1
						|| Mth.degreesDifferenceAbs(pose.leftPlateYaw(), expectedYaw) > 6
						|| Mth.degreesDifferenceAbs(pose.rightPlateYaw(), expectedYaw) > 6
						|| origin.distanceToSqr(mob.position()) > .06) {
					throw new AssertionError(prefix + "gesture and plates at " + reactionElapsed(mob) + " expected yaw "
						+ expectedYaw + ", pose " + pose);
				}
			});
			phaseShot(context, world, prefix + "gesture", () -> trackWatchman(context, id, new Vec3(3.9, .65, 2.6)));

			await(context, id, prefix + "approach with a visible stride", 70, (mc, mob) ->
				mob.getZ() > origin.z + 1.2 && mob.watchmanAttackTicks() == 0 && Math.abs(readPose(mc, mob, stage).stride()) > .10f);
			phaseShot(context, world, prefix + "approach", () -> trackWatchman(context, id, new Vec3(4.1, .34, 2.7)));

			await(context, id, prefix + "windup", 90, (mc, mob) -> mob.watchmanAttackTicks() >= 8);
			context.runOnClient(mc -> {
				var mob = (SensitiveMob) mc.level.getEntity(id);
				var pose = readPose(mc, mob, stage);
				if (mob.watchmanAttackTicks() >= SensitiveMob.WATCHMAN_IMPACT_TICK
						|| pose.attackArm() < rest.attackArm() + .55f || mc.player.getHealth() < initialHealth) {
					throw new AssertionError(prefix + "windup at " + mob.watchmanAttackTicks() + ", pose " + pose);
				}
			});
			var windup = world.getServer().computeOnServer(server -> combatState(watchman, world.getConnection().getServerPlayer()));
			if (!windup.targetingCaster() || windup.distance() > 1.900001 || Math.abs(windup.height()) > 1.2
					|| windup.angle() > 28 || !windup.grounded() || windup.invulnerable() || windup.damageCooldown() != 0) {
				throw new AssertionError(prefix + "invalid target geometry or player state during windup: " + windup);
			}
			phaseShot(context, world, prefix + "windup", () -> {
				pointFightCamera(context, id);
				context.waitTicks(8);
			});

			await(context, id, prefix + "impact", 30, (mc, mob) -> mob.watchmanAttackTicks() >= SensitiveMob.WATCHMAN_IMPACT_TICK);
			context.runOnClient(mc -> {
				var mob = (SensitiveMob) mc.level.getEntity(id);
				var pose = readPose(mc, mob, stage);
				if (pose.attackArm() > rest.attackArm() - .8f) {
					throw new AssertionError(prefix + "impact at " + mob.watchmanAttackTicks() + ", pose " + pose);
				}
			});
			phaseShot(context, world, prefix + "impact", () -> pointFightCamera(context, id));
			world.getServer().runOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				var damage = player.getLastDamageSource();
				if (player.getHealth() >= initialHealth || damage == null || damage.getEntity() != watchman
						|| watchman.getZ() <= origin.z + 1.2) {
					throw new AssertionError(prefix + "the approaching Watchman did not deliver the captured blow"
						+ "; windup " + windup + "; after impact " + combatState(watchman, player)
						+ "; initial health " + initialHealth + "; damage " + damage);
				}
			});
		} finally {
			world.getServer().runOnServer(server -> {
				world.getConnection().getServerPlayer().setGameMode(GameType.SPECTATOR);
				watchman.discard();
			});
		}
	}

	private static int reactionElapsed(SensitiveMob mob) {
		return SensitiveMob.REACTION_DURATION - mob.reactionTicks();
	}

	private record CombatState(int phase, Vec3 guard, Vec3 caster, Vec3 casterVelocity, double distance, double height,
			float angle, boolean targetingCaster, boolean grounded, boolean invulnerable, int damageCooldown, float health) {}

	private static CombatState combatState(SensitiveMob watchman, ServerPlayer player) {
		Vec3 offset = player.position().subtract(watchman.position());
		float toCaster = (float) Math.toDegrees(Math.atan2(-offset.x, offset.z));
		return new CombatState(watchman.watchmanAttackTicks(), watchman.position(), player.position(), player.getDeltaMovement(),
			offset.horizontalDistance(), offset.y, Mth.degreesDifferenceAbs(watchman.getYRot(), toCaster), watchman.getTarget() == player,
			player.onGround(), player.isInvulnerable(), player.damageCooldownTime, player.getHealth());
	}

	private record Pose(float signalArm, float attackArm, float leftPlateYaw, float rightPlateYaw, float stride) {}

	private static Pose readPose(Minecraft client, SensitiveMob mob, int stage) {
		var renderer = (SensitiveRenderer) client.getEntityRenderDispatcher().getRenderer(mob);
		var state = renderer.createRenderState();
		renderer.extractRenderState(mob, state, 0);
		var model = renderer.getModel();
		model.setupAnim(state);
		var root = model.root();
		var body = root.getChild("body");
		for (var part : model.allParts()) {
			if ((part.hasChild("blight1") && part.getChild("blight1").visible != (stage >= 1))
					|| (part.hasChild("blight2") && part.getChild("blight2").visible != (stage >= 2))) {
				throw new AssertionError("incorrect blight visibility in stage " + stage);
			}
		}
		if (state.infection != stage || state.watchmanTicks != mob.watchmanAttackTicks()) {
			throw new AssertionError("renderer did not use the Watchman's received variant and attack phase");
		}
		float left = (float) Math.toDegrees(body.yRot + body.getChild("plate1").yRot) + state.bodyRot;
		float right = (float) Math.toDegrees(body.yRot + body.getChild("plate-1").yRot) + state.bodyRot;
		return new Pose(body.getChild("arm1").xRot, body.getChild("arm-1").xRot, left, right,
			root.getChild("leg1").xRot - root.getChild("leg-1").xRot);
	}

	private static void await(ClientGameTestContext context, int id, String phase, int ticks,
			BiPredicate<Minecraft, SensitiveMob> ready) {
		try {
			context.waitFor(mc -> mc.level.getEntity(id) instanceof SensitiveMob mob && ready.test(mc, mob), ticks);
		} catch (AssertionError timeout) {
			throw new AssertionError("did not receive " + phase, timeout);
		}
	}

	private static void phaseShot(ClientGameTestContext context, TestSingleplayerContext world, String name, Runnable aim) {
		// Screenshot readback can advance test ticks, so hold the server and client during capture.
		world.getServer().runOnServer(server -> server.tickRateManager().setFrozen(true));
		try {
			context.waitFor(mc -> mc.level.tickRateManager().isFrozen(), 20);
			aim.run();
			shot(context, name);
		} finally {
			context.runOnClient(mc -> mc.setCameraEntity(mc.player));
			world.getServer().runOnServer(server -> server.tickRateManager().setFrozen(false));
		}
	}

	private static void trackWatchman(ClientGameTestContext context, int id, Vec3 offset) {
		Vec3 middle = context.computeOnClient(mc -> mc.level.getEntity(id).position().add(0, 1.36, 0));
		pointCamera(context, middle, offset);
		context.waitTicks(8);
	}

	private static void pointCamera(ClientGameTestContext context, Vec3 target, Vec3 offset) {
		context.runOnClient(mc -> {
			mc.options.fov().set(GALLERY_FOV);
			mc.options.setCameraType(CameraType.FIRST_PERSON);
			var camera = new Marker(EntityTypes.MARKER, mc.level);
			camera.snapTo(target.add(offset).subtract(0, camera.getEyeHeight(), 0));
			camera.lookAt(EntityAnchorArgument.Anchor.EYES, target);
			camera.setOldPosAndRot();
			mc.setCameraEntity(camera);
		});
	}

	private static void pointFightCamera(ClientGameTestContext context, int id) {
		context.runOnClient(mc -> {
			// The client only draws the local player when it is the third-person camera subject.
			mc.options.fov().set(62);
			mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
			mc.player.setYRot(mc.level.getEntity(id).getYRot() - 78);
			mc.player.setXRot(8);
			mc.player.setOldPosAndRot();
			mc.setCameraEntity(mc.player);
		});
	}

	private static void shot(ClientGameTestContext context, String name) {
		if (!Files.isRegularFile(context.takeScreenshot(TestScreenshotOptions.of(name).withSize(1600, 900)))) {
			throw new AssertionError("missing screenshot " + name);
		}
	}
}
