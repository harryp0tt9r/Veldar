package dev.veldar.sensitive;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import dev.veldar.Veldar;
import net.minecraft.core.UUIDUtil;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

final class SensitivePopulation extends SavedData {
	static final int CAP = 32;
	// Unloaded mobs hold their slots for five played minutes. Older ones must claim a slot on return.
	static final long RESERVATION = 5 * 60 * 20;
	private record Entry(UUID id, long until) {
		private static final Codec<Entry> CODEC = RecordCodecBuilder.create(i -> i.group(
			UUIDUtil.CODEC.fieldOf("uuid").forGetter(Entry::id),
			Codec.LONG.fieldOf("until").forGetter(Entry::until)
		).apply(i, Entry::new));
	}

	static final Codec<SensitivePopulation> CODEC = Entry.CODEC.listOf().xmap(SensitivePopulation::new,
		data -> data.slots.entrySet().stream().map(entry -> new Entry(entry.getKey(), entry.getValue())).toList());
	private static final SavedDataType<SensitivePopulation> TYPE = new SavedDataType<>(
		Veldar.id("sensitive_population"), SensitivePopulation::new, CODEC, null);

	private final Map<UUID, Long> slots = new HashMap<>();
	private final Set<UUID> loaded = new HashSet<>();
	private final List<SensitiveMob> returning = new ArrayList<>();

	SensitivePopulation() {
		this(List.of());
	}

	private SensitivePopulation(List<Entry> entries) {
		for (Entry entry : entries) slots.put(entry.id(), entry.until());
	}

	static SensitivePopulation get(ServerLevel level) {
		return level.getServer().getDataStorage().computeIfAbsent(TYPE);
	}

	boolean hasRoom(long now) {
		if (slots.entrySet().removeIf(entry -> entry.getValue() <= now && !loaded.contains(entry.getKey()))) setDirty();
		return slots.size() < CAP;
	}

	boolean admit(UUID id, long now) {
		boolean room = hasRoom(now);
		if (!room && !slots.containsKey(id)) return false;
		loaded.add(id);
		slots.put(id, now + RESERVATION);
		setDirty();
		return true;
	}

	void unload(UUID id, long now, boolean destroyed) {
		loaded.remove(id);
		if (destroyed) {
			if (slots.remove(id) != null) setDirty();
		} else if (slots.containsKey(id)) {
			slots.put(id, now + RESERVATION);
			setDirty();
		}
	}

	void onLoad(SensitiveMob mob, long now) {
		if (!persists(mob) && !admit(mob.getUUID(), now)) returning.add(mob);
	}

	void reconcile(long now, boolean renew) {
		// Entity load callbacks run while Minecraft installs entities in its indexes.
		for (SensitiveMob mob : returning) {
			if (mob.isAlive() && !persists(mob) && !admit(mob.getUUID(), now)) mob.discard();
		}
		returning.clear();
		if (renew && !loaded.isEmpty()) {
			for (UUID id : loaded) slots.put(id, now + RESERVATION);
			setDirty();
		}
	}

	void releasePersistentSlot(SensitiveMob mob, long now) {
		if (persists(mob)) unload(mob.getUUID(), now, true);
	}

	static boolean persists(SensitiveMob mob) {
		return mob.isPersistenceRequired() || mob.hasCustomName();
	}
}
