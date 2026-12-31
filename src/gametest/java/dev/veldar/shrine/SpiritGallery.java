package dev.veldar.shrine;

import java.util.List;
import java.util.Locale;
import java.util.Set;

import dev.veldar.Veldar;
import dev.veldar.master.MasterDef;
import dev.veldar.master.Masters;
import dev.veldar.shrine.DryWindSpirit.Attack;
import dev.veldar.shrine.DryWindSpirit.Phase;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.block.entity.SignTextSlot;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

@SuppressWarnings("UnstableApiUsage")
public final class SpiritGallery implements FabricClientGameTest {
	private static final List<Booth> BOOTHS = List.of(
		new Booth("dry_wind", "Арена", Blocks.RED_SANDSTONE),
		new Booth("windfall", "Арена", Blocks.MOSSY_STONE_BRICKS),
		new Booth("storm_petrel", "Арена", Blocks.CALCITE),
		new Booth("iron_heart", "Башня", Blocks.POLISHED_DEEPSLATE),
		new Booth("starfall", "Башня", Blocks.POLISHED_BLACKSTONE_BRICKS),
		new Booth("great_serpent", "Пещера", Blocks.DEEPSLATE_TILES),
		new Booth("earth_rumble", "Пещера", Blocks.POLISHED_TUFF),
		new Booth("night_hag", "Пещера", Blocks.MUD_BRICKS),
		new Booth("snake_tongue", "Водное", Blocks.DARK_PRISMARINE),
		new Booth("lodestar", "Водное", Blocks.PRISMARINE_BRICKS)
	);

	@Override
	public void runTest(ClientGameTestContext context) {
		context.runOnClient(mc -> dev.veldar.client.SpiritModelCheck.verify());
		TestWorldSave save;
		int y;
		try (var world = context.worldBuilder().adjustSettings(settings -> {
			settings.setName("Veldar 0.9.5 — Стенд духов арены");
			settings.setDifficulty(Difficulty.NORMAL);
			settings.setGameMode(WorldCreationUiState.SelectedGameMode.SURVIVAL);
			settings.setAllowCommands(true);
		}).create()) {
			world.getConnection().waitForChunksDownload();
			y = world.getServer().computeOnServer(server -> setup(world.getConnection().getServerPlayer()));
			save = world.getWorldSave();
		}
		DryWindClientGameTest.export(save, "Veldar-095-Arena-Training");
		try (var world = save.open()) {
			world.getConnection().waitForChunksDownload();
			context.getInput().pressKey(options -> options.keyToggleGui);
			for (int index = 0; index < BOOTHS.size(); index++) {
				Booth booth = BOOTHS.get(index);
				BlockPos center = center(index, y);
				int row = row(index);
				world.getServer().runOnServer(server -> {
					ServerPlayer player = world.getConnection().getServerPlayer();
					player.setGameMode(GameType.SURVIVAL);
					move(player, center.offset(0, 0, -12 * row), row > 0 ? 0 : 180);
				});
				world.getConnection().waitForChunksRender();
				context.waitFor(mc -> {
					for (var entity : mc.level.entitiesForRendering()) {
						if (entity instanceof DryWindSpirit spirit && spirit.masterId().equals(Veldar.id(booth.id()))
							&& spirit.getMaxHealth() == DryWindSpirit.BOSS_MAX_HEALTH) return true;
					}
					return false;
				}, 120);
				BlockPos portrait = center.south(3);
				world.getServer().runOnServer(server -> {
					ServerPlayer player = world.getConnection().getServerPlayer();
					player.setGameMode(GameType.CREATIVE);
					move(player, portrait, 180);
				});
				context.waitFor(mc -> mc.gameMode.getPlayerMode() == GameType.CREATIVE
					&& mc.player.blockPosition().equals(portrait), 60);
				world.getConnection().waitForChunksRender();
				context.getInput().lookAt(180, 8);
				context.waitFor(mc -> mc.hitResult instanceof EntityHitResult hit
					&& hit.getEntity() instanceof DryWindSpirit spirit && spirit.masterId().equals(Veldar.id(booth.id())), 120);
				context.takeScreenshot("093_spirit_" + booth.id());
			}
			int fov = context.computeOnClient(mc -> mc.options.fov().get());
			try {
				portraits(context, world, new BlockPos(145, y, 0));
				arenaPortraits(context, world, new BlockPos(145, y, 18));
			} finally {
				context.runOnClient(mc -> mc.options.fov().set(fov));
				context.getInput().pressKey(options -> options.keyToggleGui);
			}
		}
	}

	// Only in the reopened copy, away from the encounters. Slow the phase clock for repeatable
	// portraits of the actual synced model, including its material pass and the weapon arc.
	private static void portraits(ClientGameTestContext context, TestSingleplayerContext world, BlockPos center) {
		var boss = world.getServer().computeOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			var level = player.level();
			move(player, center.south(4), 180);
			for (int x = -15; x <= 15; x++) {
				for (int z = -6; z <= 6; z++) {
					var floor = center.offset(x, -1, z);
					place(level, floor, z == -6 || Math.abs(x) == 15 ? Blocks.POLISHED_BLACKSTONE : Blocks.DEEPSLATE_TILES);
					if (z == -6) {
						for (int h = 1; h <= 10; h++) {
							place(level, floor.above(h), Math.abs(x) % 4 == 2 ? Blocks.POLISHED_BASALT : Blocks.DEEPSLATE_BRICKS);
						}
						if (Math.abs(x) % 4 == 2) place(level, floor.south().above(), Blocks.SOUL_LANTERN);
					}
				}
			}
			return exhibit(level, center, false);
		});
		world.getConnection().waitForChunksRender();
		for (Attack attack : Attack.values()) {
			context.getInput().lookAt(180, attack == Attack.SWEEP ? 4 : 10);
			context.runOnClient(mc -> mc.options.fov().set(attack == Attack.SWEEP ? 57 : 48));
			for (Phase phase : List.of(Phase.WINDUP, Phase.STRIKE)) {
				world.getServer().runOnServer(server -> {
					boss.secondPhase(attack != Attack.SWEEP);
					boss.attack(attack);
					int time = phase == Phase.WINDUP ? 800 : switch (attack) {
						case SWEEP -> 680;
						case SPIN -> 0;
						case THRUST -> 930;
					};
					boss.phase(phase, boss.level().getGameTime() - time, 1000);
				});
				context.waitFor(mc -> mc.level.getEntity(boss.getId()) instanceof DryWindSpirit spirit
					&& spirit.phase() == phase && spirit.attack() == attack, 60);
				context.waitTicks(3);
				context.takeScreenshot(("094_" + attack + "_" + phase).toLowerCase(Locale.ROOT));
				if (attack == Attack.SPIN && phase == Phase.STRIKE) {
					for (int wave = 1; wave <= 2; wave++) {
						long offset = 1000L * wave * DryWindSpirit.SPIN_WAVE_INTERVAL / DryWindSpirit.SPIN_STRIKE_TICKS;
						long start = world.getServer().computeOnServer(server -> {
							long tick = boss.level().getGameTime() - offset;
							boss.phase(Phase.STRIKE, tick, 1000);
							return tick;
						});
						context.waitFor(mc -> mc.level.getEntity(boss.getId()) instanceof DryWindSpirit spirit
							&& spirit.phaseStarted() == start, 60);
						context.waitTicks(3);
						context.takeScreenshot("094_spin_wave_" + (wave + 1));
					}
				}
			}
		}
		context.getInput().lookAt(180, 9);
		context.runOnClient(mc -> mc.options.fov().set(42));
		world.getServer().runOnServer(server -> boss.phase(Phase.TRANSITION, boss.level().getGameTime() - 650, 1000));
		context.waitTicks(6);
		context.takeScreenshot("094_transition");
		context.runOnClient(mc -> mc.options.fov().set(68));
		context.getInput().lookAt(180, 10);
		var helper = world.getServer().computeOnServer(server -> {
			boss.phase(Phase.WAITING, boss.level().getGameTime(), 1);
			var level = world.getConnection().getServerPlayer().level();
			exhibit(level, center.offset(-2, 0, 1), true);
			return exhibit(level, center.offset(2, 0, 1), true);
		});
		context.waitTicks(10);
		context.takeScreenshot("094_ash_pair");
		world.getServer().runOnServer(server -> {
			boss.discard();
			move(world.getConnection().getServerPlayer(), center.offset(2, 0, 3), 180);
		});
		context.runOnClient(mc -> mc.options.fov().set(44));
		context.waitTicks(5);
		context.getInput().lookAt(180, 26);
		context.waitFor(mc -> mc.hitResult instanceof EntityHitResult hit
			&& hit.getEntity() instanceof DryWindSpirit spirit && spirit.summoned(), 60);
		context.takeScreenshot("094_ash_portrait");
		context.getInput().lookAt(180, 11);
		context.runOnClient(mc -> mc.options.fov().set(65));
		world.getServer().runOnServer(server -> helper.phase(Phase.WINDUP, helper.level().getGameTime() - 800, 1000));
		context.waitFor(mc -> mc.level.getEntity(helper.getId()) instanceof DryWindSpirit spirit
			&& spirit.phase() == Phase.WINDUP, 60);
		context.waitTicks(3);
		context.takeScreenshot("094_ash_windup");
	}

	private static void arenaPortraits(ClientGameTestContext context, TestSingleplayerContext world, BlockPos center) {
		context.runOnClient(mc -> mc.options.fov().set(46));
		for (var master : List.of(ShrineMasters.WINDFALL, ShrineMasters.STORM_PETREL)) {
			boolean windfall = master == ShrineMasters.WINDFALL;
			BlockPos stage = windfall ? center : center.east(20);
			BlockPos camera = stage.offset(windfall ? 1 : 2, 0, 5);
			Block floor = windfall ? Blocks.MUD_BRICKS : Blocks.POLISHED_ANDESITE;
			var boss = world.getServer().computeOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				var level = player.level();
				move(player, camera, 180);
				for (int x = -6; x <= 6; x++) {
					for (int z = -5; z <= 6; z++) {
						BlockPos tile = stage.offset(x, -1, z);
						place(level, tile, floor);
						if (z == -5 && (windfall || (x & 3) == 0)) {
							for (int y = 1; y <= 6; y++) place(level, tile.above(y),
								windfall ? ((x & 3) == 0 ? Blocks.STRIPPED_DARK_OAK_LOG : Blocks.MOSSY_STONE_BRICKS)
									: Blocks.CHISELED_QUARTZ_BLOCK);
						}
					}
				}
				return exhibit(level, stage, master, false);
			});
			context.waitFor(mc -> mc.player.blockPosition().equals(camera)
				&& mc.level.getBlockState(stage.below()).is(floor), 100);
			world.getConnection().waitForChunksRender();
			DryWindClientGameTest.lookAt(context, Vec3.atBottomCenterOf(stage).add(0, 1.23, 0), true);
			String frame = "095_pose_" + master.id().getPath();
			for (Phase phase : List.of(Phase.PURSUE, Phase.WINDUP, Phase.RECOVER)) {
				world.getServer().runOnServer(server -> {
					boss.secondPhase(true);
					long offset = phase == Phase.WINDUP ? 780 : phase == Phase.RECOVER ? 270 : 0;
					boss.phase(phase, boss.level().getGameTime() - offset, 1000);
				});
				context.waitFor(mc -> mc.level.getEntity(boss.getId()) instanceof DryWindSpirit spirit
					&& spirit.phase() == phase && spirit.secondPhase(), 80);
				context.takeScreenshot(frame + "_" + phase.name().toLowerCase(Locale.ROOT));
			}
			world.getServer().runOnServer(server -> boss.discard());
		}
	}

	private static DryWindSpirit exhibit(ServerLevel level, BlockPos pos, boolean helper) {
		return exhibit(level, pos, ShrineMasters.DRY_WIND, helper);
	}

	private static DryWindSpirit exhibit(ServerLevel level, BlockPos pos, ShrineMasters master, boolean helper) {
		var spirit = DryWindSpirit.TYPE.create(level, EntitySpawnReason.EVENT);
		spirit.configure(master, helper);
		spirit.setNoAi(true);
		spirit.snapTo(pos.getX() + .5, pos.getY(), pos.getZ() + .5, helper ? 0 : -20, 0);
		spirit.setYBodyRot(spirit.getYRot());
		spirit.setYHeadRot(spirit.getYRot());
		if (!level.addFreshEntity(spirit)) throw new AssertionError("Could not place spirit");
		return spirit;
	}

	private static int setup(ServerPlayer player) {
		ServerLevel level = player.level();
		int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, 0, 0);
		level.getGameRules().set(GameRules.SPAWN_MOBS, false, level.getServer());
		level.getGameRules().set(GameRules.RESPAWN_RADIUS, 0, level.getServer());
		level.getGameRules().set(GameRules.KEEP_INVENTORY, true, level.getServer());
		level.getGameRules().set(GameRules.ADVANCE_TIME, false, level.getServer());
		for (int x = -6; x <= 126; x++) {
			for (int z = -2; z <= 2; z++) place(level, new BlockPos(x, y - 1, z), Blocks.SMOOTH_STONE);
		}
		for (int index = 0; index < BOOTHS.size(); index++) build(level, index, y);
		BlockPos spawn = new BlockPos(60, y, -13);
		level.getServer().getCommands().performPrefixedCommand(level.getServer().createCommandSourceStack(),
			"setworldspawn 60 " + y + " -13 180 0");
		move(player, spawn, 180);
		DryWindClientGameTest.equip(player);
		DryWindClientGameTest.placeSupplyChest(level, spawn.south(1).east(2));
		return y;
	}

	private static void build(ServerLevel level, int index, int y) {
		Booth booth = BOOTHS.get(index);
		int row = row(index);
		BlockPos center = center(index, y);
		for (int x = -8; x <= 8; x++) {
			for (int z = -8; z <= 8; z++) {
				BlockPos tile = center.offset(x, -1, z);
				place(level, tile, Math.abs(x) == 8 || Math.abs(z) == 8 ? Blocks.CHISELED_STONE_BRICKS : booth.floor());
			}
		}
		if (booth.id().equals("storm_petrel")) {
			for (int side : new int[] { -1, 1 }) {
				for (int z = -2; z <= 2; z++) place(level, center.offset(side * 9, -1, z), Blocks.POLISHED_ANDESITE);
				place(level, center.offset(side * 9, -1, 0), Blocks.LAPIS_BLOCK);
			}
		}
		for (int distance = 3; distance <= 15; distance++) {
			for (int x = -1; x <= 1; x++) {
				place(level, new BlockPos(center.getX() + x, y - 1, row * distance), booth.floor());
			}
		}
		for (int side : new int[] { -1, 1 }) {
			for (int z : new int[] { -8, 8 }) {
				BlockPos pier = center.offset(side * 8, 0, z);
				place(level, pier, booth.floor());
				place(level, pier.above(), Blocks.LANTERN);
			}
		}
		MasterDef master = Masters.byId(Veldar.id(booth.id())).orElseThrow();
		sign(level, new BlockPos(center.getX(), y, row * 4), row, master, booth.type());
		BlockPos reward = center.offset(6, 0, row * 7);
		place(level, reward, Blocks.CHEST);
		ShrineTrials.placeDemoSite(level, center, center, reward, master.id());
	}

	private static void sign(ServerLevel level, BlockPos pos, int row, MasterDef master, String type) {
		level.setBlockAndUpdate(pos, Blocks.SPRUCE_SIGN.defaultBlockState()
			.setValue(BlockStateProperties.ROTATION_16, row > 0 ? 8 : 0));
		var text = SignText.EMPTY.asMutable().setColor(DyeColor.WHITE).setTextGlowing(true);
		String name = master.name();
		int split = name.indexOf(' ');
		if (split >= 0) {
			text.setLine(0, Component.literal(name.substring(0, split)));
			text.setLine(1, Component.literal(name.substring(split + 1)));
		} else {
			text.setLine(0, Component.literal(name));
		}
		text.setLine(2, Component.literal(type));
		var sign = (SignBlockEntity) level.getBlockEntity(pos);
		sign.setText(text.asImmutable(), SignTextSlot.FRONT);
		sign.setChanged();
	}

	private static void move(ServerPlayer player, BlockPos pos, float yaw) {
		player.teleportTo(player.level(), pos.getX() + .5, pos.getY(), pos.getZ() + .5, Set.of(), yaw, 0, true);
	}

	private static void place(ServerLevel level, BlockPos pos, Block material) {
		level.setBlockAndUpdate(pos, material.defaultBlockState());
	}

	private static BlockPos center(int index, int y) {
		return new BlockPos(index % 5 * 30, y, row(index) * 24);
	}

	private static int row(int index) {
		return index < 5 ? -1 : 1;
	}

	private record Booth(String id, String type, Block floor) {
	}
}
