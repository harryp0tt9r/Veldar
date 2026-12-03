package dev.veldar.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

import org.spongepowered.asm.mixin.Mixin;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;

import dev.veldar.protect.ProtectionNotice;

/**
 * Who clicked (FT-C14): every slot, bundle, anvil and grindstone refusal of a click happens inside clicked, which keeps
 * the server player in ProtectionNotice.CLICKER for that time. On the client (prediction) the player is no server
 * player and nothing is told.
 */
@Mixin(AbstractContainerMenu.class)
public abstract class AbstractContainerMenuMixin {
	@WrapMethod(method = "clicked")
	private void veldar$rememberClicker(int slot, int button, ContainerInput input, Player player, Operation<Void> original) {
		ServerPlayer before = ProtectionNotice.CLICKER.get();
		ProtectionNotice.CLICKER.set(player instanceof ServerPlayer clicker ? clicker : null);
		try {
			original.call(slot, button, input, player);
		} finally {
			if (before == null) {
				ProtectionNotice.CLICKER.remove();
			} else {
				ProtectionNotice.CLICKER.set(before);
			}
		}
	}
}
