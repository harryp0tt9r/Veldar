package dev.veldar.windfall;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.function.ToLongFunction;

import org.jspecify.annotations.Nullable;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;

import dev.veldar.Veldar;
import dev.veldar.combat.CanAffect;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.mana.ManaService;
import dev.veldar.power.Ambience;
import dev.veldar.power.LoadoutEntry;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerDef;
import dev.veldar.power.PowerKind;
import dev.veldar.power.PowerSlot;
import dev.veldar.power.Powers;
import dev.veldar.power.Toggles;
import dev.veldar.scheduler.VeldarScheduler;
import dev.veldar.text.Texts;

/**
 * Подруб, stage 1 of the Бурелом axe (docs/powers/windfall.md, docs/dev/powers/windfall.md): with the toggle on (H), a
 * player who breaks the bottom log of a qualifying tree (TreeScan: one upright column of at least four logs on natural
 * ground, a crown of natural leaves, no branches and few foreign blocks) with the genuine axe in his hand, not crouching, in
 * any game mode but spectator, fells it: the log he broke goes away without an item, and the trunk lies down in a row on the
 * ground, one log every two ticks, as many logs as the trunk had, none dropped.
 * <ul>
 * <li><b>Gates</b>, all read before anything changes; when one fails the break is vanilla, with no cooldown, no Ether and no
 * word: the 8 s pause of the grant is over; the Ether holds the price (2) and the remainder rule lets it go
 * (ManaService.shortfall, the one place the dispatcher reads too); the player may touch every cell of the column
 * (ServerLevel.mayInteract: spawn protection and the world border); a side is free.</li>
 * <li><b>The side</b> is one of eight, tried by closeness to the direction away from the player; it is free when every one
 * of the N landing cells (N is the number of logs) exists on the ground (the first free cell from one block above the stump to
 * two below it that rests on a block that is neither replaceable nor a fluid), may be touched, and neither it nor the cell above
 * it holds a player or a living thing that is not an enemy (CanAffect): villagers, animals, pets, golems, armor stands, bosses.
 * The first free side wins; with none the break is vanilla.</li>
 * <li><b>The commit</b> is done inside PlayerBlockBreakEvents.BEFORE, in a late phase so that every listener that vetoes a break
 * has spoken first: the Ether is paid, the cooldown starts, the bottom log is removed with the break effect and no drop, and the
 * listener answers false. The vanilla break is then over (no drop, no wear of the tool), and a cancelled break resyncs the
 * client with the block it finds (air). The creak sounds at the player and everyone within warnRadius of the trunk reads
 * «Берегись! Бурелом валит дерево на север» on the action bar.</li>
 * <li><b>The fall</b> starts warnTicks later and belongs to the world: the owner leaving or dying does not stop it. Every
 * stepTicks one log moves: the next log of the standing column is taken away (none if someone broke it meanwhile: that step
 * is skipped, so nothing is placed that was not taken) and a plain log of the same block lies down on the next landing cell,
 * the first one from the stump. If the cell is no longer free (a block, or something that is not an enemy standing in it) the
 * log takes the free cell above it, else drops as an item there. Each landing breaks sound and a puff of resin dust; every enemy
 * whose box meets the cell or the cell above takes damage of the type veldar:windfall once per fall (owner as the cause, never
 * a player). A cell in an unloaded chunk is waited for, loaded after LOAD_AFTER ticks; on SERVER_STOPPING every fall finishes at
 * once.</li>
 * <li><b>The owner's trunks</b> (the logs this power laid, kept in server memory: at most keptTrunks for keptTicks, a position
 * leaves when its block is no longer that log, all gone when the owner leaves) break faster for him: while he holds the axe and
 * his crosshair is on one of them, the modifier veldar:windfall_chop on BLOCK_BREAK_SPEED makes it x1.5 (added last, so it
 * multiplies the finished speed with Haste and Efficiency in it), checked every 2 ticks, taken off at the first look that fails.
 * Known limit: the server does not check a dig packet against the look, so a modified client that keeps its look on a laid log
 * while it digs another block keeps the speed; a vanilla client digs what it looks at.</li>
 * </ul>
 * Not here: the memory counter «деревьев повалено» (no 0.2 step bumps counters yet), the falling-block animation, the placed
 * logs ring of 0.2.10 (after the merge a log from that ring must be refused too), tooltips. The clock is the server tick
 * counter (a seam for tests). Server thread only.
 */
public final class Undercut {
	public static final Identifier POWER = Veldar.id("undercut");
	// The transient modifier on BLOCK_BREAK_SPEED
	public static final Identifier CHOP = Veldar.id("windfall_chop");
	public static final ResourceKey<DamageType> CRUSH = ResourceKey.create(Registries.DAMAGE_TYPE, Veldar.id("windfall"));
	// The resin colour of the Бурелом (docs/powers/windfall.md): the dust of each landing
	public static final int RESIN = 0x7A5C34;
	// The key of the warning line; %s is the side's name
	public static final String WARN = "veldar.undercut.warn";
	// How many ticks a fall waits for an unloaded chunk before it loads it
	static final int LOAD_AFTER = 200;
	// The owner's look is checked this often
	static final int CHOP_PERIOD = 2;

	// The listener runs after every default-phase one: a protection mod's veto is heard before the log is taken away
	private static final Identifier LATE = Veldar.id("undercut_late");
	private static final int NONE = Integer.MIN_VALUE;

	/** Where and how the trunk will lie: the side, the axis of the logs, and the y of each landing cell (index 1 to N). */
	public record Plan(Side side, Direction.Axis axis, int[] ys) {
	}

	/** The logs one commit laid for an owner (his memory of them), so that he breaks them faster. */
	private static final class Laid {
		final ResourceKey<Level> dimension;
		final Block log;
		final long expires;
		final Set<BlockPos> positions = new HashSet<>();

		Laid(ResourceKey<Level> dimension, Block log, long expires) {
			this.dimension = dimension;
			this.log = log;
			this.expires = expires;
		}
	}

	/** One tree on its way down. */
	private static final class Fall {
		final ResourceKey<Level> dimension;
		final UUID owner;
		final BlockPos base;
		final Block log;
		final int length;
		final Side side;
		final Direction.Axis axis;
		final int[] ys;
		final Laid laid;
		// The enemies the fall has already struck
		final Set<UUID> struck = new HashSet<>();
		// The next log to move, 1 to length; 1 is the bottom log, which was taken at the commit
		int next = 1;
		long due;
		// The tick the fall began to wait for an unloaded chunk, -1 when it is not waiting
		long waitSince = -1;

		Fall(ResourceKey<Level> dimension, UUID owner, BlockPos base, Block log, int length, Plan plan, Laid laid, long due) {
			this.dimension = dimension;
			this.owner = owner;
			this.base = base;
			this.log = log;
			this.length = length;
			this.side = plan.side();
			this.axis = plan.axis();
			this.ys = plan.ys();
			this.laid = laid;
			this.due = due;
		}

		// The landing cell of log k
		BlockPos cell(int k) {
			return new BlockPos(base.getX() + k * side.dx, ys[k], base.getZ() + k * side.dz);
		}
	}

	private enum Step {
		DONE,
		MOVED,
		WAITING
	}

	private static final List<Fall> FALLS = new ArrayList<>();
	private static final Map<UUID, ArrayDeque<Laid>> LAID = new HashMap<>();
	private static volatile ToLongFunction<MinecraftServer> clock = MinecraftServer::getTickCount;
	// Whether the chunk of a position is loaded: the level's own answer unless a test says otherwise
	private static volatile BiPredicate<ServerLevel, BlockPos> loadedCheck = Level::isLoaded;

	private Undercut() {
	}

	public static void init() {
		PlayerBlockBreakEvents.BEFORE.addPhaseOrdering(Event.DEFAULT_PHASE, LATE);
		PlayerBlockBreakEvents.BEFORE.register(LATE, Undercut::beforeBreak);
		VeldarScheduler.every(1, "undercut", Undercut::pass);
		VeldarScheduler.every(CHOP_PERIOD, "undercut chop", Undercut::chopPass);
		ServerLifecycleEvents.SERVER_STOPPING.register(Undercut::finishAll);
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> forgetAll());
		ServerLifecycleEvents.SERVER_STARTING.register(server -> forgetAll());
		ServerPlayerEvents.LEAVE.register(player -> {
			dropChop(player);
			LAID.remove(player.getUUID());
		});
		ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player, origin, destination) -> dropChop(player));
		ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
			if (entity instanceof ServerPlayer player) dropChop(player);
		});
	}

	// Replaces the clock (the server tick counter by default), for tests; returns the one that was there
	public static ToLongFunction<MinecraftServer> setClock(@Nullable ToLongFunction<MinecraftServer> replacement) {
		ToLongFunction<MinecraftServer> before = clock;
		clock = replacement != null ? replacement : MinecraftServer::getTickCount;
		return before;
	}

	// Replaces the question whether a chunk is loaded, for tests; returns the one that was there
	public static BiPredicate<ServerLevel, BlockPos> setLoadedCheck(@Nullable BiPredicate<ServerLevel, BlockPos> replacement) {
		BiPredicate<ServerLevel, BlockPos> before = loadedCheck;
		loadedCheck = replacement != null ? replacement : Level::isLoaded;
		return before;
	}

	private static long now(MinecraftServer server) {
		return clock.applyAsLong(server);
	}

	// The numbers of the power in the table now; the documented ones when the table has no file for it
	public static UndercutRules rules() {
		return UndercutRules.of(Powers.def(POWER).orElseGet(() -> new PowerDef(POWER, PowerKind.TOGGLE, Map.of())));
	}

	// Tests only: the number of trees still on their way down
	public static int pending() {
		return FALLS.size();
	}

	// Tests only: how many trees of this owner are still on their way down
	public static int pending(UUID owner) {
		return (int) FALLS.stream().filter(fall -> fall.owner.equals(owner)).count();
	}

	// Tests only: how many owners have laid logs in memory
	public static int rememberedOwners() {
		return LAID.size();
	}

	// Tests only: the trees this player's fall had not laid yet are forgotten, and so are his laid logs
	public static void forget(UUID owner) {
		FALLS.removeIf(fall -> fall.owner.equals(owner));
		LAID.remove(owner);
	}

	// Tests only: every fall and every memory of laid logs forgotten
	public static void forgetAll() {
		FALLS.clear();
		LAID.clear();
	}

	// ----- The break

	private static boolean beforeBreak(Level level, Player player, BlockPos pos, BlockState state, @Nullable BlockEntity blockEntity) {
		if (!(level instanceof ServerLevel serverLevel) || !(player instanceof ServerPlayer owner)) return true;
		// The cheap tests first: most breaks are no upright log, or a crouching player, or the toggle is off
		if (!TreeScan.naturalLog(state) || owner.isShiftKeyDown() || owner.isSpectator() || !Toggles.state(owner, POWER)) return true;
		LoadoutEntry entry = LoadoutService.sounding(owner, POWER);
		if (entry == null || entry.slot() != PowerSlot.MAINHAND) return true;
		UndercutRules rules = rules();
		TreeScan.Trunk trunk = TreeScan.scan(serverLevel, pos, rules);
		if (trunk == null) return true;

		// The gates: nothing has changed yet, and a failed one leaves a vanilla break
		PowerContext ctx = PowerContext.of(owner, entry);
		if (!CooldownService.ready(owner, POWER)) return true;
		int cost = ManaService.cost(ctx);
		if (cost > 0 && ManaService.shortfall(owner, ctx.grant(), cost) != null) return true;
		for (int i = 0; i < trunk.length(); i++) {
			BlockPos column = pos.above(i);
			if (!serverLevel.isInWorldBounds(column) || !serverLevel.mayInteract(owner, column)) return true;
		}
		Plan plan = choose(serverLevel, owner, trunk);
		if (plan == null) return true;

		// The commit
		if (cost > 0 && !ManaService.spend(owner, cost * 100, POWER)) return true;
		CooldownService.start(ctx);
		state.getBlock().playerWillDestroy(serverLevel, pos, state, owner);
		serverLevel.removeBlock(pos, false);
		Ambience.UNDERCUT_CREAK.playAt(serverLevel, owner.position());
		warn(serverLevel, pos, plan.side(), rules);
		long now = now(serverLevel.getServer());
		Laid laid = remember(owner, serverLevel, trunk.log(), now + rules.keptTicks(), rules);
		FALLS.add(new Fall(serverLevel.dimension(), owner.getUUID(), pos, trunk.log(), trunk.length(), plan, laid, now + rules.warnTicks()));
		Veldar.LOGGER.info("[Veldar] {} валит дерево из {} брёвен на {} ({} {} {})", owner.getPlainTextName(), trunk.length(),
			Component.translatable(plan.side().langKey()).getString(), pos.getX(), pos.getY(), pos.getZ());
		// The log is gone and drops nothing; the vanilla break is over, and the client is told the block is air
		return false;
	}

	// «Берегись! Бурелом валит дерево на север» on the action bar of everyone within the radius of the trunk, the owner too
	private static void warn(ServerLevel level, BlockPos base, Side side, UndercutRules rules) {
		Component line = Texts.prefixed(Component.translatable(WARN, Component.translatable(side.langKey())).withStyle(ChatFormatting.RED));
		// From the foot of the stump, so that a player on the same level 24.0 blocks away still reads it
		Vec3 centre = new Vec3(base.getX() + 0.5, base.getY(), base.getZ() + 0.5);
		double limit = rules.warnRadius() * rules.warnRadius();
		for (ServerPlayer reader : level.players()) {
			if (reader.distanceToSqr(centre) <= limit) reader.sendOverlayMessage(line);
		}
	}

	// ----- The side

	/**
	 * The first of the eight sides, nearest to «away from the player» first, that is free for the whole trunk; null when
	 * none is.
	 */
	public static @Nullable Plan choose(ServerLevel level, ServerPlayer owner, TreeScan.Trunk trunk) {
		BlockPos base = trunk.base();
		int n = trunk.length();
		double awayX = base.getX() + 0.5 - owner.getX();
		double awayZ = base.getZ() + 0.5 - owner.getZ();
		if (awayX * awayX + awayZ * awayZ < 1.0E-6) {
			// Standing on the trunk's own column: the way he looks
			Vec3 look = owner.getLookAngle();
			awayX = look.x;
			awayZ = look.z;
		}
		// Everything alive in reach of any line, read once; what is no obstacle (an enemy, the dead, a spectator) is left out
		AABB star = new AABB(base.getX() - n, base.getY() - 2, base.getZ() - n, base.getX() + n + 1, base.getY() + 4, base.getZ() + n + 1);
		List<LivingEntity> obstacles = level.getEntitiesOfClass(LivingEntity.class, star, entity -> obstacle(entity, owner));
		for (Side side : Side.ranked(awayX, awayZ)) {
			int[] ys = new int[n + 1];
			boolean free = true;
			for (int i = 1; i <= n && free; i++) {
				int x = base.getX() + i * side.dx;
				int z = base.getZ() + i * side.dz;
				int y = landingY(level, x, z, base.getY());
				if (y == NONE) {
					free = false;
					break;
				}
				BlockPos cell = new BlockPos(x, y, z);
				if (!level.isInWorldBounds(cell) || !level.mayInteract(owner, cell) || touches(obstacles, cell)) free = false;
				ys[i] = y;
			}
			if (free) return new Plan(side, side.axis(awayX, awayZ), ys);
		}
		return null;
	}

	/**
	 * The y of the cell a log lands in at this column of the line: the first cell from one block over the stump down to two
	 * under it that is free (TreeScan.free) and rests on a block that is neither replaceable nor a fluid; NONE when there is
	 * none or the column is not loaded.
	 */
	public static int landingY(ServerLevel level, int x, int z, int baseY) {
		BlockPos.MutableBlockPos cell = new BlockPos.MutableBlockPos();
		for (int y = baseY + 1; y >= baseY - 2; y--) {
			cell.set(x, y, z);
			if (!level.isLoaded(cell)) return NONE;
			if (!TreeScan.free(level.getBlockState(cell))) continue;
			BlockState below = level.getBlockState(cell.below());
			if (!below.canBeReplaced() && below.getFluidState().isEmpty()) return y;
		}
		return NONE;
	}

	// Whether the thing is in the way of a falling tree: alive, not a spectator, and not an enemy of the owner's powers
	private static boolean obstacle(Entity entity, @Nullable ServerPlayer owner) {
		if (!(entity instanceof LivingEntity) || !entity.isAlive() || entity.isSpectator()) return false;
		return !(owner != null ? CanAffect.offensive(owner, entity) : CanAffect.enemy(entity));
	}

	// Whether any of the obstacles has a box that meets the cell or the one above it
	private static boolean touches(List<LivingEntity> obstacles, BlockPos cell) {
		if (obstacles.isEmpty()) return false;
		AABB volume = volume(cell);
		for (LivingEntity entity : obstacles) {
			if (entity.getBoundingBox().intersects(volume)) return true;
		}
		return false;
	}

	// The landing cell and the one above it
	private static AABB volume(BlockPos cell) {
		return new AABB(cell.getX(), cell.getY(), cell.getZ(), cell.getX() + 1, cell.getY() + 2, cell.getZ() + 1);
	}

	// ----- The fall

	/** One pass over the trees on their way down: each whose time has come moves one log. Every tick at the end of the tick. */
	public static void pass(MinecraftServer server) {
		run(server, fall -> true);
	}

	/**
	 * Tests only: a pass over the trees of one owner. A test that moves a clock of its own must not step the trees that run on
	 * the game's clock (the scheduler's), so its passes name its owner.
	 */
	public static void pass(MinecraftServer server, UUID owner) {
		run(server, fall -> fall.owner.equals(owner));
	}

	private static void run(MinecraftServer server, Predicate<Fall> which) {
		if (FALLS.isEmpty()) return;
		long now = now(server);
		UndercutRules rules = rules();
		for (Fall fall : List.copyOf(FALLS)) {
			if (now < fall.due || !which.test(fall)) continue;
			Step step;
			try {
				step = step(server, fall, fall.waitSince >= 0 && now - fall.waitSince >= LOAD_AFTER, rules);
			} catch (RuntimeException e) {
				Veldar.LOGGER.error("[Veldar] Подруб: дерево {} упало с ошибкой на брёвне {}", fall.base, fall.next, e);
				step = Step.DONE;
			}
			switch (step) {
				case DONE -> FALLS.remove(fall);
				case MOVED -> fall.due = now + rules.stepTicks();
				case WAITING -> fall.due = now + 1;
			}
		}
	}

	// The server is stopping: every tree lies down at once, loading what it needs, so no log is lost
	private static void finishAll(MinecraftServer server) {
		finish(server, fall -> true);
	}

	/** Tests only: the trees of this owner lie down now, as at the stop of the server (the stop event itself finishes every tree). */
	public static void finishNow(MinecraftServer server, UUID owner) {
		finish(server, fall -> fall.owner.equals(owner));
	}

	private static void finish(MinecraftServer server, Predicate<Fall> which) {
		UndercutRules rules = rules();
		for (Fall fall : List.copyOf(FALLS)) {
			if (!which.test(fall)) continue;
			try {
				for (int guard = 0; guard <= fall.length + 1 && step(server, fall, true, rules) != Step.DONE; guard++) {
				}
			} catch (RuntimeException e) {
				Veldar.LOGGER.error("[Veldar] Подруб: дерево {} не долежало при остановке", fall.base, e);
			}
			FALLS.remove(fall);
		}
	}

	private static Step step(MinecraftServer server, Fall fall, boolean force, UndercutRules rules) {
		ServerLevel level = server.getLevel(fall.dimension);
		if (level == null) return Step.DONE;
		int k = fall.next;
		BlockPos column = fall.base.above(k - 1);
		BlockPos cell = fall.cell(k);
		// The chunks of the log and of its cell: waited for, then loaded
		if (!loaded(level, column, force) || !loaded(level, cell, force)) {
			if (fall.waitSince < 0) fall.waitSince = now(server);
			return Step.WAITING;
		}
		fall.waitSince = -1;
		fall.next++;
		boolean last = fall.next > fall.length;
		if (k > 1) {
			// Someone broke it meanwhile: nothing was taken, so nothing is laid
			if (!level.getBlockState(column).is(fall.log)) return last ? Step.DONE : Step.MOVED;
			level.removeBlock(column, false);
		}
		ServerPlayer owner = server.getPlayerList().getPlayer(fall.owner);
		BlockPos target = target(level, cell, owner);
		if (target == null) {
			Block.popResource(level, cell, new ItemStack(fall.log));
		} else {
			lay(level, fall, target, owner, rules);
		}
		return last ? Step.DONE : Step.MOVED;
	}

	private static boolean loaded(ServerLevel level, BlockPos pos, boolean force) {
		if (loadedCheck.test(level, pos)) return true;
		if (!force) return false;
		level.getChunkAt(pos);
		return true;
	}

	// The cell the log lies in: the planned one if it is still free, else the one above it, else none (the log drops)
	private static @Nullable BlockPos target(ServerLevel level, BlockPos cell, @Nullable ServerPlayer owner) {
		if (open(level, cell, owner)) return cell;
		BlockPos above = cell.above();
		return open(level, above, owner) ? above : null;
	}

	// A cell a log may take: in the world, free of blocks, and with nothing in it that is no enemy
	private static boolean open(ServerLevel level, BlockPos pos, @Nullable ServerPlayer owner) {
		if (!level.isInWorldBounds(pos) || !TreeScan.free(level.getBlockState(pos))) return false;
		return level.getEntitiesOfClass(LivingEntity.class, new AABB(pos), entity -> obstacle(entity, owner)).isEmpty();
	}

	private static void lay(ServerLevel level, Fall fall, BlockPos target, @Nullable ServerPlayer owner, UndercutRules rules) {
		BlockState state = fall.log.defaultBlockState();
		if (state.hasProperty(RotatedPillarBlock.AXIS)) state = state.setValue(RotatedPillarBlock.AXIS, fall.axis);
		level.setBlock(target, state, Block.UPDATE_ALL);
		fall.laid.positions.add(target.immutable());
		level.playSound(null, target, state.getSoundType().getBreakSound(), SoundSource.BLOCKS, 1.0F, 0.85F);
		level.sendParticles(new DustParticleOptions(RESIN, 1.2F), target.getX() + 0.5, target.getY() + 0.6, target.getZ() + 0.5, 12, 0.35, 0.25, 0.35, 0.0);
		// Whoever is an enemy under the log or the cell above it takes the blow, once for the whole fall
		DamageSource source = new DamageSource(level.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE).getOrThrow(CRUSH), null, owner);
		List<LivingEntity> hit = level.getEntitiesOfClass(LivingEntity.class, volume(target), entity -> entity.isAlive() && !fall.struck.contains(entity.getUUID())
			&& (owner != null ? CanAffect.offensive(owner, entity) : CanAffect.enemy(entity)));
		for (LivingEntity entity : hit) {
			fall.struck.add(entity.getUUID());
			entity.hurtServer(level, source, rules.damage());
		}
	}

	// ----- The owner's trunks

	private static Laid remember(ServerPlayer owner, ServerLevel level, Block log, long expires, UndercutRules rules) {
		Laid laid = new Laid(level.dimension(), log, expires);
		ArrayDeque<Laid> kept = LAID.computeIfAbsent(owner.getUUID(), id -> new ArrayDeque<>());
		kept.addLast(laid);
		while (kept.size() > rules.keptTrunks()) kept.removeFirst();
		return laid;
	}

	/** Whether the block at this position is a log the player's Подруб laid and he still remembers (not expired, still that log). */
	public static boolean isOwnLog(ServerPlayer player, BlockPos pos) {
		ArrayDeque<Laid> kept = LAID.get(player.getUUID());
		if (kept == null) return false;
		ServerLevel level = player.level();
		long now = now(level.getServer());
		boolean found = false;
		for (Iterator<Laid> it = kept.iterator(); it.hasNext() && !found;) {
			Laid laid = it.next();
			if (laid.expires <= now) {
				it.remove();
			} else if (laid.dimension == level.dimension() && laid.positions.contains(pos)) {
				if (level.getBlockState(pos).is(laid.log)) {
					found = true;
				} else {
					laid.positions.remove(pos);
				}
			}
		}
		if (kept.isEmpty()) LAID.remove(player.getUUID());
		return found;
	}

	/**
	 * Every two ticks: the owner who holds the genuine axe and looks at one of his own laid logs has the modifier on
	 * BLOCK_BREAK_SPEED, everyone else has it off. Added only when it is missing or differs, so the attribute is not sent
	 * again every pass.
	 */
	public static void chopPass(MinecraftServer server) {
		UndercutRules rules = null;
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			AttributeInstance speed = player.getAttribute(Attributes.BLOCK_BREAK_SPEED);
			if (speed == null) continue;
			boolean has = speed.hasModifier(CHOP);
			if (!has && !LAID.containsKey(player.getUUID())) continue;
			if (wantsChop(player)) {
				if (rules == null) rules = rules();
				AttributeModifier current = speed.getModifier(CHOP);
				if (current == null || current.amount() != rules.chopSpeed()) {
					speed.addOrUpdateTransientModifier(new AttributeModifier(CHOP, rules.chopSpeed(), AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
				}
			} else if (has) {
				speed.removeModifier(CHOP);
			}
		}
	}

	// Alive, the genuine axe in the main hand, and the block in the crosshair within his reach is one of his own laid logs
	// (the look, not the dig: see the known limit in the class comment)
	private static boolean wantsChop(ServerPlayer player) {
		if (!player.isAlive() || player.isSpectator() || !LAID.containsKey(player.getUUID())) return false;
		LoadoutEntry entry = LoadoutService.sounding(player, POWER);
		if (entry == null || entry.slot() != PowerSlot.MAINHAND) return false;
		HitResult hit = player.pick(player.blockInteractionRange(), 1.0F, false);
		return hit.getType() == HitResult.Type.BLOCK && hit instanceof BlockHitResult block && isOwnLog(player, block.getBlockPos());
	}

	// The speed-up taken off at once: the player leaves, changes level, dies
	private static void dropChop(ServerPlayer player) {
		AttributeInstance speed = player.getAttribute(Attributes.BLOCK_BREAK_SPEED);
		if (speed != null) speed.removeModifier(CHOP);
	}
}
