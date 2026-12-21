package dev.veldar.test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;

import io.netty.buffer.Unpooled;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.artifact.ArtifactMemory;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.data.PowerToggles;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.mana.ManaService;
import dev.veldar.item.VeldarComponents;
import dev.veldar.master.MasterDef;
import dev.veldar.master.MasterService;
import dev.veldar.master.Masters;
import dev.veldar.memory.MemoryCounter;
import dev.veldar.net.PowerTablePayload;
import dev.veldar.power.DispatchReport;
import dev.veldar.power.DripEntry;
import dev.veldar.power.EffectResult;
import dev.veldar.power.GrantSource;
import dev.veldar.power.KeyPressHandler;
import dev.veldar.power.Loadout;
import dev.veldar.power.LoadoutEntry;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.ManaClass;
import dev.veldar.power.PowerCondition;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerDef;
import dev.veldar.power.PowerDispatcher;
import dev.veldar.power.PowerEffect;
import dev.veldar.power.PowerEffects;
import dev.veldar.power.PowerGrant;
import dev.veldar.power.PowerKey;
import dev.veldar.power.PowerKind;
import dev.veldar.power.PowerSlot;
import dev.veldar.power.Powers;
import dev.veldar.power.Toggles;
import dev.veldar.power.table.PowerRules;
import dev.veldar.power.table.PowerTable;
import dev.veldar.power.table.PowerTableLoader;
import dev.veldar.power.table.PowerTableValidator;
import dev.veldar.power.table.PowerTables;

/**
 * The power table as data (0.2.1): the shipped files against a table typed out again here, the codecs, the loader on a
 * real resource manager with a data pack on top (a broken grant, an unknown master, a bad file), the validator, the
 * publish (loadouts rebuilt, cooldowns kept, errors told to admins), H as data only, the tier cut and the guarantee
 * that no power touches the vanilla effects of a player or a mob.
 */
public class PowerTableGameTest {
	/**
	 * The 34 power definitions, typed out on their own so a typo in a JSON
	 * file fails here: master, power, name, kind, key, stage, cooldown in ticks (seconds x 20), Ether price, cost class
	 * (null = free), conditions and the params of the definition. Priority is 10 x stage.
	 */
	private record Row(String master, String power, String name, PowerKind kind, PowerKey key, int stage, int cooldown, int mana,
			@Nullable ManaClass manaClass, List<PowerCondition> conditions, Map<String, Float> params, List<DripEntry> drip) {
		// The row with the drop prices of the class П power (0.2.2: they sit in the def's drip, not in its params)
		Row dripping(DripEntry... entries) {
			return new Row(master, power, name, kind, key, stage, cooldown, mana, manaClass, conditions, params, List.of(entries));
		}
	}

	// The whole powers the docs silence during the combat clock (MASTER_POWERS.md «PvP»); the silent parts of the stubs have no flag
	private static final Set<String> SILENT_IN_COMBAT = Set.of("leap", "hearth_path", "guide", "relay", "tocsin", "trench", "obkop", "earthworks", "radunitsa", "pitfall");

	// Defined, but granted to nobody until its skill step
	private static final Set<String> NOT_GRANTED = Set.of("wide_dig", "pitfall", "tunnel", "radunitsa_guard");
	private static final Set<String> OFF_BY_DEFAULT = Set.of();

	private static final List<Row> TABLE = List.of(
		row("iron_heart", "tocsin", "Набат", PowerKind.PASSIVE, PowerKey.NONE, 1, 24000, 0, null, List.of(),
			Map.ofEntries(Map.entry("debt_cap", 20F), Map.entry("forgive", 20F), Map.entry("edge_ticks", 800F), Map.entry("pvp_edge_ticks", 400F),
				Map.entry("rescue_health", 6F), Map.entry("pvp_rescue_health", 4F), Map.entry("rescue_radius", 3F), Map.entry("rescue_ticks", 40F),
				Map.entry("floor", 4F), Map.entry("slow", 0.3F), Map.entry("bell_ticks", 40F),
				Map.entry("lodge_ticks", 12000F), Map.entry("lodge_cut", 4F))),
		row("iron_heart", "heavy_hit", "Тяжёлый удар слабее", PowerKind.PASSIVE, PowerKey.NONE, 1, 0, 0, ManaClass.DRIP, List.of(),
			Map.of("min_damage", 3F, "cut", 0.25F, "max_cut", 3F, "lock_ticks", 30F)).dripping(per("hit_taken", 0.04)),
		row("iron_heart", "bulwark", "Заслон", PowerKind.ACTIVE, PowerKey.Z, 2, 3000, 14, ManaClass.EVENT, List.of(),
			Map.of("window_ticks", 160F, "max_allies", 4F, "radius", 8F, "break_radius", 10F,
				"raw_share", 0.5F, "self_share", 0.6F, "health_budget", 12F, "min_health", 6F)),
		row("iron_heart", "surety", "Порука", PowerKind.ACTIVE, PowerKey.H, 3, 7200, 12, ManaClass.EVENT, List.of(), Map.of()),
		row("night_hag", "patrol", "Обход", PowerKind.ACTIVE, PowerKey.X, 1, 400, 2, ManaClass.WORK, List.of(PowerCondition.EMPTY_MAIN_HAND),
			Map.of("ticks", 120F, "radius", 24F, "vertical", 12F, "max_marks", 12F, "friend_radius", 16F, "refresh_ticks", 5F, "guard_radius", 24F)),
		row("night_hag", "wicket", "Калитка", PowerKind.ACTIVE, PowerKey.Z, 2, 2400, 12, ManaClass.EVENT, List.of(),
			Map.of("kalitka.self_ticks", 160F, "otsvet.ticks", 400F, "otsvet.mult", 1.5F, "target_range", 16F,
				"lose_target_radius", 24F, "visibility_range", 2F, "particle_period", 10F)),
		row("night_hag", "candle", "Свеча", PowerKind.ACTIVE, PowerKey.H, 3, 900, 8, ManaClass.EVENT, List.of(), Map.of("per_20_blocks", 1F)),
		row("storm_petrel", "beaten_path", "Торная дорога", PowerKind.PASSIVE, PowerKey.NONE, 1, 0, 0, ManaClass.DRIP, List.of(),
			Map.of("step", 0.05F, "cap", 0.3F, "count_max", 6F, "pass_ticks", 200F, "decay_ticks", 36000F, "cells", 8000F, "ramp_ticks", 20F,
				"spark_from", 5F, "run_blocks", 1F))
			.dripping(new DripEntry.PerSecond(0.007, 0.2)),
		row("storm_petrel", "waymarks", "Вешки", PowerKind.ACTIVE, PowerKey.Z, 2, 3600, 18, ManaClass.EVENT, List.of(),
			Map.ofEntries(Map.entry("run_ticks", 100F), Map.entry("run_bonus", .40F), Map.entry("step_height", 1F),
				Map.entry("cells", 250F), Map.entry("duration_ticks", 24_000F), Map.entry("bonus", .25F), Map.entry("stack_cap", .40F),
				Map.entry("give_away_ticks", 400F), Map.entry("exit_ramp_ticks", 20F), Map.entry("marker_spacing", 5F),
				Map.entry("horn_volume", 3F), Map.entry("view_radius", 48F))),
		row("storm_petrel", "relay", "Перекладные", PowerKind.ACTIVE, PowerKey.H, 3, 2400, 17, ManaClass.EVENT, List.of(), Map.of()),
		row("starfall", "catch_fall", "Подхват", PowerKind.PASSIVE, PowerKey.NONE, 1, 0, 0, ManaClass.DRIP, List.of(),
			Map.ofEntries(Map.entry("landing_small", 5F), Map.entry("landing_big", 10F), Map.entry("ring_base", 1F), Map.entry("ring_per_block", 0.2F),
				Map.entry("ring_max", 5F), Map.entry("ring_knockback", 0.4F), Map.entry("ring_damage_over", 4F), Map.entry("ring_damage_per_block", 0.4F),
				Map.entry("ring_damage_max", 6F), Map.entry("small_ticks", 2400F), Map.entry("big_ticks", 4800F), Map.entry("max_marks", 3F),
				Map.entry("pad_radius", 1F), Map.entry("bounce_min", 3F), Map.entry("bounce_base", 0.5F), Map.entry("bounce_per_block", 0.03F),
				Map.entry("bounce_max", 1.1F), Map.entry("bounce_pause", 20F), Map.entry("toss_extra", 20F), Map.entry("toss_max", 120F)))
			.dripping(per("landing_small", 0.05), per("landing_big", 0.09)),
		row("starfall", "leap", "Скок", PowerKind.ACTIVE, PowerKey.Z, 2, 120, 6, ManaClass.WORK, List.of(), Map.of("forward_speed", 1.5F, "ground_forward_speed", 2.345F, "up_speed", 1.0F)),
		row("starfall", "star_road", "Звёздная дорога", PowerKind.ACTIVE, PowerKey.H, 3, 200, 11, ManaClass.WORK, List.of(), Map.of()),
		row("dry_wind", "drought", "Сухота", PowerKind.PASSIVE, PowerKey.NONE, 1, 0, 0, ManaClass.DRIP, List.of(),
			Map.ofEntries(Map.entry("max_stacks", 5F), Map.entry("boss_max", 3F), Map.entry("weak_max", 3F), Map.entry("stack_ticks", 160F),
				Map.entry("full_charge", 0.9F), Map.entry("cut_per_stack", 0.08F), Map.entry("slow_per_stack", 0.03F), Map.entry("dried_scale", 0.2F),
				Map.entry("dried_taken", 0.1F), Map.entry("spread_min", 3F), Map.entry("spread_radius", 4F), Map.entry("spread_stacks", 2F),
				Map.entry("spread_per_tick", 8F), Map.entry("wither_ticks", 20F), Map.entry("wither_threshold", 0.25F),
				Map.entry("wither_damage_cap", 4F), Map.entry("wither_damage_share", 0.1F)))
			.dripping(per("first_dry", 0.04)),
		row("dry_wind", "thirst", "Жажда", PowerKind.ACTIVE, PowerKey.X, 2, 200, 3, ManaClass.WORK, List.of(),
			Map.of("range", 4F, "burst_radius", 4F, "max_targets", 4F, "min_stacks", 2F, "damage_per_stack", 1.5F)),
		row("dry_wind", "census", "Перепись", PowerKind.ACTIVE, PowerKey.H, 3, 400, 20, ManaClass.WORK, List.of(), Map.of()),
		row("snake_tongue", "chase", "Гон", PowerKind.PASSIVE, PowerKey.NONE, 1, 0, 0, ManaClass.DRIP, List.of(),
			Map.of("mark_ticks", 240F, "bonus", 0.2F, "steer", 1F, "cone_degrees", 12F, "steer_range", 32F, "steer_spread", 0F,
				"min_turn_degrees", 0.05F, "max_turn_degrees", 12F, "near_miss", 1F, "trail_radius", 48F))
			.dripping(per("arrow", 0.02)),
		row("snake_tongue", "adder", "Подколодная", PowerKind.ACTIVE, PowerKey.X, 2, 200, 8, ManaClass.WORK, List.of(),
			Map.ofEntries(Map.entry("charge_ticks", 200F), Map.entry("search", 18F), Map.entry("bite", 18F),
				Map.entry("crawl_speed", 0.3F), Map.entry("crawl_ticks", 60F), Map.entry("stuck_ticks", 5F), Map.entry("hold_ticks", 60F),
				Map.entry("hold_slow", 0.5F), Map.entry("poison_damage", 1F), Map.entry("poison_period", 20F), Map.entry("poison_hits", 6F))),
		row("snake_tongue", "atonement", "Искупление", PowerKind.TOGGLE, PowerKey.H, 3, 0, 3, ManaClass.REACTION, List.of(),
			Map.of("arrow", 3F, "trident", 4F, "fireball", 8F, "self_scale", 1.5F, "pause_ticks", 10F)),
		row("great_serpent", "vein_heart", "Сердце жилы", PowerKind.PASSIVE, PowerKey.NONE, 1, 0, 0, ManaClass.DRIP, List.of(),
			Map.of("max_blocks", 8F, "weak_max_blocks", 3F, "pull_ticks", 2F, "pause_ticks", 50F, "thread_ticks", 60F)).dripping(per("vein_block", 0.025)),
		row("great_serpent", "bindweed", "Вьюн", PowerKind.ACTIVE, PowerKey.X, 2, 160, 6, ManaClass.ROAD, List.of(),
			Map.of("search_cost_low", 6F, "search_cost_mid", 8F, "search_cost_high", 12F, "drain_per_s", 0.5F,
				"max_path", 32F, "search_radius", 32F, "drain_per_s_stage_3", 0.375F, "max_path_stage_3", 48F, "search_radius_stage_3", 48F)),
		row("great_serpent", "tunnel", "Проходка", PowerKind.ACTIVE, PowerKey.X, 2, 0, 1, ManaClass.WORK,
			List.of(PowerCondition.SNEAKING), Map.of()),
		row("great_serpent", "wary", "Окно к жиле", PowerKind.ACTIVE, PowerKey.H, 3, 400, 14, ManaClass.WORK, List.of(), Map.of()),
		row("windfall", "berserk", "Берсерк", PowerKind.ACTIVE, PowerKey.X, 1, 400, 3, ManaClass.WORK, List.of(),
			Map.of("ticks", 200F, "attack_speed", 0.25F, "damage_bonus", 0.3F, "damage_taken", 0.4F)),
		row("windfall", "smoke", "Дымокур", PowerKind.ACTIVE, PowerKey.H, 2, 300, 11, ManaClass.WORK, List.of(),
			Map.of("radius", 4F, "cone_degrees", 110F, "max_targets", 3F, "interrupt_ticks", 12F, "melee_ready_ticks", 4F)),
		row("windfall", "once_human", "Был человек", PowerKind.PASSIVE, PowerKey.NONE, 3, 0, 0, null, List.of(), Map.of("mercy", 6F, "return", 8F)),
		row("earth_rumble", "obkop", "Обкоп", PowerKind.ACTIVE, PowerKey.X, 1, 1200, 8, ManaClass.EVENT, List.of(PowerCondition.SNEAKING),
			Map.of("reach", 16F, "r_min", 4F, "r_max", 12F, "dig_ticks", 60F)),
		row("earth_rumble", "trench", "Ров", PowerKind.ACTIVE, PowerKey.X, 1, 160, 3, ManaClass.WORK, List.of(),
			Map.of("range", 6F, "length", 8F, "width", 2F, "depth", 2F, "follow", 3F, "wear", 8F, "fence_reach", 24F, "people_margin", 2F)),
		row("earth_rumble", "gravedigger", "Могильщик", PowerKind.PASSIVE, PowerKey.NONE, 1, 0, 0, null, List.of(), Map.of()),
		row("earth_rumble", "wide_dig", "Широкий забой", PowerKind.PASSIVE, PowerKey.NONE, 1, 0, 0, ManaClass.DRIP, List.of(),
			Map.of("min_extra", 2F)).dripping(per("swing_3x3", 0.006)),
		row("earth_rumble", "earthworks", "Укладка грунта", PowerKind.ACTIVE, PowerKey.H, 2, 0, 1, ManaClass.WORK, List.of(), Map.of()),
		row("earth_rumble", "pitfall", "Западня", PowerKind.ACTIVE, PowerKey.H, 2, 3000, 14, ManaClass.EVENT, List.of(),
			Map.ofEntries(Map.entry("range", 24F), Map.entry("clod_speed", 1.5F), Map.entry("clod_gravity", 0.03F), Map.entry("clod_ticks", 40F),
				Map.entry("size", 5F), Map.entry("corners", 0F), Map.entry("depth", 3F), Map.entry("delay_ticks", 10F), Map.entry("hold_ticks", 240F),
				Map.entry("close_ticks", 20F), Map.entry("refund_cooldown", 200F), Map.entry("damage", 10F), Map.entry("wear", 20F),
				Map.entry("player_margin", 2F), Map.entry("npc_margin", 1F), Map.entry("player_lift_ticks", 10F), Map.entry("volume", 1.5F))),
		row("earth_rumble", "radunitsa", "Уровень участка", PowerKind.ACTIVE, PowerKey.H, 3, 100, 4, ManaClass.WORK, List.of(), Map.of()),
		row("earth_rumble", "radunitsa_guard", "Радуница с Отпором", PowerKind.PASSIVE, PowerKey.NONE, 3, 0, 4, ManaClass.REACTION, List.of(),
			Map.of("min_damage", 3F, "max_absorb", 6F, "recharge_ticks", 400F, "shooter_max", 6F, "knockback", 0.52F)),
		row("lodestar", "hearth_path", "К огню", PowerKind.ACTIVE, PowerKey.X, 1, 3600, 8, ManaClass.EVENT, List.of(),
			Map.of("duration", 50F, "column_at", 10F, "column_height", 12F)),
		row("lodestar", "guide", "Поводырь", PowerKind.PASSIVE, PowerKey.NONE, 2, 0, 2, ManaClass.EVENT, List.of(), Map.of("xp", 30F)),
		row("lodestar", "flare", "Сполох", PowerKind.ACTIVE, PowerKey.H, 3, 1200, 11, ManaClass.EVENT, List.of(), Map.of()));

	private static Row row(String master, String power, String name, PowerKind kind, PowerKey key, int stage, int cooldown, int mana,
			@Nullable ManaClass manaClass, List<PowerCondition> conditions, Map<String, Float> params) {
		return new Row(master, power, name, kind, key, stage, cooldown, mana, manaClass, conditions, params, List.of());
	}

	private static DripEntry.Triggered per(String trigger, double share) {
		return new DripEntry.Triggered(trigger, share);
	}

	private static List<Row> rowsOf(String master) {
		return TABLE.stream().filter(r -> r.master().equals(master)).toList();
	}

	/** Every master file loads with exactly the grants of the table above, every power with its kind, params and name. */
	@GameTest
	public void shippedTable(GameTestHelper helper) {
		PowerTable table = PowerTables.server();
		helper.assertValueEqual(table.defs().size(), TABLE.size(), Component.literal("defined powers"));
		helper.assertValueEqual(table.defs().keySet(), TABLE.stream().map(r -> TestUtil.id(r.power())).collect(Collectors.toSet()),
			Component.literal("power ids"));
		helper.assertValueEqual(table.masters().size(), Masters.all().size(), Component.literal("master files"));
		helper.assertValueEqual(table.allGrants().size(), TABLE.size() - NOT_GRANTED.size(), Component.literal("grants"));
		helper.assertTrue(table.revision() > 0, "published");
		helper.assertValueEqual(table.rules(), new PowerRules(2, 0.75, 0.60, 200, 0.30, 0.10, true, true, 10.0F, 64, 256, 6), Component.literal("rules"));
		helper.assertValueEqual(table.rules().marksPerPlayer(), 64, Component.literal("marks per player (docs/MASTER_POWERS.md «Следы в мире»)"));
		helper.assertValueEqual(table.rules().marksPerServer(), 256, Component.literal("marks per server"));
		helper.assertValueEqual(table.rules().marksCrowd(), 6, Component.literal("players near a mark before it thins its particles"));
		helper.assertValueEqual(table.rules().macePlayerCap(), 10.0F, Component.literal("the mace ceiling of docs/MASTER_POWERS.md «PvP»"));
		// 0.2.7: the death obelisk's drain (docs/MASTER_POWERS.md «Обелиск тянет эфир»): 6 blocks, 2%, 1%, 0.5% of the reserve a second by the power band, every 20 ticks
		helper.assertValueEqual(table.rules().obeliskDrainRadius(), 6, Component.literal("obelisk.drain_radius"));
		helper.assertValueEqual(table.rules().obeliskDrainShares(), List.of(0.02, 0.01, 0.005), Component.literal("obelisk.drain_share_by_power"));
		helper.assertValueEqual(table.rules().obeliskDrainPeriod(), 20, Component.literal("obelisk.drain_period"));
		for (MasterDef master : Masters.all()) {
			List<Row> expected = rowsOf(master.path()).stream().filter(r -> !NOT_GRANTED.contains(r.power())).toList();
			List<PowerGrant> grants = table.masterGrants(master.id());
			helper.assertValueEqual(grants.size(), expected.size(), Component.literal("grant count of " + master.path()));
			for (int i = 0; i < expected.size(); i++) {
				Row r = expected.get(i);
				PowerGrant g = grants.get(i);
				String what = master.path() + " " + r.power();
				helper.assertValueEqual(g.power(), TestUtil.id(r.power()), Component.literal("power of " + what));
				helper.assertValueEqual(g.source(), GrantSource.MASTER, Component.literal("source of " + what));
				helper.assertValueEqual(g.key(), r.key(), Component.literal("key of " + what));
				helper.assertValueEqual(g.priority(), r.power().equals("obkop") ? 5 : 10 * r.stage(), Component.literal("priority of " + what));
				helper.assertValueEqual(g.minStage(), r.stage(), Component.literal("min stage of " + what));
				helper.assertValueEqual(g.cooldownTicks(), r.cooldown(), Component.literal("cooldown of " + what));
				helper.assertValueEqual(g.mana(), r.mana(), Component.literal("mana of " + what));
				helper.assertValueEqual(g.manaClass(), Optional.ofNullable(r.manaClass()), Component.literal("mana class of " + what));
				helper.assertValueEqual(g.conditions(), r.conditions(), Component.literal("conditions of " + what));
				helper.assertValueEqual(g.params(), Map.of(), Component.literal("grant params of " + what));
				helper.assertValueEqual(g.requiresTuning(), Optional.empty(), Component.literal("no tuning requirement in the shipped table: " + what));
				PowerDef def = table.def(g.power()).orElseThrow();
				helper.assertValueEqual(def.kind(), r.kind(), Component.literal("kind of " + what));
				helper.assertValueEqual(def.params(), r.params(), Component.literal("def params of " + what));
				helper.assertValueEqual(def.drip(), r.drip(), Component.literal("drip of " + what));
				// A class П grant has drop prices, and nothing else has
				helper.assertValueEqual(!def.drip().isEmpty(), r.manaClass() == ManaClass.DRIP, Component.literal("drip only on class П: " + what));
				helper.assertValueEqual(def.property(), Optional.empty(), Component.literal("property of " + what));
				helper.assertValueEqual(def.strength(), Optional.empty(), Component.literal("strength of " + what));
				helper.assertValueEqual(def.silentInCombat(), SILENT_IN_COMBAT.contains(r.power()), Component.literal("silent in combat: " + what));
				helper.assertValueEqual(def.defaultOn(), !OFF_BY_DEFAULT.contains(r.power()), Component.literal("a toggle's default: " + what));
				helper.assertFalse(def.skill(), "no skill in the shipped table: " + what);
				helper.assertValueEqual(def.name().getString(), r.name(), Component.literal("name of " + what));
				helper.assertValueEqual(PowerDef.nameKey(g.power()), "veldar.power." + r.power(), Component.literal("name key of " + what));
				// A price without a class would be charged as nothing; a class with a price of 0 keeps its price in the params
				if (r.manaClass() == null) helper.assertValueEqual(g.mana(), 0, Component.literal("a free grant costs nothing: " + what));
			}
		}
		for (Row r : TABLE) {
			if (!NOT_GRANTED.contains(r.power())) continue;
			PowerDef def = table.def(TestUtil.id(r.power())).orElseThrow();
			helper.assertValueEqual(def.kind(), r.kind(), "kind of " + r.power());
			helper.assertValueEqual(def.params(), r.params(), "parameters of " + r.power());
			helper.assertValueEqual(def.drip(), r.drip(), "drip of " + r.power());
			helper.assertValueEqual(def.name().getString(), r.name(), "name of " + r.power());
			helper.assertValueEqual(def.silentInCombat(), SILENT_IN_COMBAT.contains(r.power()), "combat behavior of " + r.power());
		}
		helper.assertValueEqual(table.withCooldown().stream().map(Identifier::getPath).sorted().toList(),
			TABLE.stream().filter(r -> r.cooldown() > 0 && !NOT_GRANTED.contains(r.power())).map(Row::power).sorted().toList(), Component.literal("powers with a cooldown"));
		helper.succeed();
	}

	/**
	 * The files as they sit in the jar load with no error and no warning but the stubs' line, and an admin online is told
	 * nothing about such a reload (the notice is for errors only).
	 */
	@GameTest
	public void shippedFilesLoadClean(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		PowerTableLoader.Parsed files = PowerTableLoader.read(server.getResourceManager(), server.registryAccess());
		helper.assertValueEqual(files.problems(), List.of(), Component.literal("parse problems"));
		helper.assertValueEqual(files.defs().size(), TABLE.size(), Component.literal("parsed powers"));
		helper.assertValueEqual(files.masters().size(), 10, Component.literal("parsed master files"));
		helper.assertValueEqual(files.rules(), PowerRules.DEFAULT, Component.literal("rules file equals the code defaults"));
		TestUtil.Connected admin = TestUtil.connect(helper);
		PowerTable saved = PowerTables.server();
		try {
			TestUtil.op(server, admin.player().nameAndId(), LevelBasedPermissionSet.GAMEMASTER);
			admin.sent();
			PowerTableValidator.Result result = PowerTableLoader.reloadFrom(server.getResourceManager(), server.registryAccess());
			helper.assertValueEqual(result.errors(), 0, Component.literal("errors"));
			// One line for all the powers without an effect: the stubs (the Ров has its effect since 0.2.10); the Копание 3x3,
			// whose drip numbers stay in the file while no master is granted it (0.2.14; it returns in 0.3), says nothing
			helper.assertValueEqual(result.warnings(), 1, Component.literal("warnings: " + result.problems()));
			helper.assertTrue(result.problems().stream().noneMatch(p -> p.message().contains("veldar:wide_dig")),
				"the parked Копание 3x3 is silent: " + result.problems());
			// The count is the active powers of the shipped table that have no effect in code yet; each step that builds one lowers it
			long stubs = TABLE.stream().filter(r -> r.kind() == PowerKind.ACTIVE && !PowerEffects.hasCodeEffect(TestUtil.id(r.power()))).count();
			helper.assertTrue(stubs > 0, "some active powers still have only the stub");
			helper.assertTrue(result.problems().stream().anyMatch(p -> p.message().contains("(" + stubs + ")")), "the " + stubs + " active powers without an effect: " + result.problems());
			helper.assertValueEqual(result.table().defs(), saved.defs(), Component.literal("same powers"));
			helper.assertValueEqual(result.table().masters(), saved.masters(), Component.literal("same grants"));
			helper.assertValueEqual(result.table().revision(), saved.revision() + 1, Component.literal("one more revision"));
			helper.assertValueEqual(chats(admin.sent()), List.of(), Component.literal("a clean reload tells the admin nothing"));
		} finally {
			restore(saved);
			TestUtil.deop(server, admin.player().nameAndId());
			admin.leave();
		}
		helper.succeed();
	}

	// The rules file and the code defaults: each field alone, and the values that do not decode
	@GameTest
	public void rulesFile(GameTestHelper helper) {
		helper.assertValueEqual(PowerRules.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{}")).getOrThrow(), PowerRules.DEFAULT,
			Component.literal("empty file = defaults"));
		helper.assertValueEqual(PowerRules.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{\"memory_tier\":3}")).getOrThrow(),
			new PowerRules(3, 0.75, 0.60, 200), Component.literal("tier alone"));
		helper.assertValueEqual(PowerRules.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{\"combat_ticks\":100,\"memory_factor\":0.5}")).getOrThrow(),
			new PowerRules(2, 0.5, 0.60, 100), Component.literal("two fields"));
		PowerRules capped = PowerRules.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{\"mace_player_cap\":6.5}")).getOrThrow();
		helper.assertValueEqual(capped.macePlayerCap(), 6.5F, Component.literal("the mace ceiling alone"));
		helper.assertValueEqual(capped.memoryTier(), 2, Component.literal("and the rest at the defaults"));
		// 0.2.8: the limits of the short marks, each alone
		PowerRules marks = PowerRules.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{\"marks.per_player\":8,\"marks.per_server\":20,\"marks.crowd\":0}")).getOrThrow();
		helper.assertValueEqual(marks.marksPerPlayer(), 8, Component.literal("marks per player"));
		helper.assertValueEqual(marks.marksPerServer(), 20, Component.literal("marks per server"));
		helper.assertValueEqual(marks.marksCrowd(), 0, Component.literal("crowd of 0: every mark thins"));
		helper.assertValueEqual(PowerRules.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{\"marks.crowd\":3}")).getOrThrow().marksPerServer(), 256,
			Component.literal("the other limits stay at the defaults"));
		// 0.2.7: the obelisk's drain, each key alone, flat dotted keys like drip.* and marks.*
		PowerRules drain = PowerRules.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{\"obelisk.drain_radius\":3,\"obelisk.drain_share_by_power\":[0.5,0.25,0.125],\"obelisk.drain_period\":40}")).getOrThrow();
		helper.assertValueEqual(drain.obeliskDrainRadius(), 3, Component.literal("drain radius"));
		helper.assertValueEqual(drain.obeliskDrainShares(), List.of(0.5, 0.25, 0.125), Component.literal("drain shares"));
		helper.assertValueEqual(drain.obeliskDrainPeriod(), 40, Component.literal("drain period"));
		helper.assertValueEqual(drain.marksCrowd(), 6, Component.literal("the other numbers stay at the defaults"));
		helper.assertValueEqual(PowerRules.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{\"obelisk.drain_radius\":9}")).getOrThrow().obeliskDrainShares(),
			List.of(0.02, 0.01, 0.005), Component.literal("shares alone stay at the defaults"));
		for (String bad : List.of("{\"obelisk.drain_radius\":0}", "{\"obelisk.drain_period\":0}", "{\"obelisk.drain_share_by_power\":[0.02,0.01]}",
				"{\"obelisk.drain_share_by_power\":[0.02,0.01,2]}", "{\"obelisk.drain_share_by_power\":[0.02,0.01,-0.1]}", "{\"obelisk.drain_share_by_power\":0.02}")) {
			helper.assertTrue(PowerRules.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString(bad)).isError(), "refused: " + bad);
		}
		for (String bad : List.of("{\"memory_tier\":0}", "{\"memory_factor\":1.5}", "{\"cooldown_floor\":-0.1}", "{\"combat_ticks\":0}",
				"{\"mace_player_cap\":0}", "{\"mace_player_cap\":-3}", "{\"mace_player_cap\":\"ten\"}", "{\"marks.per_player\":0}",
				"{\"marks.per_server\":-5}", "{\"marks.crowd\":-1}")) {
			helper.assertTrue(PowerRules.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString(bad)).isError(), "refused: " + bad);
		}
		PowerRules secondWind = PowerRules.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString(
			"{\"second_wind.threshold\":50,\"second_wind.mult\":1.5,\"second_wind.fill_below\":0.8}")).getOrThrow();
		helper.assertValueEqual(secondWind.secondWindThreshold(), 50, Component.literal("second wind threshold"));
		helper.assertValueEqual(secondWind.secondWindMultiplier(), 1.5, Component.literal("second wind multiplier"));
		helper.assertValueEqual(secondWind.secondWindFillBelow(), 0.8, Component.literal("second wind fill"));
		helper.assertTrue(secondWind.corruptionEnabled(), "older rules with no corruption key use the shipped default");
		PowerRules corruptionOff = PowerRules.CODEC.parse(JsonOps.INSTANCE,
			JsonParser.parseString("{\"corruption.enabled\":false}")).getOrThrow();
		helper.assertFalse(corruptionOff.corruptionEnabled(), "a datapack can switch off corruption");
		helper.assertValueEqual(PowerRules.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{}")).getOrThrow(), PowerRules.DEFAULT,
			Component.literal("a 0.3.4 rules file gets the shipped second wind"));
		for (String bad : List.of("{\"second_wind.threshold\":-1}", "{\"second_wind.threshold\":121}",
				"{\"second_wind.threshold\":60.5}", "{\"second_wind.mult\":0}", "{\"second_wind.mult\":-1}",
				"{\"second_wind.mult\":\"fast\"}", "{\"second_wind.mult\":NaN}", "{\"second_wind.mult\":Infinity}",
				"{\"second_wind.fill_below\":-0.1}", "{\"second_wind.fill_below\":1.1}")) {
			helper.assertTrue(PowerRules.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString(bad)).isError(), "refused: " + bad);
		}
		JsonElement written = PowerRules.CODEC.encodeStart(JsonOps.INSTANCE, PowerRules.DEFAULT).getOrThrow();
		helper.assertValueEqual(PowerRules.CODEC.parse(JsonOps.INSTANCE, written).getOrThrow(), PowerRules.DEFAULT, Component.literal("round trip"));
		helper.succeed();
	}

	// mana and mana_class: every class, a price with no class, no price and no class, through JSON and NBT
	@GameTest
	public void manaFieldsRoundTrip(GameTestHelper helper) {
		for (ManaClass manaClass : ManaClass.values()) {
			PowerGrant grant = new PowerGrant(TestUtil.id("bulwark"), GrantSource.MASTER, PowerKey.Z, 20, List.of(), 2, 3000, Map.of(), 14,
				Optional.of(manaClass));
			JsonElement json = PowerGrant.CODEC.encodeStart(JsonOps.INSTANCE, grant).getOrThrow();
			helper.assertValueEqual(json.getAsJsonObject().get("mana_class").getAsString(), manaClass.getSerializedName(), Component.literal("name of " + manaClass));
			helper.assertValueEqual(PowerGrant.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow(), grant, Component.literal("json " + manaClass));
			helper.assertValueEqual(TestUtil.nbtRoundTrip(helper, PowerGrant.CODEC, grant), grant, Component.literal("nbt " + manaClass));
		}
		helper.assertValueEqual(List.of("event", "work", "reaction", "road", "drip"),
			Arrays.stream(ManaClass.values()).map(ManaClass::getSerializedName).toList(), Component.literal("the serialized names"));
		PowerGrant free = grantFromJson("{\"power\":\"veldar:tocsin\",\"source\":\"master\",\"key\":\"none\",\"min_stage\":1,\"cooldown\":24000}");
		helper.assertValueEqual(free.manaClass(), Optional.empty(), Component.literal("absent class stays absent"));
		helper.assertValueEqual(free.mana(), 0, Component.literal("absent price is 0"));
		helper.assertValueEqual(TestUtil.nbtRoundTrip(helper, PowerGrant.CODEC, free), free, Component.literal("free nbt"));
		PowerGrant priceOnly = grantFromJson("{\"power\":\"veldar:tocsin\",\"source\":\"master\",\"mana\":5}");
		helper.assertValueEqual(priceOnly.mana(), 5, Component.literal("a price without a class"));
		helper.assertValueEqual(priceOnly.manaClass(), Optional.empty(), Component.literal("and still no class"));
		helper.succeed();
	}

	private static PowerGrant grantFromJson(String json) {
		return PowerGrant.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString(json)).getOrThrow();
	}

	// The whole table over the wire and through NBT keeps everything, order included; the payload carries it
	@GameTest
	public void tableStreamRoundTrip(GameTestHelper helper) {
		PowerTable table = PowerTables.server();
		for (PowerTable original : List.of(table, PowerTable.EMPTY)) {
			RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), TestUtil.regs(helper));
			PowerTable.STREAM_CODEC.encode(buf, original);
			PowerTable back = PowerTable.STREAM_CODEC.decode(buf);
			helper.assertFalse(buf.isReadable(), "read whole");
			helper.assertValueEqual(back, original, Component.literal("stream round trip"));
			helper.assertValueEqual(List.copyOf(back.defs().keySet()), List.copyOf(original.defs().keySet()), Component.literal("def order"));
			helper.assertValueEqual(List.copyOf(back.masters().keySet()), List.copyOf(original.masters().keySet()), Component.literal("master order"));
		}
		helper.assertValueEqual(TestUtil.nbtRoundTrip(helper, PowerTable.CODEC, table), table, Component.literal("nbt round trip"));
		RegistryFriendlyByteBuf payload = new RegistryFriendlyByteBuf(Unpooled.buffer(), TestUtil.regs(helper));
		PowerTablePayload.STREAM_CODEC.encode(payload, new PowerTablePayload(table));
		helper.assertValueEqual(PowerTablePayload.STREAM_CODEC.decode(payload).table(), table, Component.literal("payload round trip"));
		helper.assertValueEqual(PowerTablePayload.TYPE.id(), TestUtil.id("power_table"), Component.literal("channel"));
		helper.assertTrue(payload.writerIndex() < 32 * 1024, "a few kilobytes: " + payload.writerIndex());
		helper.succeed();
	}

	@GameTest
	public void skillAndTuningCodecDefaultsAndRoundTrip(GameTestHelper helper) {
		Identifier power = TestUtil.id("atonement");
		Identifier tuning = Identifier.parse("veldar-test:alpha");
		PowerDef bare = PowerDef.fileCodec(power).parse(JsonOps.INSTANCE, JsonParser.parseString("{\"kind\":\"toggle\"}")).getOrThrow();
		helper.assertFalse(bare.skill(), "file skill defaults to false");
		PowerDef skill = PowerDef.fileCodec(power).parse(JsonOps.INSTANCE,
			JsonParser.parseString("{\"kind\":\"toggle\",\"skill\":true}")).getOrThrow();
		helper.assertTrue(skill.skill(), "explicit file skill");
		helper.assertValueEqual(PowerDef.CODEC.parse(JsonOps.INSTANCE,
			JsonParser.parseString("{\"id\":\"veldar:atonement\",\"kind\":\"toggle\",\"skill\":true}")).getOrThrow(), skill,
			Component.literal("explicit synced skill"));
		helper.assertTrue(PowerDef.fileCodec(power).parse(JsonOps.INSTANCE,
			JsonParser.parseString("{\"kind\":\"toggle\",\"skill\":\"yes\"}")).isError(), "skill rejects a string");
		helper.assertValueEqual(TestUtil.nbtRoundTrip(helper, PowerDef.CODEC, bare), bare, Component.literal("default def NBT"));
		helper.assertValueEqual(TestUtil.nbtRoundTrip(helper, PowerDef.CODEC, skill), skill, Component.literal("skill def NBT"));
		helper.assertTrue(skill.withDefaultOn(false).skill(), "copy keeps skill");

		PowerGrant ordinary = grantFromJson("{\"power\":\"veldar:atonement\",\"source\":\"master\"}");
		helper.assertValueEqual(ordinary.requiresTuning(), Optional.empty(), Component.literal("grant tuning defaults to absent"));
		PowerGrant tuned = grantFromJson("{\"power\":\"veldar:atonement\",\"source\":\"master\",\"requires_tuning\":\"veldar-test:alpha\"}");
		helper.assertValueEqual(tuned.requiresTuning(), Optional.of(tuning), Component.literal("explicit grant tuning"));
		helper.assertTrue(PowerGrant.CODEC.parse(JsonOps.INSTANCE,
			JsonParser.parseString("{\"power\":\"veldar:atonement\",\"source\":\"master\",\"requires_tuning\":false}")).isError(),
			"requires_tuning rejects a boolean");
		helper.assertValueEqual(TestUtil.nbtRoundTrip(helper, PowerGrant.CODEC, ordinary), ordinary, Component.literal("default grant NBT"));
		helper.assertValueEqual(TestUtil.nbtRoundTrip(helper, PowerGrant.CODEC, tuned), tuned, Component.literal("tuned grant NBT"));
		for (PowerTable original : List.of(new PowerTable(Map.of(power, bare), Map.of(TestUtil.id("snake_tongue"), List.of(ordinary)), PowerRules.DEFAULT, 0),
				new PowerTable(Map.of(power, skill), Map.of(TestUtil.id("snake_tongue"), List.of(tuned)), PowerRules.DEFAULT, 0))) {
			RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), TestUtil.regs(helper));
			PowerTable.STREAM_CODEC.encode(buf, original);
			helper.assertValueEqual(PowerTable.STREAM_CODEC.decode(buf), original, Component.literal("explicit and default fields over the stream"));
			helper.assertFalse(buf.isReadable(), "whole synthetic table read");
		}
		helper.succeed();
	}

	// ------------------------------------------------------------------------------------------------------------------
	// The loader on a real manager with a data pack on top
	// ------------------------------------------------------------------------------------------------------------------

	private static void restore(PowerTable saved) {
		PowerTables.restore(saved);
		PowerEffects.reconcile(saved);
		LoadoutService.invalidateAll();
	}

	/**
	 * The server's own packs with a pack of the given files (data path -> text) on top, reloaded through the loader's
	 * seam; the published table is put back by the caller. The pack lives in the run directory (build/run/gameTest) under
	 * the name of its test, so a rerun overwrites the same files and nothing piles up.
	 */
	private static PowerTableValidator.Result reloadWithPack(GameTestHelper helper, String name, Map<String, String> files) {
		MinecraftServer server = helper.getLevel().getServer();
		Path root = Path.of("veldar-test-packs", name);
		try {
			for (Map.Entry<String, String> file : files.entrySet()) {
				Path path = root.resolve("data").resolve(file.getKey());
				Files.createDirectories(path.getParent());
				Files.writeString(path, file.getValue(), StandardCharsets.UTF_8);
			}
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
		PackResources pack = new PathPackResources(new PackLocationInfo("veldar_test", Component.literal("test"), PackSource.BUILT_IN, Optional.empty()), root);
		List<PackResources> packs = new ArrayList<>(server.getResourceManager().listPacks().toList());
		packs.add(pack);
		// The manager is not closed: closing it would close the server's own packs
		MultiPackResourceManager manager = new MultiPackResourceManager(PackType.SERVER_DATA, packs);
		return PowerTableLoader.reloadFrom(manager, server.registryAccess());
	}

	private static final String BULWARK = "{\"power\":\"veldar:bulwark\",\"source\":\"master\",\"key\":\"z\",\"priority\":20,\"min_stage\":2,\"cooldown\":111,"
		+ "\"mana\":14,\"mana_class\":\"event\"}";

	/**
	 * A pack replaces iron_heart's file with one good grant and four bad ones, adds a file of a master the code does not
	 * know, a power file that is not JSON and a power of its own namespace: the good rows stand, every bad row is dropped
	 * with an error, the unknown master is kept with a warning, the rest of the table is as it was, and an admin online is
	 * told how many errors there were.
	 */
	@GameTest
	public void reloadDropsBadRowsKeepsTheRest(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.Connected admin = TestUtil.connect(helper);
		TestUtil.Connected player = TestUtil.connect(helper);
		PowerTable saved = PowerTables.server();
		try {
			TestUtil.op(server, admin.player().nameAndId(), LevelBasedPermissionSet.GAMEMASTER);
			admin.sent();
			player.sent();
			Map<String, String> files = new LinkedHashMap<>();
			files.put("veldar/veldar/master_powers/iron_heart.json", "{\"grants\":[" + BULWARK + ","
				+ "{\"power\":\"veldar:no_such_power\",\"source\":\"master\",\"key\":\"z\"},"
				+ "{\"power\":\"veldar:surety\",\"source\":\"crystal\",\"key\":\"h\"},"
				+ "{\"power\":\"veldar:tocsin\",\"source\":\"master\",\"cooldown\":-1},"
				+ "{\"power\":\"veldar:heavy_hit\",\"source\":\"master\",\"key\":\"q\"}]}");
			files.put("veldar/veldar/master_powers/ghost.json", "{\"grants\":[" + BULWARK + "]}");
			files.put("veldar/veldar/power/broken.json", "{\"kind\": ");
			files.put("test/veldar/power/extra.json", "{\"kind\":\"passive\",\"params\":{\"x\":2},\"property\":\"test:shared\",\"strength\":\"x\",\"silent_in_combat\":true}");
			PowerTableValidator.Result result = reloadWithPack(helper, "bad_rows", files);
			PowerTable table = result.table();
			String problems = result.problems().toString();
			// unknown power, crystal source, negative cooldown, unknown key, a file that is not JSON
			helper.assertValueEqual(result.errors(), 5, Component.literal("errors: " + problems));
			helper.assertTrue(result.problems().stream().anyMatch(p -> p.level() == PowerTableValidator.Level.WARN && p.message().contains("veldar:ghost")),
				"the unknown master is a warning: " + problems);
			helper.assertValueEqual(table.masterGrants(TestUtil.id("iron_heart")).stream().map(g -> g.power().getPath()).toList(), List.of("bulwark"),
				Component.literal("the good row of iron_heart: " + problems));
			helper.assertValueEqual(table.masterGrants(TestUtil.id("iron_heart")).getFirst().cooldownTicks(), 111, Component.literal("from the pack"));
			helper.assertValueEqual(table.masterGrants(TestUtil.id("ghost")).size(), 1, Component.literal("an unknown master is kept"));
			for (MasterDef master : Masters.all()) {
				if (master.path().equals("iron_heart")) continue;
				helper.assertValueEqual(table.masterGrants(master.id()), saved.masterGrants(master.id()), Component.literal("untouched " + master.path()));
			}
			helper.assertTrue(table.def(TestUtil.id("surety")).isPresent(), "the definition of a dropped grant stays");
			helper.assertTrue(table.def(TestUtil.id("broken")).isEmpty(), "the broken file defines nothing");
			PowerDef extra = table.def(Identifier.fromNamespaceAndPath("test", "extra")).orElse(null);
			helper.assertTrue(extra != null && extra.params().equals(Map.of("x", 2F)) && extra.property().equals(Optional.of(Identifier.fromNamespaceAndPath("test", "shared")))
				&& extra.strength().equals(Optional.of("x")) && extra.silentInCombat() && extra.kind() == PowerKind.PASSIVE, "a pack may add a power: " + extra);
			helper.assertValueEqual(table.revision(), saved.revision() + 1, Component.literal("revision"));
			helper.assertTrue(PowerTables.server() == table, "published");
			// The error count belongs in the audit log only.
			List<String> told = chats(admin.sent());
			helper.assertValueEqual(told, List.of(), Component.literal("no automatic admin chat"));
			helper.assertValueEqual(dev.veldar.text.AdminChannel.recent().getLast(), "Реестр сил: ошибок - 5, подробности в журнале.", Component.literal("audit"));
			helper.assertValueEqual(chats(player.sent()), List.of(), Component.literal("the player is not told"));
		} finally {
			restore(saved);
			TestUtil.deop(server, admin.player().nameAndId());
			admin.leave();
			player.leave();
		}
		helper.succeed();
	}

	private static List<String> chats(List<Object> sent) {
		return TestUtil.Connected.only(sent, ClientboundSystemChatPacket.class).stream().filter(packet -> !packet.overlay())
			.map(packet -> packet.content().getString()).toList();
	}

	// A rules file in a pack changes the numbers; a bad rules file leaves the defaults and counts as an error
	@GameTest
	public void reloadReadsTheRules(GameTestHelper helper) {
		PowerTable saved = PowerTables.server();
		FakePlayer player = ManaTestUtil.survivor(helper);
		try {
			PowerTableValidator.Result changed = reloadWithPack(helper, "rules_changed", Map.of("veldar/veldar/power_rules.json",
				"{\"memory_tier\":3,\"combat_ticks\":300,\"second_wind.threshold\":50,\"second_wind.mult\":1.5,\"second_wind.fill_below\":0.8}"));
			helper.assertValueEqual(changed.errors(), 0, Component.literal("errors: " + changed.problems()));
			helper.assertValueEqual(changed.table().rules(), new PowerRules(3, 0.75, 0.60, 300, 0.30, 0.10, true, true, 10.0F, 64, 256, 6, 6,
				PowerRules.DRAIN_SHARES, 20, 50, 1.5, 0.8), Component.literal("rules from the pack"));
			ChillTestUtil.credits(player, 50);
			dev.veldar.mana.ManaService.set(player, 1000);
			dev.veldar.mana.ManaService.pass(player);
			helper.assertValueEqual(dev.veldar.mana.ManaRules.rateTenths(player), 345, Component.literal("valid reload applies on the next pass"));
			PowerTableValidator.Result partial = reloadWithPack(helper, "rules_second_wind_partial",
				Map.of("veldar/veldar/power_rules.json", "{\"second_wind.threshold\":50}"));
			helper.assertValueEqual(partial.table().rules().secondWindThreshold(), 50, Component.literal("partial override"));
			helper.assertValueEqual(partial.table().rules().secondWindMultiplier(), 1.2, Component.literal("partial multiplier default"));
			helper.assertValueEqual(partial.table().rules().secondWindFillBelow(), 0.9, Component.literal("partial fill default"));
			PowerTableValidator.Result bad = reloadWithPack(helper, "rules_bad", Map.of("veldar/veldar/power_rules.json",
				"{\"memory_tier\":0,\"second_wind.threshold\":50,\"second_wind.mult\":0}"));
			helper.assertValueEqual(bad.errors(), 1, Component.literal("a bad rules file is one error: " + bad.problems()));
			helper.assertValueEqual(bad.table().rules(), PowerRules.DEFAULT, Component.literal("bad second-wind fields are not applied partially"));
			PowerTableValidator.Result corrected = reloadWithPack(helper, "rules_second_wind_corrected",
				Map.of("veldar/veldar/power_rules.json", "{\"second_wind.threshold\":61,\"second_wind.mult\":1.25,\"second_wind.fill_below\":0.95}"));
			helper.assertValueEqual(corrected.errors(), 0, Component.literal("corrected reload errors"));
			helper.assertValueEqual(corrected.table().rules().secondWindThreshold(), 61, Component.literal("corrected threshold"));
			helper.assertValueEqual(corrected.table().rules().secondWindMultiplier(), 1.25, Component.literal("corrected multiplier"));
			helper.assertValueEqual(corrected.table().rules().secondWindFillBelow(), 0.95, Component.literal("corrected fill"));
		} finally {
			ManaTestUtil.done(player);
			restore(saved);
		}
		helper.succeed();
	}

	// ------------------------------------------------------------------------------------------------------------------
	// The validator on its own: it returns problems and never throws
	// ------------------------------------------------------------------------------------------------------------------

	private static Set<Identifier> allMasters() {
		return Set.copyOf(Masters.all().stream().map(MasterDef::id).toList());
	}

	@GameTest
	public void validatorNeverThrows(GameTestHelper helper) {
		PowerTable shipped = PowerTables.server();
		Map<Identifier, PowerDef> defs = new LinkedHashMap<>(shipped.defs());
		Map<Identifier, List<PowerGrant>> masters = new LinkedHashMap<>(shipped.masters());
		// A grant of an unknown power and one of the wrong source: dropped with an error each, the rest kept
		PowerGrant unknown = TestUtil.grant("no_such_power", PowerKey.Z, 20, 2, 100);
		PowerGrant crystal = new PowerGrant(TestUtil.id("surety"), GrantSource.CRYSTAL, PowerKey.H, 30, List.of(), 3, 7200, Map.of());
		List<PowerGrant> grants = new ArrayList<>(shipped.masterGrants(TestUtil.id("iron_heart")));
		grants.add(unknown);
		grants.add(crystal);
		masters.put(TestUtil.id("iron_heart"), grants);
		// A master file the code does not know: kept, a warning; a known master without a file: no grants, an error
		masters.put(TestUtil.id("not_a_master"), List.of(TestUtil.grant("bulwark", PowerKey.Z, 20, 2, 100)));
		masters.remove(TestUtil.id("lodestar"));
		PowerTableValidator.Result result = PowerTableValidator.validate(defs, masters, PowerRules.DEFAULT, allMasters(), PowerEffects::hasCodeEffect);
		String problems = result.problems().toString();
		helper.assertValueEqual(result.errors(), 3, Component.literal("unknown power, crystal source, lodestar without a file: " + problems));
		helper.assertValueEqual(result.table().masterGrants(TestUtil.id("iron_heart")), shipped.masterGrants(TestUtil.id("iron_heart")),
			Component.literal("the bad rows are gone, the good ones stay"));
		helper.assertValueEqual(result.table().masterGrants(TestUtil.id("lodestar")), List.of(), Component.literal("no grants without a file"));
		helper.assertValueEqual(result.table().masterGrants(TestUtil.id("not_a_master")).size(), 1, Component.literal("the unknown master is kept"));
		helper.assertTrue(result.problems().stream().anyMatch(p -> p.level() == PowerTableValidator.Level.WARN && p.message().contains("not_a_master")),
			"and warned about: " + problems);
		helper.assertValueEqual(result.table().revision(), 0, Component.literal("the publisher numbers the table"));

		// Nothing at all, and nothing known: still a table
		PowerTableValidator.Result nothing = PowerTableValidator.validate(Map.of(), Map.of(), PowerRules.DEFAULT, Set.of(), id -> false);
		helper.assertValueEqual(nothing.problems(), List.of(), Component.literal("an empty table is no problem"));
		PowerTableValidator.Result noFiles = PowerTableValidator.validate(Map.of(), Map.of(), PowerRules.DEFAULT, allMasters(), id -> false);
		helper.assertValueEqual(noFiles.errors(), 10, Component.literal("ten masters without files"));
		helper.succeed();
	}

	// An ACTIVE power with real code is not a stub; without it, one warning names it (one line for all)
	@GameTest
	public void validatorStubWarning(GameTestHelper helper) {
		PowerTable shipped = PowerTables.server();
		PowerTableValidator.Result stubs = PowerTableValidator.validate(shipped.defs(), shipped.masters(), shipped.rules(), allMasters(), id -> false);
		helper.assertValueEqual(stubs.errors(), 0, Component.literal("no errors"));
		helper.assertValueEqual(stubs.warnings(), 1, Component.literal("the stubs line only: the parked Копание 3x3 is silent (0.2.14)"));
		String line = stubs.problems().stream().map(PowerTableValidator.Problem::message).filter(m -> m.contains("заглушк")).findFirst().orElseThrow();
		helper.assertTrue(line.contains("(24)") && line.contains("veldar:tunnel") && line.contains("veldar:earthworks") && line.contains("veldar:bulwark")
			&& line.contains("veldar:flare") && line.contains("veldar:obkop"), line);
		helper.assertFalse(line.contains("veldar:tocsin") || line.contains("veldar:atonement"), "passives and toggles need no effect: " + line);
		PowerTableValidator.Result coded = PowerTableValidator.validate(shipped.defs(), shipped.masters(), shipped.rules(), allMasters(), id -> true);
		helper.assertValueEqual(coded.problems(), List.of(), Component.literal("all coded: nothing to say"));
		helper.succeed();
	}

	// 0.2.14: drip numbers on a power no grant names are parked (no line); a grant of another class than the drop class
	// leaves them unread and keeps the warning; a grant of the drop class pays them and says nothing
	@GameTest
	public void validatorParkedDripNumbers(GameTestHelper helper) {
		PowerTable shipped = PowerTables.server();
		Identifier wideDig = TestUtil.id("wide_dig");
		helper.assertTrue(shipped.defs().get(wideDig).drip().size() > 0, "control: the shipped Копание 3x3 has drip numbers");
		helper.assertTrue(shipped.masters().values().stream().flatMap(List::stream).noneMatch(g -> g.power().equals(wideDig)), "control: no master is granted it");
		Map<Identifier, List<PowerGrant>> masters = new LinkedHashMap<>(shipped.masters());
		List<PowerGrant> grants = new ArrayList<>(shipped.masterGrants(TestUtil.id("earth_rumble")));
		grants.add(new PowerGrant(wideDig, GrantSource.MASTER, PowerKey.NONE, 0, List.of(), 1, 0, Map.of(), 0, Optional.empty()));
		masters.put(TestUtil.id("earth_rumble"), grants);
		PowerTableValidator.Result wrongClass = PowerTableValidator.validate(shipped.defs(), masters, shipped.rules(), allMasters(), id -> true);
		helper.assertValueEqual(wrongClass.errors(), 0, Component.literal("errors: " + wrongClass.problems()));
		helper.assertTrue(wrongClass.problems().stream().anyMatch(p -> p.level() == PowerTableValidator.Level.WARN
			&& p.message().contains("veldar:wide_dig") && p.message().contains("drip")), "a grant of the wrong class keeps the warning: " + wrongClass.problems());
		grants.set(grants.size() - 1, new PowerGrant(wideDig, GrantSource.MASTER, PowerKey.NONE, 0, List.of(), 1, 0, Map.of(), 0, Optional.of(ManaClass.DRIP)));
		PowerTableValidator.Result dripClass = PowerTableValidator.validate(shipped.defs(), masters, shipped.rules(), allMasters(), id -> true);
		helper.assertValueEqual(dripClass.problems(), List.of(), Component.literal("a grant of the drop class: nothing to say"));
		helper.succeed();
	}

	// ------------------------------------------------------------------------------------------------------------------
	// What a publish does
	// ------------------------------------------------------------------------------------------------------------------

	/**
	 * A cooldown is kept by power id in the server's memory, not in the table: a reload leaves its end where it was, even
	 * when the table changed its length; the cooldown of a power that is gone stays as a harmless entry; a toggle state
	 * of a removed id is ignored by the loadout.
	 */
	@GameTest
	public void reloadKeepsCooldownsAndIgnoresRemovedToggles(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		PowerTable saved = PowerTables.server();
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				ItemStack chest = TestUtil.master(helper, "iron_heart", p.nameAndId(), 2);
				p.setItemSlot(EquipmentSlot.CHEST, chest);
				Identifier bulwark = TestUtil.id("bulwark");
				CooldownService.start(PowerContext.of(p, chest, Powers.grant(chest, bulwark).orElseThrow()));
				long end = CooldownService.state(p.getUUID()).endGameTime().get(bulwark);
				int before = CooldownService.remainingTicks(p, bulwark);
				// The pack makes Заслон's cooldown 111: the running one is not touched
				PowerTableValidator.Result result = reloadWithPack(helper, "short_bulwark_cooldown", Map.of("veldar/veldar/master_powers/iron_heart.json", "{\"grants\":[" + BULWARK + "]}"));
				helper.assertValueEqual(result.errors(), 0, Component.literal("errors: " + result.problems()));
				helper.assertValueEqual(Powers.grant(chest, bulwark).orElseThrow().cooldownTicks(), 111, Component.literal("the new length is read"));
				helper.assertValueEqual(CooldownService.state(p.getUUID()).endGameTime().get(bulwark), end, Component.literal("the end is kept"));
				helper.assertValueEqual(CooldownService.remainingTicks(p, bulwark), before, Component.literal("still counting"));
				helper.assertFalse(CooldownService.ready(p, bulwark), "not ready");
				// The next start uses the new length
				CooldownService.resetAll(p);
				helper.assertValueEqual(CooldownService.start(PowerContext.of(p, chest, Powers.grant(chest, bulwark).orElseThrow())), 111, Component.literal("next start"));

				// Removed: the power is gone from the table, its cooldown entry stays until it runs out
				restore(saved);
				CooldownService.resetAll(p);
				CooldownService.start(PowerContext.of(p, chest, Powers.grant(chest, bulwark).orElseThrow()));
				Identifier atonement = TestUtil.id("atonement");
				ItemStack bow = TestUtil.master(helper, "snake_tongue", p.nameAndId(), 3);
				p.setItemSlot(EquipmentSlot.MAINHAND, bow);
				p.setAttached(VeldarAttachments.TOGGLES, PowerToggles.EMPTY.with(atonement, false));
				TestUtil.withTable(table -> {
					Map<Identifier, PowerDef> defs = new LinkedHashMap<>(table.defs());
					defs.remove(bulwark);
					defs.remove(atonement);
					Map<Identifier, List<PowerGrant>> masters = new LinkedHashMap<>();
					table.masters().forEach((master, grants) -> masters.put(master, grants.stream()
						.filter(g -> !g.power().equals(bulwark) && !g.power().equals(atonement)).toList()));
					return new PowerTable(defs, masters, table.rules(), table.revision());
				}, () -> {
					helper.assertTrue(Powers.def(bulwark).isEmpty(), "the power is gone");
					helper.assertTrue(LoadoutService.get(p).find(bulwark).isEmpty(), "no entry for a removed power");
					helper.assertTrue(LoadoutService.get(p).find(atonement).isEmpty(), "no entry for a removed toggle");
					helper.assertTrue(CooldownService.state(p.getUUID()).endGameTime().containsKey(bulwark), "its cooldown entry waits");
					helper.assertFalse(Toggles.state(p, atonement), "the stored state is untouched and read by nobody");
					DispatchReport h = KeyPressHandler.handle(p, PowerKey.H);
					helper.assertTrue(h != null && h.steps().stream().noneMatch(step -> step.power().equals(atonement)), "an H press walks no removed power: " + h);
				});
				helper.assertTrue(LoadoutService.get(p).find(bulwark).isPresent(), "back with the table");
			} finally {
				CooldownService.resetAll(p);
				restore(saved);
			}
		}, "iron_heart", "snake_tongue");
		helper.succeed();
	}

	/**
	 * The loadouts hold the old table's definitions and grants: after a publish through the loader they are stale and the
	 * next use builds from the new table (a new cooldown length, a grant that is gone).
	 */
	@GameTest
	public void loadoutsRebuildAfterPublish(GameTestHelper helper) {
		PowerTable saved = PowerTables.server();
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				p.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", p.nameAndId(), 3));
				Loadout before = LoadoutService.get(p);
				helper.assertValueEqual(before.entries().stream().map(e -> e.power().id().getPath()).toList(), List.of("bulwark", "surety", "tocsin", "heavy_hit"),
					Component.literal("the shipped loadout: key order Z, H, then none by priority"));
				helper.assertFalse(LoadoutService.isDirty(p), "fresh");
				reloadWithPack(helper, "only_bulwark", Map.of("veldar/veldar/master_powers/iron_heart.json", "{\"grants\":[" + BULWARK + "]}"));
				helper.assertTrue(LoadoutService.isDirty(p), "stale after the publish");
				Loadout after = LoadoutService.get(p);
				helper.assertTrue(after != before, "rebuilt");
				helper.assertValueEqual(after.entries().stream().map(e -> e.power().id().getPath()).toList(), List.of("bulwark"), Component.literal("the new grants"));
				LoadoutEntry bulwark = after.find(TestUtil.id("bulwark")).orElseThrow();
				helper.assertValueEqual(bulwark.grant().cooldownTicks(), 111, Component.literal("the new cooldown"));
				helper.assertTrue(bulwark.sounding(), "and it sounds at stage 3");
			} finally {
				CooldownService.resetAll(p);
				restore(saved);
			}
		}, "iron_heart");
		helper.succeed();
	}

	// The stubs follow the table: a power a pack adds as ACTIVE gets one, a power that leaves loses it
	@GameTest
	public void stubsFollowThePublish(GameTestHelper helper) {
		PowerTable saved = PowerTables.server();
		try {
			Identifier extra = Identifier.fromNamespaceAndPath("test", "extra_active");
			helper.assertTrue(PowerEffects.get(extra).isEmpty(), "unknown before");
			PowerTableValidator.Result result = reloadWithPack(helper, "extra_active", Map.of("test/veldar/power/extra_active.json", "{\"kind\":\"active\"}"));
			helper.assertValueEqual(result.errors(), 0, Component.literal("errors: " + result.problems()));
			helper.assertTrue(PowerEffects.isStub(extra), "a stub for the new ACTIVE power");
			helper.assertTrue(result.problems().stream().anyMatch(p -> p.message().contains("test:extra_active")), "named in the stub warning");
			restore(saved);
			helper.assertTrue(PowerEffects.get(extra).isEmpty(), "gone with the table");
			helper.assertTrue(PowerEffects.hasCodeEffect(TestUtil.id("bulwark")), "the real effect remains installed");
		} finally {
			restore(saved);
		}
		helper.succeed();
	}

	// ------------------------------------------------------------------------------------------------------------------
	// H, the tier cut, the vanilla effects
	// ------------------------------------------------------------------------------------------------------------------

	/**
	 * H is data and a key: the files name it and the loadout lists the grant (it sounds at stage 3). Since 0.2.4 a press of H
	 * is dispatched (KeyHGameTest has the walk) and fires the stage 3 power of the chest, while X and Z never fire an H grant
	 * and an H press never fires a grant on another key.
	 */
	@GameTest
	public void hGrantsAreOnlyPressedByH(GameTestHelper helper) {
		Identifier surety = TestUtil.id("surety");
		TestUtil.withStub(TestUtil.id("bulwark"), () -> TestUtil.withStub(surety, () -> TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				p.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", p.nameAndId(), 3));
				LoadoutEntry entry = LoadoutService.get(p).find(surety).orElseThrow();
				helper.assertValueEqual(entry.key(), PowerKey.H, Component.literal("the grant names H"));
				helper.assertTrue(entry.sounding(), "and sounds at stage 3");
				helper.assertValueEqual(LoadoutService.get(p).entries(PowerKey.H).stream().map(e -> e.power().id().getPath()).toList(), List.of("surety"),
					Component.literal("listed under H"));
				helper.assertTrue(PowerKey.H.dispatched(), "H is dispatched");
				helper.assertTrue(PowerKey.X.dispatched() && PowerKey.Z.dispatched() && !PowerKey.NONE.dispatched(), "and so are X and Z, but not NONE");
				helper.assertValueEqual(PowerKey.byName("h"), PowerKey.H, Component.literal("the name of H"));
				// X and Z press the keys they own: Заслон fires on Z, Порука never
				DispatchReport z = KeyPressHandler.handle(p, PowerKey.Z);
				helper.assertValueEqual(z.fired(), List.of(TestUtil.id("bulwark")), Component.literal("Z fires its own"));
				DispatchReport x = KeyPressHandler.handle(p, PowerKey.X);
				helper.assertValueEqual(x.steps(), List.of(), Component.literal("X has nothing on the chest"));
				helper.assertTrue(CooldownService.ready(p, surety), "Порука stays ready");
				// The isolated H effect starts the cooldown and does not dispatch any Z grants.
				ManaService.fill(p);
				DispatchReport h = KeyPressHandler.handle(p, PowerKey.H);
				helper.assertTrue(h != null && h.key() == PowerKey.H, "the handler takes H");
				helper.assertValueEqual(h.fired(), List.of(surety), Component.literal("H fires its own"));
				helper.assertFalse(CooldownService.ready(p, surety), "Порука cooling down");
				helper.assertValueEqual(VeldarAttachments.runtime(p).pressesAccepted(), 3, Component.literal("three presses counted"));
			} finally {
				CooldownService.resetAll(p);
			}
		}, "iron_heart")));
		helper.succeed();
	}

	/**
	 * Memory tier 2 cuts the cooldown of an event by a quarter and of a free power with a pause of its own (the Набат),
	 * never a work power's lock (Обход, Скок, Ров); the numbers are the table's rules, not code.
	 */
	@GameTest
	public void tierCutSkipsWorkLocks(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				ItemStack chest = TestUtil.master(helper, "iron_heart", p.nameAndId(), 3);
				ItemStack helmet = TestUtil.master(helper, "night_hag", p.nameAndId(), 3);
				ItemStack boots = TestUtil.master(helper, "starfall", p.nameAndId(), 3);
				ItemStack shovel = TestUtil.master(helper, "earth_rumble", p.nameAndId(), 3);
				int chestT2 = TestUtil.def("iron_heart").memory().t2();
				int helmetT2 = TestUtil.def("night_hag").memory().t2();
				int bootsT2 = TestUtil.def("starfall").memory().t2();
				// Below tier 2 nothing is cut
				helper.assertValueEqual(duration(p, chest, "bulwark"), 3000, Component.literal("event below tier 2"));
				helper.assertValueEqual(duration(p, helmet, "patrol"), 400, Component.literal("work below tier 2"));
				chest.set(VeldarComponents.MEMORY, ArtifactMemory.EMPTY.set(MemoryCounter.HITS_TAKEN, chestT2));
				helmet.set(VeldarComponents.MEMORY, ArtifactMemory.EMPTY.set(MemoryCounter.MINUTES_WORN, helmetT2));
				boots.set(VeldarComponents.MEMORY, ArtifactMemory.EMPTY.set(MemoryCounter.FALLS_ABSORBED, bootsT2));
				// 0.2.14: the cut is the stage 1's alone. At the stage 3 these stacks were issued at, tier 2 cuts nothing
				helper.assertValueEqual(duration(p, chest, "bulwark"), 3000, Component.literal("stage 3: no cut on an event"));
				helper.assertValueEqual(duration(p, chest, "tocsin"), 24000, Component.literal("stage 3: the Набат keeps its 20 minutes"));
				helper.assertValueEqual(duration(p, helmet, "wicket"), 2400, Component.literal("stage 3: Калитка uncut"));
				// Stage 2, set in the registry (it wins over the stack's own snapshot): still no cut
				stage(helper, 2);
				helper.assertValueEqual(duration(p, chest, "bulwark"), 3000, Component.literal("stage 2: no cut on an event"));
				helper.assertValueEqual(duration(p, chest, "tocsin"), 24000, Component.literal("stage 2: the Набат uncut"));
				helper.assertValueEqual(duration(p, helmet, "wicket"), 2400, Component.literal("stage 2: Калитка uncut"));
				// Stage 1 and the stage a master falls to (0): the cut stands
				for (int stage : new int[] {1, 0}) {
					stage(helper, stage);
					helper.assertValueEqual(duration(p, chest, "bulwark"), 2250, Component.literal("stage " + stage + ": an event is cut by a quarter"));
					helper.assertValueEqual(duration(p, chest, "tocsin"), 18000, Component.literal("stage " + stage + ": the Набат: 20 minutes, 15 at tier 2"));
					helper.assertValueEqual(duration(p, helmet, "wicket"), 1800, Component.literal("stage " + stage + ": Калитка is an event"));
					helper.assertValueEqual(duration(p, helmet, "patrol"), 400, Component.literal("a work lock is not cut"));
					helper.assertValueEqual(duration(p, boots, "leap"), 120, Component.literal("Скок is a lock"));
					helper.assertValueEqual(duration(p, boots, "star_road"), 200, Component.literal("and so is Звёздная дорога"));
					helper.assertValueEqual(duration(p, shovel, "trench"), 160, Component.literal("Ров is a lock: 8 s whatever the tier"));
				}
				stage(helper, 1);
				// The rules are the table's: a higher tier and a stronger cut and a lower floor
				TestUtil.withTable(table -> new PowerTable(table.defs(), table.masters(), new PowerRules(3, 0.5, 0.4, 200), table.revision()), () -> {
					helper.assertValueEqual(duration(p, chest, "bulwark"), 3000, Component.literal("tier 2 no longer cuts when the rule says 3"));
				});
				TestUtil.withTable(table -> new PowerTable(table.defs(), table.masters(), new PowerRules(2, 0.5, 0.4, 200), table.revision()), () -> {
					helper.assertValueEqual(duration(p, chest, "bulwark"), 1500, Component.literal("a factor of one half"));
					helper.assertValueEqual(duration(p, helmet, "patrol"), 400, Component.literal("a lock stays whatever the factor"));
					helper.assertValueEqual(duration(p, shovel, "trench"), 160, Component.literal("Ров stays too"));
				});
				TestUtil.withTable(table -> new PowerTable(table.defs(), table.masters(), new PowerRules(2, 0.5, 0.7, 200), table.revision()), () -> {
					helper.assertValueEqual(duration(p, chest, "bulwark"), 2100, Component.literal("the floor stops the cut at 70%"));
				});
			} finally {
				CooldownService.resetAll(p);
			}
		}, "iron_heart", "night_hag", "starfall", "earth_rumble");
		helper.succeed();
	}

	// The registry's stage of the four masters of tierCutSkipsWorkLocks, as an admin's /veldar stage sets it
	private static void stage(GameTestHelper helper, int stage) {
		for (String master : List.of("iron_heart", "night_hag", "starfall", "earth_rumble")) {
			MasterService.setStage(helper.getLevel().getServer(), TestUtil.id(master), stage);
		}
	}

	private static int duration(FakePlayer p, ItemStack stack, String power) {
		return CooldownService.duration(PowerContext.of(p, stack, Powers.grant(stack, TestUtil.id(power)).orElseThrow()));
	}

	// ------------------------------------------------------------------------------------------------------------------
	// «Список ванильных эффектов игрока не меняется»
	// ------------------------------------------------------------------------------------------------------------------

	// A readable list of what a living entity carries: effect, amplifier, flags (the duration is a clock, left out)
	static List<String> effects(LivingEntity entity) {
		List<String> out = new ArrayList<>();
		for (MobEffectInstance effect : entity.getActiveEffects()) {
			Holder<MobEffect> type = effect.getEffect();
			out.add(type.getRegisteredName() + " " + effect.getAmplifier() + (effect.isAmbient() ? " ambient" : "") + (effect.isVisible() ? "" : " hidden"));
		}
		return out.stream().sorted().toList();
	}

	/**
	 * The shared guard of the whole stage (docs/MASTER_POWERS.md: no power applies a vanilla effect): for each master at
	 * stage 3, worn or held, every key is pressed (X, Z, and H, which the server drops), the passives are given their
	 * ticks, and the effect lists of the player and of a mob next to him are the same as before. Returns a description of
	 * the first difference, or null. Later steps run it again after each power they add.
	 */
	static @Nullable String vanillaEffectsChanged(GameTestHelper helper) {
		for (MasterDef master : Masters.all()) {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			Zombie mob = helper.spawnWithNoFreeWill(EntityTypes.ZOMBIE, new BlockPos(3, 1, 3));
			try {
				ItemStack stack = TestUtil.master(helper, master.path(), p.nameAndId(), 3);
				PowerSlot slot = PowerSlot.of(stack);
				p.setItemSlot(slot.equipmentSlot(), stack);
				LoadoutService.markDirty(p);
				List<String> playerBefore = effects(p);
				List<String> mobBefore = effects(mob);
				for (PowerKey key : List.of(PowerKey.X, PowerKey.Z, PowerKey.H, PowerKey.X, PowerKey.Z)) {
					KeyPressHandler.handle(p, key);
					tickPassives(p);
				}
				if (!effects(p).equals(playerBefore)) return master.path() + ": player " + playerBefore + " -> " + effects(p);
				if (!effects(mob).equals(mobBefore)) return master.path() + ": mob " + mobBefore + " -> " + effects(mob);
			} finally {
				CooldownService.resetAll(p);
				mob.discard();
			}
		}
		return null;
	}

	// The passives have no tick of their own yet: a step that adds a passive pass must call it here, or this guard says
	// nothing about the passives (the key presses above only reach the active powers)
	private static void tickPassives(FakePlayer p) {
		LoadoutService.get(p);
	}

	@GameTest
	public void vanillaEffectsUnchanged(GameTestHelper helper) {
		String changed = withAllMasters(helper, () -> vanillaEffectsChanged(helper));
		helper.assertTrue(changed == null, "the vanilla effects changed: " + changed);
		helper.succeed();
	}

	/**
	 * The guard can fail, for the player and for a mob alike: with an effect that adds Speed to the wearer registered on
	 * one power, the check names the master and the player; with one that adds Slowness to the zombie next to him, the
	 * master and the mob; with the effect put back it is clean again.
	 */
	@GameTest
	public void vanillaEffectsGuardCanFail(GameTestHelper helper) {
		assertLeakFound(helper, ctx -> {
			ctx.player().addEffect(new MobEffectInstance(MobEffects.SPEED, 200));
			return EffectResult.success();
		}, "iron_heart: player []");
		assertLeakFound(helper, ctx -> {
			for (Zombie zombie : ctx.player().level().getEntitiesOfClass(Zombie.class, ctx.player().getBoundingBox().inflate(2))) {
				zombie.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, 200));
			}
			return EffectResult.success();
		}, "iron_heart: mob []");
		String clean = withAllMasters(helper, () -> vanillaEffectsChanged(helper));
		helper.assertTrue(clean == null, "clean again: " + clean);
		helper.succeed();
	}

	// Registers the leaky effect on Заслон, runs the guard and puts the stub back; the report must start with the prefix
	private static void assertLeakFound(GameTestHelper helper, PowerEffect leaky, String prefix) {
		Identifier bulwark = TestUtil.id("bulwark");
		PowerEffect previous = PowerEffects.register(bulwark, leaky);
		try {
			String changed = withAllMasters(helper, () -> vanillaEffectsChanged(helper));
			helper.assertTrue(changed != null && changed.startsWith(prefix), "the leak is found (" + prefix + "): " + changed);
		} finally {
			PowerEffects.register(bulwark, previous);
		}
	}

	private static @Nullable String withAllMasters(GameTestHelper helper, Supplier<String> body) {
		String[] result = new String[1];
		TestUtil.withMasters(helper, () -> result[0] = body.get(), Masters.all().stream().map(MasterDef::path).toArray(String[]::new));
		return result[0];
	}
}
