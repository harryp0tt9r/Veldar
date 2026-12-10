package dev.veldar.crafting;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;

import dev.veldar.item.VeldarBlocks;
import dev.veldar.mana.ManaService;

public final class WorkbenchMenu extends StationMenu {
	public static final int CRAFT_BUTTON = 0;
	public static final int NO_RECIPE = 0;
	public static final int READY = 1;
	public static final int NO_ETHER = 2;
	public static final int OUTPUT_BLOCKED = 3;

	private static final int OUTPUT = 3;
	private static final int SIZE = 4;

	private final SimpleContainer items = new SimpleContainer(SIZE);
	private final StationRecipe.Input input = new StationRecipe.Input(items);
	private final DataSlot status = addDataSlot(DataSlot.standalone());
	private final DataSlot price = addDataSlot(DataSlot.standalone());
	private final ContainerLevelAccess access;
	private final @Nullable WorkbenchBlockEntity workbench;
	private final Player owner;

	WorkbenchMenu(int window, Inventory inventory, BlockPos pos) {
		this(window, inventory, ContainerLevelAccess.create(inventory.player.level(), pos), null);
	}

	WorkbenchMenu(int window, Inventory inventory, WorkbenchBlockEntity workbench) {
		this(window, inventory, ContainerLevelAccess.NULL, workbench);
	}

	private WorkbenchMenu(int window, Inventory inventory, ContainerLevelAccess access, @Nullable WorkbenchBlockEntity workbench) {
		super(CraftingStations.WORKBENCH_MENU, window, SIZE);
		this.access = access;
		this.workbench = workbench;
		owner = inventory.player;

		addInputs(items, 30);
		addOutput(items, OUTPUT, 30);
		addPlayerInventory(inventory);
	}

	@Override
	public boolean stillValid(Player player) {
		return player == owner && (workbench == null ? stillValid(access, player, VeldarBlocks.MAGICAL_WORKBENCH)
			: Container.stillValidBlockEntity(workbench, player));
	}

	@Override
	public boolean clickMenuButton(Player player, int button) {
		if (button != CRAFT_BUTTON || !(player instanceof ServerPlayer serverPlayer) || !stillValid(player) || player.isSpectator()) {
			return false;
		}
		var recipe = findRecipe(serverPlayer);
		if (recipe == null) return false;

		int[] counts = recipe.match(input);
		ItemStack result = recipe.assemble(input);
		ItemStack output = items.getItem(OUTPUT);
		if (counts == null || !StationRecipe.canAdd(output, result, items.getMaxStackSize())) return false;
		if (!ManaService.spend(serverPlayer, recipe.etherCenti(), null)) return false;

		StationRecipe.consume(input, counts);
		items.setItem(OUTPUT, result.copyWithCount(output.getCount() + result.getCount()));
		return true;
	}

	private StationRecipe.@Nullable Workbench findRecipe(ServerPlayer player) {
		return player.level().recipeAccess().getRecipeFor(CraftingStations.WORKBENCH_RECIPE, input, player.level())
			.map(RecipeHolder::value).orElse(null);
	}

	@Override
	public void broadcastChanges() {
		if (owner instanceof ServerPlayer player && stillValid(player)) {
			var recipe = findRecipe(player);
			if (recipe == null) {
				status.set(NO_RECIPE);
				price.set(0);
			} else {
				int cost = recipe.etherCenti();
				boolean room = StationRecipe.canAdd(items.getItem(OUTPUT), recipe.assemble(input), items.getMaxStackSize());
				status.set(!room ? OUTPUT_BLOCKED : ManaService.centi(player) < cost ? NO_ETHER : READY);
				price.set(cost);
			}
		}
		super.broadcastChanges();
	}

	@Override
	public void removed(Player player) {
		super.removed(player);
		if (player instanceof ServerPlayer) clearContainer(player, items);
	}

	public int status() {
		return status.get();
	}

	public int priceCenti() {
		return price.get();
	}
}
