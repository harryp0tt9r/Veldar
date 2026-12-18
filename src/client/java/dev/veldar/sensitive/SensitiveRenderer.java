package dev.veldar.sensitive;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.veldar.Veldar;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;

public final class SensitiveRenderer extends MobRenderer<SensitiveMob, SensitiveRenderer.State, SensitiveModel> {
	private static final Identifier CLOTH = Veldar.id("textures/entity/sensitive.png");
	private static final Identifier ETHER = Veldar.id("textures/entity/sensitive_ether.png");

	static final class State extends LivingEntityRenderState {
		boolean trader;
		float reaction;
		float flash;
	}

	public static void register() {
		for (var kind : SensitiveKind.values()) {
			EntityRendererRegistry.register(kind.type(), context -> new SensitiveRenderer(context, kind));
		}
	}

	private SensitiveRenderer(EntityRendererProvider.Context context, SensitiveKind kind) {
		super(context, new SensitiveModel(kind), kind.type().getWidth() * .56f);
		addLayer(new RenderLayer<>(this) {
			@Override
			public void submit(PoseStack stack, SubmitNodeCollector collector, int light, State state, float yaw, float pitch) {
				if (state.isInvisible) return;
				int tint = ARGB.srgbLerp(state.flash, 0xffa4b8ad, 0xffeffff6);
				collector.order(1).submitModel(getParentModel(), state, stack, RenderTypes.eyes(ETHER),
					light, OverlayTexture.NO_OVERLAY, tint, null, state.outlineColor);
			}
		});
	}

	@Override
	public State createRenderState() {
		return new State();
	}

	@Override
	public Identifier getTextureLocation(State state) {
		return CLOTH;
	}

	@Override
	public void extractRenderState(SensitiveMob mob, State state, float partialTick) {
		super.extractRenderState(mob, state, partialTick);
		state.trader = mob.trader();
		state.reaction = Math.max(0, mob.reactionTicks() - partialTick);
		float elapsed = SensitiveMob.REACTION_DURATION - state.reaction;
		state.flash = Math.clamp(Math.min(elapsed / 2, (14 - elapsed) / 12), 0, 1);
	}
}
