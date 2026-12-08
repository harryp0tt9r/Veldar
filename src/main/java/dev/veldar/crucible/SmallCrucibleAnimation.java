package dev.veldar.crucible;

import java.util.List;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.BlockPos;

/** Initial state for client-side interpolation. Sent only when a rite starts or stops. */
public record SmallCrucibleAnimation(long startTick, int duration, List<BlockPos> offerings, int offeringIndex) {
	public static final double ACTIVATION_END = .15;
	public static final double ABSORPTION_END = .75;
	public static final double TRANSFORMATION_END = .95;

	static final String KEY = "small_animation";
	static final Codec<SmallCrucibleAnimation> CODEC = RecordCodecBuilder.create(i -> i.group(
		Codec.LONG.fieldOf("start").forGetter(SmallCrucibleAnimation::startTick),
		Codec.intRange(1, Integer.MAX_VALUE).fieldOf("duration").forGetter(SmallCrucibleAnimation::duration),
		BlockPos.CODEC.listOf().fieldOf("offerings").forGetter(SmallCrucibleAnimation::offerings),
		Codec.INT.fieldOf("index").forGetter(SmallCrucibleAnimation::offeringIndex)
	).apply(i, SmallCrucibleAnimation::new));

	public SmallCrucibleAnimation {
		offerings = List.copyOf(offerings);
	}

	public double progress(long gameTime, float partialTick) {
		return Math.clamp(((gameTime - startTick) + (double) partialTick) / duration, 0, 1);
	}

	public static double offeringBoundary(int index, int count) {
		return ACTIVATION_END + (ABSORPTION_END - ACTIVATION_END) * index / count;
	}
}
