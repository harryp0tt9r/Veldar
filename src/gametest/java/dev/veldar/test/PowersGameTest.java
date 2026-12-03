package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.google.gson.JsonElement;
import com.mojang.serialization.JsonOps;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.artifact.ArtifactData;
import dev.veldar.data.PowerToggles;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.item.VeldarComponents;
import dev.veldar.master.MasterDef;
import dev.veldar.master.Masters;
import dev.veldar.power.Ambience;
import dev.veldar.power.EffectResult;
import dev.veldar.power.GrantSource;
import dev.veldar.power.MasterPowers;
import dev.veldar.power.Notice;
import dev.veldar.power.PowerCondition;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerDef;
import dev.veldar.power.PowerEffect;
import dev.veldar.power.PowerEffects;
import dev.veldar.power.PowerGrant;
import dev.veldar.power.PowerKey;
import dev.veldar.power.PowerKind;
import dev.veldar.power.PowerSlot;
import dev.veldar.power.Powers;

// The power model (§5.1): the grant table of the 10 masters, the codecs, the slot rule, the 0.1 stubs, the sounds and the
// toggles attachment
public class PowersGameTest {
	/**
	 * Design §5.1, typed out again on its own so a change of the table fails here: master, power, name, kind, key,
	 * cooldown, priority, min stage, conditions.
	 */
	private record Row(String master, String power, String name, PowerKind kind, PowerKey key, int cooldown, int priority, int minStage,
			List<PowerCondition> conditions) {
	}

	private static final List<Row> TABLE = List.of(
		row("iron_heart", "stone_skin", "Каменная кожа", PowerKind.ACTIVE, PowerKey.Z, 1800, 10, 2),
		row("iron_heart", "last_stand", "Стойкость", PowerKind.PASSIVE, PowerKey.NONE, 0, 0, 1),
		row("night_hag", "gaze", "Взор", PowerKind.ACTIVE, PowerKey.Z, 1200, 20, 2),
		row("night_hag", "night_sight", "Ночное зрение", PowerKind.TOGGLE, PowerKey.X, 0, 20, 1, PowerCondition.EMPTY_MAIN_HAND),
		row("night_hag", "unseen", "Незримость", PowerKind.PASSIVE, PowerKey.NONE, 0, 0, 1),
		row("storm_petrel", "dash", "Рывок", PowerKind.ACTIVE, PowerKey.Z, 400, 30, 2),
		row("storm_petrel", "storm_stride", "Поступь бури", PowerKind.TOGGLE, PowerKey.X, 0, 30, 1),
		row("starfall", "swift_step", "Прыть", PowerKind.ACTIVE, PowerKey.X, 800, 10, 2, PowerCondition.EMPTY_MAIN_HAND,
			PowerCondition.LOOKING_AT_BLOCK),
		row("starfall", "soft_landing", "Мягкое падение", PowerKind.PASSIVE, PowerKey.NONE, 0, 0, 1),
		row("dry_wind", "withering", "Иссушение", PowerKind.PASSIVE, PowerKey.NONE, 0, 0, 1),
		row("dry_wind", "third_strike", "Третий удар", PowerKind.PASSIVE, PowerKey.NONE, 0, 0, 2),
		row("snake_tongue", "mark", "Метка", PowerKind.PASSIVE, PowerKey.NONE, 0, 0, 1),
		row("snake_tongue", "volley", "Залп", PowerKind.ACTIVE, PowerKey.X, 600, 10, 2),
		row("great_serpent", "second_ore", "Вторая руда", PowerKind.PASSIVE, PowerKey.NONE, 0, 0, 1),
		row("great_serpent", "frenzy", "Раж", PowerKind.ACTIVE, PowerKey.X, 2400, 10, 2),
		row("windfall", "trophy", "Трофей", PowerKind.PASSIVE, PowerKey.NONE, 0, 0, 1),
		row("windfall", "fell", "Повал", PowerKind.ACTIVE, PowerKey.X, 200, 10, 2),
		row("earth_rumble", "wide_dig", "Широкий копок", PowerKind.PASSIVE, PowerKey.NONE, 0, 0, 1),
		row("earth_rumble", "knack", "Сноровка", PowerKind.PASSIVE, PowerKey.NONE, 0, 0, 1),
		row("earth_rumble", "rumble", "Гул", PowerKind.ACTIVE, PowerKey.X, 100, 10, 2),
		row("lodestar", "hearth_path", "Путь к Очагу", PowerKind.ACTIVE, PowerKey.X, 3600, 10, 1),
		row("lodestar", "listen", "Прислушаться", PowerKind.ACTIVE, PowerKey.NONE, 0, 20, 2));

	private static Row row(String master, String power, String name, PowerKind kind, PowerKey key, int cooldown, int priority, int minStage,
			PowerCondition... conditions) {
		return new Row(master, power, name, kind, key, cooldown, priority, minStage, List.of(conditions));
	}

	@GameTest
	public void table(GameTestHelper helper) {
		helper.assertValueEqual(Powers.all().size(), TABLE.size(), Component.literal("defined powers"));
		helper.assertValueEqual(MasterPowers.grants().size(), TABLE.size(), Component.literal("grants of the table"));
		for (MasterDef master : Masters.all()) {
			List<Row> expected = TABLE.stream().filter(r -> r.master().equals(master.path())).toList();
			List<PowerGrant> grants = MasterPowers.of(master.id());
			helper.assertValueEqual(grants.size(), expected.size(), Component.literal("grant count of " + master.path()));
			for (int i = 0; i < expected.size(); i++) {
				Row r = expected.get(i);
				PowerGrant g = grants.get(i);
				String what = master.path() + " " + r.power();
				helper.assertValueEqual(g.power(), TestUtil.id(r.power()), Component.literal("power of " + what));
				helper.assertValueEqual(g.source(), GrantSource.MASTER, Component.literal("source of " + what));
				helper.assertValueEqual(g.key(), r.key(), Component.literal("key of " + what));
				helper.assertValueEqual(g.cooldownTicks(), r.cooldown(), Component.literal("cooldown of " + what));
				helper.assertValueEqual(g.priority(), r.priority(), Component.literal("priority of " + what));
				helper.assertValueEqual(g.minStage(), r.minStage(), Component.literal("min stage of " + what));
				helper.assertValueEqual(g.conditions(), r.conditions(), Component.literal("conditions of " + what));
				helper.assertValueEqual(g.params(), Map.of(), Component.literal("params of " + what));
				PowerDef def = Powers.def(g.power()).orElseThrow();
				helper.assertValueEqual(def.kind(), r.kind(), Component.literal("kind of " + what));
				helper.assertValueEqual(def.name().getString(), r.name(), Component.literal("name of " + what));
				helper.assertValueEqual(PowerDef.nameKey(g.power()), "veldar.power." + r.power(), Component.literal("name key of " + what));
			}
		}
		helper.assertValueEqual(Powers.withCooldown(), List.of(TestUtil.id("stone_skin"), TestUtil.id("gaze"), TestUtil.id("dash"),
			TestUtil.id("swift_step"), TestUtil.id("volley"), TestUtil.id("frenzy"), TestUtil.id("fell"), TestUtil.id("rumble"),
			TestUtil.id("hearth_path")), Component.literal("powers with a cooldown"));
		helper.succeed();
	}

	// A master with a known id lists its row, a twin too; an unknown id, a player artifact and a plain stack list nothing
	@GameTest
	public void grantsOfStacks(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			ItemStack old = TestUtil.master(helper, "great_serpent", TestUtil.player());
			ItemStack genuine = TestUtil.master(helper, "great_serpent", TestUtil.player());
			helper.assertValueEqual(Powers.grants(genuine), MasterPowers.of(TestUtil.id("great_serpent")), Component.literal("genuine grants"));
			helper.assertValueEqual(Powers.grants(old), MasterPowers.of(TestUtil.id("great_serpent")), Component.literal("a twin lists its grants"));
			ItemStack unknown = genuine.copy();
			ArtifactData data = unknown.get(VeldarComponents.ARTIFACT);
			unknown.set(VeldarComponents.ARTIFACT, new ArtifactData(data.schema(), data.instance(), Optional.of(TestUtil.id("s2_test")),
				data.stage(), data.sockets(), data.owner(), data.allowed(), data.accessRevision(), data.season()));
			helper.assertValueEqual(Powers.grants(unknown), List.of(), Component.literal("unknown master id"));
			ItemStack framed = TestUtil.framed(helper, Items.NETHERITE_PICKAXE, TestUtil.player());
			helper.assertValueEqual(Powers.grants(framed), List.of(), Component.literal("player artifact in 0.1"));
			helper.assertValueEqual(Powers.grants(new ItemStack(TestUtil.def("great_serpent").item())), List.of(), Component.literal("blank master"));
			helper.assertValueEqual(Powers.grants(new ItemStack(Items.NETHERITE_PICKAXE)), List.of(), Component.literal("plain pickaxe"));
			helper.assertValueEqual(Powers.grant(genuine, TestUtil.id("frenzy")).map(PowerGrant::cooldownTicks), Optional.of(2400),
				Component.literal("the stack's frenzy grant"));
			helper.assertValueEqual(Powers.grant(genuine, TestUtil.id("volley")), Optional.empty(), Component.literal("no volley on the pickaxe"));
		}, "great_serpent");
		helper.succeed();
	}

	@GameTest
	public void codecs(GameTestHelper helper) {
		for (PowerDef def : Powers.all()) {
			JsonElement json = PowerDef.CODEC.encodeStart(JsonOps.INSTANCE, def).getOrThrow();
			helper.assertValueEqual(PowerDef.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow(), def, Component.literal("def " + def.id()));
		}
		for (PowerGrant grant : MasterPowers.grants()) {
			JsonElement json = PowerGrant.CODEC.encodeStart(JsonOps.INSTANCE, grant).getOrThrow();
			helper.assertValueEqual(PowerGrant.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow(), grant, Component.literal("grant " + grant.power()));
			helper.assertValueEqual(TestUtil.nbtRoundTrip(helper, PowerGrant.CODEC, grant), grant, Component.literal("grant nbt " + grant.power()));
		}
		// Every field away from its default, and the stored names of the enums
		PowerGrant full = new PowerGrant(TestUtil.id("frenzy"), GrantSource.FUSION, PowerKey.Z, -5, List.of(PowerCondition.LOOKING_AT_BLOCK), 3, 4800,
			Map.of("haste", 2.5F));
		JsonElement json = PowerGrant.CODEC.encodeStart(JsonOps.INSTANCE, full).getOrThrow();
		helper.assertValueEqual(json.toString(), "{\"power\":\"veldar:frenzy\",\"source\":\"fusion\",\"key\":\"z\",\"priority\":-5,"
			+ "\"conditions\":[\"looking_at_block\"],\"min_stage\":3,\"cooldown\":4800,\"params\":{\"haste\":2.5}}", Component.literal("grant json"));
		helper.assertValueEqual(PowerGrant.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow(), full, Component.literal("full grant"));
		PowerDef def = new PowerDef(TestUtil.id("frenzy"), PowerKind.TOGGLE, Map.of("radius", 5F));
		helper.assertValueEqual(PowerDef.CODEC.parse(JsonOps.INSTANCE, PowerDef.CODEC.encodeStart(JsonOps.INSTANCE, def).getOrThrow()).getOrThrow(), def,
			Component.literal("def with params"));
		// A negative cooldown or stage does not decode
		helper.assertTrue(PowerGrant.CODEC.parse(JsonOps.INSTANCE, com.google.gson.JsonParser.parseString(
			"{\"power\":\"veldar:frenzy\",\"source\":\"master\",\"cooldown\":-1}")).isError(), "negative cooldown refused");
		helper.assertTrue(PowerGrant.CODEC.parse(JsonOps.INSTANCE, com.google.gson.JsonParser.parseString(
			"{\"power\":\"veldar:frenzy\",\"source\":\"wish\"}")).isError(), "unknown source refused");
		helper.succeed();
	}

	@GameTest
	public void slotOf(GameTestHelper helper) {
		helper.assertValueEqual(PowerSlot.of(new ItemStack(Items.NETHERITE_CHESTPLATE)), PowerSlot.CHEST, Component.literal("chestplate"));
		helper.assertValueEqual(PowerSlot.of(new ItemStack(Items.NETHERITE_BOOTS)), PowerSlot.FEET, Component.literal("boots"));
		helper.assertValueEqual(PowerSlot.of(new ItemStack(Items.DIAMOND_HELMET)), PowerSlot.HEAD, Component.literal("helmet"));
		helper.assertValueEqual(PowerSlot.of(new ItemStack(Items.IRON_LEGGINGS)), PowerSlot.LEGS, Component.literal("leggings"));
		helper.assertValueEqual(PowerSlot.of(new ItemStack(Items.NETHERITE_SWORD)), PowerSlot.MAINHAND, Component.literal("sword"));
		helper.assertValueEqual(PowerSlot.of(new ItemStack(Items.BOW)), PowerSlot.MAINHAND, Component.literal("bow"));
		helper.assertValueEqual(PowerSlot.of(new ItemStack(Items.SPYGLASS)), PowerSlot.MAINHAND, Component.literal("spyglass"));
		helper.assertValueEqual(PowerSlot.of(ItemStack.EMPTY), PowerSlot.MAINHAND, Component.literal("empty"));
		// The masters: the four armor pieces by their own item, the rest in the main hand
		Map<String, PowerSlot> masters = Map.of("iron_heart", PowerSlot.CHEST, "night_hag", PowerSlot.HEAD, "storm_petrel", PowerSlot.LEGS,
			"starfall", PowerSlot.FEET, "dry_wind", PowerSlot.MAINHAND, "snake_tongue", PowerSlot.MAINHAND, "great_serpent", PowerSlot.MAINHAND,
			"windfall", PowerSlot.MAINHAND, "earth_rumble", PowerSlot.MAINHAND, "lodestar", PowerSlot.MAINHAND);
		masters.forEach((path, slot) -> helper.assertValueEqual(PowerSlot.of(new ItemStack(TestUtil.def(path).item())), slot,
			Component.literal("slot of " + path)));
		helper.succeed();
	}

	// 0.1: every ACTIVE power has the stub, which succeeds with the «next version» notice; nothing else has an effect
	@GameTest
	public void stubEffects(GameTestHelper helper) {
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		List<Identifier> stubs = new ArrayList<>();
		for (PowerDef def : Powers.all()) {
			if (def.kind() == PowerKind.ACTIVE) {
				helper.assertTrue(PowerEffects.isStub(def.id()), "stub for " + def.id());
				stubs.add(def.id());
			} else {
				helper.assertTrue(PowerEffects.get(def.id()).isEmpty(), "no effect for " + def.kind() + " " + def.id());
			}
		}
		helper.assertValueEqual(stubs.size(), 10, Component.literal("active powers"));
		ItemStack stack = new ItemStack(TestUtil.def("great_serpent").item());
		PowerContext ctx = PowerContext.of(p, stack, MasterPowers.of(TestUtil.id("great_serpent")).get(1));
		PowerEffect stub = PowerEffects.get(TestUtil.id("frenzy")).orElseThrow();
		helper.assertValueEqual(stub.precheck(ctx), EffectResult.PROCEED, Component.literal("stub precheck"));
		EffectResult result = stub.apply(ctx);
		helper.assertValueEqual(result.status(), EffectResult.Status.SUCCESS, Component.literal("stub succeeds"));
		Notice notice = result.notice().orElseThrow();
		helper.assertValueEqual(notice.channel(), Notice.Channel.ACTION_BAR, Component.literal("stub notice channel"));
		// The text without the prefix: whoever sends it adds the prefix once (the dispatcher merges Z notices)
		helper.assertValueEqual(notice.text().getString(), "Раж: пока не действует.", Component.literal("stub notice"));
		helper.assertValueEqual(ctx.slot(), PowerSlot.MAINHAND, Component.literal("context slot"));
		helper.assertValueEqual(ctx.key(), PowerKey.X, Component.literal("context key"));

		// A registered effect replaces the stub; put back in the same step
		Identifier frenzy = TestUtil.id("frenzy");
		PowerEffect real = c -> EffectResult.success();
		PowerEffect previous = PowerEffects.register(frenzy, real);
		try {
			helper.assertTrue(previous == PowerEffects.STUB, "the stub was there");
			helper.assertFalse(PowerEffects.isStub(frenzy), "replaced");
			helper.assertTrue(PowerEffects.get(frenzy).orElseThrow() == real, "the new effect");
		} finally {
			PowerEffects.register(frenzy, previous);
		}
		helper.assertTrue(PowerEffects.isStub(frenzy), "stub back");
		helper.succeed();
	}

	// Every sound of the table exists in 26.3; playing to a player and at a point does not throw
	@GameTest
	public void ambienceResolves(GameTestHelper helper) {
		for (Ambience ambience : Ambience.values()) {
			helper.assertFalse(ambience.sounds().isEmpty(), "sounds of " + ambience);
			for (Ambience.Sound sound : ambience.sounds()) {
				helper.assertTrue(BuiltInRegistries.SOUND_EVENT.containsKey(sound.id()), ambience + " " + sound.id());
				helper.assertTrue(Ambience.resolve(sound.id()).isPresent(), "resolves " + sound.id());
			}
		}
		helper.assertValueEqual(Ambience.MEMORY.sounds(), List.of(new Ambience.Sound(Identifier.withDefaultNamespace("block.amethyst_block.resonate"),
			0.8F, 0.9F)), Component.literal("memory sound"));
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		Ambience.MEMORY.play(p);
		Ambience.RUMBLE_IMPACT.playAt(helper.getLevel(), p.position());
		helper.succeed();
	}

	// veldar:toggles is saved and copied on death, absent means on; veldar:runtime is copied on death and never saved
	@GameTest
	public void attachments(GameTestHelper helper) {
		helper.assertTrue(VeldarAttachments.TOGGLES.isPersistent(), "toggles saved");
		helper.assertTrue(VeldarAttachments.TOGGLES.copyOnDeath(), "toggles copied on death");
		helper.assertFalse(VeldarAttachments.RUNTIME.isPersistent(), "runtime not saved");
		helper.assertTrue(VeldarAttachments.RUNTIME.copyOnDeath(), "runtime copied on death");
		helper.assertTrue(VeldarAttachments.RUNTIME.initializer() != null, "runtime has an initializer");
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		Identifier stride = TestUtil.id("storm_stride");
		helper.assertTrue(VeldarAttachments.toggles(p).isOn(stride), "absent is on");
		PowerToggles off = PowerToggles.EMPTY.with(stride, false);
		helper.assertFalse(off.isOn(stride), "off");
		helper.assertTrue(off.isOn(TestUtil.id("night_sight")), "the other one stays on");
		helper.assertValueEqual(off.with(stride, true), PowerToggles.EMPTY, Component.literal("on again stores nothing"));
		helper.assertValueEqual(TestUtil.nbtRoundTrip(helper, PowerToggles.CODEC, off), off, Component.literal("toggles round trip"));
		helper.succeed();
	}
}
