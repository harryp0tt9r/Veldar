package dev.veldar.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;

import dev.veldar.Veldar;
import dev.veldar.shrine.DryWindSpirit;

final class DryWindRenderer extends MobRenderer<DryWindSpirit, DryWindRenderer.State, DryWindModel> {
	static final class State extends LivingEntityRenderState {
		DryWindSpirit.Phase phase;
		String master;
		boolean summoned;
		boolean secondPhase;
		int helperTint = -1;
		DryWindSpirit.Attack attack = DryWindSpirit.Attack.SWEEP;
		float elapsed;
		int duration;
	}

	DryWindRenderer(EntityRendererProvider.Context context) {
		super(context, new DryWindModel(), 0.39F);
		addLayer(new RenderLayer<State, DryWindModel>(this) {
			@Override
			public void submit(PoseStack stack, SubmitNodeCollector collector, int light, State state, float yaw, float pitch) {
				if (!state.isInvisible) {
					collector.order(1).submitModel(getParentModel(), state, stack, RenderTypes.eyes(texture(state, true)),
						light, OverlayTexture.NO_OVERLAY, state.helperTint, null, state.outlineColor);
				}
			}
		});
	}

	static Identifier texture(State state, boolean glow) {
		if (state.summoned) return Veldar.id("textures/entity/ash_blade" + (glow ? "_light" : "") + ".png");
		String master = state.master;
		String path = master.equals("dry_wind") ? (glow ? "dry_wind_embers" : "dry_wind")
			: "masters/" + master + (glow ? "_light" : "");
		return Veldar.id("textures/entity/" + path + ".png");
	}

	@Override
	public State createRenderState() {
		return new State();
	}

	@Override
	public Identifier getTextureLocation(State state) {
		return texture(state, false);
	}

	@Override
	protected int getModelTint(State state) {
		return ARGB.srgbLerp(.47F, -1, state.helperTint);
	}

	@Override
	public void extractRenderState(DryWindSpirit spirit, State state, float partialTick) {
		super.extractRenderState(spirit, state, partialTick);
		state.master = spirit.masterId().getPath();
		state.summoned = spirit.summoned();
		state.helperTint = spirit.helperTint();
		state.phase = spirit.phase();
		state.secondPhase = spirit.secondPhase();
		state.attack = spirit.attack();
		state.duration = Math.max(1, spirit.phaseDuration());
		state.elapsed = Math.max(0, spirit.level().getGameTime() - spirit.phaseStarted() + partialTick);
	}
}
