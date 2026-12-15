package dev.veldar.drought;

import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.ToLongFunction;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.Holder;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;

import dev.veldar.Veldar;
import dev.veldar.combat.CanAffect;
import dev.veldar.combat.DamageHooks;
import dev.veldar.mana.DripService;
import dev.veldar.mana.ManaService;
import dev.veldar.power.Ambience;
import dev.veldar.power.LoadoutEntry;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerDef;
import dev.veldar.power.PowerKind;
import dev.veldar.power.PowerSlot;
import dev.veldar.power.Powers;
import dev.veldar.scheduler.VeldarScheduler;

/**
 * Сухота, stage 1 of the Суховей sword (docs/powers/dry_wind.md, docs/dev/powers/dry_wind.md), a passive of class П.
 * <ul>
 * <li><b>A counted hit.</b> The wielder (the genuine sword in the main hand, granted, stage 1 or more) hits a Mob as the
 * target of his attack (a sweep victim gets nothing; not a player, not an armor stand) with attack strength of 0.9 or more,
 * and the hit lands (Fabric AFTER_DAMAGE on that mob with the player as the direct entity and damage taken). The strength is
 * read on the server before vanilla resets it, at the AttackEntityCallback that fires at the head of Player.attack. Any mob
 * counts, not only enemies: the wielder picked the target. A killing blow lays nothing (AFTER_DAMAGE does not fire for it).</li>
 * <li><b>Stacks.</b> +1 for a counted hit, to 5; a boss of #veldar:bosses to 3 and never dried; every counted hit makes the
 * timer 160 ticks again, and when it runs out all the stacks fall off. One count for a mob, however many wielders hit it. Server
 * memory keyed by the mob's UUID, dropped when the mob dies, is removed or unloads, and cleared when the server stops.</li>
 * <li><b>Effects at N stacks.</b> The mob's outgoing damage is cut by 8% x N in the PRE_ARMOR stage of the damage chain
 * (DamageHooks) for any victim when the damage source's entity is the mob: its blows, its arrows, its fireballs; poison, fire
 * and the like name no mob and are never cut. Its speed is 3% x N lower (modifier veldar:drought_slow on MOVEMENT_SPEED and,
 * if it has one, FLYING_SPEED). At 5 stacks it is dried: veldar:drought_dried makes it 20% smaller (SCALE, the box too, which
 * the game syncs) and it takes 10% more from everything (AFTER_ARMOR at ORDER_BONUS, so a cap that follows still caps). No
 * vanilla effect and no icon.</li>
 * <li><b>The price.</b> The first counted hit of a wielder on a mob new to him calls the drop once (ManaService.drip, trigger
 * first_dry); the mob is then in his set until its stacks fall off, it dies or he leaves, and his later hits on it ask for no
 * drop. Paid, the hit is at full strength. Under the line of the Ether the hit is made half strength and nothing is taken: it
 * lays no more than 3 stacks, dries nothing (stacks already above 3 stay), and the mob does not throw ash. A later hit is half
 * strength while DripService.isWeak holds. A mob whose first hit was weak is not in the set, so a later hit asks again.</li>
 * <li><b>Ash.</b> A mob with 3 stacks or more that dies for any reason within the 8 s, not a boss and not left weak by its last
 * hit, throws ash: the nearest enemies (CanAffect.enemy, an area effect like the ring of the Подхват: never a villager, a pet, an
 * animal, a golem, a player, a boss) within 4 blocks get 2 stacks each, free, with a fresh timer; at most 8 receivers in a
 * server tick for all deaths together. A receiver that dies later with 3 stacks throws ash again. {@link #lay} is the seam that
 * lays stacks with no drop and is what the spread uses (the Перекличка of 0.6.8 will).</li>
 * </ul>
 * Crossing the full stack cap on a hostile, non-boss mob arms one withering impulse unless its last direct hit was weak.
 * The due pass rechecks health and credits the fifth hit or the player behind incoming ash. Withering uses regular server
 * damage and leaves the carrier in place for the single death callback. Жажда consumes the same carrier.
 * <p>
 * Seen and heard: ash dust 0xB4B0A4 falls from a mob with stacks every 10 ticks, thicker with each stack; a quiet wither
 * skeleton wheeze when a mob reaches its third stack (by a hit or by ash); a puff on a spread. No sign. Only mobs: players never carry stacks, a sword hit
 * on a player is ordinary. The clock is the server tick counter (a seam for tests). Server thread only.
 */
public final class Drought {
	public static final Identifier POWER = Veldar.id("drought");
	private static final ResourceKey<DamageType> WITHERING = ResourceKey.create(Registries.DAMAGE_TYPE, Veldar.id("drought_withering"));
	public static final String TRIGGER = "first_dry";
	// The dust colour of the Суховей (docs/MASTER_POWERS.md): light ash
	public static final int ASH = 0xB4B0A4;
	public static final Identifier SLOW = Veldar.id("drought_slow");
	public static final Identifier DRIED = Veldar.id("drought_dried");
	// The stack at which the wheeze sounds
	private static final int WHEEZE_AT = 3;
	private static final int WITHERING_ASH = 0xDDD8C6;
	// The order of the cut in the PRE_ARMOR stage: nothing else sits there yet
	private static final int ORDER_CUT = 100;
	static final int EXPIRY_PERIOD = 2;
	static final int ASH_PERIOD = 10;

	/** What the mob carries: the stacks, when they fall off, whether its last counted hit was weak, who has paid for it. */
	private static final class Dry {
		final Mob mob;
		int stacks;
		long expires;
		boolean weak;
		boolean dried;
		@Nullable UUID lastStrongOwner;
		@Nullable Withering withering;
		final Set<UUID> paid = new HashSet<>();

		Dry(Mob mob) {
			this.mob = mob;
		}

		// Puts the modifiers right for the stacks now: slower by 3% each (also in the air), dried and smaller at the top
		void apply(DroughtRules rules) {
			dried = stacks >= rules.maxStacks() && !CanAffect.boss(mob);
			double slow = -rules.slowPerStack() * stacks;
			set(Attributes.MOVEMENT_SPEED, SLOW, slow);
			set(Attributes.FLYING_SPEED, SLOW, slow);
			if (dried) {
				set(Attributes.SCALE, DRIED, -rules.driedScale());
			} else {
				remove(Attributes.SCALE, DRIED);
			}
		}

		// Everything this class put on the mob taken off
		void clear() {
			stacks = 0;
			dried = false;
			withering = null;
			removeModifiers();
		}

		void removeModifiers() {
			remove(Attributes.MOVEMENT_SPEED, SLOW);
			remove(Attributes.FLYING_SPEED, SLOW);
			remove(Attributes.SCALE, DRIED);
		}

		// Added only when missing or different, so the attribute is not sent again for nothing; a mob without the attribute is skipped
		private void set(Holder<Attribute> attribute, Identifier id, double amount) {
			AttributeInstance instance = mob.getAttribute(attribute);
			if (instance == null) return;
			AttributeModifier current = instance.getModifier(id);
			if (current != null && current.amount() == amount) return;
			instance.addOrUpdateTransientModifier(new AttributeModifier(id, amount, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
		}

		private void remove(Holder<Attribute> attribute, Identifier id) {
			AttributeInstance instance = mob.getAttribute(attribute);
			if (instance != null) instance.removeModifier(id);
		}
	}

	private record Withering(long due, @Nullable UUID owner) {
	}

	// The swing the callback saw: whose target, how charged, in which tick; used by the first AFTER_DAMAGE on that target
	private record Pending(Mob target, float strength, long tick) {
	}

	private static final Map<UUID, Dry> DRY = new HashMap<>();
	private static final Map<UUID, Pending> PENDING = new HashMap<>();
	private static volatile ToLongFunction<MinecraftServer> clock = MinecraftServer::getTickCount;
	// The tick the spread budget is for, and how many receivers it has used
	private static long spreadTick = -1;
	private static int spreadUsed;

	private Drought() {
	}

	public static void init() {
		AttackEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
			if (!level.isClientSide() && player instanceof ServerPlayer owner && entity instanceof Mob mob) swing(owner, mob);
			return InteractionResult.PASS;
		});
		ServerLivingEntityEvents.AFTER_DAMAGE.register(Drought::afterDamage);
		ServerLivingEntityEvents.AFTER_DEATH.register(Drought::afterDeath);
		ServerEntityEvents.ENTITY_UNLOAD.register((entity, level) -> {
			if (entity instanceof Mob mob) clear(mob);
		});
		ServerPlayerEvents.LEAVE.register(Drought::forgetOwner);
		DamageHooks.register(DamageHooks.Stage.PRE_ARMOR, ORDER_CUT, "drought_cut", Drought::cut);
		DamageHooks.register(DamageHooks.Stage.AFTER_ARMOR, DamageHooks.ORDER_BONUS, "drought_dried", Drought::driedTakesMore);
		VeldarScheduler.every(EXPIRY_PERIOD, "drought", Drought::pass);
		VeldarScheduler.every(ASH_PERIOD, "drought ash", Drought::ash);
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> forgetAll());
		ServerLifecycleEvents.SERVER_STARTING.register(server -> forgetAll());
	}

	// Replaces the clock (the server tick counter by default), for tests; returns the one that was there
	public static ToLongFunction<MinecraftServer> setClock(@Nullable ToLongFunction<MinecraftServer> replacement) {
		ToLongFunction<MinecraftServer> before = clock;
		clock = replacement != null ? replacement : MinecraftServer::getTickCount;
		return before;
	}

	private static long now(MinecraftServer server) {
		return clock.applyAsLong(server);
	}

	// The numbers of the power in the table now; the documented ones when the table has no file for it
	private static DroughtRules rules() {
		return DroughtRules.of(Powers.def(POWER).orElseGet(() -> new PowerDef(POWER, PowerKind.PASSIVE, Map.of())));
	}

	// ----- What a mob carries

	/** The stacks the entity carries now, 0 for anything that is no mob with stacks. */
	public static int stacks(LivingEntity entity) {
		Dry dry = DRY.get(entity.getUUID());
		return dry == null ? 0 : dry.stacks;
	}

	/** Stacks that can still be spent, including between the expiry tick and the next cleanup pass. */
	public static int activeStacks(Mob mob) {
		Dry dry = DRY.get(mob.getUUID());
		if (dry == null || dry.mob != mob || !(mob.level() instanceof ServerLevel level)) return 0;
		return now(level.getServer()) < dry.expires ? dry.stacks : 0;
	}

	/** Whether the entity is dried out (at the top stack, not a boss). */
	public static boolean dried(LivingEntity entity) {
		Dry dry = DRY.get(entity.getUUID());
		return dry != null && dry.dried;
	}

	/** Whether the mob's last counted hit was weak (it then throws no ash). */
	public static boolean weak(Mob mob) {
		Dry dry = DRY.get(mob.getUUID());
		return dry != null && dry.weak;
	}

	/** Whether the wielder has paid for this mob and is in its set. */
	public static boolean paidBy(Mob mob, ServerPlayer owner) {
		Dry dry = DRY.get(mob.getUUID());
		return dry != null && dry.paid.contains(owner.getUUID());
	}

	/** The tick the mob's stacks fall off; 0 when it has none. */
	public static long expires(Mob mob) {
		Dry dry = DRY.get(mob.getUUID());
		return dry == null ? 0L : dry.expires;
	}

	// Tests only: how many mobs carry stacks
	public static int carriers() {
		return DRY.size();
	}

	// Tests only: the tick's budget of receivers is full again (a test clock repeats a tick that an earlier test used)
	public static void resetBudget() {
		spreadTick = -1;
		spreadUsed = 0;
	}

	// Tests only: every stack taken off (the modifiers too) and every swing forgotten
	public static void forgetAll() {
		for (Dry dry : List.copyOf(DRY.values())) dry.clear();
		DRY.clear();
		PENDING.clear();
		spreadTick = -1;
		spreadUsed = 0;
	}

	/** Takes the mob's stacks and modifiers off now. */
	public static void clear(Mob mob) {
		UUID id = mob.getUUID();
		Dry dry = DRY.get(id);
		if (dry != null && dry.mob == mob && DRY.remove(id, dry)) dry.clear();
	}

	/** Remove the stacks for the hit and put the same state back if the game refuses the damage. */
	static boolean consumeForDamage(ServerLevel level, Mob mob, DamageSource source, float damage) {
		UUID id = mob.getUUID();
		Dry dry = DRY.get(id);
		if (dry == null || dry.mob != mob || now(level.getServer()) >= dry.expires) return false;

		DRY.remove(id);
		dry.removeModifiers();
		boolean accepted = false;
		try {
			accepted = mob.hurtServer(level, source, damage);
			return accepted;
		} finally {
			if (!accepted && mob.isAlive() && !mob.isRemoved() && DRY.putIfAbsent(id, dry) == null) dry.apply(rules());
		}
	}

	/**
	 * The seam that lays stacks with no drop and no payer: the ash of a dying mob uses it, and the Перекличка of 0.6.8 will.
	 * Adds up to the cap of the mob (5, a boss 3; stacks it already has above the cap stay), makes the timer 160 ticks again
	 * and puts the modifiers right. A mob already dead or on a client is left alone. Returns the stacks it carries after.
	 */
	public static int lay(Mob mob, int amount) {
		return lay(mob, amount, null);
	}

	static boolean layAtLeast(Mob mob, int minimum) {
		int before = activeStacks(mob);
		return before < minimum && lay(mob, minimum - before) > before;
	}

	private static int lay(Mob mob, int amount, @Nullable UUID owner) {
		if (amount <= 0 || !mob.isAlive() || !(mob.level() instanceof ServerLevel level)) return stacks(mob);
		DroughtRules rules = rules();
		long now = now(level.getServer());
		Dry dry = getOrRenew(mob, now);
		int cap = CanAffect.boss(mob) ? rules.bossMax() : rules.maxStacks();
		int before = dry.stacks;
		dry.stacks = Math.max(dry.stacks, Math.min(cap, dry.stacks + amount));
		if (dry.stacks > before && owner != null) dry.lastStrongOwner = owner;
		dry.expires = now + rules.stackTicks();
		dry.apply(rules);
		beginWithering(level, rules, dry, before, now, dry.lastStrongOwner);
		wheeze(level, mob, before, dry.stacks);
		return dry.stacks;
	}

	// The quiet wheeze of the card, once, when a mob goes from under the third stack to it or past it
	private static void wheeze(ServerLevel level, Mob mob, int before, int after) {
		if (before < WHEEZE_AT && after >= WHEEZE_AT) Ambience.DROUGHT_WHEEZE.playAt(level, mob.position());
	}

	// ----- A counted hit

	// Head of Player.attack: the wielder's target and how charged the swing is, read before vanilla resets the ticker
	private static void swing(ServerPlayer owner, Mob target) {
		LoadoutEntry entry = LoadoutService.sounding(owner, POWER);
		if (entry == null || entry.slot() != PowerSlot.MAINHAND) return;
		PENDING.put(owner.getUUID(), new Pending(target, owner.getAttackStrengthScale(0.5F), now(owner.level().getServer())));
	}

	private static void afterDamage(LivingEntity victim, DamageSource source, float baseDamage, float damage, boolean blocked) {
		if (PENDING.isEmpty() || !(victim instanceof Mob mob) || !(source.getDirectEntity() instanceof ServerPlayer owner)) return;
		Pending swing = PENDING.get(owner.getUUID());
		// A sweep victim is not the target: the swing waits for its own
		if (swing == null || swing.target() != mob) return;
		PENDING.remove(owner.getUUID());
		if (damage <= 0.0F || swing.tick() != now(owner.level().getServer())) return;
		count(owner, mob, swing.strength());
	}

	private static void count(ServerPlayer owner, Mob mob, float strength) {
		DroughtRules rules = rules();
		if (strength < rules.fullCharge() || !(mob.level() instanceof ServerLevel level)) return;
		long now = now(level.getServer());
		Dry dry = getOrRenew(mob, now);
		boolean fresh = !dry.paid.contains(owner.getUUID());
		boolean weak = fresh ? ManaService.drip(owner, POWER, TRIGGER) == DripService.Result.WEAK : DripService.isWeak(owner, POWER);
		if (fresh && !weak) dry.paid.add(owner.getUUID());
		int cap = CanAffect.boss(mob) ? rules.bossMax() : rules.maxStacks();
		if (weak) cap = Math.min(cap, rules.weakMax());
		int before = dry.stacks;
		if (dry.stacks < cap) dry.stacks++;
		dry.weak = weak;
		dry.expires = now + rules.stackTicks();
		dry.apply(rules);
		if (weak) {
			dry.withering = null;
		} else {
			dry.lastStrongOwner = owner.getUUID();
			beginWithering(level, rules, dry, before, now, owner.getUUID());
		}
		wheeze(level, mob, before, dry.stacks);
	}

	private static Dry getOrRenew(Mob mob, long now) {
		Dry dry = DRY.get(mob.getUUID());
		if (dry != null && dry.mob == mob && now < dry.expires) return dry;
		if (dry != null) dry.clear();
		Dry fresh = new Dry(mob);
		DRY.put(mob.getUUID(), fresh);
		return fresh;
	}

	private static void beginWithering(ServerLevel level, DroughtRules rules, Dry dry, int before, long now, @Nullable UUID owner) {
		if (before >= rules.maxStacks() || !dry.dried || dry.weak || !CanAffect.enemy(dry.mob)) return;
		dry.withering = new Withering(now + rules.witherTicks(), owner);
		witherDust(level, dry.mob, 20, 1.3F);
	}

	private static void finishWithering(MinecraftServer server, Dry dry, Withering withering) {
		dry.withering = null;
		Mob mob = dry.mob;
		if (dry.weak || !CanAffect.enemy(mob) || !(mob.level() instanceof ServerLevel level)) return;
		DroughtRules rules = rules();
		if (dry.stacks < rules.maxStacks()) return;

		ServerPlayer owner = withering.owner() == null ? null : server.getPlayerList().getPlayer(withering.owner());
		if (withering.owner() != null && (owner == null || owner.level() != level)) return;
		float maximum = mob.getMaxHealth();
		float damage = mob.getHealth() <= maximum * rules.witherThreshold()
			? mob.getHealth() + mob.getAbsorptionAmount()
			: (float) Math.min(rules.witherDamageCap(), maximum * rules.witherDamageShare());
		if (damage <= 0) return;
		DamageSource source = new DamageSource(level.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE).getOrThrow(WITHERING), null, owner);
		witherDust(level, mob, 28, 1.55F);
		mob.hurtServer(level, source, damage);
	}

	private static void witherDust(ServerLevel level, Mob mob, int count, float size) {
		double width = mob.getBbWidth() * 0.6;
		double height = mob.getBbHeight();
		level.sendParticles(new DustParticleOptions(WITHERING_ASH, size),
			mob.getX(), mob.getY() + height * 0.65, mob.getZ(), count, width, height * 0.35, width, 0.0);
	}

	private static void forgetOwner(ServerPlayer owner) {
		PENDING.remove(owner.getUUID());
		for (Dry dry : DRY.values()) dry.paid.remove(owner.getUUID());
	}

	// ----- The damage chain

	// PRE_ARMOR: what a dried mob deals is cut by 8% a stack when it is the entity behind the damage source
	private static float cut(LivingEntity victim, DamageSource source, float amount) {
		if (DRY.isEmpty() || !(source.getEntity() instanceof Mob attacker)) return amount;
		Dry dry = DRY.get(attacker.getUUID());
		if (dry == null || dry.stacks <= 0) return amount;
		return amount * rules().outgoing(dry.stacks);
	}

	// AFTER_ARMOR, the bonus place: a dried mob takes 10% more from everything, before the caps
	private static float driedTakesMore(LivingEntity victim, DamageSource source, float amount) {
		if (DRY.isEmpty() || !(victim instanceof Mob) || source.is(WITHERING) || source.is(Thirst.DAMAGE)) return amount;
		Dry dry = DRY.get(victim.getUUID());
		if (dry == null || !dry.dried) return amount;
		return amount * (float) (1.0 + rules().driedTaken());
	}

	// ----- Time, ash and death

	/** Every two ticks: a mob that is gone is forgotten, one whose time has run out loses its stacks. */
	public static void pass(MinecraftServer server) {
		pass(server, mob -> true);
	}

	/**
	 * Tests only: a pass over the given mobs alone. A test that moves a clock of its own must not run out the stacks of mobs that
	 * live on the game's clock (the scheduler's), so its passes name its own mobs.
	 */
	public static void pass(MinecraftServer server, Predicate<Mob> which) {
		long now = now(server);
		PENDING.values().removeIf(swing -> swing.tick() < now - 1);
		for (Dry dry : List.copyOf(DRY.values())) {
			if (!which.test(dry.mob) || DRY.get(dry.mob.getUUID()) != dry) continue;
			if (dry.mob.isRemoved() || !dry.mob.isAlive()) {
				DRY.remove(dry.mob.getUUID());
			} else if (now >= dry.expires) {
				DRY.remove(dry.mob.getUUID());
				dry.clear();
			} else if (dry.withering != null && now >= dry.withering.due()) {
				finishWithering(server, dry, dry.withering);
			}
		}
	}

	/** Every ten ticks: ash dust falls from each mob with stacks, thicker with each stack. */
	public static void ash(MinecraftServer server) {
		for (Dry dry : DRY.values()) {
			Mob mob = dry.mob;
			if (mob.isRemoved() || !(mob.level() instanceof ServerLevel level)) continue;
			if (dry.withering != null) witherDust(level, mob, 14, 1.3F);
			double width = mob.getBbWidth() * 0.45;
			double height = mob.getBbHeight();
			level.sendParticles(new DustParticleOptions(ASH, 0.9F), mob.getX(), mob.getY() + height * 0.85, mob.getZ(), 2 + dry.stacks * 2, width, height * 0.15, width, 0.0);
			level.sendParticles(ParticleTypes.ASH, mob.getX(), mob.getY() + height * 0.9, mob.getZ(), dry.stacks, width, height * 0.1, width, 0.0);
		}
	}

	// A mob that dies with 3 stacks or more throws ash on the enemies near it
	private static void afterDeath(LivingEntity entity, DamageSource source) {
		if (DRY.isEmpty() || !(entity instanceof Mob mob) || !(mob.level() instanceof ServerLevel level)) return;
		Dry dry = DRY.remove(mob.getUUID());
		if (dry == null) return;
		DroughtRules rules = rules();
		long now = now(level.getServer());
		boolean throwsAsh = dry.stacks >= rules.spreadMin() && !dry.weak && !CanAffect.boss(mob) && now < dry.expires;
		dry.clear();
		UUID owner = source.getEntity() instanceof ServerPlayer player ? player.getUUID() : dry.lastStrongOwner;
		if (throwsAsh) spread(level, mob, rules, now, owner);
	}

	/** Shared ash geometry. Callers supply their target and visibility rules as well as their own budget. */
	static List<Mob> ashTargets(ServerLevel level, Mob center, double radius, Predicate<Mob> eligible) {
		Vec3 at = center.position();
		List<Mob> near = level.getEntitiesOfClass(Mob.class, new AABB(at, at).inflate(radius),
			mob -> mob != center && mob.isAlive() && mob.position().distanceToSqr(at) <= radius * radius && eligible.test(mob));
		near.sort(Comparator.comparingDouble(mob -> mob.position().distanceToSqr(at)));
		return near;
	}

	/** The nearest enemies within the radius of the dying mob get stacks, as many as the tick's budget leaves. */
	private static void spread(ServerLevel level, Mob dying, DroughtRules rules, long now, @Nullable UUID owner) {
		if (spreadTick != now) {
			spreadTick = now;
			spreadUsed = 0;
		}
		int room = rules.spreadPerTick() - spreadUsed;
		Vec3 at = dying.position();
		double radius = rules.spreadRadius();
		level.sendParticles(new DustParticleOptions(ASH, 1.5F), at.x, at.y + dying.getBbHeight() * 0.5, at.z, 24, 0.4, dying.getBbHeight() * 0.3, 0.4, 0.0);
		if (room <= 0) return;
		for (Mob receiver : ashTargets(level, dying, radius, CanAffect::enemy)) {
			if (room <= 0) break;
			lay(receiver, rules.spreadStacks(), owner);
			level.sendParticles(new DustParticleOptions(ASH, 1.1F), receiver.getX(), receiver.getY() + receiver.getBbHeight() * 0.6, receiver.getZ(), 8, 0.3, 0.3, 0.3, 0.0);
			spreadUsed++;
			room--;
		}
	}
}
