package dev.veldar.crucible;

import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;

import net.minecraft.world.level.storage.ValueInput;

final class CrucibleCodecs {
	private CrucibleCodecs() {
	}

	static <T> T readOrDefault(ValueInput input, String key, Codec<T> codec, T defaultValue) {
		if (!input.contains(key)) return defaultValue;
		return input.read(key, strict(codec)).orElseThrow();
	}

	static <T> Codec<T> strict(Codec<T> codec) {
		return new Codec<>() {
			@Override
			public <S> DataResult<Pair<T, S>> decode(DynamicOps<S> ops, S input) {
				DataResult<Pair<T, S>> decoded = codec.decode(ops, input);
				if (decoded.error().isEmpty()) return decoded;
				String message = decoded.error().orElseThrow().message();
				return DataResult.error(() -> message);
			}

			@Override
			public <S> DataResult<S> encode(T value, DynamicOps<S> ops, S prefix) {
				return codec.encode(value, ops, prefix);
			}
		};
	}
}
