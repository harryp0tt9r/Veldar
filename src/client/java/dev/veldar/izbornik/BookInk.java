package dev.veldar.izbornik;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.item.TrackingItemStackRenderState;
import net.minecraft.client.renderer.state.gui.GuiItemRenderState;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix3x2f;
import org.jspecify.annotations.Nullable;

import dev.veldar.Veldar;
import dev.veldar.client.mixin.BookGraphicsAccessor;

/** Marks just the unstudied illustrations submitted by the atlas for monochrome printing. */
public final class BookInk extends TrackingItemStackRenderState {
	public static final RenderPipeline ITEM = pipeline("item", BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA);
	static final RenderPipeline ISLAND = pipeline("island", BlendFunction.TRANSLUCENT);

	private static RenderPipeline pipeline(String name, BlendFunction blend) {
		return RenderPipeline.builder()
			.withLocation(Veldar.id("pipeline/izbornik_" + name))
			.withVertexShader("core/position_tex_color")
			.withFragmentShader(Veldar.id("core/izbornik_ink"))
			.withBindGroupLayout(BindGroupLayouts.GLOBALS)
			.withBindGroupLayout(BindGroupLayouts.PROJECTION)
			.withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
			.withBindGroupLayout(BindGroupLayouts.SAMPLER0)
			.withColorTargetState(new ColorTargetState(blend))
			.withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
			.withPrimitiveTopology(PrimitiveTopology.QUADS)
			.build();
	}

	static void draw(GuiGraphicsExtractor g, ItemStack icon, int x, int y, @Nullable ScreenRectangle clip) {
		var mc = Minecraft.getInstance();
		var model = new BookInk();
		mc.getItemModelResolver().updateForTopItem(model, icon, ItemDisplayContext.GUI, mc.level, mc.player, 0);
		((BookGraphicsAccessor) g).veldar$bookGraphics().addItem(
			new GuiItemRenderState(new Matrix3x2f(g.pose()), model, x, y, clip));
	}
}
