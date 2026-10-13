package dev.veldar.client;

import net.fabricmc.api.ClientModInitializer;

import dev.veldar.Veldar;

public class VeldarClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		Veldar.LOGGER.info("Veldar client loaded");
	}
}
