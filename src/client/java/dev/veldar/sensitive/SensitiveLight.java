package dev.veldar.sensitive;

import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import dev.veldar.Veldar;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;

/** Two-sided, depth-tested light without depth writes. */
final class SensitiveLight {
	// Retain the lantern pipeline identifier for existing resource packs.
	static final RenderType ADDITIVE = RenderType.create("veldar_lost_lantern",
		RenderSetup.builder(RenderPipelines.register(RenderPipeline.builder(RenderPipelines.LIGHTNING_SNIPPET)
			.withLocation(Veldar.id("pipeline/lost_lantern"))
			.withCull(false)
			.withColorTargetState(new ColorTargetState(BlendFunction.LIGHTNING))
			.withDepthStencilState(new DepthStencilState(DepthStencilState.DEFAULT.depthTest(), false))
			.build())).setOitPipelines(RenderPipelines.OIT_LIGHTNING).createRenderSetup());

	private SensitiveLight() {}
}
