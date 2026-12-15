package dev.veldar.test;

import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.GameType;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;

import dev.veldar.client.ClientMana;
import dev.veldar.crystal.CrystalKind;
import dev.veldar.data.ManaGrowth;
import dev.veldar.data.Oskomina;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.item.VeldarItems;
import dev.veldar.mana.ManaService;
import dev.veldar.net.VeldarNetworking;

@SuppressWarnings("UnstableApiUsage")
public final class EtherConsumableClientGameTest implements FabricClientGameTest {
	@Override
	public void runTest(ClientGameTestContext context) {
		TestWorldSave save;
		Oskomina spent;
		try (TestSingleplayerContext world = context.worldBuilder().create()) {
			save = world.getWorldSave();
			world.getConnection().waitForChunksRender();
			world.getServer().runOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				player.setGameMode(GameType.SURVIVAL);
				player.setAttached(VeldarAttachments.MANA_GROWTH, ManaGrowth.EMPTY.with(1));
				player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(VeldarItems.ETHER_INFUSION));
				player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(CrystalKind.JACINTH.shard(), 2));
				ManaService.set(player, 0);
			});
			context.getInput().lookAt(0F, -80F);
			context.waitFor(mc -> mc.player.getMainHandItem().is(VeldarItems.ETHER_INFUSION)
				&& mc.player.getOffhandItem().is(CrystalKind.JACINTH.shard()));
			context.getInput().holdKey(options -> options.keyUse);
			try {
				context.waitFor(mc -> mc.player.isUsingItem() && mc.player.getUsedItemHand() == InteractionHand.MAIN_HAND, 12);
			} finally {
				context.getInput().releaseKey(options -> options.keyUse);
			}
			context.waitTicks(34);
			world.getServer().runOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				check(!player.isUsingItem() && VeldarAttachments.oskomina(player).entries().isEmpty(),
					"the early release cancels the real main hand hold");
				check(player.getMainHandItem().is(VeldarItems.ETHER_INFUSION) && player.getOffhandItem().getCount() == 2,
					"early release left both items");
				player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
				player.setAttached(VeldarAttachments.OSKOMINA, Oskomina.EMPTY.withCredit(server.overworld().getGameTime(), 1600));
				ManaService.set(player, 0);
			});
			context.waitFor(mc -> mc.player.getMainHandItem().isEmpty()
				&& VeldarAttachments.oskomina(mc.player).entries().size() == 1);
			context.getInput().holdKeyFor(options -> options.keyUse, 3);
			context.waitTicks(23);
			world.getServer().runOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				check(!player.isUsingItem() && player.getOffhandItem().getCount() == 2,
					"the early release cancels the real off-hand hold");
				check(VeldarAttachments.oskomina(player).entries().size() == 1, "off-hand cancellation adds no marks");
			});

			context.getInput().holdKey(options -> options.keyUse);
			try {
				context.waitFor(mc -> mc.player.getOffhandItem().getCount() == 1, 50);
			} finally {
				context.getInput().releaseKey(options -> options.keyUse);
			}
			spent = world.getServer().computeOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				ManaService.set(player, 0);
				return VeldarAttachments.oskomina(player);
			});
			check(spent.entries().stream().mapToInt(Oskomina.Entry::centi).sum() == 2400, "off-hand jacinth fills the shared window once");
			checkClientWindow(context, spent);
			context.getInput().holdKeyFor(options -> options.keyUse, 6);
			context.waitTicks(22);
			world.getServer().runOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				check(!player.isUsingItem() && player.getOffhandItem().getCount() == 1
					&& VeldarAttachments.oskomina(player).equals(spent), "a real refused off-hand use spends nothing");
				player.getFoodData().setFoodLevel(10);
				player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.APPLE));
			});
			context.waitFor(mc -> mc.player.getMainHandItem().is(Items.APPLE));
			context.getInput().holdKey(options -> options.keyUse);
			try {
				context.waitFor(mc -> mc.player.isUsingItem() && mc.player.getUseItem().is(Items.APPLE), 12);
				world.getServer().runOnServer(server ->
					VeldarNetworking.refuseConsumable(world.getConnection().getServerPlayer(), InteractionHand.MAIN_HAND,
						VeldarItems.ETHER_INFUSION));
				context.waitTicks(5);
				check(context.computeOnClient(mc -> mc.player.isUsingItem() && mc.player.getUseItem().is(Items.APPLE)),
					"a late refusal for an infusion does not cancel the unrelated apple hold");
			} finally {
				context.getInput().releaseKey(options -> options.keyUse);
			}
		}

		try (TestSingleplayerContext world = save.open()) {
			world.getConnection().waitForChunksRender();
			world.getServer().runOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				long now = server.overworld().getGameTime();
				check(VeldarAttachments.oskomina(player).equals(spent), "player data carries both entries across a real restart");
				check(now >= spent.entries().getLast().tick() && spent.waitTicks(now, 800) > 0,
					"world time resumes after the last credited tick");
				ManaService.set(player, 0);
				check(player.gameMode.useItem(player, player.level(), player.getOffhandItem(), InteractionHand.OFF_HAND)
					== InteractionResult.FAIL && player.getOffhandItem().getCount() == 1, "restart does not bypass the cap");
			});
			checkClientWindow(context, spent);
		}
	}

	private static void checkClientWindow(ClientGameTestContext context, Oskomina spent) {
		context.waitFor(mc -> VeldarAttachments.oskomina(mc.player).equals(spent)
			&& ClientMana.get() != null && ClientMana.get().centi() < 100);
		context.runOnClient(mc -> {
			List<String> lines = infusionTooltip(mc);
			long tick = mc.level.getGameTime();
			String wait = Oskomina.countdown(spent.waitTicks(tick, 1200));
			check(lines.contains("+12 эфира и +2 еды при питье.")
				&& lines.contains("Пресыщение: не идёт, ещё " + wait + "."), "infusion tooltip has the real countdown: " + lines);
		});
	}

	private static List<String> infusionTooltip(Minecraft client) {
		return new ItemStack(VeldarItems.ETHER_INFUSION)
			.getTooltipLines(Item.TooltipContext.of(client.level), client.player, TooltipFlag.NORMAL)
			.stream().map(Component::getString).toList();
	}

	private static void check(boolean value, String message) {
		if (!value) throw new AssertionError(message);
	}
}
