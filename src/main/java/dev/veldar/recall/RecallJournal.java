package dev.veldar.recall;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.UUID;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;

import dev.veldar.Veldar;

/** Write-ahead escrow. Its full snapshot survives either order of the normal world and player saves. */
final class RecallJournal {
	record Move(UUID transaction, UUID owner, Identifier master, UUID instance, RecallSource.Address source, List<Integer> sourcePath,
			int targetSlot, ItemStack stack, Optional<UUID> batch) {
		Move(UUID transaction, UUID owner, Identifier master, UUID instance, RecallSource.Address source, List<Integer> sourcePath,
				int targetSlot, ItemStack stack) {
			this(transaction, owner, master, instance, source, sourcePath, targetSlot, stack, Optional.empty());
		}

		UUID batchId() {
			return batch.orElse(transaction);
		}

		static final Codec<Move> CODEC = RecordCodecBuilder.create(i -> i.group(
			UUIDUtil.CODEC.fieldOf("transaction").forGetter(Move::transaction),
			UUIDUtil.CODEC.fieldOf("owner").forGetter(Move::owner),
			Identifier.CODEC.fieldOf("master").forGetter(Move::master),
			UUIDUtil.CODEC.fieldOf("instance").forGetter(Move::instance),
			RecallSource.Address.CODEC.fieldOf("source").forGetter(Move::source),
			Codec.INT.listOf().optionalFieldOf("source_path", List.of()).forGetter(Move::sourcePath),
			Codec.INT.fieldOf("target_slot").forGetter(Move::targetSlot),
			ItemStack.CODEC.fieldOf("stack").forGetter(Move::stack),
			UUIDUtil.CODEC.optionalFieldOf("batch").forGetter(Move::batch)
		).apply(i, Move::new));
	}

	private final MinecraftServer server;
	private final Path path;
	private List<Move> entries = List.of();
	private boolean available = true;

	RecallJournal(MinecraftServer server) {
		this.server = server;
		path = server.getWorldPath(LevelResource.ROOT).resolve("veldar-recall.nbt");
		if (!Files.exists(path)) return;
		try {
			CompoundTag nbt = NbtIo.readCompressed(path, NbtAccounter.create(32L << 20));
			entries = nbt.read("pending", Move.CODEC.listOf(), server.registryAccess().createSerializationContext(NbtOps.INSTANCE))
				.map(List::copyOf).orElseThrow(() -> new IOException("invalid escrow records"));
		} catch (IOException | RuntimeException error) {
			available = false;
			Veldar.LOGGER.error("[Veldar] не удалось прочитать журнал Призыва {}", path, error);
		}
	}

	List<Move> entries() {
		return entries;
	}

	boolean available() {
		return available;
	}

	boolean prepare(Move move) {
		return prepare(List.of(move));
	}

	boolean prepare(List<Move> moves) {
		List<Move> next = new ArrayList<>(entries);
		next.addAll(moves);
		return write(next);
	}

	boolean complete(Move move) {
		return complete(List.of(move));
	}

	boolean complete(List<Move> moves) {
		Set<UUID> confirmed = moves.stream().map(Move::transaction).collect(Collectors.toSet());
		return write(entries.stream().filter(entry -> !confirmed.contains(entry.transaction())).toList());
	}

	private boolean write(List<Move> next) {
		if (!available) return false;
		try {
			CompoundTag nbt = new CompoundTag();
			nbt.store("pending", Move.CODEC.listOf(), server.registryAccess().createSerializationContext(NbtOps.INSTANCE), next);
			Path directory = path.toAbsolutePath().getParent();
			Path temp = Files.createTempFile(directory, "veldar-recall-", ".tmp");
			try {
				NbtIo.writeCompressed(nbt, temp);
				try (FileChannel file = FileChannel.open(temp, StandardOpenOption.WRITE)) {
					file.force(true);
				}
				Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
				entries = List.copyOf(next);
				syncDirectory(directory);
				return true;
			} finally {
				Files.deleteIfExists(temp);
			}
		} catch (IOException | RuntimeException error) {
			available = false;
			Veldar.LOGGER.error("[Veldar] не удалось обновить журнал Призыва {}", path, error);
			return false;
		}
	}

	private static void syncDirectory(Path directory) {
		try (FileChannel channel = FileChannel.open(directory, StandardOpenOption.READ)) {
			channel.force(true);
		} catch (IOException | UnsupportedOperationException error) {
			// Publication succeeded. Some filesystem providers do not offer a directory channel.
			Veldar.LOGGER.debug("[Veldar] не удалось синхронизировать каталог журнала Призыва {}", directory, error);
		}
	}
}
