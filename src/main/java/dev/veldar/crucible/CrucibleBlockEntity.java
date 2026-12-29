package dev.veldar.crucible;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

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
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import dev.veldar.Veldar;
import dev.veldar.access.AccessService;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Artifacts;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.rite.crucible.CrucibleRiteService;
import dev.veldar.rite.crucible.SmallCrucibleRecipe;

public final class CrucibleBlockEntity extends BlockEntity {
	private static final String STRIKE_REVISION_KEY = "strike_revision";
	private static final UUID NO_STRIKE_REVISION = new UUID(0, 0);
	private static final Codec<Stock> STOCK_CODEC = RecordCodecBuilder.create(i -> i.group(
		UUIDUtil.CODEC.fieldOf("player").forGetter(Stock::player),
		ItemStack.OPTIONAL_CODEC.listOf().fieldOf("items").forGetter(Stock::items)
	).apply(i, Stock::new));
	private static final Codec<List<Stock>> STOCKS_CODEC = CrucibleCodecs.strict(STOCK_CODEC.listOf().validate(CrucibleBlockEntity::uniquePlayers));
	private static final MapCodec<Persistent> PERSISTENT_CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
		ItemStack.OPTIONAL_CODEC.optionalFieldOf("item", ItemStack.EMPTY).forGetter(Persistent::item),
		STOCKS_CODEC.optionalFieldOf("stocks", List.of()).forGetter(Persistent::stocks)
	).apply(i, Persistent::new));

	private ItemStack item = ItemStack.EMPTY;
	private Map<UUID, List<ItemStack>> stocks = Map.of();
	private boolean contentsDropped;
	private @Nullable SmallCrucibleAnimation smallAnimation;
	private int riteRise;
	private UUID strikeRevision = UUID.randomUUID();

	public CrucibleBlockEntity(BlockPos pos, BlockState state) {
		super(CrucibleBlockEntities.CRUCIBLE, pos, state);
	}

	public ItemStack getItem() {
		return item;
	}

	public @Nullable SmallCrucibleAnimation getSmallAnimation() {
		return smallAnimation;
	}

	public void setSmallAnimation(@Nullable SmallCrucibleAnimation next) {
		smallAnimation = next;
		invalidateStrike();
	}

	public UUID strikeRevision() {
		return strikeRevision;
	}

	public boolean hasStrikeRevision() {
		return !strikeRevision.equals(NO_STRIKE_REVISION);
	}

	public void invalidateStrike() {
		strikeRevision = UUID.randomUUID();
		if (level instanceof ServerLevel serverLevel) serverLevel.getChunkSource().blockChanged(worldPosition);
	}

	public ItemStack getItemForRender() {
		return item.copy();
	}

	public int getRiteRise() {
		return riteRise;
	}

	public void setRiteRise(int ticks) {
		int next = Math.clamp(ticks, 0, 40);
		if (riteRise == next) return;
		riteRise = next;
		if (level instanceof ServerLevel serverLevel) {
			serverLevel.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_ALL);
		}
	}

	public List<ItemStack> getStock(UUID player) {
		return stocks.getOrDefault(player, List.of()).stream().map(ItemStack::copy).toList();
	}

	LegacyRecovery recoverLegacyStock(ServerPlayer player) {
		List<ItemStack> stock = stocks.get(player.getUUID());
		if (stock == null) return LegacyRecovery.NONE;
		List<ItemStack> remaining = new ArrayList<>();
		for (ItemStack stack : stock) {
			if (!stack.isEmpty() && !CrucibleService.transferToPlayer(player, stack)) remaining.add(stack);
		}
		if (remaining.size() < stock.size()) setStock(player.getUUID(), remaining);
		return remaining.isEmpty() ? LegacyRecovery.RETURNED : LegacyRecovery.INVENTORY_FULL;
	}

	enum LegacyRecovery {
		NONE, RETURNED, INVENTORY_FULL
	}

	/** Used by legacy save fixtures. Gameplay only removes previously stored stacks. */
	public void setStock(UUID player, List<ItemStack> items) {
		List<ItemStack> copy = items.stream().filter(stack -> !stack.isEmpty()).map(ItemStack::copy).toList();
		Map<UUID, List<ItemStack>> next = new TreeMap<>(Comparator.comparing(UUID::toString));
		next.putAll(stocks);
		if (copy.isEmpty()) next.remove(player);
		else next.put(player, copy);
		stocks = Map.copyOf(next);
		setChanged();
	}

	public boolean isMasterOwner(ItemStack stack, UUID player) {
		if (stack.getCount() != 1) return false;
		ArtifactData data = Artifacts.data(stack);
		if (data == null || data.master().isEmpty() || level == null || level.getServer() == null) return false;
		MasterEntry entry = AccessService.masterEntry(data, MasterRegistry.get(level.getServer()));
		return entry != null && entry.isOwner(player);
	}

	public boolean placeItem(ServerLevel serverLevel, UUID player, ItemStack held) {
		if (CrucibleRiteService.isClaimed(this) || !item.isEmpty() || !isMasterOwner(held, player)) return false;
		setItem(held.split(1));
		return true;
	}

	public boolean placeOrdinaryItem(ItemStack held) {
		if (CrucibleRiteService.isClaimed(this) || !item.isEmpty() || !SmallCrucibleRecipe.isOrdinary(held)) return false;
		setItem(held.split(1));
		return true;
	}

	public void replaceForSmallRite(UUID nonce, ItemStack result) {
		if (!CrucibleRiteService.claimMatches(this, nonce)) throw new IllegalStateException("crucible claim lost");
		item = result.copy();
	}

	public boolean canTakeItem(UUID player, boolean admin) {
		return !CrucibleRiteService.isClaimed(this) && !item.isEmpty() && (SmallCrucibleRecipe.isOrdinary(item) || isMasterOwner(item, player) || admin);
	}

	public Optional<ItemStack> takeItem(UUID player, boolean admin) {
		if (!canTakeItem(player, admin)) return Optional.empty();
		ItemStack taken = item.copy();
		setItem(ItemStack.EMPTY);
		return Optional.of(taken);
	}

	void restoreFailedStrike(ItemStack stack) {
		if (!item.isEmpty()) throw new IllegalStateException("center changed while dropping its display item");
		setItem(stack);
	}

	/** Transfers the original center item and ends its rite without applying an interruption price. */
	public ItemStack recall(ServerPlayer owner, ItemStack expected) {
		ItemStack original = item;
		return recall(owner, expected, original, ItemStack.EMPTY) ? original : ItemStack.EMPTY;
	}

	/** The caller has located the extracted stack and computed the untouched remainder of its container. */
	public boolean recall(ServerPlayer owner, ItemStack expected, ItemStack extracted, ItemStack remainder) {
		if (!(level instanceof ServerLevel serverLevel) || owner.level() != serverLevel || isRemoved()
			|| !ItemStack.matches(item, expected) || !isMasterOwner(extracted, owner.getUUID())) return false;
		if (remainder.isEmpty()) {
			if (!ItemStack.matches(item, extracted)) return false;
		} else if (!SmallCrucibleRecipe.isOrdinary(item) || !item.is(remainder.getItem()) || item.getCount() != remainder.getCount()) {
			return false;
		}
		// Changing the center invalidates either type of rite and releases its claims for free.
		CrucibleRiteService.onRemoved(serverLevel, worldPosition);
		if (!ItemStack.matches(item, expected)) return false;
		setItem(remainder);
		return true;
	}

	public void syncAfterRite(UUID nonce) {
		if (!CrucibleRiteService.claimMatches(this, nonce)) throw new IllegalStateException("crucible claim lost");
		setChanged();
		if (level instanceof ServerLevel serverLevel) {
			serverLevel.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_ALL);
		}
	}

	public void syncAfterTuning() {
		setItem(item);
	}

	void setItem(ItemStack next) {
		strikeRevision = UUID.randomUUID();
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
		return CrucibleVisuals.sendOfferingBeams(this, serverLevel);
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
		if (level instanceof ServerLevel serverLevel) {
			CrucibleRiteService.onRemoved(serverLevel, pos);
			CrucibleService.dropContents(serverLevel, this);
		}
	}

	@Override
	public void setRemoved() {
		if (level instanceof ServerLevel serverLevel) CrucibleRiteService.onRemoved(serverLevel, worldPosition);
		super.setRemoved();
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
			ItemStack loadedItem = CrucibleCodecs.readOrDefault(input, "item", ItemStack.OPTIONAL_CODEC, ItemStack.EMPTY);
			List<Stock> loadedStocks = CrucibleCodecs.readOrDefault(input, "stocks", STOCKS_CODEC, List.of());
			Map<UUID, List<ItemStack>> decoded = new TreeMap<>(Comparator.comparing(UUID::toString));
			for (Stock stock : loadedStocks) {
				if (decoded.containsKey(stock.player())) throw new IllegalStateException("duplicate crucible stock UUID " + stock.player());
				if (stock.items().isEmpty()) throw new IllegalStateException("empty crucible stock " + stock.player());
				decoded.put(stock.player(), stock.items().stream().map(ItemStack::copy).toList());
			}
			if (level instanceof ServerLevel && !ItemStack.matches(item, loadedItem)) strikeRevision = UUID.randomUUID();
			item = loadedItem.copy();
			stocks = Map.copyOf(decoded);
			riteRise = CrucibleCodecs.readOrDefault(input, "rite_rise", com.mojang.serialization.Codec.INT, 0);
			if (level != null && level.isClientSide()) {
				strikeRevision = input.read(STRIKE_REVISION_KEY, UUIDUtil.CODEC).orElse(NO_STRIKE_REVISION);
				smallAnimation = input.read(SmallCrucibleAnimation.KEY, SmallCrucibleAnimation.CODEC).orElse(null);
			}
		} catch (RuntimeException error) {
			Veldar.LOGGER.error("Invalid crucible data at {} in {}", worldPosition, level != null ? level.dimension() : "unbound", error);
			throw error;
		}
	}

	@Override
	public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
		CompoundTag tag = new CompoundTag();
		tag.store("item", ItemStack.OPTIONAL_CODEC, registries.createSerializationContext(net.minecraft.nbt.NbtOps.INSTANCE), item.copy());
		tag.putInt("rite_rise", riteRise);
		if (!item.isEmpty()) tag.store(STRIKE_REVISION_KEY, UUIDUtil.CODEC, strikeRevision);
		if (smallAnimation != null) tag.store(SmallCrucibleAnimation.KEY, SmallCrucibleAnimation.CODEC, smallAnimation);
		return tag;
	}

	@Override
	public ClientboundBlockEntityDataPacket getUpdatePacket() {
		return ClientboundBlockEntityDataPacket.create(this);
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
