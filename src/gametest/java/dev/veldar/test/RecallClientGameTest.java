package dev.veldar.test;

import java.util.UUID;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

import dev.veldar.client.VeldarKeys;
import dev.veldar.master.MasterService;
import dev.veldar.net.RecallMenuActionPayload;

@SuppressWarnings("UnstableApiUsage")
public final class RecallClientGameTest implements FabricClientGameTest {
	@Override
	public void runTest(ClientGameTestContext context) {
		TestWorldSave save;
		String exact;
		try (TestSingleplayerContext world = context.worldBuilder().create()) {
			world.getConnection().waitForChunksRender();
			UUID second = world.getServer().computeOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				var def = TestUtil.def("lodestar");
				MasterService.reissue(server, def, player.nameAndId(), 2);
				return MasterService.issueAdditional(server, def, player.nameAndId(), 2).entry().instance();
			});
			exact = second.toString().substring(0, 8);
			context.waitFor(mc -> ClientPlayNetworking.canSend(RecallMenuActionPayload.TYPE), 40);
			var key = context.computeOnClient(mc -> KeyMappingHelper.getBoundKeyOf(VeldarKeys.RECALL));
			int initial = context.computeOnClient(mc -> VeldarKeys.sent());

			context.getInput().holdShift();
			context.getInput().holdKey(VeldarKeys.RECALL);
			try {
				context.waitFor(mc -> button(mc, exact, true) != null, 80);
				context.runOnClient(mc -> {
					click(mc, button(mc, exact, true));
					click(mc, button(mc, "Назначить", true));
				});
				context.waitFor(mc -> button(mc, "Назначить", false) != null, 80);
				context.waitFor(mc -> button(mc, "Основная ·", true) != null, 80);
				context.getInput().releaseShift();
				context.setScreen(() -> null);
				for (int tick = 0; tick < 5; tick++) {
					context.runOnClient(mc -> KeyMapping.click(key));
					context.waitTick();
				}
				if (context.computeOnClient(mc -> VeldarKeys.sent()) != initial) {
					throw new AssertionError("Shift+V and repeated clicks through screen close must send no plain Recall");
				}
			} finally {
				context.getInput().releaseKey(VeldarKeys.RECALL);
				context.getInput().releaseShift();
			}

			context.waitTicks(2);
			context.getInput().pressKey(VeldarKeys.RECALL);
			context.waitFor(mc -> VeldarKeys.sent() == initial + 1, 40);
			openMenu(context, exact);
			context.runOnClient(mc -> {
				click(mc, button(mc, exact, true));
				click(mc, button(mc, "Переименовать", true));
				var label = mc.gui.screen().children().stream().filter(EditBox.class::isInstance)
					.map(EditBox.class::cast).findFirst().orElseThrow();
				label.setValue("North Star");
				click(mc, button(mc, "Сохранить", true));
			});
			context.waitFor(mc -> button(mc, "North Star", true) != null, 80);
			save = world.getWorldSave();
		}
		try (TestSingleplayerContext world = save.open()) {
			world.getConnection().waitForChunksRender();
			openMenu(context, exact);
			context.waitFor(mc -> button(mc, "Основная · North Star", true) != null, 80);
			context.setScreen(() -> null);
		}
	}

	private static void openMenu(ClientGameTestContext context, String exact) {
		context.getInput().holdShift();
		try {
			context.getInput().pressKey(VeldarKeys.RECALL);
			context.waitFor(mc -> button(mc, exact, true) != null, 80);
		} finally {
			context.getInput().releaseShift();
		}
	}

	private static Button button(Minecraft client, String label, boolean active) {
		if (client.gui.screen() == null) return null;
		return client.gui.screen().children().stream().filter(Button.class::isInstance).map(Button.class::cast)
			.filter(button -> button.active == active && button.getMessage().getString().contains(label))
			.findFirst().orElse(null);
	}

	private static void click(Minecraft client, Button button) {
		if (button == null) throw new AssertionError("expected an interactive Recall button");
		double x = button.getX() + button.getWidth() / 2.0;
		double y = button.getY() + button.getHeight() / 2.0;
		if (!client.gui.screen().mouseClicked(new MouseButtonEvent(x, y, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), false)) {
			throw new AssertionError("Recall screen did not accept the click on " + button.getMessage().getString());
		}
	}
}
