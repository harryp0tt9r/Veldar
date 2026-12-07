package dev.veldar.item;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;

import dev.veldar.channel.HearthApproachVisuals;
import dev.veldar.hearth.HearthService;

/**
 * Последний Очаг as a block: lodestone look and feel, immovable, immune to explosions, withers and the dragon (all in
 * its properties and tags). Placed by a player it is lit (HearthService.light): the one point and its keeper. The
 * placement gate is on the item, the break gate a PlayerBlockBreakEvents listener of HearthService.
 */
public class HearthBlock extends Block {
	public static final BooleanProperty APPROACHING = BooleanProperty.create("approaching");

	public HearthBlock(Properties properties) {
		super(properties);
		registerDefaultState(defaultBlockState().setValue(APPROACHING, false));
	}

	@Override
	protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
		builder.add(APPROACHING);
	}

	@Override
	protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
		if (state.getValue(APPROACHING)) HearthApproachVisuals.expire(level, pos, state);
	}

	// Called by BlockItem.place on both sides once the block stands, before the item is used up
	@Override
	public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
		super.setPlacedBy(level, pos, state, placer, stack);
		if (level instanceof ServerLevel serverLevel) HearthService.light(serverLevel, pos, placer);
	}
}
