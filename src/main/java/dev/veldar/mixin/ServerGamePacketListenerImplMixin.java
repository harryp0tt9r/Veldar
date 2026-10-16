package dev.veldar.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

import org.spongepowered.asm.mixin.Mixin;

import net.minecraft.network.protocol.game.ServerboundRenameItemPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;

import dev.veldar.protect.ProtectionNotice;

/**
 * Who typed a name into the anvil: the rename packet calls AnvilMenu.setItemName -> createResult outside any click, and
 * it is the usual way a master meets the anvil (the click that puts it in gives no result yet, so no notice). The packet
 * runs with its player in ProtectionNotice.CLICKER, as a click does (AbstractContainerMenuMixin); the throttle keeps it
 * to one notice per THROTTLE ticks while the player types.
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ServerGamePacketListenerImplMixin {
	@WrapMethod(method = "handleRenameItem")
	private void veldar$rememberRenamer(ServerboundRenameItemPacket packet, Operation<Void> original) {
		ServerPlayer before = ProtectionNotice.CLICKER.get();
		ProtectionNotice.CLICKER.set(((ServerGamePacketListenerImpl) (Object) this).player);
		try {
			original.call(packet);
		} finally {
			if (before == null) {
				ProtectionNotice.CLICKER.remove();
			} else {
				ProtectionNotice.CLICKER.set(before);
			}
		}
	}
}
