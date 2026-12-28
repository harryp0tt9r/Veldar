package dev.veldar.rite.crucible;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;

import dev.veldar.Veldar;
import dev.veldar.fx.VeldarSound;
import dev.veldar.artifact.Artifacts;
import dev.veldar.crucible.CrucibleBlockEntity;
import dev.veldar.crucible.CrucibleLayout;
import dev.veldar.crucible.CrucibleLighting;
import dev.veldar.crucible.PedestalBlockEntity;
import dev.veldar.crucible.SmallCrucibleAnimation;
import dev.veldar.crafting.StationCrystalColors;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.mana.ManaService;
import dev.veldar.sign.Feedback;

/** Ordinary crafting uses the same inventory and claims as the master promotion rite. */
public final class SmallCrucibleRites {
	private static final Map<GlobalPos, Craft> ACTIVE = new HashMap<>();

	private SmallCrucibleRites() {
	}

	static void init() {
		SmallCrucibleRecipes.register();
	}

	public static boolean usesSinglePlacement(ServerLevel level, BlockPos pedestal) {
		for (BlockPos offset : CrucibleLayout.LARGE.pedestals()) {
			BlockPos center = pedestal.subtract(offset);
			if (loadedEntity(level, center) instanceof CrucibleBlockEntity crucible
				&& SmallCrucibleRecipe.isOrdinary(crucible.getItem())
				&& SmallCrucibleRecipes.current().values().stream()
					.anyMatch(recipe -> recipe.primary().test(crucible.getItem())
						&& (recipe.layout() != SmallCrucibleRecipe.Layout.SMALL || CrucibleLayout.SMALL.pedestals().contains(offset)))) {
				return !hasLegacyCenter(level, pedestal);
			}
		}
		return false;
	}

	private static boolean hasLegacyCenter(ServerLevel level, BlockPos pedestal) {
		for (Direction direction : Direction.Plane.HORIZONTAL) {
			for (int distance = 2; distance <= 4; distance++) {
				BlockPos center = pedestal.relative(direction, distance);
				if (loadedEntity(level, center) instanceof CrucibleBlockEntity crucible
					&& Artifacts.isMaster(crucible.getItem())
					&& isNearestLegacyPedestal(level, center, direction.getOpposite(), distance)) return true;
			}
		}
		return false;
	}

	private static boolean isNearestLegacyPedestal(ServerLevel level, BlockPos center, Direction side, int distance) {
		for (int step = 2; step < distance; step++) {
			if (loadedEntity(level, center.relative(side, step)) instanceof PedestalBlockEntity) return false;
		}
		return true;
	}

	public static boolean toggle(ServerPlayer player, CrucibleBlockEntity crucible) {
		if (!(crucible.getLevel() instanceof ServerLevel level)) return false;
		Craft existing = ACTIVE.get(GlobalPos.of(level.dimension(), crucible.getBlockPos()));
		if (existing == null) {
			boolean started = start(player, crucible);
			if (!started) Feedback.REFUSED.show(player);
			return started;
		}
		if (!existing.player.getUUID().equals(player.getUUID())) {
			Feedback.WAIT.show(player);
			return false;
		}
		if (level.getGameTime() != existing.start) finish(existing, false);
		return true;
	}

	public static boolean start(ServerPlayer player, CrucibleBlockEntity crucible) {
		if (!(crucible.getLevel() instanceof ServerLevel level) || player.level() != level || crucible.isRemoved()) return false;
		GlobalPos center = GlobalPos.of(level.dimension(), crucible.getBlockPos());
		Craft existing = ACTIVE.get(center);
		if (existing != null) return existing.player.getUUID().equals(player.getUUID());
		if (!SmallCrucibleRecipe.isOrdinary(crucible.getItem()) || CrucibleRiteService.isClaimed(crucible)) return false;
		List<PedestalBlockEntity> small = findPedestals(level, center.pos(), CrucibleLayout.SMALL);
		if (small.isEmpty()) return false;
		List<PedestalBlockEntity> large = findPedestals(level, center.pos(), CrucibleLayout.LARGE);
		List<ItemStack> smallSlots = snapshots(small);
		List<ItemStack> largeSlots = snapshots(large);
		for (var entry : SmallCrucibleRecipes.current().entrySet()) {
			SmallCrucibleRecipe recipe = entry.getValue();
			boolean useLarge = recipe.layout() != SmallCrucibleRecipe.Layout.SMALL && !large.isEmpty();
			List<ItemStack> slots = useLarge ? largeSlots : smallSlots;
			var matched = recipe.match(crucible.getItem(), slots);
			if (matched.isPresent()) {
				return start(level, player, center, crucible, useLarge ? large : small, slots, entry.getKey(),
					recipe, matched.orElseThrow(), useLarge);
			}
		}
		return false;
	}

	private static List<PedestalBlockEntity> findPedestals(ServerLevel level, BlockPos center, CrucibleLayout layout) {
		List<PedestalBlockEntity> result = new ArrayList<>(layout.pedestals().size());
		for (BlockPos offset : layout.pedestals()) {
			if (!(loadedEntity(level, center.offset(offset)) instanceof PedestalBlockEntity pedestal)
				|| !pedestal.getBlockState().is(VeldarBlocks.PEDESTAL)) return List.of();
			result.add(pedestal);
		}
		return List.copyOf(result);
	}

	private static List<ItemStack> snapshots(List<PedestalBlockEntity> pedestals) {
		return pedestals.stream().map(pedestal -> pedestal.getItem().copy()).toList();
	}

	private static boolean start(ServerLevel level, ServerPlayer player, GlobalPos center, CrucibleBlockEntity crucible,
			List<PedestalBlockEntity> pedestals, List<ItemStack> snapshots, Identifier recipeId,
			SmallCrucibleRecipe recipe, List<Integer> matched, boolean large) {
		ItemStack result = recipe.result().create();
		if (!SmallCrucibleRecipe.canCraftWith(result) || !canPay(player, recipe)) return false;
		int corners = large ? stabilizerMask(level, center.pos()) : 0;
		if (corners < 0) return false;

		UUID nonce = UUID.randomUUID();
		List<BlockPos> positions = pedestals.stream().map(BlockEntity::getBlockPos).toList();
		if (!CrucibleRiteService.tryClaim(center, nonce, positions)) return false;

		LargeCrucibleBalance balance = large ? LargeCrucibleBalance.measure(snapshots, Integer.bitCount(corners), recipe.duration())
			: new LargeCrucibleBalance(100, recipe.duration());
		List<BlockPos> offerings = matched.stream().map(positions::get).toList();
		long start = level.getGameTime();
		Craft craft = new Craft(center, nonce, player, crucible, pedestals, crucible.getItem().copy(),
			snapshots, recipeId, recipe, result, offerings, start, large, corners, balance.duration());
		ACTIVE.put(center, craft);

		int primaryColor = StationCrystalColors.of(craft.primary, SmallCrucibleAnimation.DEFAULT_COLOR);
		List<Integer> colors = matched.stream().map(index -> StationCrystalColors.of(snapshots.get(index), primaryColor)).toList();
		crucible.setSmallAnimation(new SmallCrucibleAnimation(start, craft.duration, offerings, -1, large, colors, balance.stability()));
		for (PedestalBlockEntity pedestal : pedestals) {
			int index = offerings.indexOf(pedestal.getBlockPos());
			if (index >= 0) {
				pedestal.setSmallAnimation(new SmallCrucibleAnimation(start, craft.duration, offerings, index, large, colors, balance.stability()));
			}
		}
		CrucibleLighting.set(level, center.pos(), true);
		level.playSound(null, center.pos(), VeldarSound.CRUCIBLE_IGNITE.event(), SoundSource.BLOCKS, .55F, .72F);
		Feedback.RITE.show(player);
		if (large) {
			Veldar.LOGGER.debug("Large crucible {} at {} started with {} stabilizers, stability {} and duration {} ticks",
				recipeId, center, Integer.bitCount(corners), balance.stability(), balance.duration());
		}
		return true;
	}

	private static boolean canPay(ServerPlayer player, SmallCrucibleRecipe recipe) {
		if (recipe.minimumReserve() > 0 && ManaService.maxCenti(player) < recipe.minimumReserve() * 100) return false;
		return recipe.etherCost() == 0 || ManaService.centi(player) >= recipe.etherCost() * 100;
	}

	private static int stabilizerMask(ServerLevel level, BlockPos center) {
		int mask = 0;
		var corners = CrucibleLayout.LARGE.corners();
		for (int i = 0; i < corners.size(); i++) {
			BlockPos pos = center.offset(corners.get(i));
			LevelChunk chunk = loadedChunk(level, pos);
			if (chunk == null) return -1;
			if (chunk.getBlockState(pos).is(VeldarBlocks.CRUCIBLE_STABILIZER)) mask |= 1 << i;
		}
		return mask;
	}

	static boolean tick(ServerLevel level, GlobalPos center) {
		Craft craft = ACTIVE.get(center);
		if (craft == null) return false;
		long elapsed = level.getGameTime() - craft.start;
		if (elapsed >= craft.duration) {
			commit(craft, level);
			return true;
		}
		if (elapsed % 20 == 0 && !valid(craft, level)) {
			finish(craft, false);
			return true;
		}
		int count = craft.offerings.size();
		double progress = (double) elapsed / craft.duration;
		if (!craft.absorbing && progress >= SmallCrucibleAnimation.ACTIVATION_END) {
			craft.absorbing = true;
			for (BlockPos pos : craft.offerings) CrucibleLighting.set(level, pos, true);
			level.playSound(null, craft.center.pos(), VeldarSound.CRUCIBLE_DRAW.event(), SoundSource.BLOCKS, .35F, .9F);
		}
		while (craft.absorbed < count && progress >= SmallCrucibleAnimation.offeringBoundary(craft.absorbed + 1, count)) {
			BlockPos pos = craft.offerings.get(craft.absorbed++);
			CrucibleLighting.set(level, pos, false);
			level.playSound(null, pos, VeldarSound.CRUCIBLE_OFFER.event(), SoundSource.BLOCKS, .5F, .85F);
		}
		if (!craft.concentrating && progress >= SmallCrucibleAnimation.ABSORPTION_END) {
			craft.concentrating = true;
			level.playSound(null, craft.center.pos(), VeldarSound.CRUCIBLE_FOCUS.event(), SoundSource.BLOCKS, .28F, 1.15F);
		}
		return true;
	}

	private static void commit(Craft craft, ServerLevel level) {
		if (ACTIVE.get(craft.center) != craft) return;
		if (!valid(craft, level) || !canPay(craft.player, craft.recipe)
			|| !ManaService.spend(craft.player, craft.recipe.etherCost() * 100, null)) {
			finish(craft, false);
			return;
		}

		// All mutations are on the server thread, under the same claim, after the last preflight.
		// The single center slot is replaced only if it still contains the exact primary.
		for (PedestalBlockEntity pedestal : craft.pedestals) {
			if (craft.offerings.contains(pedestal.getBlockPos())) pedestal.stageRiteConsumption(craft.nonce, 1);
		}
		craft.crucible.replaceForSmallRite(craft.nonce, craft.result);
		for (PedestalBlockEntity pedestal : craft.pedestals) {
			if (craft.offerings.contains(pedestal.getBlockPos())) pedestal.setChanged();
		}
		craft.crucible.setChanged();
		finish(craft, true);
	}

	private static boolean valid(Craft craft, ServerLevel level) {
		SmallCrucibleRecipe current = SmallCrucibleRecipes.current().get(craft.recipeId);
		if (craft.player.level() != level || craft.player.isRemoved() || !craft.player.isAlive()
			|| current == null || !craft.recipe.equals(current)
			|| current != craft.recipe && !sameMatchingOfferings(craft, current)
			|| craft.large && stabilizerMask(level, craft.center.pos()) != craft.stabilizers
			|| loadedEntity(level, craft.center.pos()) != craft.crucible
			|| !CrucibleRiteService.claimMatches(craft.crucible, craft.nonce)
			|| !ItemStack.matches(craft.primary, craft.crucible.getItem())) return false;
		for (int i = 0; i < craft.pedestals.size(); i++) {
			PedestalBlockEntity pedestal = craft.pedestals.get(i);
			if (loadedEntity(level, pedestal.getBlockPos()) != pedestal
				|| !CrucibleRiteService.claimMatches(pedestal, craft.nonce)
				|| !ItemStack.matches(craft.snapshots.get(i), pedestal.getItem())) return false;
		}
		return true;
	}

	private static boolean sameMatchingOfferings(Craft craft, SmallCrucibleRecipe recipe) {
		// Vanilla may rebind the same HolderSet when a reload changes tag membership.
		return recipe.match(craft.primary, craft.snapshots)
			.map(indices -> indices.stream().map(i -> craft.pedestals.get(i).getBlockPos()).toList())
			.filter(craft.offerings::equals).isPresent();
	}

	private static @Nullable BlockEntity loadedEntity(ServerLevel level, BlockPos pos) {
		LevelChunk chunk = loadedChunk(level, pos);
		if (chunk == null) return null;
		BlockEntity entity = chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK);
		return entity != null && !entity.isRemoved() ? entity : null;
	}

	private static @Nullable LevelChunk loadedChunk(ServerLevel level, BlockPos pos) {
		return level.getChunkSource().getChunkNow(SectionPos.blockToSectionCoord(pos.getX()),
			SectionPos.blockToSectionCoord(pos.getZ()));
	}

	static boolean isActive(GlobalPos center) {
		return ACTIVE.containsKey(center);
	}

	static boolean abort(GlobalPos center) {
		Craft craft = ACTIVE.get(center);
		if (craft == null) return false;
		finish(craft, false);
		return true;
	}

	static void onLeave(ServerPlayer player) {
		for (Craft craft : List.copyOf(ACTIVE.values())) {
			if (craft.player.getUUID().equals(player.getUUID())) finish(craft, false);
		}
	}

	static void clear() {
		for (Craft craft : List.copyOf(ACTIVE.values())) finish(craft, false);
	}

	private static void finish(Craft craft, boolean complete) {
		if (!ACTIVE.remove(craft.center, craft)) return;
		if (craft.player.isAlive() && !craft.player.isRemoved()) {
			(complete ? Feedback.DONE : Feedback.STOPPED).show(craft.player);
		}
		craft.crucible.setSmallAnimation(null);
		for (PedestalBlockEntity pedestal : craft.pedestals) {
			if (pedestal.getSmallAnimation() != null) pedestal.setSmallAnimation(null);
		}
		if (craft.crucible.getLevel() instanceof ServerLevel level) {
			CrucibleLighting.set(level, craft.center.pos(), false);
			for (BlockPos pos : craft.offerings) CrucibleLighting.set(level, pos, false);
			if (loadedEntity(level, craft.center.pos()) == craft.crucible) {
				level.playSound(null, craft.center.pos(),
					complete ? VeldarSound.CRUCIBLE_FINISH.event() : VeldarSound.CRUCIBLE_FAIL.event(),
					SoundSource.BLOCKS, complete ? .65F : .35F, complete ? 1.25F : .58F);
			}
		}
		CrucibleRiteService.releaseClaims(craft.center, craft.nonce,
			craft.pedestals.stream().map(BlockEntity::getBlockPos).toList());
	}

	private static final class Craft {
		private final GlobalPos center;
		private final UUID nonce;
		private final ServerPlayer player;
		private final CrucibleBlockEntity crucible;
		private final List<PedestalBlockEntity> pedestals;
		private final ItemStack primary;
		private final List<ItemStack> snapshots;
		private final Identifier recipeId;
		private final SmallCrucibleRecipe recipe;
		private final ItemStack result;
		private final List<BlockPos> offerings;
		private final long start;
		private final boolean large;
		private final int stabilizers;
		private final int duration;
		private boolean absorbing;
		private int absorbed;
		private boolean concentrating;

		private Craft(GlobalPos center, UUID nonce, ServerPlayer player, CrucibleBlockEntity crucible,
				List<PedestalBlockEntity> pedestals, ItemStack primary, List<ItemStack> snapshots,
				Identifier recipeId, SmallCrucibleRecipe recipe, ItemStack result, List<BlockPos> offerings, long start,
				boolean large, int stabilizers, int duration) {
			this.center = center;
			this.nonce = nonce;
			this.player = player;
			this.crucible = crucible;
			this.pedestals = pedestals;
			this.primary = primary;
			this.snapshots = snapshots;
			this.recipeId = recipeId;
			this.recipe = recipe;
			this.result = result;
			this.offerings = offerings;
			this.start = start;
			this.large = large;
			this.stabilizers = stabilizers;
			this.duration = duration;
		}
	}
}
