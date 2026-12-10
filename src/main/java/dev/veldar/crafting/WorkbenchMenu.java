package dev.veldar.crafting;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.recipebook.ServerPlaceRecipe;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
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
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeType;

import dev.veldar.item.VeldarBlocks;
import dev.veldar.mana.ManaService;

public final class WorkbenchMenu extends AbstractCraftingMenu {
	public static final int RESULT = 0;
	public static final int CRAFTING_RESULT = RESULT;
	public static final int CRAFTING_START = RESULT + 1;
	public static final int CRYSTAL_START = CRAFTING_START + WorkbenchBlockEntity.GRID_SIZE;
	public static final int PLAYER_START = CRYSTAL_START + WorkbenchSockets.COUNT;

	public static final int SELECT_RECIPE_BUTTON = 0;
	public static final int NO_RECIPE = 0;
	public static final int READY = 1;
	public static final int NO_ETHER = 2;
	public static final int MISSING_CRYSTALS = 3;

	private static final int STATE_ID_MASK = 0x7fff;
	private static final int MAX_STATE_AGE = STATE_ID_MASK / 2;

	private enum Kind { EMPTY, ORDINARY, MAGIC, LEGACY }

	private record Offer(Kind kind, @Nullable RecipeHolder<?> recipe, ItemStack result, int status, int price, int legacySlot) {
		static final Offer EMPTY = new Offer(Kind.EMPTY, null, ItemStack.EMPTY, NO_RECIPE, 0, -1);

		boolean sameOffer(Offer other) {
			return kind == other.kind && Objects.equals(recipe, other.recipe) && ItemStack.matches(result, other.result)
				&& status == other.status && price == other.price && legacySlot == other.legacySlot;
		}
	}

	private record Collision(ResourceKey<Recipe<?>> ordinary, ResourceKey<Recipe<?>> magic) {
	}

	private final Container items;
	private final WorkbenchGrid grid;
	private final WorkbenchRecipe.Input magicInput;
	private final DataSlot status = addDataSlot(DataSlot.standalone());
	private final DataSlot price = addDataSlot(DataSlot.standalone());
	private final DataSlot currentEther = addDataSlot(DataSlot.standalone());
	private final DataSlot maximumEther = addDataSlot(DataSlot.standalone());
	private final DataSlot mode = addDataSlot(DataSlot.standalone());
	private final DataSlot collisionAvailable = addDataSlot(DataSlot.standalone());
	private final ContainerLevelAccess access;
	private final @Nullable WorkbenchBlockEntity workbench;
	private final Player owner;
	private Offer offer = Offer.EMPTY;
	private Offer publishedOffer = Offer.EMPTY;
	private int offerStateId;
	private @Nullable Collision collision;
	private @Nullable Collision selectedMagic;
	private @Nullable RecipeManager matchSource;
	private int matchRevision;
	private @Nullable RecipeHolder<CraftingRecipe> ordinaryMatch;
	private @Nullable RecipeHolder<WorkbenchRecipe> magicMatch;
	private boolean crystalsReady;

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
		magicInput = new WorkbenchRecipe.Input(items, true);

		addSlot(new ResultSlot(owner, grid, resultSlots, 0, 102, 47));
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
		addCrystalSlot(0, 132, 51);
		addCrystalSlot(1, 146, 30);
		addCrystalSlot(2, 168, 23);
		addCrystalSlot(3, 190, 30);
		addCrystalSlot(4, 204, 51);
		addStandardInventorySlots(inventory, 33, 106);

		if (owner instanceof ServerPlayer player) {
			refreshOffer(player, true);
			publishedOffer = offer;
		}
	}

	private void addCrystalSlot(int index, int x, int y) {
		int slot = WorkbenchBlockEntity.SOCKETS + index;
		addSlot(new Slot(items, slot, x, y) {
			@Override
			public boolean mayPlace(ItemStack stack) {
				return WorkbenchSockets.mayPlace(items, slot, stack);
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
		return slots.subList(CRAFTING_START, CRYSTAL_START);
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
		selectedMagic = null; // Choosing an ordinary recipe from the book is an explicit choice, even if the grid stays the same.
		try {
			return ServerPlaceRecipe.placeRecipe(placement, grid.getWidth(), grid.getHeight(), inputs, inputs,
				inventory, typedRecipe, useMaxItems, allowDrop);
		} finally {
			grid.setChanged();
			updateOffer();
		}
	}

	@Override
	public boolean canTakeItemForPickAll(ItemStack stack, Slot slot) {
		return slot.index != RESULT && super.canTakeItemForPickAll(stack, slot);
	}

	@Override
	public boolean canDragTo(Slot slot) {
		return slot.index != RESULT && (slot.index < CRYSTAL_START || slot.index >= PLAYER_START) && super.canDragTo(slot);
	}

	@Override
	public void clicked(int index, int button, ContainerInput click, Player player) {
		if (!stillValid(player) || player.isSpectator()) return;
		if (index == RESULT) {
			if (player instanceof ServerPlayer actor) {
				if (!verifyOffer(actor)) return;
				if (offer.kind() != Kind.ORDINARY) {
					if (click == ContainerInput.PICKUP && (button == 0 || button == 1)) takeSpecial(actor, false);
					else if (click == ContainerInput.QUICK_MOVE) takeSpecial(actor, true);
					return;
				}
				if (click == ContainerInput.QUICK_MOVE) {
					shiftCraftOrdinary(actor);
					return;
				}
			} else if (magicSelected() || legacyOutput()) {
				// The click still goes to the server. The vanilla ResultSlot cannot predict an Ether transaction.
				return;
			}
		}
		super.clicked(index, button, click, player);
		updateOffer();
	}

	private void shiftCraftOrdinary(ServerPlayer player) {
		Offer initial = offer;
		do {
			if (quickMoveStack(player, RESULT).isEmpty()) break;
		} while (offer.sameOffer(initial));
	}

	private boolean verifyOffer(ServerPlayer player) {
		Offer displayed = offer;
		refreshOffer(player, true);
		return offer.status() == READY && offer.sameOffer(displayed);
	}

	@Override
	public ItemStack quickMoveStack(Player player, int index) {
		if (index < 0 || index >= slots.size() || !stillValid(player) || player.isSpectator()) return ItemStack.EMPTY;
		boolean ordinaryResult = index == RESULT;
		if (ordinaryResult && player instanceof ServerPlayer actor) {
			if (!verifyOffer(actor)) return ItemStack.EMPTY;
			if (offer.kind() != Kind.ORDINARY) return takeSpecial(actor, true);
		}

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
		updateOffer();
		return original;
	}

	private boolean moveFromPlayer(ItemStack stack, int index) {
		if (stack.is(WorkbenchSockets.CRYSTALS)) {
			if (moveItemStackTo(stack, CRYSTAL_START, PLAYER_START, false)) return true;
		} else if (moveItemStackTo(stack, CRAFTING_START, CRYSTAL_START, false)) {
			return true;
		}
		int hotbar = slots.size() - Inventory.getSelectionSize();
		return index < hotbar ? moveItemStackTo(stack, hotbar, slots.size(), false)
			: moveItemStackTo(stack, PLAYER_START, hotbar, false);
	}

	private ItemStack takeSpecial(ServerPlayer player, boolean toInventory) {
		ItemStack result = offer.result().copy();
		List<Delivery> delivery = toInventory ? inventoryDelivery(result) : List.of();
		ItemStack carried = getCarried();
		if (toInventory ? delivery.isEmpty() : roomFor(carried, result, result.getMaxStackSize()) < result.getCount()) {
			return ItemStack.EMPTY;
		}

		if (offer.kind() == Kind.MAGIC) {
			if (!(offer.recipe().value() instanceof WorkbenchRecipe recipe)) return ItemStack.EMPTY;
			var consumption = recipe.consumption(magicInput);
			if (consumption == null || !ManaService.spend(player, recipe.etherCenti(), null)) return ItemStack.EMPTY;
			consumption.apply(magicInput);
		} else if (offer.kind() == Kind.LEGACY) {
			items.removeItem(offer.legacySlot(), result.getCount());
		} else {
			return ItemStack.EMPTY;
		}

		if (toInventory) delivery.forEach(part -> part.slot().setByPlayer(part.stack()));
		else setCarried(result.copyWithCount(carried.getCount() + result.getCount()));
		refreshOffer(player, true);
		return result;
	}

	private record Delivery(Slot slot, ItemStack stack) {
	}

	private List<Delivery> inventoryDelivery(ItemStack result) {
		List<Delivery> delivery = new ArrayList<>();
		int remaining = result.getCount();
		// Follow vanilla shift-click priority: merge first, then use an empty inventory slot, from the end of the hotbar.
		for (boolean empty : new boolean[] {false, true}) {
			for (int index = slots.size() - 1; index >= PLAYER_START; index--) {
				Slot slot = getSlot(index);
				ItemStack existing = slot.getItem();
				if (existing.isEmpty() != empty || !slot.mayPlace(result)) continue;
				int moved = Math.min(remaining, roomFor(existing, result, slot.getMaxStackSize(result)));
				if (moved <= 0) continue;
				delivery.add(new Delivery(slot, result.copyWithCount(existing.getCount() + moved)));
				remaining -= moved;
				if (remaining == 0) return delivery;
			}
		}
		return List.of();
	}

	private static int roomFor(ItemStack existing, ItemStack result, int max) {
		return existing.isEmpty() || ItemStack.isSameItemSameComponents(existing, result) ? max - existing.getCount() : 0;
	}

	@Override
	public boolean clickMenuButton(Player player, int button) {
		if (button != SELECT_RECIPE_BUTTON || !(player instanceof ServerPlayer actor) || !stillValid(player) || player.isSpectator()) {
			return false;
		}
		Collision displayed = collision;
		refreshOffer(actor, true);
		if (collision == null || !collision.equals(displayed)) return false;
		selectedMagic = selectedMagic == null ? collision : null;
		refreshOffer(actor, false);
		return true;
	}

	private void matchRecipes(ServerLevel level) {
		matchSource = level.recipeAccess();
		if (workbench != null) matchRevision = workbench.inventoryRevision();
		var craftingInput = grid.asCraftInput();
		ordinaryMatch = grid.getItems().stream().allMatch(StationRecipe::isOrdinary)
			? matchSource.getRecipeFor(RecipeType.CRAFTING, craftingInput, level).orElse(null) : null;
		magicMatch = matchSource.getRecipeFor(CraftingStations.WORKBENCH_RECIPE, magicInput, level).orElse(null);
		crystalsReady = magicMatch != null;
		if (magicMatch == null && !magicInput.isEmpty()) {
			var materialsOnly = new WorkbenchRecipe.Input(items, false);
			magicMatch = matchSource.getRecipeFor(CraftingStations.WORKBENCH_RECIPE, materialsOnly, level).orElse(null);
		}
	}

	private ItemStack ordinaryResult(ServerPlayer player) {
		if (ordinaryMatch == null) return ItemStack.EMPTY;
		ItemStack result = ordinaryMatch.value().assemble(grid.asCraftInput());
		return !result.isEmpty() && StationRecipe.isOrdinary(result) && result.isItemEnabled(player.level().enabledFeatures())
			&& resultSlots.setRecipeUsed(player, ordinaryMatch) ? result : ItemStack.EMPTY;
	}

	private @Nullable Offer legacyOffer() {
		ItemStack paid = items.getItem(WorkbenchBlockEntity.LEGACY_OUTPUT);
		if (!paid.isEmpty()) return legacyOfferAt(WorkbenchBlockEntity.LEGACY_OUTPUT, paid);
		for (int slot = WorkbenchBlockEntity.LEGACY_INPUTS; slot < WorkbenchBlockEntity.LEGACY_OUTPUT; slot++) {
			ItemStack legacy = items.getItem(slot);
			if (!legacy.isEmpty()) return legacyOfferAt(slot, legacy);
		}
		return null;
	}

	private static Offer legacyOfferAt(int slot, ItemStack stack) {
		var result = stack.copyWithCount(Math.min(stack.getCount(), stack.getMaxStackSize()));
		return new Offer(Kind.LEGACY, null, result, READY, 0, slot);
	}

	private Offer chooseOffer(ServerPlayer player, int ether) {
		var legacy = legacyOffer();
		if (legacy != null) {
			collision = null;
			selectedMagic = null;
			return legacy;
		}

		ItemStack ordinary = ordinaryResult(player);
		ItemStack magic = magicMatch == null ? ItemStack.EMPTY : magicMatch.value().assemble(magicInput);
		boolean validMagic = !magic.isEmpty() && StationRecipe.isOrdinary(magic) && magic.isItemEnabled(player.level().enabledFeatures())
			&& magic.getCount() <= magic.getMaxStackSize();
		collision = !ordinary.isEmpty() && validMagic && crystalsReady ? new Collision(ordinaryMatch.id(), magicMatch.id()) : null;
		if (!Objects.equals(collision, selectedMagic)) selectedMagic = null;
		if (!ordinary.isEmpty() && selectedMagic == null) return new Offer(Kind.ORDINARY, ordinaryMatch, ordinary, READY, 0, -1);
		if (!validMagic) return Offer.EMPTY;
		int cost = magicMatch.value().etherCenti();
		int availability = !crystalsReady ? MISSING_CRYSTALS : ether < cost ? NO_ETHER : READY;
		return new Offer(Kind.MAGIC, magicMatch, magic, availability, cost, -1);
	}

	private void refreshOffer(ServerPlayer player, boolean force) {
		ServerLevel level = player.level();
		if (force || matchSource != level.recipeAccess() || workbench != null && matchRevision != workbench.inventoryRevision()) {
			matchRecipes(level);
		}
		int ether = ManaService.centi(player);
		offer = chooseOffer(player, ether);
		if (offer.kind() != Kind.ORDINARY) resultSlots.setRecipeUsed(null);
		resultSlots.setItem(0, offer.result().copy());
		status.set(offer.status());
		price.set(offer.price());
		mode.set(offer.kind().ordinal());
		collisionAvailable.set(collision != null ? 1 : 0);
		currentEther.set(ether);
		maximumEther.set(ManaService.maxCenti(player));
	}

	private void updateOffer() {
		if (owner instanceof ServerPlayer player) refreshOffer(player, false);
	}

	@Override
	public void broadcastChanges() {
		if (owner instanceof ServerPlayer player && workbench != null && stillValid(player)) {
			refreshOffer(player, false);
			if (!offer.sameOffer(publishedOffer)) {
				publishOffer();
				return;
			}
		}
		super.broadcastChanges();
		if (((getStateId() - offerStateId) & STATE_ID_MASK) > MAX_STATE_AGE) offerStateId = getStateId();
	}

	private void publishOffer() {
		publishedOffer = offer;
		// A mode/recipe/price change may show the exact same ItemStack. Full sync still advances the wire state ID.
		broadcastFullState();
		offerStateId = getStateId();
	}

	/** The vanilla handler may accept an old state ID for a click. A workbench result can charge Ether, so pin its offer. */
	public boolean acceptsResultPacket(ServerPlayer player, int stateId) {
		refreshOffer(player, true);
		if (!offer.sameOffer(publishedOffer)) {
			publishOffer();
			return false;
		}
		int age = (getStateId() - stateId) & STATE_ID_MASK;
		int offerAge = (getStateId() - offerStateId) & STATE_ID_MASK;
		if (age <= MAX_STATE_AGE && age <= offerAge) return true;
		broadcastFullState();
		return false;
	}

	public int status() {
		return status.get();
	}

	public int priceCenti() {
		return price.get();
	}

	public int etherCenti() {
		return currentEther.get();
	}

	public int maxEtherCenti() {
		return maximumEther.get();
	}

	public boolean magicSelected() {
		return mode.get() == Kind.MAGIC.ordinal();
	}

	public boolean hasCollision() {
		return collisionAvailable.get() != 0;
	}

	public boolean legacyOutput() {
		return mode.get() == Kind.LEGACY.ordinal();
	}
}
