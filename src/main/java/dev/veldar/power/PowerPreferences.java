package dev.veldar.power;

import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import io.netty.buffer.ByteBuf;

/** One optional preferred source per native power key. An absent key uses the automatic walk. */
public record PowerPreferences(Map<PowerKey, Choice> choices) {
	public static final PowerPreferences EMPTY = new PowerPreferences(Map.of());
	public static final Codec<PowerPreferences> CODEC = Codec.unboundedMap(PowerKey.CODEC, Choice.CODEC)
		.xmap(PowerPreferences::new, PowerPreferences::choices);

	public record Choice(UUID instance, Identifier power) {
		public static final Codec<Choice> CODEC = RecordCodecBuilder.create(i -> i.group(
			UUIDUtil.CODEC.fieldOf("instance").forGetter(Choice::instance),
			Identifier.CODEC.fieldOf("power").forGetter(Choice::power)
		).apply(i, Choice::new));
		public static final StreamCodec<ByteBuf, Choice> STREAM_CODEC = StreamCodec.composite(
			UUIDUtil.STREAM_CODEC, Choice::instance,
			Identifier.STREAM_CODEC, Choice::power,
			Choice::new);

		public boolean matches(LoadoutEntry entry) {
			return instance.equals(entry.instance()) && power.equals(entry.power().id());
		}
	}

	public PowerPreferences {
		Map<PowerKey, Choice> dispatched = new EnumMap<>(PowerKey.class);
		choices.forEach((key, choice) -> {
			if (key.dispatched()) dispatched.put(key, choice);
		});
		choices = Map.copyOf(dispatched);
	}

	public PowerPreferences with(PowerKey key, Optional<Choice> choice) {
		Map<PowerKey, Choice> next = new EnumMap<>(PowerKey.class);
		next.putAll(choices);
		if (choice.isPresent()) next.put(key, choice.get());
		else next.remove(key);
		return new PowerPreferences(next);
	}
}
