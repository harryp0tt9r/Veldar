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

import org.jspecify.annotations.Nullable;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

import dev.veldar.Veldar;
import dev.veldar.access.AccessService;
import dev.veldar.access.Reconciler;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.ArtifactSchema;
import dev.veldar.artifact.Artifacts;
import dev.veldar.artifact.Notch;
import dev.veldar.chase.Adder;
import dev.veldar.channel.PersonalAnchor;
import dev.veldar.crystal.CrystalKind;
import dev.veldar.crucible.CrucibleBlockEntity;
import dev.veldar.crucible.CrucibleBlockEntity.PedestalAt;
import dev.veldar.crucible.CrucibleLighting;
import dev.veldar.crucible.CrucibleVisuals;
import dev.veldar.crucible.PedestalBlockEntity;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.item.VeldarItems;
import dev.veldar.mana.ManaService;
import dev.veldar.master.MasterService;
import dev.veldar.protect.Protection;
import dev.veldar.ritual.RitualShardCost;
import dev.veldar.rumble.WideDig;
import dev.veldar.serpent.Tunnel;

public final class CrucibleRiteService {
	public static final int DURATION_TICKS = 160;
	public static final int BEAM_END_TICK = 80;
	public static final double OWNER_RADIUS = 5.0;
	public static final double HELPER_RADIUS = 4.0;

	private static final int TUNING_SHARDS = 6;
	private static final List<TuningOffering> TUNINGS = List.of(
		new TuningOffering(VeldarItems.EARTH_RUMBLE, Veldar.id("earth_rumble"), WideDig.POWER, VeldarItems.WIDE_DIG_UPGRADE, null),
		new TuningOffering(VeldarItems.GREAT_SERPENT, Veldar.id("great_serpent"), Tunnel.POWER, VeldarItems.VELADIUM_INGOT, CrystalKind.SERPENTINE),
		new TuningOffering(VeldarItems.SNAKE_TONGUE, Veldar.id("snake_tongue"), Adder.SECOND_SNAKE, VeldarItems.VELADIUM_INGOT, CrystalKind.JACINTH),
		new TuningOffering(VeldarItems.LODESTAR, PersonalAnchor.LODESTAR, PersonalAnchor.TUNING, VeldarItems.VELADIUM_INGOT, CrystalKind.ROCK_CRYSTAL));
	private static final Identifier SETTLE_BEFORE_LEAVE = Veldar.id("crucible_settle_before_leave");
	private static final Map<GlobalPos, Rite> RITES = new HashMap<>();
	private static final Map<GlobalPos, Claim> CLAIMS = new HashMap<>();
	private static final Map<UUID, AbortFlag> FLAGS = new HashMap<>();
	private static final Set<UUID> COMPLETED = new LinkedHashSet<>();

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

	private record TuningOffering(Item artifact, Identifier master, Identifier tuning, Item offering, @Nullable CrystalKind crystal) {
		private List<RitualShardCost> stockCost() {
			return crystal == null ? List.of()
				: List.of(new RitualShardCost(BuiltInRegistries.ITEM.getKey(crystal.shard()), TUNING_SHARDS));
		}
	}

	private static @Nullable TuningOffering tuningFor(ItemStack stack) {
		for (TuningOffering recipe : TUNINGS) {
			if (stack.is(recipe.artifact())) return recipe;
		}
		return null;
	}

	public static InteractionResult tuneFromHand(ServerPlayer player, CrucibleBlockEntity crucible, ItemStack offering) {
		TuningOffering recipe = tuningFor(crucible.getItem());
		if (recipe == null || !offering.is(recipe.offering())) return InteractionResult.PASS;
		MasterRegistry registry = tuningRegistry(player, crucible, recipe);
		if (registry == null || Protection.needsKeeping(offering)) return InteractionResult.FAIL;
		UUID owner = player.getUUID();
		var payment = CrucibleRiteShards.plan(crucible, owner, recipe.stockCost(), false);
		if (payment.isEmpty() || !promoteTuning(player, recipe)) return InteractionResult.FAIL;
		payment.orElseThrow().spend(crucible, owner);
		offering.shrink(1);
		syncTuning(crucible, registry);
		return InteractionResult.SUCCESS;
	}

	public static InteractionResult tuneFromPedestals(ServerPlayer player, CrucibleBlockEntity crucible) {
		TuningOffering recipe = tuningFor(crucible.getItem());
		if (recipe == null) return InteractionResult.PASS;
		var layout = crucible.pedestals(player.level());
		var east = pedestalOn(layout, Direction.EAST);
		var north = recipe.crystal() == null ? null : pedestalOn(layout, Direction.NORTH);
		ItemStack gift = east == null ? ItemStack.EMPTY : east.pedestal().getItem();
		ItemStack shards = north == null ? ItemStack.EMPTY : north.pedestal().getItem();
		Item shard = recipe.crystal() == null ? null : recipe.crystal().shard();
		if (!gift.is(recipe.offering()) && (shard == null || !shards.is(shard))) return InteractionResult.PASS;
		if (!gift.is(recipe.offering()) || Protection.needsKeeping(gift)
			|| (shard != null && (!shards.is(shard) || shards.getCount() < TUNING_SHARDS || Protection.needsKeeping(shards)))) {
			player.sendSystemMessage(shard == null
				? Component.translatable("veldar.crucible.pedestal_tuning_east", recipe.offering().getDefaultInstance().getHoverName())
				: Component.translatable("veldar.crucible.pedestal_tuning_cost", recipe.offering().getDefaultInstance().getHoverName(),
					TUNING_SHARDS, shard.getDefaultInstance().getHoverName()));
			return InteractionResult.FAIL;
		}
		MasterRegistry registry = tuningRegistry(player, crucible, recipe);
		if (registry == null || !player.level().mayInteract(player, east.pos())
			|| (north != null && !player.level().mayInteract(player, north.pos()))) {
			player.sendSystemMessage(text("owner"));
			return InteractionResult.FAIL;
		}
		GlobalPos centre = GlobalPos.of(player.level().dimension(), crucible.getBlockPos());
		List<BlockPos> positions = north == null ? List.of(east.pos()) : List.of(east.pos(), north.pos());
		UUID nonce = UUID.randomUUID();
		if (!tryClaim(centre, nonce, positions)) {
			player.sendSystemMessage(text("busy"));
			return InteractionResult.FAIL;
		}
		try {
			if (!promoteTuning(player, recipe)) {
				player.sendSystemMessage(text("pedestal_tuning_unavailable"));
				return InteractionResult.FAIL;
			}
			east.pedestal().consumeForRite(nonce, 1);
			if (north != null) north.pedestal().consumeForRite(nonce, TUNING_SHARDS);
			syncTuning(crucible, registry);
			player.sendSystemMessage(text("pedestal_tuning_done"));
			return InteractionResult.SUCCESS;
		} finally {
			releaseClaims(centre, nonce, positions);
		}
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
		return original != null && original.isOwner(owner) ? registry : null;
	}

	private static boolean promoteTuning(ServerPlayer player, TuningOffering recipe) {
		return MasterService.promote(player.level().getServer(), recipe.master(), recipe.tuning(),
			MasterService.PromoteSource.RITE, false).changed();
	}

	private static void syncTuning(CrucibleBlockEntity crucible, MasterRegistry registry) {
		Reconciler.reconcile(crucible.getItem(), null, registry);
		crucible.syncAfterTuning();
	}

	public static boolean start(ServerPlayer owner, CrucibleBlockEntity crucible) {
		if (!(crucible.getLevel() instanceof ServerLevel level)) return false;
		GlobalPos centre = GlobalPos.of(level.dimension(), crucible.getBlockPos());
		if (RITES.containsKey(centre)) return true;
		ItemStack centreStack = crucible.getItem();
		ArtifactData data = Artifacts.data(centreStack);
		if (data == null || data.master().isEmpty() || !crucible.isMasterOwner(centreStack, owner.getUUID())) {
			return refuse(owner, "owner");
		}
		Identifier masterId = data.master().orElseThrow();
		MasterEntry entry = MasterRegistry.get(level.getServer()).entry(masterId);
		if (entry == null || entry.stage() != 1) {
			return refuse(owner, "owner");
		}
		Optional<CrucibleRiteCatalog.Definition> found = CrucibleRiteCatalog.find(masterId);
		if (found.isEmpty()) return refuse(owner, "data");
		CrucibleRiteCatalog.Definition definition = found.orElseThrow();
		int reserve = CrucibleRiteRules.reserve(owner);
		if (reserve < definition.reserveGate()) return refuse(owner, "reserve");
		if (CrucibleRiteShards.plan(crucible, owner.getUUID(), definition.shards(), false).isEmpty()) {
			return refuse(owner, "shards");
		}
		int price = definition.price(reserve);
		CrucibleRitePayment payment = CrucibleRitePayment.of(initialPayers(level, crucible.getBlockPos(), owner, entry), price);
		if (!payment.canPay()) return refuse(owner, "ether");
		List<CrucibleBlockEntity.PedestalAt> layout = crucible.pedestals(level);
		if (!offeringsMatch(layout, definition, owner, null)) return refuse(owner, "pedestals");
		if (!CrucibleRiteReserve.available(owner, entry.instance())) return refuse(owner, "reward");
		if (!MasterService.ritePreflight(level.getServer(), masterId, entry.instance(), owner.getUUID(), entry.revision())) {
			return refuse(owner, "owner");
		}

		UUID nonce = UUID.randomUUID();
		List<BlockPos> positions = layout.stream().map(CrucibleBlockEntity.PedestalAt::pos).toList();
		if (!tryClaim(centre, nonce, positions)) return refuse(owner, "busy");
		List<ItemStack> snapshots = layout.stream().map(at -> at.pedestal().getItem().copy()).toList();
		Rite rite = new Rite(centre, nonce, owner, masterId, data.instance(), entry.instance(), entry.revision(), definition,
			price, payment, positions, snapshots,
			level.getGameTime());
		RITES.put(centre, rite);
		crucible.invalidateStrike();
		CrucibleLighting.set(level, centre.pos(), true);
		for (BlockPos pos : positions) CrucibleLighting.set(level, pos, true);
		FLAGS.remove(owner.getUUID());
		return true;
	}

	public static void tick(CrucibleBlockEntity crucible) {
		if (!(crucible.getLevel() instanceof ServerLevel level)) return;
		GlobalPos centre = GlobalPos.of(level.dimension(), crucible.getBlockPos());
		if (SmallCrucibleRites.tick(level, centre)) return;
		Rite rite = RITES.get(centre);
		if (rite == null) return;
		AbortFlag flag = FLAGS.get(rite.owner.getUUID());
		if (flag != null) {
			if (flag == AbortFlag.PVP) rite.owner.sendSystemMessage(text("aborted"));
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
		if (rite.elapsed >= DURATION_TICKS) {
			commit(rite, crucible, online);
			return;
		}
		if (rite.elapsed % 20 == 0 && !validStructure(rite, crucible, online)) {
			finishAbort(rite, null);
			return;
		}
		runVisual(rite, crucible, level);
	}

	private static void runVisual(Rite rite, CrucibleBlockEntity crucible, ServerLevel level) {
		if (rite.elapsed < BEAM_END_TICK) {
			int index = rite.elapsed / 20;
			CrucibleVisuals.sendRitePull(crucible, level, rite.pedestals.get(index), rite.elapsed % 20);
			if (rite.elapsed % 20 == 19) {
				setHidden(rite, index, true);
				CrucibleLighting.set(level, rite.pedestals.get(index), false);
			}
		} else if (rite.elapsed < 120) {
			CrucibleVisuals.sendRiteEther(crucible, level, rite.owner, rite.elapsed - BEAM_END_TICK);
		} else {
			CrucibleVisuals.sendRiteRise(crucible, level, rite.elapsed - 120);
		}
	}

	private static void commit(Rite rite, CrucibleBlockEntity crucible, ServerPlayer online) {
		if (COMPLETED.contains(rite.nonce) || RITES.get(rite.centre) != rite) return;
		ServerLevel level = (ServerLevel) crucible.getLevel();
		MasterEntry current = MasterRegistry.get(level.getServer()).entry(rite.master);
		if (current == null || !validCentreAndClaims(rite, crucible, online)) {
			finishAbort(rite, null);
			return;
		}
		if (CrucibleRiteRules.reserve(online) < rite.definition.reserveGate()) {
			finishAbort(rite, null);
			return;
		}
		var shards = CrucibleRiteShards.plan(crucible, online.getUUID(), rite.definition.shards(), false);
		if (shards.isEmpty()) {
			online.sendSystemMessage(text("shards"));
			finishAbort(rite, null);
			return;
		}
		CrucibleRitePayment payment = paymentWithActiveHelpers(rite, rite.initialPayment, online, level);
		if (!payment.canPay()) {
			online.sendSystemMessage(text("ether"));
			finishAbort(rite, null);
			return;
		}
		Notch learnedHand = new Notch("learned_hand", List.of(Integer.toString(Notch.day(level.getServer()) + 1)),
			Notch.day(level.getServer()), Optional.of(online.getUUID()), true);
		ItemStack notchProbe = crucible.getItem().copy();
		if (!validPedestals(rite, crucible, online)
			|| !CrucibleRiteReserve.available(online, rite.registryInstance)
			|| !MasterService.ritePreflight(level.getServer(), rite.master, rite.registryInstance, online.getUUID(), rite.revision)
			|| !Artifacts.addNotch(notchProbe, learnedHand)) {
			finishAbort(rite, null);
			return;
		}

		COMPLETED.add(rite.nonce);
		trimCompleted();
		for (int i = 0; i < rite.pedestals.size(); i++) {
			BlockEntity entity = level.getBlockEntity(rite.pedestals.get(i));
			((PedestalBlockEntity) entity).consumeForRite(rite.nonce, rite.definition.offerings().get(i).count());
		}
		payment.spend();
		shards.orElseThrow().spend(crucible, online.getUUID());
		MasterService.PromoteResult promoted = MasterService.promoteRite(level.getServer(), rite.master, rite.registryInstance,
			online.getUUID(), rite.revision);
		if (promoted.status() != MasterService.PromoteStatus.CHANGED) {
			throw new IllegalStateException("preflighted crucible promotion did not change: " + promoted.status());
		}
		CrucibleRiteReserve.award(online, rite.registryInstance);
		ItemStack centre = crucible.getItem();
		if (!Artifacts.addNotch(centre, learnedHand)) {
			throw new IllegalStateException("preflighted crucible notch did not fit");
		}
		Reconciler.reconcile(centre, online, MasterRegistry.get(level.getServer()));
		crucible.syncAfterRite(rite.nonce);
		notifySuccess(online);
		finish(rite);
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
		MasterEntry entry = MasterRegistry.get(level.getServer()).entry(rite.master);
		return entry != null && entry.stage() == 1 && entry.revision() == rite.revision && entry.isOwner(online.getUUID());
	}

	private static boolean validPedestals(Rite rite, CrucibleBlockEntity crucible, ServerPlayer online) {
		if (!(crucible.getLevel() instanceof ServerLevel level)) return false;
		List<CrucibleBlockEntity.PedestalAt> layout = crucible.pedestals(level);
		if (layout.size() != 4) return false;
		for (int i = 0; i < 4; i++) if (!layout.get(i).pos().equals(rite.pedestals.get(i))) return false;
		return offeringsMatch(layout, rite.definition, online, rite.snapshots);
	}

	private static boolean offeringsMatch(List<CrucibleBlockEntity.PedestalAt> layout,
			CrucibleRiteCatalog.Definition definition, ServerPlayer owner, @Nullable List<ItemStack> snapshots) {
		if (layout.size() != 4) return false;
		for (int i = 0; i < 4; i++) {
			ItemStack stack = layout.get(i).pedestal().getItem();
			if (!definition.offerings().get(i).matches(stack, owner)) return false;
			if (snapshots != null && !ItemStack.matches(snapshots.get(i), stack)) return false;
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
		if (rite.elapsed < BEAM_END_TICK) {
			player.sendSystemMessage(text("stopped"));
			finishAbort(rite, null);
		}
		return true;
	}

	private static void finishAbort(Rite rite, @Nullable String penalty) {
		if (RITES.get(rite.centre) != rite) return;
		if (penalty != null) rite.owner.sendSystemMessage(text(spendPenalty(rite) ? penalty : "aborted"));
		finish(rite);
	}

	private static boolean spendPenalty(Rite rite) {
		ServerLevel level = rite.owner.level().getServer().getLevel(rite.centre.dimension());
		BlockPos pos = rite.centre.pos();
		if (level == null || !level.hasChunkAt(pos)
			|| !(level.getBlockEntity(pos) instanceof CrucibleBlockEntity crucible)
			|| !validStructure(rite, crucible, rite.owner)) return false;
		var shards = CrucibleRiteShards.plan(crucible, rite.owner.getUUID(), rite.definition.shards(), true);
		CrucibleRitePayment halfPrice = CrucibleRitePayment.of(rite.initialPayment.players(), (rite.price + 1) / 2);
		CrucibleRitePayment payment = paymentWithActiveHelpers(rite, halfPrice, rite.owner, level);
		if (shards.isEmpty() || !payment.canPay()) return false;
		payment.spend();
		shards.orElseThrow().spend(crucible, rite.owner.getUUID());
		return true;
	}

	private static void finish(Rite rite) {
		ServerLevel centreLevel = rite.owner.level().getServer().getLevel(rite.centre.dimension());
		if (centreLevel != null) {
			BlockPos pos = rite.centre.pos();
			if (centreLevel.hasChunkAt(pos) && centreLevel.getBlockEntity(pos) instanceof CrucibleBlockEntity crucible) {
				crucible.setRiteRise(0);
				crucible.invalidateStrike();
			}
			CrucibleLighting.set(centreLevel, pos, false);
			for (BlockPos pedestal : rite.pedestals) CrucibleLighting.set(centreLevel, pedestal, false);
		}
		RITES.remove(rite.centre);
		for (int i = 0; i < rite.pedestals.size(); i++) setHidden(rite, i, false);
		releaseClaims(rite.centre, rite.nonce, rite.pedestals);
		FLAGS.remove(rite.owner.getUUID());
	}

	private static void setHidden(Rite rite, int index, boolean hidden) {
		ServerLevel level = rite.owner.level().getServer().getLevel(rite.centre.dimension());
		if (level == null) return;
		BlockPos pos = rite.pedestals.get(index);
		if (level.hasChunkAt(pos) && level.getBlockEntity(pos) instanceof PedestalBlockEntity pedestal) {
			pedestal.setRiteHidden(rite.nonce, hidden);
		}
	}

	private static void flag(ServerPlayer player, AbortFlag flag) {
		for (Rite rite : RITES.values()) {
			if (rite.owner.getUUID().equals(player.getUUID())) {
				FLAGS.merge(player.getUUID(), flag, (pending, next) -> pending == AbortFlag.PVP ? pending : next);
			} else {
				rite.activeHelpers.remove(player);
			}
		}
	}

	private static void onLeave(ServerPlayer player) {
		UUID id = player.getUUID();
		AbortFlag reason = FLAGS.getOrDefault(id, AbortFlag.LOGOUT);
		// The integrated server closes when its local owner leaves. Treat Save and Quit like a server stop.
		boolean closingWorld = player.level().getServer().isSingleplayerOwner(player.nameAndId());
		for (Rite rite : List.copyOf(RITES.values())) {
			if (rite.owner.getUUID().equals(id)) {
				finishAbort(rite, closingWorld ? null : reason.messageKey());
			} else {
				rite.activeHelpers.remove(player);
			}
		}
		SmallCrucibleRites.onLeave(player);
	}

	private static boolean refuse(ServerPlayer player, String reason) {
		player.sendSystemMessage(text(reason));
		return false;
	}

	private static Component text(String suffix) {
		return Component.translatable("veldar.crucible." + suffix);
	}

	private static void notifySuccess(ServerPlayer owner) {
		owner.connection.send(new ClientboundSetTitleTextPacket(text("title")));
		owner.connection.send(new ClientboundSetSubtitleTextPacket(text("second_power")));
		owner.sendSystemMessage(text("second_power"));
		owner.sendSystemMessage(Component.translatable("veldar.crucible.recall", Component.keybind("key.veldar.recall"))
			.withStyle(ChatFormatting.GRAY));
		owner.sendSystemMessage(text("contract"));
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
			Optional.ofNullable(FLAGS.get(rite.owner.getUUID())).map(Enum::name)));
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
		FLAGS.clear();
		COMPLETED.clear();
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
		private final int price;
		private final CrucibleRitePayment initialPayment;
		private final List<ServerPlayer> activeHelpers;
		private final List<BlockPos> pedestals;
		private final List<ItemStack> snapshots;
		private final long startTick;
		private int elapsed;

		private Rite(GlobalPos centre, UUID nonce, ServerPlayer owner, Identifier master, UUID instance, UUID registryInstance, int revision,
				CrucibleRiteCatalog.Definition definition, int price, CrucibleRitePayment initialPayment,
				List<BlockPos> pedestals, List<ItemStack> snapshots, long startTick) {
			this.centre = centre;
			this.nonce = nonce;
			this.owner = owner;
			this.master = master;
			this.instance = instance;
			this.registryInstance = registryInstance;
			this.revision = revision;
			this.definition = definition;
			this.price = price;
			this.initialPayment = initialPayment;
			this.activeHelpers = new ArrayList<>(initialPayment.players().subList(1, initialPayment.players().size()));
			this.pedestals = List.copyOf(pedestals);
			this.snapshots = snapshots.stream().map(ItemStack::copy).toList();
			this.startTick = startTick;
		}

		private String phase() {
			if (elapsed < 20) return "PULL_GIFT";
			if (elapsed < 40) return "PULL_ALLOY";
			if (elapsed < 60) return "PULL_MEMORY";
			if (elapsed < 80) return "PULL_HAND";
			if (elapsed < 120) return "ETHER";
			return "RISE";
		}
	}
}
