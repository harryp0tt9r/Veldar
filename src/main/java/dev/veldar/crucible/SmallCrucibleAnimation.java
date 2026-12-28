package dev.veldar.crucible;

import java.util.List;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.BlockPos;

/** Initial state for client-side interpolation. Sent only when a rite starts or stops. */
public record SmallCrucibleAnimation(long startTick, int duration, List<BlockPos> offerings, int offeringIndex,
		boolean large, List<Integer> colors, int stability, boolean promotion) {
	public static final int DEFAULT_COLOR = 0x68B0A3;
	public static final double ACTIVATION_END = .15;
	public static final double ABSORPTION_END = .75;
	public static final double TRANSFORMATION_END = .95;
	public static final double PROMOTION_ABSORPTION_END = .5;
	public static final double PROMOTION_RISE_START = .75;

	static final String KEY = "small_animation";
	static final Codec<SmallCrucibleAnimation> CODEC = RecordCodecBuilder.create(i -> i.group(
		Codec.LONG.fieldOf("start").forGetter(SmallCrucibleAnimation::startTick),
		Codec.intRange(1, Integer.MAX_VALUE).fieldOf("duration").forGetter(SmallCrucibleAnimation::duration),
		BlockPos.CODEC.listOf().fieldOf("offerings").forGetter(SmallCrucibleAnimation::offerings),
		Codec.INT.fieldOf("index").forGetter(SmallCrucibleAnimation::offeringIndex),
		Codec.BOOL.optionalFieldOf("large", false).forGetter(SmallCrucibleAnimation::large),
		Codec.intRange(0, 0xFFFFFF).listOf().optionalFieldOf("colors", List.of()).forGetter(SmallCrucibleAnimation::colors),
		Codec.intRange(0, 100).optionalFieldOf("stability", 100).forGetter(SmallCrucibleAnimation::stability),
		Codec.BOOL.optionalFieldOf("promotion", false).forGetter(SmallCrucibleAnimation::promotion)
	).apply(i, SmallCrucibleAnimation::new));

	public SmallCrucibleAnimation(long startTick, int duration, List<BlockPos> offerings, int offeringIndex) {
		this(startTick, duration, offerings, offeringIndex, false, List.of(), 100, false);
	}

	public SmallCrucibleAnimation(long startTick, int duration, List<BlockPos> offerings, int offeringIndex,
			boolean large, List<Integer> colors, int stability) {
		this(startTick, duration, offerings, offeringIndex, large, colors, stability, false);
	}

	public SmallCrucibleAnimation {
		offerings = List.copyOf(offerings);
		colors = List.copyOf(colors);
	}

	public int offeringColor(int index) {
		return index >= 0 && index < colors.size() ? colors.get(index) : DEFAULT_COLOR;
	}

	public double progress(long gameTime, float partialTick) {
		return Math.clamp(((gameTime - startTick) + (double) partialTick) / duration, 0, 1);
	}

	/** Reuse the craft effects with the promotion's earlier offering window and separate Ether phase. */
	public double effectsProgress(double progress) {
		if (!promotion) return progress;
		if (progress < PROMOTION_ABSORPTION_END) {
			return ACTIVATION_END + (ABSORPTION_END - ACTIVATION_END) * (progress / PROMOTION_ABSORPTION_END);
		}
		double rise = Math.max(0, progress - PROMOTION_RISE_START) / (1 - PROMOTION_RISE_START);
		return ABSORPTION_END + (1 - ABSORPTION_END) * rise;
	}

	public static double promotionOfferingBoundary(int index, int count) {
		return PROMOTION_ABSORPTION_END * index / count;
	}

	public static double offeringBoundary(int index, int count) {
		return ACTIVATION_END + (ABSORPTION_END - ACTIVATION_END) * index / count;
	}
}
