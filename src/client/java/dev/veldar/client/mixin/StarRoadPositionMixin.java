package dev.veldar.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;

import dev.veldar.client.ClientStarRoad;

@Mixin(ClientPacketListener.class)
public abstract class StarRoadPositionMixin {
	@Inject(method = "handleMovePlayer", at = @At("TAIL"))
	private void veldar$acceptStarRoadStep(ClientboundPlayerPositionPacket packet, CallbackInfo ci) {
		ClientStarRoad.corrected(Minecraft.getInstance().player, packet.change().position());
	}
}
