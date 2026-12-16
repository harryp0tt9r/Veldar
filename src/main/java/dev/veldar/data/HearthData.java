package dev.veldar.data;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.GlobalPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import dev.veldar.Veldar;
import dev.veldar.artifact.Grant;
import dev.veldar.channel.PersonalAnchor;

/**
 * World data veldar:hearth: the common Hearth and the optional second Hearth of each keeper. The rules that change it are in
 * HearthService (0.1.13).
 */
public final class HearthData extends SavedData {
	public static final Codec<HearthData> CODEC = RecordCodecBuilder.create(i -> i.group(
		GlobalPos.CODEC.optionalFieldOf("point").forGetter(HearthData::point),
		Grant.CODEC.optionalFieldOf("keeper").forGetter(HearthData::keeper),
		PersonalAnchor.Binding.CODEC.listOf().optionalFieldOf("personal_hearths", List.of())
			.forGetter(data -> List.copyOf(data.personal.values()))
	).apply(i, HearthData::new));

	public static final SavedDataType<HearthData> TYPE = new SavedDataType<>(Veldar.id("hearth"), HearthData::new, CODEC, null);

	private final Map<UUID, PersonalAnchor.Binding> personal = new HashMap<>();
	private Optional<GlobalPos> point = Optional.empty();
	private Optional<Grant> keeper = Optional.empty();

	public HearthData() {
	}

	private HearthData(Optional<GlobalPos> point, Optional<Grant> keeper, List<PersonalAnchor.Binding> hearths) {
		for (var hearth : hearths) personal.put(hearth.owner(), hearth);
		this.point = point;
		this.keeper = keeper;
	}

	public static HearthData get(MinecraftServer server) {
		return server.getDataStorage().computeIfAbsent(TYPE);
	}

	public Optional<PersonalAnchor.Binding> personal(UUID owner) {
		return Optional.ofNullable(personal.get(owner));
	}

	public Optional<PersonalAnchor.Binding> at(GlobalPos pos) {
		return personal.values().stream().filter(binding -> binding.point().equals(pos)).findFirst();
	}

	public void register(PersonalAnchor.Binding binding) {
		personal.put(binding.owner(), binding);
		setDirty();
	}

	public void forget(UUID owner) {
		if (personal.remove(owner) != null) setDirty();
	}

	public Optional<GlobalPos> point() {
		return point;
	}

	public Optional<Grant> keeper() {
		return keeper;
	}

	public void set(GlobalPos point, Grant keeper) {
		this.point = Optional.of(point);
		this.keeper = Optional.of(keeper);
		setDirty();
	}

	public void clear() {
		point = Optional.empty();
		keeper = Optional.empty();
		setDirty();
	}

	// Puts back what a test saved before its mutation, in the same step (R10)
	public void restore(Optional<GlobalPos> point, Optional<Grant> keeper) {
		this.point = point;
		this.keeper = keeper;
		setDirty();
	}
}
