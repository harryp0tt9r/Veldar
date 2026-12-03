package dev.veldar.serpent;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.ToLongFunction;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;

import dev.veldar.Veldar;
import dev.veldar.block.BlockBreaker;
import dev.veldar.block.PlacedBlocks;
import dev.veldar.item.VeldarTags;
import dev.veldar.mana.DripService;
import dev.veldar.mana.ManaService;
import dev.veldar.power.Ambience;
import dev.veldar.power.LoadoutEntry;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerDef;
import dev.veldar.scheduler.VeldarScheduler;

/**
 * Сердце жилы, stage 1 of the Полоз pickaxe (docs/powers/great_serpent.md, docs/dev/powers/great_serpent.md), a passive of
 * class П. When the player breaks an ore of #veldar:vein_ores with the master pickaxe in his main hand (PlayerBlockBreakEvents
 * .AFTER, a break of his own: the block node's breaks never start it), the pickaxe pulls the vein of the same ore.
 * <ul>
 * <li><b>The vein.</b> A search over the 26 neighbours from the broken block, through blocks of the same family (the stone and
 * the deepslate form of an ore are one family; a lit redstone ore is a redstone ore) that no player placed (PlacedBlocks). The
 * first max_blocks + 1 found, the broken block among them, are the vein (diamond and emerald, #veldar:vein_no_heart, max_blocks).
 * The last found is the heart and is never taken; a vein of one block, or of the broken block and a neighbour, pulls nothing. So
 * a vein of nine takes eight (the broken block and seven pulled), a vein of five takes four. One block is pulled every pull_ticks
 * (2) through the block node, with the drops and the wear of normal mining with this pickaxe. When all that could be pulled is
 * pulled, a thread of patina dust (0x2FA89A) runs from the broken block to the heart for thread_ticks (3 s).</li>
 * <li><b>The price.</b> Right before each pulled block breaks, ManaService.drip(player, vein_heart, "vein_block") (class П,
 * share 0.025 of the reserve): paid, the block is pulled; the first drop that is not paid (the Ether is under the line, or the
 * power is weak) caps this vein at weak_max_blocks (3) pulled blocks in all and takes the heart off (no thread; the heart may be
 * pulled if it is among the first three), and nothing more is asked for the vein. A vein of eight costs seven drops, 17.5% of
 * the reserve; the broken block never costs. A block that destroyBlock then refuses (a claim's BEFORE listener) gives its drop
 * back. Creative and spectator pay nothing (the core's rule). The line «Сердце жилы: ниже черты, вполсилы» once an hour is
 * DripService's.</li>
 * <li><b>Sneaking</b> breaks one block and pays nothing. <b>The pause</b> (pause_ticks, 2.5 s): from a vein that pulls at least
 * one block, an ore broken is only that block (no search, no price), and so is one broken while a vein is still being pulled.</li>
 * <li><b>Look and sound.</b> A snake of patina dust along the pulled blocks and a chime note for each, a semitone higher than the
 * last, its first note lower for coal and higher for diamond (volume 1: about 16 blocks); a paid drop is quiet, a spark and a
 * soft copper chime sent only to the players within 8 blocks (a sound of volume 0.5 would still be sent to 16), when its block
 * has broken.</li>
 * </ul>
 * Not now: the second growth, the cap and VeinData (after 1.0). The numbers are the params of vein_heart.json. The clock of
 * the pause and the thread is the server tick counter (a seam for tests). Server thread only.
 */
public final class VeinHeart {
	public static final Identifier POWER = Veldar.id("vein_heart");
	public static final String TRIGGER = "vein_block";
	// The dust colour of the Полоз (docs/MASTER_POWERS.md): patina
	public static final int PATINA = 0x2FA89A;
	// How far the soft chime of a paid drop goes, in blocks
	public static final double QUIET_RADIUS = 8.0;

	/** The numbers of the power in the table now (vein_heart.json); the documented ones when the table has none. */
	public record Rules(int maxBlocks, int weakMaxBlocks, int pullTicks, int pauseTicks, int threadTicks) {
		public static Rules of(PowerDef def) {
			return new Rules(Math.max(1, Math.round(def.param("max_blocks", 8F))), Math.max(0, Math.round(def.param("weak_max_blocks", 3F))),
				Math.max(1, Math.round(def.param("pull_ticks", 2F))), Math.max(0, Math.round(def.param("pause_ticks", 50F))),
				Math.max(0, Math.round(def.param("thread_ticks", 60F))));
		}
	}

	/** A thread of dust being drawn from the broken block to the heart until the tick it ends. */
	private record Strand(ServerLevel level, Vec3 from, Vec3 to, long end) {
	}

	private static volatile ToLongFunction<MinecraftServer> clock = MinecraftServer::getTickCount;
	// The tick each player's pause ends; players with a vein being pulled now
	private static final Map<UUID, Long> PAUSE_END = new HashMap<>();
	private static final Set<UUID> PULLING = new HashSet<>();
	private static final List<Strand> THREADS = new ArrayList<>();

	private VeinHeart() {
	}

	public static void init() {
		PlayerBlockBreakEvents.AFTER.register(VeinHeart::afterBreak);
		ServerPlayerEvents.LEAVE.register(player -> {
			PAUSE_END.remove(player.getUUID());
			PULLING.remove(player.getUUID());
		});
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> forget());
		ServerLifecycleEvents.SERVER_STARTING.register(server -> forget());
		VeldarScheduler.every(4, "vein_heart", VeinHeart::paintThreads);
	}

	// Replaces the clock of the pause and the thread (the server tick counter by default), for tests; returns the one that was there
	public static ToLongFunction<MinecraftServer> setClock(@Nullable ToLongFunction<MinecraftServer> replacement) {
		ToLongFunction<MinecraftServer> before = clock;
		clock = replacement != null ? replacement : MinecraftServer::getTickCount;
		return before;
	}

	/** Tests only: forgets the pauses, the veins being pulled and the threads. */
	public static void forget() {
		PAUSE_END.clear();
		PULLING.clear();
		THREADS.clear();
	}

	/** Tests only: forgets one player's pause and the vein he is pulling. */
	public static void forget(ServerPlayer player) {
		PAUSE_END.remove(player.getUUID());
		PULLING.remove(player.getUUID());
	}

	/** Tests only: whether this player's pause is running. */
	public static boolean paused(ServerPlayer player, Rules rules) {
		return paused(player.getUUID(), now(player.level().getServer()), rules);
	}

	/** Tests only: how many threads of dust are being drawn. */
	public static int threads() {
		return THREADS.size();
	}

	private static long now(MinecraftServer server) {
		return clock.applyAsLong(server);
	}

	// A pause end in the future by more than a pause is a clock that started over: long past
	private static boolean paused(UUID id, long now, Rules rules) {
		Long end = PAUSE_END.get(id);
		return end != null && end > now && end - now <= rules.pauseTicks();
	}

	private static Rules rules(LoadoutEntry entry) {
		return Rules.of(entry.power());
	}

	// ----- The break

	private static void afterBreak(Level level, Player player, BlockPos pos, BlockState state, @Nullable BlockEntity blockEntity) {
		if (BlockBreaker.breaking() || !(player instanceof ServerPlayer breaker) || !(level instanceof ServerLevel serverLevel)) return;
		if (!state.is(VeldarTags.VEIN_ORES)) return;
		LoadoutEntry entry = LoadoutService.sounding(breaker, POWER);
		if (entry == null || breaker.isShiftKeyDown()) return;
		// A placed ore is just that block; it leaves the ring in a later phase of this same event
		if (PlacedBlocks.contains(level, pos)) return;
		Rules rules = rules(entry);
		UUID id = breaker.getUUID();
		long now = now(serverLevel.getServer());
		if (PULLING.contains(id) || paused(id, now, rules)) return;
		boolean heartless = state.is(VeldarTags.VEIN_NO_HEART);
		List<BlockBreaker.Target> found = find(serverLevel, pos, state, heartless ? rules.maxBlocks() : rules.maxBlocks() + 1);
		int size = found.size();
		if (size < 2) return;
		// found[0] is the broken block. The rest in search order; the last is the heart unless the vein has none
		List<BlockBreaker.Target> order = found.subList(1, size);
		int full = heartless ? size - 1 : size - 2;
		BlockPos heart = heartless ? null : found.get(size - 1).pos();
		if (full <= 0) {
			// Nothing to pull: the heart stands next to the broken block
			if (heart != null) thread(serverLevel, pos, heart, now, rules);
			return;
		}
		Pull pull = new Pull(breaker, serverLevel, rules, pos, state, List.copyOf(order), full, heart);
		PULLING.add(id);
		// The pause of a vein that pulls begins with it
		PAUSE_END.put(id, now + rules.pauseTicks());
		BlockBreaker.submit(breaker, entry.instance(), rules.pullTicks(), rules.pullTicks(), pull);
	}

	/**
	 * The vein: the origin first, then the blocks of its family found from it in search order over the 26 neighbours, no placed
	 * block among them, at most limit in all.
	 */
	static List<BlockBreaker.Target> find(ServerLevel level, BlockPos origin, BlockState originState, int limit) {
		String family = family(originState);
		List<BlockBreaker.Target> found = new ArrayList<>();
		found.add(new BlockBreaker.Target(origin.immutable(), originState));
		Set<Long> seen = new HashSet<>();
		seen.add(origin.asLong());
		ArrayDeque<BlockPos> queue = new ArrayDeque<>();
		queue.add(origin.immutable());
		search:
		while (!queue.isEmpty()) {
			BlockPos at = queue.poll();
			for (int dx = -1; dx <= 1; dx++) {
				for (int dy = -1; dy <= 1; dy++) {
					for (int dz = -1; dz <= 1; dz++) {
						if (dx == 0 && dy == 0 && dz == 0) continue;
						BlockPos next = at.offset(dx, dy, dz);
						if (!seen.add(next.asLong()) || !level.hasChunkAt(next)) continue;
						BlockState nextState = level.getBlockState(next);
						if (!nextState.is(VeldarTags.VEIN_ORES) || !family(nextState).equals(family) || PlacedBlocks.contains(level, next)) continue;
						found.add(new BlockBreaker.Target(next.immutable(), nextState));
						queue.add(next.immutable());
						if (found.size() >= limit) break search;
					}
				}
			}
		}
		return found;
	}

	/** The ore family of a block: its id with the deepslate form folded into the stone one (a lit redstone ore is the same block). */
	static String family(BlockState state) {
		Identifier id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
		String path = id.getPath();
		return id.getNamespace() + ":" + (path.startsWith("deepslate_") ? path.substring("deepslate_".length()) : path);
	}

	// The first note of a vein: low for coal, high for diamond
	static float basePitch(String family) {
		if (family.contains("coal")) return 0.6F;
		if (family.contains("copper")) return 0.7F;
		if (family.contains("iron")) return 0.75F;
		if (family.contains("redstone")) return 0.8F;
		if (family.contains("nether_gold")) return 0.8F;
		if (family.contains("gold")) return 0.85F;
		if (family.contains("lapis")) return 0.9F;
		if (family.contains("quartz")) return 0.9F;
		if (family.contains("emerald")) return 1.0F;
		if (family.contains("diamond")) return 1.05F;
		return 0.9F;
	}

	// ----- The pull

	/** The plan of the block node: one block per pull_ticks, the price right before each, the heart left standing. */
	private static final class Pull implements BlockBreaker.Plan {
		private final ServerPlayer player;
		private final ServerLevel level;
		private final Rules rules;
		private final BlockPos origin;
		private final List<BlockBreaker.Target> order;
		// How many of order a vein at full strength pulls: all but the heart
		private final int full;
		private final @Nullable BlockPos heart;
		private final float base;
		private int index;
		private boolean weak;
		// The hundredths the drop for the block about to break took (0: free, or weak)
		private int paid;
		private Vec3 previous;

		Pull(ServerPlayer player, ServerLevel level, Rules rules, BlockPos origin, BlockState originState, List<BlockBreaker.Target> order, int full,
			@Nullable BlockPos heart) {
			this.player = player;
			this.level = level;
			this.rules = rules;
			this.origin = origin.immutable();
			this.order = order;
			this.full = full;
			this.heart = heart;
			this.base = basePitch(family(originState));
			this.previous = Vec3.atCenterOf(origin);
		}

		@Override
		public @Nullable List<BlockBreaker.Target> next(BlockBreaker.Job job) {
			// Under the line the vein is cut to a few blocks and the heart is no more: the heart may be pulled among them
			int limit = weak ? Math.min(order.size(), rules.weakMaxBlocks()) : full;
			if (index >= limit) {
				job.last();
				return List.of();
			}
			return List.of(order.get(index++));
		}

		@Override
		public BlockBreaker.Verdict before(BlockBreaker.Job job, BlockBreaker.Target target) {
			paid = 0;
			if (weak) return job.broken() >= rules.weakMaxBlocks() ? BlockBreaker.Verdict.STOP : BlockBreaker.Verdict.BREAK;
			int before = ManaService.centi(player);
			if (ManaService.drip(player, POWER, TRIGGER) == DripService.Result.PAID) {
				paid = before - ManaService.centi(player);
				return BlockBreaker.Verdict.BREAK;
			}
			weak = true;
			return job.broken() >= rules.weakMaxBlocks() ? BlockBreaker.Verdict.STOP : BlockBreaker.Verdict.BREAK;
		}

		@Override
		public void refused(BlockBreaker.Job job, BlockBreaker.Target target) {
			// The block did not break (a claim said no): the drop taken for it goes back
			if (paid > 0) ManaService.refundDrop(player, paid, POWER);
			paid = 0;
		}

		@Override
		public void broken(BlockBreaker.Job job, BlockBreaker.Target target) {
			if (paid > 0) quiet();
			paid = 0;
			Vec3 here = Vec3.atCenterOf(target.pos());
			snake(here);
			// A semitone higher than the last
			float pitch = (float) (base * Math.pow(2.0, (job.broken() - 1) / 12.0));
			Ambience.VEIN_NOTE.playAt(level, here, 1.0F, pitch);
			previous = here;
		}

		@Override
		public void ended(BlockBreaker.Job job, BlockBreaker.End how) {
			PULLING.remove(player.getUUID());
			if (how == BlockBreaker.End.DONE && !weak && heart != null) thread(level, origin, heart, now(level.getServer()), rules);
		}

		// The dust along the way from the last block to this one, and a burst on it
		private void snake(Vec3 here) {
			DustParticleOptions dust = new DustParticleOptions(PATINA, 1.0F);
			double length = previous.distanceTo(here);
			int points = Math.max(2, (int) Math.ceil(length * 3.0));
			for (int i = 1; i <= points; i++) {
				Vec3 at = previous.lerp(here, i / (double) points);
				level.sendParticles(dust, at.x, at.y, at.z, 1, 0.05, 0.05, 0.05, 0.0);
			}
			level.sendParticles(dust, here.x, here.y, here.z, 8, 0.25, 0.25, 0.25, 0.0);
		}

		// A paid drop: a spark and a soft chime for the players within 8 blocks
		private void quiet() {
			level.sendParticles(new DustParticleOptions(PATINA, 0.8F), player.getX(), player.getY(0.7), player.getZ(), 3, 0.2, 0.2, 0.2, 0.0);
			Ambience.VEIN_DROP.playWithin(level, player.position(), QUIET_RADIUS);
		}
	}

	// ----- The thread to the heart

	private static void thread(ServerLevel level, BlockPos from, BlockPos heart, long now, Rules rules) {
		if (rules.threadTicks() <= 0) return;
		THREADS.add(new Strand(level, Vec3.atCenterOf(from), Vec3.atCenterOf(heart), now + rules.threadTicks()));
	}

	// Every four ticks: dust along each thread still running
	private static void paintThreads(MinecraftServer server) {
		if (THREADS.isEmpty()) return;
		long now = now(server);
		THREADS.removeIf(thread -> thread.end() <= now);
		DustParticleOptions dust = new DustParticleOptions(PATINA, 0.9F);
		for (Strand thread : THREADS) {
			double length = thread.from().distanceTo(thread.to());
			int points = Math.max(2, (int) Math.ceil(length * 2.0));
			for (int i = 0; i <= points; i++) {
				Vec3 at = thread.from().lerp(thread.to(), i / (double) points);
				thread.level().sendParticles(dust, at.x, at.y, at.z, 1, 0.02, 0.02, 0.02, 0.0);
			}
		}
	}
}
