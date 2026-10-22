package dev.veldar.item;

import com.mojang.serialization.Codec;

import io.netty.buffer.ByteBuf;

import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.codec.StreamCodec;

import dev.veldar.Veldar;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.ArtifactMemory;
import dev.veldar.artifact.Notches;

/**
 * The three item components of an artifact instance. All ignore the swap animation, so a change on a held stack does
 * not replay the re-equip bob.
 */
public final class VeldarComponents {
	public static final DataComponentType<ArtifactData> ARTIFACT = register("artifact", ArtifactData.CODEC, ArtifactData.STREAM_CODEC);
	public static final DataComponentType<ArtifactMemory> MEMORY = register("memory", ArtifactMemory.CODEC, ArtifactMemory.STREAM_CODEC);
	public static final DataComponentType<Notches> NOTCHES = register("notches", Notches.CODEC, Notches.STREAM_CODEC);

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
