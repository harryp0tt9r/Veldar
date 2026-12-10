package dev.veldar.crafting;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.util.Unit;
import net.minecraft.world.Containers;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import dev.veldar.Veldar;
import dev.veldar.item.VeldarComponents;
import dev.veldar.mana.ManaService;

final class CrystalChargerBlockEntity extends BlockEntity {
	static final TagKey<Item> CHARGEABLE = TagKey.create(Registries.ITEM, Veldar.id("chargeable_crystals"));
	private ItemStack item = ItemStack.EMPTY;
	private int remainingTicks;

	CrystalChargerBlockEntity(BlockPos pos, BlockState state) {
		super(CraftingStations.CHARGER_ENTITY, pos, state);
	}

	boolean insert(ServerPlayer player, ItemStack held) {
		if (!item.isEmpty() || !canCharge(held)) return false;
		var settings = CrystalChargerSettings.current();
		if (!ManaService.spend(player, settings.etherCenti(), null)) return false;
		item = held.consumeAndReturn(1, player);
		remainingTicks = settings.chargeTicks();
		update();
		return true;
	}

	private static boolean canCharge(ItemStack stack) {
		return stack.is(CHARGEABLE) && !stack.has(VeldarComponents.CRYSTAL_CHARGED)
			&& StationRecipe.canUseIngredient(stack);
	}

	ItemStack take() {
		ItemStack taken = item;
		if (taken.isEmpty()) return taken;
		item = ItemStack.EMPTY;
		remainingTicks = 0;
		update();
		return taken;
	}

	void tick() {
		if (remainingTicks == 0) return;
		remainingTicks--;
		if (remainingTicks == 0) {
			item.set(VeldarComponents.CRYSTAL_CHARGED, Unit.INSTANCE);
			update();
		} else {
			setChanged();
		}
	}

	private void update() {
		setChanged();
		if (level instanceof ServerLevel serverLevel) {
			serverLevel.setBlockAndUpdate(worldPosition, getBlockState().setValue(CrystalChargerBlock.LIT, remainingTicks > 0));
		}
	}

	@Override
	public void preRemoveSideEffects(BlockPos pos, BlockState state) {
		if (!(level instanceof ServerLevel serverLevel) || item.isEmpty()) return;
		Containers.dropItemStack(serverLevel, pos.getX(), pos.getY(), pos.getZ(), item);
		item = ItemStack.EMPTY;
		remainingTicks = 0;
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
		// Once inserted, the slot owns the operation. Changing the tag or config does not invalidate saved progress.
		remainingTicks = item.isEmpty() || item.has(VeldarComponents.CRYSTAL_CHARGED) ? 0
			: Math.clamp(input.getIntOr("remaining_ticks", 0), 0, CrystalChargerSettings.MAX_TICKS);
	}
}
