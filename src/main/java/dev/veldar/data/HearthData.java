package dev.veldar.data;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.google.common.collect.LinkedHashMultimap;
import com.google.common.collect.SetMultimap;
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
 * World data veldar:hearth: the common Hearth and each player’s personal Hearths. The rules that change it are in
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

	private final Map<GlobalPos, PersonalAnchor.Binding> personal = new LinkedHashMap<>();
	private final SetMultimap<UUID, GlobalPos> ownedPoints = LinkedHashMultimap.create();
	private Optional<GlobalPos> point = Optional.empty();
	private Optional<Grant> keeper = Optional.empty();

	public HearthData() {
	}

	private HearthData(Optional<GlobalPos> point, Optional<Grant> keeper, List<PersonalAnchor.Binding> hearths) {
		for (var hearth : hearths) put(hearth);
		this.point = point;
		this.keeper = keeper;
	}

	public static HearthData get(MinecraftServer server) {
		return server.getDataStorage().computeIfAbsent(TYPE);
	}

	public List<PersonalAnchor.Binding> personal(UUID owner) {
		return ownedPoints.get(owner).stream().map(personal::get).toList();
	}

	public Optional<PersonalAnchor.Binding> onlyPersonal(UUID owner) {
		var points = ownedPoints.get(owner);
		return points.size() == 1 ? at(points.iterator().next()) : Optional.empty();
	}

	public Optional<PersonalAnchor.Binding> at(GlobalPos pos) {
		return Optional.ofNullable(personal.get(pos));
	}

	public void register(PersonalAnchor.Binding binding) {
		put(binding);
		setDirty();
	}

	public void forget(GlobalPos point) {
		var previous = personal.remove(point);
		if (previous == null) return;
		ownedPoints.remove(previous.owner(), point);
		setDirty();
	}

	private void put(PersonalAnchor.Binding binding) {
		var previous = personal.put(binding.point(), binding);
		if (previous != null && !previous.owner().equals(binding.owner())) ownedPoints.remove(previous.owner(), binding.point());
		ownedPoints.put(binding.owner(), binding.point());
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
