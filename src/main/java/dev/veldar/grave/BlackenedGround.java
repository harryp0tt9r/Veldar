package dev.veldar.grave;

import java.util.Locale;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;

import dev.veldar.item.VeldarBlocks;

public final class BlackenedGround extends Block {
	private enum GroundSound implements StringRepresentable {
		GRASS(SoundType.GRASS), GRAVEL(SoundType.GRAVEL), ROOTED_DIRT(SoundType.ROOTED_DIRT), MOSS(SoundType.MOSS),
		STONE(SoundType.STONE), TUFF(SoundType.TUFF), DEEPSLATE(SoundType.DEEPSLATE);

		final SoundType sound;

		GroundSound(SoundType sound) {
			this.sound = sound;
		}

		@Override
		public String getSerializedName() {
			return name().toLowerCase(Locale.ROOT);
		}
	}

	private static final EnumProperty<GroundSound> SOUND = EnumProperty.create("ground_sound", GroundSound.class);

	public BlackenedGround(Properties properties, boolean stone) {
		super(properties);
		registerDefaultState(defaultBlockState().setValue(SOUND, stone ? GroundSound.STONE : GroundSound.GRAVEL));
	}

	@Override
	protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
		builder.add(SOUND);
	}

	@Override
	protected SoundType getSoundType(BlockState state) {
		return state.getValue(SOUND).sound;
	}

	static BlockState withOriginalSound(Block blackened, BlockState original) {
		BlockState state = blackened.defaultBlockState();
		SoundType originalSound = original.getSoundType();
		for (GroundSound sound : GroundSound.values()) {
			if (sound.sound == originalSound) return state.setValue(SOUND, sound);
		}
		return state;
	}

	@Override
	protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean movedByPiston) {
		if (!level.getBlockState(pos).is(this)) ObeliskCorruption.forgetGround(level, pos);
		super.affectNeighborsAfterRemoval(state, level, pos, movedByPiston);
	}

	@Override
	protected ItemStack getCloneItemStack(LevelReader level, BlockPos pos, BlockState state, boolean includeData) {
		return new ItemStack(state.is(VeldarBlocks.BLACKENED_EARTH) ? Items.DIRT : Items.STONE);
	}
}
