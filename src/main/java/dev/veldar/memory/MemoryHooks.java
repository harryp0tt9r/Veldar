package dev.veldar.memory;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.ToLongFunction;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.projectile.arrow.ThrownTrident;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.tag.convention.v2.ConventionalBlockTags;

import dev.veldar.Veldar;
import dev.veldar.access.AccessService;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Artifacts;
import dev.veldar.block.PlacedBlocks;
import dev.veldar.power.PowerSlot;
import dev.veldar.scheduler.VeldarScheduler;

/**
 * The game events that make the ten masters remember (0.2.14; the counters and thresholds are MemoryRules). Each master has
 * one source, and only the player who may use the stack and holds it where its powers work (the main hand, or its armor slot)
 * gets the count; a stranger's or a twin's stack counts nothing (AccessService), nor does a player in creative or spectator.
 * <ul>
 * <li>Железное Сердце, hits taken: damage above 0 from another entity (not fall, fire, cactus or his own arrow), chest worn.</li>
 * <li>Суховей, kills: a melee kill with the sword in the main hand.</li>
 * <li>Змееуст, arrows landed: an own arrow (not a trident) hits a living entity, the bow in the main hand.</li>
 * <li>Полоз, ores mined: a block of c:ores broken, the pickaxe in hand. Земля: a block of the shovel's tag. Бурелом: a log that
 * stands on the ground (#dirt below it), so a trunk chopped from the bottom counts once, not once per log. A block the
 * player placed (PlacedBlocks) never counts, so place-and-break farms nothing. The breaks the block node re-fires (the vein, the
 * trench) count: ground dug is ground dug.</li>
 * <li>Ночница, minutes worn: a minute of the helmet on. Буревестник, minutes travelled: a minute of the leggings on with at least
 * MIN_BLOCKS walked in it (a jump of more than TELEPORT blocks in one second is no walking). Звездопад, falls absorbed: a fall the boots
 * cancelled. Путеводная Звезда, journeys: a К огню arrival.</li>
 * </ul>
 * <b>Buffer.</b> Nothing is written into a stack at the moment of the event. A changed component on the held tool resets the
 * client's dig progress (the client compares stacks with their components) and an equipment change fires on every write, so the
 * count waits in a per-player map keyed by the stack's instance id, and is written at most every FLUSH_TICKS (30 s), when the
 * player leaves, and as soon as the tool is no longer in his hand (a slot change). While the player is digging, drawing a bow or
 * using an item, or broke a block in the last 2 seconds, the held tool is left alone and the write waits for the next second.
 * The stack is found again by its instance id in the player's own inventory: a stack that left it (dropped, in a chest, an
 * obelisk, a grave) is never written, and its pending count is lost. Server thread only.
 */
public final class MemoryHooks {
	// 30 seconds
	public static final int FLUSH_TICKS = 600;
	// A minute of wearing
	public static final int MINUTE_TICKS = 1200;
	// The Буревестник counts a minute only if he walked this far in it
	public static final double MIN_BLOCKS = 100.0;
	// One second of walking is never this long: the step was a teleport
	public static final double TELEPORT = 32.0;
	// After a break the held tool is not written for this long
	public static final int QUIET_AFTER_BREAK = 40;

	private static final String IRON_HEART = "iron_heart";
	private static final String NIGHT_HAG = "night_hag";
	private static final String STORM_PETREL = "storm_petrel";
	private static final String STARFALL = "starfall";
	private static final String DRY_WIND = "dry_wind";
	private static final String SNAKE_TONGUE = "snake_tongue";
	private static final String GREAT_SERPENT = "great_serpent";
	private static final String WINDFALL = "windfall";
	private static final String EARTH_RUMBLE = "earth_rumble";
	private static final String LODESTAR = "lodestar";

	private record Key(UUID instance, String counter) {
	}

	private static final class Pending {
		int amount;
		final long since;
		// Counted while the stack was in the main hand: a slot change releases it
		final boolean mainHand;

		Pending(long since, boolean mainHand) {
			this.since = since;
			this.mainHand = mainHand;
		}
	}

	// Minutes of wearing and walking: ticks into the current minute and blocks walked in it
	private static final class Wear {
		int helmetTicks;
		int leggingsTicks;
		double blocks;
		@Nullable ResourceKey<Level> dimension;
		double x;
		double z;
	}

	private static final Map<UUID, Map<Key, Pending>> PENDING = new HashMap<>();
	private static final Map<UUID, Wear> WEAR = new HashMap<>();
	private static final Map<UUID, Long> LAST_BREAK = new HashMap<>();
	private static volatile ToLongFunction<MinecraftServer> clock = MinecraftServer::getTickCount;

	private MemoryHooks() {
	}

	public static void init() {
		PlayerBlockBreakEvents.AFTER.register(MemoryHooks::afterBreak);
		// Before the player is saved (Fabric fires LEAVE at the head of PlayerList.remove)
		ServerPlayerEvents.LEAVE.register(player -> {
			flush(player, true);
			forget(player.getUUID());
		});
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> clear());
		ServerLifecycleEvents.SERVER_STARTING.register(server -> clear());
		VeldarScheduler.every(20, "memory", server -> {
			for (ServerPlayer player : server.getPlayerList().getPlayers()) {
				try {
					second(player);
				} catch (RuntimeException e) {
					Veldar.LOGGER.error("[Veldar] память игрока {}: проход упал", player.getPlainTextName(), e);
				}
			}
		});
	}

	// Replaces the tick clock of the buffer, for tests; returns the one that was there
	public static ToLongFunction<MinecraftServer> setClock(@Nullable ToLongFunction<MinecraftServer> replacement) {
		ToLongFunction<MinecraftServer> before = clock;
		clock = replacement != null ? replacement : MinecraftServer::getTickCount;
		return before;
	}

	private static long now(ServerPlayer player) {
		return clock.applyAsLong(player.level().getServer());
	}

	// ----- The sources

	/** Damage a player took (CombatEvents.afterDamage): the Железное Сердце's hit, from another entity, above 0. */
	public static void damageTaken(ServerPlayer victim, DamageSource source, float damage) {
		Entity attacker = source.getEntity();
		if (damage > 0.0F && attacker != null && attacker != victim) note(victim, IRON_HEART, 1);
	}

	/** A kill (CombatEvents.afterKilled): the Суховей's, in melee; and the Змееуст's arrow that killed. */
	public static void killed(Entity killer, LivingEntity killed, DamageSource source) {
		if (!(killer instanceof ServerPlayer player) || killed == player) return;
		if (source.getDirectEntity() == player) note(player, DRY_WIND, 1);
		else arrowLanded(player, killed, source);
	}

	/** Damage dealt (CombatEvents.afterDamage, not fired for a killing blow): the Змееуст's arrow. */
	public static void damageDealt(LivingEntity victim, DamageSource source, float damage) {
		if (damage > 0.0F && source.getEntity() instanceof ServerPlayer player && victim != player) arrowLanded(player, victim, source);
	}

	private static void arrowLanded(ServerPlayer player, LivingEntity victim, DamageSource source) {
		if (source.getDirectEntity() instanceof AbstractArrow arrow && !(arrow instanceof ThrownTrident) && arrow.getOwner() == player) {
			note(player, SNAKE_TONGUE, 1);
		}
	}

	/** A fall the boots cancelled (CatchFall.allowDamage). */
	public static void fallAbsorbed(ServerPlayer player) {
		note(player, STARFALL, 1);
	}

	/** A К огню arrival (HearthPath). */
	public static void journey(ServerPlayer player) {
		note(player, LODESTAR, 1);
	}

	private static void afterBreak(Level level, net.minecraft.world.entity.player.Player who, BlockPos pos, BlockState state,
			@Nullable BlockEntity blockEntity) {
		if (!(who instanceof ServerPlayer player) || player.isCreative() || player.isSpectator()) return;
		LAST_BREAK.put(player.getUUID(), now(player));
		// A block the player placed: it leaves the ring in a later phase of this same event
		if (PlacedBlocks.contains(level, pos)) return;
		ArtifactData data = Artifacts.data(player.getMainHandItem());
		Optional<Identifier> master = data == null ? Optional.empty() : data.master();
		if (master.isEmpty()) return;
		String path = master.get().getPath();
		if (GREAT_SERPENT.equals(path) && state.is(ConventionalBlockTags.ORES)) note(player, GREAT_SERPENT, 1);
		else if (EARTH_RUMBLE.equals(path) && state.is(BlockTags.MINEABLE_WITH_SHOVEL) && !(state.getBlock() instanceof FallingBlock)) note(player, EARTH_RUMBLE, 1);
		else if (WINDFALL.equals(path) && state.is(BlockTags.LOGS) && level.getBlockState(pos.below()).is(BlockTags.DIRT)) {
			note(player, WINDFALL, 1);
		}
	}

	/**
	 * One second of a player (the scheduler; tests call it by hand): a minute of the helmet
	 * and of the leggings is counted, and the buffer is written when it is due.
	 */
	public static void second(ServerPlayer player) {
		if (!player.isAlive()) return;
		Wear wear = WEAR.computeIfAbsent(player.getUUID(), id -> new Wear());
		boolean counting = !player.isCreative() && !player.isSpectator();
		if (counting && wornMaster(player, NIGHT_HAG) != null) {
			wear.helmetTicks += 20;
			if (wear.helmetTicks >= MINUTE_TICKS) {
				wear.helmetTicks -= MINUTE_TICKS;
				note(player, NIGHT_HAG, 1);
			}
		} else {
			wear.helmetTicks = 0;
		}
		walked(player, wear, counting && wornMaster(player, STORM_PETREL) != null);
		flush(player, false);
	}

	private static void walked(ServerPlayer player, Wear wear, boolean worn) {
		ResourceKey<Level> dimension = player.level().dimension();
		double dx = player.getX() - wear.x;
		double dz = player.getZ() - wear.z;
		double step = Math.sqrt(dx * dx + dz * dz);
		boolean known = dimension.equals(wear.dimension);
		wear.dimension = dimension;
		wear.x = player.getX();
		wear.z = player.getZ();
		if (!worn) {
			wear.leggingsTicks = 0;
			wear.blocks = 0.0;
			return;
		}
		if (known && step <= TELEPORT) wear.blocks += step;
		wear.leggingsTicks += 20;
		if (wear.leggingsTicks < MINUTE_TICKS) return;
		if (wear.blocks >= MIN_BLOCKS) note(player, STORM_PETREL, 1);
		wear.leggingsTicks = 0;
		wear.blocks = 0.0;
	}

	// ----- The count

	/**
	 * Counts amount for the master's primary counter: the stack must be the player's own, in the slot where its powers work,
	 * and answer to him. The count waits in the buffer. False when nothing was counted.
	 */
	public static boolean note(ServerPlayer player, String master, int amount) {
		if (amount <= 0 || player.isCreative() || player.isSpectator()) return false;
		Identifier id = Veldar.id(master);
		Optional<MemoryDef> def = MemoryRules.master(id);
		ItemStack stack = wornMaster(player, master);
		if (def.isEmpty() || stack == null || !AccessService.canUse(player, stack).granted()) return false;
		ArtifactData data = Artifacts.data(stack);
		Key key = new Key(data.instance(), def.get().counter());
		long now = now(player);
		boolean mainHand = PowerSlot.of(stack) == PowerSlot.MAINHAND;
		Pending pending = PENDING.computeIfAbsent(player.getUUID(), uuid -> new HashMap<>()).computeIfAbsent(key, k -> new Pending(now, mainHand));
		pending.amount = (int) Math.min(Integer.MAX_VALUE, (long) pending.amount + amount);
		return true;
	}

	// The master's stack in the slot where its powers work, or null
	private static @Nullable ItemStack wornMaster(ServerPlayer player, String master) {
		Identifier id = Veldar.id(master);
		for (PowerSlot slot : PowerSlot.values()) {
			ItemStack stack = player.getItemBySlot(slot.equipmentSlot());
			ArtifactData data = Artifacts.data(stack);
			if (data != null && data.master().isPresent() && data.master().get().equals(id) && PowerSlot.of(stack) == slot) return stack;
		}
		return null;
	}

	/** What is waiting to be written for this player and counter, summed over his stacks (tests). */
	public static int pending(ServerPlayer player, String counter) {
		int sum = 0;
		for (Map.Entry<Key, Pending> entry : PENDING.getOrDefault(player.getUUID(), Map.of()).entrySet()) {
			if (entry.getKey().counter().equals(counter)) sum += entry.getValue().amount;
		}
		return sum;
	}

	/**
	 * Writes the buffer into the stacks. force (leaving, tests) writes all of it. Otherwise an entry goes when it is 30 seconds
	 * old or its tool left the main hand, and the held tool waits while the player digs, draws or uses an item, or broke a block a
	 * moment ago. An entry whose stack is no longer in the player's inventory is dropped without a write.
	 */
	public static void flush(ServerPlayer player, boolean force) {
		Map<Key, Pending> mine = PENDING.get(player.getUUID());
		if (mine == null) return;
		long now = now(player);
		Iterator<Map.Entry<Key, Pending>> it = mine.entrySet().iterator();
		while (it.hasNext()) {
			Map.Entry<Key, Pending> entry = it.next();
			Pending pending = entry.getValue();
			ItemStack stack = find(player, entry.getKey().instance());
			if (stack == null) {
				it.remove();
				continue;
			}
			if (!force) {
				boolean held = stack == player.getMainHandItem();
				boolean due = now - pending.since >= FLUSH_TICKS || pending.since > now;
				boolean released = pending.mainHand && !held;
				if (!due && !released) continue;
				if (held && busy(player, now)) continue;
			}
			it.remove();
			MemoryService.bump(player, stack, entry.getKey().counter(), pending.amount);
		}
		if (mine.isEmpty()) PENDING.remove(player.getUUID());
	}

	// The player is digging, drawing a bow, eating or blocking, or broke a block a moment ago
	private static boolean busy(ServerPlayer player, long now) {
		if (player.isUsingItem() || player.gameMode.isDestroyingBlock) return true;
		Long broke = LAST_BREAK.get(player.getUUID());
		return broke != null && broke <= now && now - broke < QUIET_AFTER_BREAK;
	}

	// The stack with this instance id in the player's own inventory (worn, held or carried), not a cursor, a chest or an obelisk
	private static @Nullable ItemStack find(ServerPlayer player, UUID instance) {
		Inventory inventory = player.getInventory();
		for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
			ItemStack stack = inventory.getItem(slot);
			ArtifactData data = Artifacts.data(stack);
			if (data != null && data.instance().equals(instance)) return stack;
		}
		return null;
	}

	private static void forget(UUID player) {
		PENDING.remove(player);
		WEAR.remove(player);
		LAST_BREAK.remove(player);
	}

	/** Tests: this player's buffer and counters forgotten without a write. */
	public static void release(UUID player) {
		forget(player);
	}

	public static void clear() {
		PENDING.clear();
		WEAR.clear();
		LAST_BREAK.clear();
	}
}
