package dev.veldar.combat;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;

import dev.veldar.Veldar;

/**
 * The ordered chain behind the damage mixin (M3, mixin/LivingEntityMixin). Powers that change how much one hit does to a
 * living entity register here instead of adding injections of their own, so the order between them is written in one
 * place and the mixin stays a two-line delegate.
 * <p>
 * Where the chain runs (javap 26.3). hurtServer prepares the amount (Player.hurtServer scales it with the difficulty,
 * LivingEntity.hurtServer cuts it by a blocking shield and the freeze and helmet rules) and calls actuallyHurt, which
 * LivingEntity and Player each implement (Player's does not call super) and which both ask getDamageAfterArmorAbsorb and
 * then getDamageAfterMagicAbsorb. The amount that only exists inside actuallyHurt, after armor, the Resistance effect
 * and the protection enchantments, is therefore reached at these two methods, which nothing else calls, not at
 * hurtServer. Nothing overrides getDamageAfterArmorAbsorb. Witch overrides getDamageAfterMagicAbsorb and cuts the amount
 * after super (damage of her own making: 0; a type of WITCH_RESISTANT_TO: x0.15), so on a witch the AFTER_ARMOR amount is
 * the one before that cut, not the damage dealt:
 * <ul>
 * <li>PRE_ARMOR: the amount as it enters the armor step (after the difficulty scaling and a shield, before armor). It
 * also decides how much the armor pieces lose in durability. The cut of what a dried mob deals (Сухота, 0.2.11) is the first
 * to register here: armor then reduces the already cut blow.</li>
 * <li>AFTER_ARMOR: the amount after armor, Resistance and enchantments, which is what is then taken from the absorption
 * hearts and the health: the damage dealt (but on a witch, see above). A transferred Bulwark hit must fit in the
 * shared reserve at this point to enter the chain. Hooks run in ascending order: ORDER_BULWARK (personal absorption),
 * ORDER_HEAVY_HIT (the Железное Сердце rider that weakens a heavy mob hit, 0.2.6; its threshold and cap see the remainder), ORDER_BONUS (raises such as the extra tenth a dried mob takes, 0.2.11, and the 20% of Гон on a marked mob, 0.2.12), ORDER_RADUNITSA (the lights),
 * ORDER_CAP (ceilings: MaceCap), so
 * nothing a bonus adds can lift a capped hit and a cap sees what the cuts left.</li>
 * </ul>
 * The Набат edge (0.2.6) judges the finished hit and so comes after every hook: its observer sits at ORDER_EDGE, past the
 * ceilings. It takes down what a hit will do (the number the death node later needs for the debt) and, for a player who is
 * already on the edge, turns the hit into debt and returns 0, so the health is not touched. It never raises or lowers a
 * hit of anyone else.
 * <p>
 * A hook gets the victim, the source and the amount so far and returns the amount for the next one; it runs on the server
 * thread for a server-side victim only. Registration order breaks ties inside one order value. With no hook registered at
 * a stage the amount passes through unchanged (the same float, so vanilla numbers stay exact). A hook that throws, or
 * returns NaN, is skipped (logged) rather than allowed to break a hit; a negative result counts as 0.
 */
public final class DamageHooks {
	public enum Stage {
		PRE_ARMOR,
		AFTER_ARMOR
	}

	// The documented places inside AFTER_ARMOR; the numbers only leave room between the hooks
	public static final int ORDER_BULWARK = 100;
	public static final int ORDER_HEAVY_HIT = 200;
	public static final int ORDER_BONUS = 300;
	// Personal light absorption sees combat bonuses before the mace ceiling and the death observer.
	public static final int ORDER_RADUNITSA = 900;
	public static final int ORDER_CAP = 1000;
	// The Набат edge sees the finished hit (Tocsin.observe)
	public static final int ORDER_EDGE = 2000;

	@FunctionalInterface
	public interface Hook {
		float apply(LivingEntity victim, DamageSource source, float amount);
	}

	private record Entry(Stage stage, int order, long sequence, String name, Hook hook) {
		static final Comparator<Entry> ORDER = Comparator.comparingInt(Entry::order).thenComparingLong(Entry::sequence);
	}

	/** A registered hook; closing it takes the hook out again (tests, and a reload that replaces a hook). */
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

	// One immutable sorted list per stage, swapped whole: damage is rare enough to copy on write, and a read takes no lock
	private static volatile List<Entry> preArmor = List.of();
	private static volatile List<Entry> afterArmor = List.of();
	private static long sequence;

	private DamageHooks() {
	}

	public static synchronized Registration register(Stage stage, int order, String name, Hook hook) {
		Entry entry = new Entry(stage, order, sequence++, name, hook);
		List<Entry> next = new ArrayList<>(list(stage));
		next.add(entry);
		next.sort(Entry.ORDER);
		set(stage, List.copyOf(next));
		return new Registration(entry);
	}

	private static synchronized void unregister(Entry entry) {
		List<Entry> next = new ArrayList<>(list(entry.stage()));
		next.remove(entry);
		set(entry.stage(), List.copyOf(next));
	}

	/** The names of the hooks of a stage in the order they run (tests, and the log of what is wired). */
	public static List<String> names(Stage stage) {
		return list(stage).stream().map(Entry::name).toList();
	}

	/**
	 * Runs the stage's hooks over the amount and returns the result; the amount itself when the stage has no hook or the
	 * victim is not on a server level.
	 */
	public static float apply(Stage stage, LivingEntity victim, DamageSource source, float amount) {
		List<Entry> hooks = list(stage);
		if (hooks.isEmpty() || !(victim.level() instanceof ServerLevel)) return amount;
		float current = amount;
		for (Entry entry : hooks) {
			float next;
			try {
				next = entry.hook().apply(victim, source, current);
			} catch (RuntimeException e) {
				Veldar.LOGGER.error("[Veldar] хук урона {} ({}) упал, удар идёт без него", entry.name(), stage, e);
				continue;
			}
			if (Float.isNaN(next)) {
				Veldar.LOGGER.error("[Veldar] хук урона {} ({}) вернул NaN, удар идёт без него", entry.name(), stage);
				continue;
			}
			current = Math.max(0.0F, next);
		}
		return current;
	}

	/** Tests only: every hook of both stages, to put back with restore after a step that needs the chain empty. */
	public static synchronized Snapshot snapshot() {
		return new Snapshot(preArmor, afterArmor);
	}

	public static synchronized void restore(Snapshot saved) {
		preArmor = saved.preArmor;
		afterArmor = saved.afterArmor;
	}

	/** Tests only: the chain emptied (the hooks of the mod included); put it back with restore. */
	public static synchronized void clear() {
		preArmor = List.of();
		afterArmor = List.of();
	}

	public static final class Snapshot {
		private final List<Entry> preArmor;
		private final List<Entry> afterArmor;

		private Snapshot(List<Entry> preArmor, List<Entry> afterArmor) {
			this.preArmor = preArmor;
			this.afterArmor = afterArmor;
		}
	}

	private static List<Entry> list(Stage stage) {
		return stage == Stage.PRE_ARMOR ? preArmor : afterArmor;
	}

	private static void set(Stage stage, List<Entry> entries) {
		if (stage == Stage.PRE_ARMOR) {
			preArmor = entries;
		} else {
			afterArmor = entries;
		}
	}
}
