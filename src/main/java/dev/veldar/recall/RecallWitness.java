package dev.veldar.recall;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.storage.RegionFile;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.storage.LevelResource;

import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;

import eu.pb4.graves.grave.GraveManager;

import dev.veldar.Veldar;

/** Proof of withdrawal is written alongside the old backing store, never inferred from an empty slot. */
final class RecallWitness {
	private static final Identifier WITHDRAWAL_ID = Veldar.id("recall_withdrawals");
	private static final String ATTACHMENTS = "fabric:attachments";
	private static final String MARKER_TAG = "veldar.recall.withdrawal";
	private static final AttachmentType<List<UUID>> WITHDRAWALS = AttachmentRegistry.create(WITHDRAWAL_ID,
		builder -> builder.persistent(UUIDUtil.CODEC.listOf()).copyOnDeath());

	private RecallWitness() {
	}

	static boolean record(ServerLevel level, RecallJournal.Move move) {
		var address = move.source();
		UUID transaction = move.transaction();
		UUID player = address.playerFile().orElse(null);
		if (player != null) {
			var holder = level.getServer().getPlayerList().getPlayer(player);
			if (holder == null) return false;
			add(holder, transaction);
			return true;
		}
		switch (address.kind()) {
			case GRAVE -> {
				GraveManager manager = GraveManager.INSTANCE;
				if (manager == null) return false;
				manager.recordRecallWithdrawal(transaction);
				return true;
			}
			case BLOCK, POT, CRUCIBLE -> {
				LevelChunk chunk = chunk(level, address.point().pos());
				if (chunk == null) return false;
				add(chunk, transaction);
				chunk.markUnsaved();
				return true;
			}
			case ENTITY, EQUIPMENT -> {
				BlockPos pos = address.point().pos();
				if (chunk(level, pos) == null) return false;
				// The root vehicle and the transaction marker are in the same entity region record.
				Marker marker = new Marker(EntityTypes.MARKER, level);
				marker.setUUID(transaction);
				marker.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
				marker.addTag(MARKER_TAG);
				return level.addFreshEntity(marker);
			}
		}
		return false;
	}

	private static void add(AttachmentTarget target, UUID transaction) {
		List<UUID> old = target.getAttachedOrElse(WITHDRAWALS, List.of());
		if (old.contains(transaction)) return;
		List<UUID> next = new ArrayList<>(old);
		next.add(transaction);
		target.setAttached(WITHDRAWALS, List.copyOf(next));
	}

	private static void forget(AttachmentTarget target, UUID transaction) {
		List<UUID> old = target.getAttached(WITHDRAWALS);
		if (old == null || !old.contains(transaction)) return;
		List<UUID> next = old.stream().filter(id -> !id.equals(transaction)).toList();
		if (next.isEmpty()) target.removeAttached(WITHDRAWALS);
		else target.setAttached(WITHDRAWALS, next);
	}

	static void forget(MinecraftServer server, RecallJournal.Move move) {
		var address = move.source();
		ServerLevel level = server.getLevel(address.point().dimension());
		UUID transaction = move.transaction();
		UUID player = address.playerFile().orElse(null);
		if (player != null) {
			var holder = server.getPlayerList().getPlayer(player);
			if (holder != null) forget(holder, transaction);
			return;
		}
		switch (address.kind()) {
			case GRAVE -> {
				if (GraveManager.INSTANCE != null) GraveManager.INSTANCE.forgetRecallWithdrawal(transaction);
			}
			case BLOCK, POT, CRUCIBLE -> {
				LevelChunk chunk = level == null ? null : chunk(level, address.point().pos());
				if (chunk != null) {
					forget(chunk, transaction);
					chunk.markUnsaved();
				}
			}
			case ENTITY, EQUIPMENT -> {
				if (level != null && level.getEntityInAnyDimension(transaction) instanceof Marker marker && marker.entityTags().contains(MARKER_TAG)) {
					marker.discard();
				}
			}
		}
	}

	static boolean saved(MinecraftServer server, RecallJournal.Move move) {
		var address = move.source();
		UUID transaction = move.transaction();
		try {
			UUID player = address.playerFile().orElse(null);
			if (player != null) return attachmentContains(playerData(server, player), transaction);
			return switch (address.kind()) {
				case GRAVE -> GraveManager.savedRecallWithdrawal(
					compressed(server.getWorldPath(LevelResource.ROOT).resolve("data/veldar_graves/graves.dat")).getCompoundOrEmpty("data"), transaction);
				case INVENTORY, ENDER, CURSOR, CRAFTING -> false;
				case BLOCK, POT, CRUCIBLE -> attachmentContains(region(server, address, "region"), transaction);
				case ENTITY, EQUIPMENT -> markerSaved(region(server, address, "entities"), transaction);
			};
		} catch (IOException | RuntimeException error) {
			Veldar.LOGGER.warn("[Veldar] не подтверждено сохранение источника Призыва {}", transaction, error);
			return false;
		}
	}

	static CompoundTag savedPlayerAttachment(MinecraftServer server, UUID holder, Identifier attachment) throws IOException {
		return playerData(server, holder).getCompoundOrEmpty(ATTACHMENTS).getCompoundOrEmpty(attachment.toString());
	}

	private static CompoundTag playerData(MinecraftServer server, UUID player) throws IOException {
		return compressed(server.getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(player + ".dat"));
	}

	private static CompoundTag compressed(Path file) throws IOException {
		return Files.isRegularFile(file) ? NbtIo.readCompressed(file, NbtAccounter.create(32L << 20)) : new CompoundTag();
	}

	private static boolean attachmentContains(CompoundTag data, UUID transaction) {
		return data.getCompoundOrEmpty(ATTACHMENTS).read(WITHDRAWAL_ID.toString(), UUIDUtil.CODEC.listOf()).orElseGet(List::of)
			.contains(transaction);
	}

	private static boolean markerSaved(CompoundTag chunk, UUID transaction) {
		for (var entry : chunk.getListOrEmpty("Entities")) {
			if (!(entry instanceof CompoundTag entity) || !entity.getStringOr("id", "").equals("minecraft:marker")
				|| entity.read("UUID", UUIDUtil.CODEC).filter(transaction::equals).isEmpty()) continue;
			return entity.read("Tags", com.mojang.serialization.Codec.STRING.listOf()).orElseGet(List::of).contains(MARKER_TAG);
		}
		return false;
	}

	private static CompoundTag region(MinecraftServer server, RecallSource.Address address, String type) throws IOException {
		var dimension = address.point().dimension();
		BlockPos pos = address.point().pos();
		ChunkPos chunk = new ChunkPos(pos.getX() >> 4, pos.getZ() >> 4);
		Path directory = DimensionType.getStorageFolder(dimension, server.getWorldPath(LevelResource.ROOT)).resolve(type);
		Path file = directory.resolve("r." + chunk.getRegionX() + "." + chunk.getRegionZ() + ".mca");
		if (!Files.isRegularFile(file)) return new CompoundTag();
		var info = new RegionStorageInfo("veldar-recall", dimension, type);
		try (RegionFile region = new RegionFile(info, file, directory, false); var stream = region.getChunkDataInputStream(chunk)) {
			return stream == null ? new CompoundTag() : NbtIo.read(stream, NbtAccounter.create(32L << 20));
		}
	}

	private static @Nullable LevelChunk chunk(ServerLevel level, BlockPos pos) {
		return level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
	}
}
