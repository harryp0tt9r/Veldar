package dev.veldar.block;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundLevelEventPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;

import dev.veldar.Veldar;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Artifacts;

/**
 * The block node (0.2.10): the one place where a power breaks blocks besides the one the player broke himself. The Сердце
 * жилы, the 3x3 digging and the Ров use it now; the Обкоп, the Западня and the Засыпь will.
 * <p>
 * A power submits a job (submit): a Plan that gives the blocks to break, a delay and a period in ticks. The jobs run at the
 * end of the server tick (END_SERVER_TICK), so the break the player is making has finished (AFTER fires before the centre's
 * tool wear and drops), and each block goes through player.gameMode.destroyBlock: BEFORE and AFTER fire (the Hearth gate of
 * 0.1.13 and any claim mod see it), the drops, the wear of the held tool and the statistics are vanilla's. The break effect
 * (level event 2001) is sent to the breaker himself, because vanilla leaves him out and his client never saw these blocks
 * break.
 * <p>
 * Every block is looked at again right before it breaks and a block that fails is skipped (nothing is spent for it, since
 * the Plan's before hook, where a price is taken, comes after the looks): the state matches the queued block under the Plan's
 * rules (exact state equality by default); the world
 * lets this player act there (ServerLevel.mayInteract: spawn protection and the world border, which destroyBlock does not ask)
 * and he is not restricted from it (blockActionRestricted); its chunk is loaded; the player is in the world, alive and in the
 * level of the job, holds the same master item in his main hand, and is within 32 blocks. A break that destroyBlock still
 * refuses (a BEFORE listener of a claim says no) is skipped and told to the Plan's refused hook, which gives back what before
 * took. A player who left, died or changed level ends the job. All jobs together change at most 64 blocks a tick; a job over the
 * budget goes on next tick. A block broken by the node never starts a power again: breaking() is true while the node breaks, and
 * the powers that react to PlayerBlockBreakEvents.AFTER (the vein, the 3x3) ask it. Jobs are transient: a server stop empties
 * the queue and nothing is saved. Server thread only.
 */
public final class BlockBreaker {
	// Block changes per tick, all jobs together
	public static final int BUDGET = 64;
	// The farthest a block may be from the breaker, in blocks
	public static final double MAX_DISTANCE = 32.0;
	// Vanilla's level event of a broken block: the sound and the particles of its state
	private static final int BREAK_EVENT = 2001;

	/** One block to break: where, and the state it had when it was queued. */
	public record Target(BlockPos pos, BlockState state) {
		public static Target of(ServerLevel level, BlockPos pos) {
			return new Target(pos.immutable(), level.getBlockState(pos));
		}
	}

	/** What a Plan says about a block that passed the looks: break it, leave it out, or end the job. */
	public enum Verdict {
		BREAK,
		SKIP,
		STOP
	}

	/** How a job ended: its plan had nothing more (DONE), the plan said STOP, or the player was gone (left, died, other level). */
	public enum End {
		DONE,
		STOPPED,
		GONE
	}

	/**
	 * What a power gives the node. next is asked when the job is due (the delay first, then every period ticks, and not while
	 * blocks of an earlier batch wait for the budget): the blocks to break now, an empty list to wait a period, null when it has
	 * nothing more. A plan that knows a batch is its last calls job.last() inside next. before is asked for each block that
	 * passed the looks, right before it breaks (the price of the Сердце жилы is taken here). broken follows a block that broke;
	 * refused follows a block that passed before but that destroyBlock would not break (a BEFORE listener of a claim, an error):
	 * a plan that took a price in before gives it back here.
	 */
	public interface Plan {
		@Nullable List<Target> next(Job job);

		default boolean matches(BlockState queued, BlockState current) {
			return queued.equals(current);
		}

		default Verdict before(Job job, Target target) {
			return Verdict.BREAK;
		}

		default void broken(Job job, Target target) {
		}

		default void refused(Job job, Target target) {
		}

		default void ended(Job job, End how) {
		}

		// A plan that gives these blocks in one batch
		static Plan of(List<Target> targets) {
			return new Plan() {
				private boolean given;

				@Override
				public @Nullable List<Target> next(Job job) {
					if (given) return null;
					given = true;
					job.last();
					return targets;
				}
			};
		}
	}

	/** One submitted job. */
	public static final class Job {
		private final ServerPlayer player;
		private final ServerLevel level;
		private final UUID instance;
		private final Plan plan;
		private final int period;
		private final Deque<Target> pending = new ArrayDeque<>();
		private long nextRun;
		private boolean last;
		private boolean over;
		private int broken;
		private int skipped;

		private Job(ServerPlayer player, UUID instance, long nextRun, int period, Plan plan) {
			this.player = player;
			this.level = player.level();
			this.instance = instance;
			this.nextRun = nextRun;
			this.period = period;
			this.plan = plan;
		}

		public ServerPlayer player() {
			return player;
		}

		public ServerLevel level() {
			return level;
		}

		// The master item the job works for; it must stay in the main hand
		public UUID instance() {
			return instance;
		}

		// Blocks of this job that broke, and blocks that were left out (a look failed, or the plan said SKIP)
		public int broken() {
			return broken;
		}

		public int skipped() {
			return skipped;
		}

		// Blocks of the last batch still waiting for the budget
		public int waiting() {
			return pending.size();
		}

		// The batch the plan is giving now is its last: the job ends when it is through
		public void last() {
			last = true;
		}

		// Ends the job now; what waits is dropped
		public void cancel() {
			if (over) return;
			finish(this, End.STOPPED);
		}

		public boolean over() {
			return over;
		}
	}

	private static final List<Job> JOBS = new ArrayList<>();
	// Passes made so far; a job is due when this reaches its nextRun
	private static long passes;
	private static boolean breaking;
	// Blocks all jobs have broken in the pass that is running, or in the last one
	private static int brokenThisPass;

	private BlockBreaker() {
	}

	public static void init() {
		ServerTickEvents.END_SERVER_TICK.register(BlockBreaker::pass);
		ServerPlayerEvents.LEAVE.register(BlockBreaker::onLeave);
		// Nothing of a run survives into the next
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> forget());
		ServerLifecycleEvents.SERVER_STARTING.register(server -> forget());
	}

	/**
	 * Queues a job for the player's master item (the artifact instance in his main hand). The first batch is asked for delay
	 * passes from the next pass (0: at the end of this tick, or of the next when the tick's end has passed), then every period
	 * ticks. A job submitted from a plan or a hook runs from the next pass.
	 */
	public static Job submit(ServerPlayer player, UUID instance, int delay, int period, Plan plan) {
		Job job = new Job(player, instance, passes + Math.max(0, delay), Math.max(1, period), plan);
		JOBS.add(job);
		return job;
	}

	/** True while the node is breaking a block: a power that reacts to the break of a block must stay out of it. */
	public static boolean breaking() {
		return breaking;
	}

	/** Blocks broken so far in the pass that is running (the last pass, between passes): never more than BUDGET. */
	public static int brokenThisPass() {
		return brokenThisPass;
	}

	/** The jobs that have not ended, for tests and the accounting. */
	public static int active() {
		return JOBS.size();
	}

	/** The live jobs of this player. */
	public static List<Job> jobsOf(ServerPlayer player) {
		List<Job> mine = new ArrayList<>();
		for (Job job : JOBS) {
			if (job.player == player) mine.add(job);
		}
		return mine;
	}

	/** Tests only: drops every job without telling its plan. */
	public static void forget() {
		JOBS.clear();
	}

	// The master instance in the player's main hand, null when the hand holds none
	private static @Nullable UUID held(ServerPlayer player) {
		ItemStack hand = player.getMainHandItem();
		ArtifactData data = Artifacts.data(hand);
		return data == null ? null : data.instance();
	}

	// ----- The pass

	static void pass(MinecraftServer server) {
		run(job -> true, passes++);
	}

	/**
	 * Tests only: count passes of the jobs of these players alone, one after the other, as if count ticks went by for them: a
	 * job's delay and period count in these passes, the budget of 64 is shared by the players' jobs together in each, and the
	 * jobs of everybody else, and the server's own count of passes, are left alone. The players' remaining jobs are set back by
	 * count passes afterwards, so what comes next continues from where it stopped.
	 */
	public static void runPasses(Collection<? extends ServerPlayer> players, int count) {
		List<ServerPlayer> mine = List.copyOf(players);
		for (int i = 0; i < count; i++) {
			long now = passes + i;
			run(job -> mine.contains(job.player), now);
		}
		for (Job job : List.copyOf(JOBS)) {
			if (mine.contains(job.player)) job.nextRun -= count;
		}
	}

	private static void run(Predicate<Job> which, long now) {
		if (JOBS.isEmpty()) return;
		brokenThisPass = 0;
		int[] budget = {BUDGET};
		for (Job job : List.copyOf(JOBS)) {
			if (job.over || !which.test(job)) continue;
			try {
				run(job, now, budget);
			} catch (RuntimeException e) {
				Veldar.LOGGER.error("[Veldar] узел блоков: работа игрока {} упала", job.player.getPlainTextName(), e);
				finish(job, End.STOPPED);
			}
		}
	}

	private static void onLeave(ServerPlayer player) {
		for (Job job : jobsOf(player)) finish(job, End.GONE);
	}

	private static void run(Job job, long now, int[] budget) {
		if (!standing(job)) {
			finish(job, End.GONE);
			return;
		}
		if (job.pending.isEmpty()) {
			if (job.last) {
				finish(job, End.DONE);
				return;
			}
			if (now < job.nextRun) return;
			List<Target> batch = job.plan.next(job);
			job.nextRun = now + job.period;
			if (batch == null) {
				finish(job, End.DONE);
				return;
			}
			job.pending.addAll(batch);
			if (job.pending.isEmpty()) {
				if (job.last) finish(job, End.DONE);
				return;
			}
		}
		while (!job.pending.isEmpty()) {
			if (budget[0] <= 0) return;
			Target target = job.pending.pollFirst();
			Step step = breakOne(job, target);
			switch (step) {
				case BROKEN -> budget[0]--;
				case SKIPPED -> job.skipped++;
				case STOP -> {
					finish(job, End.STOPPED);
					return;
				}
				case GONE -> {
					finish(job, End.GONE);
					return;
				}
			}
		}
		if (job.last) finish(job, End.DONE);
	}

	// The player is in the world, alive and in the job's level: otherwise the job ends
	private static boolean standing(Job job) {
		ServerPlayer player = job.player;
		return !player.isRemoved() && !player.hasDisconnected() && player.isAlive() && player.level() == job.level;
	}

	private enum Step {
		BROKEN,
		SKIPPED,
		STOP,
		GONE
	}

	private static Step breakOne(Job job, Target target) {
		ServerPlayer player = job.player;
		ServerLevel level = job.level;
		BlockPos pos = target.pos();
		if (!standing(job)) return Step.GONE;
		if (!level.hasChunkAt(pos)) return Step.SKIPPED;
		BlockState current = level.getBlockState(pos);
		if (!job.plan.matches(target.state(), current)) return Step.SKIPPED;
		if (!job.instance.equals(held(player))) return Step.SKIPPED;
		if (player.distanceToSqr(Vec3.atCenterOf(pos)) > MAX_DISTANCE * MAX_DISTANCE) return Step.SKIPPED;
		if (!level.mayInteract(player, pos)) return Step.SKIPPED;
		if (player.blockActionRestricted(level, pos, player.gameMode.getGameModeForPlayer())) return Step.SKIPPED;
		if (current != target.state()) target = new Target(pos, current);
		switch (job.plan.before(job, target)) {
			case SKIP -> {
				return Step.SKIPPED;
			}
			case STOP -> {
				return Step.STOP;
			}
			case BREAK -> {
			}
		}
		boolean done;
		boolean before = breaking;
		breaking = true;
		try {
			// Vanilla can return true even if removeBlock was unsuccessful.
			done = player.gameMode.destroyBlock(pos) && !level.getBlockState(pos).is(target.state().getBlock());
		} catch (RuntimeException e) {
			Veldar.LOGGER.error("[Veldar] узел блоков: {} не сломал {}", player.getPlainTextName(), pos, e);
			done = false;
		} finally {
			breaking = before;
		}
		if (!done) {
			job.plan.refused(job, target);
			return Step.SKIPPED;
		}
		// Vanilla's effect leaves the breaker out (his client predicted his own block, not these)
		player.connection.send(new ClientboundLevelEventPacket(BREAK_EVENT, pos, Block.getId(target.state()), false));
		job.broken++;
		brokenThisPass++;
		job.plan.broken(job, target);
		return Step.BROKEN;
	}

	private static void finish(Job job, End how) {
		if (job.over) return;
		job.over = true;
		JOBS.remove(job);
		job.pending.clear();
		try {
			job.plan.ended(job, how);
		} catch (RuntimeException e) {
			Veldar.LOGGER.error("[Veldar] узел блоков: конец работы игрока {} упал", job.player.getPlainTextName(), e);
		}
	}
}
