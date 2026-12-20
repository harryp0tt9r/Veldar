package dev.veldar.fx;

import java.util.Locale;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.fabricmc.fabric.api.particle.v1.FabricParticleTypes;
import net.minecraft.core.Registry;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

import dev.veldar.Veldar;

/** One sprite set per silhouette. Only tint and size travel with each emission. */
public record Mote(Shape shape, int rgb, float scale) implements ParticleOptions {
	public enum Shape {
		FACET, STAR, LINK, THORN, FEATHER, CHIP, CINDER, ASH, SMOKE, WISP, INK, SPARK, SEAL, ETHER_BOLT(true), ETHER_TRAIL;

		private final ParticleType<Mote> type;

		Shape() {
			this(false);
		}

		Shape(boolean alwaysVisible) {
			type = FabricParticleTypes.complex(alwaysVisible,
				RecordCodecBuilder.mapCodec(instance -> instance.group(
					Codec.intRange(0, 0xffffff).fieldOf("rgb").forGetter(Mote::rgb),
					Codec.floatRange(.1F, 4F).fieldOf("scale").forGetter(Mote::scale)
				).apply(instance, this::of)),
				StreamCodec.composite(ByteBufCodecs.INT, Mote::rgb, ByteBufCodecs.FLOAT, Mote::scale, this::of));
		}

		public Mote of(int rgb, float scale) {
			return new Mote(this, rgb & 0xffffff, Math.clamp(scale, .1F, 4F));
		}

		public ParticleType<Mote> type() {
			return type;
		}
	}

	public static final Mote GLINT = Shape.STAR.of(0xfff2d6, 1.05F);
	public static final Mote ARC = Shape.SPARK.of(0xffcf87, 1.25F);
	public static final Mote SOUL = Shape.WISP.of(0x92dfc7, 1.25F);
	public static final Mote DRAIN = Shape.INK.of(0x9881ae, 1.35F);
	public static final Mote FLAKE = Shape.ASH.of(0xbba895, .85F);
	public static final Mote SMOKE = Shape.SMOKE.of(0x776961, 1.3F);
	public static final Mote HAZE = Shape.SMOKE.of(0xb79272, .8F);

	public static void register() {
		for (Shape shape : Shape.values()) {
			Registry.register(BuiltInRegistries.PARTICLE_TYPE, Veldar.id(shape.name().toLowerCase(Locale.ROOT)), shape.type);
		}
	}

	@Override
	public ParticleType<Mote> getType() {
		return shape.type;
	}
}
