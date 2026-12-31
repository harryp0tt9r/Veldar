package dev.veldar.shrine;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import dev.veldar.Veldar;
import dev.veldar.test.TestUtil;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundBossEventPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

@SuppressWarnings("UnstableApiUsage")
public final class ArenaDuoClientGameTest implements FabricClientGameTest {
	private static final List<ShrineMasters> MASTERS = List.of(ShrineMasters.WINDFALL, ShrineMasters.STORM_PETREL);
	private static final Map<ShrineMasters, Arena> ARENAS = Map.of(
		ShrineMasters.WINDFALL, new Arena(new BlockPos(-393, 65, 2575), Rotation.NONE),
		ShrineMasters.STORM_PETREL, new Arena(new BlockPos(3080, 60, -5344), Rotation.CLOCKWISE_180)
	);

	@Override
	public void runTest(ClientGameTestContext context) {
		TestWorldSave save;
		try (var world = context.worldBuilder().adjustSettings(settings -> {
			settings.setName("Veldar 0.9.5 — Бурелом и Буревестник");
			settings.setSeed("27913");
			settings.setWorldType(settings.getNormalPresetList().stream()
				.filter(entry -> entry.preset() != null && entry.preset().is(WorldPresets.NORMAL)).findFirst().orElseThrow());
			settings.setGenerateStructures(true);
			settings.setDifficulty(Difficulty.NORMAL);
			settings.setGameMode(WorldCreationUiState.SelectedGameMode.SURVIVAL);
			settings.setAllowCommands(true);
		}).create()) {
			world.getConnection().waitForChunksDownload();
			world.getServer().runOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				var level = player.level();
				level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
				level.getGameRules().set(GameRules.RESPAWN_RADIUS, 0, server);
				level.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
				for (var master : MASTERS.reversed()) {
					var arena = ARENAS.get(master);
					enter(player, arena);
					var supply = arena.at(137, 44, 132);
					DryWindClientGameTest.placeSupplyChest(level, supply.atY(level.getHeight(
						Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, supply.getX(), supply.getZ())));
					Veldar.LOGGER.info("0.9.5 demo {} starts at {}", master.id(), player.blockPosition());
				}
				DryWindClientGameTest.equip(player);
				var start = player.blockPosition();
				server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),
					"setworldspawn " + start.getX() + " " + start.getY() + " " + start.getZ());
			});
			world.getConnection().waitForChunksRender();
			save = world.getWorldSave();
		}
		DryWindClientGameTest.export(save, "Veldar-095-Natural-Arenas");

		for (var master : MASTERS) exercise(context, save, ARENAS.get(master), master);
		try (var world = save.open()) {
			for (var master : MASTERS) verifyClaimPersists(world, ARENAS.get(master), master);
		}
	}

	private static void exercise(ClientGameTestContext context, TestWorldSave save, Arena arena, ShrineMasters master) {
		String frame = "095_natural_" + master.id().getPath();
		UUID bossId;
		try (var world = save.open()) {
			world.getServer().runOnServer(server -> enter(world.getConnection().getServerPlayer(), arena));
			world.getConnection().waitForChunksRender();
			context.getInput().lookAt(arena.at(135, 50, 116));
			context.takeScreenshot(frame + "_approach");
			DryWindClientGameTest.walk(context, List.of(arena.at(135, 44, 129), arena.at(135, 50, 116),
				arena.at(135, 41, 94), arena.at(143, 38, 94), arena.at(143, 38, 90), arena.at(135, 38, 90),
				arena.at(135, 38, 65), arena.at(135, 38, 61)));
			context.waitFor(mc -> spirit(mc.level.entitiesForRendering(), master) != null, 120);
			aim(context, master);
			context.takeScreenshot(frame + "_encounter");
			bossId = world.getServer().computeOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				var level = player.level();
				var boss = boss(level, arena);
				check(boss.masterId().equals(master.id()), "the natural arena selects " + master);
				check(boss.getMaxHealth() == 300, "the native encounter uses the shared 300 HP baseline");
				return boss.getUUID();
			});
			openingExchange(context, world, arena, master);
			hitUntil(context, world, arena, master, true, null);
			aim(context, master);
			context.takeScreenshot(frame + "_second_phase");
		}
		try (var world = save.open()) {
			world.getConnection().waitForChunksRender();
			context.waitFor(mc -> {
				var spirit = spirit(mc.level.entitiesForRendering(), master);
				return spirit != null && spirit.getUUID().equals(bossId) && spirit.secondPhase() && spirit.getHealth() <= 150;
			}, 125);
			var partner = world.getServer().computeOnServer(server -> {
				var level = world.getConnection().getServerPlayer().level();
				var connection = TestUtil.connect(level, Vec3.atBottomCenterOf(arena.at(137, 38, 63)), "ArenaPartner");
				connection.player().setGameMode(GameType.SURVIVAL);
				connection.player().connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
				DryWindClientGameTest.equip(connection.player());
				return connection;
			});
			try {
				context.waitTicks(8);
				world.getServer().runOnServer(server -> {
					var level = world.getConnection().getServerPlayer().level();
					var link = boss(level, arena).getAttachedOrThrow(ShrineTrials.BOSS);
					check(ShrineTrials.participants(level, link).size() == 2, "both players share the natural arena");
					check(!TestUtil.Connected.only(partner.sent(), ClientboundBossEventPacket.class).isEmpty(),
						"the partner receives the boss bar over the connection");
				});
				hitUntil(context, world, arena, master, false, partner.player());
				world.getServer().runOnServer(server -> {
					var level = world.getConnection().getServerPlayer().level();
					check(ShrineTrials.completed(level, arena.starter()), "victory is stored for " + master);
				});
			} finally {
				world.getServer().runOnServer(server -> partner.leave());
			}
			reward(context, arena, master, frame);
		}
	}

	// Measure the opening with ordinary client movement and a real sword swing.
	private static void openingExchange(ClientGameTestContext context, TestSingleplayerContext world, Arena arena,
			ShrineMasters master) {
		float playerHealth = context.computeOnClient(mc -> mc.player.getHealth());
		DryWindClientGameTest.walk(context, List.of(arena.at(135, 38, 64)));
		context.waitFor(mc -> mc.player.getHealth() < playerHealth, 160);
		float damageTaken = playerHealth - context.computeOnClient(mc -> mc.player.getHealth());
		check(damageTaken > 0 && damageTaken <= master.damage, "the opening hit in iron armour stays within its damage profile");
		float bossHealth = world.getServer().computeOnServer(server ->
			boss(world.getConnection().getServerPlayer().level(), arena).getHealth());
		for (int attempt = 0; attempt < 24; attempt++) {
			check(context.computeOnClient(mc -> mc.player.isAlive()), "the iron-equipped player survives the opening");
			aim(context, master);
			if (context.computeOnClient(mc -> mc.hitResult instanceof EntityHitResult hit
				&& hit.getEntity() instanceof DryWindSpirit spirit && spirit.masterId().equals(master.id()))) {
				context.getInput().pressKey(options -> options.keyAttack);
				context.waitTicks(4);
				float remaining = world.getServer().computeOnServer(server ->
					boss(world.getConnection().getServerPlayer().level(), arena).getHealth());
				if (remaining < bossHealth) {
					Veldar.LOGGER.info("0.9.5 live opening {}: {} HP received in iron armour, {} HP dealt by sword",
						master.id(), damageTaken, bossHealth - remaining);
					return;
				}
			} else {
				context.getInput().holdKeyFor(options -> options.keyUp, 4);
			}
		}
		throw new AssertionError("The sword could not reach " + master + " in the opening exchange");
	}

	// Drive the damage with credited, spaced hits to exercise health, phase, reload and reward independently of aiming.
	private static void hitUntil(ClientGameTestContext context, TestSingleplayerContext world, Arena arena,
			ShrineMasters master, boolean phaseTwo, ServerPlayer partner) {
		for (int swing = 0; swing < 46; swing++) {
			boolean partnerTurn = partner != null && swing % 2 == 1;
			boolean done = world.getServer().computeOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				var level = player.level();
				var boss = boss(level, arena);
				if (boss == null || !boss.isAlive()) return !phaseTwo;
				if (phaseTwo && boss.secondPhase()) return true;
				check(boss.masterId().equals(master.id()), "only the naturally selected boss is hit");
				check(player.isAlive() && ShrineTrials.inArena(player, boss.getAttachedOrThrow(ShrineTrials.BOSS)),
					"the player stays in the natural arena during the exchange");
				player.setHealth(player.getMaxHealth());
				if (partner != null) {
					check(partner.isAlive() && ShrineTrials.inArena(partner, boss.getAttachedOrThrow(ShrineTrials.BOSS)),
						"the partner stays in the natural arena during the exchange");
					partner.setHealth(partner.getMaxHealth());
				}
				boss.hurtServer(level, level.damageSources().playerAttack(partnerTurn ? partner : player), 18);
				return false;
			});
			if (done) return;
			context.waitTicks(11);
		}
		throw new AssertionError(master + " did not reach " + (phaseTwo ? "phase two" : "victory"));
	}

	private static void reward(ClientGameTestContext context, Arena arena, ShrineMasters master, String frame) {
		DryWindClientGameTest.walk(context, List.of(arena.at(135, 38, 65), arena.at(149, 38, 64),
			arena.at(149, 38, 76), arena.at(183, 30, 76), arena.at(183, 20, 45), arena.at(175, 20, 44),
			arena.at(170, 20, 44), arena.at(130, 20, 45), arena.at(130, 20, 44)));
		DryWindClientGameTest.useBlock(context, arena.at(128, 21, 45));
		context.waitFor(mc -> mc.level.getBlockState(arena.at(128, 21, 45)).getOptionalValue(BlockStateProperties.POWERED)
			.orElse(false), 80);
		context.waitFor(mc -> mc.level.getBlockState(arena.at(126, 18, 33)).is(Blocks.REDSTONE_BLOCK), 80);
		context.waitTicks(45);
		DryWindClientGameTest.walk(context, List.of(arena.at(130, 20, 43), arena.at(41, 3, 43), arena.at(41, 3, 57),
			arena.at(17, 3, 57), arena.at(17, 3, 44)));
		DryWindClientGameTest.useBlock(context, arena.at(15, 3, 43));
		context.waitFor(mc -> mc.gui.screen() instanceof ContainerScreen, 80);
		context.waitFor(mc -> ((ContainerScreen) mc.gui.screen()).getMenu().slots.stream()
			.limit(27).anyMatch(slot -> master.id().equals(slot.getItem().get(MasterImprint.MASTER))), 80);
		context.takeScreenshot(frame + "_imprint");
		context.runOnClient(mc -> {
			var menu = ((ContainerScreen) mc.gui.screen()).getMenu();
			var items = menu.slots.stream().limit(27).filter(slot -> !slot.getItem().isEmpty()).toList();
			check(items.size() == 1 && items.getFirst().getItem().getCount() == 1, "the chest holds exactly one imprint");
			mc.gameMode.handleContainerInput(menu.containerId, items.getFirst().index, 0, ContainerInput.QUICK_MOVE, mc.player);
		});
		context.waitFor(mc -> ((ContainerScreen) mc.gui.screen()).getMenu().slots.stream()
			.limit(27).allMatch(slot -> slot.getItem().isEmpty()), 60);
		context.getInput().pressKey(options -> options.keyInventory);
	}

	private static void verifyClaimPersists(TestSingleplayerContext world, Arena arena, ShrineMasters master) {
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			var level = player.level();
			var reward = arena.at(15, 3, 43);
			var chunk = ChunkPos.containing(reward);
			level.getChunk(chunk.x(), chunk.z());
			var chest = (ChestBlockEntity) level.getBlockEntity(reward);
			ShrineTrials.open(player, chest);
			check(chest.isEmpty(), "reopened " + master + " chest stays empty");
			int retainedImprints = player.getInventory().getNonEquipmentItems().stream()
				.filter(stack -> MasterImprint.master(stack).filter(definition -> master.id().equals(definition.id())).isPresent())
				.mapToInt(stack -> stack.getCount()).sum();
			check(retainedImprints == 1, "one imprint with the recognized master ID survives restart");
			check(ShrineTrials.completed(level, arena.starter()), "victory for " + master + " survives restart");
			var activation = Vec3.atBottomCenterOf(arena.at(135, 38, 61));
			player.teleportTo(level, activation.x, activation.y, activation.z, Set.of(), 0, 0, true);
		});
		world.getConnection().waitForChunksDownload();
		world.getServer().runOnServer(server -> {
			var level = world.getConnection().getServerPlayer().level();
			check(level.getEntities(DryWindSpirit.TYPE, spirit -> spirit.isAlive() && spirit.masterId().equals(master.id())
				&& spirit.distanceToSqr(Vec3.atBottomCenterOf(arena.at(135, 38, 67))) < 256).isEmpty(),
				"the defeated " + master + " is absent from the revisited arena");
		});
	}

	private static void aim(ClientGameTestContext context, ShrineMasters master) {
		var point = context.computeOnClient(mc -> {
			var boss = spirit(mc.level.entitiesForRendering(), master);
			return boss == null ? mc.player.getEyePosition().add(mc.player.getLookAngle()) : boss.position().add(0, 1.3, 0);
		});
		DryWindClientGameTest.lookAt(context, point, true);
	}

	private static void enter(ServerPlayer player, Arena arena) {
		var level = player.level();
		BlockPos start = arena.at(135, 44, 132);
		var chunk = ChunkPos.containing(start);
		level.getChunk(chunk.x(), chunk.z());
		int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
			start.getX(), start.getZ());
		check(y > level.getMinY(), "the natural approach offers solid terrain");
		var direction = Vec3.atBottomCenterOf(arena.starter()).subtract(Vec3.atBottomCenterOf(start));
		float yaw = (float) Math.toDegrees(Math.atan2(-direction.x, direction.z));
		player.teleportTo(level, start.getX() + .5, y, start.getZ() + .5, Set.of(), yaw, 0, true);
		check(!level.getBlockState(arena.starter()).is(ShrineTrials.STARTER), "the authored arena has no start button");
		var reward = arena.at(15, 3, 43);
		var rewardChunk = ChunkPos.containing(reward);
		level.getChunk(rewardChunk.x(), rewardChunk.z());
		check(level.getBlockState(reward).is(Blocks.CHEST), "the authored arena has its reward chest");
	}

	private static DryWindSpirit boss(ServerLevel level, Arena arena) {
		return ShrineTrialData.get(level).attempt(new ShrineTrialData.Site(level, arena.starter()))
			.map(attempt -> level.getEntity(attempt.boss())).filter(DryWindSpirit.class::isInstance)
			.map(DryWindSpirit.class::cast).orElse(null);
	}

	private static DryWindSpirit spirit(Iterable<? extends net.minecraft.world.entity.Entity> entities, ShrineMasters master) {
		for (var entity : entities) {
			if (entity instanceof DryWindSpirit spirit && spirit.isAlive() && spirit.masterId().equals(master.id())) return spirit;
		}
		return null;
	}

	private static void check(boolean condition, String reason) {
		if (!condition) throw new AssertionError(reason);
	}

	private record Arena(BlockPos starter, Rotation rotation) {
		BlockPos at(int x, int y, int z) {
			return starter.offset(new BlockPos(x - 135, y - 37, z - 63).rotate(rotation));
		}
	}
}
