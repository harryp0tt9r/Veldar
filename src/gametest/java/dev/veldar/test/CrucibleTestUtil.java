package dev.veldar.test;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import dev.veldar.crucible.CrucibleBlockEntity;
import dev.veldar.crucible.PedestalBlockEntity;

final class CrucibleTestUtil {
	private CrucibleTestUtil() {
	}

	static CrucibleBlockEntity crucible(GameTestHelper helper, BlockPos relative) {
		BlockEntity entity = helper.getLevel().getBlockEntity(helper.absolutePos(relative));
		helper.assertTrue(entity instanceof CrucibleBlockEntity, "crucible block entity at " + relative);
		return (CrucibleBlockEntity) entity;
	}

	static PedestalBlockEntity pedestal(GameTestHelper helper, BlockPos relative) {
		BlockEntity entity = helper.getLevel().getBlockEntity(helper.absolutePos(relative));
		helper.assertTrue(entity instanceof PedestalBlockEntity, "pedestal block entity at " + relative);
		return (PedestalBlockEntity) entity;
	}

	static CrucibleBlockEntity freshCrucible(GameTestHelper helper, CrucibleBlockEntity original) {
		return freshCrucible(helper, original, original.saveWithFullMetadata(TestUtil.regs(helper)));
	}

	static CrucibleBlockEntity freshCrucible(GameTestHelper helper, CrucibleBlockEntity original, CompoundTag tag) {
		CrucibleBlockEntity fresh = new CrucibleBlockEntity(original.getBlockPos(), original.getBlockState());
		fresh.setLevel(helper.getLevel());
		fresh.loadWithComponents(net.minecraft.world.level.storage.TagValueInput.create(
			net.minecraft.util.ProblemReporter.DISCARDING, TestUtil.regs(helper), tag));
		return fresh;
	}

	static PedestalBlockEntity freshPedestal(GameTestHelper helper, PedestalBlockEntity original) {
		return freshPedestal(helper, original, original.saveWithFullMetadata(TestUtil.regs(helper)));
	}

	static PedestalBlockEntity freshPedestal(GameTestHelper helper, PedestalBlockEntity original, CompoundTag tag) {
		PedestalBlockEntity fresh = new PedestalBlockEntity(original.getBlockPos(), original.getBlockState());
		fresh.setLevel(helper.getLevel());
		fresh.loadWithComponents(net.minecraft.world.level.storage.TagValueInput.create(
			net.minecraft.util.ProblemReporter.DISCARDING, TestUtil.regs(helper), tag));
		return fresh;
	}

	// Write the same item field used by worlds saved before single-item placement.
	static void loadLegacyStack(PedestalBlockEntity pedestal, net.minecraft.core.HolderLookup.Provider registries,
			ItemStack stack) {
		CompoundTag tag = pedestal.saveWithFullMetadata(registries);
		tag.store("item", ItemStack.OPTIONAL_CODEC, registries.createSerializationContext(net.minecraft.nbt.NbtOps.INSTANCE), stack);
		pedestal.loadWithComponents(net.minecraft.world.level.storage.TagValueInput.create(
			net.minecraft.util.ProblemReporter.DISCARDING, registries, tag));
	}

	static java.util.List<ItemStack> legacyDryWindStock() {
		return java.util.List.of(new ItemStack(dev.veldar.crystal.CrystalKind.ROCK_CRYSTAL.shard(), 14),
			new ItemStack(dev.veldar.crystal.CrystalKind.JACINTH.shard(), 14));
	}

	static InteractionResult click(GameTestHelper helper, ServerPlayer player, BlockPos relative) {
		return click(helper, player, relative, InteractionHand.MAIN_HAND);
	}

	static InteractionResult click(GameTestHelper helper, ServerPlayer player, BlockPos relative, InteractionHand hand) {
		BlockPos at = helper.absolutePos(relative);
		BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(at), Direction.UP, at, false);
		return player.gameMode.useItemOn(player, helper.getLevel(), player.getItemInHand(hand), hand, hit);
	}

	static int countNearby(GameTestHelper helper, BlockPos relative, ItemStack expected) {
		return TestUtil.itemsNear(helper, relative, 3).stream()
			.filter(item -> ItemStack.isSameItemSameComponents(expected, item.getItem()))
			.mapToInt(item -> item.getItem().getCount()).sum();
	}

	static void clearDrops(GameTestHelper helper, BlockPos relative) {
		TestUtil.itemsNear(helper, relative, 6).forEach(ItemEntity::discard);
	}
}
