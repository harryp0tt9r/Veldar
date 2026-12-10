package dev.veldar.item;

import com.mojang.serialization.Codec;

import io.netty.buffer.ByteBuf;

import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.util.Unit;

import dev.veldar.Veldar;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.ArtifactMemory;
import dev.veldar.artifact.Notches;

/** Veldar item components. Changes to these components do not replay the re-equip animation. */
public final class VeldarComponents {
	public static final DataComponentType<ArtifactData> ARTIFACT = register("artifact", ArtifactData.CODEC, ArtifactData.STREAM_CODEC);
	public static final DataComponentType<ArtifactMemory> MEMORY = register("memory", ArtifactMemory.CODEC, ArtifactMemory.STREAM_CODEC);
	public static final DataComponentType<Notches> NOTCHES = register("notches", Notches.CODEC, Notches.STREAM_CODEC);

	public static final DataComponentType<Unit> CRYSTAL_CHARGED = register("crystal_charged", Unit.CODEC, StreamCodec.unit(Unit.INSTANCE));

	private VeldarComponents() {
	}

	private static <T> DataComponentType<T> register(String path, Codec<T> codec, StreamCodec<ByteBuf, T> streamCodec) {
		return Registry.register(BuiltInRegistries.DATA_COMPONENT_TYPE, Veldar.id(path), DataComponentType.<T>builder()
			.persistent(codec)
			.networkSynchronized(streamCodec)
			.ignoreSwapAnimation()
			.build());
	}

	// Loads the class, registering the components
	public static void init() {
	}
}
