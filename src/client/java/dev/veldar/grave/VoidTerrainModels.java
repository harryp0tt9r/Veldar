package dev.veldar.grave;

import java.util.Locale;
import java.util.function.Predicate;

import dev.veldar.Veldar;
import dev.veldar.grave.BlackenedGround.VisualStage;
import dev.veldar.item.VeldarBlocks;

import net.fabricmc.fabric.api.client.model.loading.v1.ModelLoadingPlugin;
import net.fabricmc.fabric.api.client.model.loading.v1.wrapper.WrapperBlockStateModel;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadAtlas;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter;
import net.fabricmc.fabric.api.client.renderer.v1.sprite.FabricTextureAtlas;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.data.AtlasIds;
import net.minecraft.client.resources.model.ModelBaker;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.AzaleaBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BushBlock;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.FlowerBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.TallFlowerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

/** Reuses the natural blocks' geometry and states so axe axis, water and leaf decay remain vanilla. */
public final class VoidTerrainModels {
	private enum Texture {
		BARK, LOG_END, LEAVES("", "_sprigs", "_rosettes", "_ragged"),
		TURF_TOP("", "_sparse", "_rooted", "_matted"), TURF_SIDE("", "_sparse", "_rooted", "_matted"),
		SOIL("", "_clods", "_silt", "_roots"),
		PLANT("", "_broken", "_tuft"), FLOWER("", "_bell", "_cluster"), FLOWER_STEM, FLOWER_DISK,
		SHRUB("", "_low", "_seeded"), SHRUB_BARE, ROCK;

		private final String[] variants;

		Texture(String... variants) {
			this.variants = variants.length == 0 ? new String[] { "" } : variants;
		}

		String id() {
			return name().toLowerCase(Locale.ROOT);
		}

		boolean isPlant() {
			return switch (this) {
				case PLANT, FLOWER, FLOWER_STEM, FLOWER_DISK, SHRUB, SHRUB_BARE -> true;
				default -> false;
			};
		}
	}

	private static final ModelBaker.SharedOperationKey<Material.Baked[][][]> MATERIALS = baker -> {
		Material.Baked[][][] materials = new Material.Baked[Texture.values().length][VisualStage.values().length][];
		for (Texture tex : Texture.values()) {
			for (VisualStage stage : VisualStage.values()) {
				var variants = new Material.Baked[tex.variants.length];
				for (int i = 0; i < variants.length; i++) {
					String name = "block/void/" + tex.id() + tex.variants[i] + "_" + stage.name().toLowerCase(Locale.ROOT);
					variants[i] = baker.materials().get(new Material(Veldar.id(name)), () -> name);
				}
				materials[tex.ordinal()][stage.ordinal()] = variants;
			}
		}
		return materials;
	};

	private VoidTerrainModels() {}

	public static void register() {
		ModelLoadingPlugin.register(context -> context.modifyBlockModelAfterBake().register((model, bake) -> {
			BlockState state = bake.state();
			Texture texture = texture(state);
			if (texture == null) return model;
			int variantCount = texture == Texture.PLANT && !isGroundGrass(state) ? 1 : texture.variants.length;
			int fixedVariant = state.is(Blocks.SWEET_BERRY_BUSH) ? berryVariant(state) : -1;
			return new TaintedModel(model, texture, bake.baker().compute(MATERIALS), variantCount, fixedVariant);
		}));
	}

	private static Texture texture(BlockState state) {
		if (state.is(VeldarBlocks.BLACKENED_STONE)) return Texture.ROCK;
		if (state.is(VeldarBlocks.BLACKENED_EARTH)) return state.getValue(BlackenedGround.TURF) ? Texture.TURF_TOP : Texture.SOIL;
		// Data-pack tags are not yet bound on the first client model bake.
		var block = state.getBlock();
		if (block instanceof LeavesBlock || block instanceof AzaleaBlock) return Texture.LEAVES;
		if (state.hasProperty(RotatedPillarBlock.AXIS)) {
			String id = BuiltInRegistries.BLOCK.getKey(block).getPath();
			if (id.endsWith("_log") || id.endsWith("_wood") || id.endsWith("_stem") || id.endsWith("_hyphae")) return Texture.BARK;
		}
		if (state.is(Blocks.SUNFLOWER) || block instanceof TallFlowerBlock) {
			return state.getValue(DoublePlantBlock.HALF) == DoubleBlockHalf.LOWER ? Texture.FLOWER_STEM : Texture.FLOWER;
		}
		if (block instanceof FlowerBlock) return Texture.FLOWER;
		if (state.is(Blocks.DEAD_BUSH)
			|| state.is(Blocks.SWEET_BERRY_BUSH) && state.getValue(SweetBerryBushBlock.AGE) == 0) return Texture.SHRUB_BARE;
		if (state.is(Blocks.BUSH) || state.is(Blocks.FIREFLY_BUSH) || state.is(Blocks.SWEET_BERRY_BUSH)) return Texture.SHRUB;
		if (block instanceof DoublePlantBlock || block.getClass() == BushBlock.class
			|| state.is(Blocks.FERN) || isGroundGrass(state)) return Texture.PLANT;
		return null;
	}

	private static int berryVariant(BlockState state) {
		return switch (state.getValue(SweetBerryBushBlock.AGE)) {
			case 1 -> 1;
			case 3 -> 2;
			default -> 0;
		};
	}

	private static boolean isGroundGrass(BlockState state) {
		return state.is(Blocks.SHORT_GRASS) || state.is(Blocks.TALL_GRASS)
			|| state.is(Blocks.SHORT_DRY_GRASS) || state.is(Blocks.TALL_DRY_GRASS);
	}

	private static VisualStage affectedStage(BlockGetter level, BlockPos pos, BlockState state, Texture texture) {
		if (BlackenedGround.isBlackened(state)) return BlackenedGround.visualStage(level, pos);
		int depth = texture.isPlant() || state.getBlock() instanceof AzaleaBlock ? 2 : 10;
		BlockPos.MutableBlockPos below = pos.mutable();
		for (int i = 0; i < depth; i++) {
			below.move(Direction.DOWN);
			var lower = level.getBlockState(below);
			if (BlackenedGround.isBlackened(lower)) return BlackenedGround.visualStage(level, below);
			if (lower.isAir() || lower.canBeReplaced() || lower.is(BlockTags.LOGS) || lower.is(BlockTags.LEAVES)
				|| state.hasProperty(DoublePlantBlock.HALF) && lower.is(state.getBlock())) continue;
			if (texture != Texture.PLANT) {
				// Trunks and many flowers or shrubs can prevent the ground directly below from converting.
				for (Direction side : Direction.Plane.HORIZONTAL) {
					BlockPos edge = below.relative(side);
					if (BlackenedGround.isBlackened(level.getBlockState(edge))) return BlackenedGround.visualStage(level, edge);
				}
			}
			break;
		}
		return null;
	}

	private static final class TaintedModel extends WrapperBlockStateModel {
		private final Texture texture;
		private final Material.Baked[][][] materials;
		private final int variantCount;
		private final int fixedVariant;

		TaintedModel(BlockStateModel source, Texture texture, Material.Baked[][][] materials, int variantCount, int fixedVariant) {
			super(source);
			this.texture = texture;
			this.materials = materials;
			this.variantCount = variantCount;
			this.fixedVariant = fixedVariant;
		}

		@Override
		public void emitQuads(QuadEmitter emitter, BlockAndTintGetter level, BlockPos pos, BlockState state,
			RandomSource random, Predicate<Direction> cull) {
			VisualStage stage = affectedStage(level, pos, state, this.texture);
			if (stage == null) {
				super.emitQuads(emitter, level, pos, state, random, cull);
				return;
			}
			var atlas = Minecraft.getInstance().getAtlasManager().getAtlasOrThrow(AtlasIds.BLOCKS);
			var finder = ((FabricTextureAtlas) atlas).spriteFinder();
			int speckle = Long.hashCode(Mth.getSeed(pos));
			int spriteVariant = this.fixedVariant >= 0 ? this.fixedVariant : Math.floorMod(speckle >> 2, this.variantCount);
			emitter.pushTransform(quad -> {
				if (quad.atlas() != QuadAtlas.BLOCK) return true;
				Direction face = quad.lightFace();
				var old = finder.find(quad);
				String sprite = old.contents().name().getPath();
				if (sprite.endsWith("_emissive")) return false;
				Texture target = switch (this.texture) {
					case TURF_TOP -> face == Direction.UP ? Texture.TURF_TOP : face == Direction.DOWN ? Texture.SOIL : Texture.TURF_SIDE;
					case BARK -> face.getAxis() == state.getValue(RotatedPillarBlock.AXIS) ? Texture.LOG_END : Texture.BARK;
					case FLOWER -> switch (sprite) {
						case "block/sunflower_top" -> Texture.FLOWER_STEM;
						case "block/sunflower_front", "block/sunflower_back" -> Texture.FLOWER_DISK;
						default -> Texture.FLOWER;
					};
					case LEAVES -> sprite.equals("block/azalea_plant") ? Texture.SHRUB_BARE : Texture.LEAVES;
					default -> this.texture;
				};
				var variants = this.materials[target.ordinal()][stage.ordinal()];
				var material = variants[spriteVariant % variants.length];
				for (int i = 0; i < 4; i++) {
					quad.uv(i, (quad.u(i) - old.getU0()) / (old.getU1() - old.getU0()),
						(quad.v(i) - old.getV0()) / (old.getV1() - old.getV0()));
				}
				int orientation = switch (target) {
					case LEAVES, TURF_TOP, SOIL, ROCK -> speckle & 3;
					case BARK, LOG_END, TURF_SIDE -> (speckle & 1) == 0 ? 0 : QuadEmitter.BAKE_FLIP_U;
					default -> 0;
				};
				quad.materialBake(material, QuadEmitter.BAKE_NORMALIZED | orientation);
				quad.tintIndex(-1);
				quad.emissive(false);
				if (target == Texture.LEAVES || target.isPlant()) quad.chunkLayer(ChunkSectionLayer.CUTOUT);
				return true;
			});
			try {
				super.emitQuads(emitter, level, pos, state, random, cull);
			} finally {
				emitter.popTransform();
			}
		}
	}
}
