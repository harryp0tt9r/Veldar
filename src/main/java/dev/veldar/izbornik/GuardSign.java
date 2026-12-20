package dev.veldar.izbornik;

import dev.veldar.Veldar;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

/** Authored marker for the guardhouse. No item, world generation or scan of ordinary signs. */
public final class GuardSign extends Block {
	private static final ResourceKey<Block> KEY = ResourceKey.create(Registries.BLOCK, Veldar.id("guard_sign"));
	public static final Block BLOCK = Registry.register(BuiltInRegistries.BLOCK, KEY,
		new GuardSign(Properties.of().setId(KEY).strength(2, 6)));

	private GuardSign(Properties properties) {
		super(properties);
	}

	public static void init() {}

	@Override
	protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
		if (player instanceof ServerPlayer viewer && viewer.isAlive() && !viewer.isSpectator()) {
			Knowledge.inspectGuardSign(viewer);
		}
		return InteractionResult.SUCCESS;
	}
}
