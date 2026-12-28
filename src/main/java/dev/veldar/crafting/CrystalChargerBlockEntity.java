package dev.veldar.crafting;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.util.Unit;
import net.minecraft.world.Containers;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import dev.veldar.Veldar;
import dev.veldar.artifact.OpalData;
import dev.veldar.fx.Mote;
import dev.veldar.fx.VeldarSound;
import dev.veldar.item.VeldarComponents;
import dev.veldar.item.VeldarItems;
import dev.veldar.mana.ManaService;

public final class CrystalChargerBlockEntity extends BlockEntity {
	private static final TagKey<Item> CHARGEABLE = TagKey.create(Registries.ITEM, Veldar.id("chargeable_crystals"));
	private ItemStack item = ItemStack.EMPTY;
	private int remainingTicks;
	private int crystalColor;
	private boolean casingChecked;

	CrystalChargerBlockEntity(BlockPos pos, BlockState state) {
		super(CraftingStations.CHARGER_ENTITY, pos, state);
	}

	boolean insert(ServerPlayer player, ItemStack held) {
		if (!item.isEmpty() || !canCharge(held)) return false;
		var settings = CrystalChargerSettings.current();
		boolean opal = held.is(VeldarItems.OPAL);
		if (!opal && !ManaService.spend(player, settings.etherCenti(), null)) return false;
		item = held.consumeAndReturn(1, player);
		remainingTicks = opal ? settings.opalChargeTicks() : settings.chargeTicks();
		update();
		accent(VeldarSound.STATION_INSERT, crystalColor, 4);
		return true;
	}

	static boolean accepts(ItemStack stack) {
		return stack.is(VeldarItems.OPAL) || stack.is(CHARGEABLE);
	}

	private static boolean canCharge(ItemStack stack) {
		return accepts(stack) && !charged(stack) && StationRecipe.canUseIngredient(stack);
	}

	private static boolean charged(ItemStack stack) {
		return stack.is(VeldarItems.OPAL) ? OpalData.fromItem(stack).charge() == OpalData.FULL : stack.has(VeldarComponents.CRYSTAL_CHARGED);
	}

	ItemStack take() {
		ItemStack taken = item;
		if (taken.isEmpty()) return taken;
		int color = crystalColor;
		item = ItemStack.EMPTY;
		remainingTicks = 0;
		update();
		accent(VeldarSound.STATION_TAKE, color, 3);
		return taken;
	}

	void tick() {
		if (!casingChecked && level instanceof ServerLevel serverLevel) {
			casingChecked = true;
			CrystalChargerBlock.completeLegacyCharger(serverLevel, worldPosition, getBlockState());
		}
		if (remainingTicks == 0) return;
		remainingTicks--;
		if (remainingTicks == 0) {
			if (item.is(VeldarItems.OPAL)) {
				item.set(VeldarComponents.OPAL, item.getOrDefault(VeldarComponents.OPAL, OpalData.CLEAN).charged());
			} else {
				item.set(VeldarComponents.CRYSTAL_CHARGED, Unit.INSTANCE);
			}
			update();
			accent(VeldarSound.STATION_CHARGED, crystalColor, 10);
		} else {
			setChanged();
		}
	}

	private void accent(VeldarSound cue, int color, int count) {
		if (!(level instanceof ServerLevel server)) return;
		var cap = server.getBlockState(worldPosition.above());
		boolean full = cap.is(getBlockState().getBlock()) && cap.getValue(CrystalChargerBlock.HALF) == DoubleBlockHalf.UPPER;
		StationEffects.play(server, worldPosition, full ? 1 : .735, cue, Mote.Shape.STAR.of(color, .82F), count);
	}

	private void update() {
		crystalColor = StationCrystalColors.of(item);
		setChanged();
		if (level instanceof ServerLevel serverLevel) {
			BlockState next = getBlockState().setValue(CrystalChargerBlock.LIT, remainingTicks > 0);
			if (!serverLevel.setBlockAndUpdate(worldPosition, next)) {
				serverLevel.getChunkSource().blockChanged(worldPosition);
			}
			BlockPos above = worldPosition.above();
			BlockState cap = serverLevel.getBlockState(above);
			if (cap.is(next.getBlock()) && cap.getValue(CrystalChargerBlock.HALF) == DoubleBlockHalf.UPPER
					&& cap.getValue(CrystalChargerBlock.LIT) != next.getValue(CrystalChargerBlock.LIT)) {
				serverLevel.setBlockAndUpdate(above, next.setValue(CrystalChargerBlock.HALF, DoubleBlockHalf.UPPER));
			}
		}
	}

	@Override
	public void preRemoveSideEffects(BlockPos pos, BlockState state) {
		if (!(level instanceof ServerLevel serverLevel) || item.isEmpty()) return;
		Containers.dropItemStack(serverLevel, pos.getX(), pos.getY(), pos.getZ(), item);
		item = ItemStack.EMPTY;
		remainingTicks = 0;
	}

	public int crystalColor() {
		return crystalColor;
	}

	@Override
	public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
		CompoundTag tag = new CompoundTag();
		tag.putInt("crystal_color", crystalColor);
		return tag;
	}

	@Override
	public ClientboundBlockEntityDataPacket getUpdatePacket() {
		return ClientboundBlockEntityDataPacket.create(this);
	}

	@Override
	protected void saveAdditional(ValueOutput output) {
		super.saveAdditional(output);
		output.store("item", ItemStack.OPTIONAL_CODEC, item);
		output.putInt("remaining_ticks", remainingTicks);
	}

	@Override
	protected void loadAdditional(ValueInput input) {
		super.loadAdditional(input);
		item = input.read("item", ItemStack.OPTIONAL_CODEC).orElse(ItemStack.EMPTY);
		crystalColor = input.getIntOr("crystal_color", StationCrystalColors.of(item));
		// Once inserted, the slot owns the operation. Changing the tag or config does not invalidate saved progress.
		remainingTicks = item.isEmpty() || charged(item) ? 0
			: Math.clamp(input.getIntOr("remaining_ticks", 0), 0, CrystalChargerSettings.MAX_TICKS);
	}
}
