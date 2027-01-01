package dev.veldar.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientConfigurationNetworking;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderers;
import net.minecraft.client.renderer.entity.EntityRenderers;

import eu.pb4.graves.registry.GraveBlockEntity;

import dev.veldar.Veldar;
import dev.veldar.shrine.DryWindSpirit;
import dev.veldar.shrine.ShrineSnake;
import dev.veldar.sensitive.SensitiveRenderer;
import dev.veldar.crafting.CraftingStations;
import dev.veldar.crafting.CrystalChargerRenderer;
import dev.veldar.crafting.FoundryScreen;
import dev.veldar.crafting.WorkbenchScreen;
import dev.veldar.izbornik.BookScreen;
import dev.veldar.izbornik.Izbornik;
import dev.veldar.izbornik.ResearchTableScreen;
import dev.veldar.crucible.CrucibleBlockEntities;
import dev.veldar.crucible.CrucibleRenderer;
import dev.veldar.crucible.PedestalRenderer;
import dev.veldar.grave.ObeliskRenderer;
import dev.veldar.grave.VoidTerrainModels;
import dev.veldar.hud.HudConfig;
import dev.veldar.net.ConsumableRefusalPayload;
import dev.veldar.net.MasterViewPayload;
import dev.veldar.net.PowerTablePayload;
import dev.veldar.net.VersionCheck;
import dev.veldar.net.VersionHelloPayload;
import dev.veldar.net.VersionReplyPayload;
import dev.veldar.ward.Ward;
import dev.veldar.ward.WardScreen;

public class VeldarClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		MoteParticle.register();
		SensitiveRenderer.register();
		EntityRenderers.register(DryWindSpirit.TYPE, DryWindRenderer::new);
		EntityRenderers.register(ShrineSnake.TYPE, ShrineSnakeRenderer::new);
		ArtifactTooltip.register();
		DepletedOpalModel.register();
		MenuScreens.register(CraftingStations.FOUNDRY_MENU, FoundryScreen::new);
		MenuScreens.register(CraftingStations.WORKBENCH_MENU, WorkbenchScreen::new);
		MenuScreens.register(Ward.MENU, WardScreen::new);
		MenuScreens.register(Izbornik.TABLE_MENU, ResearchTableScreen::new);
		MenuScreens.register(Izbornik.BOOK_MENU, BookScreen::new);
		BookScreen.registerFriendPortrait();
		InfusionTooltip.register();
		VoidTerrainModels.register();
		ObeliskRenderer.registerOutline();
		// The baked obelisk owns the stone. Its renderer adds the brief Void effects.
		BlockEntityRenderers.register(GraveBlockEntity.BLOCK_ENTITY_TYPE, context -> new ObeliskRenderer());
		BlockEntityRenderers.register(CrucibleBlockEntities.CRUCIBLE, CrucibleRenderer::new);
		BlockEntityRenderers.register(CrucibleBlockEntities.PEDESTAL, PedestalRenderer::new);
		BlockEntityRenderers.register(CraftingStations.CHARGER_ENTITY, context -> new CrystalChargerRenderer());
		// The registry view: replaced on every payload, dropped with the connection
		ClientPlayNetworking.registerGlobalReceiver(MasterViewPayload.TYPE, (payload, context) -> ClientMasterView.set(payload));
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> ClientMasterView.clear());
		// The power table: replaced on every payload (join and /reload), dropped with the connection
		ClientPlayNetworking.registerGlobalReceiver(PowerTablePayload.TYPE, (payload, context) -> ClientPowerTable.set(payload));
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> ClientPowerTable.clear());
		// The marks of the Обход: kept per session, outlined by the client mixins, dropped with the connection
		ClientPatrol.register();
		ClientAdder.register();
		ClientBindweed.register();
		ClientEarthworks.register();
		ClientStarRoad.register();
		LodestarScreen.register();
		// The Ether: the payload receiver, the view object and the flask in its corner (ManaHud), the price quote, the signs
		// row and its payload, and the settings command of the flask; all dropped with the connection
		HudConfig.reload();
		ManaHud.register();
		ChillOverlay.register();
		EtherColdAudio.register();
		ClientPlayNetworking.registerGlobalReceiver(ConsumableRefusalPayload.TYPE, (payload, context) -> {
			var player = context.player();
			if (player.isUsingItem() && player.getUsedItemHand() == payload.hand() && player.getUseItem().is(payload.item())) {
				player.stopUsingItem();
			}
		});
		ClientSigns.register();
		SignRow.register();
		HudSettingsCommand.register();
		// The version handshake: the server decides, the client only answers with its version
		ClientConfigurationNetworking.registerGlobalReceiver(VersionHelloPayload.TYPE,
			(payload, context) -> context.responseSender().sendPacket(new VersionReplyPayload(VersionCheck.protocolVersion())));
		StrangerPrediction.register();
		VeldarKeys.register();
		RecallScreen.register();
		AbilityScreen.register();
		ArmorCooldownHud.register();
		Veldar.LOGGER.info("Veldar client loaded");
	}
}
