package dev.veldar.recall;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Predicate;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.NonNullList;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.block.entity.DecoratedPotBlockEntity;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.entity.vehicle.ContainerEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

import eu.pb4.graves.GravesApi;
import eu.pb4.graves.grave.Grave;

import dev.veldar.access.AccessService;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Artifacts;
import dev.veldar.data.MasterRegistry;
import dev.veldar.crucible.CrucibleBlockEntity;

final class RecallSource {
	enum Kind {
		INVENTORY, ENDER, CURSOR, CRAFTING, GRAVE, BLOCK, POT, CRUCIBLE, ENTITY, EQUIPMENT;

		static final Codec<Kind> CODEC = Codec.STRING.xmap(Kind::valueOf, Kind::name);
	}

	record Address(Kind kind, GlobalPos point, Optional<UUID> holder, long grave, int slot, Optional<UUID> vehicleRider) {
		Address(Kind kind, GlobalPos point, Optional<UUID> holder, long grave, int slot) {
			this(kind, point, holder, grave, slot, Optional.empty());
		}

		Optional<UUID> playerFile() {
			return switch (kind) {
				case INVENTORY, ENDER, CURSOR, CRAFTING -> holder;
				case ENTITY, EQUIPMENT -> vehicleRider;
				default -> Optional.empty();
			};
		}

		static final Codec<Address> CODEC = RecordCodecBuilder.create(i -> i.group(
			Kind.CODEC.fieldOf("kind").forGetter(Address::kind),
			GlobalPos.CODEC.fieldOf("point").forGetter(Address::point),
			UUIDUtil.CODEC.optionalFieldOf("holder").forGetter(Address::holder),
			Codec.LONG.optionalFieldOf("grave", -1L).forGetter(Address::grave),
			Codec.INT.fieldOf("slot").forGetter(Address::slot),
			UUIDUtil.CODEC.optionalFieldOf("vehicle_rider").forGetter(Address::vehicleRider)
		).apply(i, Address::new));
	}

	@FunctionalInterface
	private interface Replace {
		boolean set(ItemStack expected, ItemStack actual, ItemStack replacement, ServerPlayer owner);
	}

	private record SlotAccess(Address address, Supplier<ItemStack> read, Replace replace) {
	}

	record Located(Address address, SlotAccess access, List<Integer> path, ItemStack stack) {
		/** A nested shulker is an immutable component. Removing its item leaves the rest of the box intact. */
		ItemStack take(ServerPlayer owner) {
			ItemStack root = access.read().get();
			if (root.isEmpty()) return ItemStack.EMPTY;
			ItemStack actual = nested(root, path);
			if (!ItemStack.matches(actual, stack)) return ItemStack.EMPTY;
			ItemStack replacement = remove(root, path, 0);
			return access.replace().set(root.copy(), actual, replacement, owner) ? actual : ItemStack.EMPTY;
		}
	}

	private static final Map<ServerLevel, Map<Long, LevelChunk>> CHUNKS = new WeakHashMap<>();

	private RecallSource() {
	}

	static void init() {
		ServerChunkEvents.CHUNK_LOAD.register((level, chunk, generated) ->
			CHUNKS.computeIfAbsent(level, key -> new HashMap<>()).put(chunk.getPos().pack(), chunk));
		ServerChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> {
			Map<Long, LevelChunk> chunks = CHUNKS.get(level);
			if (chunks != null) chunks.remove(chunk.getPos().pack(), chunk);
		});
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> CHUNKS.clear());
	}

	static boolean matches(ItemStack stack, UUID instance) {
		ArtifactData data = Artifacts.data(stack);
		return data != null && instance.equals(data.instance());
	}

	static boolean isOriginal(ItemStack stack, Identifier master, UUID instance, MasterRegistry registry) {
		ArtifactData data = Artifacts.data(stack);
		return stack.getCount() == 1 && data != null && instance.equals(data.instance())
			&& data.master().filter(master::equals).isPresent() && !registry.isLost(master, instance)
			&& AccessService.originalMasterEntry(stack, data, registry) != null;
	}

	static List<Located> findOriginals(ServerLevel level, Identifier master, UUID instance, MasterRegistry registry) {
		return find(level, stack -> isOriginal(stack, master, instance, registry));
	}

	static List<Located> findOriginals(ServerLevel level, Set<RecallSelection.Key> keys, MasterRegistry registry) {
		return find(level, stack -> {
			ArtifactData data = Artifacts.data(stack);
			Identifier master = data == null ? null : data.master().orElse(null);
			return master != null && keys.contains(new RecallSelection.Key(master, data.instance()))
				&& isOriginal(stack, master, data.instance(), registry);
		});
	}

	static boolean onRecipient(ServerPlayer player, Identifier master, UUID instance, MasterRegistry registry) {
		List<SlotAccess> local = new ArrayList<>();
		playerSlots(local, player);
		List<Located> found = new ArrayList<>();
		Predicate<ItemStack> original = stack -> isOriginal(stack, master, instance, registry);
		for (SlotAccess access : local) {
			if (access.address().kind() == Kind.ENDER) continue;
			find(access, access.read().get(), original, List.of(), found);
			if (!found.isEmpty()) return true;
		}
		return false;
	}

	static boolean destinationHas(ServerPlayer player, int slot, Identifier master, UUID instance, MasterRegistry registry) {
		return slot >= 0 && slot < player.getInventory().getContainerSize()
			&& isOriginal(player.getInventory().getItem(slot), master, instance, registry);
	}

	static List<Located> find(ServerLevel level, UUID instance) {
		return find(level, stack -> matches(stack, instance));
	}

	private static List<Located> find(ServerLevel level, Predicate<ItemStack> candidate) {
		List<Located> found = new ArrayList<>();
		for (SlotAccess access : slots(level)) find(access, access.read().get(), candidate, List.of(), found);
		return found;
	}

	private static void find(SlotAccess access, ItemStack root, Predicate<ItemStack> candidate, List<Integer> path, List<Located> found) {
		if (candidate.test(root)) {
			found.add(new Located(access.address(), access, path, root));
			return;
		}
		NonNullList<ItemStack> items = contents(root);
		for (int index = 0; index < items.size(); index++) {
			ItemStack item = items.get(index);
			if (item.isEmpty()) continue;
			List<Integer> next = new ArrayList<>(path);
			next.add(index);
			find(access, item, candidate, List.copyOf(next), found);
		}
	}

	private static NonNullList<ItemStack> contents(ItemStack stack) {
		ItemContainerContents container = stack.get(DataComponents.CONTAINER);
		if (container == null) return NonNullList.create();
		NonNullList<ItemStack> items = NonNullList.withSize(container.size(), ItemStack.EMPTY);
		container.copyInto(items);
		return items;
	}

	private static ItemStack nested(ItemStack root, List<Integer> path) {
		ItemStack item = root;
		for (int index : path) {
			NonNullList<ItemStack> items = contents(item);
			if (index >= items.size()) return ItemStack.EMPTY;
			item = items.get(index);
		}
		return item;
	}

	private static ItemStack remove(ItemStack from, List<Integer> path, int depth) {
		if (path.size() == depth) return ItemStack.EMPTY;
		NonNullList<ItemStack> items = contents(from);
		int index = path.get(depth);
		items.set(index, remove(items.get(index), path, depth + 1));
		ItemStack updated = from.copy();
		updated.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(items));
		return updated;
	}

	private static List<SlotAccess> slots(ServerLevel level) {
		List<SlotAccess> out = new ArrayList<>();
		for (ServerPlayer player : level.players()) playerSlots(out, player);
		for (Grave grave : GravesApi.getAllGraves()) {
			BlockPos pos = grave.getLocation().blockPos();
			if (grave.isRemoved() || !grave.getLocation().world().equals(level.dimension().identifier()) || !loaded(level, pos)
				|| !grave.hasBlocks(level)) continue;
			for (int i = 0; i < grave.getItems().size(); i++) {
				int index = i;
				if (grave.getItems().get(index).isEmpty()) continue;
				Address address = new Address(Kind.GRAVE, point(level, pos), Optional.empty(), grave.getId(), index);
				out.add(new SlotAccess(address,
					() -> index < grave.getItems().size() ? grave.getItems().get(index).stack() : ItemStack.EMPTY,
					(expected, extracted, replacement, owner) -> {
						if (replacement.isEmpty()) {
							ArtifactData data = Artifacts.data(expected);
							return data != null && !grave.takeExact(index, expected, other -> matches(other, data.instance()), owner).isEmpty();
						}
						return grave.replaceExact(index, expected, replacement);
					}));
			}
		}
		for (LevelChunk chunk : CHUNKS.getOrDefault(level, Map.of()).values()) {
			for (var entry : chunk.getBlockEntities().entrySet()) {
				BlockPos pos = entry.getKey();
				var entity = entry.getValue();
				if (entity.isRemoved()) continue;
				if (entity instanceof RandomizableContainerBlockEntity random && random.getLootTable() != null) continue;
				if (entity instanceof DecoratedPotBlockEntity random && random.getLootTable() != null) continue;
				if (entity instanceof CrucibleBlockEntity crucible) {
					out.add(new SlotAccess(address(Kind.CRUCIBLE, level, pos, null, 0), crucible::getItem,
						(expected, extracted, replacement, owner) -> crucible.recall(owner, expected, extracted, replacement)));
				} else if (entity instanceof Container container) {
					addContainer(out, Kind.BLOCK, level, pos, null, container, () -> !entity.isRemoved() && loaded(level, pos));
				} else if (entity instanceof DecoratedPotBlockEntity pot) {
					addSimple(out, address(Kind.POT, level, pos, null, 0), pot::getTheItem, pot::setTheItem,
						() -> !pot.isRemoved() && loaded(level, pos));
				}
			}
		}
		for (Entity entity : level.getAllEntities()) {
			if (!(entity instanceof ServerPlayer) && !entity.isRemoved()) entitySlots(out, level, entity);
		}
		return out;
	}

	private static void playerSlots(List<SlotAccess> out, ServerPlayer player) {
		ServerLevel level = player.level();
		BlockPos pos = player.blockPosition();
		UUID holder = player.getUUID();
		addContainer(out, Kind.INVENTORY, level, pos, holder, player.getInventory(), () -> player.level() == level && !player.isRemoved());
		addContainer(out, Kind.ENDER, level, pos, holder, player.getEnderChestInventory(), () -> player.level() == level && !player.isRemoved());
		var menu = player.containerMenu;
		addSimple(out, address(Kind.CURSOR, level, pos, holder, 0), menu::getCarried, menu::setCarried, () -> player.containerMenu == menu);
		Set<Integer> input = new HashSet<>();
		for (Slot slot : menu.slots) {
			if (!(slot.container instanceof CraftingContainer) || !input.add(slot.getContainerSlot())) continue;
			addSimple(out, address(Kind.CRAFTING, level, pos, holder, slot.getContainerSlot()), slot::getItem, slot::set,
				() -> player.containerMenu == menu);
		}
	}

	private static void entitySlots(List<SlotAccess> out, ServerLevel level, Entity entity) {
		Entity root = entity.getRootVehicle();
		BlockPos pos = root.blockPosition();
		UUID holder = entity.getUUID();
		Optional<UUID> rider = root.hasExactlyOnePlayerPassenger() ? root.getSelfAndPassengers().filter(ServerPlayer.class::isInstance)
			.map(Entity::getUUID).filter(id -> level.getServer().getPlayerList().getPlayer(id) != null).findFirst() : Optional.empty();
		if (root.hasExactlyOnePlayerPassenger() && rider.isEmpty()) return;

		if (entity instanceof ItemEntity item) {
			addSimple(out, entityAddress(Kind.ENTITY, level, pos, holder, 0, rider), item::getItem, stack -> {
				if (stack.isEmpty()) item.discard();
				else item.setItem(stack);
			}, () -> !item.isRemoved());
		} else if (entity instanceof ItemFrame frame) {
			addSimple(out, entityAddress(Kind.ENTITY, level, pos, holder, 0, rider), frame::getItem, frame::setItem, () -> !frame.isRemoved());
		}
		if (entity instanceof Container container && (!(entity instanceof ContainerEntity vehicle) || vehicle.getContainerLootTable() == null)) {
			addContainer(out, container, slot -> entityAddress(Kind.ENTITY, level, pos, holder, slot, rider), () -> !entity.isRemoved());
		}
		if (entity instanceof LivingEntity living) {
			for (EquipmentSlot slot : EquipmentSlot.values()) {
				addSimple(out, entityAddress(Kind.EQUIPMENT, level, pos, holder, slot.ordinal(), rider), () -> living.getItemBySlot(slot),
					stack -> living.setItemSlot(slot, stack), () -> !living.isRemoved());
			}
		}
	}

	private static void addContainer(List<SlotAccess> out, Kind kind, ServerLevel level, BlockPos pos, @Nullable UUID holder, Container container,
			java.util.function.BooleanSupplier available) {
		addContainer(out, container, slot -> address(kind, level, pos, holder, slot), available);
	}

	private static void addContainer(List<SlotAccess> out, Container container, java.util.function.IntFunction<Address> address,
			java.util.function.BooleanSupplier available) {
		for (int i = 0; i < container.getContainerSize(); i++) {
			int slot = i;
			if (container.getItem(slot).isEmpty()) continue;
			addSimple(out, address.apply(slot), () -> container.getItem(slot), stack -> {
				container.setItem(slot, stack);
				container.setChanged();
			}, available);
		}
	}

	private static void addSimple(List<SlotAccess> out, Address address, Supplier<ItemStack> read, java.util.function.Consumer<ItemStack> write,
			java.util.function.BooleanSupplier available) {
		if (read.get().isEmpty()) return;
		out.add(new SlotAccess(address, read, (expected, extracted, replacement, owner) -> {
			if (!available.getAsBoolean() || !ItemStack.matches(expected, read.get())) return false;
			write.accept(replacement);
			return true;
		}));
	}

	private static Address address(Kind kind, ServerLevel level, BlockPos pos, @Nullable UUID holder, int slot) {
		return new Address(kind, point(level, pos), Optional.ofNullable(holder), -1, slot);
	}

	private static Address entityAddress(Kind kind, ServerLevel level, BlockPos pos, UUID holder, int slot, Optional<UUID> rider) {
		return new Address(kind, point(level, pos), Optional.of(holder), -1, slot, rider);
	}

	private static GlobalPos point(ServerLevel level, BlockPos pos) {
		return GlobalPos.of(level.dimension(), pos.immutable());
	}

	static boolean samePlace(Address old, Address now) {
		if (old.kind() != now.kind() || old.slot() != now.slot() || old.grave() != now.grave() || !old.holder().equals(now.holder())
			|| !old.point().dimension().equals(now.point().dimension())) return false;
		if (old.kind() == Kind.ENTITY || old.kind() == Kind.EQUIPMENT) {
			return old.vehicleRider().equals(now.vehicleRider())
				&& (old.vehicleRider().isPresent() || ChunkPos.pack(old.point().pos()) == ChunkPos.pack(now.point().pos()));
		}
		return old.holder().isPresent() || old.kind() == Kind.GRAVE || old.point().pos().equals(now.point().pos());
	}

	static boolean visible(ServerLevel level, Address address) {
		if (address.kind() == Kind.GRAVE) {
			Grave grave = GravesApi.getGraveById(address.grave()).orElse(null);
			return loaded(level, grave == null ? address.point().pos() : grave.getLocation().blockPos());
		}
		UUID player = address.playerFile().orElse(null);
		if (player != null) {
			ServerPlayer holder = level.getServer().getPlayerList().getPlayer(player);
			return holder != null && holder.level() == level;
		}
		return switch (address.kind()) {
			case ENTITY, EQUIPMENT -> level.areEntitiesLoaded(ChunkPos.pack(address.point().pos()));
			default -> loaded(level, address.point().pos());
		};
	}

	static Vec3 visualPosition(Address address) {
		return Vec3.atCenterOf(address.point().pos());
	}

	static boolean loaded(ServerLevel level, BlockPos pos) {
		return level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) != null;
	}
}
