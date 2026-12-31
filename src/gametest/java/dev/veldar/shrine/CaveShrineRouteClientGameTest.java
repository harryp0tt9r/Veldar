package dev.veldar.shrine;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import dev.veldar.Veldar;
import dev.veldar.test.TestUtil;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ClientboundBossEventPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("UnstableApiUsage")
public final class CaveShrineRouteClientGameTest implements FabricClientGameTest {
	private static final boolean PLAYTEST = Boolean.getBoolean("veldar.cave.playtest");
	private static final List<Site> SITES = List.of(
		new Site(ShrineMasters.GREAT_SERPENT, new BlockPos(-5424, 29, -8976), Rotation.NONE),
		new Site(ShrineMasters.EARTH_RUMBLE, new BlockPos(-4113, 20, 1535), Rotation.CLOCKWISE_180),
		new Site(ShrineMasters.NIGHT_HAG, new BlockPos(-9633, 21, 7599), Rotation.CLOCKWISE_180));
	private static final BlockPos ENTRANCE = new BlockPos(26, 24, 55);
	private static final BlockPos STARTER = new BlockPos(27, 15, 71);
	private static final BlockPos BOSS = new BlockPos(27, 16, 77);
	private static final BlockPos LEVER = new BlockPos(35, 17, 75);
	private static final BlockPos PORT = new BlockPos(37, 14, 87);
	private static final BlockPos CHEST = new BlockPos(51, 4, 176);
	private static final List<BlockPos> DESCENT = List.of(
		new BlockPos(35, 16, 77), new BlockPos(42, 16, 77), new BlockPos(49, 16, 78),
		new BlockPos(50, 16, 80), new BlockPos(50, 16, 100), new BlockPos(51, 16, 100),
		new BlockPos(51, 11, 107));
	private static final List<BlockPos> GALLERY = List.of(
		new BlockPos(51, 4, 133), new BlockPos(49, 4, 134), new BlockPos(41, 4, 134),
		new BlockPos(41, 4, 136), new BlockPos(39, 4, 138), new BlockPos(39, 4, 173),
		new BlockPos(46, 4, 173), new BlockPos(48, 5, 174), new BlockPos(51, 5, 175));

	@Override
	public void runTest(ClientGameTestContext context) {
		TestWorldSave save;
		try (var world = context.worldBuilder().adjustSettings(settings -> {
			settings.setName("Veldar 0.9.6 — Естественные пещеры");
			settings.setSeed("42043");
			settings.setWorldType(settings.getNormalPresetList().stream()
				.filter(entry -> entry.preset() != null && entry.preset().is(WorldPresets.NORMAL)).findFirst().orElseThrow());
			settings.setGenerateStructures(true);
			settings.setAllowCommands(true);
			settings.setDifficulty(Difficulty.NORMAL);
			settings.setGameMode(WorldCreationUiState.SelectedGameMode.SURVIVAL);
		}).create()) {
			world.getConnection().waitForChunksDownload();
			world.getServer().runOnServer(server -> setup(world.getConnection().getServerPlayer()));
			save = world.getWorldSave();
		}
		DryWindClientGameTest.export(save, "Veldar-096-Natural-Caves");
		for (var site : SITES) {
			var master = site.master();
			Encounter encounter;
			try (var world = save.open()) {
				encounter = enter(context, world, master, site);
			}
			try (var world = save.open()) {
				defeatAndClaim(context, world, master, site, encounter);
			}
		}
		try (var world = save.open()) {
			world.getConnection().waitForChunksDownload();
			world.getServer().runOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				for (var site : SITES) {
					var level = player.level();
					if (!ShrineTrials.completed(level, site.at(STARTER))) throw new AssertionError("Victory lost after restart");
					BlockPos reward = site.at(CHEST);
					level.getChunk(reward.getX() >> 4, reward.getZ() >> 4);
					var chest = (ChestBlockEntity) level.getBlockEntity(reward);
					ShrineTrials.open(player, chest);
					if (!chest.isEmpty()) throw new AssertionError("Imprint duplicated after restart");
				}
			});
		}
	}

	private static void setup(ServerPlayer player) {
		var level = player.level();
		level.getGameRules().set(GameRules.SPAWN_MOBS, false, level.getServer());
		level.getGameRules().set(GameRules.RESPAWN_RADIUS, 0, level.getServer());
		equip(player);
		Site first = SITES.getFirst();
		var entrance = first.at(ENTRANCE);
		level.getServer().getCommands().performPrefixedCommand(level.getServer().createCommandSourceStack(),
			"setworldspawn " + entrance.getX() + " " + entrance.getY() + " " + entrance.getZ() + " " + first.yaw() + " 0");
		move(player, entrance, first.yaw());
	}

	private static Encounter enter(ClientGameTestContext context, TestSingleplayerContext world, ShrineMasters master,
			Site site) {
		world.getConnection().waitForChunksDownload();
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			player.setHealth(player.getMaxHealth());
			equip(player);
			if (PLAYTEST) player.getInventory().setItem(4, new ItemStack(Items.SHIELD));
			move(player, site.at(ENTRANCE), site.yaw());
			var level = player.level();
			var selected = ShrineMasters.select(level, site.at(STARTER), site.at(BOSS));
			if (selected != master) throw new AssertionError("Natural site selected " + selected + " for " + master);
			if (level.getBlockState(site.at(STARTER)).is(ShrineTrials.STARTER)) {
				throw new AssertionError("Generated cave contains a trial button");
			}
		});
		world.getConnection().waitForChunksRender();
		DryWindClientGameTest.walk(context, List.of(site.at(new BlockPos(26, 16, 76))));
		context.waitFor(mc -> spirit(mc.level, master) != null, 120);
		context.getInput().lookAt(site.at(BOSS).above());
		context.takeScreenshot("096_natural_" + master.id().getPath() + "_encounter");
		context.waitFor(mc -> {
			var boss = spirit(mc.level, master);
			return boss != null && !boss.isInvisible() && boss.phase() == DryWindSpirit.Phase.WINDUP;
		}, 200);
		context.takeScreenshot("096_natural_" + master.id().getPath() + "_windup");
		if (PLAYTEST) {
			fightUntil(context, master, true);
		} else {
			strikeAtRecovery(context, world, master, false, null);
		}
		return world.getServer().computeOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			var boss = boss(player.level(), master);
			return new Encounter(boss.getUUID(), boss.getHealth());
		});
	}

	private static void defeatAndClaim(ClientGameTestContext context, TestSingleplayerContext world, ShrineMasters master,
			Site site, Encounter encounter) {
		world.getConnection().waitForChunksRender();
		context.waitFor(mc -> spirit(mc.level, master) != null && spirit(mc.level, master).secondPhase(), 160);
		context.takeScreenshot("096_natural_" + master.id().getPath() + "_phase_2");
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			var level = player.level();
			var boss = boss(level, master);
			if (!boss.getUUID().equals(encounter.id()) || boss.getHealth() != encounter.health()) {
				throw new AssertionError("Saved encounter did not retain its UUID and health");
			}
		});
		if (PLAYTEST) {
			fightUntil(context, master, false);
		} else {
			pairVictory(context, world, site);
		}
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			if (!player.isAlive() || !ShrineTrials.completed(player.level(), site.at(STARTER))) {
				throw new AssertionError("The surviving player must defeat " + master.id());
			}
		});
		DryWindClientGameTest.walk(context, List.of(site.at(new BlockPos(35, 16, 76))));
		DryWindClientGameTest.useBlock(context, site.at(LEVER));
		context.waitFor(mc -> mc.level.getBlockState(site.at(PORT)).is(Blocks.REDSTONE_BLOCK), 100);
		context.waitTicks(45);
		context.takeScreenshot("096_natural_" + master.id().getPath() + "_shutter");
		walkGallery(context, site);
		DryWindClientGameTest.useBlock(context, site.at(CHEST));
		context.waitFor(mc -> mc.gui.screen() instanceof ContainerScreen, 60);
		context.runOnClient(mc -> {
			var menu = ((ContainerScreen) mc.gui.screen()).getMenu();
			var slots = menu.slots.stream().limit(27).filter(slot -> master.id().equals(slot.getItem().get(MasterImprint.MASTER))).toList();
			if (slots.size() != 1 || slots.getFirst().getItem().getCount() != 1) {
				throw new AssertionError("Chest must hold one imprint of " + master.id());
			}
		});
		context.takeScreenshot("096_natural_" + master.id().getPath() + "_imprint");
		context.runOnClient(mc -> {
			var menu = ((ContainerScreen) mc.gui.screen()).getMenu();
			var slot = menu.slots.stream().limit(27).filter(s -> master.id().equals(s.getItem().get(MasterImprint.MASTER))).findFirst().orElseThrow();
			mc.gameMode.handleContainerInput(menu.containerId, slot.index, 0, ContainerInput.QUICK_MOVE, mc.player);
		});
		context.waitFor(mc -> mc.player.getInventory().contains(stack -> master.id().equals(stack.get(MasterImprint.MASTER))), 80);
		context.getInput().pressKey(options -> options.keyInventory);
	}

	private static void equip(ServerPlayer player) {
		DryWindClientGameTest.equip(player);
		player.getInventory().setItem(5, new ItemStack(Items.IRON_PICKAXE));
	}

	private static void walkGallery(ClientGameTestContext context, Site site) {
		DryWindClientGameTest.walk(context, DESCENT.stream().map(site::at).toList());
		// Adjacent chunks can add natural dripstone to the authored air over the stairs.
		clearDripstone(context, site.at(new BlockPos(51, 10, 108)));
		clearDripstone(context, site.at(new BlockPos(51, 10, 109)));
		clearDripstone(context, site.at(new BlockPos(51, 9, 109)));
		clearDripstone(context, site.at(new BlockPos(51, 10, 110)));
		clearDripstone(context, site.at(new BlockPos(51, 9, 110)));
		DryWindClientGameTest.walk(context, List.of(site.at(new BlockPos(51, 9, 110))));
		clearDripstone(context, site.at(new BlockPos(51, 10, 111)));
		clearDripstone(context, site.at(new BlockPos(51, 9, 111)));
		DryWindClientGameTest.walk(context, GALLERY.stream().map(site::at).toList());
	}

	private static void clearDripstone(ClientGameTestContext context, BlockPos block) {
		Vec3 target = context.computeOnClient(mc -> {
			var state = mc.level.getBlockState(block);
			if (!isDripstone(state)) return null;
			return state.getShape(mc.level, block).bounds().getCenter().add(block.getX(), block.getY(), block.getZ());
		});
		if (target == null) return;
		var input = context.getInput();
		input.pressKey(options -> options.keyHotbarSlots[5]);
		DryWindClientGameTest.lookAt(context, target, true);
		context.waitFor(mc -> mc.hitResult instanceof BlockHitResult hit && hit.getBlockPos().equals(block), 20);
		input.holdKey(options -> options.keyAttack);
		try {
			context.waitFor(mc -> !isDripstone(mc.level.getBlockState(block)), 60);
		} finally {
			input.releaseKey(options -> options.keyAttack);
			input.pressKey(options -> options.keyHotbarSlots[0]);
		}
		Veldar.LOGGER.info("Cleared naturally generated dripstone at {}", block);
	}

	private static boolean isDripstone(BlockState block) {
		return block.is(Blocks.DRIPSTONE_BLOCK) || block.is(Blocks.POINTED_DRIPSTONE);
	}

	private static void pairVictory(ClientGameTestContext context, TestSingleplayerContext world, Site site) {
		var partner = world.getServer().computeOnServer(server -> {
			var level = world.getConnection().getServerPlayer().level();
			var connection = TestUtil.connect(level, Vec3.atBottomCenterOf(site.at(BOSS.east(2))), "CavePartner");
			connection.player().setGameMode(GameType.SURVIVAL);
			connection.player().connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
			DryWindClientGameTest.equip(connection.player());
			return connection;
		});
		try {
			context.waitTicks(8);
			world.getServer().runOnServer(server -> {
				var level = world.getConnection().getServerPlayer().level();
				var link = boss(level, site.master()).getAttachedOrThrow(ShrineTrials.BOSS);
				if (ShrineTrials.participants(level, link).size() != 2
						|| TestUtil.Connected.only(partner.sent(), ClientboundBossEventPacket.class).isEmpty()) {
					throw new AssertionError("Both players must share the natural encounter and the boss bar");
				}
			});
			strikeAtRecovery(context, world, site.master(), true, partner.player());
		} finally {
			world.getServer().runOnServer(server -> partner.leave());
		}
	}

	// Keep the route test focused on world generation, synchronized phases, persistence and the reward.
	// The optional playtest uses regular player inputs with an iron sword and shield.
	private static void strikeAtRecovery(ClientGameTestContext context, TestSingleplayerContext world,
			ShrineMasters master, boolean finish, @Nullable ServerPlayer partner) {
		context.waitFor(mc -> {
			var boss = spirit(mc.level, master);
			return boss != null && boss.phase() == DryWindSpirit.Phase.RECOVER;
		}, 200);
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			var level = player.level();
			var boss = boss(level, master);
			float amount = boss.getMaxHealth() * (finish ? 2 : .55F);
			var attacker = partner == null ? player : partner;
			if (!boss.hurtServer(level, level.damageSources().playerAttack(attacker), amount)) {
				throw new AssertionError("The recovering boss must accept the player's hit");
			}
		});
	}

	private static void fightUntil(ClientGameTestContext context, ShrineMasters master, boolean secondPhase) {
		int attacks = 0;
		long lastDodge = Long.MIN_VALUE;
		long started = context.computeOnClient(mc -> mc.level.getGameTime());
		for (int exchange = 0; exchange < 320; exchange++) {
			var state = context.computeOnClient(mc -> {
				if (!mc.player.isAlive()) throw new AssertionError("The player died fighting " + master.id());
				var boss = spirit(mc.level, master);
				return boss == null ? null : new FightState(boss.phase(), boss.phaseStarted(), boss.secondPhase(), boss.isInvisible(),
					mc.player.distanceTo(boss), boss.position().add(0, 1.05, 0),
					mc.player.getHealth(), mc.player.getFoodData().getFoodLevel(),
					mc.player.getOffhandItem().isEmpty() && mc.player.getInventory().getItem(4).is(Items.SHIELD));
			});
			if (state == null || secondPhase && state.second()) {
				if (state == null && secondPhase) throw new AssertionError("The boss died before phase two");
				long elapsed = context.computeOnClient(mc -> mc.level.getGameTime()) - started;
				float health = context.computeOnClient(mc -> mc.player.getHealth());
				Veldar.LOGGER.info("0.9.6 fight {} phase {}: {} attack inputs, {} ticks, player health {}",
					master.id(), secondPhase ? "I" : "II", attacks, elapsed, health);
				return;
			}
			DryWindClientGameTest.lookAt(context, state.target(), true);
			if (state.phase() == DryWindSpirit.Phase.WINDUP && state.second() && state.phaseStart() != lastDodge) {
				lastDodge = state.phaseStart();
				var input = context.getInput();
				int dodgeTicks = master == ShrineMasters.NIGHT_HAG ? 19 : 13;
				if (exchange % 2 == 0) input.holdKeyFor(options -> options.keyLeft, dodgeTicks);
				else input.holdKeyFor(options -> options.keyRight, dodgeTicks);
			} else if (state.phase() == DryWindSpirit.Phase.STRIKE || state.phase() == DryWindSpirit.Phase.WINDUP) {
				context.getInput().holdKey(options -> options.keyUse);
				try {
					context.waitFor(mc -> {
						var boss = spirit(mc.level, master);
						return boss == null || boss.phase() != DryWindSpirit.Phase.WINDUP
							&& boss.phase() != DryWindSpirit.Phase.STRIKE;
					}, 100);
				} finally {
					context.getInput().releaseKey(options -> options.keyUse);
				}
			} else if (state.needsShield()) {
				var input = context.getInput();
				input.pressKey(options -> options.keyHotbarSlots[4]);
				input.pressKey(options -> options.keySwapOffhand);
				input.pressKey(options -> options.keyHotbarSlots[0]);
				context.waitTicks(2);
			} else if (state.health() < 15 && state.food() < 18) {
				var input = context.getInput();
				input.pressKey(options -> options.keyHotbarSlots[1]);
				input.holdKeyFor(options -> options.keyUse, 34);
				input.pressKey(options -> options.keyHotbarSlots[0]);
			} else if (state.distance() > 2.65) {
				context.getInput().holdKeyFor(options -> options.keyUp, 5);
			} else if (!state.hidden()) {
				context.getInput().pressKey(options -> options.keyAttack);
				context.waitTicks(13);
				attacks++;
			}
		}
		var health = context.computeOnClient(mc -> {
			var boss = spirit(mc.level, master);
			return boss == null ? 0 : boss.getHealth();
		});
		throw new AssertionError("The iron-equipped player did not finish " + master.id()
			+ " in 320 exchanges, boss health " + health + " after " + attacks + " attack inputs");
	}

	private static DryWindSpirit spirit(ClientLevel level, ShrineMasters master) {
		for (var entity : level.entitiesForRendering()) {
			if (entity instanceof DryWindSpirit spirit && spirit.isAlive() && spirit.masterId().equals(master.id())) return spirit;
		}
		return null;
	}

	private static DryWindSpirit boss(ServerLevel level, ShrineMasters master) {
		var bosses = level.getEntities(DryWindSpirit.TYPE, spirit -> spirit.isAlive() && spirit.masterId().equals(master.id()));
		if (bosses.size() != 1) throw new AssertionError("Expected one " + master.id() + ", found " + bosses.size());
		return bosses.getFirst();
	}

	private static void move(ServerPlayer player, BlockPos to, float yaw) {
		player.teleportTo(player.level(), to.getX() + .5, to.getY(), to.getZ() + .5, Set.of(), yaw, 0, true);
	}

	private record FightState(DryWindSpirit.Phase phase, long phaseStart, boolean second, boolean hidden, float distance,
			Vec3 target, float health, int food, boolean needsShield) { }

	private record Encounter(UUID id, float health) { }

	private record Site(ShrineMasters master, BlockPos origin, Rotation rotation) {
		BlockPos at(BlockPos local) {
			return origin.offset(ShrineStructure.rotate(local, rotation));
		}

		float yaw() {
			return rotation.rotate(Direction.SOUTH).toYRot();
		}
	}
}
