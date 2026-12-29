package dev.veldar.client.mixin;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractRecipeBookScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.recipebook.RecipeBookComponent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import dev.veldar.accessory.Accessories;
import dev.veldar.accessory.AccessoryInventory;
import dev.veldar.accessory.AccessoryInventoryScreen;
import dev.veldar.accessory.AccessorySlots;
import dev.veldar.accessory.AccessoryToggleButton;
import dev.veldar.client.VeldarKeys;
import dev.veldar.net.AccessoriesExpandedPayload;

@Mixin(InventoryScreen.class)
public abstract class InventoryScreenMixin extends AbstractRecipeBookScreen<InventoryMenu> implements AccessoryInventoryScreen {
	@Unique private AccessoryToggleButton veldar$accessoriesButton;
	@Unique private boolean veldar$expanded;
	@Unique private boolean veldar$sentExpanded;

	protected InventoryScreenMixin(InventoryMenu menu, RecipeBookComponent<?> recipes, Inventory inventory, Component title) {
		super(menu, recipes, inventory, title);
	}

	@Inject(method = "init", at = @At("TAIL"))
	private void veldar$addAccessoriesButton(CallbackInfo ci) {
		veldar$accessoriesButton = null;
		if (minecraft.player == null || minecraft.player.hasInfiniteMaterials() || minecraft.player.isSpectator()
				|| !ClientPlayNetworking.canSend(AccessoriesExpandedPayload.TYPE)) return;
		veldar$accessoriesButton = addRenderableWidget(new AccessoryToggleButton(leftPos, topPos, button -> {
			veldar$expanded = !veldar$expanded;
			veldar$accessoriesButton.setExpanded(veldar$expanded);
			veldar$updateAccessories();
		}));
		veldar$accessoriesButton.setExpanded(veldar$expanded);
		veldar$updateAccessories();
	}

	@Override
	public void veldar$openAccessories() {
		if (veldar$accessoriesButton == null) return;
		if (veldar$coveredByRecipes()) ((RecipeBookScreenAccessor) this).veldar$recipeBook().toggleVisibility();
		veldar$expanded = true;
		veldar$accessoriesButton.setExpanded(true);
		veldar$updateAccessories();
	}

	@Override
	public boolean veldar$accessoryShortcutCaptured() {
		var recipeBook = ((RecipeBookScreenAccessor) this).veldar$recipeBook();
		if (recipeBook.isVisible()) return isInputCaptured();

		// Escape can hide the recipe book while its search box still has focus.
		var focus = getCurrentFocusPath();
		return focus != null && focus.leafComponent() != recipeBook && focus.leafComponent().capturesInput();
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (VeldarKeys.ACCESSORIES.matchesMouse(event) && VeldarKeys.closeAccessories(this)) return true;
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public void removed() {
		veldar$setActive(false);
		super.removed();
	}

	@Inject(method = "extractRenderState", at = @At("HEAD"))
	private void veldar$syncAccessories(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta, CallbackInfo ci) {
		veldar$updateAccessories();
	}

	@Inject(method = "extractBackground", at = @At("TAIL"))
	private void veldar$drawAccessorySlots(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta, CallbackInfo ci) {
		if (!AccessoryInventory.of(menu).veldar$accessoriesActive()) return;
		veldar$drawSlot(graphics, menu.getSlot(AccessorySlots.AMULET));
		veldar$drawSlot(graphics, menu.getSlot(AccessorySlots.BELT));
	}

	@Override
	protected void extractTooltip(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
		super.extractTooltip(graphics, mouseX, mouseY);
		if (hoveredSlot == null || !hoveredSlot.isActive() || hoveredSlot.hasItem() || !menu.getCarried().isEmpty()) return;
		if (hoveredSlot.index == AccessorySlots.AMULET) {
			graphics.setTooltipForNextFrame(Component.translatable("menu.veldar.accessories.amulet"), mouseX, mouseY);
		}
		if (hoveredSlot.index == AccessorySlots.BELT) {
			graphics.setTooltipForNextFrame(Component.translatable("menu.veldar.accessories.belt"), mouseX, mouseY);
		}
	}

	@Override
	protected List<Component> getTooltipFromContainerItem(ItemStack stack) {
		var tooltip = super.getTooltipFromContainerItem(stack);
		if (hoveredSlot == null) return tooltip;
		if (hoveredSlot.index == AccessorySlots.AMULET && stack.is(Accessories.ACCUMULATION_AMULET)) {
			var charge = NumberFormat.getNumberInstance().format(AccessoryInventory.of(menu).veldar$accumulationCharge() / 100.0);
			tooltip = new ArrayList<>(tooltip);
			tooltip.add(Component.translatable("menu.veldar.accessories.charge", charge, Accessories.MAX_ACCUMULATION_CENTI / 100));
		} else if (hoveredSlot.index == AccessorySlots.BELT && stack.is(Accessories.BELT)) {
			tooltip = new ArrayList<>(tooltip);
			tooltip.add(Component.translatable("menu.veldar.accessories.capacity", Accessories.BELT_CAPACITY_BONUS));
		}
		return tooltip;
	}

	@Unique
	private boolean veldar$coveredByRecipes() {
		var recipeScreen = (RecipeBookScreenAccessor) this;
		return recipeScreen.veldar$recipeBookIsNarrow() && recipeScreen.veldar$recipeBook().isVisible();
	}

	@Unique
	private void veldar$updateAccessories() {
		if (veldar$accessoriesButton == null) return;
		boolean visible = !veldar$coveredByRecipes();
		veldar$accessoriesButton.visible = visible;
		veldar$accessoriesButton.setPosition(leftPos + AccessoryToggleButton.X, topPos + AccessoryToggleButton.Y);
		veldar$setActive(visible && veldar$expanded);
		// The narrow recipe book skips slot extraction, which otherwise refreshes hoveredSlot.
		if (!visible && hoveredSlot != null && hoveredSlot.index >= AccessorySlots.AMULET) hoveredSlot = null;
	}

	@Unique
	private void veldar$setActive(boolean active) {
		AccessoryInventory.of(menu).veldar$setAccessoriesExpanded(active);
		if (veldar$sentExpanded == active) return;
		veldar$sentExpanded = active;
		if (ClientPlayNetworking.canSend(AccessoriesExpandedPayload.TYPE)) {
			ClientPlayNetworking.send(new AccessoriesExpandedPayload(active));
		}
	}

	@Unique
	private void veldar$drawSlot(GuiGraphicsExtractor graphics, Slot slot) {
		int x = leftPos + slot.x;
		int y = topPos + slot.y;
		graphics.fill(x - 1, y - 1, x + 17, y + 17, 0xff555555);
		graphics.fill(x, y, x + 17, y + 17, 0xffffffff);
		graphics.fill(x, y, x + 16, y + 16, 0xff8b8b8b);
	}
}
