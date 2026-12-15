package dev.veldar.test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;

import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.Veldar;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.ArtifactMemory;
import dev.veldar.artifact.ArtifactSchema;
import dev.veldar.artifact.Artifacts;
import dev.veldar.artifact.Grant;
import dev.veldar.artifact.Notch;
import dev.veldar.artifact.Notches;
import dev.veldar.artifact.Socket;
import dev.veldar.artifact.SocketState;
import dev.veldar.item.VeldarComponents;
import dev.veldar.item.VeldarItems;

// veldar:artifact, veldar:memory and veldar:notches: registration, codecs, limits, defaults, notch rules
public class ComponentsGameTest {
	private static final List<DataComponentType<?>> TYPES = List.of(VeldarComponents.ARTIFACT, VeldarComponents.MEMORY, VeldarComponents.NOTCHES);

	@GameTest
	public void registered(GameTestHelper helper) {
		List<String> names = List.of("artifact", "memory", "notches");
		for (int i = 0; i < TYPES.size(); i++) {
			DataComponentType<?> type = TYPES.get(i);
			helper.assertValueEqual(Veldar.id(names.get(i)), BuiltInRegistries.DATA_COMPONENT_TYPE.getKey(type), Component.literal("registry id"));
			helper.assertFalse(type.isTransient(), names.get(i) + " must be persistent");
			helper.assertTrue(type.ignoreSwapAnimation(), names.get(i) + " must ignore the swap animation");
		}
		helper.succeed();
	}

	@GameTest
	public void artifactCodecRoundTrip(GameTestHelper helper) {
		ArtifactData empty = new ArtifactData(1, UUID.randomUUID(), Optional.empty(), 0, List.of(), Optional.empty(), List.of(), 0, 1);
		ArtifactData full = fullData();
		helper.assertValueEqual(full.upgrades(), List.of(Veldar.id("upgrade_a"), Veldar.id("upgrade_z")),
			Component.literal("upgrade IDs are sorted and unique"));
		helper.assertTrue(full.withSchema(1).upgrades().isEmpty(), "schema 1 has no installed upgrades");
		for (ArtifactData d : List.of(empty, full)) {
			helper.assertValueEqual(d, TestUtil.nbtRoundTrip(helper, ArtifactData.CODEC, d), Component.literal("nbt"));
			helper.assertValueEqual(d, TestUtil.streamRoundTrip(ArtifactData.STREAM_CODEC, d), Component.literal("stream"));
		}

		JsonObject json = ArtifactData.CODEC.encodeStart(JsonOps.INSTANCE, full).getOrThrow().getAsJsonObject();
		helper.assertValueEqual("veldar:iron_heart", json.get("master").getAsString(), Component.literal("stored master id"));
		ItemStack stack = new ItemStack(VeldarItems.IRON_HEART);
		stack.set(VeldarComponents.ARTIFACT, full);
		ItemStack back = TestUtil.roundTripNbt(helper, stack);
		helper.assertValueEqual(full, back.get(VeldarComponents.ARTIFACT), Component.literal("on a stack"));
		helper.succeed();
	}

	@GameTest
	public void limitsReject(GameTestHelper helper) {
		// Codec (NBT and JSON alike): every limit fails the decode
		JsonObject fiveSockets = minimalJson();
		fiveSockets.add("sockets", repeat(5, () -> object("state", "empty")));
		assertDecodeFails(helper, ArtifactData.CODEC, fiveSockets, "5 sockets");

		JsonObject manyAllowed = minimalJson();
		manyAllowed.add("allowed", repeat(17, () -> {
			JsonObject g = object("name", "vt");
			g.add("id", uuidJson(UUID.randomUUID()));
			return g;
		}));
		assertDecodeFails(helper, ArtifactData.CODEC, manyAllowed, "17 allowed");

		assertDecodeFails(helper, Notches.CODEC, repeat(17, () -> object("kind", "framed")), "17 notches");

		JsonObject manyCounters = new JsonObject();
		for (int i = 0; i < 17; i++) manyCounters.addProperty("c" + i, 1);
		assertDecodeFails(helper, ArtifactMemory.CODEC, manyCounters, "17 counters");
		assertDecodeFails(helper, ArtifactMemory.CODEC, counter("a".repeat(33)), "33-char key");
		assertDecodeFails(helper, ArtifactMemory.CODEC, counter("two words"), "key with a space");
		assertDecodeFails(helper, ArtifactMemory.CODEC, counter("память"), "Cyrillic key");
		assertDecodeFails(helper, Notches.CODEC, JsonParser.parseString("[{\"kind\":\"Big Kind\"}]"), "bad notch kind");
		JsonObject longName = minimalJson();
		JsonObject owner = object("name", "x".repeat(17));
		owner.add("id", uuidJson(UUID.randomUUID()));
		longName.add("owner", owner);
		assertDecodeFails(helper, ArtifactData.CODEC, longName, "17-char name");
		JsonObject badCrystal = minimalJson();
		JsonArray sockets = new JsonArray();
		sockets.add(object("state", "crystal"));
		badCrystal.add("sockets", sockets);
		assertDecodeFails(helper, ArtifactData.CODEC, badCrystal, "crystal socket without a crystal");

		// Stream: encoding over a limit throws, and so does decoding a count over it
		ArtifactData five = new ArtifactData(1, UUID.randomUUID(), Optional.empty(), 0, List.of(Socket.EMPTY, Socket.EMPTY, Socket.EMPTY, Socket.EMPTY, Socket.EMPTY),
			Optional.empty(), List.of(), 0, 1);
		assertEncodeFails(helper, ArtifactData.STREAM_CODEC, five, "stream 5 sockets");
		List<Grant> seventeen = new ArrayList<>();
		for (int i = 0; i < 17; i++) seventeen.add(new Grant(UUID.randomUUID(), "vt" + i));
		assertEncodeFails(helper, ArtifactData.STREAM_CODEC, new ArtifactData(1, UUID.randomUUID(), Optional.empty(), 0, List.of(),
			Optional.empty(), seventeen, 0, 1), "stream 17 allowed");
		List<Notch> notches = new ArrayList<>();
		for (int i = 0; i < 17; i++) notches.add(new Notch("n" + i, List.of(), i, Optional.empty(), false));
		assertEncodeFails(helper, Notches.STREAM_CODEC, new Notches(notches), "stream 17 notches");
		Map<String, Integer> counters = new HashMap<>();
		for (int i = 0; i < 17; i++) counters.put("c" + i, i);
		assertEncodeFails(helper, ArtifactMemory.STREAM_CODEC, new ArtifactMemory(counters), "stream 17 counters");

		// Complete records: the controls one under the limit decode and use up the buffer, so only the limit can fail
		helper.assertValueEqual(ArtifactData.MAX_SOCKETS, decodeWhole(rawArtifact(ArtifactData.MAX_SOCKETS, 0)).sockets().size(),
			Component.literal("control: 4 sockets decode"));
		helper.assertValueEqual(ArtifactData.MAX_ALLOWED, decodeWhole(rawArtifact(0, ArtifactData.MAX_ALLOWED)).allowed().size(),
			Component.literal("control: 16 allowed decode"));
		assertDecodeFails(helper, ArtifactData.STREAM_CODEC, rawArtifact(ArtifactData.MAX_SOCKETS + 1, 0), "stream decode 5 sockets");
		assertDecodeFails(helper, ArtifactData.STREAM_CODEC, rawArtifact(0, ArtifactData.MAX_ALLOWED + 1), "stream decode 17 allowed");
		assertDecodeFails(helper, Notches.STREAM_CODEC, buf -> {
			ByteBufCodecs.VAR_INT.encode(buf, 17);
			for (Notch n : notches) Notch.STREAM_CODEC.encode(buf, n);
		}, "stream decode 17 notches");
		assertDecodeFails(helper, ArtifactMemory.STREAM_CODEC, buf -> {
			ByteBufCodecs.VAR_INT.encode(buf, 17);
			for (int i = 0; i < 17; i++) {
				ByteBufCodecs.stringUtf8(32).encode(buf, "c" + i);
				ByteBufCodecs.VAR_INT.encode(buf, i);
			}
		}, "stream decode 17 counters");
		assertDecodeFails(helper, ArtifactMemory.STREAM_CODEC, buf -> {
			ByteBufCodecs.VAR_INT.encode(buf, 1);
			ByteBufCodecs.stringUtf8(64).encode(buf, "a".repeat(33));
			ByteBufCodecs.VAR_INT.encode(buf, 1);
		}, "stream decode 33-char key");

		// Stream input that is in range but invalid is repaired, never kept: it must always encode back to NBT
		ByteBuf rawMemory = Unpooled.buffer();
		ByteBufCodecs.VAR_INT.encode(rawMemory, 3);
		for (String key : List.of("kills", "two words", "память")) {
			ByteBufCodecs.stringUtf8(32).encode(rawMemory, key);
			ByteBufCodecs.VAR_INT.encode(rawMemory, 3);
		}
		helper.assertValueEqual(Map.of("kills", 3), ArtifactMemory.STREAM_CODEC.decode(rawMemory).counters(), Component.literal("bad keys dropped"));
		ByteBuf rawNotch = Unpooled.buffer();
		ByteBufCodecs.stringUtf8(32).encode(rawNotch, "Big Kind");
		ByteBufCodecs.VAR_INT.encode(rawNotch, 0);
		ByteBufCodecs.VAR_INT.encode(rawNotch, -4);
		ByteBufCodecs.BOOL.encode(rawNotch, false);
		ByteBufCodecs.BOOL.encode(rawNotch, false);
		Notch badKind = Notch.STREAM_CODEC.decode(rawNotch);
		helper.assertValueEqual(Notch.UNKNOWN, badKind.kind(), Component.literal("bad kind"));
		helper.assertValueEqual(0, badKind.day(), Component.literal("negative day"));
		ByteBuf crystal = Unpooled.buffer();
		SocketState.STREAM_CODEC.encode(crystal, SocketState.CRYSTAL);
		ByteBufCodecs.BOOL.encode(crystal, false);
		helper.assertValueEqual(Socket.EMPTY, Socket.STREAM_CODEC.decode(crystal), Component.literal("crystal socket without a crystal"));
		ByteBuf badState = Unpooled.buffer();
		ByteBufCodecs.VAR_INT.encode(badState, 99);
		ByteBufCodecs.BOOL.encode(badState, false);
		helper.assertValueEqual(Socket.EMPTY, Socket.STREAM_CODEC.decode(badState), Component.literal("unknown socket state id"));
		helper.succeed();
	}

	@GameTest
	public void defaults(GameTestHelper helper) {
		UUID id = UUID.randomUUID();
		JsonObject json = new JsonObject();
		json.addProperty("v", 1);
		json.add("id", uuidJson(id));
		ArtifactData d = ArtifactData.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
		helper.assertValueEqual(new ArtifactData(1, id, Optional.empty(), 0, List.of(), Optional.empty(), List.of(), 0, 1), d, Component.literal("defaults"));
		helper.assertValueEqual(1, d.season(), Component.literal("season"));
		helper.assertTrue(ArtifactMemory.CODEC.parse(JsonOps.INSTANCE, new JsonObject()).getOrThrow().counters().isEmpty(), "empty memory");

		ArtifactData clamped = new ArtifactData(0, id, Optional.empty(), 99, List.of(), Optional.empty(), List.of(), -5, 999);
		helper.assertValueEqual(1, clamped.schema(), Component.literal("schema clamp"));
		helper.assertValueEqual(ArtifactData.MAX_STAGE, clamped.stage(), Component.literal("stage clamp"));
		helper.assertValueEqual(0, clamped.accessRevision(), Component.literal("rev clamp"));
		helper.assertValueEqual(ArtifactData.MAX_SEASON, clamped.season(), Component.literal("season clamp"));
		helper.assertValueEqual(1, new ArtifactData(1, id, Optional.empty(), -3, List.of(), Optional.empty(), List.of(), 0, 0).season(), Component.literal("season floor"));
		// Out-of-range values from the stream are clamped, so the decoded value always encodes to NBT
		ByteBuf buf = Unpooled.buffer();
		ByteBufCodecs.VAR_INT.encode(buf, 7000);
		UUIDUtil.STREAM_CODEC.encode(buf, id);
		ByteBufCodecs.BOOL.encode(buf, false);
		ByteBufCodecs.VAR_INT.encode(buf, 40);
		ByteBufCodecs.VAR_INT.encode(buf, 0);
		ByteBufCodecs.BOOL.encode(buf, false);
		ByteBufCodecs.VAR_INT.encode(buf, 0);
		ByteBufCodecs.VAR_INT.encode(buf, -1);
		ByteBufCodecs.VAR_INT.encode(buf, 0);
		ByteBufCodecs.VAR_INT.encode(buf, 0);
		ArtifactData fromStream = ArtifactData.STREAM_CODEC.decode(buf);
		helper.assertTrue(ArtifactData.CODEC.encodeStart(JsonOps.INSTANCE, fromStream).isSuccess(), "clamped stream data encodes");

		helper.assertValueEqual(Integer.MAX_VALUE, new ArtifactMemory(Map.of("kills", Integer.MAX_VALUE - 1)).bump("kills", 5).get("kills"), Component.literal("bump saturates"));
		helper.assertValueEqual(0, ArtifactMemory.EMPTY.get("kills"), Component.literal("absent counter"));
		helper.assertValueEqual("x".repeat(16), new Grant(id, "x".repeat(20)).name(), Component.literal("name truncated"));
		helper.succeed();
	}

	@GameTest
	public void unknownStringsSurvive(GameTestHelper helper) {
		ArtifactMemory memory = new ArtifactMemory(Map.of("s2_counter", 5, "kills", 2));
		helper.assertValueEqual(memory, TestUtil.nbtRoundTrip(helper, ArtifactMemory.CODEC, memory), Component.literal("memory nbt"));
		helper.assertValueEqual(memory, TestUtil.streamRoundTrip(ArtifactMemory.STREAM_CODEC, memory), Component.literal("memory stream"));

		Notches notches = Notches.EMPTY.add(new Notch("s2_kind", List.of("один", "два"), 4, Optional.empty(), false));
		helper.assertValueEqual(notches, TestUtil.nbtRoundTrip(helper, Notches.CODEC, notches), Component.literal("notch nbt"));
		helper.assertValueEqual(notches, TestUtil.streamRoundTrip(Notches.STREAM_CODEC, notches), Component.literal("notch stream"));
		helper.assertValueEqual("s2_kind", notches.entries().getFirst().text().getString(), Component.literal("unknown kind renders via the fallback"));
		NameAndId who = TestUtil.player();
		helper.assertValueEqual("Оправлена для " + who.name(), Notch.framed(who, 0).text().getString(), Component.literal("known kind renders the lang text"));

		ArtifactData data = new ArtifactData(1, UUID.randomUUID(), Optional.of(Veldar.id("s2_test")), 1, List.of(), Optional.empty(), List.of(), 3, 1);
		helper.assertValueEqual(data, TestUtil.nbtRoundTrip(helper, ArtifactData.CODEC, data), Component.literal("master nbt"));
		helper.assertValueEqual(data, TestUtil.streamRoundTrip(ArtifactData.STREAM_CODEC, data), Component.literal("master stream"));

		ItemStack stack = new ItemStack(Items.NETHERITE_SWORD);
		stack.set(VeldarComponents.ARTIFACT, data);
		stack.set(VeldarComponents.MEMORY, memory);
		stack.set(VeldarComponents.NOTCHES, notches);
		TestUtil.assertSame(helper, stack, TestUtil.roundTripNbt(helper, stack), "stack nbt");
		TestUtil.assertSame(helper, stack, TestUtil.roundTripNet(helper, stack), "stack net");
		helper.succeed();
	}

	@GameTest
	public void notchEviction(GameTestHelper helper) {
		Notches notches = Notches.EMPTY;
		for (int i = 0; i < Notches.MAX_ENTRIES; i++) {
			notches = notches.add(new Notch("n" + i, List.of(), i, Optional.empty(), i == 0 || i == 5));
		}
		helper.assertValueEqual(16, notches.size(), Component.literal("filled"));
		Notches next = notches.add(new Notch("n16", List.of(), 16, Optional.empty(), false));
		List<String> kinds = next.entries().stream().map(Notch::kind).toList();
		helper.assertValueEqual(16, kinds.size(), Component.literal("still 16"));
		helper.assertValueEqual(List.of("n0", "n2", "n3"), kinds.subList(0, 3), Component.literal("oldest unpinned (n1) dropped, pinned n0 kept"));
		helper.assertTrue(kinds.contains("n5"), "pinned n5 kept");
		helper.assertValueEqual("n16", kinds.getLast(), Component.literal("new notch appended"));

		Notches pinned = Notches.EMPTY;
		for (int i = 0; i < Notches.MAX_ENTRIES; i++) pinned = pinned.add(new Notch("p" + i, List.of(), i, Optional.empty(), true));
		Notches refused = pinned.add(new Notch("extra", List.of(), 99, Optional.empty(), false));
		helper.assertTrue(refused == pinned, "all pinned: add refused");

		ItemStack stack = new ItemStack(Items.IRON_SWORD);
		stack.set(VeldarComponents.NOTCHES, pinned);
		helper.assertFalse(Artifacts.addNotch(stack, new Notch("extra", List.of(), 1, Optional.empty(), false)), "addNotch reports the refusal");
		helper.succeed();
	}

	@GameTest
	public void notchWho(GameTestHelper helper) {
		NameAndId who = TestUtil.player();
		Notches notches = Notches.EMPTY.add(Notch.framed(who, 12)).add(new Notch("s2_kind", List.of(), 3, Optional.empty(), false));
		Notches nbt = TestUtil.nbtRoundTrip(helper, Notches.CODEC, notches);
		Notches net = TestUtil.streamRoundTrip(Notches.STREAM_CODEC, notches);
		for (Notches n : List.of(nbt, net)) {
			helper.assertValueEqual(Optional.of(who.id()), n.entries().get(0).who(), Component.literal("who kept"));
			helper.assertTrue(n.entries().get(0).pinned(), "pinned kept");
			helper.assertValueEqual(Optional.<UUID>empty(), n.entries().get(1).who(), Component.literal("no who stays empty"));
		}
		helper.succeed();
	}

	@GameTest
	public void swapAnimationIgnored(GameTestHelper helper) {
		// Only value changes are ignored: matchesIgnoringComponents compares the component count first,
		// so the first write of a component that was absent still animates
		ItemStack plain = new ItemStack(Items.DIAMOND_SWORD);
		ItemStack plainMemory = plain.copy();
		plainMemory.set(VeldarComponents.MEMORY, ArtifactMemory.EMPTY.bump("kills", 1));
		helper.assertFalse(ItemStack.matchesIgnoringComponents(plain, plainMemory, DataComponentType::ignoreSwapAnimation), "adding a component counts");
		// That is why framing seeds an empty memory: the first kill is a value change, not an added component
		ItemStack fresh = TestUtil.framed(helper, Items.DIAMOND_SWORD, TestUtil.player());
		helper.assertValueEqual(ArtifactMemory.EMPTY, fresh.get(VeldarComponents.MEMORY), Component.literal("framing seeds an empty memory"));
		ItemStack firstKill = fresh.copy();
		firstKill.set(VeldarComponents.MEMORY, ArtifactMemory.EMPTY.bump("kills", 1));
		helper.assertTrue(ItemStack.matchesIgnoringComponents(fresh, firstKill, DataComponentType::ignoreSwapAnimation), "first memory write on a framed stack");
		ItemStack base = TestUtil.framed(helper, Items.DIAMOND_SWORD, TestUtil.player());
		base.set(VeldarComponents.MEMORY, ArtifactMemory.EMPTY.bump("kills", 1));
		List<Consumer<ItemStack>> edits = List.of(
			s -> s.set(VeldarComponents.ARTIFACT, s.get(VeldarComponents.ARTIFACT).withStage(1)),
			s -> s.set(VeldarComponents.MEMORY, s.getOrDefault(VeldarComponents.MEMORY, ArtifactMemory.EMPTY).bump("kills", 1)),
			s -> s.set(VeldarComponents.NOTCHES, s.get(VeldarComponents.NOTCHES).add(new Notch("s2_kind", List.of(), 1, Optional.empty(), false))));
		for (Consumer<ItemStack> edit : edits) {
			ItemStack changed = base.copy();
			edit.accept(changed);
			helper.assertFalse(ItemStack.matches(base, changed), "the edit changes the stack");
			helper.assertTrue(ItemStack.matchesIgnoringComponents(base, changed, DataComponentType::ignoreSwapAnimation), "no swap animation");
		}
		ItemStack renamed = base.copy();
		renamed.set(DataComponents.CUSTOM_NAME, Component.literal("x"));
		helper.assertFalse(ItemStack.matchesIgnoringComponents(base, renamed, DataComponentType::ignoreSwapAnimation), "control: a name change animates");
		helper.succeed();
	}

	static ArtifactData fullData() {
		UUID owner = UUID.randomUUID();
		List<Grant> allowed = new ArrayList<>();
		for (int i = 0; i < ArtifactData.MAX_ALLOWED; i++) allowed.add(new Grant(UUID.randomUUID(), "vt" + i));
		return new ArtifactData(ArtifactSchema.CURRENT, UUID.randomUUID(), Optional.of(Veldar.id("iron_heart")), 3,
			List.of(Socket.EMPTY, Socket.DORMANT, Socket.crystal(Veldar.id("amber")), Socket.EMPTY),
			Optional.of(new Grant(owner, "Хозяин")), allowed, 7, 2, List.of(Veldar.id("upgrade_z"), Veldar.id("upgrade_a"), Veldar.id("upgrade_z")));
	}

	// A whole veldar:artifact record on the wire, field by field, with the given socket and allowed counts
	private static Consumer<ByteBuf> rawArtifact(int sockets, int allowed) {
		return buf -> {
			ByteBufCodecs.VAR_INT.encode(buf, 1);
			UUIDUtil.STREAM_CODEC.encode(buf, UUID.randomUUID());
			ByteBufCodecs.BOOL.encode(buf, false);
			ByteBufCodecs.VAR_INT.encode(buf, 0);
			ByteBufCodecs.VAR_INT.encode(buf, sockets);
			for (int i = 0; i < sockets; i++) Socket.STREAM_CODEC.encode(buf, Socket.EMPTY);
			ByteBufCodecs.BOOL.encode(buf, false);
			ByteBufCodecs.VAR_INT.encode(buf, allowed);
			for (int i = 0; i < allowed; i++) Grant.STREAM_CODEC.encode(buf, new Grant(UUID.randomUUID(), "vt" + i));
			ByteBufCodecs.VAR_INT.encode(buf, 1);
			ByteBufCodecs.VAR_INT.encode(buf, 1);
			ByteBufCodecs.VAR_INT.encode(buf, 0);
		};
	}

	private static ArtifactData decodeWhole(Consumer<ByteBuf> writer) {
		ByteBuf buf = Unpooled.buffer();
		writer.accept(buf);
		ArtifactData data = ArtifactData.STREAM_CODEC.decode(buf);
		if (buf.isReadable()) throw new AssertionError(buf.readableBytes() + " bytes left after decode");
		return data;
	}

	private static JsonObject minimalJson() {
		JsonObject json = new JsonObject();
		json.addProperty("v", 1);
		json.add("id", uuidJson(UUID.randomUUID()));
		return json;
	}

	private static JsonElement uuidJson(UUID id) {
		return UUIDUtil.CODEC.encodeStart(JsonOps.INSTANCE, id).getOrThrow();
	}

	private static JsonObject object(String key, String value) {
		JsonObject o = new JsonObject();
		o.addProperty(key, value);
		return o;
	}

	private static JsonObject counter(String key) {
		JsonObject o = new JsonObject();
		o.addProperty(key, 1);
		return o;
	}

	private static JsonArray repeat(int n, java.util.function.Supplier<JsonElement> element) {
		JsonArray array = new JsonArray();
		for (int i = 0; i < n; i++) array.add(element.get());
		return array;
	}

	private static <T> void assertDecodeFails(GameTestHelper helper, Codec<T> codec, JsonElement json, String what) {
		helper.assertTrue(codec.parse(JsonOps.INSTANCE, json).isError(), what + " must fail to decode: " + json);
	}

	private static <T> void assertEncodeFails(GameTestHelper helper, StreamCodec<ByteBuf, T> codec, T value, String what) {
		try {
			codec.encode(Unpooled.buffer(), value);
		} catch (RuntimeException expected) {
			return;
		}
		helper.fail(what + " must fail to encode");
	}

	private static <T> void assertDecodeFails(GameTestHelper helper, StreamCodec<ByteBuf, T> codec, Consumer<ByteBuf> writer, String what) {
		ByteBuf buf = Unpooled.buffer();
		writer.accept(buf);
		try {
			codec.decode(buf);
		} catch (RuntimeException expected) {
			return;
		}
		helper.fail(what + " must fail to decode");
	}
}
