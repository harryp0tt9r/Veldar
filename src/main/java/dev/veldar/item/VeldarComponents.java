package dev.veldar.item;

import java.util.Map;

import com.mojang.serialization.Codec;

import net.minecraft.network.RegistryFriendlyByteBuf;

import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Unit;

import dev.veldar.Veldar;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.ArtifactMemory;
import dev.veldar.artifact.Notches;
import dev.veldar.artifact.OpalData;
import dev.veldar.drought.Census;

/** Veldar item components. Changes to these components do not replay the re-equip animation. */
public final class VeldarComponents {
	public static final DataComponentType<ArtifactData> ARTIFACT = register("artifact", ArtifactData.CODEC, ArtifactData.STREAM_CODEC);
	public static final DataComponentType<ArtifactMemory> MEMORY = register("memory", ArtifactMemory.CODEC, ArtifactMemory.STREAM_CODEC);
	public static final DataComponentType<Notches> NOTCHES = register("notches", Notches.CODEC, Notches.STREAM_CODEC);

	public static final DataComponentType<OpalData> OPAL = register("opal", OpalData.CODEC, OpalData.STREAM_CODEC);

	public static final DataComponentType<Unit> CRYSTAL_CHARGED = register("crystal_charged", Unit.CODEC, StreamCodec.unit(Unit.INSTANCE));

	public static final DataComponentType<dev.veldar.channel.PersonalAnchor.Binding> PERSONAL_ANCHOR = register("personal_anchor",
		dev.veldar.channel.PersonalAnchor.Binding.CODEC, dev.veldar.channel.PersonalAnchor.Binding.STREAM_CODEC);

	public static final DataComponentType<Map<Identifier, Integer>> CENSUS = register("census", Census.CODEC, Census.STREAM_CODEC);

	private VeldarComponents() {
	}

	private static <T> DataComponentType<T> register(String path, Codec<T> codec, StreamCodec<? super RegistryFriendlyByteBuf, T> streamCodec) {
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
