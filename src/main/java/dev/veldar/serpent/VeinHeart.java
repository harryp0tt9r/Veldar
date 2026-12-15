package dev.veldar.serpent;

import java.util.ArrayDeque;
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
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;

import dev.veldar.Veldar;
import dev.veldar.block.BlockBreaker;
import dev.veldar.block.BlockGuards;
import dev.veldar.block.PlacedBlocks;
import dev.veldar.item.VeldarTags;
import dev.veldar.mana.DripService;
import dev.veldar.mana.ManaService;
import dev.veldar.power.Ambience;
import dev.veldar.power.LoadoutEntry;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerDef;

/**
 * Сердце жилы expands from the manually broken ore through successful breaks in the same family. Each step
 * examines at most 26 neighbours and offers one block to the shared block breaker. Claims, placed ore and
 * unloaded chunks cannot connect the search to another part of the vein.
 */
public final class VeinHeart {
	public static final Identifier POWER = Veldar.id("vein_heart");
	public static final String TRIGGER = "vein_block";
	// The dust colour of the Полоз (docs/MASTER_POWERS.md): patina
	public static final int PATINA = 0x2FA89A;
	// How far the soft chime of a paid drop goes, in blocks
	public static final double QUIET_RADIUS = 8.0;

	/** Legacy visual and cap parameters are still accepted by the power table. */
	public record Rules(int maxBlocks, int weakMaxBlocks, int pullTicks, int pauseTicks, int threadTicks) {
		public static Rules of(PowerDef def) {
			return new Rules(Math.max(1, Math.round(def.param("max_blocks", 8F))), Math.max(0, Math.round(def.param("weak_max_blocks", 3F))),
				Math.max(1, Math.round(def.param("pull_ticks", 2F))), Math.max(0, Math.round(def.param("pause_ticks", 50F))),
				Math.max(0, Math.round(def.param("thread_ticks", 60F))));
		}
	}

	private static volatile ToLongFunction<MinecraftServer> clock = MinecraftServer::getTickCount;
	// The tick each player's pause ends; players with a vein being pulled now
	private static final Map<UUID, Long> PAUSE_END = new HashMap<>();
	private static final Set<UUID> PULLING = new HashSet<>();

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
	}

	// Replaces the clock of the pause (the server tick counter by default), for tests; returns the one that was there
	public static ToLongFunction<MinecraftServer> setClock(@Nullable ToLongFunction<MinecraftServer> replacement) {
		ToLongFunction<MinecraftServer> before = clock;
		clock = replacement != null ? replacement : MinecraftServer::getTickCount;
		return before;
	}

	/** Tests only: forgets the pauses and the veins being pulled. */
	public static void forget() {
		PAUSE_END.clear();
		PULLING.clear();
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

	/** @deprecated The vein no longer leaves a standing heart or draws a strand to it. */
	@Deprecated(forRemoval = true)
	public static int threads() {
		return 0;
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
		Pull pull = new Pull(breaker, serverLevel, rules, pos, state);
		pull.expand(pos);
		if (pull.pending.isEmpty()) return;
		PULLING.add(id);
		PAUSE_END.put(id, now + rules.pauseTicks());
		BlockBreaker.submit(breaker, entry.instance(), rules.pullTicks(), rules.pullTicks(), pull);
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

	private static final class Pull implements BlockBreaker.Plan {
		private final ServerPlayer player;
		private final ServerLevel level;
		private final Rules rules;
		private final String family;
		private final float base;
		private final Set<Long> seen = new HashSet<>();
		private final ArrayDeque<BlockBreaker.Target> pending = new ArrayDeque<>();
		private boolean weak;
		// The hundredths the drop for the block about to break took (0: free, or weak)
		private int paid;
		private Vec3 previous;

		Pull(ServerPlayer player, ServerLevel level, Rules rules, BlockPos origin, BlockState originState) {
			this.player = player;
			this.level = level;
			this.rules = rules;
			this.family = family(originState);
			this.base = basePitch(family);
			this.previous = Vec3.atCenterOf(origin);
			seen.add(origin.asLong());
		}

		private void expand(BlockPos at) {
			for (int dx = -1; dx <= 1; dx++) {
				for (int dy = -1; dy <= 1; dy++) {
					for (int dz = -1; dz <= 1; dz++) {
						BlockPos next = at.offset(dx, dy, dz);
						if (!seen.add(next.asLong()) || !level.isInWorldBounds(next) || !level.hasChunkAt(next)) continue;
						BlockState state = level.getBlockState(next);
						if (state.is(VeldarTags.VEIN_ORES) && family(state).equals(family) && !PlacedBlocks.contains(level, next)) {
							pending.add(new BlockBreaker.Target(next, state));
						}
					}
				}
			}
		}

		@Override
		public @Nullable List<BlockBreaker.Target> next(BlockBreaker.Job job) {
			if ((weak && job.broken() >= rules.weakMaxBlocks()) || !sounding(job)) return null;
			BlockBreaker.Target target = pending.pollFirst();
			return target == null ? null : List.of(target);
		}

		@Override
		public boolean matches(BlockState queued, BlockState current) {
			if (queued.equals(current)) return true;
			return current.is(queued.getBlock()) && queued.hasProperty(BlockStateProperties.LIT)
				&& queued.setValue(BlockStateProperties.LIT, current.getValue(BlockStateProperties.LIT)).equals(current);
		}

		private boolean sounding(BlockBreaker.Job job) {
			LoadoutEntry entry = LoadoutService.sounding(player, POWER);
			return entry != null && job.instance().equals(entry.instance());
		}

		@Override
		public BlockBreaker.Verdict before(BlockBreaker.Job job, BlockBreaker.Target target) {
			paid = 0;
			if (!sounding(job)) return BlockBreaker.Verdict.STOP;
			BlockState state = target.state();
			if (!state.is(VeldarTags.VEIN_ORES) || PlacedBlocks.contains(level, target.pos())
				|| BlockGuards.closedToAll(level, player, target.pos(), state) != null) return BlockBreaker.Verdict.SKIP;
			if (weak) return BlockBreaker.Verdict.BREAK;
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
			expand(target.pos());
			if (paid > 0) quiet();
			paid = 0;
			Vec3 here = Vec3.atCenterOf(target.pos());
			snake(here);
			// A semitone higher than the last
			float pitch = (float) (base * Math.pow(2.0, Math.min(job.broken() - 1, 7) / 12.0));
			Ambience.VEIN_NOTE.playAt(level, here, 1.0F, pitch);
			previous = here;
		}

		@Override
		public void ended(BlockBreaker.Job job, BlockBreaker.End how) {
			PULLING.remove(player.getUUID());
		}

		// The dust along the way from the last block to this one, and a burst on it
		private void snake(Vec3 here) {
			DustParticleOptions dust = new DustParticleOptions(PATINA, 1.0F);
			double length = previous.distanceTo(here);
			int points = Math.min(24, Math.max(2, (int) Math.ceil(length * 3.0)));
			double start = length > 8.0 ? 1.0 - 8.0 / length : 0.0;
			for (int i = 1; i <= points; i++) {
				Vec3 at = previous.lerp(here, start + (1.0 - start) * i / points);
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

}
