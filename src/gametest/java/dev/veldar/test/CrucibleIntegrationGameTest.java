package dev.veldar.test;

import java.util.List;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.crucible.CrucibleBlockEntity;
import dev.veldar.crucible.PedestalBlockEntity;
import dev.veldar.item.VeldarBlocks;

public final class CrucibleIntegrationGameTest {
	@GameTest(maxTicks = 600)
	public void chunkUnloadReloadsAllPersistentContents(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		BlockPos centre = ObeliskTestUtil.far(23);
		BlockPos pedestalPos = centre.north(2);
		ChunkPos chunk = ChunkPos.containing(centre);
		helper.assertFalse(level.hasChunkAt(centre), "the isolated chunk starts unloaded");
		level.getChunk(chunk.x(), chunk.z());
		level.setChunkForced(chunk.x(), chunk.z(), true);
		level.setBlock(centre, VeldarBlocks.CRUCIBLE.defaultBlockState(), 3);
		level.setBlock(pedestalPos, VeldarBlocks.PEDESTAL.defaultBlockState(), 3);
		CrucibleBlockEntity original = (CrucibleBlockEntity) level.getBlockEntity(centre);
		PedestalBlockEntity originalPedestal = (PedestalBlockEntity) level.getBlockEntity(pedestalPos);
		NameAndId owner = TestUtil.player();
		UUID other = UUID.randomUUID();
		ItemStack stock = new ItemStack(Items.DIAMOND, 3);
		stock.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, Component.literal("persistent stock"));
		original.setStock(owner.id(), List.of(stock));
		original.setStock(other, List.of(new ItemStack(Items.EMERALD, 2)));
		originalPedestal.placeItem(new ItemStack(Items.IRON_INGOT));
		TestUtil.withMasters(helper, () -> {
			ItemStack genuine = TestUtil.master(helper, "dry_wind", owner);
			helper.assertTrue(original.placeItem(level, owner.id(), genuine), "the genuine centre item is stored");
		}, "dry_wind");
		CompoundTag savedCrucible = original.saveWithFullMetadata(TestUtil.regs(helper));
		CompoundTag savedPedestal = originalPedestal.saveWithFullMetadata(TestUtil.regs(helper));
		level.getChunkSource().save(true);
		level.setChunkForced(chunk.x(), chunk.z(), false);
		boolean[] done = {false};
		helper.onEachTick(() -> {
			if (done[0] || level.getChunkSource().getChunkNow(chunk.x(), chunk.z()) != null) return;
			try {
				level.getChunk(chunk.x(), chunk.z());
				level.setChunkForced(chunk.x(), chunk.z(), true);
				BlockEntity loadedEntity = level.getBlockEntity(centre);
				BlockEntity loadedPedestalEntity = level.getBlockEntity(pedestalPos);
				helper.assertTrue(loadedEntity instanceof CrucibleBlockEntity loaded && loaded != original,
					"the chunk read creates a new crucible object");
				helper.assertTrue(loadedPedestalEntity instanceof PedestalBlockEntity loadedPedestal && loadedPedestal != originalPedestal,
					"the chunk read creates a new pedestal object");
				CrucibleBlockEntity loaded = (CrucibleBlockEntity) loadedEntity;
				PedestalBlockEntity loadedPedestal = (PedestalBlockEntity) loadedPedestalEntity;
				helper.assertValueEqual(loaded.saveWithFullMetadata(TestUtil.regs(helper)), savedCrucible,
					Component.literal("centre item and both UUID stocks survive a real chunk reload"));
				helper.assertValueEqual(loadedPedestal.saveWithFullMetadata(TestUtil.regs(helper)), savedPedestal,
					Component.literal("pedestal item survives a real chunk reload"));
				helper.assertTrue(ItemStack.matches(stock, loaded.getStock(owner.id()).getFirst()), "owner stock components survive");
				helper.assertTrue(ItemStack.matches(new ItemStack(Items.EMERALD, 2), loaded.getStock(other).getFirst()),
					"the other UUID stock remains separate");
				level.setChunkForced(chunk.x(), chunk.z(), false);
				done[0] = true;
				helper.succeed();
			} catch (RuntimeException | Error error) {
				level.setChunkForced(chunk.x(), chunk.z(), false);
				done[0] = true;
				throw error;
			}
		});
		helper.runAtTickTime(595, () -> {
			if (!done[0]) {
				level.setChunkForced(chunk.x(), chunk.z(), false);
				helper.fail("the isolated chunk did not unload and reload");
			}
		});
	}
}
