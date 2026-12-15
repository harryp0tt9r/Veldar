package dev.veldar.rescue;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;

import dev.veldar.Veldar;

/**
 * The node that cancels a player's death (docs/dev/powers/iron_heart.md, «Набат», «Порука»): one listener on Fabric's
 * ServerLivingEntityEvents.ALLOW_DEATH and an ordered list of savers behind it. The savers are Набат (0.2.6), Порука
 * (0.6.4) and «Вернуть» of Бурелом (later), in that order: the free self-rescue first, then the one that costs a friend's
 * hearts, then the one that costs a soul, so a cheaper rescue never lets a dearer one be spent. At most one saves a death
 * (the first that does), and none runs for a player in creative or spectator mode or for a death that is not to be undone.
 * <p>
 * What Fabric gives (Fabric API 0.162.0+26.3 and javap 26.3). ALLOW_DEATH is the redirect of the second isDeadOrDying()
 * in LivingEntity.hurtServer: it runs after the damage was taken and before checkTotemDeathProtection, so a saver acts
 * ahead of the totem and the totem is not spent; and returning false only skips this death, it does not heal, so a saver
 * sets the health itself (the node checks that it did and makes it 1 if not) or the player would die next tick.
 * <p>
 * A death that is never undone: the void (out_of_world, which also ends every attempt to hide in a fall), /kill
 * (generic_kill, LivingEntity.kill is a hurtServer with that type) and the debt of the Lodge itself (veldar:debt, the
 * price that was agreed: the edge is not entered again by the debt it collects). Server thread only.
 */
public final class DeathSaves {
	// The order of the savers: the lower runs first
	public static final int ORDER_TOCSIN = 100;
	public static final int ORDER_SURETY = 200;
	public static final int ORDER_RETURN = 300;

	/** Tries to undo this death; true means the player was saved (the health is above 0). */
	@FunctionalInterface
	public interface Saver {
		boolean save(ServerPlayer player, DamageSource source, float amount);
	}

	private record Entry(int order, long sequence, String name, Saver saver) {
		static final Comparator<Entry> ORDER = Comparator.comparingInt(Entry::order).thenComparingLong(Entry::sequence);
	}

	/** A registered saver; closing it takes the saver out again (tests). */
	public static final class Registration implements AutoCloseable {
		private final Entry entry;

		private Registration(Entry entry) {
			this.entry = entry;
		}

		@Override
		public void close() {
			unregister(entry);
		}
	}

	private static volatile List<Entry> savers = List.of();
	private static long sequence;

	private DeathSaves() {
	}

	public static void init() {
		ServerLivingEntityEvents.ALLOW_DEATH.register(DeathSaves::allowDeath);
	}

	public static synchronized Registration register(int order, String name, Saver saver) {
		Entry entry = new Entry(order, sequence++, name, saver);
		List<Entry> next = new ArrayList<>(savers);
		next.add(entry);
		next.sort(Entry.ORDER);
		savers = List.copyOf(next);
		return new Registration(entry);
	}

	private static synchronized void unregister(Entry entry) {
		List<Entry> next = new ArrayList<>(savers);
		next.remove(entry);
		savers = List.copyOf(next);
	}

	/** The names of the savers in the order they are tried (tests, and the log of what is wired). */
	public static List<String> names() {
		return savers.stream().map(Entry::name).toList();
	}

	/** Tests only: every saver, to put back with restore after a step that needs the node empty. */
	public static synchronized Snapshot snapshot() {
		return new Snapshot(savers);
	}

	public static synchronized void restore(Snapshot saved) {
		savers = saved.savers;
	}

	public static synchronized void clear() {
		savers = List.of();
	}

	public static final class Snapshot {
		private final List<Entry> savers;

		private Snapshot(List<Entry> savers) {
			this.savers = savers;
		}
	}

	/** Whether a death by this source may be undone at all: not the void, not /kill, not the debt of the Lodge. */
	public static boolean saveable(DamageSource source) {
		return !(source.is(DamageTypes.FELL_OUT_OF_WORLD) || source.is(DamageTypes.GENERIC_KILL) || source.is(DebtDamage.DEBT));
	}

	/**
	 * Fabric's ALLOW_DEATH: false when a saver undid the death. A saver that throws is skipped (logged) and the next is
	 * tried; if all of them decline, the death goes ahead and the totem check follows.
	 */
	static boolean allowDeath(LivingEntity entity, DamageSource source, float amount) {
		if (!saveable(source)) return true;
		if (entity instanceof TamableAnimal pet) return !Surety.save(pet, source, amount);
		if (!(entity instanceof ServerPlayer player) || player.isCreative() || player.isSpectator()) return true;
		for (Entry entry : savers) {
			boolean saved;
			try {
				saved = entry.saver().save(player, source, amount);
			} catch (RuntimeException e) {
				Veldar.LOGGER.error("[Veldar] спасение от смерти {} упало, игрок {} умирает как обычно", entry.name(), player.getPlainTextName(), e);
				continue;
			}
			if (!saved) continue;
			// A saver that forgot to heal would leave a player at 0 who dies next tick: one rescue, and it holds
			if (player.getHealth() <= 0.0F) player.setHealth(1.0F);
			return false;
		}
		return true;
	}
}
