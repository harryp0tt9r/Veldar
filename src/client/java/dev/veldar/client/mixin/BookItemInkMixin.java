package dev.veldar.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.renderer.state.gui.GuiItemRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import dev.veldar.izbornik.BookInk;

@Mixin(GuiRenderer.class)
public abstract class BookItemInkMixin {
	// Change only the final atlas blit. A stack shared with the hotbar keeps its normal cached model.
	@ModifyExpressionValue(method = "submitBlitFromItemAtlas", at = @At(value = "FIELD",
		target = "Lnet/minecraft/client/renderer/RenderPipelines;GUI_TEXTURED_PREMULTIPLIED_ALPHA:Lcom/mojang/renderpearl/api/pipeline/RenderPipeline;"))
	private RenderPipeline veldar$bookInk(RenderPipeline original, GuiItemRenderState item) {
		return item.itemStackRenderState() instanceof BookInk ? BookInk.ITEM : original;
	}
}
