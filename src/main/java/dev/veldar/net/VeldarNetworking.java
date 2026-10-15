package dev.veldar.net;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;

import dev.veldar.data.MasterRegistry;

/**
 * Payload types of the mod, registered in common init before any receiver (both sides need the codec). 0.1.8: the
 * registry view; 0.1.10 adds the key press and the version handshake.
 */
public final class VeldarNetworking {
	private VeldarNetworking() {
	}

	public static void init() {
		PayloadTypeRegistry.clientboundPlay().register(MasterViewPayload.TYPE, MasterViewPayload.STREAM_CODEC);
	}

	// Players without the channel (test mock players) get nothing
	public static void sendView(ServerPlayer player, MasterViewPayload view) {
		if (ServerPlayNetworking.canSend(player, MasterViewPayload.TYPE)) ServerPlayNetworking.send(player, view);
	}

	public static void broadcastView(MinecraftServer server, MasterRegistry registry) {
		MasterViewPayload view = MasterViewPayload.of(registry);
		for (ServerPlayer player : PlayerLookup.all(server)) sendView(player, view);
	}
}
