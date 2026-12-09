package dev.veldar.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.network.protocol.PacketUtils;
import net.minecraft.network.protocol.common.ServerboundPongPacket;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.server.network.ServerGamePacketListenerImpl;

import dev.veldar.starfall.CatchFall;

@Mixin(ServerCommonPacketListenerImpl.class)
public abstract class ServerCommonPacketListenerImplMixin {
	@Inject(method = "handlePong", at = @At("HEAD"))
	private void veldar$confirmLeap(ServerboundPongPacket packet, CallbackInfo ci) {
		if (packet.getId() < 0 && (Object) this instanceof ServerGamePacketListenerImpl gameplay) {
			PacketUtils.ensureRunningOnSameThread(packet, gameplay, gameplay.player.level());
			CatchFall.leapAcknowledged(gameplay.player, packet.getId());
		}
	}
}
