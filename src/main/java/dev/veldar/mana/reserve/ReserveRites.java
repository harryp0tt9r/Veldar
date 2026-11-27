package dev.veldar.mana.reserve;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.StructureTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.RespawnAnchorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;

import dev.veldar.data.ManaGrowth;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.scheduler.VeldarScheduler;

/** The two exploration rites. Their unfinished timers are transient and are forgotten on leave, damage and restart. */
public final class ReserveRites {
	public static final int CAMP_TICKS = 1200;
	public static final int ANCHOR_TICKS = 100;
	public static final double REACH = 3.0;

	private record CampHold(CampId camp, BlockPos fire, int ticks) {
	}

	private record AnchorHold(ResourceKey<Level> dimension, BlockPos anchor, int ticks) {
	}

	private static final Map<UUID, CampHold> CAMPS = new HashMap<>();
	private static final Map<UUID, AnchorHold> ANCHORS = new HashMap<>();

	private ReserveRites() {
	}

	static void init() {
		UseBlockCallback.EVENT.register(ReserveRites::onUse);
		ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, baseDamage, damageTaken, blocked) -> {
			if (entity instanceof ServerPlayer player && damageTaken > 0.0F) forget(player.getUUID());
		});
		ServerPlayerEvents.LEAVE.register(player -> forget(player.getUUID()));
		VeldarScheduler.every(1, "reserve_sources", ReserveRites::pass);
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> clear());
		ServerLifecycleEvents.SERVER_STARTING.register(server -> clear());
	}

	private static InteractionResult onUse(Player player, Level level, InteractionHand hand, BlockHitResult hit) {
		if (level.isClientSide() || !(player instanceof ServerPlayer who) || hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
		if (who.isSpectator() || !who.isShiftKeyDown() || !who.getMainHandItem().isEmpty()) return InteractionResult.PASS;
		return attemptAnchor(who, hit.getBlockPos());
	}

	/** Starts the five-second empty-handed sneak hold at a charged Nether respawn anchor. */
	public static InteractionResult attemptAnchor(ServerPlayer player, BlockPos pos) {
		ServerLevel level = player.level();
		BlockState state = level.getBlockState(pos);
		if (level.dimension() != Level.NETHER || !(state.getBlock() instanceof RespawnAnchorBlock)
			|| state.getValue(RespawnAnchorBlock.CHARGE) <= 0) return InteractionResult.PASS;
		if (!VeldarAttachments.growth(player).anchor() && !ANCHORS.containsKey(player.getUUID())) {
			ANCHORS.put(player.getUUID(), new AnchorHold(level.dimension(), pos.immutable(), 0));
		}
		return InteractionResult.SUCCESS;
	}

	public static void pass(MinecraftServer server) {
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			tickAnchor(player);
			tickCamp(player);
		}
	}

	public static void tickAnchor(ServerPlayer player) {
		AnchorHold hold = ANCHORS.get(player.getUUID());
		if (hold == null) return;
		if (!holdingNear(player, hold.dimension(), hold.anchor())) {
			ANCHORS.remove(player.getUUID());
			return;
		}
		BlockState state = player.level().getBlockState(hold.anchor());
		if (!(state.getBlock() instanceof RespawnAnchorBlock) || state.getValue(RespawnAnchorBlock.CHARGE) <= 0) {
			ANCHORS.remove(player.getUUID());
			return;
		}
		int ticks = hold.ticks() + 1;
		if (ticks < ANCHOR_TICKS) {
			ANCHORS.put(player.getUUID(), new AnchorHold(hold.dimension(), hold.anchor(), ticks));
			return;
		}
		ANCHORS.remove(player.getUUID());
		if (ReserveSources.awardAnchor(player) == ReserveChange.CHANGED) {
			player.level().setBlock(hold.anchor(), state.setValue(RespawnAnchorBlock.CHARGE, state.getValue(RespawnAnchorBlock.CHARGE) - 1), 3);
		}
	}

	private static boolean holdingNear(ServerPlayer player, ResourceKey<Level> dimension, BlockPos pos) {
		return player.isAlive() && !player.isSpectator() && player.isShiftKeyDown() && player.getMainHandItem().isEmpty()
			&& player.level().dimension() == dimension && player.position().distanceToSqr(Vec3.atCenterOf(pos)) <= REACH * REACH;
	}

	private static void tickCamp(ServerPlayer player) {
		ManaGrowth growth = VeldarAttachments.growth(player);
		if (growth.camps().size() >= ManaGrowth.MAX_CAMPS || !player.isAlive() || player.isSpectator() || !player.isShiftKeyDown()) {
			CAMPS.remove(player.getUUID());
			return;
		}
		CampHold hold = CAMPS.get(player.getUUID());
		if (hold == null) {
			beginCamp(player);
			return;
		}
		if (!campValid(player, hold.camp(), hold.fire())) {
			CAMPS.remove(player.getUUID());
			return;
		}
		int ticks = hold.ticks() + 1;
		if (ticks < CAMP_TICKS) {
			CAMPS.put(player.getUUID(), new CampHold(hold.camp(), hold.fire(), ticks));
			return;
		}
		CAMPS.remove(player.getUUID());
		ReserveSources.awardCamp(player, hold.camp());
	}

	private static void beginCamp(ServerPlayer player) {
		BlockPos centre = player.blockPosition();
		for (BlockPos pos : BlockPos.betweenClosed(centre.offset(-3, -3, -3), centre.offset(3, 3, 3))) {
			if (!CampfireBlock.isLitCampfire(player.level().getBlockState(pos))) continue;
			StructureStart start = player.level().structureManager().getStructureWithPieceAt(pos, StructureTags.ABANDONED_CAMP);
			if (start == null || !start.isValid()) continue;
			CampId camp = new CampId(player.level().dimension(), start.getChunkPos());
			if (!VeldarAttachments.growth(player).camps().contains(camp)) {
				CAMPS.put(player.getUUID(), new CampHold(camp, pos.immutable(), 0));
			}
			return;
		}
	}

	private static boolean campValid(ServerPlayer player, CampId camp, BlockPos fire) {
		if (player.level().dimension() != camp.dimension() || player.position().distanceToSqr(Vec3.atCenterOf(fire)) > REACH * REACH
			|| !CampfireBlock.isLitCampfire(player.level().getBlockState(fire))) return false;
		StructureStart start = player.level().structureManager().getStructureWithPieceAt(fire, StructureTags.ABANDONED_CAMP);
		return start != null && start.isValid() && start.getChunkPos().equals(camp.start());
	}

	public static void forget(UUID player) {
		CAMPS.remove(player);
		ANCHORS.remove(player);
	}

	public static void clear() {
		CAMPS.clear();
		ANCHORS.clear();
	}

	public static int campTicks(ServerPlayer player) {
		CampHold hold = CAMPS.get(player.getUUID());
		return hold == null ? -1 : hold.ticks();
	}

	public static int anchorTicks(ServerPlayer player) {
		AnchorHold hold = ANCHORS.get(player.getUUID());
		return hold == null ? -1 : hold.ticks();
	}
}
