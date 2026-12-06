package dev.veldar.chase;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.ToLongFunction;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.projectile.arrow.ThrownTrident;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

import dev.veldar.Veldar;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Artifacts;
import dev.veldar.combat.CanAffect;
import dev.veldar.combat.DamageHooks;
import dev.veldar.power.Ambience;
import dev.veldar.power.LoadoutEntry;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerDef;
import dev.veldar.power.PowerKind;
import dev.veldar.power.PowerSlot;
import dev.veldar.power.Powers;
import dev.veldar.power.table.PowerRules;
import dev.veldar.power.table.PowerTables;
import dev.veldar.scheduler.VeldarScheduler;

/**
 * Гон, stage 1 of the Змееуст bow (docs/powers/snake_tongue.md, docs/dev/powers/snake_tongue.md), a passive of class П:
 * <ul>
 * <li><b>The След.</b> An arrow of the genuine bow, shot by its owner while the loadout carried the Гон (the bow tags the arrow
 * when it makes it, so a later swap of items changes nothing), that damages an enemy mob lays a След on it for 240 ticks (12 s).
 * Only enemies carry one (CanAffect.enemy: never a boss, a player, a villager, a pet, an animal or a golem). One След per mob: a
 * new marking hit makes the 12 s again. Marking and the bonus are free. Server memory keyed by the mob's UUID, pruned when it
 * dies, is removed or unloads, and cleared when the server stops or starts; the limits are those of the other short marks
 * (power_rules.json marks.per_player: 64 marks of one shooter, marks.per_server: 256, the oldest fades). It sits in its own
 * store, not in TrailMemory, because a След follows its mob while a Mark is a fixed point.</li>
 * <li><b>The bonus.</b> An arrow (not a trident) shot by any player at a mob with a live След deals 20% more: through the damage
 * chain after armor at ORDER_BONUS, multiplying with the extra tenth of a dried mob (Сухота) and before the caps. The hit that
 * lays the След has no bonus (the mark is laid after the damage); a skeleton's arrow, an ownerless one and a blow in melee have
 * none.</li>
 * <li><b>The steer</b> is ChaseSteer: one turn of the arrow at the shot, paid by a drop.</li>
 * <li><b>The look.</b> Every 10 ticks green dust trails behind a marked mob, sent to the players within 48 blocks (the long
 * distance flag, thinner when more than marks.crowd of them are near); a dull pop when a След is laid. No sign here: the sign and
 * the tooltip line come with 0.2.5 and 0.2.14.</li>
 * </ul>
 * The clock is the server tick counter (a seam for tests). Server thread only.
 */
public final class Chase {
	public static final Identifier POWER = Veldar.id("chase");
	public static final String TRIGGER = "arrow";
	// The dust colour of the Змееуст (docs/MASTER_POWERS.md): swamp green
	public static final int SWAMP = 0x6FA14B;
	// What the genuine bow puts on its arrow: the shooter, until the arrow is gone
	public static final AttachmentType<UUID> ARROW_OWNER = AttachmentRegistry.create(Veldar.id("chase_arrow"));

	static final int PAINT_PERIOD = 10;

	/** What a marked mob carries: the mob, who marked it last, when the След ends, where the dust last fell. */
	private static final class Trace {
		final Mob mob;
		final UUID owner;
		final long expires;
		Vec3 last;

		Trace(Mob mob, UUID owner, long expires, Vec3 last) {
			this.mob = mob;
			this.owner = owner;
			this.expires = expires;
			this.last = last;
		}
	}

	// Oldest first: a refresh puts the mark at the end, so the first is the one that ends soonest
	private static final Map<UUID, Trace> MARKS = new LinkedHashMap<>();
	private static volatile ToLongFunction<MinecraftServer> clock = MinecraftServer::getTickCount;

	private Chase() {
	}

	public static void init() {
		ServerLivingEntityEvents.AFTER_DAMAGE.register(Chase::afterDamage);
		ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> MARKS.remove(entity.getUUID()));
		ServerEntityEvents.ENTITY_UNLOAD.register((entity, level) -> MARKS.remove(entity.getUUID()));
		DamageHooks.register(DamageHooks.Stage.AFTER_ARMOR, DamageHooks.ORDER_BONUS, "chase_bonus", Chase::bonus);
		VeldarScheduler.every(PAINT_PERIOD, "chase", Chase::pass);
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> forgetAll());
		ServerLifecycleEvents.SERVER_STARTING.register(server -> forgetAll());
	}

	// Replaces the clock (the server tick counter by default), for tests; returns the one that was there
	public static ToLongFunction<MinecraftServer> setClock(@Nullable ToLongFunction<MinecraftServer> replacement) {
		ToLongFunction<MinecraftServer> before = clock;
		clock = replacement != null ? replacement : MinecraftServer::getTickCount;
		return before;
	}

	static long now(MinecraftServer server) {
		return clock.applyAsLong(server);
	}

	// The numbers of the power in the table now; the documented ones when the table has no file for it
	static ChaseRules rules() {
		return ChaseRules.of(Powers.def(POWER).orElseGet(() -> new PowerDef(POWER, PowerKind.PASSIVE, Map.of())));
	}

	// ----- The arrow

	/**
	 * The bow made a projectile: if it is an arrow of the genuine bow in the main hand of a player whose loadout sounds the Гон,
	 * it is tagged with the shooter. The bow stack is checked against the loadout's entry by instance, so an invalid master, a stranger's
	 * bow or a bow in the off hand (the loadout lists the main hand only) tags nothing.
	 */
	public static void tag(LivingEntity shooter, ItemStack weapon, Projectile projectile) {
		if (!(shooter instanceof ServerPlayer player) || !(projectile instanceof AbstractArrow arrow)) return;
		LoadoutEntry entry = LoadoutService.sounding(player, POWER);
		if (entry == null || entry.slot() != PowerSlot.MAINHAND) return;
		ArtifactData data = Artifacts.data(weapon);
		if (data == null || !data.instance().equals(entry.instance())) return;
		arrow.setAttached(ARROW_OWNER, player.getUUID());
	}

	/** The shooter an arrow of the genuine bow carries, or null for any other projectile. */
	public static @Nullable UUID shooterOf(Projectile projectile) {
		return projectile.getAttached(ARROW_OWNER);
	}

	// ----- The След

	/**
	 * Lays a След on the mob, or makes the 12 s again if it carries one. Only an enemy mob can carry one: anything else (a
	 * boss, a villager, a pet, an animal, a golem) is refused. True when the След is new. This is also the seam of the
	 * Подколодная (0.3.9: «цель получает След»).
	 */
	public static boolean lay(ServerPlayer owner, Mob mob) {
		if (!(mob.level() instanceof ServerLevel level) || !mob.isAlive() || !CanAffect.enemy(mob)) return false;
		long now = now(level.getServer());
		sweep(now);
		Trace old = MARKS.remove(mob.getUUID());
		boolean fresh = old == null;
		MARKS.put(mob.getUUID(), new Trace(mob, owner.getUUID(), now + rules().markTicks(), old != null ? old.last : mob.position()));
		trim(owner.getUUID());
		if (fresh) Ambience.CHASE_MARK.playAt(level, mob.position());
		return fresh;
	}

	// The limits: a shooter's oldest marks past marks.per_player fade, then the server's oldest past marks.per_server
	private static void trim(UUID owner) {
		PowerRules rules = PowerTables.server().rules();
		List<UUID> mine = new ArrayList<>();
		for (Map.Entry<UUID, Trace> entry : MARKS.entrySet()) {
			if (entry.getValue().owner.equals(owner)) mine.add(entry.getKey());
		}
		while (mine.size() > rules.marksPerPlayer()) MARKS.remove(mine.removeFirst());
		while (MARKS.size() > rules.marksPerServer()) MARKS.remove(MARKS.keySet().iterator().next());
	}

	// Drops every След that ran out by now
	private static void sweep(long now) {
		MARKS.values().removeIf(trace -> now >= trace.expires || trace.mob.isRemoved());
	}

	/** Whether the entity carries a live След now. */
	public static boolean marked(LivingEntity entity) {
		Trace trace = MARKS.get(entity.getUUID());
		return trace != null && live(trace, entity.level().getServer());
	}

	private static boolean live(Trace trace, @Nullable MinecraftServer server) {
		return server != null && now(server) < trace.expires && !trace.mob.isRemoved() && trace.mob.isAlive();
	}

	/** The mobs carrying a live След now, in the order they were laid (oldest first). */
	static List<Mob> carriers(MinecraftServer server) {
		List<Mob> out = new ArrayList<>();
		for (Trace trace : MARKS.values()) {
			if (live(trace, server)) out.add(trace.mob);
		}
		return out;
	}

	/** The tick the След of the mob ends; 0 when it carries none. */
	public static long expires(LivingEntity entity) {
		Trace trace = MARKS.get(entity.getUUID());
		return trace == null ? 0L : trace.expires;
	}

	/** Who laid the След last, or null. */
	public static @Nullable UUID ownerOf(LivingEntity entity) {
		Trace trace = MARKS.get(entity.getUUID());
		return trace == null ? null : trace.owner;
	}

	/** Takes the След off the mob now. */
	public static void clear(LivingEntity entity) {
		MARKS.remove(entity.getUUID());
	}

	// Tests only: how many Следы the store holds, the dead not yet swept included
	public static int size() {
		return MARKS.size();
	}

	// Tests only: how many of them one shooter laid
	public static int sizeOf(UUID owner) {
		int n = 0;
		for (Trace trace : MARKS.values()) {
			if (trace.owner.equals(owner)) n++;
		}
		return n;
	}

	// Tests only: every След forgotten
	public static void forgetAll() {
		MARKS.clear();
	}

	// ----- Laying: the arrow struck

	// AFTER_DAMAGE comes after the damage chain, so the arrow that lays a След is never raised by it (the mark must exist first)
	private static void afterDamage(LivingEntity victim, DamageSource source, float baseDamage, float damage, boolean blocked) {
		if (damage <= 0.0F || !(victim instanceof Mob mob) || !(source.getDirectEntity() instanceof AbstractArrow arrow)) return;
		UUID shooter = shooterOf(arrow);
		// The shooter named on the arrow must still be the arrow's owner (a deflected arrow changes hands)
		if (shooter == null || !(source.getEntity() instanceof ServerPlayer owner) || !owner.getUUID().equals(shooter)) return;
		lay(owner, mob);
	}

	// ----- The damage chain

	// AFTER_ARMOR, the bonus place: the arrow of any player deals 20% more to a mob with a live След
	private static float bonus(LivingEntity victim, DamageSource source, float amount) {
		if (MARKS.isEmpty() || !(victim instanceof Mob)) return amount;
		Trace trace = MARKS.get(victim.getUUID());
		if (trace == null || !live(trace, victim.level().getServer())) return amount;
		if (!(source.getDirectEntity() instanceof AbstractArrow arrow) || arrow instanceof ThrownTrident || !(source.getEntity() instanceof Player)) return amount;
		return amount * (float) (1.0 + rules().bonus());
	}

	// ----- Looking

	/** Every ten ticks: a След that ended or whose mob is gone is forgotten, the living ones leave their dust. */
	public static void pass(MinecraftServer server) {
		if (MARKS.isEmpty()) return;
		long now = now(server);
		ChaseRules rules = rules();
		int crowd = PowerTables.server().rules().marksCrowd();
		for (Trace trace : List.copyOf(MARKS.values())) {
			Mob mob = trace.mob;
			if (now >= trace.expires || mob.isRemoved() || !mob.isAlive()) {
				MARKS.remove(mob.getUUID(), trace);
				continue;
			}
			if (mob.level() instanceof ServerLevel level) paint(level, trace, rules, crowd);
		}
	}

	// The dust behind a marked mob: along the way it went since the last pass, or a small puff at a mob that stands still
	private static void paint(ServerLevel level, Trace trace, ChaseRules rules, int crowd) {
		Mob mob = trace.mob;
		double reach = rules.trailRadius() * rules.trailRadius();
		List<ServerPlayer> viewers = level.players().stream().filter(player -> player.distanceToSqr(mob) <= reach).toList();
		Vec3 from = trace.last;
		Vec3 to = mob.position();
		trace.last = to;
		if (viewers.isEmpty()) return;
		// More than marks.crowd viewers: half the dust
		int each = viewers.size() > crowd ? 2 : 4;
		double height = mob.getBbHeight();
		int points = from.distanceToSqr(to) > 0.04 ? 4 : 1;
		DustParticleOptions dust = new DustParticleOptions(SWAMP, 1.1F);
		for (int i = 0; i < points; i++) {
			Vec3 at = points == 1 ? to : from.lerp(to, i / (points - 1.0));
			for (ServerPlayer viewer : viewers) {
				level.sendParticles(viewer, dust, true, false, at.x, at.y + height * 0.55, at.z, each, 0.2, height * 0.2, 0.2, 0.0);
			}
		}
	}
}
