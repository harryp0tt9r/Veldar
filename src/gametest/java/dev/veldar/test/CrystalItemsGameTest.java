package dev.veldar.test;

import java.util.List;
import java.util.Set;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.AmethystClusterBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.Veldar;
import dev.veldar.crystal.CrystalKind;
import dev.veldar.item.VeldarBlocks;

public class CrystalItemsGameTest {
	@GameTest
	public void crystalDrusesAttachAndDropWhenUnsupported(GameTestHelper helper) {
		var player = helper.makeMockPlayer(GameType.CREATIVE);
		BlockPos support = new BlockPos(2, 2, 2);
		for (CrystalKind crystal : CrystalKind.values()) {
			for (Direction face : List.of(Direction.UP, Direction.DOWN, Direction.NORTH)) {
				helper.setBlock(support, Blocks.STONE);
				BlockPos druse = support.relative(face);
				helper.placeAt(player, new ItemStack(crystal.druseItem()), support, face);
				helper.assertBlockPresent(crystal.druse(), druse);
				helper.assertBlockProperty(druse, AmethystClusterBlock.FACING, face);
				helper.assertValueEqual(helper.getBlockState(druse).getLightEmission(), 4, Component.literal("druse light"));
				helper.setBlock(support, Blocks.AIR);
				helper.assertBlockPresent(Blocks.AIR, druse);
			}
		}
		helper.succeed();
	}

	@GameTest
	public void crystalMiningLootAndTags(GameTestHelper helper) {
		var shardTag = TagKey.create(Registries.ITEM, Veldar.id("crystal_shards"));
		Set<String> expected = Set.of("veldar:jacinth_shard", "veldar:serpentine_shard", "veldar:rock_crystal_shard",
			"veldar:morion_shard", "veldar:amber_shard");
		var shards = TestUtil.regs(helper).lookupOrThrow(Registries.ITEM).getOrThrow(shardTag).stream()
			.map(holder -> holder.unwrapKey().orElseThrow().identifier().toString()).collect(java.util.stream.Collectors.toSet());
		helper.assertValueEqual(shards, expected, Component.literal("shard tag contents"));
		helper.assertTrue(VeldarBlocks.LAST_HEARTH.defaultBlockState().is(BlockTags.MINEABLE_WITH_PICKAXE),
			"the Hearth is still mined with a pickaxe");

		var player = helper.makeMockServerPlayer(GameType.SURVIVAL);
		ItemStack fortune = new ItemStack(Items.WOODEN_PICKAXE);
		ItemStack silk = new ItemStack(Items.WOODEN_PICKAXE);
		var enchantments = TestUtil.regs(helper).lookupOrThrow(Registries.ENCHANTMENT);
		fortune.enchant(enchantments.getOrThrow(Enchantments.FORTUNE), 3);
		silk.enchant(enchantments.getOrThrow(Enchantments.SILK_TOUCH), 1);
		var level = helper.getLevel();
		var pos = helper.absolutePos(new BlockPos(1, 1, 1));
		for (CrystalKind crystal : CrystalKind.values()) {
			var state = crystal.druse().defaultBlockState();
			helper.assertTrue(state.is(BlockTags.MINEABLE_WITH_PICKAXE), "druse can be mined faster with a pickaxe");
			assertDrop(helper, Block.getDrops(state, level, pos, null, player, ItemStack.EMPTY), crystal.shard(), 1, 1);
			assertDrop(helper, Block.getDrops(state, level, pos, null, player, new ItemStack(Items.IRON_AXE)), crystal.shard(), 1, 1);
			assertDrop(helper, Block.getDrops(state, level, pos, null, player, silk), crystal.druseItem(), 1, 1);
			for (Item pickaxe : List.of(Items.WOODEN_PICKAXE, Items.STONE_PICKAXE, Items.COPPER_PICKAXE, Items.IRON_PICKAXE,
					Items.GOLDEN_PICKAXE, Items.DIAMOND_PICKAXE, Items.NETHERITE_PICKAXE)) {
				assertDrop(helper, Block.getDrops(state, level, pos, null, player, new ItemStack(pickaxe)), crystal.shard(), 2, 4);
			}
			int highestFortune = 0;
			for (int i = 0; i < 80; i++) {
				highestFortune = Math.max(highestFortune,
					assertDrop(helper, Block.getDrops(state, level, pos, null, player, fortune), crystal.shard(), 2, 16));
			}
			helper.assertTrue(highestFortune > 4, "Fortune can go above the ordinary maximum for " + crystal);
		}
		helper.succeed();
	}

	private static int assertDrop(GameTestHelper helper, List<ItemStack> drops, Item item, int min, int max) {
		helper.assertTrue(drops.size() == 1 && drops.getFirst().is(item), "expected " + item + " but got " + drops);
		int count = drops.getFirst().getCount();
		helper.assertTrue(count >= min && count <= max, item + " count " + count + " outside [" + min + ", " + max + "]");
		return count;
	}
}
