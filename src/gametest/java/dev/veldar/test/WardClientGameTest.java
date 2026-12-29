package dev.veldar.test;

import com.mojang.blaze3d.platform.InputConstants;

import dev.veldar.artifact.OpalData;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarItems;
import dev.veldar.ward.WardBlock;
import dev.veldar.ward.WardMenu;
import dev.veldar.ward.WardScreen;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

@SuppressWarnings("UnstableApiUsage")
public final class WardClientGameTest implements FabricClientGameTest {
	@Override
	public void runTest(ClientGameTestContext context) {
		var original = context.computeOnClient(mc -> new ClientView(mc.getWindow().getScreenWidth(),
			mc.getWindow().getScreenHeight(), mc.options.guiScale().get()));
		try {
			context.getInput().resizeWindow(1280, 720);
			context.runOnClient(mc -> mc.options.guiScale().set(3));
			context.waitFor(mc -> mc.getWindow().getGuiScale() == 3, 60);
			exerciseWard(context);
		} finally {
			context.getInput().resizeWindow(original.width(), original.height());
			context.runOnClient(mc -> mc.options.guiScale().set(original.scale()));
		}
	}

	private static void exerciseWard(ClientGameTestContext context) {
		BlockPos wardPos;
		TestWorldSave save;
		try (var world = context.worldBuilder().adjustSettings(settings -> {
			settings.setDifficulty(Difficulty.PEACEFUL);
			settings.setWorldType(settings.getNormalPresetList().stream()
				.filter(entry -> entry.preset() != null && entry.preset().is(WorldPresets.FLAT)).findFirst().orElseThrow());
		}).create()) {
			world.getConnection().waitForChunksDownload();
			wardPos = world.getServer().computeOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				var pos = player.blockPosition().south(2);
				player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(VeldarItems.WARD));
				var foundation = new BlockHitResult(Vec3.atBottomCenterOf(pos), Direction.UP, pos.below(), false);
				if (!VeldarItems.WARD.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, foundation)).consumesAction()) {
					throw new AssertionError("Could not place all three parts of the Ward");
				}
				player.teleportTo(pos.getX() + .5, pos.getY(), pos.getZ() - 3.5);
				return pos;
			});
			context.waitFor(mc -> mc.level.getBlockState(wardPos).getOptionalValue(WardBlock.PART).orElse(null) == WardBlock.Part.BASE
				&& mc.level.getBlockState(wardPos.above()).getOptionalValue(WardBlock.PART).orElse(null) == WardBlock.Part.MIDDLE
				&& mc.level.getBlockState(wardPos.above(2)).getOptionalValue(WardBlock.PART).orElse(null) == WardBlock.Part.EYE, 60);
			world.getConnection().waitForChunksRender();
			context.getInput().lookAt(9, 2);
			context.takeScreenshot("ward_block");
			openWard(context, wardPos.above(2));
			world.getServer().runOnServer(server -> {
				var menu = (WardMenu) world.getConnection().getServerPlayer().containerMenu;
				menu.getSlot(0).set(OpalData.CLEAN.charged().toItem());
				menu.getSlot(1).set(OpalData.CLEAN.charged().toItem());
				menu.getSlot(2).set(OpalData.CLEAN.toItem().copyWithCount(16));
			});
			context.waitFor(mc -> mc.gui.screen() instanceof WardScreen screen && hasOpals(screen.getMenu()), 60);
			clickButton(context, Component.translatable("menu.veldar.ward.hostile"));
			context.waitFor(mc -> mc.gui.screen() instanceof WardScreen screen
				&& screen.getMenu().enabled(WardMenu.HOSTILE), 60);
			context.waitTick();
			context.takeScreenshot("ward_menu_scale_3");
			context.runOnClient(mc -> mc.particleEngine.clearParticles());
			clickButton(context, Component.translatable("menu.veldar.ward.preview"));
			context.runOnClient(mc -> mc.player.closeContainer());
			context.waitFor(mc -> {
				var particles = mc.particleEngine.countParticles();
				return Integer.parseInt(particles.substring(particles.indexOf("T ") + 2).trim()) >= 32;
			}, 40);
			save = world.getWorldSave();
		}
		try (var world = save.open()) {
			world.getConnection().waitForChunksDownload();
			openWard(context, wardPos);
			context.waitFor(mc -> mc.gui.screen() instanceof WardScreen screen
				&& screen.getMenu().enabled(WardMenu.HOSTILE) && hasOpals(screen.getMenu()), 60);
		}
	}

	private static boolean hasOpals(WardMenu menu) {
		var primary = menu.getSlot(0).getItem();
		var reserve = menu.getSlot(1).getItem();
		var output = menu.getSlot(2).getItem();
		return primary.is(VeldarItems.OPAL) && OpalData.fromItem(primary).charge() == OpalData.FULL
			&& reserve.is(VeldarItems.OPAL) && OpalData.fromItem(reserve).charge() == OpalData.FULL
			&& output.is(VeldarItems.OPAL) && output.getCount() == 16 && OpalData.fromItem(output).charge() == 0;
	}

	private static void openWard(ClientGameTestContext context, BlockPos pos) {
		context.runOnClient(mc -> mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND,
			new BlockHitResult(Vec3.atBottomCenterOf(pos).add(0, .6, -.375), Direction.NORTH, pos, false)));
		context.waitFor(mc -> mc.gui.screen() instanceof WardScreen, 60);
	}

	private static void clickButton(ClientGameTestContext context, Component label) {
		context.runOnClient(mc -> {
			var screen = (WardScreen) mc.gui.screen();
			var button = screen.children().stream().filter(AbstractButton.class::isInstance).map(AbstractButton.class::cast)
				.filter(child -> child.getMessage().equals(label)).findFirst().orElseThrow();
			var event = new MouseButtonEvent(button.getX() + button.getWidth() / 2.0, button.getY() + button.getHeight() / 2.0,
				new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
			if (!screen.mouseClicked(event, false)) throw new AssertionError("Could not click " + label.getString());
			screen.mouseReleased(event);
		});
	}

	private record ClientView(int width, int height, int scale) {}
}
