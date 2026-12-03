package dev.veldar.artifact;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;

import io.netty.buffer.ByteBuf;

import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ExtraCodecs;

/**
 * Memory counters of an artifact (component veldar:memory). Keys are plain strings so a counter written by a later
 * version survives an older reader. The format is additive-only forever: it can sit on stacks without veldar:artifact.
 */
public record ArtifactMemory(Map<String, Integer> counters) {
	public static final int MAX_KEY = 32, MAX_COUNTERS = 16;
	public static final ArtifactMemory EMPTY = new ArtifactMemory(Map.of());

	// Path characters only, so a key is ASCII and at most 32 bytes
	public static final Codec<String> KEY = Codec.string(1, MAX_KEY).validate(s -> Identifier.isValidPath(s)
		? DataResult.success(s)
		: DataResult.error(() -> "Invalid key, only [a-z0-9_./-] allowed: " + s));

	public static final Codec<ArtifactMemory> CODEC = ExtraCodecs.sizeLimitedMap(
		Codec.unboundedMap(KEY, ExtraCodecs.NON_NEGATIVE_INT), MAX_COUNTERS
	).xmap(ArtifactMemory::new, ArtifactMemory::counters);

	public static final StreamCodec<ByteBuf, ArtifactMemory> STREAM_CODEC = ByteBufCodecs.<ByteBuf, String, Integer, Map<String, Integer>>map(
		HashMap::new, ByteBufCodecs.stringUtf8(MAX_KEY), ByteBufCodecs.VAR_INT, MAX_COUNTERS
	).map(ArtifactMemory::new, ArtifactMemory::counters);

	// Sorted for a stable tooltip order; bad keys and negative values from stream input are dropped
	public ArtifactMemory {
		TreeMap<String, Integer> clean = new TreeMap<>();
		counters.forEach((key, value) -> {
			if (isValidKey(key) && value != null && value >= 0) clean.put(key, value);
		});
		counters = Collections.unmodifiableMap(clean);
	}

	public static boolean isValidKey(String key) {
		return key != null && !key.isEmpty() && key.length() <= MAX_KEY && Identifier.isValidPath(key);
	}

	public int get(String counter) {
		return counters.getOrDefault(counter, 0);
	}

	// Saturates at Integer.MAX_VALUE; a new key beyond the limit is not added
	public ArtifactMemory bump(String counter, int amount) {
		long next = Math.max(0L, (long) get(counter) + amount);
		return set(counter, (int) Math.min(Integer.MAX_VALUE, next));
	}

	public ArtifactMemory set(String counter, int value) {
		if (!isValidKey(counter)) return this;
		if (!counters.containsKey(counter) && counters.size() >= MAX_COUNTERS) return this;
		Map<String, Integer> next = new HashMap<>(counters);
		next.put(counter, Math.max(0, value));
		return new ArtifactMemory(next);
	}
}
