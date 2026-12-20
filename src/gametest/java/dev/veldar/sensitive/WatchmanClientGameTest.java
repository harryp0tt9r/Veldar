package dev.veldar.sensitive;

import java.util.UUID;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

@SuppressWarnings("UnstableApiUsage")
public final class WatchmanClientGameTest extends SensitiveCombatScene {
	@Override
	void encounter(ClientGameTestContext context, TestSingleplayerContext world, Vec3 origin,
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
		boolean naturalRegen = world.getServer().computeOnServer(server -> {
			var rules = server.getGameRules();
			boolean previous = rules.get(GameRules.NATURAL_HEALTH_REGENERATION);
			rules.set(GameRules.NATURAL_HEALTH_REGENERATION, false, server);
			return previous;
		});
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
			phaseShot(context, world, prefix + "gesture", () -> trackMob(context, id, 1.36, new Vec3(3.9, .65, 2.6)));

			await(context, id, prefix + "approach with a visible stride", 70, (mc, mob) ->
				mob.getZ() > origin.z + 1.2 && mob.watchmanAttackTicks() == 0 && Math.abs(readPose(mc, mob, stage).stride()) > .10f);
			phaseShot(context, world, prefix + "approach", () -> trackMob(context, id, 1.36, new Vec3(4.1, .34, 2.7)));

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
			checkDischarge(context, world, watchman, prefix, stage, rest, initialHealth);
		} finally {
			world.getServer().runOnServer(server -> {
				server.getGameRules().set(GameRules.NATURAL_HEALTH_REGENERATION, naturalRegen, server);
				world.getConnection().getServerPlayer().setGameMode(GameType.SPECTATOR);
				watchman.discard();
			});
		}
	}

	private static void checkDischarge(ClientGameTestContext context, TestSingleplayerContext world, SensitiveMob watchman,
			String prefix, int stage, Pose rest, float initialHealth) {
		int id = watchman.getId();
		int fire = SensitiveMob.WATCHMAN_DISCHARGE_FIRE;
		int duration = SensitiveMob.WATCHMAN_DISCHARGE_DURATION;
		var start = world.getServer().computeOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			var guard = watchman.position();
			var feet = guard.add(0, 0, 4);
			player.connection.teleport(feet.x, feet.y, feet.z, 180, 0);
			player.resetFallDistance();
			player.setInvulnerableTime(0);
			player.damageCooldownTime = 0;
			player.setHealth(initialHealth);
			return guard;
		});
		await(context, id, prefix + "discharge warning", 40, (mc, mob) -> mob.watchmanDischargeTicks() >= fire - 4);
		phaseShot(context, world, prefix + "discharge_warning", () -> {
			context.runOnClient(mc -> {
				var mob = (SensitiveMob) mc.level.getEntity(id);
				var pose = readPose(mc, mob, stage);
				if (pose.dischargeTicks() >= fire || pose.plateFlash() <= .25f || pose.plateFlash() >= 1
						|| pose.leftPlatePitch() < rest.leftPlatePitch() + .16f
						|| pose.rightPlatePitch() < rest.rightPlatePitch() + .16f
						|| Mth.degreesDifferenceAbs(pose.bodyYaw(), 0) > 6
						|| Mth.degreesDifferenceAbs(pose.leftPlateYaw(), 0) > 10
						|| Mth.degreesDifferenceAbs(pose.rightPlateYaw(), 0) > 10
						|| mc.player.getHealth() != initialHealth || mob.watchmanAttackTicks() != 0) {
					throw new AssertionError(prefix + "incorrect discharge warning pose or health: " + pose
						+ ", health " + mc.player.getHealth());
				}
			});
			world.getServer().runOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				var state = combatState(watchman, player);
				if (!state.targetingCaster() || !state.grounded() || state.invulnerable() || state.damageCooldown() != 0
						|| Math.abs(state.distance() - 4) > .05 || start.distanceToSqr(state.guard()) > .0025
						|| state.health() != initialHealth) {
					throw new AssertionError(prefix + "incorrect discharge warning geometry: " + state);
				}
			});
			pointDischargeCamera(context);
		});

		await(context, id, prefix + "discharge fire", 20, (mc, mob) -> mob.watchmanDischargeTicks() >= fire);
		phaseShot(context, world, prefix + "discharge_fire", () -> {
			context.runOnClient(mc -> {
				var pose = readPose(mc, (SensitiveMob) mc.level.getEntity(id), stage);
				float minFlash = pose.dischargeTicks() <= fire + 1 ? .95f : .49f;
				if (pose.dischargeTicks() < fire || pose.dischargeTicks() >= fire + 4 || pose.plateFlash() < minFlash
						|| Mth.degreesDifferenceAbs(pose.bodyYaw(), 0) > 6
						|| pose.leftPlatePitch() < rest.leftPlatePitch() + .16f
						|| pose.rightPlatePitch() < rest.rightPlatePitch() + .16f) {
					throw new AssertionError(prefix + "incorrect discharge fire pose: " + pose);
				}
			});
			world.getServer().runOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				var damage = player.getLastDamageSource();
				if (player.getHealth() != initialHealth - 4 || damage == null || damage.getEntity() != watchman) {
					throw new AssertionError(prefix + "discharge did not deal four damage on release: "
						+ combatState(watchman, player) + ", damage " + damage);
				}
			});
			pointDischargeCamera(context);
		});

		await(context, id, prefix + "discharge recovery", 25,
			(mc, mob) -> mob.watchmanDischargeTicks() >= duration - 5);
		phaseShot(context, world, prefix + "discharge_recovery", () -> {
			context.runOnClient(mc -> {
				var pose = readPose(mc, (SensitiveMob) mc.level.getEntity(id), stage);
				if (pose.dischargeTicks() < duration - 5 || pose.plateFlash() != 0
						|| Math.abs(pose.leftPlatePitch() - rest.leftPlatePitch()) > .12f
						|| Math.abs(pose.rightPlatePitch() - rest.rightPlatePitch()) > .12f
						|| mc.player.getZ() - start.z < 4.5 || mc.player.getHealth() != initialHealth - 4) {
					throw new AssertionError(prefix + "incorrect recovery pose or player response: " + pose
						+ ", player " + mc.player.position() + " at health " + mc.player.getHealth());
				}
			});
			pointDischargeCamera(context);
		});
		await(context, id, prefix + "discharge complete", 20, (mc, mob) -> mob.watchmanDischargeTicks() == 0);
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			if (player.getZ() - start.z < 4.5 || player.getHealth() != initialHealth - 4) {
				throw new AssertionError(prefix + "discharge did not move the player or repeated its damage: "
					+ combatState(watchman, player));
			}
		});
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

	private record Pose(float signalArm, float attackArm, float leftPlateYaw, float rightPlateYaw, float stride,
			float leftPlatePitch, float rightPlatePitch, float bodyYaw, float dischargeTicks, float plateFlash) {}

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
		if (state.infection != stage || state.watchmanTicks != mob.watchmanAttackTicks()
				|| state.dischargeTicks != mob.watchmanDischargeTicks()) {
			throw new AssertionError("renderer did not use the Watchman's received variant and attack phase");
		}
		var leftPlate = body.getChild("plate1");
		var rightPlate = body.getChild("plate-1");
		float left = (float) Math.toDegrees(body.yRot + leftPlate.yRot) + state.bodyRot;
		float right = (float) Math.toDegrees(body.yRot + rightPlate.yRot) + state.bodyRot;
		return new Pose(body.getChild("arm1").xRot, body.getChild("arm-1").xRot, left, right,
			root.getChild("leg1").xRot - root.getChild("leg-1").xRot, leftPlate.xRot, rightPlate.xRot,
			state.bodyRot, state.dischargeTicks, state.plateFlash);
	}

	private static void pointDischargeCamera(ClientGameTestContext context) {
		context.runOnClient(mc -> {
			mc.options.fov().set(90);
			mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
			mc.player.setYRot(-103);
			mc.player.setXRot(9);
			mc.player.setOldPosAndRot();
			mc.setCameraEntity(mc.player);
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

}
