package dev.veldar.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ResultSlot;

@Mixin(ResultSlot.class)
public interface ResultSlotAccessor {
	@Accessor("player")
	Player veldar$crafter();
}
