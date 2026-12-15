package dev.veldar.crucible;

import static dev.veldar.crucible.SmallCrucibleAnimation.ABSORPTION_END;
import static dev.veldar.crucible.SmallCrucibleAnimation.ACTIVATION_END;

import net.minecraft.world.phys.Vec3;

/** Block-local anchors shared by the rendered items, ritual effects and the item strike. */
public final class CrucibleItemPose {
	public static final double CENTER_Y = 1.21;
	public static final double PEDESTAL_Y = 1.18;

	private CrucibleItemPose() {
	}

	/** Negative progress selects the idle or legacy rite pose. */
	public static Vec3 center(double progress, int legacyRise) {
		return new Vec3(0.5, CENTER_Y + centerRise(progress, legacyRise), 0.5);
	}

	public static float centerRise(double progress, int legacyRise) {
		if (progress < 0) return legacyRise / 40.0F;
		double transform = Math.clamp((progress - ABSORPTION_END) / (1 - ABSORPTION_END), 0, 1);
		return (float) (0.32 * ease(progress / ACTIVATION_END) + 0.06 * transform);
	}

	public static float centerYaw(double progress) {
		return (float) (360 * ease((progress - ABSORPTION_END) / (1 - ABSORPTION_END)));
	}

	public static Vec3 pedestal(double progress, int index, int count) {
		double rise = index < 0 || count == 0 ? 0 : 0.25 * ease(offeringTime(progress, index, count) / 0.30);
		return new Vec3(0.5, PEDESTAL_Y + rise, 0.5);
	}

	public static double offeringTime(double progress, int index, int count) {
		return (progress - ACTIVATION_END) / (ABSORPTION_END - ACTIVATION_END) * count - index;
	}

	public static double ease(double fraction) {
		double t = Math.clamp(fraction, 0, 1);
		return t * t * (3 - 2 * t);
	}
}
