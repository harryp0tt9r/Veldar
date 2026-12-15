package dev.veldar.crucible;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import dev.veldar.rite.crucible.CrucibleRiteService;

public final class PedestalBlockEntity extends BlockEntity {
	private ItemStack item = ItemStack.EMPTY;
	private boolean contentsDropped;
	private @Nullable SmallCrucibleAnimation smallAnimation;
	private transient boolean riteHidden;

	public PedestalBlockEntity(BlockPos pos, BlockState state) {
		super(CrucibleBlockEntities.PEDESTAL, pos, state);
	}

	public ItemStack getItem() {
		return item;
	}

	public @Nullable SmallCrucibleAnimation getSmallAnimation() {
		return smallAnimation;
	}

	public void setSmallAnimation(@Nullable SmallCrucibleAnimation next) {
		smallAnimation = next;
		if (level instanceof ServerLevel serverLevel) serverLevel.getChunkSource().blockChanged(worldPosition);
	}

	public ItemStack getItemForRender() {
		return riteHidden ? ItemStack.EMPTY : item.copy();
	}

	public boolean placeItem(ItemStack held) {
		if (CrucibleRiteService.isClaimed(this) || held.isEmpty()) return false;
		if (item.isEmpty()) {
			setItem(held);
			held.setCount(0);
			return true;
		}
		if (!ItemStack.isSameItemSameComponents(item, held)) return false;
		int moved = Math.min(held.getCount(), item.getMaxStackSize() - item.getCount());
		if (moved == 0) return false;
		ItemStack next = item.copy();
		next.grow(moved);
		setItem(next);
		held.shrink(moved);
		return true;
	}

	public boolean placeSingleItem(ItemStack held) {
		if (CrucibleRiteService.isClaimed(this) || !item.isEmpty() || held.isEmpty()) return false;
		setItem(held.split(1));
		return true;
	}

	public ItemStack takeItem() {
		if (CrucibleRiteService.isClaimed(this)) return ItemStack.EMPTY;
		ItemStack taken = item.copy();
		if (!taken.isEmpty()) setItem(ItemStack.EMPTY);
		return taken;
	}

	public void consumeForRite(UUID nonce, int count) {
		stageRiteConsumption(nonce, count);
		setChangedAndSync();
	}

	public void stageRiteConsumption(UUID nonce, int count) {
		if (!CrucibleRiteService.claimMatches(this, nonce)) throw new IllegalStateException("pedestal claim lost");
		if (item.getCount() < count) throw new IllegalStateException("preflighted offering disappeared");
		ItemStack next = item.copy();
		next.shrink(count);
		item = next.isEmpty() ? ItemStack.EMPTY : next;
		riteHidden = false;
	}

	public void setRiteHidden(UUID nonce, boolean hidden) {
		if (!CrucibleRiteService.claimMatches(this, nonce)) return;
		if (riteHidden == hidden) return;
		riteHidden = hidden;
		if (level instanceof ServerLevel serverLevel) {
			serverLevel.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_ALL);
		}
	}

	private void setItem(ItemStack next) {
		item = next.isEmpty() ? ItemStack.EMPTY : next.copy();
		setChangedAndSync();
	}

	private void setChangedAndSync() {
		setChanged();
		if (level instanceof ServerLevel serverLevel) {
			serverLevel.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_ALL);
		}
	}

	public ItemStack drainItem() {
		if (contentsDropped) return ItemStack.EMPTY;
		contentsDropped = true;
		ItemStack taken = item.copy();
		item = ItemStack.EMPTY;
		riteHidden = false;
		setChanged();
		return taken;
	}

	@Override
	public void preRemoveSideEffects(BlockPos pos, BlockState state) {
		if (level instanceof ServerLevel serverLevel) {
			CrucibleRiteService.onRemoved(serverLevel, pos);
			CrucibleService.dropContents(serverLevel, this);
		}
	}

	@Override
	public void setRemoved() {
		if (level instanceof ServerLevel serverLevel) CrucibleRiteService.onRemoved(serverLevel, worldPosition);
		super.setRemoved();
	}

	@Override
	protected void saveAdditional(ValueOutput output) {
		super.saveAdditional(output);
		output.store("item", ItemStack.OPTIONAL_CODEC, item.copy());
	}

	@Override
	protected void loadAdditional(ValueInput input) {
		super.loadAdditional(input);
		try {
			item = CrucibleCodecs.readOrDefault(input, "item", ItemStack.OPTIONAL_CODEC, ItemStack.EMPTY).copy();
			riteHidden = false;
			if (level != null && level.isClientSide()) {
				smallAnimation = input.read(SmallCrucibleAnimation.KEY, SmallCrucibleAnimation.CODEC).orElse(null);
			}
		} catch (RuntimeException error) {
			dev.veldar.Veldar.LOGGER.error("Invalid pedestal data at {} in {}", worldPosition, level != null ? level.dimension() : "unbound", error);
			throw error;
		}
	}

	@Override
	public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
		CompoundTag tag = new CompoundTag();
		tag.store("item", ItemStack.OPTIONAL_CODEC, registries.createSerializationContext(net.minecraft.nbt.NbtOps.INSTANCE),
			getItemForRender());
		if (smallAnimation != null) tag.store(SmallCrucibleAnimation.KEY, SmallCrucibleAnimation.CODEC, smallAnimation);
		return tag;
	}

	@Override
	public ClientboundBlockEntityDataPacket getUpdatePacket() {
		return ClientboundBlockEntityDataPacket.create(this);
	}
}
