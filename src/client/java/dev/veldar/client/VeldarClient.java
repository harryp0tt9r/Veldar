package dev.veldar.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientConfigurationNetworking;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

import dev.veldar.Veldar;
import dev.veldar.net.MasterViewPayload;
import dev.veldar.net.PowerTablePayload;
import dev.veldar.net.VersionHelloPayload;
import dev.veldar.net.VersionReplyPayload;

public class VeldarClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		ArtifactTooltip.register();
		// The registry view: replaced on every payload, dropped with the connection
		ClientPlayNetworking.registerGlobalReceiver(MasterViewPayload.TYPE, (payload, context) -> ClientMasterView.set(payload));
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> ClientMasterView.clear());
		// The power table: replaced on every payload (join and /reload), dropped with the connection
		ClientPlayNetworking.registerGlobalReceiver(PowerTablePayload.TYPE, (payload, context) -> ClientPowerTable.set(payload));
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> ClientPowerTable.clear());
		// The Ether: the view object and the interim action bar line (ManaLine), dropped with the connection
		ManaLine.register();
		// The marks of the Обход: kept per session, outlined by the client mixins, dropped with the connection
		ClientPatrol.register();
		// The version handshake: the server decides, the client only answers with its version
		ClientConfigurationNetworking.registerGlobalReceiver(VersionHelloPayload.TYPE,
			(payload, context) -> context.responseSender().sendPacket(new VersionReplyPayload(Veldar.version())));
		StrangerPrediction.register();
		VeldarKeys.register();
		ArmorCooldownHud.register();
		Veldar.LOGGER.info("Veldar client loaded");
	}
}
