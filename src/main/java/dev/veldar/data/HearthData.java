package dev.veldar.data;

import java.util.Optional;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.GlobalPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import dev.veldar.Veldar;
import dev.veldar.artifact.Grant;

/**
 * World data veldar:hearth: where the one lit Последний Очаг stands and who keeps it. The rules that change it are in
 * HearthService (0.1.13).
 */
public final class HearthData extends SavedData {
	public static final Codec<HearthData> CODEC = RecordCodecBuilder.create(i -> i.group(
		GlobalPos.CODEC.optionalFieldOf("point").forGetter(HearthData::point),
		Grant.CODEC.optionalFieldOf("keeper").forGetter(HearthData::keeper)
	).apply(i, HearthData::new));

	public static final SavedDataType<HearthData> TYPE = new SavedDataType<>(Veldar.id("hearth"), HearthData::new, CODEC, null);

	private Optional<GlobalPos> point = Optional.empty();
	private Optional<Grant> keeper = Optional.empty();

	public HearthData() {
	}

	private HearthData(Optional<GlobalPos> point, Optional<Grant> keeper) {
		this.point = point;
		this.keeper = keeper;
	}

	public static HearthData get(MinecraftServer server) {
		return server.getDataStorage().computeIfAbsent(TYPE);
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
