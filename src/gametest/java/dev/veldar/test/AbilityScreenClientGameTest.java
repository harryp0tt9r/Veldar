package dev.veldar.test;

import java.nio.file.Files;
import java.util.Objects;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

import dev.veldar.VeldarPermissions;
import dev.veldar.client.AbilityScreen;
import dev.veldar.client.VeldarKeys;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.master.MasterService;
import dev.veldar.master.Masters;
import dev.veldar.net.AbilityRequestPayload;
import dev.veldar.power.PowerKey;
import dev.veldar.power.PowerPreferences.Choice;

@SuppressWarnings("UnstableApiUsage")
public final class AbilityScreenClientGameTest implements FabricClientGameTest {
	@Override
	public void runTest(ClientGameTestContext context) {
		try (TestSingleplayerContext world = context.worldBuilder().adjustSettings(settings -> settings.setAllowCommands(false)).create()) {
			world.getConnection().waitForChunksRender();
			world.getServer().runOnServer(server -> {
				ServerPlayer player = world.getConnection().getServerPlayer();
				player.setGameMode(GameType.SURVIVAL);
				if (VeldarPermissions.isAdmin(player)) throw new AssertionError("an ordinary player must be able to open the screen");
				ItemStack bow = MasterService.reissue(server, Masters.byId(TestUtil.id("snake_tongue")).orElseThrow(),
					player.nameAndId(), 3).stack();
				player.getInventory().setSelectedSlot(0);
				player.getInventory().setItem(0, bow);
			});
			context.waitFor(mc -> ClientPlayNetworking.canSend(AbilityRequestPayload.TYPE), 40);
			context.setScreen(() -> new ChatScreen("/veldar-abilities", false));
			context.runOnClient(mc -> mc.gui.screen().keyPressed(new KeyEvent(InputConstants.KEY_RETURN, InputConstants.KEYCODE_RETURN, 0)));

			Component choose = Component.translatable("veldar.abilities.select", "H");
			context.waitFor(mc -> button(mc, choose, true) != null, 80);
			context.runOnClient(mc -> click(mc, Objects.requireNonNull(button(mc, choose, true))));
			Component selected = Component.translatable("veldar.abilities.selected");
			context.waitFor(mc -> button(mc, selected, false) != null, 80);
			world.getServer().runOnServer(server -> {
				Choice choice = VeldarAttachments.preferences(world.getConnection().getServerPlayer()).choices().get(PowerKey.H);
				if (choice == null || !choice.power().equals(TestUtil.id("atonement"))) {
					throw new AssertionError("the server must persist the H choice from the screen");
				}
			});

			var original = context.computeOnClient(mc -> KeyMappingHelper.getBoundKeyOf(VeldarKeys.THIRD));
			try {
				context.runOnClient(mc -> {
					VeldarKeys.THIRD.setKey(KeyMappingHelper.getBoundKeyOf(VeldarKeys.ARMOR));
					KeyMapping.resetMapping();
					if (!VeldarKeys.conflicts(PowerKey.H, mc.options) || !VeldarKeys.conflicts(PowerKey.Z, mc.options)) {
						throw new AssertionError("both key mappings should report the real conflict after remapping");
					}
				});
				if (!Files.isRegularFile(context.takeScreenshot("ability_screen_preferences"))) {
					throw new AssertionError("missing screenshot of the preferences screen");
				}
			} finally {
				context.runOnClient(mc -> {
					VeldarKeys.THIRD.setKey(original);
					KeyMapping.resetMapping();
					if (VeldarKeys.conflicts(PowerKey.H, mc.options)) {
						throw new AssertionError("restoring H should clear the conflict");
					}
				});
			}

			Component automatic = Component.translatable("veldar.abilities.automatic");
			context.runOnClient(mc -> click(mc, Objects.requireNonNull(button(mc, automatic, true))));
			context.waitFor(mc -> button(mc, choose, true) != null, 80);
			world.getServer().runOnServer(server -> {
				if (!VeldarAttachments.preferences(world.getConnection().getServerPlayer()).choices().isEmpty()) {
					throw new AssertionError("the server must restore automatic order");
				}
			});
		}
	}

	private static Button button(Minecraft client, Component label, boolean active) {
		if (!(client.gui.screen() instanceof AbilityScreen screen)) return null;
		return screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
			.filter(button -> button.active == active && button.getMessage().getContents().equals(label.getContents())).findFirst().orElse(null);
	}

	private static void click(Minecraft client, Button button) {
		double x = button.getX() + button.getWidth() / 2.0;
		double y = button.getY() + button.getHeight() / 2.0;
		if (!client.gui.screen().mouseClicked(new MouseButtonEvent(x, y, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), false)) {
			throw new AssertionError("screen did not accept the click on " + button.getMessage().getString());
		}
	}
}
