package dev.veldar.rumble;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.resources.Identifier;

import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;

import dev.veldar.Veldar;
import dev.veldar.artifact.Artifacts;
import dev.veldar.block.BlockBreaker;
import dev.veldar.block.BlockGuards;
import dev.veldar.crucible.CrucibleBlockEntity;
import dev.veldar.item.VeldarItems;
import dev.veldar.item.VeldarTags;
import dev.veldar.mana.DripService;
import dev.veldar.mana.ManaService;
import dev.veldar.master.MasterService;
import dev.veldar.power.LoadoutEntry;
import dev.veldar.power.LoadoutService;

/**
 * Копание 3x3, stage 1 of the Гул Земли shovel (docs/powers/earth_rumble.md, docs/dev/powers/earth_rumble.md), a passive of
 * class П. When the player breaks a block of #veldar:dig_ground with the master shovel in his main hand (PlayerBlockBreakEvents
 * .AFTER, a break of his own: the block node's breaks never start it) and is not sneaking, the shovel digs the 8 blocks round it
 * in a plane perpendicular to the face he was mining. The face is the one AttackBlockCallback recorded for that player and that
 * block (a face recorded for another block does not count); without one the plane is the horizontal one when the player looks
 * more than 45 degrees up or down, else the one across the way he faces.
 * <p>
 * The 8 neighbours go to the block node (BlockBreaker) for the end of the same tick, never inside AFTER, which runs before the
 * centre's drops. A neighbour is dug if it is ground of the tag, not air, breakable (destroy speed 0 or more), without a block
 * entity, allowed by the world (ServerLevel.mayInteract, blockActionRestricted) and by the seams of the node (BlockGuards: the
 * obelisk of 0.2.7 will close its blocks). The extra blocks drop as normal, wear the shovel by the vanilla 1 each through
 * destroyBlock (the master shovels are unbreakable, so the wear is nothing for them) and are not charged for each.
 * <p>
 * The price: once per swing, and only when min_extra (2) or more neighbours pass, ManaService.drip(player, wide_dig, "swing_3x3")
 * (share 0.006 of the reserve). Paid, all the neighbours go; weak (the Ether under the line), only the centre was broken and
 * nothing more happens; one passing neighbour is dug for nothing, none is no swing. A swing that dug no neighbour after all
 * (a claim's BEFORE listener refused every one) gives its drop back when the job ends. Creative and spectator pay nothing. A
 * paid swing shows a small spark of slate dust (0x5C6B7A), no extra sound. The hourly «ниже черты, вполсилы» is DripService's.
 * Server thread only.
 */
public final class WideDig {
	public static final Identifier POWER = Veldar.id("wide_dig");
	private static final Identifier MASTER = Veldar.id("earth_rumble");

	/** Uses the ordinary rite result on the current owner's shovel in an unclaimed crucible. */
	public static boolean tune(ServerPlayer player, CrucibleBlockEntity crucible, ItemStack offering) {
		var data = Artifacts.data(crucible.getItem());
		if (data == null || data.master().filter(MASTER::equals).isEmpty()
			|| !offering.is(VeldarItems.WIDE_DIG_UPGRADE) || !crucible.getItem().is(VeldarItems.EARTH_RUMBLE)
			|| !crucible.canTakeItem(player.getUUID(), false)) return false;
		if (!MasterService.promote(player.level().getServer(), MASTER, POWER, MasterService.PromoteSource.RITE, false).changed()) {
			return false;
		}
		offering.shrink(1);
		return true;
	}
	public static final String TRIGGER = "swing_3x3";

	/** The face of the block a player started mining, for the plane. */
	private record Face(BlockPos pos, Direction face) {
	}

	private static final Map<UUID, Face> FACES = new HashMap<>();

	private WideDig() {
	}

	public static void init() {
		AttackBlockCallback.EVENT.register((player, level, hand, pos, direction) -> {
			if (!level.isClientSide() && player instanceof ServerPlayer) FACES.put(player.getUUID(), new Face(pos.immutable(), direction));
			return InteractionResult.PASS;
		});
		PlayerBlockBreakEvents.AFTER.register(WideDig::afterBreak);
		ServerPlayerEvents.LEAVE.register(player -> FACES.remove(player.getUUID()));
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> FACES.clear());
		ServerLifecycleEvents.SERVER_STARTING.register(server -> FACES.clear());
	}

	/** Tests only: forgets the faces recorded. */
	public static void forget() {
		FACES.clear();
	}

	/** Tests only: forgets the face recorded for one player. */
	public static void forget(ServerPlayer player) {
		FACES.remove(player.getUUID());
	}

	private static void afterBreak(Level level, Player player, BlockPos pos, BlockState state, @Nullable BlockEntity blockEntity) {
		if (BlockBreaker.breaking() || !(player instanceof ServerPlayer breaker) || !(level instanceof ServerLevel serverLevel)) return;
		if (!state.is(VeldarTags.DIG_GROUND)) return;
		LoadoutEntry entry = LoadoutService.sounding(breaker, POWER);
		if (entry == null) return;
		// The face is used up by the block it was recorded for
		Face face = FACES.remove(breaker.getUUID());
		if (breaker.isShiftKeyDown()) return;
		Direction.Axis axis = face != null && face.pos().equals(pos) ? face.face().getAxis() : fallbackAxis(breaker);
		List<BlockBreaker.Target> passing = new ArrayList<>();
		for (BlockPos neighbour : plane(pos, axis)) {
			if (digs(serverLevel, breaker, neighbour)) passing.add(BlockBreaker.Target.of(serverLevel, neighbour));
		}
		if (passing.isEmpty()) return;
		int minExtra = Math.max(1, Math.round(entry.power().param("min_extra", 2F)));
		int paid = 0;
		if (passing.size() >= minExtra) {
			int before = ManaService.centi(breaker);
			if (ManaService.drip(breaker, POWER, TRIGGER) != DripService.Result.PAID) return;
			paid = before - ManaService.centi(breaker);
			if (!breaker.isCreative() && !breaker.isSpectator()) spark(serverLevel, pos);
		}
		BlockBreaker.submit(breaker, entry.instance(), 0, 1, new Swing(breaker, passing, paid));
	}

	/** The plan of the block node: the neighbours in one batch, and the swing's drop given back if none of them broke. */
	private static final class Swing implements BlockBreaker.Plan {
		private final ServerPlayer player;
		private final List<BlockBreaker.Target> targets;
		// The hundredths the swing took (0: free)
		private final int paid;
		private boolean given;

		Swing(ServerPlayer player, List<BlockBreaker.Target> targets, int paid) {
			this.player = player;
			this.targets = targets;
			this.paid = paid;
		}

		@Override
		public @Nullable List<BlockBreaker.Target> next(BlockBreaker.Job job) {
			if (given) return null;
			given = true;
			job.last();
			return targets;
		}

		@Override
		public void ended(BlockBreaker.Job job, BlockBreaker.End how) {
			// A player who is gone has nothing to be given back to
			if (paid > 0 && job.broken() == 0 && how != BlockBreaker.End.GONE) ManaService.refundDrop(player, paid, POWER);
		}
	}

	// Looking steeply up or down: the horizontal plane (the axis across it is Y); else across the way he faces
	static Direction.Axis fallbackAxis(ServerPlayer player) {
		return Math.abs(player.getXRot()) > 45.0F ? Direction.Axis.Y : player.getDirection().getAxis();
	}

	/** The 8 blocks round the centre in the plane perpendicular to the axis, in a fixed order. */
	static List<BlockPos> plane(BlockPos centre, Direction.Axis axis) {
		List<BlockPos> out = new ArrayList<>(8);
		for (int a = -1; a <= 1; a++) {
			for (int b = -1; b <= 1; b++) {
				if (a == 0 && b == 0) continue;
				out.add(switch (axis) {
					case X -> centre.offset(0, a, b);
					case Y -> centre.offset(a, 0, b);
					case Z -> centre.offset(a, b, 0);
				});
			}
		}
		return out;
	}

	/** Whether the shovel digs this neighbour: see the class description. */
	public static boolean digs(ServerLevel level, ServerPlayer player, BlockPos pos) {
		if (!level.hasChunkAt(pos)) return false;
		BlockState state = level.getBlockState(pos);
		return digs(level, player, pos, state, state.is(VeldarTags.DIG_GROUND));
	}

	/**
	 * The rules for a block that is ground (or is taken for ground, which lets a test put the other rules to a block the tag
	 * does not hold): not air, breakable, without a block entity, allowed by the world and by the seams.
	 */
	public static boolean digs(ServerLevel level, ServerPlayer player, BlockPos pos, BlockState state, boolean ground) {
		if (state.isAir() || !ground) return false;
		if (state.getDestroySpeed(level, pos) < 0.0F || state.hasBlockEntity()) return false;
		if (!level.mayInteract(player, pos) || player.blockActionRestricted(level, pos, player.gameMode.getGameModeForPlayer())) return false;
		return BlockGuards.closedToAll(level, player, pos, state) == null;
	}

	// A small spark of slate dust over the centre
	private static void spark(ServerLevel level, BlockPos centre) {
		level.sendParticles(new DustParticleOptions(Trench.SLATE, 0.9F), centre.getX() + 0.5, centre.getY() + 0.6, centre.getZ() + 0.5, 6, 0.3, 0.2, 0.3, 0.0);
	}
}
