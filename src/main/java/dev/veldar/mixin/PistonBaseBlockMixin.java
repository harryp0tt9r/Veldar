package dev.veldar.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonStructureResolver;

import dev.veldar.block.PlacedBlocks;

/**
 * A piston moves a block with its placed mark (0.2.14): moveBlocks(Level, BlockPos, Direction, boolean) runs the structure
 * resolver, then sets the moving blocks; here the same resolver is asked first (it only reads the world) and every pushed
 * position that PlacedBlocks knows hands its mark and owner to the position one block on, so a placed ore or log pushed
 * away is still a placed one for the memory counters. The blocks the push destroys lose their marks. The piston's own
 * event runs on the client too, which has no ring.
 */
@Mixin(PistonBaseBlock.class)
public abstract class PistonBaseBlockMixin {
	@Inject(method = "moveBlocks", at = @At("HEAD"))
	private void veldar$carryPlacedMarks(Level level, BlockPos pos, Direction facing, boolean extending, CallbackInfoReturnable<Boolean> cir) {
		if (level.isClientSide()) return;
		PistonStructureResolver resolver = new PistonStructureResolver(level, pos, facing, extending);
		if (!resolver.resolve()) return;
		for (BlockPos destroyed : resolver.getToDestroy()) PlacedBlocks.forget(level, destroyed);
		PlacedBlocks.moved(level, resolver.getToPush(), resolver.getPushDirection());
	}
}
