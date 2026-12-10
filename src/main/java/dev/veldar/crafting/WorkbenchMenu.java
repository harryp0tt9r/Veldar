package dev.veldar.crafting;

import java.util.List;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.recipebook.ServerPlaceRecipe;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.util.Prediction;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.StackedItemContents;
import net.minecraft.world.inventory.AbstractCraftingMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.RecipeBookType;
import net.minecraft.world.inventory.ResultSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeType;

import dev.veldar.Veldar;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.mana.ManaService;

public final class WorkbenchMenu extends AbstractCraftingMenu {
	public static final int CRAFTING_RESULT = 0;
	public static final int CRAFTING_START = CRAFTING_RESULT + 1;
	public static final int MAGIC_START = CRAFTING_START + WorkbenchBlockEntity.GRID_SIZE;
	public static final int MAGIC_RESULT = MAGIC_START + StationRecipe.INPUTS;
	public static final int PLAYER_START = MAGIC_RESULT + 1;

	public static final int CRAFT_BUTTON = 0;
	public static final int NO_RECIPE = 0;
	public static final int READY = 1;
	public static final int NO_ETHER = 2;
	public static final int OUTPUT_BLOCKED = 3;

	private static final TagKey<Item> CRYSTAL_SHARDS = TagKey.create(Registries.ITEM, Veldar.id("crystal_shards"));

	private final Container items;
	private final WorkbenchGrid grid;
	private final StationRecipe.Input input;
	private final DataSlot status = addDataSlot(DataSlot.standalone());
	private final DataSlot price = addDataSlot(DataSlot.standalone());
	private final ContainerLevelAccess access;
	private final @Nullable WorkbenchBlockEntity workbench;
	private final Player owner;
	private @Nullable RecipeManager previewSource;
	private int previewRevision;

	WorkbenchMenu(int window, Inventory inventory, BlockPos pos) {
		this(window, inventory, new SimpleContainer(WorkbenchBlockEntity.SIZE),
			ContainerLevelAccess.create(inventory.player.level(), pos), null);
	}

	WorkbenchMenu(int window, Inventory inventory, WorkbenchBlockEntity workbench) {
		this(window, inventory, workbench, ContainerLevelAccess.NULL, workbench);
	}

	private WorkbenchMenu(int window, Inventory inventory, Container items, ContainerLevelAccess access,
			@Nullable WorkbenchBlockEntity workbench) {
		super(CraftingStations.WORKBENCH_MENU, window, WorkbenchGrid.WIDTH, WorkbenchGrid.HEIGHT);
		this.items = items;
		this.access = access;
		this.workbench = workbench;
		owner = inventory.player;
		grid = new WorkbenchGrid(items);
		input = new StationRecipe.Input(items, WorkbenchBlockEntity.GRID_SIZE);

		addSlot(new ResultSlot(owner, grid, resultSlots, 0, 96, 46));
		for (int index = 0; index < grid.getContainerSize(); index++) {
			int x = 28 + index % grid.getWidth() * 18;
			int y = 28 + index / grid.getWidth() * 18;
			addSlot(new Slot(grid, index, x, y) {
				@Override
				public boolean mayPlace(ItemStack stack) {
					return StationRecipe.isOrdinary(stack);
				}
			});
		}
		addMagicInput(0, 141, 37);
		addMagicInput(1, 159, 22);
		addMagicInput(2, 177, 37);
		addSlot(new Slot(items, WorkbenchBlockEntity.MAGIC_OUTPUT, 186, 69) {
			@Override
			public boolean mayPlace(ItemStack stack) {
				return false;
			}
		});
		addStandardInventorySlots(inventory, 33, 106);

		if (owner instanceof ServerPlayer player) {
			refreshCraftingPreview(player);
			refreshMagicStatus(player);
		}
	}

	private void addMagicInput(int index, int x, int y) {
		addSlot(new Slot(items, WorkbenchBlockEntity.GRID_SIZE + index, x, y) {
			@Override
			public boolean mayPlace(ItemStack stack) {
				return StationRecipe.canUseIngredient(stack);
			}
		});
	}

	@Override
	protected Player owner() {
		return owner;
	}

	@Override
	public Slot getResultSlot() {
		return getSlot(CRAFTING_RESULT);
	}

	@Override
	public List<Slot> getInputGridSlots() {
		return slots.subList(CRAFTING_START, MAGIC_START);
	}

	@Override
	public RecipeBookType getRecipeBookType() {
		return RecipeBookType.CRAFTING;
	}

	@Override
	public void fillCraftSlotsStackedContents(StackedItemContents contents) {
		grid.fillStackedContents(contents);
	}

	@Override
	public boolean stillValid(Player player) {
		return player == owner && (workbench == null ? stillValid(access, player, VeldarBlocks.MAGICAL_WORKBENCH)
			: workbench.stillValid(player));
	}

	@Override
	public PostPlaceAction handlePlacement(boolean useMaxItems, boolean allowDrop, RecipeHolder<?> recipe, ServerLevel level, Inventory inventory) {
		if (inventory.player != owner || !stillValid(owner) || owner.isSpectator()
				|| !(recipe.value() instanceof CraftingRecipe crafting) || crafting.placementInfo().isImpossibleToPlace()) {
			return PostPlaceAction.NOTHING;
		}
		// Native placement writes slots directly, bypassing mayPlace. A protected candidate must stay in the player's inventory.
		for (ItemStack stack : inventory.getNonEquipmentItems()) {
			if (!StationRecipe.isOrdinary(stack) && crafting.placementInfo().ingredients().stream().anyMatch(ingredient -> ingredient.test(stack))) {
				return PostPlaceAction.NOTHING;
			}
		}
		if (grid.getItems().stream().anyMatch(stack -> !StationRecipe.isOrdinary(stack))) return PostPlaceAction.NOTHING;

		var typedRecipe = new RecipeHolder<>(recipe.id(), crafting);
		var placement = new ServerPlaceRecipe.CraftingMenuAccess<CraftingRecipe>() {
			@Override
			public void fillCraftSlotsStackedContents(StackedItemContents contents) {
				grid.fillStackedContents(contents);
			}

			@Override
			public void clearCraftingContent() {
				grid.clearContent();
				resultSlots.clearContent();
			}

			@Override
			public boolean recipeMatches(RecipeHolder<CraftingRecipe> candidate) {
				return candidate.value().matches(grid.asCraftInput(), level);
			}
		};
		List<Slot> inputs = getInputGridSlots();
		try {
			return ServerPlaceRecipe.placeRecipe(placement, grid.getWidth(), grid.getHeight(), inputs, inputs,
				inventory, typedRecipe, useMaxItems, allowDrop);
		} finally {
			grid.setChanged();
			updateCraftingPreview();
		}
	}

	@Override
	public boolean canTakeItemForPickAll(ItemStack stack, Slot slot) {
		return slot != getResultSlot() && super.canTakeItemForPickAll(stack, slot);
	}

	@Override
	public void clicked(int index, int button, ContainerInput click, Player player) {
		if (!stillValid(player) || (index == CRAFTING_RESULT && !canTakeCraftingPreview(player))) return;
		super.clicked(index, button, click, player);
		updateCraftingPreview();
	}

	private boolean canTakeCraftingPreview(Player player) {
		if (!(player instanceof ServerPlayer serverPlayer)) return true;

		ItemStack displayed = resultSlots.getItem(0);
		var displayedRecipe = resultSlots.getRecipeUsed();
		refreshCraftingPreview(serverPlayer);
		// Another viewer may have changed the grid before this player's next menu sync.
		return !displayed.isEmpty() && ItemStack.matches(displayed, resultSlots.getItem(0))
			&& Objects.equals(displayedRecipe, resultSlots.getRecipeUsed());
	}

	@Override
	public ItemStack quickMoveStack(Player player, int index) {
		if (index < 0 || index >= slots.size() || !stillValid(player)) return ItemStack.EMPTY;
		boolean ordinaryResult = index == CRAFTING_RESULT;
		if (ordinaryResult && !canTakeCraftingPreview(player)) return ItemStack.EMPTY;

		Slot slot = getSlot(index);
		if (!slot.hasItem() || !slot.mayPickup(player)) return ItemStack.EMPTY;
		ItemStack stack = slot.getItem();
		ItemStack original = stack.copy();

		if (ordinaryResult) stack.getItem().onCraftedBy(stack, player);
		boolean moved = index < PLAYER_START ? moveItemStackTo(stack, PLAYER_START, slots.size(), true) : moveFromPlayer(stack, index);
		if (!moved) return ItemStack.EMPTY;
		if (ordinaryResult) slot.onQuickCraft(stack, original);
		if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
		else slot.setChanged();
		slot.onTake(player, stack);
		if (ordinaryResult && !stack.isEmpty()) player.drop(stack, false, Prediction.PREDICTED);
		updateCraftingPreview();
		return original;
	}

	private boolean moveFromPlayer(ItemStack stack, int index) {
		if (stack.is(CRYSTAL_SHARDS)) {
			if (moveItemStackTo(stack, MAGIC_START, MAGIC_START + 1, false)) return true;
		} else if (moveItemStackTo(stack, CRAFTING_START, MAGIC_START, false)) {
			return true;
		}
		int hotbar = slots.size() - Inventory.getSelectionSize();
		return index < hotbar ? moveItemStackTo(stack, hotbar, slots.size(), false)
			: moveItemStackTo(stack, PLAYER_START, hotbar, false);
	}

	@Override
	public boolean clickMenuButton(Player player, int button) {
		if (button != CRAFT_BUTTON || !(player instanceof ServerPlayer serverPlayer) || !stillValid(player) || player.isSpectator()) {
			return false;
		}
		var recipe = findMagicRecipe(serverPlayer);
		if (recipe == null) return false;

		int[] counts = recipe.match(input);
		ItemStack result = recipe.assemble(input);
		int outputSlot = WorkbenchBlockEntity.MAGIC_OUTPUT;
		ItemStack output = items.getItem(outputSlot);
		if (counts == null || !StationRecipe.canAdd(output, result, items.getMaxStackSize())) return false;
		if (!ManaService.spend(serverPlayer, recipe.etherCenti(), null)) return false;

		StationRecipe.consume(input, counts);
		items.setItem(outputSlot, result.copyWithCount(output.getCount() + result.getCount()));
		items.setChanged();
		return true;
	}

	private StationRecipe.@Nullable Workbench findMagicRecipe(ServerPlayer player) {
		return player.level().recipeAccess().getRecipeFor(CraftingStations.WORKBENCH_RECIPE, input, player.level())
			.map(RecipeHolder::value).orElse(null);
	}

	private void updateCraftingPreview() {
		if (owner instanceof ServerPlayer player) refreshCraftingPreview(player);
	}

	private void refreshCraftingPreview(ServerPlayer player) {
		ServerLevel level = player.level();
		previewSource = level.recipeAccess();
		if (workbench != null) previewRevision = workbench.inventoryRevision();

		resultSlots.setRecipeUsed(null);
		resultSlots.setItem(0, ItemStack.EMPTY);
		if (grid.isEmpty() || grid.getItems().stream().anyMatch(stack -> !StationRecipe.isOrdinary(stack))) return;

		var craftingInput = grid.asCraftInput();
		var recipe = previewSource.getRecipeFor(RecipeType.CRAFTING, craftingInput, level).orElse(null);
		if (recipe == null) return;
		ItemStack result = recipe.value().assemble(craftingInput);
		if (!result.isEmpty() && StationRecipe.isOrdinary(result) && result.isItemEnabled(level.enabledFeatures())
				&& resultSlots.setRecipeUsed(player, recipe)) {
			resultSlots.setItem(0, result);
		}
	}

	private void refreshMagicStatus(ServerPlayer player) {
		var recipe = findMagicRecipe(player);
		if (recipe == null) {
			status.set(NO_RECIPE);
			price.set(0);
		} else {
			int cost = recipe.etherCenti();
			boolean room = StationRecipe.canAdd(items.getItem(WorkbenchBlockEntity.MAGIC_OUTPUT), recipe.assemble(input), items.getMaxStackSize());
			status.set(!room ? OUTPUT_BLOCKED : ManaService.centi(player) < cost ? NO_ETHER : READY);
			price.set(cost);
		}
	}

	@Override
	public void broadcastChanges() {
		if (owner instanceof ServerPlayer player && workbench != null && stillValid(player)) {
			if (previewRevision != workbench.inventoryRevision() || previewSource != player.level().recipeAccess()) {
				refreshCraftingPreview(player);
			}
			refreshMagicStatus(player);
		}
		super.broadcastChanges();
	}

	public int status() {
		return status.get();
	}

	public int priceCenti() {
		return price.get();
	}
}
