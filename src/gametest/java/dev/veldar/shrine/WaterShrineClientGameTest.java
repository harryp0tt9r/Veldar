package dev.veldar.shrine;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import dev.veldar.Veldar;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.Vec3;

@SuppressWarnings("UnstableApiUsage")
public final class WaterShrineClientGameTest implements FabricClientGameTest {
	private static final List<Booth> BOOTHS = List.of(
		new Booth(ShrineMasters.SNAKE_TONGUE, new BlockPos(-32, 80, 0), Blocks.DARK_PRISMARINE.defaultBlockState()),
		new Booth(ShrineMasters.LODESTAR, new BlockPos(32, 80, 0), Blocks.PRISMARINE_BRICKS.defaultBlockState()));
	private static final BlockPos ENTRANCE = new BlockPos(0, 80, 9);

	@Override
	public void runTest(ClientGameTestContext context) {
		TestWorldSave stand;
		try (var world = context.worldBuilder().adjustSettings(settings -> {
			settings.setName("Veldar 0.9.8 — Водные духи — стенд");
			settings.setDifficulty(Difficulty.NORMAL);
			settings.setGameMode(WorldCreationUiState.SelectedGameMode.SURVIVAL);
			settings.setWorldType(settings.getNormalPresetList().stream()
				.filter(entry -> entry.preset() != null && entry.preset().is(WorldPresets.FLAT)).findFirst().orElseThrow());
		}).create()) {
			world.getConnection().waitForChunksDownload();
			world.getServer().runOnServer(server -> setup(world.getConnection().getServerPlayer()));
			stand = world.getWorldSave();
		}
		DryWindClientGameTest.export(stand, "Veldar-098-Water-Stand");
		for (Booth booth : BOOTHS) {
			Snapshot snapshot;
			try (var world = stand.open()) {
				world.getConnection().waitForChunksRender();
				world.getServer().runOnServer(server -> {
					var player = world.getConnection().getServerPlayer();
					player.setHealth(player.getMaxHealth());
				});
				move(world, booth.center().south(7), 180);
				awaitPhase(context, booth, DryWindSpirit.Phase.EMERGE, false);
				check(context, booth, "emerge");
				awaitPhase(context, booth, DryWindSpirit.Phase.WINDUP, false);
				context.waitTicks(18);
				check(context, booth, "windup");
				awaitPhase(context, booth, DryWindSpirit.Phase.STRIKE, false);
				if (booth.master() == ShrineMasters.LODESTAR) context.waitTicks(16);
				check(context, booth, "strike");
				awaitPhase(context, booth, DryWindSpirit.Phase.RECOVER, false);
				check(context, booth, "recover");
				move(world, booth.center().offset(5, 2, 5), 138);
				world.getServer().runOnServer(server -> {
					var spirit = boss(world.getConnection().getServerPlayer().level(), booth);
					spirit.setHealth(spirit.getMaxHealth() / 2);
				});
				awaitPhase(context, booth, DryWindSpirit.Phase.TRANSITION, true);
				check(context, booth, "transition");
				awaitPhase(context, booth, DryWindSpirit.Phase.WINDUP, true);
				context.waitTicks(6);
				check(context, booth, "phase2_ledge");
				snapshot = snapshot(world, booth);
			}
			try (var world = stand.open()) {
				world.getConnection().waitForChunksRender();
				awaitPhase(context, booth, DryWindSpirit.Phase.WINDUP, true);
				require(snapshot.equals(snapshot(world, booth)), "Boss UUID, phase and health survive restart for " + booth.master());
			}
		}
	}

	private static void setup(ServerPlayer player) {
		var level = player.level();
		level.getGameRules().set(GameRules.SPAWN_MOBS, false, level.getServer());
		level.getGameRules().set(GameRules.RESPAWN_RADIUS, 0, level.getServer());
		level.getGameRules().set(GameRules.ADVANCE_TIME, false, level.getServer());
		level.getGameRules().set(GameRules.KEEP_INVENTORY, true, level.getServer());
		for (int x = -44; x <= 44; x++) {
			for (int z = 9; z <= 11; z++) place(level, new BlockPos(x, 79, z), Blocks.POLISHED_ANDESITE.defaultBlockState());
		}
		for (Booth booth : BOOTHS) build(level, booth);
		level.getServer().getCommands().performPrefixedCommand(level.getServer().createCommandSourceStack(),
			"setworldspawn 0 80 9 180 0");
		DryWindClientGameTest.equip(player);
		DryWindClientGameTest.placeSupplyChest(level, ENTRANCE.south(2));
		player.teleportTo(level, .5, ENTRANCE.getY(), ENTRANCE.getZ() + .5, Set.of(), 180, 0, true);
	}

	private static void build(ServerLevel level, Booth booth) {
		var center = booth.center();
		for (int x = -9; x <= 9; x++) {
			for (int z = -9; z < 9; z++) {
				boolean pool = Math.abs(x) >= 2 && Math.abs(x) <= 7 && Math.abs(z) <= 4;
				place(level, center.offset(x, -2, z), booth.floor());
				place(level, center.offset(x, -1, z), pool ? Blocks.WATER.defaultBlockState() : booth.floor());
			}
		}
		for (int z = 2; z <= 6; z++) {
			for (int x = 5; x <= 7; x++) {
				place(level, center.offset(x, 0, z), Blocks.MOSSY_STONE_BRICKS.defaultBlockState());
				place(level, center.offset(x, 1, z), booth.floor());
			}
		}
		for (int x : new int[]{5, 6, 7}) {
			place(level, center.offset(x, 0, 7), booth.floor());
		}
		for (int x : new int[]{-8, 8}) {
			for (int z : new int[]{-7, 7}) {
				place(level, center.offset(x, 0, z), Blocks.SEA_LANTERN.defaultBlockState());
			}
		}
		var chest = center.offset(-8, 0, -7);
		place(level, chest, Blocks.CHEST.defaultBlockState());
		ShrineTrials.placeDemoSite(level, center, center, chest, booth.master().id());
	}

	private static void place(ServerLevel level, BlockPos pos, BlockState state) {
		level.setBlockAndUpdate(pos, state);
	}

	private static void move(TestSingleplayerContext world, BlockPos pos, float yaw) {
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			player.teleportTo(player.level(), pos.getX() + .5, pos.getY(), pos.getZ() + .5, Set.of(), yaw, 0, true);
		});
	}

	private static void awaitPhase(ClientGameTestContext context, Booth booth, DryWindSpirit.Phase phase, boolean second) {
		context.waitFor(mc -> {
			for (var entity : mc.level.entitiesForRendering()) {
				if (entity instanceof DryWindSpirit spirit && spirit.isAlive() && spirit.masterId().equals(booth.master().id())
						&& spirit.phase() == phase && spirit.secondPhase() == second) return true;
			}
			return false;
		}, 180);
	}

	private static void check(ClientGameTestContext context, Booth booth, String frame) {
		var target = context.computeOnClient(mc -> {
			for (var entity : mc.level.entitiesForRendering()) {
				if (entity instanceof DryWindSpirit spirit && spirit.isAlive() && spirit.masterId().equals(booth.master().id())) {
					return spirit.position().add(0, .9, 0).subtract(mc.player.getEyePosition());
				}
			}
			return Vec3.ZERO;
		});
		require(target.lengthSqr() > 0, "Missing spirit for frame " + frame);
		context.getInput().lookAt((float) Math.toDegrees(Math.atan2(-target.x, target.z)),
			(float) Math.toDegrees(Math.atan2(-target.y, target.horizontalDistance())));
		context.takeScreenshot("098_" + booth.master().id().getPath() + "_" + frame);
	}

	private static Snapshot snapshot(TestSingleplayerContext world, Booth booth) {
		return world.getServer().computeOnServer(server -> {
			var spirit = boss(world.getConnection().getServerPlayer().level(), booth);
			return new Snapshot(spirit.getUUID(), spirit.getHealth(), spirit.secondPhase());
		});
	}

	private static DryWindSpirit boss(ServerLevel level, Booth booth) {
		var matching = level.getEntities(DryWindSpirit.TYPE,
			spirit -> spirit.isAlive() && spirit.masterId().equals(booth.master().id()));
		require(matching.size() == 1, "Expected exactly one " + booth.master());
		return matching.getFirst();
	}

	private static void require(boolean condition, String reason) {
		if (!condition) throw new AssertionError(reason);
	}

	private record Snapshot(UUID id, float health, boolean secondPhase) {
	}

	private record Booth(ShrineMasters master, BlockPos center, BlockState floor) {
	}
}
