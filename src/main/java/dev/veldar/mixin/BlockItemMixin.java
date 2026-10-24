package dev.veldar.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.state.BlockState;

import dev.veldar.block.PlacedBlocks;

/**
 * M8 (KB 93 §6.1): BlockItem.placeBlock(BlockPlaceContext, BlockState) is where every block a player places is set (javap
 * 26.3: it writes the state at the context's clicked position and returns whether it worked; the subclasses that place more
 * than one block call it for their main one). When it returned true for a ServerPlayer the position joins that player's ring
 * of placed blocks (PlacedBlocks): the Сердце жилы takes a placed ore for a placed one, not for a vein.
 */
@Mixin(BlockItem.class)
public abstract class BlockItemMixin {
	@Inject(method = "placeBlock", at = @At("RETURN"))
	private void veldar$notePlaced(BlockPlaceContext context, BlockState state, CallbackInfoReturnable<Boolean> cir) {
		if (cir.getReturnValueZ() && context.getPlayer() instanceof ServerPlayer player) {
			PlacedBlocks.placed(player, context.getLevel(), context.getClickedPos());
		}
	}
}
