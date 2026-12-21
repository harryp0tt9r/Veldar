package dev.veldar.test;

import java.util.List;
import java.util.function.Consumer;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import dev.veldar.artifact.Artifacts;
import dev.veldar.data.MasterEntry;
import dev.veldar.mana.ManaService;
import dev.veldar.power.LoadoutService;
import dev.veldar.rumble.Radunitsa;
import dev.veldar.sign.SignIds;
import dev.veldar.sign.SignService;

public class RadunitsaGameTest {
	@GameTest
	public void onlyStageThreeTuningGrantsThePassiveAndSurvivesReload(GameTestHelper helper) {
		withShovel(helper, 2, scene -> {
			var registry = TestUtil.registry(helper);
			var id = TestUtil.id("earth_rumble");
			var old = scene.w().getMainHandItem();
			var before = Artifacts.data(old);
			helper.assertFalse(tune(scene), "stage II cannot unlock the combat add-on");
			helper.assertTrue(LoadoutService.sounding(scene.w(), Radunitsa.POWER) == null, "no passive at stage II");
			helper.assertTrue(command(scene, "veldar stage earth_rumble 3"), "the original reaches stage III");
			expectHit(scene, scene.level.damageSources().fall(), 8, 8, 0);
			helper.assertTrue(tune(scene), "the combat add-on opens separately");
			var ops = scene.level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
			var saved = MasterEntry.CODEC.encodeStart(ops, registry.entry(id)).getOrThrow();
			registry.restore(id, MasterEntry.CODEC.parse(ops, saved).getOrThrow());
			var stack = ItemStack.CODEC.parse(ops, ItemStack.CODEC.encodeStart(ops, old).getOrThrow()).getOrThrow();
			scene.w().setItemSlot(EquipmentSlot.MAINHAND, stack);
			expectHit(scene, scene.level.damageSources().fall(), 8, 2, 400);
			helper.assertTrue(Artifacts.data(stack).instance().equals(before.instance()), "the original shovel instance survives");
			helper.assertTrue(registry.entry(id).tuning().contains(Radunitsa.POWER), "the tuning survives serialization");
		});
	}

	@GameTest
	public void lightsRechargeSeparatelyAndRepulseCostsNothingExtra(GameTestHelper helper) {
		withShovel(helper, 3, scene -> {
			helper.assertTrue(tune(scene), "tuned");
			var zombie = scene.zombie(8);
			var hit = scene.level.damageSources().mobAttack(zombie);
			expectHit(scene, hit, 2, 2, 0);
			expectHit(scene, hit, 8, 2, 400);
			helper.assertTrue(zombie.getDeltaMovement().dot(zombie.position().subtract(scene.w().position())) > 0.5,
				"Repulse moves the attacker away from the wearer");
			helper.assertTrue(zombie.getHealth() == zombie.getMaxHealth(), "Repulse deals no damage");
			assertLights(scene, 1);
			scene.now += 100;
			expectHit(scene, hit, 3, 0, 400);
			assertLights(scene, 0);
			scene.now += 299;
			expectHit(scene, hit, 8, 8, 0);
			scene.now++;
			expectHit(scene, hit, 8, 2, 400);
			assertLights(scene, 0);
			expectHit(scene, hit, 8, 8, 0);
			scene.now += 100;
			expectHit(scene, hit, 8, 2, 400);
			assertLights(scene, 0);
		});
	}

	@GameTest
	public void repulseMovesAGroundedZombieTwoToThreeBlocks(GameTestHelper helper) {
		withShovel(helper, 3, scene -> {
			helper.assertTrue(tune(scene), "tuned");
			for (int x = 2; x <= 8; x++) helper.setBlock(new BlockPos(x, 0, 2), Blocks.STONE);
			var zombie = scene.zombie(8);
			zombie.setNoAi(false);
			zombie.removeAllGoals(goal -> true);
			var start = helper.absoluteVec(new Vec3(3.5, 1, 2.5));
			zombie.snapTo(start.x, start.y, start.z);
			zombie.setOnGround(true);
			expectHit(scene, scene.level.damageSources().mobAttack(zombie), 8, 2, 400);
			for (int tick = 0; tick < 20; tick++) zombie.tick();
			double distance = zombie.position().subtract(start).horizontalDistance();
			helper.assertTrue(distance >= 2 && distance <= 3, "grounded Repulse distance was " + distance);
		});
	}

	@GameTest
	public void excludesPlayerAndPeriodicDamageAndRespectsEtherFloor(GameTestHelper helper) {
		withShovel(helper, 3, scene -> {
			helper.assertTrue(tune(scene), "tuned");
			var enemy = scene.add(4.5, 2.5).player();
			var sources = scene.level.damageSources();
			var arrow = new Arrow(scene.level, enemy, new ItemStack(Items.ARROW), new ItemStack(Items.BOW));
			for (var source : List.of(sources.playerAttack(enemy), sources.arrow(arrow, enemy), sources.arrow(arrow, null),
				sources.explosion(enemy, enemy), sources.onFire(), sources.lava(), sources.wither(), sources.magic(),
				sources.thorns(enemy), sources.fellOutOfWorld(), sources.genericKill(), sources.starve())) {
				expectHit(scene, source, 8, 8, 0);
			}
			int floor = (ManaService.maxCenti(scene.w()) + 9) / 10;
			ManaService.set(scene.w(), floor + 399);
			expectHit(scene, sources.fall(), 8, 8, 0);
			helper.assertTrue(SignService.has(scene.w(), SignIds.RADUNITSA_SHORTFALL), "shortfall lights the HUD sign");
			ManaService.set(scene.w(), floor + 400);
			expectHit(scene, sources.fall(), 8, 2, 400);
			assertLights(scene, 1);
		});
	}

	@GameTest
	public void explosionsAndDistantArrowsAbsorbWithoutRepulse(GameTestHelper helper) {
		withShovel(helper, 3, scene -> {
			helper.assertTrue(tune(scene), "tuned");
			var sources = scene.level.damageSources();
			var zombie = scene.zombie(8);
			var arrow = new Arrow(scene.level, zombie, new ItemStack(Items.ARROW), new ItemStack(Items.BOW));
			expectHit(scene, sources.explosion(zombie, zombie), 8, 2, 400);
			helper.assertTrue(zombie.getDeltaMovement().equals(Vec3.ZERO), "no Repulse for a blast");
			zombie.setPos(scene.w().position().add(7, 0, 0));
			expectHit(scene, sources.arrow(arrow, zombie), 8, 2, 400);
			helper.assertTrue(zombie.getDeltaMovement().equals(Vec3.ZERO), "no Repulse past 6 blocks");
			scene.now += 400;
			zombie.setPos(scene.w().position().add(6, 0, 0));
			expectHit(scene, sources.arrow(arrow, zombie), 8, 2, 400);
			helper.assertTrue(zombie.getDeltaMovement().x > 0.5, "Repulse still applies at 6 blocks");
			var boss = scene.spawn(EntityTypes.WARDEN);
			expectHit(scene, sources.mobAttack(boss), 8, 2, 400);
			helper.assertTrue(boss.getDeltaMovement().equals(Vec3.ZERO), "the boss stays where it stands");
			scene.now += 400;
			var villager = scene.spawn(EntityTypes.VILLAGER);
			var golem = scene.spawn(EntityTypes.IRON_GOLEM);
			// Use a villager as the source to exercise eligibility without relying on villagers attacking in vanilla.
			expectHit(scene, sources.mobAttack(villager), 8, 2, 400);
			expectHit(scene, sources.mobAttack(golem), 8, 2, 400);
			helper.assertTrue(villager.getDeltaMovement().equals(Vec3.ZERO) && golem.getDeltaMovement().equals(Vec3.ZERO),
				"Repulse excludes villagers and golems");
			scene.now += 400;
			var wolf = scene.spawn(EntityTypes.WOLF);
			wolf.tame(scene.w());
			expectHit(scene, sources.mobAttack(wolf), 8, 2, 400);
			helper.assertTrue(wolf.getDeltaMovement().equals(Vec3.ZERO), "Repulse excludes pets");
			var bee = scene.spawn(EntityTypes.BEE);
			expectHit(scene, sources.sting(bee), 8, 2, 400);
		});
	}

	private static void withShovel(GameTestHelper helper, int stage, Consumer<RescueScene> run) {
		TestUtil.withMasters(helper, () -> {
			try (var scene = new RescueScene(helper, player -> ItemStack.EMPTY)) {
				var previous = Radunitsa.setClock(server -> scene.now);
				try {
					scene.w().setItemSlot(EquipmentSlot.MAINHAND,
						TestUtil.master(helper, "earth_rumble", scene.w().nameAndId(), stage));
					ChillTestUtil.credits(scene.w(), 40);
					ManaService.fill(scene.w());
					run.accept(scene);
				} finally {
					Radunitsa.setClock(previous);
				}
			}
		}, "earth_rumble");
		helper.succeed();
	}

	private static boolean tune(RescueScene scene) {
		return command(scene, "veldar tune earth_rumble veldar:radunitsa_guard");
	}

	private static boolean command(RescueScene scene, String command) {
		return TestUtil.command(scene.server, scene.server.createCommandSourceStack(), command).succeeded();
	}

	private static void expectHit(RescueScene scene, DamageSource source, float incoming, float lost, int cost) {
		var player = scene.w();
		int before = ManaService.centi(player);
		player.setHealth(20);
		RescueScene.hit(player, source, incoming);
		scene.helper.assertTrue(player.getHealth() == 20 - lost, "health after " + source.getMsgId() + ": " + player.getHealth());
		scene.helper.assertTrue(ManaService.centi(player) == before - cost, "Ether after " + source.getMsgId());
	}

	private static void assertLights(RescueScene scene, int count) {
		scene.helper.assertTrue(SignService.signs(scene.w()).stream()
			.anyMatch(sign -> sign.id().equals(SignIds.RADUNITSA_LIGHTS) && sign.number() == count),
			"the HUD shows " + count + " lights");
	}
}
