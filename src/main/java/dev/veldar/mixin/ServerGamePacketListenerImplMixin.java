package dev.veldar.mixin;

import java.util.Set;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundRenameItemPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.Relative;

import dev.veldar.crafting.WorkbenchMenu;
import dev.veldar.petrel.BeatenPath;
import dev.veldar.petrel.Waymarks;
import dev.veldar.protect.ProtectionNotice;
import dev.veldar.starfall.CatchFall;
import dev.veldar.starfall.StarRoad;

/**
 * Who typed a name into the anvil: the rename packet calls AnvilMenu.setItemName -> createResult outside any click, and
 * it is the usual way a master meets the anvil (the click that puts it in gives no result yet, so no notice). The packet
 * runs with its player in ProtectionNotice.CLICKER, as a click does (AbstractContainerMenuMixin); the throttle keeps it
 * to one notice per THROTTLE ticks while the player types.
 * <p>
 * Every teleport of a player inside his world ends in teleport(PositionMoveRotation, Set): ServerPlayer.teleport for the
 * same world (an ender pearl, a command), teleportTo, teleportRelative, and teleport(x, y, z, yaw, pitch) (javap 26.3).
 * None of them touches the ground flag, so a player moved down a tower still stands «on the ground»: the Подхват is told, and
 * the fall it measures begins again at the new place. The route also breaks continuity at the teleport.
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

	@Inject(method = "handleContainerClick", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/inventory/AbstractContainerMenu;suppressRemoteUpdates()V"), cancellable = true)
	private void veldar$verifyWorkbenchResult(ServerboundContainerClickPacket packet, CallbackInfo ci) {
		ServerPlayer player = ((ServerGamePacketListenerImpl) (Object) this).player;
		if (WorkbenchMenu.isResult(packet.slotNum()) && player.containerMenu instanceof WorkbenchMenu menu
				&& !menu.acceptsResultPacket(player, packet.stateId())) ci.cancel();
	}

	// Early returns handled refused or non-player movement. The tail has the accepted feet position and ground flag.
	@Inject(method = "handlePlayerPositionChange(DDDFFZZ)V", at = @At("TAIL"))
	private void veldar$acceptedPlayerMove(CallbackInfo ci) {
		ServerPlayer player = ((ServerGamePacketListenerImpl) (Object) this).player;
		if (CatchFall.leapMoved(player)) BeatenPath.breakSteps(player);
		else Waymarks.moved(player);
	}

	@Inject(method = "handlePlayerInput", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/server/level/ServerPlayer;setLastClientInput(Lnet/minecraft/world/entity/player/Input;)V"))
	private void veldar$jumpOnStarRoad(ServerboundPlayerInputPacket packet, CallbackInfo ci) {
		ServerPlayer player = ((ServerGamePacketListenerImpl) (Object) this).player;
		if (packet.input().jump() && !player.getLastClientInput().jump()) StarRoad.jump(player);
	}

	@Inject(method = "teleport(Lnet/minecraft/world/entity/PositionMoveRotation;Ljava/util/Set;)V", at = @At("TAIL"))
	private void veldar$teleported(PositionMoveRotation destination, Set<Relative> relatives, CallbackInfo ci) {
		ServerPlayer player = ((ServerGamePacketListenerImpl) (Object) this).player;
		StarRoad.teleported(player);
		CatchFall.teleported(player);
		BeatenPath.onTeleport(player);
	}
}
