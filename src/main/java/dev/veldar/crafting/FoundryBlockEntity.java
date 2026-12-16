package dev.veldar.crafting;

import org.jspecify.annotations.Nullable;

import net.fabricmc.fabric.api.menu.v1.ExtendedMenuProvider;

import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.Containers;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.level.storage.loot.providers.number.ints.ResolvableInt;

import dev.veldar.fx.Mote;
import dev.veldar.fx.VeldarSound;
import dev.veldar.protect.Protection;

public final class FoundryBlockEntity extends BaseContainerBlockEntity implements ExtendedMenuProvider<BlockPos> {
	static final int FUEL = 3;
	static final int OUTPUT = 4;
	static final int SIZE = 5;

	private final StationRecipe.Input input = new StationRecipe.Input(this);
	private final RecipeManager.CachedCheck<StationRecipe.Input, StationRecipe.Foundry> recipes =
		RecipeManager.createCheck(CraftingStations.FOUNDRY_RECIPE);
	private NonNullList<ItemStack> items = NonNullList.withSize(SIZE, ItemStack.EMPTY);
	private @Nullable ResourceKey<Recipe<?>> cooking;
	private int heat;
	private int heatCapacity;
	private int progress;
	private int duration;

	private final ContainerData data = new ContainerData() {
		@Override
		public int get(int index) {
			return switch (index) {
				case 0 -> fraction(heat, heatCapacity);
				case 1 -> fraction(progress, duration);
				default -> 0;
			};
		}

		@Override
		public void set(int index, int value) {
			// The server ticker owns the state.
		}

		@Override
		public int getCount() {
			return FoundryMenu.DATA_SIZE;
		}
	};

	private static int fraction(int value, int capacity) {
		return capacity <= 0 ? 0 : (int) ((long) value * FoundryMenu.DATA_SCALE / capacity);
	}

	public FoundryBlockEntity(BlockPos pos, BlockState state) {
		super(CraftingStations.FOUNDRY_ENTITY, pos, state);
	}

	void tick(ServerLevel level, BlockState state) {
		var recipe = recipes.getRecipeFor(input, level).orElse(null);
		var key = recipe == null ? null : recipe.id();
		int nextDuration = recipe == null ? 0 : recipe.value().cookTicks();
		boolean changed = heat > 0;
		if (heat > 0) heat--;
		if (key != cooking || nextDuration != duration) {
			cooking = key;
			duration = nextDuration;
			progress = 0;
			changed = true;
		}

		if (recipe != null) {
			ItemStack result = recipe.value().assemble(input);
			ItemStack output = getItem(OUTPUT);
			if (StationRecipe.canAdd(output, result, getMaxStackSize())) {
				if (heat == 0) ignite(level);
				if (heat > 0) {
					changed = true;
					if (++progress >= duration) {
						int[] counts = recipe.value().match(input);
						if (counts != null) {
							StationRecipe.consume(input, counts);
							items.set(OUTPUT, result.copyWithCount(output.getCount() + result.getCount()));
							StationEffects.play(level, worldPosition, 1.04, VeldarSound.STATION_FORGE,
								Mote.Shape.SPARK.of(0xffa464, .82F), 7);
						}
						progress = 0;
					}
				}
			}
		}

		boolean lit = heat > 0;
		if (state.getValue(FoundryBlock.LIT) != lit) {
			level.setBlock(worldPosition, state.setValue(FoundryBlock.LIT, lit), Block.UPDATE_CLIENTS);
		}
		if (changed) setChanged();
	}

	static boolean isFuel(ItemStack stack) {
		return stack.has(DataComponents.COOKING_FUEL) && !Protection.isArtifact(stack) && !Protection.needsKeeping(stack);
	}

	private void ignite(ServerLevel level) {
		ItemStack fuel = getItem(FUEL);
		if (!isFuel(fuel)) return;
		int burn = ResolvableInt.getFromItem(fuel, DataComponents.COOKING_FUEL, cookingFuel -> cookingFuel.burnTime(),
			getLootContext(level), 0);
		if (burn <= 0) return;

		heat = burn;
		heatCapacity = burn;
		var remainder = fuel.getItem().getCraftingRemainder();
		removeItem(FUEL, 1);
		if (remainder != null) {
			if (getItem(FUEL).isEmpty()) setItem(FUEL, remainder.create());
			else Containers.dropItemStack(level, worldPosition.getX(), worldPosition.getY(), worldPosition.getZ(), remainder.create());
		}
	}

	@Override
	protected Component getDefaultName() {
		return getBlockState().getBlock().getName();
	}

	@Override
	public BlockPos getScreenOpeningData(ServerPlayer player) {
		return worldPosition;
	}

	@Override
	protected FoundryMenu createMenu(int window, Inventory inventory) {
		return new FoundryMenu(window, inventory, this, data);
	}

	@Override
	public int getContainerSize() {
		return SIZE;
	}

	@Override
	protected NonNullList<ItemStack> getItems() {
		return items;
	}

	@Override
	protected void setItems(NonNullList<ItemStack> items) {
		this.items = items;
	}

	@Override
	public boolean canPlaceItem(int slot, ItemStack stack) {
		return slot == FUEL ? isFuel(stack) : slot < FUEL && StationRecipe.canUseIngredient(stack);
	}

	@Override
	protected void loadAdditional(ValueInput input) {
		super.loadAdditional(input);
		items = NonNullList.withSize(SIZE, ItemStack.EMPTY);
		ContainerHelper.loadAllItems(input, items);
		cooking = input.read("cooking", Recipe.KEY_CODEC).orElse(null);
		heat = Math.max(0, input.getIntOr("heat", 0));
		heatCapacity = Math.max(heat, input.getIntOr("heat_capacity", 0));
		duration = Math.clamp(input.getIntOr("duration", 0), 0, 32_767);
		progress = Math.clamp(input.getIntOr("progress", 0), 0, Math.max(0, duration - 1));
	}

	@Override
	protected void saveAdditional(ValueOutput output) {
		super.saveAdditional(output);
		ContainerHelper.saveAllItems(output, items);
		output.storeNullable("cooking", Recipe.KEY_CODEC, cooking);
		output.putInt("heat", heat);
		output.putInt("heat_capacity", heatCapacity);
		output.putInt("progress", progress);
		output.putInt("duration", duration);
	}
}
