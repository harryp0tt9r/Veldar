package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.cooldown.CooldownService;
import dev.veldar.data.PowerToggles;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.ManaStats;
import dev.veldar.master.MasterService;
import dev.veldar.master.Masters;
import dev.veldar.net.KeyPressPayload;
import dev.veldar.power.DispatchReport;
import dev.veldar.power.EffectResult;
import dev.veldar.power.KeyPressHandler;
import dev.veldar.power.ManaClass;
import dev.veldar.power.Notice;
import dev.veldar.power.PowerDef;
import dev.veldar.power.PowerEffect;
import dev.veldar.power.PowerEffects;
import dev.veldar.power.PowerGrant;
import dev.veldar.power.PowerKey;
import dev.veldar.power.PowerKind;
import dev.veldar.power.Powers;
import dev.veldar.power.Toggles;
import dev.veldar.power.table.PowerRules;
import dev.veldar.power.table.PowerTableValidator;
import dev.veldar.text.Cues.Cue;
import dev.veldar.upgrade.UpgradeTable;

/**
 * The key H (0.2.4): the walk of X over the H grants (the main hand first, a master held in it keeps the press from the
 * armor, then the worn pieces by priority, the same explanation step), the toggles on it (Подруб reads off until the first
 * press, Отвод on; a flip is free, stored as a deviation from the default, kept through a death), the key on the wire
 * (the name «h»; O and P still send nothing) and the help line. Presses go through KeyPressHandler.handle as the payload
 * receiver calls it, on the shipped table with the shipped prices.
 */
public class KeyHGameTest {
	private static final Identifier UNDERCUT = TestUtil.id("undercut");
	private static final Identifier ATONEMENT = TestUtil.id("atonement");
	private static final Identifier SURETY = TestUtil.id("surety");
	private static final Identifier CANDLE = TestUtil.id("candle");

	// A press told by sound alone: exactly these cues were asked for, no action bar line, no chat
	private static void assertCues(GameTestHelper helper, DispatchReport report, String what, Cue... cues) {
		helper.assertValueEqual(report.cues(), List.of(cues), Component.literal(what + ": cues"));
		helper.assertValueEqual(report.line(), "", Component.literal(what + ": no line"));
		helper.assertTrue(report.chat().isEmpty(), what + ": no chat");
	}

	private static DispatchReport press(GameTestHelper helper, ServerPlayer player, PowerKey key) {
		DispatchReport report = KeyPressHandler.handle(player, key);
		if (report == null) helper.fail("press of " + key + " was not dispatched");
		return report;
	}

	private static List<String> steps(DispatchReport report) {
		return report.steps().stream().map(s -> s.power().getPath() + " " + s.outcome()).toList();
	}

	// The next press starts clean: no cooldown, a full flask
	private static void rest(ServerPlayer player) {
		CooldownService.resetAll(player);
		ManaService.fill(player);
	}

	// The shipped axe has no Подруб since 0.2.13 (off for play): these tests give it back for their step
	private static void withAxe(GameTestHelper helper, Runnable body, String... paths) {
		TestUtil.withAxeUndercut(() -> TestUtil.withMasters(helper, body, paths));
	}

	private static PowerDef asSkill(PowerDef def) {
		return new PowerDef(def.id(), def.kind(), def.params(), def.property(), def.strength(), def.silentInCombat(), def.drip(), def.defaultOn(), true);
	}

	private static void withTunedSkill(GameTestHelper helper, Runnable body) {
		Identifier tuning = Identifier.parse("veldar-test:alpha");
		UpgradeTable upgrades = UpgradeTestUtil.table(UpgradeTestUtil.tuning(TestUtil.id("snake_tongue"), tuning.toString(), 3, 20));
		TestUtil.withTable(table -> {
			Map<Identifier, PowerDef> defs = new java.util.LinkedHashMap<>(table.defs());
			defs.put(ATONEMENT, asSkill(defs.get(ATONEMENT)));
			PowerGrant old = table.masterGrants(TestUtil.id("snake_tongue")).stream().filter(g -> g.power().equals(ATONEMENT)).findFirst().orElseThrow();
			PowerGrant conditional = new PowerGrant(old.power(), old.source(), old.key(), old.priority(), old.conditions(), old.minStage(),
				old.cooldownTicks(), old.params(), old.mana(), old.manaClass(), Optional.of(tuning));
			return TestUtil.withMasterGrants(new dev.veldar.power.table.PowerTable(defs, table.masters(), table.rules(), table.revision()),
				"snake_tongue", grants -> TestUtil.replace(grants, "atonement", conditional));
		}, () -> TestUtil.withUpgrades(upgrades, () -> TestUtil.withMasters(helper, body, "snake_tongue")));
	}

	/** Подруб never flipped reads off and Отвод on, from the files; the flip is the first press and the second brings back the default. */
	@GameTest
	public void undercutFlipsFromOff(GameTestHelper helper) {
		withAxe(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				helper.assertFalse(Toggles.state(p, UNDERCUT), "an untouched Подруб reads off");
				helper.assertTrue(Toggles.state(p, ATONEMENT), "an untouched Отвод reads on");
				helper.assertTrue(VeldarAttachments.toggles(p).states().isEmpty(), "and nothing is stored for either");
				p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "windfall", p.nameAndId(), 1));
				DispatchReport on = press(helper, p, PowerKey.H);
				helper.assertValueEqual(steps(on), List.of("undercut FIRED"), Component.literal("H walked the axe's toggle"));
				helper.assertValueEqual(on.cues(), List.of(Cue.ACK), Component.literal("on is a tick"));
				helper.assertValueEqual(on.line(), "", Component.literal("and no text"));
				helper.assertTrue(Toggles.state(p, UNDERCUT), "Подруб is on");
				helper.assertValueEqual(VeldarAttachments.toggles(p).states(), Map.of(UNDERCUT, true), Component.literal("stored as a deviation from the default"));
				DispatchReport off = press(helper, p, PowerKey.H);
				helper.assertValueEqual(off.cues(), List.of(Cue.INTERRUPT), Component.literal("off is a puff"));
				helper.assertValueEqual(off.line(), "", Component.literal("and no text"));
				helper.assertFalse(Toggles.state(p, UNDERCUT), "Подруб is off again");
				helper.assertTrue(VeldarAttachments.toggles(p).states().isEmpty(), "and a toggle back at its default is stored as nothing");
				helper.assertTrue(Toggles.state(p, ATONEMENT), "Отвод was never touched");
			} finally {
				ManaTestUtil.done(p);
			}
		}, "windfall");
		helper.succeed();
	}

	/** Отвод of Змееуст at stage 3: on until the first press, the lines name the sign, below stage 3 H changes nothing. */
	@GameTest
	public void atonementFlipsFromOn(GameTestHelper helper) {
		withAxe(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				ItemStack bow = TestUtil.master(helper, "snake_tongue", p.nameAndId(), 2);
				p.setItemSlot(EquipmentSlot.MAINHAND, bow);
				DispatchReport early = press(helper, p, PowerKey.H);
				helper.assertValueEqual(steps(early), List.of("atonement STAGE"), Component.literal("stage 2 has no Отвод yet"));
				assertCues(helper, early, "the stage refusal", Cue.REFUSE);
				helper.assertTrue(Toggles.state(p, ATONEMENT) && VeldarAttachments.toggles(p).states().isEmpty(), "the toggle is untouched, still on");
				p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "snake_tongue", p.nameAndId(), 3));
				DispatchReport off = press(helper, p, PowerKey.H);
				helper.assertValueEqual(steps(off), List.of("atonement FIRED"), Component.literal("stage 3 flips"));
				helper.assertValueEqual(off.cues(), List.of(Cue.INTERRUPT), Component.literal("off is a puff"));
				helper.assertValueEqual(off.line(), "", Component.literal("and no text"));
				helper.assertFalse(Toggles.state(p, ATONEMENT), "Отвод is off");
				helper.assertValueEqual(VeldarAttachments.toggles(p).states(), Map.of(ATONEMENT, false), Component.literal("stored as a deviation"));
				helper.assertValueEqual(press(helper, p, PowerKey.H).cues(), List.of(Cue.ACK), Component.literal("and on again"));
				helper.assertTrue(VeldarAttachments.toggles(p).states().isEmpty(), "back at the default, stored as nothing");
				helper.assertTrue(Toggles.state(p, UNDERCUT) == false, "Подруб was not touched by Отвод");
			} finally {
				ManaTestUtil.done(p);
			}
		}, "snake_tongue");
		helper.succeed();
	}

	/**
	 * A flip is free: Подруб's grant has a price (2 Ether, class work) that the power pays when it fells a tree, never the
	 * flip. With a full flask nothing is taken and nothing is counted, with an empty one the press still flips, and no
	 * cooldown starts in either case.
	 */
	@GameTest
	public void flipSpendsNothingAndStartsNoCooldown(GameTestHelper helper) {
		withAxe(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				ItemStack axe = TestUtil.master(helper, "windfall", p.nameAndId(), 1);
				p.setItemSlot(EquipmentSlot.MAINHAND, axe);
				PowerGrant grant = Powers.grant(axe, UNDERCUT).orElseThrow();
				helper.assertTrue(grant.mana() == 2 && grant.manaClass().equals(Optional.of(ManaClass.WORK)), "the grant has a price to spare: " + grant);
				ManaService.fill(p);
				int full = ManaService.centi(p);
				press(helper, p, PowerKey.H);
				press(helper, p, PowerKey.H);
				helper.assertValueEqual(ManaService.centi(p), full, Component.literal("a full flask stays full"));
				helper.assertValueEqual(ManaStats.spentCenti(p.getUUID(), UNDERCUT), 0L, Component.literal("nothing counted as spent"));
				helper.assertTrue(CooldownService.state(p.getUUID()).isEmpty(), "no cooldown started");
				helper.assertTrue(CooldownService.ready(p, UNDERCUT), "and the power is ready");
				ManaService.set(p, 0);
				DispatchReport empty = press(helper, p, PowerKey.H);
				helper.assertValueEqual(steps(empty), List.of("undercut FIRED"), Component.literal("an empty flask still flips"));
				helper.assertValueEqual(empty.cues(), List.of(Cue.ACK), Component.literal("with no word of Ether"));
				helper.assertValueEqual(empty.line(), "", Component.literal("not even a line"));
				helper.assertValueEqual(ManaService.centi(p), 0, Component.literal("and takes nothing more"));
				helper.assertTrue(CooldownService.state(p.getUUID()).isEmpty(), "still no cooldown");
			} finally {
				ManaTestUtil.done(p);
			}
		}, "windfall");
		helper.succeed();
	}

	/**
	 * Hand first, then armor. With an empty hand or a plain item in it H reaches the worn pieces by priority and slot (the
	 * helmet's Свеча before the chest's Порука, both stubs at stage 3). With a master in the hand, whatever it answers (its
	 * toggle, a stage too low, a stranger's, a blank), the armor is not reached: nothing of it fires and no cooldown starts.
	 */
	@GameTest
	public void heldMasterKeepsHFromTheArmor(GameTestHelper helper) {
		withAxe(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId(), 3));
				p.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", p.nameAndId(), 3));
				// An empty hand: the armor answers, the helmet first
				DispatchReport bare = press(helper, p, PowerKey.H);
				helper.assertValueEqual(steps(bare), List.of("candle FIRED"), Component.literal("the helmet decides"));
				assertCues(helper, bare, "its stub", Cue.REFUSE);
				helper.assertFalse(CooldownService.ready(p, CANDLE), "Свеча cooling down");
				helper.assertTrue(CooldownService.ready(p, SURETY), "Порука untouched");
				rest(p);
				// A plain item in the hand is no master
				p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.STICK));
				helper.assertValueEqual(steps(press(helper, p, PowerKey.H)), List.of("candle FIRED"), Component.literal("a stick lets H through"));
				rest(p);
				// The helmet is not awake yet: its refusal is remembered silently and the chest answers
				p.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId(), 1));
				// The chest answers with a line of its own, so that its notice and the remembered refusal cannot be taken for one another
				PowerEffect says = ctx -> EffectResult.success(Notice.actionBar(Component.literal("Порука встала.")));
				PowerEffect stub = PowerEffects.register(SURETY, says);
				DispatchReport walk;
				try {
					walk = press(helper, p, PowerKey.H);
				} finally {
					PowerEffects.register(SURETY, stub);
				}
				helper.assertValueEqual(steps(walk), List.of("candle STAGE", "surety FIRED"), Component.literal("the walk goes on past a refusal"));
				helper.assertValueEqual(walk.line(), "[Наследие] Порука встала.", Component.literal("and says only the one that fired"));
				helper.assertValueEqual(walk.cues(), List.of(), Component.literal("the remembered refusal is silent"));
				rest(p);
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId(), 3));

				// A master in the hand: its toggle answers, the armor is not reached
				p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "windfall", p.nameAndId(), 1));
				helper.assertValueEqual(steps(press(helper, p, PowerKey.H)), List.of("undercut FIRED"), Component.literal("the axe's toggle only"));
				helper.assertTrue(CooldownService.ready(p, CANDLE) && CooldownService.ready(p, SURETY), "no armor power started");
				// A master that is not awake enough: the refusal is said, the armor is not reached
				p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "dry_wind", p.nameAndId(), 1));
				DispatchReport early = press(helper, p, PowerKey.H);
				helper.assertValueEqual(steps(early), List.of("census STAGE"), Component.literal("Перепись wants stage 3"));
				assertCues(helper, early, "the master says so", Cue.REFUSE);
				// A stranger's master
				p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", TestUtil.player(), 3));
				DispatchReport stranger = press(helper, p, PowerKey.H);
				helper.assertValueEqual(steps(stranger), List.of("wary DENIED"), Component.literal("a stranger's pickaxe stops the press"));
				assertCues(helper, stranger, "its refusal", Cue.REFUSE);
				// A blank master (its own item, never issued)
				p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Masters.byId(TestUtil.id("earth_rumble")).orElseThrow().item()));
				DispatchReport blank = press(helper, p, PowerKey.H);
				helper.assertValueEqual(steps(blank), List.of(), Component.literal("a blank walks no entry"));
				assertCues(helper, blank, "and answers like a twin", Cue.REFUSE);
				helper.assertTrue(CooldownService.ready(p, CANDLE) && CooldownService.ready(p, SURETY), "the armor was never reached");
			} finally {
				ManaTestUtil.done(p);
			}
		}, "night_hag", "iron_heart", "windfall", "dry_wind", "great_serpent", "earth_rumble");
		helper.succeed();
	}

	/** Nothing on the key says nothing; an artifact in the hand with no power on it says so; only refusals are said at last. */
	@GameTest
	public void explanationStep(GameTestHelper helper) {
		withAxe(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				DispatchReport nothing = press(helper, p, PowerKey.H);
				helper.assertTrue(nothing.steps().isEmpty(), "bare: no entries");
				assertCues(helper, nothing, "bare: silence");
				ItemStack sword = TestUtil.framed(helper, Items.DIAMOND_SWORD, p.nameAndId());
				p.setItemSlot(EquipmentSlot.MAINHAND, sword);
				DispatchReport held = press(helper, p, PowerKey.H);
				helper.assertTrue(held.steps().isEmpty(), "a framed sword walks no entry");
				assertCues(helper, held, "a framed sword", Cue.REFUSE);
				p.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
				// A stranger's worn armor is refused silently along the walk and said when nothing else answers
				p.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", TestUtil.player(), 3));
				DispatchReport denied = press(helper, p, PowerKey.H);
				helper.assertValueEqual(steps(denied), List.of("surety DENIED"), Component.literal("the stranger's piece is walked"));
				assertCues(helper, denied, "and sounded at the end", Cue.REFUSE);
				helper.assertTrue(CooldownService.ready(p, SURETY), "no cooldown for a refusal");
			} finally {
				ManaTestUtil.done(p);
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * The key on the wire: the name «h» decodes to H, which the handler takes and counts; O and P (names the client does not
	 * send yet) decode to NONE and are dropped, and so does a made-up name; X and Z still map to themselves.
	 */
	@GameTest
	public void payloadMapsHAndNotTheReserves(GameTestHelper helper) {
		List<PowerKey> decoded = new ArrayList<>();
		for (String name : List.of("x", "z", "h", "o", "p", "reserve_1")) {
			ByteBuf buf = Unpooled.buffer();
			ByteBufCodecs.stringUtf8(KeyPressPayload.MAX_NAME).encode(buf, name);
			decoded.add(KeyPressPayload.STREAM_CODEC.decode(buf).key());
		}
		helper.assertValueEqual(decoded, List.of(PowerKey.X, PowerKey.Z, PowerKey.H, PowerKey.NONE, PowerKey.NONE, PowerKey.NONE),
			Component.literal("decoded keys"));
		helper.assertValueEqual(TestUtil.streamRoundTrip(KeyPressPayload.STREAM_CODEC, new KeyPressPayload(PowerKey.H)), new KeyPressPayload(PowerKey.H),
			Component.literal("round trip of H"));
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		try {
			helper.assertTrue(KeyPressHandler.handle(p, decoded.get(3)) == null && KeyPressHandler.handle(p, decoded.get(4)) == null, "O and P are dropped");
			helper.assertValueEqual(VeldarAttachments.runtime(p).pressesAccepted(), 0, Component.literal("not counted"));
			helper.assertTrue(KeyPressHandler.handle(p, decoded.get(2)) != null, "H is taken");
			helper.assertValueEqual(VeldarAttachments.runtime(p).pressesAccepted(), 1, Component.literal("and counted"));
			helper.assertTrue(PowerKey.H.dispatched() && !PowerKey.NONE.dispatched(), "H dispatches, NONE does not");
		} finally {
			ManaTestUtil.done(p);
		}
		helper.succeed();
	}

	/** The state of a toggle is the player's, kept through a death: Подруб switched on and Отвод switched off are still so on the respawned player. */
	@GameTest
	@SuppressWarnings("removal") // the mock player is the only ServerPlayer that PlayerList.respawn accepts here
	public void flippedTogglesSurviveARespawn(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		withAxe(helper, () -> {
			ServerPlayer player = helper.makeMockServerPlayerInLevel();
			ServerPlayer fresh = null;
			try {
				player.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "windfall", player.nameAndId(), 1));
				helper.assertValueEqual(steps(press(helper, player, PowerKey.H)), List.of("undercut FIRED"), Component.literal("Подруб on"));
				player.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "snake_tongue", player.nameAndId(), 3));
				helper.assertValueEqual(steps(press(helper, player, PowerKey.H)), List.of("atonement FIRED"), Component.literal("Отвод off"));
				helper.assertValueEqual(VeldarAttachments.toggles(player).states(), Map.of(UNDERCUT, true, ATONEMENT, false), Component.literal("both stored"));
				PowerToggles saved = TestUtil.nbtRoundTrip(helper, PowerToggles.CODEC, VeldarAttachments.toggles(player));
				helper.assertValueEqual(saved.states(), Map.of(UNDERCUT, true, ATONEMENT, false), Component.literal("and written to NBT as they are"));
				fresh = server.getPlayerList().respawn(player, false, Entity.RemovalReason.KILLED);
				helper.assertTrue(fresh != player, "a new player entity");
				helper.assertTrue(Toggles.state(fresh, UNDERCUT), "Подруб still on after the respawn");
				helper.assertFalse(Toggles.state(fresh, ATONEMENT), "Отвод still off");
			} finally {
				ServerPlayer listed = fresh != null ? fresh : player;
				listed.getInventory().clearContent();
				server.getPlayerList().remove(listed);
			}
		}, "windfall", "snake_tongue");
		helper.succeed();
	}

	/**
	 * The default belongs to the power's file: default_on (absent = true, the old rule) parses and writes back, and a
	 * toggle nobody flipped reads the default of the table it is read in; the value of a toggle somebody did flip does not
	 * follow the table. A default_on of false on a power that is not a toggle is a warning, not an error.
	 */
	@GameTest
	public void defaultComesFromTheFile(GameTestHelper helper) {
		Identifier id = TestUtil.id("undercut");
		PowerDef off = PowerDef.fileCodec(id).parse(JsonOps.INSTANCE, JsonParser.parseString("{\"kind\":\"toggle\",\"default_on\":false}")).getOrThrow();
		PowerDef bare = PowerDef.fileCodec(id).parse(JsonOps.INSTANCE, JsonParser.parseString("{\"kind\":\"toggle\"}")).getOrThrow();
		helper.assertFalse(off.defaultOn(), "default_on: false");
		helper.assertTrue(bare.defaultOn(), "no default_on: on");
		helper.assertValueEqual(TestUtil.nbtRoundTrip(helper, PowerDef.CODEC, off), off, Component.literal("the synced def keeps it"));
		helper.assertTrue(PowerDef.fileCodec(id).parse(JsonOps.INSTANCE, JsonParser.parseString("{\"kind\":\"toggle\",\"default_on\":\"no\"}")).isError(), "a word is no boolean");
		helper.assertValueEqual(off.withDefaultOn(true), bare, Component.literal("withDefaultOn changes nothing else"));

		withAxe(helper, () -> {
			FakePlayer untouched = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			FakePlayer flipped = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				flipped.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "windfall", flipped.nameAndId(), 1));
				press(helper, flipped, PowerKey.H);
				helper.assertTrue(Toggles.state(flipped, UNDERCUT) && !Toggles.state(untouched, UNDERCUT), "one flipped it on, the other never touched it");
				TestUtil.withTable(table -> TestUtil.withDefaultOn(table, "undercut", true), () -> {
					helper.assertTrue(Toggles.state(untouched, UNDERCUT), "a table that says on: the untouched toggle reads on");
					helper.assertTrue(Toggles.state(flipped, UNDERCUT), "and the flipped one is as it was");
				});
				TestUtil.withTable(table -> TestUtil.withDefaultOn(table, "atonement", false), () -> {
					helper.assertFalse(Toggles.state(untouched, ATONEMENT), "a table that says off for Отвод: the untouched toggle reads off");
				});
				helper.assertTrue(!Toggles.state(untouched, UNDERCUT) && Toggles.state(untouched, ATONEMENT), "the shipped table is back");
				// An id the table does not have reads on with nothing stored, and a stored off for it is kept
				Identifier gone = TestUtil.id("no_such_toggle");
				helper.assertTrue(Toggles.defaultOn(gone) && Toggles.state(untouched, gone), "an id the table does not have reads on");
				Toggles.set(untouched, gone, false);
				helper.assertFalse(Toggles.state(untouched, gone), "and a stored off for it is kept");
				Toggles.set(untouched, gone, true);
				helper.assertTrue(Toggles.state(untouched, gone) && VeldarAttachments.toggles(untouched).states().isEmpty(), "and back on stores nothing");
			} finally {
				ManaTestUtil.done(flipped);
				ManaTestUtil.done(untouched);
			}
		}, "windfall");

		PowerDef passive = new PowerDef(TestUtil.id("odd"), PowerKind.PASSIVE, Map.of()).withDefaultOn(false);
		PowerTableValidator.Result result = PowerTableValidator.validate(Map.of(passive.id(), passive, id, bare.withDefaultOn(false)), Map.of(), PowerRules.DEFAULT,
			Set.of(), power -> true);
		helper.assertValueEqual(result.errors(), 0, Component.literal("no error: " + result.problems()));
		helper.assertTrue(result.problems().stream().anyMatch(p -> p.level() == PowerTableValidator.Level.WARN && p.message().contains("veldar:odd")),
			"a warning names the passive: " + result.problems());
		helper.assertTrue(result.problems().stream().noneMatch(p -> p.message().contains("veldar:undercut")), "and not the toggle: " + result.problems());
		helper.succeed();
	}

	@GameTest
	public void skillRequiresShiftAndTuningWithoutFalsePositives(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		Identifier tuning = Identifier.parse("veldar-test:alpha");
		withTunedSkill(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				ItemStack bow = TestUtil.master(helper, "snake_tongue", p.nameAndId(), 3);
				p.setItemSlot(EquipmentSlot.MAINHAND, bow);
				p.setShiftKeyDown(true);
				press(helper, p, PowerKey.H);
				helper.assertTrue(Toggles.state(p, ATONEMENT), "missing requires_tuning cannot flip");
				MasterService.promote(server, TestUtil.id("snake_tongue"), tuning, MasterService.PromoteSource.ADMIN, false);
				p.setShiftKeyDown(false);
				press(helper, p, PowerKey.H);
				helper.assertTrue(Toggles.state(p, ATONEMENT), "H without shift cannot flip a skill");
				p.setShiftKeyDown(true);
				press(helper, p, PowerKey.X);
				press(helper, p, PowerKey.Z);
				KeyPressHandler.handleHeld(p, ATONEMENT);
				helper.assertTrue(Toggles.state(p, ATONEMENT), "X, Z and held use cannot flip a skill");
				p.setShiftKeyDown(false);
				helper.assertTrue(Toggles.state(p, ATONEMENT), "shift alone sends no key press");
				p.setShiftKeyDown(true);
				MasterService.setStage(server, TestUtil.id("snake_tongue"), 2);
				press(helper, p, PowerKey.H);
				helper.assertTrue(Toggles.state(p, ATONEMENT), "insufficient current stage cannot flip");
				MasterService.setStage(server, TestUtil.id("snake_tongue"), 3);
				rest(p);
				int full = ManaService.centi(p);
				DispatchReport off = press(helper, p, PowerKey.H);
				helper.assertFalse(Toggles.state(p, ATONEMENT), "H+shift switches off");
				helper.assertValueEqual(off.cues(), List.of(Cue.INTERRUPT), Component.literal("off cue"));
				DispatchReport on = press(helper, p, PowerKey.H);
				helper.assertTrue(Toggles.state(p, ATONEMENT), "second H+shift switches on");
				helper.assertValueEqual(on.cues(), List.of(Cue.ACK), Component.literal("on cue"));
				helper.assertValueEqual(ManaService.centi(p), full, Component.literal("skill flips are free"));
				helper.assertTrue(CooldownService.state(p.getUUID()).isEmpty(), "skill flips start no cooldown");

				ItemStack twin = bow.copy();
				TestUtil.master(helper, "snake_tongue", p.nameAndId(), 3);
				MasterService.promote(server, TestUtil.id("snake_tongue"), tuning, MasterService.PromoteSource.ADMIN, false);
				p.setItemSlot(EquipmentSlot.MAINHAND, twin);
				press(helper, p, PowerKey.H);
				helper.assertTrue(Toggles.state(p, ATONEMENT), "a twin cannot flip");

				FakePlayer stranger = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
				stranger.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "snake_tongue", TestUtil.player(), 3));
				MasterService.promote(server, TestUtil.id("snake_tongue"), tuning, MasterService.PromoteSource.ADMIN, false);
				stranger.setShiftKeyDown(true);
				press(helper, stranger, PowerKey.H);
				helper.assertTrue(Toggles.state(stranger, ATONEMENT), "a stranger cannot flip");
			} finally {
				ManaTestUtil.done(p);
			}
		});
		helper.succeed();
	}

	@GameTest
	public void skillHandThenArmorAndOldToggleOnShift(GameTestHelper helper) {
		TestUtil.withTable(table -> {
			Map<Identifier, PowerDef> defs = new java.util.LinkedHashMap<>(table.defs());
			defs.put(ATONEMENT, asSkill(defs.get(ATONEMENT)));
			PowerDef candle = defs.get(CANDLE);
			defs.put(CANDLE, asSkill(new PowerDef(candle.id(), PowerKind.TOGGLE, candle.params(), candle.property(), candle.strength(),
				candle.silentInCombat(), candle.drip(), candle.defaultOn())));
			return new dev.veldar.power.table.PowerTable(defs, table.masters(), table.rules(), table.revision());
		}, () -> TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId(), 3));
			p.setShiftKeyDown(true);
			press(helper, p, PowerKey.H);
			helper.assertFalse(Toggles.state(p, CANDLE), "H+shift reaches a skill on armor with an empty hand");
			p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "snake_tongue", p.nameAndId(), 3));
			press(helper, p, PowerKey.H);
			helper.assertFalse(Toggles.state(p, ATONEMENT), "the main-hand skill answers");
			helper.assertFalse(Toggles.state(p, CANDLE), "the armor skill was not flipped twice");
		}, "night_hag", "snake_tongue"));
		withAxe(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "windfall", p.nameAndId(), 1));
				p.setShiftKeyDown(true);
				press(helper, p, PowerKey.H);
				helper.assertTrue(Toggles.state(p, UNDERCUT), "an old toggle still answers ordinary H while shifting");
			} finally {
				ManaTestUtil.done(p);
			}
		}, "windfall");
		helper.succeed();
	}

	@GameTest
	@SuppressWarnings("removal")
	public void skillToggleSurvivesRespawn(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		withTunedSkill(helper, () -> {
			ServerPlayer player = helper.makeMockServerPlayerInLevel();
			ServerPlayer fresh = null;
			try {
				player.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "snake_tongue", player.nameAndId(), 3));
				MasterService.promote(server, TestUtil.id("snake_tongue"), Identifier.parse("veldar-test:alpha"), MasterService.PromoteSource.ADMIN, false);
				player.setShiftKeyDown(true);
				press(helper, player, PowerKey.H);
				helper.assertFalse(Toggles.state(player, ATONEMENT), "skill switched off before death");
				fresh = server.getPlayerList().respawn(player, false, Entity.RemovalReason.KILLED);
				helper.assertFalse(Toggles.state(fresh, ATONEMENT), "skill state is copied on respawn");
			} finally {
				ServerPlayer listed = fresh != null ? fresh : player;
				listed.getInventory().clearContent();
				server.getPlayerList().remove(listed);
			}
		});
		helper.succeed();
	}

	/** The help has a line for H after X and Z, and the whole admin help still fits the 20 rows of the open chat (unwrapped lines here). */
	@GameTest
	public void helpLineForH(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.Reply reply = TestUtil.command(server, server.createCommandSourceStack(), "veldar help");
		helper.assertTrue(reply.succeeded(), "help ran");
		int x = reply.lines().indexOf("  Способность артефакта - сила вещи в руке, иначе сила брони.");
		int z = reply.lines().indexOf("  Способность брони - силы надетой брони, не больше двух за нажатие.");
		int h = reply.lines().indexOf("  Третья способность - третья сила и тумблеры.");
		helper.assertTrue(x >= 0 && z == x + 1 && h == z + 1, "X, Z, H in a row: " + reply.lines());
		helper.assertTrue(reply.lines().size() <= 20, "the header and the lines fit 20 rows: " + reply.lines().size());
		helper.succeed();
	}
}
