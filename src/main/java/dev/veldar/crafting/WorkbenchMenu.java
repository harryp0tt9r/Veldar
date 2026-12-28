package dev.veldar.crafting;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.recipebook.ServerPlaceRecipe;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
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

import dev.veldar.Veldar;
import dev.veldar.fx.Mote;
import dev.veldar.fx.VeldarSound;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.izbornik.Knowledge;
import dev.veldar.mana.ManaService;

public final class WorkbenchMenu extends AbstractCraftingMenu {
	public static final int RESULT = 0;
	public static final int CRAFTING_RESULT = RESULT;
	public static final int CRAFTING_START = RESULT + 1;
	public static final int CRYSTAL_START = CRAFTING_START + WorkbenchBlockEntity.GRID_SIZE;
	public static final int MAGIC_RESULT = CRYSTAL_START + WorkbenchSockets.COUNT;
	public static final int PLAYER_START = MAGIC_RESULT + 1;
	public static final int NO_RECIPE = 0;
	public static final int READY = 1;
	public static final int NO_ETHER = 2;
	public static final int MISSING_CRYSTALS = 3;

	private static final Set<ResourceKey<Recipe<?>>> CUTTING_RECIPES = Set.of(
		ResourceKey.create(Registries.RECIPE, Veldar.id("cut_rock_crystal")),
		ResourceKey.create(Registries.RECIPE, Veldar.id("cut_morion")),
		ResourceKey.create(Registries.RECIPE, Veldar.id("cut_amber")),
		ResourceKey.create(Registries.RECIPE, Veldar.id("cut_jacinth")),
		ResourceKey.create(Registries.RECIPE, Veldar.id("cut_serpentine"))
	);
	private static final int STATE_ID_MASK = 0x7fff;
	private static final int MAX_STATE_AGE = STATE_ID_MASK / 2;

	private enum Kind { EMPTY, ORDINARY, MAGIC, LEGACY, OPAL }

	private record Offer(Kind kind, @Nullable RecipeHolder<?> recipe, ItemStack result, int status, int price, int legacySlot,
			@Nullable OpalSocketOffer socket) {
		Offer(Kind kind, @Nullable RecipeHolder<?> recipe, ItemStack result, int status, int price, int legacySlot) {
			this(kind, recipe, result, status, price, legacySlot, null);
		}
		static final Offer EMPTY = new Offer(Kind.EMPTY, null, ItemStack.EMPTY, NO_RECIPE, 0, -1);

		boolean sameOffer(Offer other) {
			return kind == other.kind && Objects.equals(recipe, other.recipe) && ItemStack.matches(result, other.result)
				&& status == other.status && price == other.price && legacySlot == other.legacySlot
				&& (socket == null ? other.socket == null : other.socket != null && socket.sameInputs(other.socket));
		}
	}

	private record Offers(Offer primary, Offer magic) {
		static final Offers EMPTY = new Offers(Offer.EMPTY, Offer.EMPTY);

		Offer at(int slot) {
			return slot == MAGIC_RESULT ? magic : primary;
		}

		boolean sameOffers(Offers other) {
			return primary.sameOffer(other.primary) && magic.sameOffer(other.magic);
		}
	}

	private final Container items;
	private final WorkbenchGrid grid;
	private final WorkbenchRecipe.Input magicInput;
	private final DataSlot status = addDataSlot(DataSlot.standalone());
	private final DataSlot price = addDataSlot(DataSlot.standalone());
	private final DataSlot currentEther = addDataSlot(DataSlot.standalone());
	private final DataSlot maximumEther = addDataSlot(DataSlot.standalone());
	private final DataSlot legacy = addDataSlot(DataSlot.standalone());
	private final Container magicPreview = new SimpleContainer(1);
	private final ContainerLevelAccess access;
	private final @Nullable WorkbenchBlockEntity workbench;
	private final Player owner;
	private Offers offers = Offers.EMPTY;
	private Offers publishedOffers = Offers.EMPTY;
	private int offerStateId;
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

		addSlot(new ResultSlot(owner, grid, resultSlots, 0, 102, 47) {
			private long lastKnock = Long.MIN_VALUE;

			@Override
			public void onTake(Player player, ItemStack stack) {
				super.onTake(player, stack);
				// Shift-crafting can take an entire stack through this slot in one tick.
				if (!(player instanceof ServerPlayer actor) || workbench == null) return;
				long now = actor.level().getGameTime();
				if (now == lastKnock) return;
				lastKnock = now;
				actor.level().playSound(null, workbench.getBlockPos(), VeldarSound.STATION_WEAVE.event(),
					SoundSource.BLOCKS, .52F, 1F);
			}
		});
		for (int index = 0; index < grid.getContainerSize(); index++) {
			int x = 28 + index % grid.getWidth() * 18;
			int y = 28 + index / grid.getWidth() * 18;
			addSlot(new Slot(grid, index, x, y) {
				@Override
				public boolean mayPlace(ItemStack stack) {
					return StationRecipe.isOrdinary(stack) || OpalSocketOffer.mayPlaceMaster(stack);
				}
			});
		}
		addCrystalSlot(0, 132, 51);
		addCrystalSlot(1, 146, 30);
		addCrystalSlot(2, 168, 23);
		addCrystalSlot(3, 190, 30);
		addCrystalSlot(4, 204, 51);
		addSlot(new Slot(magicPreview, 0, 168, 61) {
			@Override
			public boolean mayPlace(ItemStack stack) {
				return false;
			}

			@Override
			public boolean mayPickup(Player player) {
				return status() == READY;
			}
		});
		addStandardInventorySlots(inventory, 33, 106);

		if (owner instanceof ServerPlayer player) {
			refreshOffer(player, true);
			publishedOffers = offers;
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
		return !isResult(slot.index) && super.canTakeItemForPickAll(stack, slot);
	}

	@Override
	public boolean canDragTo(Slot slot) {
		return !isResult(slot.index) && (slot.index < CRYSTAL_START || slot.index >= PLAYER_START) && super.canDragTo(slot);
	}

	public static boolean isResult(int slot) {
		return slot == RESULT || slot == MAGIC_RESULT;
	}

	@Override
	public void clicked(int index, int button, ContainerInput click, Player player) {
		if (!stillValid(player) || player.isSpectator()) return;
		if (isResult(index)) {
			if (player instanceof ServerPlayer actor) {
				if (!verifyOffer(actor, index)) return;
				Offer displayed = offers.at(index);
				if (displayed.kind() != Kind.ORDINARY) {
					if (click == ContainerInput.PICKUP && (button == 0 || button == 1)) takeSpecial(actor, displayed, false);
					else if (click == ContainerInput.QUICK_MOVE) takeSpecial(actor, displayed, true);
					return;
				}
				if (click == ContainerInput.QUICK_MOVE) {
					shiftCraftOrdinary(actor);
					return;
				}
			} else if (index == MAGIC_RESULT || legacyOutput()) {
				// The click still goes to the server. The client cannot predict a special transaction.
				return;
			}
		}
		super.clicked(index, button, click, player);
		updateOffer();
	}

	private void shiftCraftOrdinary(ServerPlayer player) {
		Offer initial = offers.primary();
		do {
			if (quickMoveStack(player, RESULT).isEmpty()) break;
		} while (offers.primary().sameOffer(initial));
	}

	private boolean verifyOffer(ServerPlayer player, int index) {
		Offer displayed = offers.at(index);
		refreshOffer(player, true);
		Offer current = offers.at(index);
		return current.status() == READY && current.sameOffer(displayed);
	}

	@Override
	public ItemStack quickMoveStack(Player player, int index) {
		if (index < 0 || index >= slots.size() || !stillValid(player) || player.isSpectator()) return ItemStack.EMPTY;
		boolean ordinaryResult = index == RESULT;
		if (isResult(index)) {
			if (player instanceof ServerPlayer actor) {
				if (!verifyOffer(actor, index)) return ItemStack.EMPTY;
				Offer displayed = offers.at(index);
				if (displayed.kind() != Kind.ORDINARY) return takeSpecial(actor, displayed, true);
			} else if (index == MAGIC_RESULT || legacyOutput()) {
				return ItemStack.EMPTY;
			}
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

	private ItemStack takeSpecial(ServerPlayer player, Offer offer, boolean toInventory) {
		ItemStack result = offer.result().copy();
		List<Delivery> delivery = toInventory ? inventoryDelivery(result) : List.of();
		ItemStack carried = getCarried();
		if (toInventory ? delivery.isEmpty() : roomFor(carried, result, result.getMaxStackSize()) < result.getCount()) {
			return ItemStack.EMPTY;
		}

		if (offer.kind() == Kind.MAGIC) {
			if (!(offer.recipe().value() instanceof WorkbenchRecipe recipe) || !knowsRecipe(player, offer.recipe().id())) {
				return ItemStack.EMPTY;
			}
			var consumption = recipe.consumption(magicInput);
			if (consumption == null || !ManaService.spend(player, recipe.etherCenti(), null)) return ItemStack.EMPTY;
			consumption.apply(magicInput);
		} else if (offer.kind() == Kind.OPAL) {
			var live = OpalSocketOffer.find(grid, player);
			if (live == null || !live.sameInputs(offer.socket()) || !live.commit(grid, player)) return ItemStack.EMPTY;
		} else if (offer.kind() == Kind.LEGACY) {
			items.removeItem(offer.legacySlot(), result.getCount());
		} else {
			return ItemStack.EMPTY;
		}

		if (toInventory) delivery.forEach(part -> part.slot().setByPlayer(part.stack()));
		else setCarried(result.copyWithCount(carried.getCount() + result.getCount()));
		refreshOffer(player, true);
		if ((offer.kind() == Kind.MAGIC || offer.kind() == Kind.OPAL) && workbench != null) {
			StationEffects.play(player.level(), workbench.getBlockPos(), 1.08, VeldarSound.STATION_WEAVE,
				Mote.Shape.FACET.of(0x90dbcc, .88F), 8);
		}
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

	private static boolean knowsRecipe(ServerPlayer player, ResourceKey<Recipe<?>> recipe) {
		return !CUTTING_RECIPES.contains(recipe) || Knowledge.canCut(Knowledge.samples(player));
	}

	private Offers chooseOffers(ServerPlayer player, int ether) {
		Offer pending = legacyOffer();
		if (pending != null) return new Offers(pending, Offer.EMPTY);

		var socket = OpalSocketOffer.find(grid, player);
		if (socket != null) return new Offers(Offer.EMPTY, new Offer(Kind.OPAL, null, socket.result(), READY, 0, -1, socket));

		ItemStack ordinary = ordinaryResult(player);
		Offer primary = ordinary.isEmpty() ? Offer.EMPTY : new Offer(Kind.ORDINARY, ordinaryMatch, ordinary, READY, 0, -1);
		// The inventory match is shared, but both preview and take verification use the acting player.
		if (magicMatch == null || !knowsRecipe(player, magicMatch.id())) {
			return new Offers(primary, Offer.EMPTY);
		}

		ItemStack magic = magicMatch.value().assemble(magicInput);
		if (magic.isEmpty() || !StationRecipe.isOrdinary(magic) || !magic.isItemEnabled(player.level().enabledFeatures())
				|| magic.getCount() > magic.getMaxStackSize()) {
			return new Offers(primary, Offer.EMPTY);
		}
		int cost = magicMatch.value().etherCenti();
		int availability = !crystalsReady ? MISSING_CRYSTALS : ether < cost ? NO_ETHER : READY;
		return new Offers(primary, new Offer(Kind.MAGIC, magicMatch, magic, availability, cost, -1));
	}

	private void refreshOffer(ServerPlayer player, boolean force) {
		ServerLevel level = player.level();
		if (force || matchSource != level.recipeAccess() || workbench != null && matchRevision != workbench.inventoryRevision()) {
			matchRecipes(level);
		}
		int ether = ManaService.centi(player);
		offers = chooseOffers(player, ether);
		if (offers.primary().kind() != Kind.ORDINARY) resultSlots.setRecipeUsed(null);
		resultSlots.setItem(0, offers.primary().result().copy());
		magicPreview.setItem(0, offers.magic().result().copy());
		status.set(offers.magic().status());
		price.set(offers.magic().price());
		legacy.set(offers.primary().kind() == Kind.LEGACY ? 1 : 0);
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
			if (!offers.sameOffers(publishedOffers)) {
				publishOffer();
				return;
			}
		}
		super.broadcastChanges();
		if (((getStateId() - offerStateId) & STATE_ID_MASK) > MAX_STATE_AGE) offerStateId = getStateId();
	}

	private void publishOffer() {
		publishedOffers = offers;
		// A recipe or price may change while showing the exact same ItemStack. Full sync still advances the wire state ID.
		broadcastFullState();
		offerStateId = getStateId();
	}

	/** The vanilla handler may accept an old state ID for a click. A workbench result can charge Ether, so pin its offer. */
	public boolean acceptsResultPacket(ServerPlayer player, int stateId) {
		refreshOffer(player, true);
		if (!offers.sameOffers(publishedOffers)) {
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

	public boolean hasMagicPreview() {
		return getSlot(MAGIC_RESULT).hasItem();
	}

	public boolean legacyOutput() {
		return legacy.get() != 0;
	}
}
