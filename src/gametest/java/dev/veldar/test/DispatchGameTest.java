package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;


import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.cooldown.CooldownService;
import dev.veldar.data.RuntimeState;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.master.MasterService;
import dev.veldar.net.KeyPressPayload;
import dev.veldar.power.DispatchReport;
import dev.veldar.power.EffectResult;
import dev.veldar.power.KeyEdge;
import dev.veldar.power.KeyPressHandler;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.Notice;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerDispatcher;
import dev.veldar.power.PowerEffect;
import dev.veldar.power.PowerEffects;
import dev.veldar.power.PowerKey;
import dev.veldar.power.Powers;
import dev.veldar.power.Toggles;
import dev.veldar.sign.SignIds;
import dev.veldar.sign.SignService;
import dev.veldar.text.Cues.Cue;

/**
 * Keys X and Z (§6): the down-edge of the client, the press handler (rejected keys, spectators, the dead, the throttle)
 * and the dispatcher's walk with every outcome. Presses go through KeyPressHandler.handle as the payload receiver calls
 * it. Fake players act where only the report matters; connected players where the text on the wire matters. The 0.2 data
 * has no toggle on an X key and no condition on the boots, so the walks that need those run on the table of
 * TestUtil.withLegacyX; everything else runs on the shipped table.
 */
public class DispatchGameTest {
	// Shipped powers: the pickaxe's and the axe's X (stage 2), the Z of the four armor pieces (stage 2)
	private static final Identifier BINDWEED = TestUtil.id("bindweed");
	private static final Identifier SMOKE = TestUtil.id("smoke");
	private static final Identifier BULWARK = TestUtil.id("bulwark");
	private static final Identifier WICKET = TestUtil.id("wicket");
	private static final Identifier WAYMARKS = TestUtil.id("waymarks");
	private static final Identifier PATROL = TestUtil.id("patrol");
	// The armor-X shapes of the 0.1 table (TestUtil.withLegacyX): a toggle on the helmet (empty hand) and one on the
	// leggings, and a conditional active on the boots
	private static final Identifier LEAP = TestUtil.id("leap");
	private static final Identifier ATONEMENT = TestUtil.id("atonement");
	private static final Identifier TEST_TOGGLE = TestUtil.id("test_toggle");

	private static DispatchReport press(GameTestHelper helper, ServerPlayer player, PowerKey key) {
		DispatchReport report = KeyPressHandler.handle(player, key);
		if (report == null) helper.fail("press of " + key + " was not dispatched");
		return report;
	}

	private static void assertBindweedFeedback(GameTestHelper helper, ServerPlayer player, DispatchReport report, Identifier sign) {
		helper.assertTrue(SignService.has(player, sign), "Bindweed shows the expected sign");
		helper.assertTrue(report.actionBar().isEmpty() && report.chat().isEmpty() && report.cues().isEmpty(),
			"Bindweed reports its outcome through the sign alone");
	}

	private static List<String> steps(DispatchReport report) {
		return report.steps().stream().map(s -> s.power().getPath() + " " + s.outcome()).toList();
	}

	// Feet on a stone block of the test area, looking straight down at it or straight up
	private static void standOnStone(GameTestHelper helper, ServerPlayer player) {
		helper.setBlock(new BlockPos(2, 0, 2), Blocks.STONE);
		Vec3 at = helper.absoluteVec(new Vec3(2.5, 1, 2.5));
		player.snapTo(at.x, at.y, at.z);
	}

	private static void look(ServerPlayer player, float pitch) {
		player.setXRot(pitch);
		player.xRotO = pitch;
	}

	// The view's yaw: a living entity looks where its head turns (getViewYRot reads yHeadRot)
	private static void turn(ServerPlayer player, float yaw) {
		player.setYRot(yaw);
		player.yRotO = yaw;
		player.setYHeadRot(yaw);
		player.yHeadRotO = yaw;
	}

	// A press told by sound alone: exactly these cues were asked for, no action bar line, no chat
	private static void assertCues(GameTestHelper helper, DispatchReport report, String what, Cue... cues) {
		helper.assertValueEqual(report.cues(), List.of(cues), Component.literal(what + ": cues"));
		helper.assertValueEqual(report.line(), "", Component.literal(what + ": no line"));
		helper.assertTrue(report.chat().isEmpty(), what + ": no chat");
	}

	private static List<String> overlays(List<Object> sent) {
		return TestUtil.Connected.only(sent, ClientboundSystemChatPacket.class).stream().filter(ClientboundSystemChatPacket::overlay)
			.map(packet -> packet.content().getString()).toList();
	}

	private static List<String> chats(List<Object> sent) {
		return TestUtil.Connected.only(sent, ClientboundSystemChatPacket.class).stream().filter(packet -> !packet.overlay())
			.map(packet -> packet.content().getString()).toList();
	}

	private static List<String> sounds(List<Object> sent) {
		return TestUtil.Connected.only(sent, ClientboundSoundPacket.class).stream()
			.map(packet -> packet.getSound().value().location() + " " + packet.getVolume() + " " + packet.getPitch()).toList();
	}

	// Cooldowns of fake players stay in the shared store under their random UUIDs: cleared in the same step
	private static void forget(ServerPlayer... players) {
		for (ServerPlayer player : players) CooldownService.resetAll(player);
	}

	/**
	 * One payload per down-edge (FT-C4): a key held 40 ticks with OS repeat clicks fires once, a tap shorter than a tick
	 * (up again before the tick, one click) fires once, release and press again fires twice.
	 */
	@GameTest
	public void keyEdge(GameTestHelper helper) {
		KeyEdge held = new KeyEdge();
		int fires = 0;
		for (int tick = 0; tick < 40; tick++) {
			if (held.update(true, tick == 0 ? 1 : 2)) fires++;
		}
		helper.assertValueEqual(fires, 1, Component.literal("held with repeats"));
		helper.assertFalse(held.update(false, 0), "release fires nothing");

		KeyEdge tap = new KeyEdge();
		helper.assertTrue(tap.update(false, 1), "a tap inside a tick fires");
		helper.assertFalse(tap.update(false, 0), "and only once");

		KeyEdge twice = new KeyEdge();
		int presses = 0;
		boolean[] downs = {true, true, true, false, true, true, true, false};
		for (boolean down : downs) {
			if (twice.update(down, down ? 1 : 0)) presses++;
		}
		helper.assertValueEqual(presses, 2, Component.literal("release and press again"));
		helper.succeed();
	}

	// X: the main hand first. Полоз in the hand and Ночница worn: Вьюн fires and starts its cooldown, the helmet is untouched
	@GameTest
	public void xMainHandFirst(GameTestHelper helper) {
		TestUtil.withStub(BINDWEED, () -> TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", p.nameAndId(), 2));
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId()));
				DispatchReport report = press(helper, p, PowerKey.X);
				helper.assertValueEqual(steps(report), List.of("bindweed FIRED"), Component.literal("steps"));
				helper.assertValueEqual(CooldownService.remainingTicks(p, BINDWEED), 160, Component.literal("bindweed cooldown"));
				helper.assertTrue(CooldownService.ready(p, PATROL), "the helmet's patrol untouched");
				helper.assertTrue(report.cues().isEmpty(), "Bindweed suppresses the stub’s cue");
				helper.assertValueEqual(VeldarAttachments.runtime(p).pressesAccepted(), 1, Component.literal("accepted"));
				helper.assertTrue(VeldarAttachments.runtime(p).lastReport() == report, "the report is kept");
			} finally {
				forget(p);
			}
		}, "great_serpent", "night_hag"));
		helper.succeed();
	}

	// A held master without X powers does not take the press: Суховей in the hand, Буревестник worn -> the toggle on the legs
	@GameTest
	public void xMainHandWithoutXFallsToArmor(GameTestHelper helper) {
		TestUtil.withLegacyX(() -> TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "dry_wind", p.nameAndId(), 2));
			p.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", p.nameAndId()));
			DispatchReport report = press(helper, p, PowerKey.X);
			helper.assertValueEqual(steps(report), List.of("test_toggle FIRED"), Component.literal("steps"));
			helper.assertFalse(Toggles.state(p, TEST_TOGGLE), "toggled off");
			assertCues(helper, report, "off", Cue.INTERRUPT);
			helper.assertTrue(CooldownService.state(p.getUUID()).isEmpty(), "a toggle has no cooldown");
			helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("test_toggle FIRED"), Component.literal("again"));
			helper.assertTrue(Toggles.state(p, TEST_TOGGLE), "toggled on again");
			helper.assertTrue(VeldarAttachments.toggles(p).states().isEmpty(), "on stores nothing");
		}, "dry_wind", "storm_petrel"));
		helper.succeed();
	}

	// A toggle as the player gets it: no text, a cue (ACK on, INTERRUPT off)
	@GameTest
	public void toggleLine(GameTestHelper helper) {
		TestUtil.Connected connected = TestUtil.connect(helper);
		try {
			TestUtil.withLegacyX(() -> TestUtil.withMasters(helper, () -> {
				ServerPlayer p = connected.player();
				p.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", p.nameAndId()));
				connected.sent();
				press(helper, p, PowerKey.X);
				List<Object> off = connected.sent();
				helper.assertValueEqual(overlays(off), List.of(), Component.literal("no line when off"));
				helper.assertValueEqual(sounds(off), List.of("veldar:cue.interrupt 0.8 1.0"),
					Component.literal("the puff of the INTERRUPT cue"));
				helper.assertValueEqual(chats(off), List.of(), Component.literal("no chat"));
				press(helper, p, PowerKey.X);
				List<Object> on = connected.sent();
				helper.assertValueEqual(overlays(on), List.of(), Component.literal("no line when on"));
				helper.assertValueEqual(sounds(on), List.of("veldar:cue.ack 0.5 1.2"),
					Component.literal("the tick of the ACK cue"));
			}, "storm_petrel"));
		} finally {
			connected.leave();
		}
		helper.succeed();
	}

	/**
	 * Nothing fired: a held master that does not answer says so (not «нет силы»); one that answers but has no power on X
	 * says that. Checked as the player receives it.
	 */
	@GameTest
	public void xHeldDeniedBeforeNoPower(GameTestHelper helper) {
		TestUtil.Connected connected = TestUtil.connect(helper);
		try {
			TestUtil.withLegacyX(() -> TestUtil.withMasters(helper, () -> {
				ServerPlayer p = connected.player();
				p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "dry_wind", TestUtil.player()));
				connected.sent();
				DispatchReport denied = press(helper, p, PowerKey.X);
				helper.assertValueEqual(steps(denied), List.of(), Component.literal("no X entries"));
				List<Object> sent = connected.sent();
				assertCues(helper, denied, "deny cue", Cue.REFUSE);
				helper.assertValueEqual(overlays(sent), List.of(), Component.literal("no line on the action bar"));
				helper.assertValueEqual(chats(sent), List.of(), Component.literal("no line in the chat"));
				helper.assertValueEqual(sounds(sent), List.of("veldar:cue.refuse 0.8 0.6"), Component.literal("the refusal sounds for him"));
				helper.assertValueEqual(CueLog.heard(p), List.of(Cue.REFUSE), Component.literal("heard"));
				// The held master's own explanation comes before a worn stranger's piece refused in the walk
				p.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", TestUtil.player()));
				p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "dry_wind", p.nameAndId()));
				DispatchReport noPower = press(helper, p, PowerKey.X);
				helper.assertValueEqual(steps(noPower), List.of("test_toggle DENIED"), Component.literal("the worn piece refused silently"));
				assertCues(helper, noPower, "no power cue", Cue.REFUSE);
				helper.assertValueEqual(overlays(connected.sent()), List.of(), Component.literal("no line for the missing power"));
				// A plain item and nothing worn: silence
				p.setItemSlot(EquipmentSlot.LEGS, ItemStack.EMPTY);
				p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.STICK));
				assertCues(helper, press(helper, p, PowerKey.X), "silence");
				helper.assertValueEqual(overlays(connected.sent()), List.of(), Component.literal("silence on the wire"));
			}, "dry_wind", "storm_petrel"));
		} finally {
			connected.leave();
		}
		helper.succeed();
	}

	/**
	 * Armor X by priority (Skript KEY:23-37): empty hand looking at the floor -> the boots' active (leap); empty hand into
	 * open air -> the helmet's toggle (atonement); a stick in the hand -> the leggings' toggle (test_toggle).
	 */
	@GameTest(skyAccess = true)
	public void xArmorPriority(GameTestHelper helper) {
		TestUtil.withLegacyX(() -> TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				standOnStone(helper, p);
				p.setItemSlot(EquipmentSlot.FEET, TestUtil.master(helper, "starfall", p.nameAndId(), 2));
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId()));
				p.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", p.nameAndId()));
				look(p, 90F);
				helper.assertTrue(PowerDispatcher.lookingAtBlock(p), "the floor is near");
				helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("leap FIRED"), Component.literal("floor"));
				helper.assertValueEqual(CooldownService.remainingTicks(p, LEAP), 800, Component.literal("leap cooldown"));
				look(p, -90F);
				helper.assertFalse(PowerDispatcher.lookingAtBlock(p), "open air");
				helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("leap SKIPPED", "atonement FIRED"),
					Component.literal("air"));
				helper.assertFalse(Toggles.state(p, ATONEMENT), "the helmet's toggle off");
				look(p, 90F);
				p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.STICK));
				helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("leap SKIPPED", "atonement SKIPPED", "test_toggle FIRED"),
					Component.literal("stick"));
				helper.assertFalse(Toggles.state(p, TEST_TOGGLE), "the leggings' toggle off");
				helper.assertFalse(Toggles.state(p, ATONEMENT), "the helmet's toggle still off");
			} finally {
				forget(p);
			}
		}, "starfall", "night_hag", "storm_petrel"));
		helper.succeed();
	}

	/**
	 * A worn piece refused in the armor walk is silent when another one fires: a stranger's Звездопад (the boots' active
	 * first by priority) and the player's own Буревестник -> the toggle flips and nothing is said of the stranger's piece.
	 */
	@GameTest
	public void xArmorRefusalSilent(GameTestHelper helper) {
		TestUtil.withLegacyX(() -> TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			standOnStone(helper, p);
			look(p, 90F);
			p.setItemSlot(EquipmentSlot.FEET, TestUtil.master(helper, "starfall", TestUtil.player(), 2));
			p.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", p.nameAndId()));
			DispatchReport report = press(helper, p, PowerKey.X);
			helper.assertValueEqual(steps(report), List.of("leap DENIED", "test_toggle FIRED"), Component.literal("steps"));
			assertCues(helper, report, "only the toggle's cue, no silence", Cue.INTERRUPT);
			helper.assertFalse(Toggles.state(p, TEST_TOGGLE), "toggled off");
		}, "starfall", "storm_petrel"));
		helper.succeed();
	}

	// A stranger's Полоз: refused with the red notice, no cooldown, and the press is used up: the worn Буревестник stays
	@GameTest
	public void xDeniedNoCooldown(GameTestHelper helper) {
		TestUtil.withLegacyX(() -> TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", TestUtil.player(), 2));
			p.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", p.nameAndId()));
			DispatchReport report = press(helper, p, PowerKey.X);
			helper.assertValueEqual(steps(report), List.of("bindweed DENIED"), Component.literal("steps"));
			assertBindweedFeedback(helper, p, report, SignIds.BINDWEED_REFUSED);
			helper.assertTrue(CooldownService.ready(p, BINDWEED), "no cooldown");
			helper.assertValueEqual(report.chat(), List.of(), Component.literal("no hint for a player"));
			helper.assertTrue(Toggles.state(p, TEST_TOGGLE), "the armor was not reached");
		}, "great_serpent", "storm_petrel"));
		helper.succeed();
	}

	// An invalid master: silent but for its refusal, no cooldown, and the press is used up: the worn Буревестник stays
	@GameTest
	public void xUnissuedRefused(GameTestHelper helper) {
		TestUtil.withLegacyX(() -> TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			ItemStack unissued = TestUtil.master(helper, "great_serpent", p.nameAndId(), 2);
			TestUtil.registry(helper).restore(TestUtil.id("great_serpent"), null);
			p.setItemSlot(EquipmentSlot.MAINHAND, unissued);
			p.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", p.nameAndId()));
			DispatchReport report = press(helper, p, PowerKey.X);
			helper.assertValueEqual(steps(report), List.of("bindweed DENIED"), Component.literal("steps"));
			assertBindweedFeedback(helper, p, report, SignIds.BINDWEED_REFUSED);
			helper.assertTrue(CooldownService.ready(p, BINDWEED), "no cooldown");
			helper.assertTrue(Toggles.state(p, TEST_TOGGLE), "the armor was not reached");
		}, "great_serpent", "storm_petrel"));
		helper.succeed();
	}

	/**
	 * A held blank Полоз (its item from /give, no veldar:artifact) uses up X: no entries walked, its
	 * notice, and the worn Буревестник stays on.
	 */
	@GameTest
	public void xHeldBlank(GameTestHelper helper) {
		TestUtil.withLegacyX(() -> TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(TestUtil.def("great_serpent").item()));
				p.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", p.nameAndId()));
				DispatchReport report = press(helper, p, PowerKey.X);
				helper.assertValueEqual(steps(report), List.of(), Component.literal("steps"));
				assertBindweedFeedback(helper, p, report, SignIds.BINDWEED_REFUSED);
				helper.assertValueEqual(report.chat(), List.of(), Component.literal("no chat"));
				helper.assertTrue(CooldownService.ready(p, BINDWEED), "no cooldown");
				helper.assertTrue(Toggles.state(p, TEST_TOGGLE), "the armor was not reached");
				// With the hand empty the same press reaches the armor
				p.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
				helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("test_toggle FIRED"), Component.literal("empty hand"));
				helper.assertFalse(Toggles.state(p, TEST_TOGGLE), "toggled off");
			} finally {
				forget(p);
			}
		}, "storm_petrel"));
		helper.succeed();
	}

	// Вьюн needs stage 2 (A49): at stage 1 the press is refused with the stage notice, no cooldown
	@GameTest
	public void xStageGate(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", p.nameAndId(), 2));
			MasterService.setStage(server, TestUtil.id("great_serpent"), 1);
			DispatchReport report = press(helper, p, PowerKey.X);
			helper.assertValueEqual(steps(report), List.of("bindweed STAGE"), Component.literal("steps"));
			assertBindweedFeedback(helper, p, report, SignIds.BINDWEED_REFUSED);
			helper.assertTrue(CooldownService.ready(p, BINDWEED), "no cooldown");
			// The issued stage is 1: the same refusal without any setStage
			p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", p.nameAndId()));
			helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("bindweed STAGE"), Component.literal("a freshly issued master"));
		}, "great_serpent");
		helper.succeed();
	}

	// The second press while Вьюн cools down shows the time left and starts nothing
	@GameTest
	public void xSecondPressOnCooldown(GameTestHelper helper) {
		TestUtil.withStub(BINDWEED, () -> TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", p.nameAndId(), 2));
				helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("bindweed FIRED"), Component.literal("first"));
				long end = CooldownService.state(p.getUUID()).endGameTime().get(BINDWEED);
				DispatchReport second = press(helper, p, PowerKey.X);
				helper.assertValueEqual(steps(second), List.of("bindweed ON_COOLDOWN"), Component.literal("second"));
				assertBindweedFeedback(helper, p, second, SignIds.BINDWEED_WAIT);
				helper.assertValueEqual(CooldownService.state(p.getUUID()).endGameTime().get(BINDWEED), end, Component.literal("end unchanged"));
			} finally {
				forget(p);
			}
		}, "great_serpent"));
		helper.succeed();
	}

	// The shipped X of a helmet: Обход answers an empty hand only, with its lock, and a stick in the hand leaves it silent. The walk
	// is the subject, so the Обход answers with the stub (0.2.12: its real notice counts the mobs near, and tests run side by side)
	@GameTest
	public void xPatrolOnEmptyHand(GameTestHelper helper) {
		PowerEffect real = PowerEffects.register(PATROL, PowerEffects.STUB);
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId()));
				DispatchReport report = press(helper, p, PowerKey.X);
				helper.assertValueEqual(steps(report), List.of("patrol FIRED"), Component.literal("steps"));
				assertCues(helper, report, "the stub sounds the refusal", Cue.REFUSE);
				helper.assertValueEqual(CooldownService.remainingTicks(p, PATROL), 400, Component.literal("the lock"));
				helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("patrol ON_COOLDOWN"), Component.literal("a second press"));
				CooldownService.resetAll(p);
				p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.STICK));
				DispatchReport stick = press(helper, p, PowerKey.X);
				helper.assertValueEqual(steps(stick), List.of("patrol SKIPPED"), Component.literal("a stick in the hand"));
				assertCues(helper, stick, "silent");
				helper.assertTrue(CooldownService.ready(p, PATROL), "nothing started");
			} finally {
				forget(p);
				PowerEffects.register(PATROL, real);
			}
		}, "night_hag");
		helper.succeed();
	}

	/**
	 * Z fires at most two powers (FT-D13): three ready pieces -> Калитка (the helmet comes first in the loadout) and Заслон,
	 * Вешки untouched; with Калитка cooling down -> Заслон and Вешки, and the line holds the time left.
	 */
	@GameTest
	public void zMaxTwo(GameTestHelper helper) {
		TestUtil.withStub(WAYMARKS, () -> TestUtil.withStub(BULWARK, () -> TestUtil.withFreePowers(() -> TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				p.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", p.nameAndId(), 2));
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId(), 2));
				p.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", p.nameAndId(), 2));
				DispatchReport ready = press(helper, p, PowerKey.Z);
				helper.assertValueEqual(steps(ready), List.of("wicket FIRED", "bulwark FIRED"), Component.literal("all ready"));
				helper.assertTrue(CooldownService.ready(p, WAYMARKS), "waymarks untouched");
				assertCues(helper, ready, "the real Калитка acknowledges, the Заслон stub refuses", Cue.ACK, Cue.REFUSE);

				CooldownService.resetAll(p);
				ItemStack helmet = p.getItemBySlot(EquipmentSlot.HEAD);
				CooldownService.start(PowerContext.of(p, helmet, Powers.grant(helmet, WICKET).orElseThrow()));
				DispatchReport cooling = press(helper, p, PowerKey.Z);
				helper.assertValueEqual(steps(cooling), List.of("wicket ON_COOLDOWN", "bulwark FIRED", "waymarks FIRED"), Component.literal("one cooling"));
				helper.assertValueEqual(cooling.fired(), List.of(BULWARK, WAYMARKS), Component.literal("fired"));
				assertCues(helper, cooling, "the cooldown and the stubs, one cue", Cue.REFUSE);
			} finally {
				forget(p);
			}
		}, "iron_heart", "night_hag", "storm_petrel"))));
		helper.succeed();
	}

	/**
	 * A refused Z piece is silent while another one answers, and with nothing fired the first refusal by priority is
	 * said: the player's Железное Сердце and a stranger's Буревестник (the leggings come after the chest) -> only
	 * Заслон's line; Железное Сердце at stage 1 -> its stage notice, not the stranger's deny that came later in the walk.
	 */
	@GameTest
	public void zRefusalSilentAndFirst(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withStub(BULWARK, () -> TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				p.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", p.nameAndId(), 2));
				p.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", TestUtil.player(), 2));
				DispatchReport fired = press(helper, p, PowerKey.Z);
				helper.assertValueEqual(steps(fired), List.of("bulwark FIRED", "waymarks DENIED"), Component.literal("steps"));
				assertCues(helper, fired, "the stranger's piece adds nothing", Cue.REFUSE);
				
				CooldownService.resetAll(p);
				MasterService.setStage(server, TestUtil.id("iron_heart"), 1);
				DispatchReport refused = press(helper, p, PowerKey.Z);
				helper.assertValueEqual(steps(refused), List.of("bulwark STAGE", "waymarks DENIED"), Component.literal("both refused"));
				assertCues(helper, refused, "the first refusal by priority", Cue.REFUSE);
			} finally {
				forget(p);
			}
		}, "iron_heart", "storm_petrel"));
		helper.succeed();
	}

	/**
	 * A precheck refusal does not count toward the two Z powers (FT-D13): Заслон refuses, Калитка and Вешки fire (the
	 * helmet is walked first, then the refusal), and the refusal's notice joins the line (a text of the test; the real refusals are cues). The effect is put back in the
	 * same step.
	 */
	@GameTest
	public void zRefusedDoesNotCount(GameTestHelper helper) {
		PowerEffect says = ctx -> EffectResult.success(Notice.actionBar(Component.literal(ctx.power().id().getPath() + " сказал.")));
		PowerEffect picky = new PowerEffect() {
			@Override
			public EffectResult precheck(PowerContext ctx) {
				return EffectResult.refused(Notice.actionBar(Component.literal("Камень не отзывается.")));
			}

			@Override
			public EffectResult apply(PowerContext ctx) {
				return EffectResult.success();
			}
		};
		PowerEffect previous = PowerEffects.register(BULWARK, picky);
		PowerEffect previousWicket = PowerEffects.register(WICKET, says);
		PowerEffect previousWaymarks = PowerEffects.register(WAYMARKS, says);
		try {
			TestUtil.withFreePowers(() -> TestUtil.withMasters(helper, () -> {
				FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
				try {
					p.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", p.nameAndId(), 2));
					p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId(), 2));
					p.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", p.nameAndId(), 2));
					DispatchReport report = press(helper, p, PowerKey.Z);
					helper.assertValueEqual(steps(report), List.of("wicket FIRED", "bulwark REFUSED", "waymarks FIRED"), Component.literal("steps"));
					helper.assertValueEqual(report.fired(), List.of(WICKET, WAYMARKS), Component.literal("fired"));
					helper.assertTrue(CooldownService.ready(p, BULWARK), "no cooldown for the refusal");
					helper.assertValueEqual(report.line(), "[Наследие] wicket сказал. · Камень не отзывается. · waymarks сказал.",
						Component.literal("the notices of the walk in one line, in walk order"));
					helper.assertValueEqual(report.cues(), List.of(), Component.literal("no cue: the refusal here is a text of the test"));
				} finally {
					forget(p);
				}
			}, "iron_heart", "night_hag", "storm_petrel"));
		} finally {
			PowerEffects.register(BULWARK, previous);
			PowerEffects.register(WICKET, previousWicket);
			PowerEffects.register(WAYMARKS, previousWaymarks);
		}
		helper.assertTrue(PowerEffects.get(BULWARK).orElseThrow() == previous && PowerEffects.get(WAYMARKS).orElseThrow() == previousWaymarks, "the previous effects are restored");
		helper.assertTrue(PowerEffects.get(WICKET).orElseThrow() == previousWicket && !PowerEffects.isStub(WICKET),
			"the previous real Калитка effect is restored");
		helper.succeed();
	}

	/**
	 * What the player receives for Z: one action bar packet with every action bar notice joined by « · », a chat notice as
	 * a chat line of its own (Вешки given an effect that answers in chat, put back in the same step), and the cue of a refusal
	 * as a sound (Калитка cooling down).
	 */
	@GameTest
	public void zMergedLine(GameTestHelper helper) {
		TestUtil.Connected connected = TestUtil.connect(helper);
		PowerEffect chatty = ctx -> EffectResult.success(Notice.chat(Component.literal("Вешки встали вдоль дороги.")));
		PowerEffect barred = ctx -> EffectResult.success(Notice.actionBar(Component.literal("Заслон встал.")));
		PowerEffect previous = PowerEffects.register(WAYMARKS, chatty);
		PowerEffect previousBulwark = PowerEffects.register(BULWARK, barred);
		try {
			TestUtil.withFreePowers(() -> TestUtil.withMasters(helper, () -> {
				ServerPlayer p = connected.player();
				p.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", p.nameAndId(), 2));
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId(), 2));
				p.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", p.nameAndId(), 2));
				ItemStack helmet = p.getItemBySlot(EquipmentSlot.HEAD);
				CooldownService.start(PowerContext.of(p, helmet, Powers.grant(helmet, WICKET).orElseThrow()));
				connected.sent();
				DispatchReport report = press(helper, p, PowerKey.Z);
				List<Object> sent = connected.sent();
				helper.assertValueEqual(overlays(sent), List.of(), Component.literal("no action bar line"));
				helper.assertValueEqual(report.line(), "[Наследие] Заслон встал.", Component.literal("action trace"));
				helper.assertTrue(SignService.has(p, dev.veldar.sign.Feedback.DONE.id), "success sign");
				helper.assertValueEqual(report.cues(), List.of(Cue.REFUSE), Component.literal("the cooling Калитка is a cue, not a part of the line"));
				helper.assertValueEqual(sounds(sent), List.of("veldar:cue.refuse 0.8 0.6"), Component.literal("and it reaches the player"));
				helper.assertValueEqual(chats(sent), List.of(), Component.literal("no chat"));
				helper.assertValueEqual(report.chat().stream().map(Component::getString).toList(), List.of("[Наследие] Вешки встали вдоль дороги."), Component.literal("chat trace"));
				helper.assertValueEqual(report.fired(), List.of(BULWARK, WAYMARKS), Component.literal("fired"));
				CooldownService.resetAll(p);
			}, "iron_heart", "night_hag", "storm_petrel"));
		} finally {
			PowerEffects.register(WAYMARKS, previous);
			PowerEffects.register(BULWARK, previousBulwark);
			connected.leave();
		}
		helper.assertTrue(PowerEffects.get(WAYMARKS).orElseThrow() == previous && PowerEffects.get(BULWARK).orElseThrow() == previousBulwark, "the previous effects are restored");
		helper.succeed();
	}

	/**
	 * Z with nothing to report: no armor with a power -> the REFUSE cue; a remembered refusal comes first: a piece below its
	 * stage, a stranger's piece (the same cue, once).
	 */
	@GameTest
	public void zHint(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.Connected connected = TestUtil.connect(helper);
		try {
			TestUtil.withMasters(helper, () -> {
				ServerPlayer p = connected.player();
				connected.sent();
				DispatchReport bare = press(helper, p, PowerKey.Z);
				helper.assertValueEqual(steps(bare), List.of(), Component.literal("no entries"));
				assertCues(helper, bare, "no armor with a power on Z", Cue.REFUSE);
				helper.assertValueEqual(overlays(connected.sent()), List.of(), Component.literal("a sound, not a line"));

				// Железное Сердце at stage 1: Заслон needs 2, which is said instead of the hint
				p.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", p.nameAndId()));
				MasterService.setStage(server, TestUtil.id("iron_heart"), 1);
				DispatchReport stage = press(helper, p, PowerKey.Z);
				helper.assertValueEqual(steps(stage), List.of("bulwark STAGE"), Component.literal("stage steps"));
				assertCues(helper, stage, "stage cue", Cue.REFUSE);

				// A stranger's Ночница: silent in the walk, said at the end
				p.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", TestUtil.player()));
				DispatchReport denied = press(helper, p, PowerKey.Z);
				helper.assertValueEqual(steps(denied), List.of("wicket DENIED"), Component.literal("deny steps"));
				assertCues(helper, denied, "deny cue", Cue.REFUSE);
			}, "iron_heart", "night_hag");
		} finally {
			connected.leave();
		}
		helper.succeed();
	}

	/**
	 * The precheck comes before the cooldown (Skript order): an effect whose precheck refuses says so even while the power
	 * cools down; once the precheck passes, the cooldown answers. The effect is put back in the same step.
	 */
	@GameTest
	public void precheckBeforeCooldown(GameTestHelper helper) {
		boolean[] refuse = {true};
		PowerEffect picky = new PowerEffect() {
			@Override
			public EffectResult precheck(PowerContext ctx) {
				return refuse[0] ? EffectResult.refused(Notice.actionBar(Component.literal("Здесь нечего добывать."))) : EffectResult.PROCEED;
			}

			@Override
			public EffectResult apply(PowerContext ctx) {
				return EffectResult.success();
			}
		};
		PowerEffect previous = PowerEffects.register(BINDWEED, picky);
		try {
			TestUtil.withMasters(helper, () -> {
				FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
				try {
					ItemStack pick = TestUtil.master(helper, "great_serpent", p.nameAndId(), 2);
					p.setItemSlot(EquipmentSlot.MAINHAND, pick);
					CooldownService.start(PowerContext.of(p, pick, Powers.grant(pick, BINDWEED).orElseThrow()));
					DispatchReport refused = press(helper, p, PowerKey.X);
					helper.assertValueEqual(steps(refused), List.of("bindweed REFUSED"), Component.literal("refused first"));
					helper.assertTrue(refused.actionBar().isEmpty() && refused.chat().isEmpty(), "Bindweed precheck suppresses the test effect’s text");
					helper.assertValueEqual(CooldownService.remainingTicks(p, BINDWEED), 160, Component.literal("cooldown untouched"));
					refuse[0] = false;
					helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("bindweed ON_COOLDOWN"), Component.literal("then the cooldown"));
				} finally {
					forget(p);
				}
			}, "great_serpent");
		} finally {
			PowerEffects.register(BINDWEED, previous);
		}
		helper.assertTrue(PowerEffects.hasCodeEffect(BINDWEED), "the real Bindweed effect is restored");
		helper.succeed();
	}

	/**
	 * At most 10 presses per 20 ticks go through, the rest are dropped silently; a press past the window opens a new one,
	 * and a clock that went back (an integrated server reopened) counts as past.
	 */
	@GameTest
	public void throttle(GameTestHelper helper) {
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		int dispatched = 0;
		for (int i = 0; i < 12; i++) {
			if (KeyPressHandler.handle(p, PowerKey.X) != null) dispatched++;
		}
		helper.assertValueEqual(dispatched, KeyPressHandler.MAX_PRESSES, Component.literal("dispatched within a tick"));
		helper.assertValueEqual(VeldarAttachments.runtime(p).pressesAccepted(), KeyPressHandler.MAX_PRESSES, Component.literal("accepted"));

		RuntimeState state = new RuntimeState();
		int let = 0;
		for (int i = 0; i < 11; i++) {
			if (state.admitPress(100, KeyPressHandler.WINDOW, KeyPressHandler.MAX_PRESSES)) let++;
		}
		helper.assertValueEqual(let, 10, Component.literal("ten in one tick"));
		helper.assertFalse(state.admitPress(119, KeyPressHandler.WINDOW, KeyPressHandler.MAX_PRESSES), "same window");
		helper.assertTrue(state.admitPress(120, KeyPressHandler.WINDOW, KeyPressHandler.MAX_PRESSES), "next window");
		for (int i = 0; i < 9; i++) state.admitPress(120, KeyPressHandler.WINDOW, KeyPressHandler.MAX_PRESSES);
		helper.assertFalse(state.admitPress(121, KeyPressHandler.WINDOW, KeyPressHandler.MAX_PRESSES), "full again");
		helper.assertTrue(state.admitPress(5, KeyPressHandler.WINDOW, KeyPressHandler.MAX_PRESSES), "the clock went back");
		helper.assertValueEqual(state.pressesAccepted(), 21, Component.literal("accepted in all"));
		helper.succeed();
	}

	// Spectators and dead players press nothing; the same player in survival does
	@GameTest
	public void spectatorIgnored(GameTestHelper helper) {
		TestUtil.withLegacyX(() -> TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SPECTATOR);
			p.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", p.nameAndId()));
			helper.assertTrue(KeyPressHandler.handle(p, PowerKey.X) == null, "a spectator is ignored");
			helper.assertTrue(KeyPressHandler.handle(p, PowerKey.Z) == null, "also on Z");
			helper.assertValueEqual(VeldarAttachments.runtime(p).pressesAccepted(), 0, Component.literal("nothing accepted"));
			helper.assertTrue(Toggles.state(p, TEST_TOGGLE), "nothing toggled");
			p.setGameMode(GameType.SURVIVAL);
			helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("test_toggle FIRED"), Component.literal("in survival"));
			helper.assertFalse(Toggles.state(p, TEST_TOGGLE), "toggled");

			p.setHealth(0F);
			helper.assertTrue(KeyPressHandler.handle(p, PowerKey.X) == null, "a dead player is ignored");
			helper.assertValueEqual(VeldarAttachments.runtime(p).pressesAccepted(), 1, Component.literal("one accepted"));
			helper.assertFalse(Toggles.state(p, TEST_TOGGLE), "still off");
		}, "storm_petrel"));
		helper.succeed();
	}

	/**
	 * An admin refused by a master gets the chat hint with both commands, once per ten seconds; a player artifact's hint
	 * names hand; a player who is no admin gets no hint. The deny notice comes every time.
	 */
	@GameTest
	public void denyHintOnce(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.Connected admin = TestUtil.connect(helper);
		TestUtil.Connected other = TestUtil.connect(helper);
		try {
			TestUtil.withMasters(helper, () -> {
				ServerPlayer a = admin.player();
				TestUtil.op(server, a.nameAndId(), LevelBasedPermissionSet.GAMEMASTER);
				a.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", TestUtil.player()));
				admin.sent();
				assertBindweedFeedback(helper, a, press(helper, a, PowerKey.X), SignIds.BINDWEED_REFUSED);
				helper.assertTrue(TestUtil.Connected.only(admin.sent(), ClientboundSystemChatPacket.class).isEmpty(),
					"Bindweed denies with its sign even for an admin");

				a.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "windfall", TestUtil.player(), 2));
				admin.sent();
				DispatchReport firstPress = press(helper, a, PowerKey.X);
				List<Object> first = admin.sent();
				String name = a.getPlainTextName();
				helper.assertValueEqual(overlays(first), List.of(), Component.literal("no line for the deny"));
				helper.assertValueEqual(sounds(first), List.of("veldar:cue.refuse 0.8 0.6"), Component.literal("the deny sounds"));
				helper.assertTrue(chats(first).isEmpty(), "no automatic hint in chat");
				helper.assertValueEqual(firstPress.chat().stream().map(Component::getString).toList(), List.of("[Наследие] Допустить себя: /veldar allow windfall " + name
					+ ", ко всем сразу: /veldar allow all " + name), Component.literal("hint"));
				// The diagnostic hint still holds valid commands.
				Component hint = firstPress.chat().getFirst();
				List<String> clicks = TestUtil.clickCommands(hint);
				helper.assertValueEqual(clicks, List.of("/veldar allow windfall " + name, "/veldar allow all " + name),
					Component.literal("hint clicks"));
				for (String click : clicks) helper.assertTrue(TestUtil.parses(server, server.createCommandSourceStack(), click), click + " parses");
				helper.assertTrue(press(helper, a, PowerKey.X).chat().isEmpty(), "diagnostic hint is throttled");
				List<Object> second = admin.sent();
				helper.assertValueEqual(sounds(second), List.of("veldar:cue.refuse 0.8 0.6"), Component.literal("deny again"));
				helper.assertValueEqual(chats(second), List.of(), Component.literal("no second hint within ten seconds"));

				ServerPlayer b = other.player();
				b.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.framed(helper, Items.DIAMOND_SWORD, TestUtil.player()));
				other.sent();
				press(helper, b, PowerKey.X);
				List<Object> plain = other.sent();
				helper.assertValueEqual(sounds(plain), List.of("veldar:cue.refuse 0.8 0.6"), Component.literal("deny for a player artifact"));
				helper.assertValueEqual(overlays(plain), List.of(), Component.literal("and no line"));
				helper.assertValueEqual(chats(plain), List.of(), Component.literal("no hint for a player"));
				TestUtil.op(server, b.nameAndId(), LevelBasedPermissionSet.GAMEMASTER);
				DispatchReport handHint = press(helper, b, PowerKey.X);
				helper.assertTrue(chats(other.sent()).isEmpty(), "no hand hint in chat");
				helper.assertValueEqual(handHint.chat().stream().map(Component::getString).toList(), List.of("[Наследие] Допустить себя: /veldar allow hand " + b.getPlainTextName()),
					Component.literal("hand hint"));
			}, "great_serpent", "windfall");
		} finally {
			TestUtil.deop(server, admin.player().nameAndId());
			TestUtil.deop(server, other.player().nameAndId());
			admin.leave();
			other.leave();
		}
		helper.succeed();
	}

	// The hint timer: one hint per DENY_HINT_WINDOW (ten seconds) ticks; a clock that went back counts as past
	@GameTest
	public void denyHintWindow(GameTestHelper helper) {
		helper.assertValueEqual(PowerDispatcher.DENY_HINT_WINDOW, 200, Component.literal("ten seconds"));
		RuntimeState state = new RuntimeState();
		helper.assertTrue(state.takeDenyHint(100, PowerDispatcher.DENY_HINT_WINDOW), "the first hint");
		helper.assertFalse(state.takeDenyHint(299, PowerDispatcher.DENY_HINT_WINDOW), "within ten seconds");
		helper.assertTrue(state.takeDenyHint(300, PowerDispatcher.DENY_HINT_WINDOW), "ten seconds later");
		helper.assertFalse(state.takeDenyHint(301, PowerDispatcher.DENY_HINT_WINDOW), "the timer restarted");
		helper.assertTrue(state.takeDenyHint(50, PowerDispatcher.DENY_HINT_WINDOW), "the clock went back");
		helper.succeed();
	}

	// Toggles persist (D10): switched off stays off on the respawned player (copyOnDeath)
	@GameTest
	@SuppressWarnings("removal") // the mock player is the only ServerPlayer that PlayerList.respawn accepts here
	public void toggleState(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withLegacyX(() -> TestUtil.withMasters(helper, () -> {
			ServerPlayer player = helper.makeMockServerPlayerInLevel();
			ServerPlayer fresh = null;
			try {
				player.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", player.nameAndId()));
				helper.assertValueEqual(steps(press(helper, player, PowerKey.X)), List.of("test_toggle FIRED"), Component.literal("flip"));
				helper.assertValueEqual(VeldarAttachments.toggles(player).states(), Map.of(TEST_TOGGLE, false), Component.literal("stored off"));
				fresh = server.getPlayerList().respawn(player, false, Entity.RemovalReason.KILLED);
				helper.assertTrue(fresh != player, "a new player entity");
				helper.assertFalse(Toggles.state(fresh, TEST_TOGGLE), "still off after the respawn");
				helper.assertTrue(Toggles.state(fresh, ATONEMENT), "the other toggle stays on");
			} finally {
				ServerPlayer listed = fresh != null ? fresh : player;
				listed.getInventory().clearContent();
				server.getPlayerList().remove(listed);
			}
		}, "storm_petrel"));
		helper.succeed();
	}

	/**
	 * The §6.3 quirk kept from Skript: with the helmet's toggle off, empty-hand X near a block always goes to the boots'
	 * active of an allowed Звездопад (on cooldown too), so the helmet cannot be woken there; into open air it can.
	 */
	@GameTest(skyAccess = true)
	public void helmetToggleBlockedNearBlocks(GameTestHelper helper) {
		TestUtil.withLegacyX(() -> TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				standOnStone(helper, p);
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId()));
				p.setItemSlot(EquipmentSlot.FEET, TestUtil.master(helper, "starfall", p.nameAndId(), 2));
				Toggles.set(p, ATONEMENT, false);
				look(p, 90F);
				helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("leap FIRED"), Component.literal("near a block"));
				helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("leap ON_COOLDOWN"), Component.literal("cooling down"));
				helper.assertFalse(Toggles.state(p, ATONEMENT), "the helmet's toggle stays off");
				look(p, -90F);
				helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("leap SKIPPED", "atonement FIRED"),
					Component.literal("open air"));
				helper.assertTrue(Toggles.state(p, ATONEMENT), "woken in open air");
			} finally {
				forget(p);
			}
		}, "night_hag", "starfall"));
		helper.succeed();
	}

	/**
	 * «Глядя на блок» needs the block's centre within 6 of the feet, not only a block in the 8-block crosshair: a wall 7
	 * blocks ahead is not near (the boots' active skipped, the helmet's toggle takes the press), one 5 blocks ahead is.
	 */
	@GameTest
	public void lookingAtBlockRange(GameTestHelper helper) {
		TestUtil.withLegacyX(() -> TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				Vec3 at = helper.absoluteVec(new Vec3(0.5, 1, 2.5));
				p.snapTo(at.x, at.y, at.z);
				turn(p, -90F);
				look(p, 0F);
				p.setItemSlot(EquipmentSlot.FEET, TestUtil.master(helper, "starfall", p.nameAndId(), 2));
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId()));
				helper.setBlock(new BlockPos(7, 2, 2), Blocks.STONE);
				HitResult far = p.pick(PowerDispatcher.PICK_RANGE, 1F, false);
				helper.assertTrue(far instanceof BlockHitResult block && far.getType() == HitResult.Type.BLOCK
					&& block.getBlockPos().equals(helper.absolutePos(new BlockPos(7, 2, 2))), "the far block is in the crosshair: " + far);
				helper.assertFalse(PowerDispatcher.lookingAtBlock(p), "7 blocks from the feet is not near");
				helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("leap SKIPPED", "atonement FIRED"),
					Component.literal("the far wall"));
				helper.setBlock(new BlockPos(5, 2, 2), Blocks.STONE);
				helper.assertTrue(PowerDispatcher.lookingAtBlock(p), "5 blocks is near");
				helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("leap FIRED"), Component.literal("the near wall"));
			} finally {
				forget(p);
			}
		}, "starfall", "night_hag"));
		helper.succeed();
	}

	/**
	 * A blank master (the item without veldar:artifact) is refused when held. A worn blank gives a refusal in loadout order.
	 */
	@GameTest
	public void blankHeldOrWorn(GameTestHelper helper) {
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(TestUtil.def("great_serpent").item()));
		DispatchReport held = press(helper, p, PowerKey.X);
		helper.assertValueEqual(steps(held), List.of(), Component.literal("no entries"));
		assertBindweedFeedback(helper, p, held, SignIds.BINDWEED_REFUSED);
		helper.assertTrue(CooldownService.ready(p, BINDWEED), "no cooldown");

		p.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
		p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(TestUtil.def("iron_heart").item()));
		DispatchReport worn = press(helper, p, PowerKey.Z);
		assertCues(helper, worn, "worn blank on Z", Cue.REFUSE);
		// Железное Сердце has nothing on X: X stays silent; Ночница has
		assertCues(helper, press(helper, p, PowerKey.X), "no X power on the blank chest");
		p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(TestUtil.def("night_hag").item()));
		assertCues(helper, press(helper, p, PowerKey.X), "worn blank on X", Cue.REFUSE);
		// Its Обход needs an empty hand: the blank is skipped when holding a stick
		p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.STICK));
		DispatchReport stick = press(helper, p, PowerKey.X);
		assertCues(helper, stick, "a blank whose condition fails is silent");
		helper.succeed();
	}

	/**
	 * A worn blank is refused in loadout order: a blank Железное Сердце (Заслон, priority 20, the
	 * chest) and a stranger's Буревестник (Вешки, 20, the leggings, after the chest) -> Z says the blank, not the deny
	 * remembered in the walk; with the stranger's Ночница on the head instead (before the chest) the deny comes first.
	 */
	@GameTest
	public void blankInLoadoutOrder(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(TestUtil.def("iron_heart").item()));
			p.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", TestUtil.player(), 2));
			DispatchReport report = press(helper, p, PowerKey.Z);
			helper.assertValueEqual(steps(report), List.of("waymarks DENIED"), Component.literal("only the stranger's piece is walked"));
			assertCues(helper, report, "the blank first", Cue.REFUSE);
			// With the blank off, the remembered deny is said
			p.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
			assertCues(helper, press(helper, p, PowerKey.Z), "then the deny sign");
			helper.assertTrue(dev.veldar.sign.SignService.has(p, dev.veldar.sign.SignIds.WAYMARKS_REFUSED), "the leggings show the refusal");
			// A stranger's helmet comes before the chest in the loadout: its deny is first, the blank after it
			p.setItemSlot(EquipmentSlot.LEGS, ItemStack.EMPTY);
			p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(TestUtil.def("iron_heart").item()));
			p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", TestUtil.player(), 2));
			assertCues(helper, press(helper, p, PowerKey.Z), "the deny first", Cue.REFUSE);
		}, "storm_petrel", "night_hag");
		helper.succeed();
	}

	/**
	 * Only X, Z and H are dispatched: NONE and a short key name the server does not know (it decodes to NONE, as the names
	 * of O and P would today) are rejected; a name longer than MAX_NAME fails the decode itself.
	 */
	@GameTest
	public void rejectsOtherKeys(GameTestHelper helper) {
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		helper.assertTrue(KeyPressHandler.handle(p, PowerKey.NONE) == null, "NONE rejected");
		helper.assertValueEqual(VeldarAttachments.runtime(p).pressesAccepted(), 0, Component.literal("not counted"));
		List<PowerKey> decoded = new ArrayList<>();
		for (String name : List.of("x", "z", "none", "h", "X", "", "q")) {
			ByteBuf buf = Unpooled.buffer();
			ByteBufCodecs.stringUtf8(KeyPressPayload.MAX_NAME).encode(buf, name);
			decoded.add(KeyPressPayload.STREAM_CODEC.decode(buf).key());
			helper.assertFalse(buf.isReadable(), "read whole: " + name);
		}
		helper.assertValueEqual(decoded, List.of(PowerKey.X, PowerKey.Z, PowerKey.NONE, PowerKey.H, PowerKey.NONE, PowerKey.NONE, PowerKey.NONE),
			Component.literal("decoded keys"));
		helper.assertTrue(KeyPressHandler.handle(p, decoded.get(6)) == null, "an unknown key is rejected");
		helper.assertTrue(KeyPressHandler.handle(p, decoded.get(5)) == null, "and so is an empty name");
		helper.assertValueEqual(VeldarAttachments.runtime(p).pressesAccepted(), 0, Component.literal("not counted either"));
		// H is a key since 0.2.4: it is counted and walked (what it fires is KeyHGameTest's)
		helper.assertTrue(KeyPressHandler.handle(p, decoded.get(3)) != null, "H is dispatched");
		helper.assertValueEqual(VeldarAttachments.runtime(p).pressesAccepted(), 1, Component.literal("and counted"));
		helper.assertValueEqual(TestUtil.streamRoundTrip(KeyPressPayload.STREAM_CODEC, new KeyPressPayload(PowerKey.Z)), new KeyPressPayload(PowerKey.Z),
			Component.literal("round trip"));
		helper.assertValueEqual(KeyPressPayload.TYPE.id(), TestUtil.id("key_press"), Component.literal("channel"));
		ByteBuf tooLong = Unpooled.buffer();
		ByteBufCodecs.stringUtf8(64).encode(tooLong, "x".repeat(KeyPressPayload.MAX_NAME + 1));
		boolean failed = false;
		try {
			KeyPressPayload.STREAM_CODEC.decode(tooLong);
		} catch (DecoderException e) {
			failed = true;
		}
		helper.assertTrue(failed, "a name longer than MAX_NAME fails the decode");
		helper.succeed();
	}

	/**
	 * The main-hand stack swapped without an equipment event: the press sees the instance mismatch, rebuilds the loadout
	 * once and fires the new stack's power, not the old one's.
	 */
	@GameTest
	public void staleLoadoutRebuildsOnce(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				// Issued first: an issue is a registry mutation, which makes every loadout stale by itself
				ItemStack axe = TestUtil.master(helper, "windfall", p.nameAndId(), 2);
				p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", p.nameAndId(), 2));
				LoadoutService.get(p);
				int builds = VeldarAttachments.runtime(p).loadoutBuilds();
				p.setItemSlot(EquipmentSlot.MAINHAND, axe);
				helper.assertFalse(LoadoutService.isDirty(p), "no event");
				// The Дымокур is on H since the Берсерк took X (0.2.13)
				DispatchReport report = press(helper, p, PowerKey.H);
				helper.assertValueEqual(steps(report), List.of("smoke REFUSED"), Component.literal("the axe's power ran and found no attack"));
				helper.assertValueEqual(VeldarAttachments.runtime(p).loadoutBuilds(), builds + 1, Component.literal("rebuilt once"));
				helper.assertTrue(CooldownService.ready(p, BINDWEED), "the old stack's power did not fire");
				helper.assertTrue(CooldownService.ready(p, SMOKE), "smoke missed and started no cooldown");
				press(helper, p, PowerKey.H);
				helper.assertValueEqual(VeldarAttachments.runtime(p).loadoutBuilds(), builds + 1, Component.literal("no more rebuilds"));
			} finally {
				forget(p);
			}
		}, "great_serpent", "windfall");
		helper.succeed();
	}

	/**
	 * A slot that gained an artifact since the build, with no equipment event yet (a hotbar scroll or an equip handled in
	 * the same packet batch as the press): the press rebuilds once and the new stack answers. Полоз selected after a
	 * press with a stick -> Вьюн, not the worn Буревестник; Ночница put on after a bare Z -> Калитка.
	 */
	@GameTest
	public void gainedSlotRebuildsOnce(GameTestHelper helper) {
		TestUtil.withStub(WAYMARKS, () -> TestUtil.withStub(BINDWEED, () -> TestUtil.withFreePowers(() -> TestUtil.withLegacyX(() -> TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				// Issued first: an issue is a registry mutation, which makes every loadout stale by itself
				ItemStack serpent = TestUtil.master(helper, "great_serpent", p.nameAndId(), 2);
				ItemStack helmet = TestUtil.master(helper, "night_hag", p.nameAndId(), 2);
				p.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", p.nameAndId(), 2));
				p.getInventory().setItem(0, new ItemStack(Items.STICK));
				p.getInventory().setItem(1, serpent);
				p.getInventory().setSelectedSlot(0);
				LoadoutService.get(p);
				int builds = VeldarAttachments.runtime(p).loadoutBuilds();
				// What the server does for a hotbar scroll: the selection only
				p.getInventory().setSelectedSlot(1);
				helper.assertFalse(LoadoutService.isDirty(p), "no event");
				DispatchReport x = press(helper, p, PowerKey.X);
				helper.assertValueEqual(steps(x), List.of("bindweed FIRED"), Component.literal("the selected Полоз"));
				helper.assertTrue(Toggles.state(p, TEST_TOGGLE), "the worn Буревестник untouched");
				helper.assertValueEqual(VeldarAttachments.runtime(p).loadoutBuilds(), builds + 1, Component.literal("rebuilt once"));

				p.getInventory().setSelectedSlot(0);
				LoadoutService.verified(p);
				int before = VeldarAttachments.runtime(p).loadoutBuilds();
				p.setItemSlot(EquipmentSlot.HEAD, helmet);
				helper.assertFalse(LoadoutService.isDirty(p), "no event for the helmet");
				DispatchReport z = press(helper, p, PowerKey.Z);
				helper.assertValueEqual(steps(z), List.of("wicket FIRED", "waymarks FIRED"), Component.literal("the helmet answers"));
				helper.assertValueEqual(VeldarAttachments.runtime(p).loadoutBuilds(), before + 1, Component.literal("rebuilt for the helmet"));
			} finally {
				forget(p);
			}
		}, "great_serpent", "night_hag", "storm_petrel")))));
		helper.succeed();
	}

	// Nothing in the hand, nothing worn: no steps, nothing sent
	@GameTest
	public void silentPress(GameTestHelper helper) {
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		DispatchReport report = press(helper, p, PowerKey.X);
		helper.assertTrue(report.actionBar().equals(Optional.empty()) && report.chat().isEmpty() && report.steps().isEmpty(), "silence: " + report);
		helper.succeed();
	}
}
