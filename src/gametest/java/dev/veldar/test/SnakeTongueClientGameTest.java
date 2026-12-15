package dev.veldar.test;

import java.nio.file.Files;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import dev.veldar.Veldar;
import dev.veldar.client.ClientAdder;
import dev.veldar.client.ClientSigns;
import dev.veldar.client.VeldarKeys;
import dev.veldar.crucible.CrucibleBlockEntity;
import dev.veldar.crystal.CrystalKind;
import dev.veldar.data.MasterRegistry;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarItems;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.reserve.ReserveSources;
import dev.veldar.master.MasterService;
import dev.veldar.master.Masters;
import dev.veldar.sign.SignIds;

@SuppressWarnings("UnstableApiUsage")
public final class SnakeTongueClientGameTest implements FabricClientGameTest {
	private static final Identifier BOW = Veldar.id("snake_tongue");
	private static final Identifier SECOND_SNAKE = Veldar.id("adder_second_snake");

	@Override
	public void runTest(ClientGameTestContext context) {
		try (TestSingleplayerContext world = context.worldBuilder().create()) {
			world.getConnection().waitForChunksRender();
			BlockPos firingLine = createRange(world);
			world.getConnection().waitForChunksRender();
			int husk = husk(world, firingLine.south(7), 20);
			waitForBowAndMobs(context, husk);
			context.getInput().lookAt(0F, 2F);
			// A partial draw keeps the critical-arrow particles out of the bite frame.
			chargedShot(context, 16);
			context.waitFor(mc -> ClientAdder.poses(1).stream().anyMatch(ClientAdder.Pose::striking), 40);
			context.runOnClient(mc -> {
				mc.gui.hud.getChat().clearMessages(false);
				mc.gui.toastManager().clear();
			});
			screenshot(context, "snake_tongue_adder_finishes_fresh_husk");
			world.getServer().runOnServer(server -> {
				var mob = server.overworld().getEntity(husk);
				if (mob != null && mob.isAlive()) throw new AssertionError("a fresh husk survived the charged shot and bite");
			});
			long ready = context.computeOnClient(mc -> mc.level.getGameTime() + 200);
			context.waitFor(mc -> ClientAdder.poses(1).isEmpty(), 40);

			tuneBow(context, world, firingLine.east(2));
			context.waitFor(mc -> !hasSign(SignIds.ADDER_HIT), 50);
			context.waitFor(mc -> mc.level.getGameTime() >= ready, 220);
			world.getServer().runOnServer(server -> ManaService.fill(world.getConnection().getServerPlayer()));

			int left = husk(world, firingLine.east(3).south(11), 40);
			int right = husk(world, firingLine.west(3).south(11), 40);
			waitForBowAndMobs(context, left, right);
			// Aim at the floor between the mobs so the snake poses split left and right.
			context.getInput().lookAt(0F, 12F);
			chargedShot(context, 22);
			double centre = firingLine.getX() + 0.5;
			context.waitFor(mc -> {
				var snakes = ClientAdder.poses(1);
				return snakes.size() == 2 && snakes.stream().anyMatch(pose -> pose.head().x < centre - 1.25)
					&& snakes.stream().anyMatch(pose -> pose.head().x > centre + 1.25);
			}, 55);
			context.getInput().lookAt(0F, 6F);
			screenshot(context, "snake_tongue_tuned_snakes_split");
			context.waitFor(mc -> ClientAdder.poses(1).isEmpty(), 45);
			world.getServer().runOnServer(server -> {
				for (int target : new int[] {left, right}) {
					if (!(server.overworld().getEntity(target) instanceof LivingEntity mob) || mob.getHealth() >= 40) {
						throw new AssertionError("each of the two husks must be bitten");
					}
				}
			});
		}
	}

	private static BlockPos createRange(TestSingleplayerContext world) {
		return world.getServer().computeOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			server.setDifficulty(Difficulty.NORMAL, true);
			server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set noon");
			player.setGameMode(GameType.SURVIVAL);
			BlockPos origin = player.blockPosition().above(31);
			for (BlockPos cell : BlockPos.betweenClosed(origin.offset(-6, -1, -3), origin.offset(6, -1, 15))) {
				player.level().setBlockAndUpdate(cell, Blocks.SMOOTH_STONE.defaultBlockState());
			}
			player.level().setBlockAndUpdate(origin.east(2), VeldarBlocks.CRUCIBLE.defaultBlockState());
			player.teleportTo(origin.getX() + 0.5, origin.getY(), origin.getZ() + 0.5);
			player.getInventory().setSelectedSlot(0);
			ItemStack bow = MasterService.reissue(server, Masters.byId(BOW).orElseThrow(), player.nameAndId(), 2).stack();
			bow.set(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY);
			player.getInventory().setItem(0, bow);
			player.getInventory().setItem(1, new ItemStack(CrystalKind.JACINTH.shard(), 6));
			player.getInventory().setItem(2, new ItemStack(VeldarItems.VELADIUM_INGOT));
			player.getInventory().setItem(3, new ItemStack(Items.STICK));
			player.getInventory().setItem(8, new ItemStack(Items.ARROW, 16));
			ManaService.warm(player);
			ReserveSources.awardAnchor(player);
			ManaService.fill(player);
			return origin;
		});
	}

	private static int husk(TestSingleplayerContext world, BlockPos cell, int health) {
		return world.getServer().computeOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			var mob = EntityTypes.HUSK.create(player.level(), EntitySpawnReason.COMMAND);
			if (mob == null) throw new AssertionError("missing husk fixture");
			Vec3 at = Vec3.atBottomCenterOf(cell);
			mob.snapTo(at.x, at.y, at.z, 180F, 0F);
			mob.setNoAi(true);
			mob.setPersistenceRequired();
			for (EquipmentSlot slot : EquipmentSlot.values()) mob.setItemSlot(slot, ItemStack.EMPTY);
			if (health != 20) {
				mob.getAttribute(Attributes.MAX_HEALTH).setBaseValue(health);
				mob.setHealth(health);
			}
			player.level().addFreshEntity(mob);
			return mob.getId();
		});
	}

	private static void tuneBow(ClientGameTestContext context, TestSingleplayerContext world, BlockPos crucible) {
		context.getInput().lookAt(crucible);
		context.waitFor(mc -> mc.hitResult instanceof BlockHitResult hit && hit.getBlockPos().equals(crucible), 30);
		context.getInput().pressKey(options -> options.keyUse);
		context.waitFor(mc -> mc.level.getBlockEntity(crucible) instanceof CrucibleBlockEntity centre
			&& centre.getItemForRender().is(VeldarItems.SNAKE_TONGUE), 30);
		useSlot(context, 1, CrystalKind.JACINTH.shard());
		context.waitFor(mc -> mc.player.getMainHandItem().isEmpty(), 30);
		useSlot(context, 2, VeldarItems.VELADIUM_INGOT);
		context.waitFor(mc -> mc.player.getMainHandItem().isEmpty(), 30);
		if (!world.getServer().computeOnServer(server -> {
			var entry = MasterRegistry.get(server).entry(BOW);
			return entry != null && entry.tuning().contains(SECOND_SNAKE);
		})) {
			throw new AssertionError("the bow must acquire its second snake through normal crucible interaction");
		}
		useSlot(context, 3, Items.STICK);
		context.waitFor(mc -> mc.level.getBlockEntity(crucible) instanceof CrucibleBlockEntity centre
			&& centre.getItemForRender().isEmpty(), 30);
		context.getInput().pressKey(options -> options.keyHotbarSlots[0]);
	}

	private static void useSlot(ClientGameTestContext context, int slot, Item item) {
		context.getInput().pressKey(options -> options.keyHotbarSlots[slot]);
		context.waitFor(mc -> mc.player.getMainHandItem().is(item), 30);
		context.getInput().pressKey(options -> options.keyUse);
	}

	private static void waitForBowAndMobs(ClientGameTestContext context, int... mobs) {
		context.waitFor(mc -> {
			if (!mc.player.getMainHandItem().is(VeldarItems.SNAKE_TONGUE)) return false;
			for (int id : mobs) {
				if (!(mc.level.getEntity(id) instanceof LivingEntity mob) || !mob.isAlive()) return false;
			}
			return true;
		}, 40);
	}

	private static void chargedShot(ClientGameTestContext context, int drawTicks) {
		context.getInput().pressKey(VeldarKeys.ABILITY);
		context.waitFor(mc -> hasSign(SignIds.ADDER), 40);
		context.getInput().holdKey(options -> options.keyUse);
		context.waitFor(mc -> mc.player.isUsingItem() && mc.player.getTicksUsingItem() >= drawTicks, 50);
		context.getInput().releaseKey(options -> options.keyUse);
	}

	private static boolean hasSign(Identifier id) {
		return ClientSigns.get().stream().anyMatch(entry -> entry.sign().id().equals(id));
	}

	private static void screenshot(ClientGameTestContext context, String name) {
		var file = context.takeScreenshot(TestScreenshotOptions.of(name).disableCounterPrefix());
		if (!Files.isRegularFile(file)) throw new AssertionError("missing screenshot " + name);
	}
}
