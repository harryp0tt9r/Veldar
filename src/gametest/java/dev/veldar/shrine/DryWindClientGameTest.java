package dev.veldar.shrine;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import dev.veldar.Veldar;
import dev.veldar.item.VeldarItems;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

@SuppressWarnings("UnstableApiUsage")
public final class DryWindClientGameTest implements FabricClientGameTest {
	private static final int MAX_COMBAT_EXCHANGES = 600;
	private static final BlockPos ACTIVATION = arena(135, 38, 61);
	private static final BlockPos STONE = arena(135, 37, 63);
	private static final BlockPos LEVER = arena(128, 21, 45);
	private static final BlockPos CHEST = arena(15, 3, 43);
	private static final List<BlockPos> APPROACH = List.of(
		arena(135, 44, 129), arena(135, 50, 116), arena(135, 41, 94), arena(143, 38, 94),
		arena(143, 38, 90), arena(135, 38, 90), arena(135, 38, 65));
	private static final List<BlockPos> DESCENT = List.of(
		arena(149, 38, 64), arena(149, 38, 76), arena(183, 30, 76), arena(183, 20, 45),
		arena(175, 20, 44), arena(170, 20, 44), arena(130, 20, 45), arena(130, 20, 44));
	private static final List<BlockPos> GALLERY = List.of(
		arena(130, 20, 43), arena(41, 3, 43), arena(41, 3, 57), arena(17, 3, 57), arena(17, 3, 44));

	@Override
	public void runTest(ClientGameTestContext context) {
		String remote = System.getProperty("veldar.drywind.live", "");
		if (!remote.isBlank()) {
			runPair(context, remote);
			return;
		}
		TestWorldSave save;
		try (var world = context.worldBuilder().adjustSettings(settings -> {
			settings.setName("Veldar 0.9.4 — Суховей, 300 HP");
			settings.setSeed("27923");
			settings.setWorldType(settings.getNormalPresetList().stream()
				.filter(entry -> entry.preset() != null && entry.preset().is(WorldPresets.NORMAL)).findFirst().orElseThrow());
			settings.setGenerateStructures(true);
			settings.setDifficulty(Difficulty.EASY);
			settings.setGameMode(WorldCreationUiState.SelectedGameMode.SURVIVAL);
		}).create()) {
			world.getConnection().waitForChunksDownload();
			world.getServer().runOnServer(server -> setup(world.getConnection().getServerPlayer()));
			world.getConnection().waitForChunksRender();
			save = world.getWorldSave();
		}
		export(save, "Veldar-094-Balance-Dry-Wind");
		EncounterSnapshot snapshot;
		long fightStarted;
		try (var world = save.open()) {
			world.getConnection().waitForChunksRender();
			world.getServer().runOnServer(server -> equipDiamondArmor(world.getConnection().getServerPlayer()));
			context.getInput().lookAt(arena(135, 50, 116));
			context.takeScreenshot("094_route_approach");
			walk(context, APPROACH);
			walk(context, List.of(ACTIVATION));
			context.waitFor(mc -> spirit(mc.level.entitiesForRendering()) != null, 65);
			fightStarted = gameTime(context);
			fight(context, true, true);
			int fov = context.computeOnClient(mc -> mc.options.fov().get());
			context.runOnClient(mc -> mc.options.fov().set(90));
			try {
				context.takeScreenshot("094_route_summoned");
			} finally {
				context.runOnClient(mc -> mc.options.fov().set(fov));
			}
			snapshot = snapshot(world);
			check(snapshot.helpers().size() == 2, "one wave of two helpers is present before restart");
		}
		try (var world = save.open()) {
			world.getConnection().waitForChunksRender();
			context.waitFor(mc -> spirit(mc.level.entitiesForRendering()) != null, 65);
			check(snapshot.equals(snapshot(world)), "the unique boss and both helpers retain their UUIDs and the boss retains its health");
			fightUntil(context, true, false);
			Veldar.LOGGER.info("Solo diamond-armor iron-sword victory after {} game ticks", gameTime(context) - fightStarted);
			checkVictory(world);
			rewardAndExit(context, true, true);
			verifyForgeInput(world);
		}
		try (var world = save.open()) {
			world.getConnection().waitForChunksDownload();
			world.getServer().runOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				check(ShrineTrials.completed(player.level(), STONE), "victory survives a full restart");
				player.level().getChunk(CHEST);
				ShrineRewardChecks.assertSpent(player, CHEST, Veldar.id("dry_wind"));
			});
			assertNoSpiritOnApproach(context, world);
		}
		String fixtures = System.getenv("VELDAR_093_LEGACY_FIXTURES");
		if (fixtures != null) verifyLegacyFixtures(context, Path.of(fixtures));
		String oldArena = System.getenv("VELDAR_094_OLD_ARENA");
		if (oldArena != null) verifyPreviousRelease(context, Path.of(oldArena));
	}

	private static void verifyPreviousRelease(ClientGameTestContext context, Path source) {
		var save = loadFixture(context, source);
		try (var world = save.open()) {
			world.getConnection().waitForChunksRender();
			walk(context, APPROACH);
			walk(context, List.of(ACTIVATION));
			context.waitFor(mc -> spirit(mc.level.entitiesForRendering()) != null, 65);
			fight(context, false, false);
			checkVictory(world);
			rewardAndExit(context, true, true);
			verifyForgeInput(world);
		}
		Veldar.LOGGER.info("Verified the route and imprint on a copy of the 0.9.3 release arena");
	}

	private static void verifyLegacyFixtures(ClientGameTestContext context, Path fixtures) {
		TestWorldSave untouched = loadFixture(context, fixtures.resolve("Veldar-092-Dry-Wind"));
		try (var world = untouched.open()) {
			world.getConnection().waitForChunksDownload();
			world.getServer().runOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				check(player.level().getBlockState(STONE).is(ShrineTrials.STARTER), "the pre-0.9.3 stone survives");
				check(ShrineTrialData.get(player.level()).attempt(new ShrineTrialData.Site(player.level(), STONE)).isEmpty(),
					"the old world has no previous attempt");
				player.teleportTo(player.level(), ACTIVATION.getX() + .5, ACTIVATION.getY(), ACTIVATION.getZ() + .5, Set.of(), 90, 0, true);
			});
			context.waitFor(mc -> spirit(mc.level.entitiesForRendering()) != null, 120);
			check(context.computeOnClient(mc -> Veldar.id("dry_wind").equals(spirit(mc.level.entitiesForRendering()).masterId())),
				"an untouched old world starts the same encounter without a click");
		}
		TestWorldSave active = loadFixture(context, fixtures.resolve("Legacy-Active"));
		try (var world = active.open()) {
			world.getConnection().waitForChunksDownload();
			var oldId = world.getServer().computeOnServer(server -> {
				var level = world.getConnection().getServerPlayer().level();
				return ShrineTrialData.get(level).attempt(new ShrineTrialData.Site(level, STONE)).orElseThrow().boss();
			});
			context.waitFor(mc -> {
				var boss = spirit(mc.level.entitiesForRendering());
				return boss != null && boss.getMaxHealth() == DryWindSpirit.BOSS_MAX_HEALTH;
			}, 120);
			var migrated = snapshot(world);
			check(migrated.boss().equals(oldId) && Math.abs(migrated.health() - 29F * DryWindSpirit.BOSS_MAX_HEALTH / 42) < .01F,
				"an active 0.9.2 boss keeps its UUID and health percentage");
			var master = context.computeOnClient(mc -> spirit(mc.level.entitiesForRendering()).masterId());
			moveToLegacyGallery(world);
			context.waitFor(mc -> mc.level.getBlockState(CHEST).is(ShrineVault.BLOCK), 120);
			world.getServer().runOnServer(server -> {
				var level = world.getConnection().getServerPlayer().level();
				var vault = (ShrineVault.Vault) level.getBlockEntity(CHEST);
				check(vault != null && master.equals(vault.master()), "the migrated vault matches the already active master");
			});
		}
		TestWorldSave completed = loadFixture(context, fixtures.resolve("Legacy-Completed"));
		try (var world = completed.open()) {
			world.getConnection().waitForChunksDownload();
			world.getServer().runOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				var level = player.level();
				var site = new ShrineTrialData.Site(level, STONE);
				check(ShrineTrialData.get(level).imprint(site).orElseThrow().equals(Veldar.id("starfall")),
					"the completed 0.9.2 arena preserves its original Starfall reward");
			});
			assertNoSpiritOnApproach(context, world);
			moveToLegacyGallery(world);
			context.waitFor(mc -> mc.level.getBlockState(CHEST).is(ShrineVault.BLOCK), 120);
			world.getServer().runOnServer(server ->
				ShrineRewardChecks.assertSpent(world.getConnection().getServerPlayer(), CHEST, Veldar.id("starfall")));
		}
		Veldar.LOGGER.info("Verified untouched, active and completed 0.9.2 world copies");
	}

	private static void assertNoSpiritOnApproach(ClientGameTestContext context, TestSingleplayerContext world) {
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			var approach = Vec3.atBottomCenterOf(ACTIVATION);
			player.teleportTo(player.level(), approach.x, approach.y, approach.z, Set.of(), 90, 0, true);
		});
		world.getConnection().waitForChunksDownload();
		context.waitTicks(60);
		world.getServer().runOnServer(server -> {
			var level = world.getConnection().getServerPlayer().level();
			check(level.getEntities(DryWindSpirit.TYPE, DryWindSpirit::isAlive).stream()
				.noneMatch(spirit -> spirit.distanceToSqr(Vec3.atCenterOf(ACTIVATION)) < 28 * 28),
				"the conquered shrine does not reawaken on approach");
		});
	}

	private static void moveToLegacyGallery(TestSingleplayerContext world) {
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			var gallery = Vec3.atBottomCenterOf(GALLERY.getLast());
			player.teleportTo(player.level(), gallery.x, gallery.y, gallery.z, Set.of(), 0, 0, true);
		});
	}

	private static TestWorldSave loadFixture(ClientGameTestContext context, Path source) {
		TestWorldSave save;
		try (var empty = context.worldBuilder().create()) {
			save = empty.getWorldSave();
		}
		Path destination = save.getSaveDirectory();
		try {
			try (var paths = Files.walk(destination)) {
				for (Path file : paths.sorted(Comparator.reverseOrder()).toList()) {
					if (!file.equals(destination)) Files.delete(file);
				}
			}
			copySave(source, destination);
		} catch (IOException error) {
			throw new UncheckedIOException(error);
		}
		return save;
	}

	private static void runPair(ClientGameTestContext context, String address) {
		context.runOnClient(mc -> ConnectScreen.startConnecting(mc.gui.screen(), mc,
			ServerAddress.parseString(address), new ServerData("Veldar 0.9.4", address, ServerData.Type.OTHER), false, null));
		context.waitFor(mc -> mc.player != null && mc.level != null && mc.player.getX() >= 243 && mc.player.getMainHandItem().is(Items.IRON_SWORD), 3600);
		var host = context.computeOnClient(mc -> mc.player.getName().getString().equals("ReviewA"));
		context.getInput().lookAt(arena(135, 50, 116));
		context.takeScreenshot("094_route_pair_approach");
		walk(context, APPROACH);
		walk(context, List.of(host ? ACTIVATION : ACTIVATION.north(2)));

		context.waitFor(mc -> {
			var spirit = spirit(mc.level.entitiesForRendering());
			return spirit != null && spirit.getMaxHealth() == DryWindSpirit.BOSS_MAX_HEALTH;
		}, 600);
		long fightStarted = gameTime(context);
		fight(context, host, false);
		Veldar.LOGGER.info("Pair iron-equipment victory after {} game ticks", gameTime(context) - fightStarted);
		check(context.computeOnClient(mc -> mc.player.isAlive()), "the iron-equipped partner survives");
		if (!host) context.waitTicks(80);
		var earnedKey = context.computeOnClient(mc -> mc.player.getInventory()
			.contains(stack -> ShrineRewardChecks.isKey(stack, Veldar.id("dry_wind"))));
		rewardAndExit(context, host, earnedKey);
		context.runOnClient(mc -> {
			mc.level.disconnect(Component.empty());
			mc.disconnectWithSavingScreen();
		});
		context.waitFor(mc -> mc.level == null);
		context.setScreen(TitleScreen::new);
	}

	private static void rewardAndExit(ClientGameTestContext context, boolean opensGate, boolean collectsReward) {
		walk(context, List.of(APPROACH.getLast()));
		if (opensGate) {
			walk(context, DESCENT);
			context.getInput().lookAt(LEVER);
			context.takeScreenshot("094_route_shutter");
			useBlock(context, LEVER);
		} else {
			walk(context, DESCENT.subList(0, DESCENT.size() - 2));
			walk(context, List.of(LEVER.north(8).below()));
		}
		context.waitFor(mc -> mc.level.getBlockState(LEVER).getOptionalValue(
			net.minecraft.world.level.block.state.properties.BlockStateProperties.POWERED).orElse(false), 320);
		if (!opensGate) walk(context, DESCENT.subList(DESCENT.size() - 2, DESCENT.size()));
		context.waitFor(mc -> mc.level.getBlockState(arena(126, 18, 33)).is(Blocks.REDSTONE_BLOCK), 80);
		context.waitTicks(45);
		walk(context, GALLERY);
		context.getInput().lookAt(CHEST);
		context.takeScreenshot("094_route_reward_room");
		if (collectsReward) ShrineRewardChecks.collect(context, CHEST, Veldar.id("dry_wind"), "0910_dry_wind");
		ShrineRewardChecks.awaitOpen(context, CHEST);
		var returnRoute = new ArrayList<BlockPos>();
		returnRoute.addAll(APPROACH);
		returnRoute.addAll(DESCENT);
		returnRoute.addAll(GALLERY);
		Collections.reverse(returnRoute);
		walk(context, returnRoute);
	}

	private static void checkVictory(TestSingleplayerContext world) {
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			check(player.isAlive(), "the survival-equipped player survives");
			check(player.level().getEntities(DryWindSpirit.TYPE, DryWindSpirit::isAlive).isEmpty(), "the player defeats the spirit");
		});
	}

	private static void setup(ServerPlayer player) {
		var level = player.level();
		BlockPos start = arena(135, 44, 132);
		level.getChunk(start.getX() >> 4, start.getZ() >> 4);
		int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, start.getX(), start.getZ());
		check(y > level.getMinY(), "the start has solid terrain");
		player.teleportTo(level, start.getX() + .5, y, start.getZ() + .5, java.util.Set.of(), 90, 0, true);
		equip(player);
		BlockPos supply = start.east(2);
		int supplyY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, supply.getX(), supply.getZ());
		placeSupplyChest(level, supply.atY(supplyY));
		BlockPos armor = supply.south(2);
		int armorY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, armor.getX(), armor.getZ());
		placeDiamondArmorChest(level, armor.atY(armorY));
		level.getGameRules().set(GameRules.SPAWN_MOBS, false, level.getServer());
		level.getGameRules().set(GameRules.RESPAWN_RADIUS, 0, level.getServer());
		level.getServer().getCommands().performPrefixedCommand(level.getServer().createCommandSourceStack(),
			"setworldspawn " + start.getX() + " " + y + " " + start.getZ() + " 90 0");
		check(!level.getBlockState(STONE).is(ShrineTrials.STARTER), "the new structure has no trial button");
		check(level.getBlockState(CHEST).is(ShrineVault.BLOCK), "the seed naturally generates the reward vault");
	}

	static void equip(ServerPlayer player) {
		player.getInventory().setItem(0, new ItemStack(Items.IRON_SWORD));
		player.getInventory().setItem(1, new ItemStack(Items.COOKED_BEEF, 16));
		player.getInventory().setItem(2, new ItemStack(Items.BOW));
		player.getInventory().setItem(3, new ItemStack(Items.ARROW, 32));
		player.getInventory().setItem(4, new ItemStack(Items.SHIELD));
		player.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
		player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
		player.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
		player.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.IRON_LEGGINGS));
		player.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS));
	}

	static void placeSupplyChest(ServerLevel level, BlockPos position) {
		level.setBlockAndUpdate(position, Blocks.CHEST.defaultBlockState());
		var chest = (ChestBlockEntity) level.getBlockEntity(position);
		var kit = List.of(Items.IRON_HELMET, Items.IRON_CHESTPLATE, Items.IRON_LEGGINGS, Items.IRON_BOOTS,
			Items.IRON_SWORD, Items.SHIELD, Items.COOKED_BEEF, Items.BOW, Items.ARROW);
		for (int player = 0; player < 2; player++) {
			for (int slot = 0; slot < kit.size(); slot++) {
				Item item = kit.get(slot);
				chest.setItem(player * 9 + slot, new ItemStack(item, item == Items.ARROW ? 32 : item == Items.COOKED_BEEF ? 16 : 1));
			}
		}
		chest.setItem(18, new ItemStack(Items.SPECTRAL_ARROW, 16));
		var tipped = new ItemStack(Items.TIPPED_ARROW, 16);
		tipped.set(DataComponents.POTION_CONTENTS, new PotionContents(Potions.POISON));
		chest.setItem(19, tipped);
		chest.setItem(20, new ItemStack(Items.SHIELD));
		chest.setItem(21, new ItemStack(Items.SHIELD));
	}

	private static void equipDiamondArmor(ServerPlayer player) {
		player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
		player.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.DIAMOND_CHESTPLATE));
		player.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.DIAMOND_LEGGINGS));
		player.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.DIAMOND_BOOTS));
	}

	private static void placeDiamondArmorChest(ServerLevel level, BlockPos position) {
		level.setBlockAndUpdate(position, Blocks.CHEST.defaultBlockState());
		var chest = (ChestBlockEntity) level.getBlockEntity(position);
		var armor = List.of(Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS, Items.DIAMOND_BOOTS);
		for (int slot = 0; slot < armor.size(); slot++) {
			chest.setItem(slot, new ItemStack(armor.get(slot)));
			chest.setItem(9 + slot, new ItemStack(armor.get(slot)));
		}
	}

	private static void verifyForgeInput(TestSingleplayerContext world) {
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			var imprint = player.getInventory().getNonEquipmentItems().stream()
				.filter(stack -> ShrineRewardChecks.isImprint(stack, Veldar.id("dry_wind"))).findFirst().orElseThrow();
			var input = CraftingInput.of(2, 2, List.of(imprint, new ItemStack(Items.NETHERITE_INGOT),
				new ItemStack(Items.NETHERITE_INGOT), ItemStack.EMPTY));
			var mold = server.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, input, player.level())
				.map(holder -> holder.value().assemble(input)).orElse(ItemStack.EMPTY);
			check(mold.is(VeldarItems.MASTER_MOLD) && Veldar.id("dry_wind").equals(mold.get(MasterImprint.MASTER)),
				"the earned imprint makes the 0.9.1 forge mold with two Netherite ingots");
		});
	}

	static void useBlock(ClientGameTestContext context, BlockPos block) {
		Vec3 point = context.computeOnClient(mc -> {
			var bounds = mc.level.getBlockState(block).getShape(mc.level, block).bounds();
			var center = bounds.getCenter().add(block.getX(), block.getY(), block.getZ());
			return center;
		});
		lookAt(context, point, true);
		context.waitTicks(2);
		check(context.computeOnClient(mc -> mc.hitResult instanceof net.minecraft.world.phys.BlockHitResult hit
			&& hit.getBlockPos().equals(block)), "the player can reach " + block + " from "
				+ context.computeOnClient(mc -> mc.player.position()));
		context.getInput().pressKey(options -> options.keyUse);
	}

	private static void fight(ClientGameTestContext context, boolean capture, boolean stopAfterWave) {
		context.waitFor(mc -> spirit(mc.level.entitiesForRendering()) != null, 65);
		check(context.computeOnClient(mc -> spirit(mc.level.entitiesForRendering()).getMaxHealth()) == DryWindSpirit.BOSS_MAX_HEALTH,
			"Dry Wind has exactly 300 health");
		lookAtSpirit(context);
		if (capture) context.takeScreenshot("094_route_encounter");
		context.waitFor(mc -> {
			var spirit = spirit(mc.level.entitiesForRendering());
			return spirit != null && spirit.phase() == DryWindSpirit.Phase.WINDUP
				&& mc.level.getGameTime() - spirit.phaseStarted() >= 8;
		}, 120);
		lookAtSpirit(context);
		if (capture) context.takeScreenshot("094_route_windup");
		context.getInput().holdKey(options -> options.keyUse);
		try {
			context.waitFor(mc -> {
				var spirit = spirit(mc.level.entitiesForRendering());
				return spirit == null || spirit.phase() == DryWindSpirit.Phase.STRIKE;
			}, 60);
			if (capture) {
				context.waitTicks(2);
				context.takeScreenshot("094_route_strike");
			}
		} finally {
			context.getInput().releaseKey(options -> options.keyUse);
		}
		fightUntil(context, capture, stopAfterWave);
	}

	private static void fightUntil(ClientGameTestContext context, boolean capture, boolean stopAfterWave) {
		boolean capturedTransition = false;
		boolean capturedThrust = false;
		boolean capturedBeam = false;
		for (int exchange = 0; exchange < MAX_COMBAT_EXCHANGES; exchange++) {
			check(context.computeOnClient(mc -> mc.player.isAlive()), "the survival-equipped player survives");
			DryWindSpirit.Phase phase = context.computeOnClient(mc -> {
				var spirit = spirit(mc.level.entitiesForRendering());
				return spirit == null || !spirit.isAlive() ? null : spirit.phase();
			});
			if (phase == null) {
				check(!stopAfterWave, "the fight reached the phase-two wave before victory");
				return;
			}
			if (stopAfterWave && context.computeOnClient(mc -> {
				int count = 0;
				for (var entity : mc.level.entitiesForRendering()) {
					if (entity instanceof DryWindSpirit spirit && spirit.summoned() && spirit.isAlive()) count++;
				}
				return count == 2;
			})) {
				lookAtSpirit(context);
				return;
			}
			lookAtSpirit(context);
			if (capture && !capturedTransition && phase == DryWindSpirit.Phase.TRANSITION) {
				check(context.computeOnClient(mc -> spirit(mc.level.entitiesForRendering()).getHealth()) == DryWindSpirit.PHASE_THRESHOLD,
					"the live transition holds Dry Wind at exactly 150 HP");
				context.takeScreenshot("094_balance_threshold_150");
				capturedTransition = true;
			}
			if (capture && !stopAfterWave && !capturedThrust && phase == DryWindSpirit.Phase.WINDUP
					&& context.computeOnClient(mc -> spirit(mc.level.entitiesForRendering()).attack() == DryWindSpirit.Attack.THRUST)) {
				context.waitFor(mc -> {
					var boss = spirit(mc.level.entitiesForRendering());
					return boss == null || boss.phase() != DryWindSpirit.Phase.WINDUP
						|| mc.level.getGameTime() - boss.phaseStarted() >= 10;
				}, 25);
				if (context.computeOnClient(mc -> {
					var boss = spirit(mc.level.entitiesForRendering());
					return boss != null && boss.phase() == DryWindSpirit.Phase.WINDUP;
				})) {
					lookAtSpirit(context);
					context.takeScreenshot("099_dry_wind_thrust_windup");
					capturedThrust = true;
				}
			}
			if (capture && !stopAfterWave && !capturedBeam) {
				Vec3 focus = context.computeOnClient(mc -> {
					var boss = spirit(mc.level.entitiesForRendering());
					if (boss == null) return null;
					for (var entity : mc.level.entitiesForRendering()) {
						if (entity instanceof DryWindSpirit helper && helper.summoned() && helper.phase() == DryWindSpirit.Phase.CHANNEL) {
							return boss.position().lerp(helper.position(), .5).add(0, .9, 0);
						}
					}
					return null;
				});
				if (focus != null) {
					lookAt(context, focus, true);
					context.takeScreenshot("099_dry_wind_healing_beam");
					capturedBeam = true;
					lookAtSpirit(context);
				}
			}
			if (phase == DryWindSpirit.Phase.WINDUP || phase == DryWindSpirit.Phase.STRIKE) {
				defend(context);
				continue;
			}
			if (phase == DryWindSpirit.Phase.RECOVER && (replaceBrokenShield(context) || eatIfNeeded(context))) continue;
			if (phase == DryWindSpirit.Phase.TRANSITION) {
				context.waitTicks(4);
				continue;
			}
			if (lookAtCombatTarget(context) > 2.4) {
				context.getInput().holdKeyFor(options -> options.keyUp, 4);
				lookAtCombatTarget(context);
			}
			if (context.computeOnClient(mc -> mc.player.getAttackStrengthScale(0) >= .95F
				&& mc.hitResult instanceof EntityHitResult hit && hit.getEntity() instanceof DryWindSpirit)) {
				context.getInput().pressKey(options -> options.keyAttack);
			}
			context.waitTicks(3);
		}
		throw new AssertionError("Dry Wind did not fall within " + MAX_COMBAT_EXCHANGES + " exchanges");
	}

	private static void defend(ClientGameTestContext context) {
		boolean shieldReady = context.computeOnClient(mc -> mc.player.getOffhandItem().is(Items.SHIELD)
			&& !mc.player.getCooldowns().isOnCooldown(mc.player.getOffhandItem()));
		if (shieldReady) context.getInput().holdKey(options -> options.keyUse);
		try {
			if (!shieldReady) evade(context);
			context.waitFor(mc -> {
				var spirit = spirit(mc.level.entitiesForRendering());
				return spirit == null || spirit.phase() != DryWindSpirit.Phase.WINDUP
					&& spirit.phase() != DryWindSpirit.Phase.STRIKE;
			}, 80);
		} finally {
			if (shieldReady) context.getInput().releaseKey(options -> options.keyUse);
		}
	}

	private static void evade(ClientGameTestContext context) {
		var attack = context.computeOnClient(mc -> {
			var spirit = spirit(mc.level.entitiesForRendering());
			return spirit == null ? DryWindSpirit.Attack.SWEEP : spirit.attack();
		});
		if (attack == DryWindSpirit.Attack.THRUST) {
			context.getInput().holdKeyFor(options -> options.keyRight, 9);
			return;
		}
		float yaw = context.computeOnClient(mc -> mc.player.getYRot());
		context.getInput().lookAt(yaw + 180, 0);
		context.getInput().holdKey(options -> options.keySprint);
		try {
			context.getInput().holdKeyFor(options -> options.keyUp, 15);
		} finally {
			context.getInput().releaseKey(options -> options.keySprint);
		}
	}

	private static boolean replaceBrokenShield(ClientGameTestContext context) {
		if (!context.computeOnClient(mc -> mc.player.getOffhandItem().isEmpty()
				&& mc.player.getInventory().getItem(4).is(Items.SHIELD))) return false;
		context.getInput().pressKey(options -> options.keyHotbarSlots[4]);
		context.waitTicks(2);
		context.getInput().pressKey(options -> options.keySwapOffhand);
		context.waitTicks(2);
		context.getInput().pressKey(options -> options.keyHotbarSlots[0]);
		context.waitTicks(2);
		return true;
	}

	private static boolean eatIfNeeded(ClientGameTestContext context) {
		if (!context.computeOnClient(mc -> (mc.player.getFoodData().getFoodLevel() <= 16
				|| mc.player.getHealth() <= 14 && mc.player.getFoodData().getFoodLevel() < 20)
				&& mc.player.getInventory().getItem(1).is(Items.COOKED_BEEF))) return false;
		context.getInput().pressKey(options -> options.keyHotbarSlots[1]);
		context.waitTicks(2);
		context.getInput().holdKeyFor(options -> options.keyUse, 34);
		context.getInput().pressKey(options -> options.keyHotbarSlots[0]);
		context.waitTicks(2);
		return true;
	}

	private static long gameTime(ClientGameTestContext context) {
		return context.computeOnClient(mc -> mc.level.getGameTime());
	}

	private static DryWindSpirit spirit(Iterable<? extends net.minecraft.world.entity.Entity> entities) {
		for (var entity : entities) {
			if (entity instanceof DryWindSpirit spirit && !spirit.summoned()) return spirit;
		}
		return null;
	}

	private static void lookAtSpirit(ClientGameTestContext context) {
		Vec3 point = context.computeOnClient(mc -> {
			var spirit = spirit(mc.level.entitiesForRendering());
			return spirit == null ? null : spirit.position().add(0, 1.15, 0);
		});
		if (point != null) lookAt(context, point, true);
	}

	private static double lookAtCombatTarget(ClientGameTestContext context) {
		var aim = context.computeOnClient(mc -> {
			DryWindSpirit target = spirit(mc.level.entitiesForRendering());
			double closest = target == null ? 0 : mc.player.distanceTo(target);
			int priority = 0;
			for (var entity : mc.level.entitiesForRendering()) {
				if (!(entity instanceof DryWindSpirit helper) || !helper.summoned() || !helper.isAlive()
						|| !mc.player.hasLineOfSight(helper)) continue;
				double distance = mc.player.distanceTo(helper);
				int helperPriority = helper.phase() == DryWindSpirit.Phase.CHANNEL ? 2 : 1;
				if (distance <= 8 && (helperPriority > priority || helperPriority == priority && distance < closest)) {
					target = helper;
					closest = distance;
					priority = helperPriority;
				}
			}
			return target == null ? null : new CombatAim(target.position().add(0, target.summoned() ? .6 : 1.15, 0), closest);
		});
		if (aim == null) return 0;
		lookAt(context, aim.point(), true);
		return aim.distance();
	}

	private record CombatAim(Vec3 point, double distance) {
	}

	private static EncounterSnapshot snapshot(TestSingleplayerContext world) {
		return world.getServer().computeOnServer(server -> {
			var level = world.getConnection().getServerPlayer().level();
			var all = level.getEntities(DryWindSpirit.TYPE, DryWindSpirit::isAlive);
			var bosses = all.stream().filter(spirit -> !spirit.summoned()).toList();
			check(bosses.size() == 1, "there is exactly one shrine boss");
			var boss = bosses.getFirst();
			Set<UUID> helpers = all.stream().filter(DryWindSpirit::summoned).map(DryWindSpirit::getUUID).collect(Collectors.toSet());
			return new EncounterSnapshot(boss.getUUID(), boss.getHealth(), helpers);
		});
	}

	private record EncounterSnapshot(UUID boss, float health, Set<UUID> helpers) {
	}

	static void walk(ClientGameTestContext context, List<BlockPos> points) {
		for (BlockPos point : points) {
			Vec3 target = Vec3.atBottomCenterOf(point);
			int attempts = 0;
			double lastDistance = Double.POSITIVE_INFINITY;
			while (context.computeOnClient(mc -> mc.player.position().subtract(target).horizontalDistance()) > .44) {
				if (++attempts > 150) {
					throw new AssertionError("Walking to " + point + " stuck at " + context.computeOnClient(mc -> mc.player.position()));
				}
				lookAt(context, target, false);
				double distance = context.computeOnClient(mc -> mc.player.position().subtract(target).horizontalDistance());
				boolean jump = lastDistance - distance < .04 && context.computeOnClient(mc -> mc.player.onGround());
				if (jump) context.getInput().holdKey(options -> options.keyJump);
				try {
					context.getInput().holdKeyFor(options -> options.keyUp, distance > 2 ? 8 : 2);
				} finally {
					if (jump) context.getInput().releaseKey(options -> options.keyJump);
				}
				lastDistance = distance;
			}
			Veldar.LOGGER.info("Reached arena waypoint {}", point);
		}
	}

	static void lookAt(ClientGameTestContext context, Vec3 point, boolean pitch) {
		float[] angles = context.computeOnClient(mc -> {
			Vec3 delta = point.subtract(mc.player.getEyePosition());
			return new float[] {(float) Math.toDegrees(Math.atan2(-delta.x, delta.z)),
				pitch ? (float) Math.toDegrees(Math.atan2(-delta.y, delta.horizontalDistance())) : 7f};
		});
		context.getInput().lookAt(angles[0], angles[1]);
	}

	private static BlockPos arena(int x, int y, int z) {
		return new BlockPos(112 + z, 23 + y, 239 - x);
	}

	static void export(TestWorldSave save, String folder) {
		String destination = System.getProperty("veldar.drywind.demo", System.getenv("VELDAR_094_DEMO"));
		if (destination == null) return;
		try {
			Path output = Files.createDirectory(Files.createDirectories(Path.of(destination)).resolve(folder));
			copySave(save.getSaveDirectory(), output);
		} catch (IOException error) {
			throw new UncheckedIOException(error);
		}
	}

	private static void copySave(Path source, Path destination) throws IOException {
		try (var paths = Files.walk(source)) {
			for (Path file : paths.toList()) {
				if (file.getFileName().toString().equals("session.lock")) continue;
				Path target = destination.resolve(source.relativize(file));
				if (Files.isDirectory(file)) Files.createDirectories(target);
				else Files.copy(file, target);
			}
		}
	}

	private static void check(boolean condition, String reason) {
		if (!condition) throw new AssertionError(reason);
	}
}
