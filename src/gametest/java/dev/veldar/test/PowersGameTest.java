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
import dev.veldar.fx.Mote;
import dev.veldar.fx.VeldarSound;
import dev.veldar.power.Ambience;
import dev.veldar.power.EffectResult;
import dev.veldar.power.GrantSource;
import dev.veldar.power.ManaClass;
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
import dev.veldar.text.Cues.Cue;

// The power model (§5.1): the codecs, the grants of stacks, the slot rule, the stubs, the sounds and the toggles attachment.
// The shipped table itself is pinned in PowerTableGameTest
public class PowersGameTest {

	// A master with a known id lists its row, including an older issued stack; an unknown id, a player artifact and a plain stack list nothing
	@GameTest
	public void grantsOfStacks(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			ItemStack old = TestUtil.master(helper, "great_serpent", TestUtil.player());
			ItemStack genuine = TestUtil.master(helper, "great_serpent", TestUtil.player());
			helper.assertValueEqual(Powers.grants(genuine), Powers.masterGrants(TestUtil.id("great_serpent")), Component.literal("genuine grants"));
			helper.assertValueEqual(Powers.grants(old), Powers.masterGrants(TestUtil.id("great_serpent")), Component.literal("an older stack lists its grants"));
			ItemStack unknown = genuine.copy();
			ArtifactData data = unknown.get(VeldarComponents.ARTIFACT);
			unknown.set(VeldarComponents.ARTIFACT, new ArtifactData(data.schema(), data.instance(), Optional.of(TestUtil.id("s2_test")),
				data.stage(), data.sockets(), data.owner(), data.allowed(), data.accessRevision(), data.season()));
			helper.assertValueEqual(Powers.grants(unknown), List.of(), Component.literal("unknown master id"));
			ItemStack framed = TestUtil.framed(helper, Items.NETHERITE_PICKAXE, TestUtil.player());
			helper.assertValueEqual(Powers.grants(framed), List.of(), Component.literal("player artifact: no crystals yet"));
			helper.assertValueEqual(Powers.grants(new ItemStack(TestUtil.def("great_serpent").item())), List.of(), Component.literal("blank master"));
			helper.assertValueEqual(Powers.grants(new ItemStack(Items.NETHERITE_PICKAXE)), List.of(), Component.literal("plain pickaxe"));
			helper.assertValueEqual(Powers.grant(genuine, TestUtil.id("bindweed")).map(PowerGrant::cooldownTicks), Optional.of(160),
				Component.literal("the stack's bindweed grant"));
			helper.assertValueEqual(Powers.grant(genuine, TestUtil.id("smoke")), Optional.empty(), Component.literal("no smoke on the pickaxe"));
		}, "great_serpent");
		helper.succeed();
	}

	@GameTest
	public void codecs(GameTestHelper helper) {
		for (PowerDef def : Powers.all()) {
			JsonElement json = PowerDef.CODEC.encodeStart(JsonOps.INSTANCE, def).getOrThrow();
			helper.assertValueEqual(PowerDef.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow(), def, Component.literal("def " + def.id()));
			// The body of its file, as the loader reads it: the id comes from the path
			JsonElement body = PowerDef.fileCodec(def.id()).encodeStart(JsonOps.INSTANCE, def).getOrThrow();
			helper.assertFalse(body.getAsJsonObject().has("id"), "no id in the file body of " + def.id());
			helper.assertValueEqual(PowerDef.fileCodec(def.id()).parse(JsonOps.INSTANCE, body).getOrThrow(), def, Component.literal("file of " + def.id()));
		}
		for (PowerGrant grant : Powers.all().stream().flatMap(d -> TestUtil.grantsOf(d.id()).stream()).toList()) {
			JsonElement json = PowerGrant.CODEC.encodeStart(JsonOps.INSTANCE, grant).getOrThrow();
			helper.assertValueEqual(PowerGrant.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow(), grant, Component.literal("grant " + grant.power()));
			helper.assertValueEqual(TestUtil.nbtRoundTrip(helper, PowerGrant.CODEC, grant), grant, Component.literal("grant nbt " + grant.power()));
		}
		// Every field away from its default, and the stored names of the enums
		PowerGrant full = new PowerGrant(TestUtil.id("bindweed"), GrantSource.FUSION, PowerKey.H, -5, List.of(PowerCondition.LOOKING_AT_BLOCK), 3, 4800,
			Map.of("haste", 2.5F), 7, Optional.of(ManaClass.WORK));
		JsonElement json = PowerGrant.CODEC.encodeStart(JsonOps.INSTANCE, full).getOrThrow();
		helper.assertValueEqual(json.toString(), "{\"power\":\"veldar:bindweed\",\"source\":\"fusion\",\"key\":\"h\",\"priority\":-5,"
			+ "\"conditions\":[\"looking_at_block\"],\"min_stage\":3,\"cooldown\":4800,\"params\":{\"haste\":2.5},\"mana\":7,\"mana_class\":\"work\"}",
			Component.literal("grant json"));
		helper.assertValueEqual(PowerGrant.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow(), full, Component.literal("full grant"));
		// The 0.1 shape of a grant: no price, which writes neither field
		PowerGrant free = new PowerGrant(TestUtil.id("bindweed"), GrantSource.MASTER, PowerKey.X, 10, List.of(), 2, 160, Map.of());
		helper.assertValueEqual(free.mana(), 0, Component.literal("free mana"));
		helper.assertValueEqual(free.manaClass(), Optional.empty(), Component.literal("free class"));
		JsonElement freeJson = PowerGrant.CODEC.encodeStart(JsonOps.INSTANCE, free).getOrThrow();
		helper.assertFalse(freeJson.getAsJsonObject().has("mana") || freeJson.getAsJsonObject().has("mana_class"), "no price fields: " + freeJson);
		PowerDef def = new PowerDef(TestUtil.id("bindweed"), PowerKind.TOGGLE, Map.of("radius", 5F), Optional.of(TestUtil.id("shared")), Optional.of("radius"), true);
		helper.assertValueEqual(PowerDef.CODEC.parse(JsonOps.INSTANCE, PowerDef.CODEC.encodeStart(JsonOps.INSTANCE, def).getOrThrow()).getOrThrow(), def,
			Component.literal("def with params, property, strength and silence"));
		helper.assertValueEqual(def.propertyOrId(), TestUtil.id("shared"), Component.literal("property"));
		helper.assertValueEqual(new PowerDef(TestUtil.id("bindweed"), PowerKind.TOGGLE, Map.of()).propertyOrId(), TestUtil.id("bindweed"),
			Component.literal("the power's own id by default"));
		// A negative cooldown, stage or price does not decode, nor an unknown source or class
		for (String bad : List.of("\"cooldown\":-1", "\"min_stage\":-1", "\"mana\":-1", "\"source\":\"wish\"", "\"mana_class\":\"bulk\"", "\"key\":\"q\"")) {
			String base = bad.startsWith("\"source\"") ? "{" + bad + ",\"power\":\"veldar:bindweed\"}"
				: "{\"power\":\"veldar:bindweed\",\"source\":\"master\"," + bad + "}";
			helper.assertTrue(PowerGrant.CODEC.parse(JsonOps.INSTANCE, com.google.gson.JsonParser.parseString(base)).isError(), "refused: " + bad);
		}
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

	// Every ACTIVE power of the table has the stub (or real code once a step has built the effect); nothing else has an effect
	@GameTest
	public void stubEffects(GameTestHelper helper) {
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		List<Identifier> stubs = new ArrayList<>();
		for (PowerDef def : Powers.all()) {
			if (def.kind() == PowerKind.ACTIVE) {
				// The stub, or real code once a step has built the effect (the Обход since 0.2.12): never none, never both
				helper.assertTrue(PowerEffects.isStub(def.id()) != PowerEffects.hasCodeEffect(def.id()), "stub or code effect for " + def.id());
				stubs.add(def.id());
			} else {
				helper.assertTrue(PowerEffects.get(def.id()).isEmpty(), "no effect for " + def.kind() + " " + def.id());
			}
		}
		helper.assertValueEqual(stubs.size(), 24, Component.literal("active powers"));
		helper.assertTrue(PowerEffects.hasCodeEffect(TestUtil.id("obkop")), "Обкоп has a real effect");
		helper.assertTrue(PowerEffects.hasCodeEffect(TestUtil.id("tunnel")), "Проходка has a real effect");
		TestUtil.withStub(TestUtil.id("star_road"), () -> {
			ItemStack stack = new ItemStack(TestUtil.def("starfall").item());
			PowerContext ctx = PowerContext.of(p, stack, Powers.masterGrants(TestUtil.id("starfall")).stream().filter(grant -> grant.power().equals(TestUtil.id("star_road"))).findFirst().orElseThrow());
			PowerEffect stub = PowerEffects.get(TestUtil.id("star_road")).orElseThrow();
			helper.assertValueEqual(stub.precheck(ctx), EffectResult.PROCEED, Component.literal("stub precheck"));
			EffectResult result = stub.apply(ctx);
			helper.assertValueEqual(result.status(), EffectResult.Status.SUCCESS, Component.literal("stub succeeds"));
			Notice notice = result.notice().orElseThrow();
			helper.assertValueEqual(notice.channel(), Notice.Channel.ACTION_BAR, Component.literal("stub notice channel"));
			// A sound, no line: the REFUSE cue (the stub does not work yet)
			helper.assertValueEqual(notice.cue(), Cue.REFUSE, Component.literal("stub notice"));
			helper.assertTrue(notice.text() == null, "and no text");
			helper.assertValueEqual(ctx.slot(), PowerSlot.FEET, Component.literal("context slot"));
			helper.assertValueEqual(ctx.key(), PowerKey.H, Component.literal("context key"));

			// A registered effect replaces the stub; put back in the same step
			Identifier starRoad = TestUtil.id("star_road");
			PowerEffect real = c -> EffectResult.success();
			PowerEffect previous = PowerEffects.register(starRoad, real);
			try {
				helper.assertTrue(previous == PowerEffects.STUB, "the stub was there");
				helper.assertFalse(PowerEffects.isStub(starRoad), "replaced");
				helper.assertTrue(PowerEffects.hasCodeEffect(starRoad), "a real effect is code");
				helper.assertTrue(PowerEffects.get(starRoad).orElseThrow() == real, "the new effect");
			} finally {
				PowerEffects.register(starRoad, previous);
			}
			helper.assertTrue(PowerEffects.isStub(starRoad), "stub back");
			helper.assertFalse(PowerEffects.hasCodeEffect(starRoad), "the stub is no code effect");
		});
		helper.assertTrue(PowerEffects.hasCodeEffect(TestUtil.id("star_road")), "the shipped Star Road effect is restored");
		helper.succeed();
	}

	// Every sound of the table exists in 26.3; playing to a player and at a point does not throw
	@GameTest
	public void ambienceResolves(GameTestHelper helper) {
		for (VeldarSound sound : VeldarSound.values()) {
			helper.assertTrue(Ambience.resolve(sound.id()).orElseThrow().value() == sound.event(), "registered " + sound.id());
		}
		for (Mote.Shape shape : Mote.Shape.values()) {
			var expected = shape.of(0xb983fa, .65F);
			var codec = shape.type().codec().codec();
			var json = codec.encodeStart(JsonOps.INSTANCE, expected).getOrThrow();
			helper.assertValueEqual(codec.parse(JsonOps.INSTANCE, json).getOrThrow(), expected, Component.literal("particle " + shape));
			var buf = new net.minecraft.network.RegistryFriendlyByteBuf(io.netty.buffer.Unpooled.buffer(), TestUtil.regs(helper));
			try {
				var wire = shape.type().streamCodec();
				wire.encode(buf, expected);
				helper.assertValueEqual(wire.decode(buf), expected, Component.literal("particle wire " + shape));
				helper.assertTrue(!buf.isReadable(), "complete particle payload " + shape);
			} finally {
				buf.release();
			}
		}
		for (Ambience ambience : Ambience.values()) {
			helper.assertFalse(ambience.sounds().isEmpty(), "sounds of " + ambience);
			for (Ambience.Sound sound : ambience.sounds()) {
				helper.assertTrue(BuiltInRegistries.SOUND_EVENT.containsKey(sound.id()), ambience + " " + sound.id());
				helper.assertTrue(Ambience.resolve(sound.id()).isPresent(), "resolves " + sound.id());
			}
		}
		helper.assertValueEqual(Ambience.MEMORY.sounds(), List.of(new Ambience.Sound(Identifier.fromNamespaceAndPath("veldar", "memory.rise"),
			0.8F, 0.9F)), Component.literal("memory sound"));
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		Ambience.MEMORY.play(p);
		Ambience.HEARTH_PATH.playAt(helper.getLevel(), p.position());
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
		Identifier testToggle = TestUtil.id("test_toggle");
		helper.assertTrue(VeldarAttachments.toggles(p).isOn(testToggle), "absent is on");
		PowerToggles off = PowerToggles.EMPTY.with(testToggle, false);
		helper.assertFalse(off.isOn(testToggle), "off");
		helper.assertTrue(off.isOn(TestUtil.id("atonement")), "the other one stays on");
		helper.assertValueEqual(off.with(testToggle, true), PowerToggles.EMPTY, Component.literal("on again stores nothing"));
		helper.assertValueEqual(TestUtil.nbtRoundTrip(helper, PowerToggles.CODEC, off), off, Component.literal("toggles round trip"));
		helper.succeed();
	}
}
