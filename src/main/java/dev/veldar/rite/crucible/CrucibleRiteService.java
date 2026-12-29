package dev.veldar.rite.crucible;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.IntSupplier;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

import dev.veldar.rite.crucible.CrucibleRiteCatalog.Offering;
import dev.veldar.sign.Feedback;
import dev.veldar.Veldar;
import dev.veldar.access.AccessService;
import dev.veldar.access.Reconciler;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.ArtifactSchema;
import dev.veldar.artifact.Artifacts;
import dev.veldar.artifact.Notch;
import dev.veldar.chase.Adder;
import dev.veldar.channel.PersonalAnchor;
import dev.veldar.crafting.StationCrystalColors;
import dev.veldar.crystal.CrystalKind;
import dev.veldar.crucible.CrucibleBlockEntity;
import dev.veldar.crucible.CrucibleBlockEntity.PedestalAt;
import dev.veldar.crucible.CrucibleLayout;
import dev.veldar.crucible.CrucibleLighting;
import dev.veldar.crucible.CrucibleStructure;
import dev.veldar.crucible.CrucibleVisuals;
import dev.veldar.crucible.PedestalBlockEntity;
import dev.veldar.crucible.SmallCrucibleAnimation;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.grave.ObeliskCorruption;
import dev.veldar.item.VeldarItems;
import dev.veldar.master.MasterService;
import dev.veldar.protect.Protection;
import dev.veldar.recall.Recall;
import dev.veldar.sensitive.RitualRisen;
import dev.veldar.sensitive.SensitiveMob;
import dev.veldar.rumble.WideDig;
import dev.veldar.serpent.Tunnel;

public final class CrucibleRiteService {
	public static final int DURATION_TICKS = 160;
	public static final int REPAIR_ETHER_COST = 8;
	public static final int BEAM_END_TICK = 80;
	public static final double OWNER_RADIUS = 5.0;
	public static final double HELPER_RADIUS = 4.0;

	private static final int TUNING_SHARDS = 6;
	private static final Map<Direction, Offering> REPAIR_OFFERINGS = Map.of(
		Direction.NORTH, new Offering(1, (stack, owner) -> stack.is(VeldarItems.VELADIUM_INGOT)),
		Direction.EAST, new Offering(1, (stack, owner) -> stack.is(Items.DIAMOND)));
	private static final List<TuningOffering> TUNINGS = List.of(
		new TuningOffering(VeldarItems.EARTH_RUMBLE, Veldar.id("earth_rumble"), WideDig.POWER, VeldarItems.WIDE_DIG_UPGRADE, null),
		new TuningOffering(VeldarItems.GREAT_SERPENT, Veldar.id("great_serpent"), Tunnel.POWER, VeldarItems.VELADIUM_INGOT, CrystalKind.SERPENTINE),
		new TuningOffering(VeldarItems.SNAKE_TONGUE, Veldar.id("snake_tongue"), Adder.SECOND_SNAKE, VeldarItems.VELADIUM_INGOT, CrystalKind.JACINTH),
		new TuningOffering(VeldarItems.LODESTAR, PersonalAnchor.LODESTAR, PersonalAnchor.TUNING, VeldarItems.VELADIUM_INGOT, CrystalKind.ROCK_CRYSTAL));
	private static final Identifier SETTLE_BEFORE_LEAVE = Veldar.id("crucible_settle_before_leave");
	private static final Map<GlobalPos, Rite> RITES = new HashMap<>();
	private static final Map<GlobalPos, Claim> CLAIMS = new HashMap<>();
	private static final Set<UUID> COMPLETED = new LinkedHashSet<>();
	private static final Map<GlobalPos, IntSupplier> FLAW_ROLLS_FOR_TEST = new HashMap<>();

	private CrucibleRiteService() {
	}

	public static void init() {
		CrucibleRiteReserve.init();
		SmallCrucibleRites.init();
		ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, baseDamage, damageTaken, blocked) -> {
			if (entity instanceof ServerPlayer player && damageTaken > 0.0F) {
				boolean pvp = source.getEntity() instanceof Player attacker && !attacker.getUUID().equals(player.getUUID());
				flag(player, pvp ? AbortFlag.PVP : AbortFlag.DAMAGE);
			}
		});
		ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
			if (entity instanceof ServerPlayer player) flag(player, AbortFlag.DEATH);
		});
		// The player list saves immediately after LEAVE, and ManaService cleans up runtime in the default phase.
		ServerPlayerEvents.LEAVE.addPhaseOrdering(SETTLE_BEFORE_LEAVE, Event.DEFAULT_PHASE);
		ServerPlayerEvents.LEAVE.register(SETTLE_BEFORE_LEAVE, CrucibleRiteService::onLeave);
		ServerLifecycleEvents.SERVER_STOPPING.register(server -> clear());
		ServerLifecycleEvents.SERVER_STARTING.register(server -> clear());
	}

	public record TuningOffering(Item artifact, Identifier master, Identifier tuning, Item offering, @Nullable CrystalKind crystal) {
		public Map<Direction, Offering> pattern() {
			var gift = new Offering(1, (stack, owner) -> stack.is(offering));
			if (crystal == null) return Map.of(Direction.EAST, gift);
			return Map.of(Direction.EAST, gift, Direction.NORTH,
				new Offering(TUNING_SHARDS, (stack, owner) -> stack.is(crystal.shard())));
		}
	}

	public static @Nullable TuningOffering tuningFor(ItemStack stack) {
		for (TuningOffering recipe : TUNINGS) {
			if (stack.is(recipe.artifact())) return recipe;
		}
		return null;
	}

	public static InteractionResult tuneFromHand(ServerPlayer player, CrucibleBlockEntity crucible, ItemStack offering) {
		TuningOffering recipe = tuningFor(crucible.getItem());
		if (recipe == null || !offering.is(recipe.offering())) return InteractionResult.PASS;
		if (recipe.crystal() != null) {
			Feedback.EMPTY.show(player);
			return InteractionResult.FAIL;
		}
		MasterRegistry registry = tuningRegistry(player, crucible, recipe);
		if (registry == null || Protection.needsKeeping(offering) || !promoteTuning(player, crucible, recipe)) {
			Feedback.REFUSED.show(player);
			return InteractionResult.FAIL;
		}
		offering.shrink(1);
		syncTuning(crucible, registry);
		return InteractionResult.SUCCESS;
	}

	/** An exact offering pair on the large ring selects repair on crouch-use. */
	public static InteractionResult repairFromPedestals(ServerPlayer player, CrucibleBlockEntity crucible) {
		ItemStack stack = crucible.getItem();
		if (stack.isEmpty()) return InteractionResult.PASS;
		ServerLevel level = player.level();
		BlockPos pos = crucible.getBlockPos();
		var ring = CrucibleStructure.findPedestals(level, pos, CrucibleLayout.LARGE);
		if (matchSingle(level, ring, REPAIR_OFFERINGS, player) == null) return InteractionResult.PASS;
		ArtifactData data = Artifacts.data(stack);
		var registry = MasterRegistry.get(level.getServer());
		MasterEntry entry = data == null ? null : AccessService.originalMasterEntry(stack, data, registry);
		if (entry == null || !level.mayInteract(player, pos)) {
			refuse(player, "owner");
			return InteractionResult.FAIL;
		}
		var definition = new CrucibleRiteCatalog.Definition(data.master().orElseThrow(), entry.stage(), 0,
			REPAIR_ETHER_COST, 0, REPAIR_OFFERINGS, null);
		return start(player, crucible, definition, true) ? InteractionResult.SUCCESS : InteractionResult.FAIL;
	}

	public static InteractionResult tuneFromPedestals(ServerPlayer player, CrucibleBlockEntity crucible) {
		ServerLevel level = player.level();
		var ring = CrucibleStructure.findPedestals(level, crucible.getBlockPos(), CrucibleLayout.LARGE);
		boolean useRing = hasOfferings(ring);
		List<PedestalAt> legacy = useRing ? List.of() : crucible.pedestals(level);
		var active = useRing ? ring : legacy.stream().map(PedestalAt::pedestal).toList();
		ArtifactData data = Artifacts.data(crucible.getItem());
		if (data != null && data.master().isPresent()) {
			Identifier master = data.master().orElseThrow();
			MasterEntry entry = MasterRegistry.get(level.getServer()).entry(master, data.instance());
			var second = SecondTuning.find(master);
			if (entry != null && entry.stage() == 3 && second.isPresent()) {
				var definition = second.orElseThrow();
				for (var addition : ThirdStageAdditions.recipes(master)) {
					var candidate = addition.definition(definition);
					var match = useRing ? matchHoning(level, ring, candidate.offerings(), player)
						: match(level, legacy, candidate.offerings(), player);
					if (match != null) {
						return start(player, crucible, candidate) ? InteractionResult.SUCCESS : InteractionResult.FAIL;
					}
				}
				// A memory offering selects the longer rite even if another ingredient is missing.
				var memory = definition.offerings().get(Direction.SOUTH);
				if (active.stream().anyMatch(at -> memory.matcher().test(at.getItem(), player))) {
					return start(player, crucible, definition) ? InteractionResult.SUCCESS : InteractionResult.FAIL;
				}
			}
		}
		TuningOffering recipe = tuningFor(crucible.getItem());
		if (recipe == null) return InteractionResult.PASS;
		var pattern = recipe.pattern();
		var match = useRing ? matchSingle(level, ring, pattern, player)
			: match(level, legacy, pattern, player);
		if (match == null) {
			boolean hasIngredient = active.stream().anyMatch(at -> matchesAny(at.getItem(), pattern, player));
			if (!hasIngredient) return InteractionResult.PASS;
			Feedback.EMPTY.show(player);
			return InteractionResult.FAIL;
		}
		MasterRegistry registry = tuningRegistry(player, crucible, recipe);
		if (registry == null) {
			Feedback.REFUSED.show(player);
			return InteractionResult.FAIL;
		}
		GlobalPos centre = GlobalPos.of(player.level().dimension(), crucible.getBlockPos());
		List<BlockPos> positions = match.positions();
		UUID nonce = UUID.randomUUID();
		if (!tryClaim(centre, nonce, positions)) {
			Feedback.WAIT.show(player);
			return InteractionResult.FAIL;
		}
		try {
			if (!promoteTuning(player, crucible, recipe)) {
				Feedback.REFUSED.show(player);
				return InteractionResult.FAIL;
			}
			for (var offering : match.offerings()) {
				var pedestal = (PedestalBlockEntity) level.getBlockEntity(offering.pos());
				pedestal.consumeForRite(nonce, offering.cost().count());
			}
			syncTuning(crucible, registry);
			Feedback.DONE.show(player);
			return InteractionResult.SUCCESS;
		} finally {
			releaseClaims(centre, nonce, positions);
		}
	}

	private static boolean matchesAny(ItemStack stack, Map<Direction, Offering> pattern, ServerPlayer player) {
		return pattern.values().stream().anyMatch(cost -> cost.matcher().test(stack, player));
	}

	private static @Nullable PedestalAt pedestalOn(List<PedestalAt> layout, Direction direction) {
		for (var pedestal : layout) {
			if (pedestal.direction() == direction) return pedestal;
		}
		return null;
	}

	private static @Nullable MasterRegistry tuningRegistry(ServerPlayer player, CrucibleBlockEntity crucible, TuningOffering recipe) {
		ServerLevel level = player.level();
		if (crucible.getLevel() != level || crucible.isRemoved() || level.getBlockEntity(crucible.getBlockPos()) != crucible) return null;
		UUID owner = player.getUUID();
		ItemStack stack = crucible.getItem();
		ArtifactData data = Artifacts.data(stack);
		if (data == null || data.schema() > ArtifactSchema.CURRENT || stack.getCount() != 1
			|| data.master().filter(recipe.master()::equals).isEmpty() || !crucible.canTakeItem(owner, false)) return null;
		MasterRegistry registry = MasterRegistry.get(level.getServer());
		MasterEntry original = AccessService.originalMasterEntry(stack, data, registry);
		return original != null && original.opal().isPresent() && original.isOwner(owner) ? registry : null;
	}

	private static boolean promoteTuning(ServerPlayer player, CrucibleBlockEntity crucible, TuningOffering recipe) {
		UUID instance = Artifacts.data(crucible.getItem()).instance();
		return MasterService.promote(player.level().getServer(), recipe.master(), instance, new MasterService.Promotion.Tuning(recipe.tuning()),
			MasterService.PromoteSource.RITE, false).changed();
	}

	private static void syncTuning(CrucibleBlockEntity crucible, MasterRegistry registry) {
		Reconciler.reconcile(crucible.getItem(), null, registry);
		crucible.syncAfterTuning();
	}

	public static boolean start(ServerPlayer owner, CrucibleBlockEntity crucible) {
		ArtifactData data = Artifacts.data(crucible.getItem());
		if (data == null || data.master().isEmpty()) return refuse(owner, "owner");
		Identifier master = data.master().orElseThrow();
		MasterEntry entry = MasterRegistry.get(owner.level().getServer()).entry(master, data.instance());
		if (entry == null) return refuse(owner, "owner");
		return CrucibleRiteCatalog.find(master, entry.stage())
			.map(definition -> start(owner, crucible, definition)).orElseGet(() -> refuse(owner, "data"));
	}

	private static boolean start(ServerPlayer owner, CrucibleBlockEntity crucible, CrucibleRiteCatalog.Definition definition) {
		return start(owner, crucible, definition, false);
	}

	private static boolean start(ServerPlayer owner, CrucibleBlockEntity crucible,
			CrucibleRiteCatalog.Definition definition, boolean repair) {
		ServerLevel level = owner.level();
		BlockPos pos = crucible.getBlockPos();
		if (crucible.getLevel() != level || crucible.isRemoved() || level.getBlockEntity(pos) != crucible
			|| !near(owner, pos, OWNER_RADIUS)) return refuse(owner, "owner");
		GlobalPos centre = GlobalPos.of(level.dimension(), pos);
		if (RITES.containsKey(centre)) return true;
		ItemStack centreStack = crucible.getItem();
		ArtifactData data = Artifacts.data(centreStack);
		Identifier master = definition.master();
		MasterRegistry registry = MasterRegistry.get(level.getServer());
		MasterEntry entry = data == null ? null : AccessService.originalMasterEntry(centreStack, data, registry);
		if (data == null || data.master().filter(master::equals).isEmpty() || entry == null
			|| !crucible.isMasterOwner(centreStack, owner.getUUID())
			|| (repair ? !canRepair(centreStack, master, data) : !canComplete(owner, entry, definition))
			|| definition.requiredStage() >= 2 && data.schema() > ArtifactSchema.CURRENT) {
			return refuse(owner, "owner");
		}
		int reserve = repair ? 0 : CrucibleRiteRules.reserve(owner);
		if (reserve < definition.reserveGate()) return refuse(owner, "reserve");
		int price = definition.price(reserve);
		CrucibleRitePayment payment = CrucibleRitePayment.of(repair ? List.of(owner) : initialPayers(level, pos, owner, entry), price);
		if (!payment.canPay()) return refuse(owner, "ether");
		var match = match(level, crucible, definition, owner);
		if (match == null) {
			boolean oldLayout = definition.tuning() == null
				&& CrucibleStructure.findPedestals(level, pos, CrucibleLayout.LARGE).isEmpty()
				&& !CrucibleStructure.findPedestals(level, pos, CrucibleLayout.LEGACY_LARGE).isEmpty();
			return refuse(owner, oldLayout ? "old_layout" : "pedestals");
		}
		boolean fullRing = match.pedestals().size() == CrucibleLayout.LARGE.pedestals().size();
		int corners = fullRing ? CrucibleStructure.stabilizerMask(level, pos) : 0;
		if (corners < 0) return refuse(owner, "pedestals");

		UUID nonce = UUID.randomUUID();
		List<BlockPos> positions = match.positions();
		if (!tryClaim(centre, nonce, positions)) return refuse(owner, "busy");
		List<ItemStack> snapshots = match.pedestals().stream().map(at -> at.getItem().copy()).toList();
		var positionsForBalance = fullRing ? snapshots : legacyBalanceSlots(pos, match);
		var balance = LargeCrucibleBalance.measure(positionsForBalance, Integer.bitCount(corners), DURATION_TICKS);
		int duration = definition.tuning() == null ? balance.duration() : DURATION_TICKS;
		Rite rite = new Rite(centre, nonce, owner, master, data.instance(), entry.instance(), entry.revision(), definition, repair,
			price, payment, positions, match.offerings(), snapshots, level.getGameTime(), corners, duration, balance.stability());
		RITES.put(centre, rite);
		crucible.invalidateStrike();
		CrucibleLighting.set(level, centre.pos(), true);
		for (var offering : rite.offerings) CrucibleLighting.set(level, offering.pos(), true);
		if (rite.large()) {
			animatePromotion(crucible, match, rite, balance.stability());
			Feedback.RITE.show(owner);
			if (repair) {
				Veldar.LOGGER.debug("Repair of {} at {} started with duration {} ticks", master, centre, duration);
			} else {
				Veldar.LOGGER.debug("Promotion of {} to stage {} at {} started with {} stabilizers, stability {} and duration {} ticks",
					master, definition.requiredStage() + 1, centre, Integer.bitCount(corners), balance.stability(), balance.duration());
			}
		} else if (definition.requiredStage() >= 2) {
			Feedback.WAIT.show(owner);
		}
		return true;
	}

	private static List<ItemStack> legacyBalanceSlots(BlockPos centre, Match match) {
		return CLOCKWISE.stream().map(side -> match.pedestals().stream().filter(at -> {
			var offset = at.getBlockPos().subtract(centre);
			return Integer.signum(offset.getX()) == side.getStepX() && Integer.signum(offset.getZ()) == side.getStepZ();
		}).findFirst().map(PedestalBlockEntity::getItem).orElse(ItemStack.EMPTY)).toList();
	}

	private static boolean canRepair(ItemStack stack, Identifier master, ArtifactData data) {
		return stack.isDamaged() && data.schema() <= ArtifactSchema.CURRENT && !Recall.pending(master, data.instance());
	}

	private static boolean canComplete(ServerPlayer owner, MasterEntry entry, CrucibleRiteCatalog.Definition definition) {
		if (!entry.isOwner(owner.getUUID()) || entry.stage() != definition.requiredStage()) return false;
		Identifier tuning = definition.tuning();
		if (tuning != null) {
			return MasterService.tuningStatus(definition.master(), entry, tuning) == MasterService.PromoteStatus.CHANGED
				&& ThirdStageAdditions.allows(definition.master(), tuning, entry);
		}
		int targetStage = definition.requiredStage() + 1;
		return CrucibleRiteReserve.available(owner, entry.instance(), targetStage)
			&& MasterService.ritePreflight(owner.level().getServer(), definition.master(), entry.instance(), owner.getUUID(),
				entry.revision(), targetStage);
	}

	private static final List<Direction> CLOCKWISE = List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST);

	// Directions in recipe data are relative to the drawing. Keep physical positions in recipe order
	// so pull effects, claims and debits refer to the same offering after a rotation.
	private record OfferingAt(BlockPos pos, Offering cost) {
	}

	private record Match(List<PedestalBlockEntity> pedestals, List<OfferingAt> offerings) {
		List<BlockPos> positions() {
			return pedestals.stream().map(BlockEntity::getBlockPos).toList();
		}
	}

	private static @Nullable Match match(ServerLevel level, CrucibleBlockEntity crucible,
			CrucibleRiteCatalog.Definition definition, ServerPlayer owner) {
		var pedestals = CrucibleStructure.findPedestals(level, crucible.getBlockPos(), CrucibleLayout.LARGE);
		if (definition.tuning() != null) {
			// An occupied large ring takes precedence over any legacy placements.
			if (!hasOfferings(pedestals)) return match(level, crucible.pedestals(level), definition.offerings(), owner);
			return matchHoning(level, pedestals, definition.offerings(), owner);
		}
		return matchSingle(level, pedestals, definition.offerings(), owner);
	}

	private static @Nullable Match matchHoning(ServerLevel level,
			List<PedestalBlockEntity> pedestals, Map<Direction, Offering> pattern, ServerPlayer owner) {
		// In the old layout the memory was one homogeneous stack. Keep that requirement.
		for (Item item : List.of(VeldarItems.SENSITIVE_THREAD, VeldarItems.CHIME)) {
			var singlePattern = new java.util.EnumMap<Direction, Offering>(pattern);
			var memory = pattern.get(Direction.SOUTH);
			singlePattern.put(Direction.SOUTH, new Offering(memory.count(), (stack, player) -> stack.is(item)));
			var result = matchSingle(level, pedestals, singlePattern, owner);
			if (result != null) return result;
		}
		return null;
	}

	private static boolean hasOfferings(List<PedestalBlockEntity> pedestals) {
		return pedestals.stream().anyMatch(at -> !at.getItem().isEmpty());
	}

	private static @Nullable Match matchSingle(ServerLevel level, List<PedestalBlockEntity> pedestals,
			Map<Direction, Offering> pattern, ServerPlayer owner) {
		if (pedestals.isEmpty()) return null;
		var costs = new ArrayList<Offering>();
		for (Direction direction : CLOCKWISE) {
			Offering cost = pattern.get(direction);
			if (cost == null) continue;
			var unit = new Offering(1, cost.matcher());
			for (int i = 0; i < cost.count(); i++) costs.add(unit);
		}
		var occupied = pedestals.stream().filter(at -> !at.getItem().isEmpty()).toList();
		if (occupied.size() != costs.size()) return null;
		var stacks = occupied.stream().map(PedestalBlockEntity::getItem).toList();
		for (int i = 0; i < stacks.size(); i++) {
			ItemStack stack = stacks.get(i);
			if (stack.getCount() != 1 || Protection.needsKeeping(stack)
					|| !level.mayInteract(owner, occupied.get(i).getBlockPos())) return null;
		}
		var positions = CrucibleOfferingMatch.assign(costs.size(), occupied.size(),
			(cost, pedestal) -> costs.get(cost).matches(stacks.get(pedestal), owner));
		if (positions.isEmpty()) return null;
		var offerings = new ArrayList<OfferingAt>(costs.size());
		var assigned = positions.orElseThrow();
		for (int i = 0; i < assigned.size(); i++) {
			offerings.add(new OfferingAt(occupied.get(assigned.get(i)).getBlockPos(), costs.get(i)));
		}
		return new Match(pedestals, offerings);
	}

	private static void animatePromotion(CrucibleBlockEntity crucible, Match match, Rite rite, int stability) {
		var positions = rite.offerings.stream().map(OfferingAt::pos).toList();
		int primaryColor = StationCrystalColors.of(crucible.getItem(), SmallCrucibleAnimation.DEFAULT_COLOR);
		var colors = positions.stream().map(pos -> {
			ItemStack stack = rite.snapshots.get(rite.pedestals.indexOf(pos));
			return StationCrystalColors.of(stack, primaryColor);
		}).toList();
		crucible.setSmallAnimation(new SmallCrucibleAnimation(rite.startTick, rite.duration, positions, -1, true, colors, stability, true));
		for (var at : match.pedestals()) {
			int index = positions.indexOf(at.getBlockPos());
			if (index >= 0) {
				at.setSmallAnimation(new SmallCrucibleAnimation(rite.startTick, rite.duration, positions,
					index, true, colors, stability, true));
			}
		}
	}

	private static @Nullable Match match(ServerLevel level, List<PedestalAt> layout, Map<Direction, Offering> pattern, ServerPlayer owner) {
		rotation:
		for (Rotation rotation : Rotation.values()) {
			var ordered = new ArrayList<PedestalBlockEntity>(4);
			var costs = new ArrayList<OfferingAt>(4);
			for (Direction role : CLOCKWISE) {
				var at = pedestalOn(layout, rotation.rotate(role));
				var cost = pattern.get(role);
				if (cost == null) {
					if (at != null && !at.pedestal().getItem().isEmpty()) continue rotation;
					continue;
				}
				if (at == null) continue rotation;
				ItemStack stack = at.pedestal().getItem();
				if (!cost.matches(stack, owner) || Protection.needsKeeping(stack)
						|| !level.mayInteract(owner, at.pos())) continue rotation;
				ordered.add(at.pedestal());
				costs.add(new OfferingAt(at.pos(), cost));
			}
			return new Match(ordered, costs);
		}
		return null;
	}

	public static void tick(CrucibleBlockEntity crucible) {
		if (!(crucible.getLevel() instanceof ServerLevel level)) return;
		GlobalPos centre = GlobalPos.of(level.dimension(), crucible.getBlockPos());
		if (SmallCrucibleRites.tick(level, centre)) return;
		Rite rite = RITES.get(centre);
		if (rite == null) return;
		AbortFlag flag = rite.abortFlag;
		if (flag != null) {
			if (flag == AbortFlag.PVP) Feedback.STOPPED.show(rite.owner);
			finishAbort(rite, flag == AbortFlag.PVP ? null : flag.messageKey());
			return;
		}
		ServerPlayer online = owner(level, rite.owner.getUUID());
		if (online == null && rite.owner.level() == level && !rite.owner.isRemoved()) online = rite.owner;
		if (online == null || !online.isAlive()) {
			finishAbort(rite, "failed");
			return;
		}
		if (!near(online, rite.centre.pos(), OWNER_RADIUS)) {
			finishAbort(rite, "failed");
			return;
		}
		rite.elapsed++;
		rite.activeHelpers.removeIf(player -> !eligibleHelper(player, level, centre.pos()));
		if (rite.elapsed >= rite.duration) {
			commit(rite, crucible, online);
			return;
		}
		if (rite.elapsed % 20 == 0 && !validStructure(rite, crucible, online)) {
			finishAbort(rite, null);
			return;
		}
		if (rite.large() && !rite.repair && rite.definition.requiredStage() == 2 && rite.elapsed == rite.offeringEnd(1)) {
			rite.risen.addAll(RitualRisen.spawn(level, rite.centre.pos(), online));
		}
		runVisual(rite, crucible, level);
	}

	private static void runVisual(Rite rite, CrucibleBlockEntity crucible, ServerLevel level) {
		if (rite.large()) {
			while (rite.absorbed < rite.offerings.size() && rite.elapsed >= rite.offeringEnd(rite.absorbed + 1)) {
				CrucibleLighting.set(level, rite.offerings.get(rite.absorbed++).pos(), false);
			}
			int etherStart = rite.cancellationCutoff();
			if (rite.elapsed >= etherStart && rite.elapsed < rite.tickAt(SmallCrucibleAnimation.PROMOTION_RISE_START)) {
				CrucibleVisuals.sendRiteEther(crucible, level, rite.owner, rite.elapsed - etherStart);
			}
		} else if (rite.elapsed < Math.min(rite.offerings.size() * 20, BEAM_END_TICK)) {
			int pullTicks = Math.min(rite.offerings.size() * 20, BEAM_END_TICK);
			int step = rite.elapsed * rite.offerings.size() * 20 / pullTicks;
			int nextStep = (rite.elapsed + 1) * rite.offerings.size() * 20 / pullTicks;
			int index = step / 20;
			BlockPos pos = rite.offerings.get(index).pos();
			CrucibleVisuals.sendRitePull(crucible, level, pos, step % 20);
			if (nextStep / 20 > index) {
				setHidden(rite, pos, true);
				CrucibleLighting.set(level, pos, false);
			}
		} else if (rite.elapsed >= BEAM_END_TICK && rite.elapsed < 120) {
			CrucibleVisuals.sendRiteEther(crucible, level, rite.owner, rite.elapsed - BEAM_END_TICK);
		} else if (rite.elapsed >= 120) {
			CrucibleVisuals.sendRiteRise(crucible, level, rite.elapsed - 120);
		}
	}

	private static void commit(Rite rite, CrucibleBlockEntity crucible, ServerPlayer online) {
		if (COMPLETED.contains(rite.nonce) || RITES.get(rite.centre) != rite) return;
		ServerLevel level = (ServerLevel) crucible.getLevel();
		MasterEntry current = MasterRegistry.get(level.getServer()).entry(rite.master, rite.registryInstance);
		if (current == null || !validCentreAndClaims(rite, crucible, online)) {
			finishAbort(rite, null);
			return;
		}
		if (!rite.repair && CrucibleRiteRules.reserve(online) < rite.definition.reserveGate()) {
			refuse(online, "reserve");
			finishAbort(rite, null);
			return;
		}
		CrucibleRitePayment payment = paymentWithActiveHelpers(rite, rite.initialPayment, online, level);
		if (!payment.canPay()) {
			refuse(online, "ether");
			finishAbort(rite, null);
			return;
		}
		if (rite.repair) {
			if (!validPedestals(rite, crucible, online)) {
				finishAbort(rite, null);
				return;
			}
			COMPLETED.add(rite.nonce);
			trimCompleted();
			payment.spend();
			consumeOfferings(rite, level);
			crucible.getItem().setDamageValue(0);
			crucible.syncAfterRite(rite.nonce);
			Feedback.DONE.show(online);
			finish(rite);
			return;
		}
		int targetStage = rite.definition.requiredStage() + 1;
		Identifier tuning = rite.definition.tuning();
		Notch notch = riteNotch(rite.definition, level, online);
		ItemStack centre = crucible.getItem();
		ItemStack notchProbe = centre.copy();
		if (!validPedestals(rite, crucible, online) || !canComplete(online, current, rite.definition)
			|| (notch != null && !Artifacts.addNotch(notchProbe, notch))) {
			finishAbort(rite, null);
			return;
		}

		COMPLETED.add(rite.nonce);
		trimCompleted();
		CrucibleFlaw flaw = CrucibleFlaw.roll(rite.definition, rite.stability, () -> {
			IntSupplier roll = FLAW_ROLLS_FOR_TEST.get(rite.centre);
			return roll == null ? level.getRandom().nextInt(CrucibleFlaw.ROLL_BOUND) : roll.getAsInt();
		});
		if (flaw != CrucibleFlaw.NONE) {
			finishFlawedRite(rite, crucible, online, current, flaw);
			return;
		}
		consumeOfferings(rite, level);
		payment.spend();
		MasterService.PromoteResult promoted = tuning != null
			? MasterService.promote(level.getServer(), rite.master, rite.registryInstance,
				new MasterService.Promotion.Tuning(tuning), MasterService.PromoteSource.RITE, false)
			: MasterService.promoteRite(level.getServer(), rite.master, rite.registryInstance,
				online.getUUID(), rite.revision, targetStage);
		if (!promoted.changed()) {
			throw new IllegalStateException("preflighted crucible promotion did not change: " + promoted.status());
		}
		if (tuning == null) CrucibleRiteReserve.award(online, rite.registryInstance, targetStage);
		if (notch != null && !Artifacts.addNotch(centre, notch)) {
			throw new IllegalStateException("preflighted crucible notch did not fit");
		}
		Reconciler.reconcile(centre, online, MasterRegistry.get(level.getServer()));
		crucible.syncAfterRite(rite.nonce);
		Feedback.DONE.show(online);
		finish(rite);
	}

	private static void consumeOfferings(Rite rite, ServerLevel level) {
		for (var offering : rite.offerings) {
			var pedestal = (PedestalBlockEntity) level.getBlockEntity(offering.pos());
			pedestal.consumeForRite(rite.nonce, offering.cost().count());
		}
	}

	private static void finishFlawedRite(Rite rite, CrucibleBlockEntity crucible, ServerPlayer owner,
			MasterEntry entry, CrucibleFlaw flaw) {
		ServerLevel level = owner.level();
		BlockPos centre = rite.centre.pos();
		boolean applied = switch (flaw) {
			case DROP -> dropOffering(rite, level);
			case SENSITIVES -> !RitualRisen.spawnAfterFlaw(level, centre, owner).isEmpty();
			case BLIGHT -> ObeliskCorruption.stainFromCrucible(level, centre, owner);
			case SPOILED_OPAL -> spoilOpal(rite, crucible, level, owner, entry);
			case NONE -> throw new IllegalArgumentException("Expected a crucible flaw");
		};
		CrucibleFlaw outcome = flaw;
		if (!applied && flaw != CrucibleFlaw.DROP) {
			outcome = CrucibleFlaw.DROP;
			applied = dropOffering(rite, level);
		}
		if (applied) {
			penaltyPayment(rite, owner, level).spend();
			Feedback.REFUSED.show(owner);
		} else {
			Feedback.STOPPED.show(owner);
		}
		Veldar.LOGGER.info("Crucible flaw at {} for {}: rolled {}, applied {}, stability {}", rite.centre, rite.master, flaw,
			applied ? outcome : CrucibleFlaw.NONE, rite.stability);
		finish(rite);
	}

	private static boolean dropOffering(Rite rite, ServerLevel level) {
		for (var offering : rite.offerings) {
			if (!(level.getBlockEntity(offering.pos()) instanceof PedestalBlockEntity pedestal)) continue;
			ItemStack gift = pedestal.getItem().copyWithCount(1);
			if (gift.isEmpty() || Protection.needsKeeping(gift)) continue;
			if (drop(level, offering.pos(), gift) == null) continue;
			pedestal.consumeForRite(rite.nonce, 1);
			return true;
		}
		return false;
	}

	private static boolean spoilOpal(Rite rite, CrucibleBlockEntity crucible, ServerLevel level, ServerPlayer owner,
			MasterEntry entry) {
		if (entry.opal().isEmpty()) return false;
		ItemEntity residue = drop(level, rite.centre.pos(), new ItemStack(VeldarItems.SPOILED_OPAL));
		if (residue == null) return false;
		var registry = MasterRegistry.get(level.getServer());
		if (!registry.changeOpal(rite.master, entry, Optional.empty())) {
			residue.discard();
			return false;
		}
		Reconciler.reconcile(crucible.getItem(), owner, registry);
		crucible.syncAfterRite(rite.nonce);
		return true;
	}

	private static @Nullable ItemEntity drop(ServerLevel level, BlockPos pos, ItemStack stack) {
		BlockPos spawn = pos.above();
		if (!level.isInWorldBounds(spawn)) return null;
		var state = level.getBlockState(spawn);
		if (state.is(BlockTags.FIRE) || state.getFluidState().is(FluidTags.LAVA)) return null;
		ItemEntity drop = new ItemEntity(level, spawn.getX() + 0.5, spawn.getY() + 0.1, spawn.getZ() + 0.5, stack);
		drop.setDefaultPickUpDelay();
		return level.getWorldBorder().isWithinBounds(drop.getBoundingBox()) && level.noCollision(drop, drop.getBoundingBox())
			&& level.addFreshEntity(drop) && !drop.isRemoved() ? drop : null;
	}

	private static @Nullable Notch riteNotch(CrucibleRiteCatalog.Definition definition, ServerLevel level, ServerPlayer owner) {
		Identifier tuning = definition.tuning();
		if (tuning != null && !SecondTuning.find(definition.master()).orElseThrow().tuning().equals(tuning)) return null;
		String key = tuning != null ? "second_tuning" : definition.requiredStage() == 2 ? "remembers" : "learned_hand";
		int day = Notch.day(level.getServer());
		return new Notch(key, List.of(Integer.toString(day + 1)), day, Optional.of(owner.getUUID()), true);
	}

	private static boolean validStructure(Rite rite, CrucibleBlockEntity crucible, ServerPlayer online) {
		return validCentreAndClaims(rite, crucible, online) && validPedestals(rite, crucible, online);
	}

	private static boolean validCentreAndClaims(Rite rite, CrucibleBlockEntity crucible, ServerPlayer online) {
		if (!(crucible.getLevel() instanceof ServerLevel level) || crucible.isRemoved()) return false;
		GlobalPos centre = GlobalPos.of(level.dimension(), crucible.getBlockPos());
		if (!centre.equals(rite.centre) || !claims(rite)) return false;
		ItemStack stack = crucible.getItem();
		ArtifactData data = Artifacts.data(stack);
		if (data == null || data.master().isEmpty() || !data.master().orElseThrow().equals(rite.master)
			|| !data.instance().equals(rite.instance) || stack.getCount() != 1
			|| !crucible.isMasterOwner(stack, online.getUUID())) return false;
		MasterRegistry registry = MasterRegistry.get(level.getServer());
		MasterEntry entry = registry.entry(rite.master, rite.registryInstance);
		if ((rite.repair || rite.definition.requiredStage() >= 2) && (data.schema() > ArtifactSchema.CURRENT
			|| AccessService.originalMasterEntry(stack, data, registry) == null)) return false;
		if (rite.repair && (!canRepair(stack, rite.master, data) || !level.mayInteract(online, centre.pos()))) return false;
		return entry != null && entry.stage() == rite.definition.requiredStage() && entry.revision() == rite.revision
			&& entry.instance().equals(rite.registryInstance) && entry.isOwner(online.getUUID());
	}

	private static boolean validPedestals(Rite rite, CrucibleBlockEntity crucible, ServerPlayer online) {
		if (!(crucible.getLevel() instanceof ServerLevel level)) return false;
		if (rite.pedestals.size() == CrucibleLayout.LARGE.pedestals().size()
				&& CrucibleStructure.stabilizerMask(level, rite.centre.pos()) != rite.stabilizers) return false;
		var match = match(level, crucible, rite.definition, online);
		if (match == null || !match.positions().equals(rite.pedestals)) return false;
		for (int i = 0; i < match.pedestals().size(); i++) {
			if (!ItemStack.matches(rite.snapshots.get(i), match.pedestals().get(i).getItem())) return false;
		}
		return true;
	}

	private static List<ServerPlayer> initialPayers(ServerLevel level, BlockPos centre, ServerPlayer owner, MasterEntry entry) {
		List<ServerPlayer> players = new ArrayList<>(4);
		players.add(owner);
		level.players().stream()
			.filter(candidate -> !candidate.getUUID().equals(owner.getUUID()))
			.filter(candidate -> entry.grants(candidate.getUUID()) && eligibleHelper(candidate, level, centre))
			.sorted(Comparator.comparing(candidate -> candidate.getUUID().toString()))
			.limit(3)
			.forEach(players::add);
		return players;
	}

	private static boolean eligibleHelper(ServerPlayer player, ServerLevel level, BlockPos centre) {
		return player.level() == level && !player.isRemoved() && player.isAlive() && player.isCrouching()
			&& near(player, centre, HELPER_RADIUS);
	}

	private static CrucibleRitePayment paymentWithActiveHelpers(Rite rite, CrucibleRitePayment payment,
			ServerPlayer owner, ServerLevel level) {
		rite.activeHelpers.removeIf(player -> !eligibleHelper(player, level, rite.centre.pos()));
		return payment.retain(owner, rite.activeHelpers);
	}

	private static @Nullable ServerPlayer owner(ServerLevel level, UUID id) {
		Player player = level.getPlayerByUUID(id);
		return player instanceof ServerPlayer serverPlayer ? serverPlayer : null;
	}

	private static boolean near(ServerPlayer player, BlockPos centre, double radius) {
		return player.distanceToSqr(centre.getX() + 0.5, centre.getY() + 0.5, centre.getZ() + 0.5) <= radius * radius;
	}

	private static boolean claims(Rite rite) {
		if (!new Claim(rite.centre, rite.nonce).equals(CLAIMS.get(rite.centre))) return false;
		for (BlockPos pedestal : rite.pedestals) {
			Claim claim = CLAIMS.get(GlobalPos.of(rite.centre.dimension(), pedestal));
			if (claim == null || !claim.nonce.equals(rite.nonce)) return false;
		}
		return true;
	}

	static boolean tryClaim(GlobalPos centre, UUID nonce, List<BlockPos> pedestals) {
		if (CLAIMS.containsKey(centre)) return false;
		List<GlobalPos> members = pedestals.stream().map(pos -> GlobalPos.of(centre.dimension(), pos)).toList();
		for (GlobalPos member : members) {
			if (CLAIMS.containsKey(member)) return false;
		}
		Claim claim = new Claim(centre, nonce);
		CLAIMS.put(centre, claim);
		for (GlobalPos member : members) CLAIMS.put(member, claim);
		return true;
	}

	static void releaseClaims(GlobalPos centre, UUID nonce, List<BlockPos> pedestals) {
		Claim claim = new Claim(centre, nonce);
		for (BlockPos pos : pedestals) CLAIMS.remove(GlobalPos.of(centre.dimension(), pos), claim);
		CLAIMS.remove(centre, claim);
	}

	public static boolean isClaimedBySmallRite(BlockEntity entity) {
		if (entity.getLevel() == null) return false;
		Claim claim = CLAIMS.get(GlobalPos.of(entity.getLevel().dimension(), entity.getBlockPos()));
		return claim != null && SmallCrucibleRites.isActive(claim.centre);
	}

	public static boolean isClaimed(BlockEntity entity) {
		return entity.getLevel() != null && CLAIMS.containsKey(GlobalPos.of(entity.getLevel().dimension(), entity.getBlockPos()));
	}

	public static boolean claimMatches(BlockEntity entity, UUID nonce) {
		if (entity.getLevel() == null) return false;
		Claim claim = CLAIMS.get(GlobalPos.of(entity.getLevel().dimension(), entity.getBlockPos()));
		return claim != null && claim.nonce.equals(nonce);
	}

	public static void onRemoved(ServerLevel level, BlockPos pos) {
		GlobalPos removed = GlobalPos.of(level.dimension(), pos);
		Rite direct = RITES.get(removed);
		if (direct != null) {
			finishAbort(direct, null);
			return;
		}
		Claim claim = CLAIMS.get(removed);
		if (claim != null) {
			if (SmallCrucibleRites.abort(claim.centre)) return;
			Rite rite = RITES.get(claim.centre);
			if (rite != null) finishAbort(rite, null);
			else CLAIMS.remove(removed);
		}
	}

	public static boolean shiftCancel(ServerPlayer player, CrucibleBlockEntity crucible) {
		if (!(crucible.getLevel() instanceof ServerLevel level)) return false;
		Rite rite = RITES.get(GlobalPos.of(level.dimension(), crucible.getBlockPos()));
		if (rite == null) return false;
		if (!rite.owner.getUUID().equals(player.getUUID())) {
			Feedback.WAIT.show(player);
			return true;
		}
		if (rite.elapsed < rite.cancellationCutoff()) {
			Feedback.STOPPED.show(player);
			finishAbort(rite, null);
		}
		return true;
	}

	private static void finishAbort(Rite rite, @Nullable String penalty) {
		if (RITES.get(rite.centre) != rite) return;
		if (penalty != null && rite.repair) {
			if (!rite.owner.isRemoved()) Feedback.STOPPED.show(rite.owner);
		} else if (penalty != null) {
			boolean paid = spendPenalty(rite);
			if (!rite.owner.isRemoved()) (paid ? Feedback.REFUSED : Feedback.STOPPED).show(rite.owner);
		}
		finish(rite);
	}

	private static boolean spendPenalty(Rite rite) {
		ServerLevel level = rite.owner.level().getServer().getLevel(rite.centre.dimension());
		BlockPos pos = rite.centre.pos();
		if (level == null || !level.hasChunkAt(pos)
			|| !(level.getBlockEntity(pos) instanceof CrucibleBlockEntity crucible)
			|| !validStructure(rite, crucible, rite.owner)) return false;
		CrucibleRitePayment payment = penaltyPayment(rite, rite.owner, level);
		if (!payment.canPay()) return false;
		payment.spend();
		return true;
	}

	private static CrucibleRitePayment penaltyPayment(Rite rite, ServerPlayer owner, ServerLevel level) {
		var halfPrice = CrucibleRitePayment.of(rite.initialPayment.players(), Math.ceilDiv(rite.price, 2));
		return paymentWithActiveHelpers(rite, halfPrice, owner, level);
	}

	private static void finish(Rite rite) {
		rite.risen.forEach(SensitiveMob::discard);
		ServerLevel centreLevel = rite.owner.level().getServer().getLevel(rite.centre.dimension());
		if (centreLevel != null) {
			BlockPos pos = rite.centre.pos();
			if (centreLevel.hasChunkAt(pos) && centreLevel.getBlockEntity(pos) instanceof CrucibleBlockEntity crucible) {
				crucible.setRiteRise(0);
				crucible.invalidateStrike();
				if (rite.large()) crucible.setSmallAnimation(null);
			}
			CrucibleLighting.set(centreLevel, pos, false);
			for (var offering : rite.offerings) {
				BlockPos pedestal = offering.pos();
				CrucibleLighting.set(centreLevel, pedestal, false);
				if (rite.large()) {
					if (CrucibleStructure.loadedEntity(centreLevel, pedestal) instanceof PedestalBlockEntity at) {
						at.setSmallAnimation(null);
					}
				} else {
					setHidden(rite, pedestal, false);
				}
			}
		}
		RITES.remove(rite.centre);
		releaseClaims(rite.centre, rite.nonce, rite.pedestals);
	}

	private static void setHidden(Rite rite, BlockPos pos, boolean hidden) {
		ServerLevel level = rite.owner.level().getServer().getLevel(rite.centre.dimension());
		if (level == null) return;
		if (level.hasChunkAt(pos) && level.getBlockEntity(pos) instanceof PedestalBlockEntity pedestal) {
			pedestal.setRiteHidden(rite.nonce, hidden);
		}
	}

	private static void flag(ServerPlayer player, AbortFlag flag) {
		for (Rite rite : RITES.values()) {
			if (rite.owner.getUUID().equals(player.getUUID())) {
				if (rite.abortFlag != AbortFlag.PVP) rite.abortFlag = flag;
			} else {
				rite.activeHelpers.remove(player);
			}
		}
	}

	private static void onLeave(ServerPlayer player) {
		UUID id = player.getUUID();
		// The integrated server closes when its local owner leaves. Treat Save and Quit like a server stop.
		boolean closingWorld = player.level().getServer().isSingleplayerOwner(player.nameAndId());
		for (Rite rite : List.copyOf(RITES.values())) {
			if (rite.owner.getUUID().equals(id)) {
				AbortFlag reason = rite.abortFlag == null ? AbortFlag.LOGOUT : rite.abortFlag;
				finishAbort(rite, closingWorld ? null : reason.messageKey());
			} else {
				rite.activeHelpers.remove(player);
			}
		}
		SmallCrucibleRites.onLeave(player);
	}

	private static boolean refuse(ServerPlayer player, String reason) {
		Veldar.LOGGER.debug("Crucible rite refused for {}: {}", player.getUUID(), reason);
		Feedback sign = switch (reason) {
			case "busy" -> Feedback.WAIT;
			case "ether", "pedestals", "reserve" -> Feedback.EMPTY;
			default -> Feedback.REFUSED;
		};
		sign.show(player);
		return false;
	}

	public static boolean commitNonceForTest(ServerLevel level, BlockPos pos, UUID nonce) {
		GlobalPos centre = GlobalPos.of(level.dimension(), pos);
		Rite rite = RITES.get(centre);
		if (rite == null || !rite.nonce.equals(nonce) || COMPLETED.contains(nonce)
			|| !(level.getBlockEntity(pos) instanceof CrucibleBlockEntity crucible)) return false;
		ServerPlayer online = owner(level, rite.owner.getUUID());
		if (online == null && rite.owner.level() == level && !rite.owner.isRemoved()) online = rite.owner;
		if (online == null) return false;
		commit(rite, crucible, online);
		return COMPLETED.contains(nonce);
	}

	public static Optional<DebugState> state(ServerLevel level, BlockPos pos) {
		Rite rite = RITES.get(GlobalPos.of(level.dimension(), pos));
		if (rite == null) return Optional.empty();
		List<GlobalPos> claims = CLAIMS.entrySet().stream()
			.filter(entry -> entry.getValue().nonce.equals(rite.nonce))
			.map(Map.Entry::getKey).sorted(Comparator.comparing(GlobalPos::toString)).toList();
		return Optional.of(new DebugState(rite.nonce, rite.phase(), rite.elapsed, claims,
			Optional.ofNullable(rite.abortFlag).map(Enum::name)));
	}

	public static boolean abort(ServerLevel level, BlockPos pos) {
		Rite rite = RITES.get(GlobalPos.of(level.dimension(), pos));
		if (rite == null) return false;
		finishAbort(rite, null);
		return true;
	}

	public static long seed(ServerLevel level, BlockPos pos) {
		Rite rite = RITES.get(GlobalPos.of(level.dimension(), pos));
		if (rite == null) return 0L;
		return rite.startTick ^ rite.centre.pos().asLong() ^ rite.nonce.getMostSignificantBits();
	}

	private static void trimCompleted() {
		while (COMPLETED.size() > 1024) {
			java.util.Iterator<UUID> oldest = COMPLETED.iterator();
			oldest.next();
			oldest.remove();
		}
	}

	private static void clear() {
		SmallCrucibleRites.clear();
		for (Rite rite : List.copyOf(RITES.values())) finishAbort(rite, null);
		RITES.clear();
		CLAIMS.clear();
		COMPLETED.clear();
		FLAW_ROLLS_FOR_TEST.clear();
	}

	private enum AbortFlag {
		PVP(null),
		DAMAGE("failed"),
		DEATH("failed"),
		LOGOUT("failed");

		private final @Nullable String messageKey;

		AbortFlag(@Nullable String messageKey) {
			this.messageKey = messageKey;
		}

		private @Nullable String messageKey() {
			return messageKey;
		}
	}

	private record Claim(GlobalPos centre, UUID nonce) {
	}

	public static void setFlawRollForTest(ServerLevel level, BlockPos centre, @Nullable IntSupplier roll) {
		var pos = GlobalPos.of(level.dimension(), centre.immutable());
		if (roll == null) FLAW_ROLLS_FOR_TEST.remove(pos);
		else FLAW_ROLLS_FOR_TEST.put(pos, roll);
	}

	public record DebugState(UUID nonce, String phase, int elapsed, List<GlobalPos> claims, Optional<String> abortFlag) {
		public DebugState {
			claims = List.copyOf(claims);
		}
	}

	private static final class Rite {
		private final GlobalPos centre;
		private final UUID nonce;
		private final ServerPlayer owner;
		private final Identifier master;
		private final UUID instance;
		private final UUID registryInstance;
		private final int revision;
		private final CrucibleRiteCatalog.Definition definition;
		private final boolean repair;
		private final int price;
		private final CrucibleRitePayment initialPayment;
		private final List<ServerPlayer> activeHelpers;
		private final List<BlockPos> pedestals;
		private final List<OfferingAt> offerings;
		private final List<ItemStack> snapshots;
		private final List<SensitiveMob> risen = new ArrayList<>();
		private final long startTick;
		private final int stabilizers;
		private final int duration;
		private final int stability;
		private int elapsed;
		private int absorbed;
		private @Nullable AbortFlag abortFlag;

		private Rite(GlobalPos centre, UUID nonce, ServerPlayer owner, Identifier master, UUID instance, UUID registryInstance, int revision,
				CrucibleRiteCatalog.Definition definition, boolean repair, int price, CrucibleRitePayment initialPayment,
				List<BlockPos> pedestals, List<OfferingAt> offerings, List<ItemStack> snapshots, long startTick, int stabilizers, int duration, int stability) {
			this.centre = centre;
			this.nonce = nonce;
			this.owner = owner;
			this.master = master;
			this.instance = instance;
			this.registryInstance = registryInstance;
			this.revision = revision;
			this.definition = definition;
			this.repair = repair;
			this.price = price;
			this.initialPayment = initialPayment;
			this.activeHelpers = new ArrayList<>(initialPayment.players().subList(1, initialPayment.players().size()));
			this.pedestals = List.copyOf(pedestals);
			this.offerings = List.copyOf(offerings);
			this.snapshots = snapshots.stream().map(ItemStack::copy).toList();
			this.startTick = startTick;
			this.stabilizers = stabilizers;
			this.duration = duration;
			this.stability = stability;
		}

		private boolean large() {
			return definition.tuning() == null;
		}

		private int tickAt(double progress) {
			return (int) Math.ceil(duration * progress);
		}

		private int offeringEnd(int offering) {
			return tickAt(SmallCrucibleAnimation.promotionOfferingBoundary(offering, offerings.size()));
		}

		private int cancellationCutoff() {
			return large() ? tickAt(SmallCrucibleAnimation.PROMOTION_ABSORPTION_END) : BEAM_END_TICK;
		}

		private String phase() {
			if (elapsed < (large() ? offeringEnd(1) : 20)) return "PULL_GIFT";
			if (elapsed < (large() ? offeringEnd(2) : 40)) return "PULL_ALLOY";
			if (elapsed < (large() ? offeringEnd(3) : 60)) return "PULL_MEMORY";
			if (elapsed < cancellationCutoff()) return "PULL_HAND";
			if (elapsed < (large() ? tickAt(SmallCrucibleAnimation.PROMOTION_RISE_START) : 120)) return "ETHER";
			return "RISE";
		}
	}
}
