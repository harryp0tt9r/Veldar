package dev.veldar.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

import dev.veldar.Veldar;
import dev.veldar.net.MasterViewPayload;

public class VeldarClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		ArtifactTooltip.register();
		// The registry view: replaced on every payload, dropped with the connection
		ClientPlayNetworking.registerGlobalReceiver(MasterViewPayload.TYPE, (payload, context) -> ClientMasterView.set(payload));
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> ClientMasterView.clear());
		StrangerPrediction.register();
		Veldar.LOGGER.info("Veldar client loaded");
	}
}
