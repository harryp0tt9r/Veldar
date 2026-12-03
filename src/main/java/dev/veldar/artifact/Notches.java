package dev.veldar.artifact;

import java.util.ArrayList;
import java.util.List;

import com.mojang.serialization.Codec;

import io.netty.buffer.ByteBuf;

import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

import dev.veldar.Veldar;

// «Зарубки» of a stack (component veldar:notches), oldest first. Additive-only format, may sit on non-artifacts.
public record Notches(List<Notch> entries) {
	public static final int MAX_ENTRIES = 16;
	public static final Notches EMPTY = new Notches(List.of());

	public static final Codec<Notches> CODEC = Codec.list(Notch.CODEC, 0, MAX_ENTRIES)
		.xmap(Notches::new, Notches::entries);

	public static final StreamCodec<ByteBuf, Notches> STREAM_CODEC = Notch.STREAM_CODEC
		.apply(ByteBufCodecs.list(MAX_ENTRIES))
		.map(Notches::new, Notches::entries);

	public Notches {
		entries = List.copyOf(entries);
	}

	public boolean isEmpty() {
		return entries.isEmpty();
	}

	public int size() {
		return entries.size();
	}

	/**
	 * Appends a notch. When full, the oldest unpinned entry makes room; when all entries are pinned the notch is
	 * refused and this same instance is returned.
	 */
	public Notches add(Notch notch) {
		List<Notch> next = new ArrayList<>(entries);
		if (next.size() >= MAX_ENTRIES) {
			int victim = -1;
			for (int i = 0; i < next.size(); i++) {
				if (!next.get(i).pinned()) {
					victim = i;
					break;
				}
			}
			if (victim < 0) {
				Veldar.LOGGER.warn("[Veldar] все {} зарубок закреплены, новая не записана: {}", MAX_ENTRIES, notch.kind());
				return this;
			}
			next.remove(victim);
		}
		next.add(notch);
		return new Notches(next);
	}
}
