package dev.veldar.grave;

import java.util.Locale;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;

import dev.veldar.item.VeldarBlocks;

public final class BlackenedGround extends Block {
	public enum VisualStage { FLECKED, INKED, ERODED }

	private static final DustParticleOptions EROSION_DUST = new DustParticleOptions(0x08090B, 0.45F);

	public static boolean isBlackened(BlockState state) {
		return state.is(VeldarBlocks.BLACKENED_EARTH) || state.is(VeldarBlocks.BLACKENED_STONE);
	}

	/** Adjacent infected cells darken the center of a connected patch. Cleansing reverses the same visual stages. */
	public static VisualStage visualStage(BlockGetter level, BlockPos ground) {
		BlockPos.MutableBlockPos sample = new BlockPos.MutableBlockPos();
		int touching = 0;
		for (int dz = -1; dz <= 1; dz++) {
			for (int dx = -1; dx <= 1; dx++) {
				if (dx == 0 && dz == 0) continue;
				sample.setWithOffset(ground, dx, 0, dz);
				if (isBlackened(level.getBlockState(sample))) touching++;
			}
		}
		return touching >= 7 ? VisualStage.ERODED : touching >= 3 ? VisualStage.INKED : VisualStage.FLECKED;
	}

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

	public static final BooleanProperty TURF = BooleanProperty.create("turf");
	private static final EnumProperty<GroundSound> SOUND = EnumProperty.create("ground_sound", GroundSound.class);

	public BlackenedGround(Properties properties, boolean stone) {
		super(properties);
		registerDefaultState(defaultBlockState().setValue(SOUND, stone ? GroundSound.STONE : GroundSound.GRAVEL).setValue(TURF, false));
	}

	@Override
	protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
		builder.add(SOUND, TURF);
	}

	@Override
	protected SoundType getSoundType(BlockState state) {
		return state.getValue(SOUND).sound;
	}

	static BlockState withOriginalSound(Block blackened, BlockState original) {
		BlockState state = blackened.defaultBlockState().setValue(TURF, original.is(Blocks.GRASS_BLOCK));
		SoundType originalSound = original.getSoundType();
		for (GroundSound sound : GroundSound.values()) {
			if (sound.sound == originalSound) return state.setValue(SOUND, sound);
		}
		return state;
	}

	@Override
	public void animateTick(BlockState state, Level level, BlockPos pos, RandomSource random) {
		if (random.nextInt(96) != 0 || !level.getBlockState(pos.above()).isAir()
			|| visualStage(level, pos) != VisualStage.ERODED) return;
		level.addParticle(EROSION_DUST,
			pos.getX() + random.nextFloat(), pos.getY() + 1.02, pos.getZ() + random.nextFloat(),
			(random.nextFloat() - .5) * .03, .065, (random.nextFloat() - .5) * .03);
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
