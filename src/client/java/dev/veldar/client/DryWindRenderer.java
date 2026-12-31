package dev.veldar.client;

import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.client.renderer.entity.layers.EyesLayer;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;

import dev.veldar.Veldar;
import dev.veldar.shrine.DryWindSpirit;

final class DryWindRenderer extends MobRenderer<DryWindSpirit, DryWindRenderer.State, DryWindModel> {
	private static final Identifier ASH = Veldar.id("textures/entity/dry_wind.png");
	private static final Identifier EMBERS = Veldar.id("textures/entity/dry_wind_embers.png");

	static final class State extends LivingEntityRenderState {
		DryWindSpirit.Phase phase;
		float elapsed;
	}

	DryWindRenderer(EntityRendererProvider.Context context) {
		super(context, new DryWindModel(), 0.39F);
		addLayer(new EyesLayer<State, DryWindModel>(this) {
			@Override
			public RenderType renderType() {
				return RenderTypes.eyes(EMBERS);
			}
		});
	}

	@Override
	public State createRenderState() {
		return new State();
	}

	@Override
	public Identifier getTextureLocation(State state) {
		return ASH;
	}

	@Override
	public void extractRenderState(DryWindSpirit spirit, State state, float partialTick) {
		super.extractRenderState(spirit, state, partialTick);
		state.phase = spirit.phase();
		state.elapsed = Math.max(0, spirit.level().getGameTime() - spirit.phaseStarted() + partialTick);
	}
}
