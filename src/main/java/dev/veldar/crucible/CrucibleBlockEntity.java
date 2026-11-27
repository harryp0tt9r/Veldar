package dev.veldar.crucible;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import dev.veldar.Veldar;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Artifacts;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;

public final class CrucibleBlockEntity extends BlockEntity {
	private static final Codec<Stock> STOCK_CODEC = RecordCodecBuilder.create(i -> i.group(
		UUIDUtil.CODEC.fieldOf("player").forGetter(Stock::player),
		ItemStack.OPTIONAL_CODEC.listOf().fieldOf("items").forGetter(Stock::items)
	).apply(i, Stock::new));
	private static final Codec<List<Stock>> STOCKS_CODEC = strict(STOCK_CODEC.listOf().validate(CrucibleBlockEntity::uniquePlayers));
	private static final Codec<ItemStack> ITEM_CODEC = strict(ItemStack.OPTIONAL_CODEC);
	private static final MapCodec<Persistent> PERSISTENT_CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
		ItemStack.OPTIONAL_CODEC.optionalFieldOf("item", ItemStack.EMPTY).forGetter(Persistent::item),
		STOCKS_CODEC.optionalFieldOf("stocks", List.of()).forGetter(Persistent::stocks)
	).apply(i, Persistent::new));

	private ItemStack item = ItemStack.EMPTY;
	private Map<UUID, List<ItemStack>> stocks = Map.of();
	private boolean contentsDropped;

	public CrucibleBlockEntity(BlockPos pos, BlockState state) {
		super(CrucibleBlockEntities.CRUCIBLE, pos, state);
	}

	public ItemStack getItem() {
		return item;
	}

	public ItemStack getItemForRender() {
		return item.copy();
	}

	public List<ItemStack> getStock(UUID player) {
		return stocks.getOrDefault(player, List.of()).stream().map(ItemStack::copy).toList();
	}

	public void setStock(UUID player, List<ItemStack> items) {
		List<ItemStack> copy = items.stream().filter(stack -> !stack.isEmpty()).map(ItemStack::copy).toList();
		Map<UUID, List<ItemStack>> next = new TreeMap<>(Comparator.comparing(UUID::toString));
		next.putAll(stocks);
		if (copy.isEmpty()) next.remove(player);
		else next.put(player, copy);
		stocks = Map.copyOf(next);
		setChanged();
	}

	public boolean isGenuineOwner(ItemStack stack, UUID player) {
		if (stack.getCount() != 1) return false;
		ArtifactData data = Artifacts.data(stack);
		if (data == null || data.master().isEmpty() || level == null || level.getServer() == null) return false;
		MasterEntry entry = MasterRegistry.get(level.getServer()).entry(data.master().get());
		return entry != null && entry.instance().equals(data.instance()) && entry.isOwner(player);
	}

	public boolean placeItem(ServerLevel serverLevel, UUID player, ItemStack held) {
		if (!item.isEmpty() || !isGenuineOwner(held, player)) return false;
		setItem(held.split(1));
		return true;
	}

	public boolean canTakeItem(UUID player, boolean admin) {
		return !item.isEmpty() && (isGenuineOwner(item, player) || admin);
	}

	public Optional<ItemStack> takeItem(UUID player, boolean admin) {
		if (!canTakeItem(player, admin)) return Optional.empty();
		ItemStack taken = item.copy();
		setItem(ItemStack.EMPTY);
		return Optional.of(taken);
	}

	private void setItem(ItemStack next) {
		item = next.isEmpty() ? ItemStack.EMPTY : next.copy();
		setChanged();
		if (level instanceof ServerLevel serverLevel) {
			serverLevel.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_ALL);
		}
	}

	public List<PedestalAt> pedestals(ServerLevel serverLevel) {
		List<PedestalAt> result = new ArrayList<>(4);
		for (Direction direction : List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST)) {
			for (int distance = 2; distance <= 4; distance++) {
				BlockPos pos = worldPosition.relative(direction, distance);
				if (!serverLevel.hasChunkAt(pos)) break;
				if (serverLevel.getBlockEntity(pos) instanceof PedestalBlockEntity pedestal) {
					result.add(new PedestalAt(direction, distance, pos.immutable(), pedestal));
					break;
				}
			}
		}
		return List.copyOf(result);
	}

	public int sendOfferingBeams(ServerLevel serverLevel) {
		int beams = 0;
		for (PedestalAt at : pedestals(serverLevel)) {
			if (at.pedestal().getItem().isEmpty()) continue;
			double startX = at.pos().getX() + 0.5;
			double startY = at.pos().getY() + 1.0;
			double startZ = at.pos().getZ() + 0.5;
			double endX = worldPosition.getX() + 0.5;
			double endY = worldPosition.getY() + 1.0;
			double endZ = worldPosition.getZ() + 0.5;
			for (int step = 0; step <= 12; step++) {
				double t = step / 12.0;
				serverLevel.sendParticles(net.minecraft.core.particles.ParticleTypes.END_ROD,
					startX + (endX - startX) * t, startY + (endY - startY) * t, startZ + (endZ - startZ) * t,
					1, 0, 0, 0, 0);
			}
			beams++;
		}
		return beams;
	}

	public List<Content> drainContents() {
		if (contentsDropped) return List.of();
		contentsDropped = true;
		List<Content> drops = new ArrayList<>();
		if (!item.isEmpty()) drops.add(new Content(item.copy(), Artifacts.data(item) != null && Artifacts.data(item).owner().isPresent()
			? Artifacts.data(item).owner().get().id() : null));
		stocks.forEach((owner, stock) -> stock.forEach(stack -> drops.add(new Content(stack.copy(), owner))));
		item = ItemStack.EMPTY;
		stocks = Map.of();
		setChanged();
		return drops;
	}

	@Override
	public void preRemoveSideEffects(BlockPos pos, BlockState state) {
		if (level instanceof ServerLevel serverLevel) CrucibleService.dropContents(serverLevel, this);
	}

	@Override
	protected void saveAdditional(ValueOutput output) {
		super.saveAdditional(output);
		List<Stock> saved = stocks.entrySet().stream()
			.sorted(Map.Entry.comparingByKey(Comparator.comparing(UUID::toString)))
			.map(entry -> new Stock(entry.getKey(), entry.getValue().stream().map(ItemStack::copy).toList())).toList();
		output.store(PERSISTENT_CODEC, new Persistent(item.copy(), saved));
	}

	@Override
	protected void loadAdditional(ValueInput input) {
		super.loadAdditional(input);
		try {
			boolean hasItem = input.child("item").isPresent() || input.getString("item").isPresent();
			ItemStack loadedItem = hasItem ? input.read("item", ITEM_CODEC).orElseThrow() : ItemStack.EMPTY;
			boolean hasStocks = input.childrenList("stocks").isPresent();
			List<Stock> loadedStocks = hasStocks ? input.read("stocks", STOCKS_CODEC).orElseThrow() : List.of();
			Map<UUID, List<ItemStack>> decoded = new TreeMap<>(Comparator.comparing(UUID::toString));
			for (Stock stock : loadedStocks) {
				if (decoded.containsKey(stock.player())) throw new IllegalStateException("duplicate crucible stock UUID " + stock.player());
				if (stock.items().isEmpty()) throw new IllegalStateException("empty crucible stock " + stock.player());
				decoded.put(stock.player(), stock.items().stream().map(ItemStack::copy).toList());
			}
			item = loadedItem.copy();
			stocks = Map.copyOf(decoded);
		} catch (RuntimeException error) {
			Veldar.LOGGER.error("Invalid crucible data at {} in {}", worldPosition, level != null ? level.dimension() : "unbound", error);
			throw error;
		}
	}

	@Override
	public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
		CompoundTag tag = new CompoundTag();
		tag.store("item", ItemStack.OPTIONAL_CODEC, registries.createSerializationContext(net.minecraft.nbt.NbtOps.INSTANCE), item.copy());
		return tag;
	}

	@Override
	public ClientboundBlockEntityDataPacket getUpdatePacket() {
		return ClientboundBlockEntityDataPacket.create(this);
	}

	private static <T> Codec<T> strict(Codec<T> codec) {
		return new Codec<>() {
			@Override
			public <S> DataResult<com.mojang.datafixers.util.Pair<T, S>> decode(com.mojang.serialization.DynamicOps<S> ops, S input) {
				DataResult<com.mojang.datafixers.util.Pair<T, S>> decoded = codec.decode(ops, input);
				if (decoded.error().isEmpty()) return decoded;
				String message = decoded.error().orElseThrow().message();
				return DataResult.error(() -> message);
			}

			@Override
			public <S> DataResult<S> encode(T value, com.mojang.serialization.DynamicOps<S> ops, S prefix) {
				return codec.encode(value, ops, prefix);
			}
		};
	}

	private static DataResult<List<Stock>> uniquePlayers(List<Stock> stocks) {
		long distinct = stocks.stream().map(Stock::player).distinct().count();
		if (distinct != stocks.size()) return DataResult.error(() -> "duplicate crucible stock UUID");
		if (stocks.stream().anyMatch(stock -> stock.items().isEmpty())) return DataResult.error(() -> "empty crucible stock");
		return DataResult.success(stocks);
	}

	public record Content(ItemStack stack, @org.jspecify.annotations.Nullable UUID owner) {
	}

	public record PedestalAt(Direction direction, int distance, BlockPos pos, PedestalBlockEntity pedestal) {
	}

	private record Stock(UUID player, List<ItemStack> items) {
		private Stock {
			items = items.stream().map(ItemStack::copy).toList();
		}
	}

	private record Persistent(ItemStack item, List<Stock> stocks) {
	}
}
