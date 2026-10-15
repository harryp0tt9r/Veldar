package dev.veldar.client;

import net.minecraft.world.InteractionResult;

import net.fabricmc.fabric.api.event.player.UseItemCallback;

/**
 * The client side of «the bow does not draw, the star is not raised» (A45). The server refuses the use (StrangerGuard),
 * but the client would already show the bow drawn. SUCCESS here skips the local use and still sends the use packet,
 * so the server refuses it and sends the notice.
 */
public final class StrangerPrediction {
	private StrangerPrediction() {
	}

	public static void register() {
		UseItemCallback.EVENT.register((player, level, hand) -> {
			if (!level.isClientSide()) return InteractionResult.PASS;
			return ClientMasterView.refuses(player.getUUID(), player.getItemInHand(hand)) ? InteractionResult.SUCCESS : InteractionResult.PASS;
		});
	}
}
