package dev.veldar.recall;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import dev.veldar.Veldar;

final class RecallNames extends SavedData {
	private record Name(RecallSelection.Key key, String value) {
		static final Codec<Name> CODEC = RecordCodecBuilder.create(i -> i.group(
			RecallSelection.Key.CODEC.fieldOf("key").forGetter(Name::key),
			Codec.STRING.fieldOf("name").forGetter(Name::value)
		).apply(i, Name::new));
	}

	private static final Codec<RecallNames> CODEC = RecordCodecBuilder.create(i -> i.group(
		Name.CODEC.listOf().optionalFieldOf("names", List.of()).forGetter(RecallNames::entries)
	).apply(i, RecallNames::new));

	private static final SavedDataType<RecallNames> TYPE =
		new SavedDataType<>(Veldar.id("recall_names"), () -> new RecallNames(List.of()), CODEC, null);

	private final Map<RecallSelection.Key, String> names = new LinkedHashMap<>();

	private RecallNames(List<Name> entries) {
		for (Name entry : entries) names.put(entry.key(), entry.value());
	}

	private List<Name> entries() {
		return names.entrySet().stream().map(entry -> new Name(entry.getKey(), entry.getValue())).toList();
	}

	static RecallNames get(MinecraftServer server) {
		return server.getDataStorage().computeIfAbsent(TYPE);
	}

	@Nullable String name(RecallSelection.Key key) {
		return names.get(key);
	}

	void set(RecallSelection.Key key, String name) {
		if (!name.equals(names.put(key, name))) setDirty();
	}
}
