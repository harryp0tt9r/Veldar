package dev.veldar.crucible;

import net.minecraft.world.phys.Vec3;

public final class PedestalRenderProbe {
	private PedestalRenderProbe() {}

	public static Vec3 itemAnchor(PedestalRenderer.State state) {
		return state.itemAnchor;
	}

	public static float itemScale(PedestalRenderer.State state) {
		return state.itemScale;
	}
}
