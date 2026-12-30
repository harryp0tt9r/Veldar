package dev.veldar.client;


import java.util.Arrays;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Options;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

import dev.veldar.Veldar;
import dev.veldar.accessory.AccessoryInventoryScreen;
import dev.veldar.master.MasterDef;
import dev.veldar.net.AccessoriesExpandedPayload;
import dev.veldar.net.KeyPressPayload;
import dev.veldar.net.RecallPressPayload;
import dev.veldar.power.KeyEdge;
import dev.veldar.power.PowerKey;
import dev.veldar.text.Texts;

/**
 * The keys of the mod in the category «Наследие Велдаров» (FT §6.1): X the artifact's power, Z the armor's, H the third
 * power and the toggles (0.2.4; its mapping keeps the id key.veldar.reserve_1 so a binding saved before survives, only
 * the name «Третья способность» is new); O and P are no longer registered (0.2.14: they took vanilla's Friends Screen and
 * Social Interactions and sent nothing). Codes are SDL3 scancodes (InputConstants). Every client tick
 * each key is drained and one press is sent per down-edge (KeyEdge), never per OS key repeat, and only while the game
 * takes key presses: in a world, no screen open, not a spectator, and the server has the channel. The edge follows the
 * key also while that is not so, and it follows the key itself rather than the mapping: a screen releases every mapping
 * when it opens, and an OS repeat or (on Windows and Linux) the closing screen sets it again, which would look like a
 * new press of a key held all along. So a key held through a screen does not fire again.
 */
public final class VeldarKeys {
	public static final KeyMapping.Category CATEGORY = KeyMapping.Category.register(Veldar.id("main"));
	public static final KeyMapping ABILITY = new KeyMapping(MasterDef.KEY_X, InputConstants.Type.KEYBOARD, InputConstants.KEY_X, CATEGORY);
	public static final KeyMapping ARMOR = new KeyMapping(MasterDef.KEY_Z, InputConstants.Type.KEYBOARD, InputConstants.KEY_Z, CATEGORY);
	public static final KeyMapping THIRD = new KeyMapping(Texts.KEY_THIRD, InputConstants.Type.KEYBOARD, InputConstants.KEY_H, CATEGORY);

	public static final KeyMapping RECALL = new KeyMapping(Texts.KEY_RECALL, InputConstants.Type.KEYBOARD, InputConstants.KEY_V, CATEGORY);

	public static final KeyMapping TRAVEL = new KeyMapping("key.veldar.travel", InputConstants.Type.KEYBOARD, InputConstants.KEY_G, CATEGORY);
	public static final KeyMapping ACCESSORIES = new KeyMapping("key.veldar.accessories", InputConstants.Type.KEYBOARD, InputConstants.KEY_B, CATEGORY);
	private static final KeyEdge ACCESSORIES_EDGE = new KeyEdge();
	private static final KeyEdge TRAVEL_EDGE = new KeyEdge();
	private static final KeyEdge RECALL_EDGE = new KeyEdge();
	private static final KeyEdge ABILITY_EDGE = new KeyEdge();
	private static final KeyEdge ARMOR_EDGE = new KeyEdge();
	private static final KeyEdge THIRD_EDGE = new KeyEdge();
	// Presses sent since the start (tests)
	private static int sent;

	private VeldarKeys() {
	}

	// Before Options exists: from onInitializeClient
	public static void register() {
		KeyMappingHelper.registerKeyMapping(ABILITY);
		KeyMappingHelper.registerKeyMapping(ARMOR);
		KeyMappingHelper.registerKeyMapping(THIRD);
		KeyMappingHelper.registerKeyMapping(RECALL);
		KeyMappingHelper.registerKeyMapping(TRAVEL);
		KeyMappingHelper.registerKeyMapping(ACCESSORIES);
		ClientTickEvents.END_CLIENT_TICK.register(VeldarKeys::tick);
	}

	private static void tick(Minecraft minecraft) {
		boolean open = gateOpen(minecraft);
		if (pressed(ABILITY, ABILITY_EDGE) && open && !(minecraft.hasShiftDown() && LodestarScreen.open(minecraft))) {
			ClientPlayNetworking.send(new KeyPressPayload(PowerKey.X));
			sent++;
		}
		open = open && minecraft.gui.screen() == null;
		poll(ARMOR, ARMOR_EDGE, PowerKey.Z, open);
		poll(THIRD, THIRD_EDGE, PowerKey.H, open);
		if (pressed(RECALL, RECALL_EDGE) && open) {
			if (minecraft.hasShiftDown()) {
				RecallScreen.open(minecraft);
			} else if (ClientPlayNetworking.canSend(RecallPressPayload.TYPE)) {
				ClientPlayNetworking.send(RecallPressPayload.INSTANCE);
				sent++;
			}
		}
		if (pressed(TRAVEL, TRAVEL_EDGE) && open) LodestarScreen.open(minecraft);
		if (pressed(ACCESSORIES, ACCESSORIES_EDGE) && minecraft.gui.screen() == null) openAccessories(minecraft);
	}

	public static boolean closeAccessories(Screen screen) {
		if (!(screen instanceof AccessoryInventoryScreen inventory) || inventory.veldar$accessoryShortcutCaptured()
				|| !ClientPlayNetworking.canSend(AccessoriesExpandedPayload.TYPE)) return false;
		ACCESSORIES_EDGE.update(true, 0);
		screen.onClose();
		return true;
	}

	private static void openAccessories(Minecraft minecraft) {
		LocalPlayer player = minecraft.player;
		if (player == null || !player.isAlive() || player.isSpectator() || player.hasInfiniteMaterials()
				|| player.containerMenu != player.inventoryMenu
				|| !player.inventoryMenu.getCarried().isEmpty()
				|| !ClientPlayNetworking.canSend(AccessoriesExpandedPayload.TYPE)) return;
		minecraft.getTutorial().onOpenInventory();
		var screen = new InventoryScreen(player);
		minecraft.gui.setScreen(screen);
		((AccessoryInventoryScreen) screen).veldar$openAccessories();
	}

	private static void poll(KeyMapping mapping, KeyEdge edge, PowerKey key, boolean open) {
		poll(mapping, edge, open, () -> ClientPlayNetworking.send(new KeyPressPayload(key)));
	}

	private static void poll(KeyMapping mapping, KeyEdge edge, boolean open, Runnable send) {
		if (pressed(mapping, edge) && open) {
			send.run();
			sent++;
		}
	}

	private static boolean pressed(KeyMapping mapping, KeyEdge edge) {
		int clicks = 0;
		while (mapping.consumeClick()) clicks++;
		return edge.update(held(mapping), clicks);
	}

	// The bound key is down on the keyboard; a mapping bound to a mouse button (or to nothing) answers for itself
	private static boolean held(KeyMapping mapping) {
		InputConstants.Key key = KeyMappingHelper.getBoundKeyOf(mapping);
		if (key.getType() != InputConstants.Type.KEYBOARD || key.equals(InputConstants.UNKNOWN)) return mapping.isDown();
		return InputConstants.isKeyDown(key.getValue());
	}

	public static boolean gateOpen(Minecraft minecraft) {
		LocalPlayer player = minecraft.player;
		return player != null && minecraft.getConnection() != null && minecraft.gui.screen() == null && !player.isSpectator()
			&& ClientPlayNetworking.canSend(KeyPressPayload.TYPE);
	}

	// SDL reports the current layout (e.g. Ч for X). Label the default shortcuts consistently with the guide.
	static Component keyLabel(KeyMapping mapping) {
		var key = KeyMappingHelper.getBoundKeyOf(mapping);
		if (key.getType() == InputConstants.Type.KEYBOARD) {
			if (key.getValue() == InputConstants.KEY_LSHIFT) return Component.literal("Shift");
			if (key.getValue() >= InputConstants.KEY_A && key.getValue() <= InputConstants.KEY_Z) {
				return Component.literal(Character.toString('A' + key.getValue() - InputConstants.KEY_A));
			}
		}
		return mapping.getTranslatedKeyMessage();
	}

	public static KeyMapping mapping(PowerKey key) {
		return switch (key) {
			case X -> ABILITY;
			case Z -> ARMOR;
			case H -> THIRD;
			case NONE -> throw new IllegalArgumentException("No mapping for NONE");
		};
	}

	public static boolean conflicts(PowerKey key, Options options) {
		KeyMapping mapping = mapping(key);
		return !mapping.isUnbound() && Arrays.stream(options.keyMappings)
			// Debug actions such as F3+H store just H. The modifier and overlay themselves are standalone keys.
			.filter(other -> other.getCategory() != KeyMapping.Category.DEBUG
				|| other == options.keyDebugModifier || other == options.keyDebugOverlay)
			.anyMatch(other -> other != mapping && mapping.same(other));
	}

	public static int sent() {
		return sent;
	}
}
