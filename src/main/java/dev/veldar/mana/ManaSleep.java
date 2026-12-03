package dev.veldar.mana;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.attribute.BedRule;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.AbstractBedBlock;
import net.minecraft.world.level.block.StrawBedBlock;
import net.minecraft.world.level.block.state.BlockState;

import net.fabricmc.fabric.api.entity.event.v1.EntitySleepEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;

/**
 * Sleep fills the flask (docs/MANA_ECONOMY.md, «Дом, сон, смерть»): a real sleep until morning in a real bed gives a full
 * flask, at most once per 20 minutes of server ticks; waking early gives nothing, nor does a bed that is no bed.
 * <p>
 * Verified on 26.3: Fabric's STOP_SLEEPING fires at the head of LivingEntity.stopSleeping, which Player.stopSleepInBed
 * calls first and only then overwrites the sleep counter (0 or 100); at that moment isSleepingLongEnough() (asleep and
 * counter at 100) still answers for the sleep that ends. But the morning skip wakes the players in
 * ServerLevel.wakeUpAllPlayers before the same tick's updateSkyBrightness, so the bed still says «dark» in the event.
 * The event therefore only notes the sleeper and the bed's rule; the morning is judged at the end of the server tick,
 * when the sky is up to date: a bed that no longer lets one sleep means the night is over (the skip, or the sleeper woken
 * by the day), a bed that does means he left in the night.
 */
public final class ManaSleep {
	// 20 minutes of server ticks between two fills of one player
	public static final int COOLDOWN_TICKS = 24000;

	private record Waking(UUID player, BedRule rule) {
	}

	private static final List<Waking> WAKING = new ArrayList<>();
	private static final Map<UUID, Long> LAST_FILL = new HashMap<>();

	private ManaSleep() {
	}

	static void init() {
		EntitySleepEvents.STOP_SLEEPING.register(ManaSleep::onStopSleeping);
		ServerTickEvents.END_SERVER_TICK.register(ManaSleep::resolve);
	}

	/**
	 * A player stops sleeping at this position. Counts only a sleep that lasted (the counter reached its limit) in a real
	 * bed (a bed block; the vanilla straw bed is the «соломенная постель» that gives nothing); everything else is an early
	 * wake and gives nothing.
	 */
	static void onStopSleeping(LivingEntity entity, BlockPos pos) {
		if (!(entity instanceof ServerPlayer player) || !player.isSleepingLongEnough()) return;
		ServerLevel level = player.level();
		BlockState state = level.getBlockState(pos);
		if (!(state.getBlock() instanceof AbstractBedBlock bed) || bed instanceof StrawBedBlock) return;
		WAKING.removeIf(waking -> waking.player().equals(player.getUUID()));
		WAKING.add(new Waking(player.getUUID(), bed.getBedRule(level, pos)));
	}

	/**
	 * The end of the server tick: the sleepers who woke after a lasting sleep in a bed. The morning has come when the bed's
	 * rule no longer lets one sleep; then the flask is filled, unless it was filled less than 20 minutes ago.
	 */
	public static void resolve(MinecraftServer server) {
		if (WAKING.isEmpty()) return;
		List<Waking> pending = List.copyOf(WAKING);
		WAKING.clear();
		for (Waking waking : pending) {
			ServerPlayer player = server.getPlayerList().getPlayer(waking.player());
			if (player == null || !player.isAlive()) continue;
			fillIfMorning(player, waking.rule());
		}
	}

	/** The rule of the fill: the morning, and the 20 minutes. True when the flask was filled. */
	static boolean fillIfMorning(ServerPlayer player, BedRule rule) {
		if (rule.canSleep(player.level())) return false;
		long now = ManaService.now(player);
		Long last = LAST_FILL.get(player.getUUID());
		// A clock that went back (an integrated server reopened) counts as long ago
		if (last != null && now >= last && now - last < COOLDOWN_TICKS) return false;
		LAST_FILL.put(player.getUUID(), now);
		int before = ManaService.centi(player);
		ManaStats.income(player.getUUID(), ManaStats.Income.SLEEP, ManaService.fill(player) - before);
		return true;
	}

	public static void clear() {
		WAKING.clear();
		LAST_FILL.clear();
	}

	// Tests: one player's last fill forgotten
	public static void forget(UUID player) {
		LAST_FILL.remove(player);
		WAKING.removeIf(waking -> waking.player().equals(player));
	}
}
