package dev.veldar.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;

import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.special.SpecialModelRenderer;
import net.minecraft.client.resources.model.geometry.ItemQuads;

@Mixin(ItemStackRenderState.LayerRenderState.class)
public interface ItemRenderLayerAccessor {
	@Accessor("quads")
	ItemQuads veldar$quads();

	@Accessor("specialRenderer")
	@Nullable SpecialModelRenderer<?> veldar$specialRenderer();

	@Invoker("applyTransform")
	void veldar$applyTransform(PoseStack.Pose pose);
}
