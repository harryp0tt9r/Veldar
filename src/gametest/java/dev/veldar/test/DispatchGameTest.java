package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;
import net.minecraft.network.chat.contents.KeybindContents;
import net.minecraft.network.chat.contents.TranslatableContents;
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
import dev.veldar.master.MasterDef;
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
import dev.veldar.text.Texts;

/**
 * Keys X and Z (§6): the down-edge of the client, the press handler (rejected keys, spectators, the dead, the throttle)
 * and the dispatcher's walk with every outcome. Presses go through KeyPressHandler.handle as the payload receiver calls
 * it. Fake players act where only the report matters; connected players where the text on the wire matters.
 */
public class DispatchGameTest {
	private static final Identifier FRENZY = TestUtil.id("frenzy");
	private static final Identifier FELL = TestUtil.id("fell");
	private static final Identifier STONE_SKIN = TestUtil.id("stone_skin");
	private static final Identifier GAZE = TestUtil.id("gaze");
	private static final Identifier DASH = TestUtil.id("dash");
	private static final Identifier SWIFT_STEP = TestUtil.id("swift_step");
	private static final Identifier NIGHT_SIGHT = TestUtil.id("night_sight");
	private static final Identifier STORM_STRIDE = TestUtil.id("storm_stride");
	private static final String STUB = ": пока не действует.";

	private static DispatchReport press(GameTestHelper helper, ServerPlayer player, PowerKey key) {
		DispatchReport report = KeyPressHandler.handle(player, key);
		if (report == null) helper.fail("press of " + key + " was not dispatched");
		return report;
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

	private static List<String> overlays(List<Object> sent) {
		return TestUtil.Connected.only(sent, ClientboundSystemChatPacket.class).stream().filter(ClientboundSystemChatPacket::overlay)
			.map(packet -> packet.content().getString()).toList();
	}

	private static List<String> chats(List<Object> sent) {
		return TestUtil.Connected.only(sent, ClientboundSystemChatPacket.class).stream().filter(packet -> !packet.overlay())
			.map(packet -> packet.content().getString()).toList();
	}

	// The first translatable part with this key anywhere in the component, arguments included
	private static @Nullable Component part(Component component, String key) {
		if (component.getContents() instanceof TranslatableContents translatable) {
			if (translatable.getKey().equals(key)) return component;
			for (Object arg : translatable.getArgs()) {
				Component found = arg instanceof Component inner ? part(inner, key) : null;
				if (found != null) return found;
			}
		}
		for (Component sibling : component.getSiblings()) {
			Component found = part(sibling, key);
			if (found != null) return found;
		}
		return null;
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

	// X: the main hand first. Полоз in the hand and Ночница worn: Раж fires and starts its cooldown, the helmet is untouched
	@GameTest
	public void xMainHandFirst(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", p.nameAndId()));
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId()));
				DispatchReport report = press(helper, p, PowerKey.X);
				helper.assertValueEqual(steps(report), List.of("frenzy FIRED"), Component.literal("steps"));
				helper.assertValueEqual(CooldownService.remainingTicks(p, FRENZY), 2400, Component.literal("frenzy cooldown"));
				helper.assertTrue(Toggles.state(p, NIGHT_SIGHT), "night sight untouched");
				helper.assertValueEqual(report.line(), "[Наследие] Раж" + STUB, Component.literal("line"));
				helper.assertValueEqual(VeldarAttachments.runtime(p).pressesAccepted(), 1, Component.literal("accepted"));
				helper.assertTrue(VeldarAttachments.runtime(p).lastReport() == report, "the report is kept");
			} finally {
				forget(p);
			}
		}, "great_serpent", "night_hag");
		helper.succeed();
	}

	// A held master without X powers does not take the press: Суховей in the hand, Буревестник worn -> Поступь бури
	@GameTest
	public void xMainHandWithoutXFallsToArmor(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "dry_wind", p.nameAndId()));
			p.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", p.nameAndId()));
			DispatchReport report = press(helper, p, PowerKey.X);
			helper.assertValueEqual(steps(report), List.of("storm_stride FIRED"), Component.literal("steps"));
			helper.assertFalse(Toggles.state(p, STORM_STRIDE), "toggled off");
			helper.assertValueEqual(report.line(), "[Наследие] Поступь бури: выключено.", Component.literal("line"));
			helper.assertTrue(CooldownService.state(p.getUUID()).isEmpty(), "a toggle has no cooldown");
			helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("storm_stride FIRED"), Component.literal("again"));
			helper.assertTrue(Toggles.state(p, STORM_STRIDE), "toggled on again");
			helper.assertTrue(VeldarAttachments.toggles(p).states().isEmpty(), "on stores nothing");
		}, "dry_wind", "storm_petrel");
		helper.succeed();
	}

	// A toggle as the player gets it: its line and its Skript sound (stridar_off, stridar_on), nothing else
	@GameTest
	public void toggleLineAndSound(GameTestHelper helper) {
		TestUtil.Connected connected = TestUtil.connect(helper);
		try {
			TestUtil.withMasters(helper, () -> {
				ServerPlayer p = connected.player();
				p.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", p.nameAndId()));
				connected.sent();
				press(helper, p, PowerKey.X);
				List<Object> off = connected.sent();
				helper.assertValueEqual(overlays(off), List.of("[Наследие] Поступь бури: выключено."), Component.literal("off line"));
				helper.assertValueEqual(sounds(off), List.of("minecraft:block.note_block.hat 0.7 0.8"), Component.literal("off sound"));
				helper.assertValueEqual(chats(off), List.of(), Component.literal("no chat"));
				press(helper, p, PowerKey.X);
				List<Object> on = connected.sent();
				helper.assertValueEqual(overlays(on), List.of("[Наследие] Поступь бури: включено."), Component.literal("on line"));
				helper.assertValueEqual(sounds(on), List.of("minecraft:block.beacon.power_select 0.7 1.35"), Component.literal("on sound"));
			}, "storm_petrel");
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
			TestUtil.withMasters(helper, () -> {
				ServerPlayer p = connected.player();
				p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "dry_wind", TestUtil.player()));
				connected.sent();
				DispatchReport denied = press(helper, p, PowerKey.X);
				helper.assertValueEqual(steps(denied), List.of(), Component.literal("no X entries"));
				List<Object> sent = connected.sent();
				helper.assertValueEqual(overlays(sent), List.of("[Наследие] Суховей не признаёт вас: нужен допуск."), Component.literal("deny notice"));
				Component line = TestUtil.Connected.only(sent, ClientboundSystemChatPacket.class).getFirst().content();
				Component deny = part(line, Texts.DENY);
				helper.assertTrue(deny != null && TextColor.fromLegacyFormat(ChatFormatting.RED).equals(deny.getStyle().getColor()), "red: " + line);
				Component prefix = part(line, Texts.PREFIX);
				helper.assertTrue(prefix != null, "prefixed: " + line);
				// The held master's own explanation comes before a worn stranger's piece refused in the walk
				p.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", TestUtil.player()));
				p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "dry_wind", p.nameAndId()));
				DispatchReport noPower = press(helper, p, PowerKey.X);
				helper.assertValueEqual(steps(noPower), List.of("storm_stride DENIED"), Component.literal("the worn piece refused silently"));
				helper.assertValueEqual(overlays(connected.sent()), List.of("[Наследие] Суховей: у вещи нет силы на эту клавишу."),
					Component.literal("no power notice"));
				// A plain item and nothing worn: silence
				p.setItemSlot(EquipmentSlot.LEGS, ItemStack.EMPTY);
				p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.STICK));
				press(helper, p, PowerKey.X);
				helper.assertValueEqual(overlays(connected.sent()), List.of(), Component.literal("silence"));
			}, "dry_wind", "storm_petrel");
		} finally {
			connected.leave();
		}
		helper.succeed();
	}

	/**
	 * Armor X by priority (Skript KEY:23-37): empty hand looking at the floor -> Прыть; empty hand into open air ->
	 * Ночное зрение; a stick in the hand -> Поступь бури.
	 */
	@GameTest(skyAccess = true)
	public void xArmorPriority(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				standOnStone(helper, p);
				p.setItemSlot(EquipmentSlot.FEET, TestUtil.master(helper, "starfall", p.nameAndId()));
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId()));
				p.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", p.nameAndId()));
				look(p, 90F);
				helper.assertTrue(PowerDispatcher.lookingAtBlock(p), "the floor is near");
				helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("swift_step FIRED"), Component.literal("floor"));
				helper.assertValueEqual(CooldownService.remainingTicks(p, SWIFT_STEP), 800, Component.literal("swift_step cooldown"));
				look(p, -90F);
				helper.assertFalse(PowerDispatcher.lookingAtBlock(p), "open air");
				helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("swift_step SKIPPED", "night_sight FIRED"),
					Component.literal("air"));
				helper.assertFalse(Toggles.state(p, NIGHT_SIGHT), "night sight off");
				look(p, 90F);
				p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.STICK));
				helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("swift_step SKIPPED", "night_sight SKIPPED", "storm_stride FIRED"),
					Component.literal("stick"));
				helper.assertFalse(Toggles.state(p, STORM_STRIDE), "storm stride off");
				helper.assertFalse(Toggles.state(p, NIGHT_SIGHT), "night sight still off");
			} finally {
				forget(p);
			}
		}, "starfall", "night_hag", "storm_petrel");
		helper.succeed();
	}

	/**
	 * A worn piece refused in the armor walk is silent when another one fires: a stranger's Звездопад (Прыть first by
	 * priority) and the player's own Буревестник -> Поступь бури flips and nothing is said of the stranger's piece.
	 */
	@GameTest
	public void xArmorRefusalSilent(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			standOnStone(helper, p);
			look(p, 90F);
			p.setItemSlot(EquipmentSlot.FEET, TestUtil.master(helper, "starfall", TestUtil.player()));
			p.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", p.nameAndId()));
			DispatchReport report = press(helper, p, PowerKey.X);
			helper.assertValueEqual(steps(report), List.of("swift_step DENIED", "storm_stride FIRED"), Component.literal("steps"));
			helper.assertValueEqual(report.line(), "[Наследие] Поступь бури: выключено.", Component.literal("only the toggle"));
			helper.assertValueEqual(report.chat(), List.of(), Component.literal("no chat"));
			helper.assertFalse(Toggles.state(p, STORM_STRIDE), "toggled off");
		}, "starfall", "storm_petrel");
		helper.succeed();
	}

	// A stranger's Полоз: refused with the red notice, no cooldown, and the press is used up: the worn Буревестник stays
	@GameTest
	public void xDeniedNoCooldown(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", TestUtil.player()));
			p.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", p.nameAndId()));
			DispatchReport report = press(helper, p, PowerKey.X);
			helper.assertValueEqual(steps(report), List.of("frenzy DENIED"), Component.literal("steps"));
			helper.assertValueEqual(report.line(), "[Наследие] Полоз не признаёт вас: нужен допуск.", Component.literal("line"));
			helper.assertTrue(CooldownService.ready(p, FRENZY), "no cooldown");
			helper.assertValueEqual(report.chat(), List.of(), Component.literal("no hint for a player"));
			helper.assertTrue(Toggles.state(p, STORM_STRIDE), "the armor was not reached");
		}, "great_serpent", "storm_petrel");
		helper.succeed();
	}

	// A twin: silent but for its notice, no cooldown, and the press is used up: the worn Буревестник stays
	@GameTest
	public void xTwinRefused(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			ItemStack twin = TestUtil.master(helper, "great_serpent", p.nameAndId());
			TestUtil.master(helper, "great_serpent", p.nameAndId());
			p.setItemSlot(EquipmentSlot.MAINHAND, twin);
			p.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", p.nameAndId()));
			DispatchReport report = press(helper, p, PowerKey.X);
			helper.assertValueEqual(steps(report), List.of("frenzy TWIN"), Component.literal("steps"));
			helper.assertValueEqual(report.line(), "[Наследие] Полоз молчит: это двойник.", Component.literal("line"));
			helper.assertTrue(CooldownService.ready(p, FRENZY), "no cooldown");
			helper.assertTrue(Toggles.state(p, STORM_STRIDE), "the armor was not reached");
		}, "great_serpent", "storm_petrel");
		helper.succeed();
	}

	/**
	 * A held blank Полоз (its item from /give, no veldar:artifact) uses up X as the twin does: no entries walked, its
	 * notice, and the worn Буревестник stays on.
	 */
	@GameTest
	public void xHeldBlankLikeTwin(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(TestUtil.def("great_serpent").item()));
				p.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", p.nameAndId()));
				DispatchReport report = press(helper, p, PowerKey.X);
				helper.assertValueEqual(steps(report), List.of(), Component.literal("steps"));
				helper.assertValueEqual(report.line(), "[Наследие] Полоз молчит: эту вещь ещё не вручили.", Component.literal("line"));
				helper.assertValueEqual(report.chat(), List.of(), Component.literal("no chat"));
				helper.assertTrue(CooldownService.ready(p, FRENZY), "no cooldown");
				helper.assertTrue(Toggles.state(p, STORM_STRIDE), "the armor was not reached");
				// With the hand empty the same press reaches the armor
				p.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
				helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("storm_stride FIRED"), Component.literal("empty hand"));
				helper.assertFalse(Toggles.state(p, STORM_STRIDE), "toggled off");
			} finally {
				forget(p);
			}
		}, "storm_petrel");
		helper.succeed();
	}

	// Раж needs stage 2 (A49): at stage 1 the press is refused with the stage notice, no cooldown
	@GameTest
	public void xStageGate(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", p.nameAndId()));
			MasterService.setStage(server, TestUtil.id("great_serpent"), 1);
			DispatchReport report = press(helper, p, PowerKey.X);
			helper.assertValueEqual(steps(report), List.of("frenzy STAGE"), Component.literal("steps"));
			helper.assertValueEqual(report.line(), "[Наследие] Полоз: вещь ещё не пробудилась для этой силы.", Component.literal("line"));
			helper.assertTrue(CooldownService.ready(p, FRENZY), "no cooldown");
		}, "great_serpent");
		helper.succeed();
	}

	// The second press while Раж cools down shows the time left and starts nothing
	@GameTest
	public void xSecondPressOnCooldown(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", p.nameAndId()));
				helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("frenzy FIRED"), Component.literal("first"));
				long end = CooldownService.state(p.getUUID()).endGameTime().get(FRENZY);
				DispatchReport second = press(helper, p, PowerKey.X);
				helper.assertValueEqual(steps(second), List.of("frenzy ON_COOLDOWN"), Component.literal("second"));
				helper.assertValueEqual(second.line(), "[Наследие] Раж: 2 мин", Component.literal("time left"));
				helper.assertValueEqual(CooldownService.state(p.getUUID()).endGameTime().get(FRENZY), end, Component.literal("end unchanged"));
			} finally {
				forget(p);
			}
		}, "great_serpent");
		helper.succeed();
	}

	/**
	 * Z fires at most two powers (FT-D13): three ready pieces -> Каменная кожа and Взор, Рывок untouched; with Каменная
	 * кожа cooling down -> Взор and Рывок, and the line holds the time left.
	 */
	@GameTest
	public void zMaxTwo(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				p.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", p.nameAndId()));
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId()));
				p.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", p.nameAndId()));
				DispatchReport ready = press(helper, p, PowerKey.Z);
				helper.assertValueEqual(steps(ready), List.of("stone_skin FIRED", "gaze FIRED"), Component.literal("all ready"));
				helper.assertTrue(CooldownService.ready(p, DASH), "dash untouched");
				helper.assertValueEqual(ready.line(), "[Наследие] Каменная кожа" + STUB + " · Взор" + STUB, Component.literal("two in one line"));

				CooldownService.resetAll(p);
				ItemStack chest = p.getItemBySlot(EquipmentSlot.CHEST);
				CooldownService.start(PowerContext.of(p, chest, Powers.grant(chest, STONE_SKIN).orElseThrow()));
				DispatchReport cooling = press(helper, p, PowerKey.Z);
				helper.assertValueEqual(steps(cooling), List.of("stone_skin ON_COOLDOWN", "gaze FIRED", "dash FIRED"), Component.literal("one cooling"));
				helper.assertValueEqual(cooling.fired(), List.of(GAZE, DASH), Component.literal("fired"));
				helper.assertValueEqual(cooling.line(), "[Наследие] Каменная кожа: 1 мин 30 с · Взор" + STUB + " · Рывок" + STUB,
					Component.literal("time left in the line"));
			} finally {
				forget(p);
			}
		}, "iron_heart", "night_hag", "storm_petrel");
		helper.succeed();
	}

	/**
	 * A refused Z piece is silent while another one answers, and with nothing fired the first refusal by priority is
	 * said: the player's Железное Сердце and a stranger's Ночница -> only Каменная кожа's line; Железное Сердце at stage
	 * 1 -> its stage notice, not the stranger's deny that came later in the walk.
	 */
	@GameTest
	public void zRefusalSilentAndFirst(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				p.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", p.nameAndId()));
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", TestUtil.player()));
				DispatchReport fired = press(helper, p, PowerKey.Z);
				helper.assertValueEqual(steps(fired), List.of("stone_skin FIRED", "gaze DENIED"), Component.literal("steps"));
				helper.assertValueEqual(fired.line(), "[Наследие] Каменная кожа" + STUB, Component.literal("the stranger's piece is silent"));
				helper.assertValueEqual(fired.chat(), List.of(), Component.literal("no chat"));

				CooldownService.resetAll(p);
				MasterService.setStage(server, TestUtil.id("iron_heart"), 1);
				DispatchReport refused = press(helper, p, PowerKey.Z);
				helper.assertValueEqual(steps(refused), List.of("stone_skin STAGE", "gaze DENIED"), Component.literal("both refused"));
				helper.assertValueEqual(refused.line(), "[Наследие] Железное Сердце: вещь ещё не пробудилась для этой силы.",
					Component.literal("the first refusal by priority"));
			} finally {
				forget(p);
			}
		}, "iron_heart", "night_hag");
		helper.succeed();
	}

	/**
	 * A precheck refusal does not count toward the two Z powers (FT-D13): Каменная кожа refuses, Взор and Рывок fire, and
	 * the refusal's notice joins the line. The effect is put back in the same step.
	 */
	@GameTest
	public void zRefusedDoesNotCount(GameTestHelper helper) {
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
		PowerEffect previous = PowerEffects.register(STONE_SKIN, picky);
		try {
			TestUtil.withMasters(helper, () -> {
				FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
				try {
					p.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", p.nameAndId()));
					p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId()));
					p.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", p.nameAndId()));
					DispatchReport report = press(helper, p, PowerKey.Z);
					helper.assertValueEqual(steps(report), List.of("stone_skin REFUSED", "gaze FIRED", "dash FIRED"), Component.literal("steps"));
					helper.assertValueEqual(report.fired(), List.of(GAZE, DASH), Component.literal("fired"));
					helper.assertTrue(CooldownService.ready(p, STONE_SKIN), "no cooldown for the refusal");
					helper.assertValueEqual(report.line(), "[Наследие] Камень не отзывается. · Взор" + STUB + " · Рывок" + STUB,
						Component.literal("line"));
				} finally {
					forget(p);
				}
			}, "iron_heart", "night_hag", "storm_petrel");
		} finally {
			PowerEffects.register(STONE_SKIN, previous);
		}
		helper.assertTrue(PowerEffects.isStub(STONE_SKIN), "the stub is back");
		helper.succeed();
	}

	/**
	 * What the player receives for Z: one action bar packet with every action bar notice and remainder joined by « · »,
	 * and a chat notice as a chat line of its own (Рывок given an effect that answers in chat, put back in the same step).
	 */
	@GameTest
	public void zMergedLine(GameTestHelper helper) {
		TestUtil.Connected connected = TestUtil.connect(helper);
		PowerEffect chatty = ctx -> EffectResult.success(Notice.chat(Component.literal("Рывок унёс вас вперёд.")));
		PowerEffect previous = PowerEffects.register(DASH, chatty);
		try {
			TestUtil.withMasters(helper, () -> {
				ServerPlayer p = connected.player();
				p.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", p.nameAndId()));
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId()));
				p.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", p.nameAndId()));
				ItemStack chest = p.getItemBySlot(EquipmentSlot.CHEST);
				CooldownService.start(PowerContext.of(p, chest, Powers.grant(chest, STONE_SKIN).orElseThrow()));
				connected.sent();
				DispatchReport report = press(helper, p, PowerKey.Z);
				List<Object> sent = connected.sent();
				helper.assertValueEqual(overlays(sent), List.of("[Наследие] Каменная кожа: 1 мин 30 с · Взор" + STUB),
					Component.literal("one action bar line"));
				helper.assertValueEqual(chats(sent), List.of("[Наследие] Рывок унёс вас вперёд."), Component.literal("the chat notice apart"));
				helper.assertValueEqual(report.fired(), List.of(GAZE, DASH), Component.literal("fired"));
				CooldownService.resetAll(p);
			}, "iron_heart", "night_hag", "storm_petrel");
		} finally {
			PowerEffects.register(DASH, previous);
			connected.leave();
		}
		helper.assertTrue(PowerEffects.isStub(DASH), "the stub is back");
		helper.succeed();
	}

	/**
	 * Z with nothing to report: no armor with a power -> «%s: на вас нет брони...» with the Z keybind as the argument (the
	 * client shows the bound key; the server never flattens it); a remembered refusal comes first: a piece below its
	 * stage, a stranger's piece.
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
				List<ClientboundSystemChatPacket> lines = TestUtil.Connected.only(connected.sent(), ClientboundSystemChatPacket.class);
				helper.assertValueEqual(lines.size(), 1, Component.literal("one packet"));
				helper.assertTrue(lines.getFirst().overlay(), "action bar");
				Component hintPart = part(lines.getFirst().content(), Texts.NO_ARMOR);
				helper.assertTrue(hintPart != null, "the hint: " + lines.getFirst().content());
				TranslatableContents hint = (TranslatableContents) hintPart.getContents();
				helper.assertTrue(hint.getArgs()[0] instanceof Component key && key.getContents() instanceof KeybindContents keybind
					&& keybind.getName().equals(MasterDef.KEY_Z), "the Z keybind argument: " + hint);

				// Железное Сердце at stage 1: Каменная кожа needs 2, which is said instead of the hint
				p.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", p.nameAndId()));
				MasterService.setStage(server, TestUtil.id("iron_heart"), 1);
				DispatchReport stage = press(helper, p, PowerKey.Z);
				helper.assertValueEqual(steps(stage), List.of("stone_skin STAGE"), Component.literal("stage steps"));
				helper.assertValueEqual(overlays(connected.sent()), List.of("[Наследие] Железное Сердце: вещь ещё не пробудилась для этой силы."),
					Component.literal("stage notice"));

				// A stranger's Ночница: silent in the walk, said at the end
				p.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", TestUtil.player()));
				DispatchReport denied = press(helper, p, PowerKey.Z);
				helper.assertValueEqual(steps(denied), List.of("gaze DENIED"), Component.literal("deny steps"));
				helper.assertValueEqual(overlays(connected.sent()), List.of("[Наследие] Ночница не признаёт вас: нужен допуск."),
					Component.literal("deny notice"));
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
		PowerEffect previous = PowerEffects.register(FRENZY, picky);
		try {
			TestUtil.withMasters(helper, () -> {
				FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
				try {
					ItemStack pick = TestUtil.master(helper, "great_serpent", p.nameAndId());
					p.setItemSlot(EquipmentSlot.MAINHAND, pick);
					CooldownService.start(PowerContext.of(p, pick, Powers.grant(pick, FRENZY).orElseThrow()));
					DispatchReport refused = press(helper, p, PowerKey.X);
					helper.assertValueEqual(steps(refused), List.of("frenzy REFUSED"), Component.literal("refused first"));
					helper.assertValueEqual(refused.line(), "[Наследие] Здесь нечего добывать.", Component.literal("precheck notice"));
					helper.assertValueEqual(CooldownService.remainingTicks(p, FRENZY), 2400, Component.literal("cooldown untouched"));
					refuse[0] = false;
					helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("frenzy ON_COOLDOWN"), Component.literal("then the cooldown"));
				} finally {
					forget(p);
				}
			}, "great_serpent");
		} finally {
			PowerEffects.register(FRENZY, previous);
		}
		helper.assertTrue(PowerEffects.isStub(FRENZY), "the stub is back");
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
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SPECTATOR);
			p.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", p.nameAndId()));
			helper.assertTrue(KeyPressHandler.handle(p, PowerKey.X) == null, "a spectator is ignored");
			helper.assertTrue(KeyPressHandler.handle(p, PowerKey.Z) == null, "also on Z");
			helper.assertValueEqual(VeldarAttachments.runtime(p).pressesAccepted(), 0, Component.literal("nothing accepted"));
			helper.assertTrue(Toggles.state(p, STORM_STRIDE), "nothing toggled");
			p.setGameMode(GameType.SURVIVAL);
			helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("storm_stride FIRED"), Component.literal("in survival"));
			helper.assertFalse(Toggles.state(p, STORM_STRIDE), "toggled");

			p.setHealth(0F);
			helper.assertTrue(KeyPressHandler.handle(p, PowerKey.X) == null, "a dead player is ignored");
			helper.assertValueEqual(VeldarAttachments.runtime(p).pressesAccepted(), 1, Component.literal("one accepted"));
			helper.assertFalse(Toggles.state(p, STORM_STRIDE), "still off");
		}, "storm_petrel");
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
				press(helper, a, PowerKey.X);
				List<Object> first = admin.sent();
				String name = a.getPlainTextName();
				helper.assertValueEqual(overlays(first), List.of("[Наследие] Полоз не признаёт вас: нужен допуск."), Component.literal("deny"));
				helper.assertValueEqual(chats(first), List.of("[Наследие] Допустить себя: /veldar allow great_serpent " + name
					+ ", ко всем сразу: /veldar allow all " + name), Component.literal("hint"));
				// A click puts each command into the chat box, and both are commands of the tree (A61)
				Component hint = TestUtil.Connected.only(first, ClientboundSystemChatPacket.class).stream().filter(packet -> !packet.overlay())
					.findFirst().orElseThrow().content();
				List<String> clicks = TestUtil.clickCommands(hint);
				helper.assertValueEqual(clicks, List.of("/veldar allow great_serpent " + name, "/veldar allow all " + name),
					Component.literal("hint clicks"));
				for (String click : clicks) helper.assertTrue(TestUtil.parses(server, server.createCommandSourceStack(), click), click + " parses");
				press(helper, a, PowerKey.X);
				List<Object> second = admin.sent();
				helper.assertValueEqual(overlays(second), List.of("[Наследие] Полоз не признаёт вас: нужен допуск."), Component.literal("deny again"));
				helper.assertValueEqual(chats(second), List.of(), Component.literal("no second hint within ten seconds"));

				ServerPlayer b = other.player();
				b.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.framed(helper, Items.DIAMOND_SWORD, TestUtil.player()));
				other.sent();
				press(helper, b, PowerKey.X);
				List<Object> plain = other.sent();
				helper.assertTrue(overlays(plain).size() == 1 && overlays(plain).getFirst().endsWith("не признаёт вас: нужен допуск."),
					"deny for a player artifact: " + overlays(plain));
				helper.assertValueEqual(chats(plain), List.of(), Component.literal("no hint for a player"));
				TestUtil.op(server, b.nameAndId(), LevelBasedPermissionSet.GAMEMASTER);
				press(helper, b, PowerKey.X);
				helper.assertValueEqual(chats(other.sent()), List.of("[Наследие] Допустить себя: /veldar allow hand " + b.getPlainTextName()),
					Component.literal("hand hint"));
			}, "great_serpent");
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

	// Toggles persist (D10): Поступь бури switched off stays off on the respawned player (copyOnDeath)
	@GameTest
	@SuppressWarnings("removal") // the mock player is the only ServerPlayer that PlayerList.respawn accepts here
	public void toggleState(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withMasters(helper, () -> {
			ServerPlayer player = helper.makeMockServerPlayerInLevel();
			ServerPlayer fresh = null;
			try {
				player.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", player.nameAndId()));
				helper.assertValueEqual(steps(press(helper, player, PowerKey.X)), List.of("storm_stride FIRED"), Component.literal("flip"));
				helper.assertValueEqual(VeldarAttachments.toggles(player).states(), Map.of(STORM_STRIDE, false), Component.literal("stored off"));
				fresh = server.getPlayerList().respawn(player, false, Entity.RemovalReason.KILLED);
				helper.assertTrue(fresh != player, "a new player entity");
				helper.assertFalse(Toggles.state(fresh, STORM_STRIDE), "still off after the respawn");
				helper.assertTrue(Toggles.state(fresh, NIGHT_SIGHT), "the other toggle stays on");
			} finally {
				ServerPlayer listed = fresh != null ? fresh : player;
				listed.getInventory().clearContent();
				server.getPlayerList().remove(listed);
			}
		}, "storm_petrel");
		helper.succeed();
	}

	/**
	 * The §6.3 quirk kept from Skript: with Ночное зрение off, empty-hand X near a block always goes to Прыть of an
	 * allowed Звездопад (on cooldown too), so the helmet cannot be woken there; into open air it can.
	 */
	@GameTest(skyAccess = true)
	public void nightSightBlockedNearBlocks(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				standOnStone(helper, p);
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId()));
				p.setItemSlot(EquipmentSlot.FEET, TestUtil.master(helper, "starfall", p.nameAndId()));
				Toggles.set(p, NIGHT_SIGHT, false);
				look(p, 90F);
				helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("swift_step FIRED"), Component.literal("near a block"));
				helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("swift_step ON_COOLDOWN"), Component.literal("cooling down"));
				helper.assertFalse(Toggles.state(p, NIGHT_SIGHT), "night sight stays off");
				look(p, -90F);
				helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("swift_step SKIPPED", "night_sight FIRED"),
					Component.literal("open air"));
				helper.assertTrue(Toggles.state(p, NIGHT_SIGHT), "woken in open air");
			} finally {
				forget(p);
			}
		}, "night_hag", "starfall");
		helper.succeed();
	}

	/**
	 * «Глядя на блок» needs the block's centre within 6 of the feet, not only a block in the 8-block crosshair: a wall 7
	 * blocks ahead is not near (Прыть skipped, Ночное зрение takes the press), one 5 blocks ahead is.
	 */
	@GameTest
	public void lookingAtBlockRange(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				Vec3 at = helper.absoluteVec(new Vec3(0.5, 1, 2.5));
				p.snapTo(at.x, at.y, at.z);
				turn(p, -90F);
				look(p, 0F);
				p.setItemSlot(EquipmentSlot.FEET, TestUtil.master(helper, "starfall", p.nameAndId()));
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId()));
				helper.setBlock(new BlockPos(7, 2, 2), Blocks.STONE);
				HitResult far = p.pick(PowerDispatcher.PICK_RANGE, 1F, false);
				helper.assertTrue(far instanceof BlockHitResult block && far.getType() == HitResult.Type.BLOCK
					&& block.getBlockPos().equals(helper.absolutePos(new BlockPos(7, 2, 2))), "the far block is in the crosshair: " + far);
				helper.assertFalse(PowerDispatcher.lookingAtBlock(p), "7 blocks from the feet is not near");
				helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("swift_step SKIPPED", "night_sight FIRED"),
					Component.literal("the far wall"));
				helper.setBlock(new BlockPos(5, 2, 2), Blocks.STONE);
				helper.assertTrue(PowerDispatcher.lookingAtBlock(p), "5 blocks is near");
				helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("swift_step FIRED"), Component.literal("the near wall"));
			} finally {
				forget(p);
			}
		}, "starfall", "night_hag");
		helper.succeed();
	}

	/**
	 * A blank master (the item without veldar:artifact) answers like a twin: held, X says it was never issued; worn, the
	 * press is silent in the walk and the blank notice comes where a twin's would.
	 */
	@GameTest
	public void blankLikeTwin(GameTestHelper helper) {
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(TestUtil.def("great_serpent").item()));
		DispatchReport held = press(helper, p, PowerKey.X);
		helper.assertValueEqual(steps(held), List.of(), Component.literal("no entries"));
		helper.assertValueEqual(held.line(), "[Наследие] Полоз молчит: эту вещь ещё не вручили.", Component.literal("held blank"));
		helper.assertTrue(CooldownService.ready(p, FRENZY), "no cooldown");

		p.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
		p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(TestUtil.def("iron_heart").item()));
		DispatchReport worn = press(helper, p, PowerKey.Z);
		helper.assertValueEqual(worn.line(), "[Наследие] Железное Сердце молчит: эту вещь ещё не вручили.", Component.literal("worn blank on Z"));
		// Железное Сердце has nothing on X: X stays silent; Ночница has
		helper.assertValueEqual(press(helper, p, PowerKey.X).line(), "", Component.literal("no X power on the blank chest"));
		p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(TestUtil.def("night_hag").item()));
		helper.assertValueEqual(press(helper, p, PowerKey.X).line(), "[Наследие] Ночница молчит: эту вещь ещё не вручили.",
			Component.literal("worn blank on X"));
		// Its Ночное зрение needs an empty hand: with a stick a twin would be skipped, so the blank is silent too
		p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.STICK));
		DispatchReport stick = press(helper, p, PowerKey.X);
		helper.assertTrue(stick.actionBar().isEmpty() && stick.chat().isEmpty(), "a blank whose condition fails is silent: " + stick);
		helper.succeed();
	}

	/**
	 * A worn blank takes the place in the loadout order its twin would: a blank Железное Сердце (Каменная кожа, priority
	 * 10) and a stranger's Ночница (Взор, 20) -> Z says the blank, not the deny remembered in the walk.
	 */
	@GameTest
	public void blankInLoadoutOrder(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(TestUtil.def("iron_heart").item()));
			p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", TestUtil.player()));
			DispatchReport report = press(helper, p, PowerKey.Z);
			helper.assertValueEqual(steps(report), List.of("gaze DENIED"), Component.literal("only the stranger's piece is walked"));
			helper.assertValueEqual(report.line(), "[Наследие] Железное Сердце молчит: эту вещь ещё не вручили.", Component.literal("the blank first"));
			// With the blank off, the remembered deny is said
			p.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
			helper.assertValueEqual(press(helper, p, PowerKey.Z).line(), "[Наследие] Ночница не признаёт вас: нужен допуск.", Component.literal("then the deny"));
		}, "night_hag");
		helper.succeed();
	}

	/**
	 * Only X and Z are dispatched: NONE, and a short key name the server does not know (it decodes to NONE), is rejected;
	 * a name longer than MAX_NAME fails the decode itself.
	 */
	@GameTest
	public void rejectsOtherKeys(GameTestHelper helper) {
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		helper.assertTrue(KeyPressHandler.handle(p, PowerKey.NONE) == null, "NONE rejected");
		helper.assertValueEqual(VeldarAttachments.runtime(p).pressesAccepted(), 0, Component.literal("not counted"));
		List<PowerKey> decoded = new ArrayList<>();
		for (String name : List.of("x", "z", "none", "h", "X", "")) {
			ByteBuf buf = Unpooled.buffer();
			ByteBufCodecs.stringUtf8(KeyPressPayload.MAX_NAME).encode(buf, name);
			decoded.add(KeyPressPayload.STREAM_CODEC.decode(buf).key());
			helper.assertFalse(buf.isReadable(), "read whole: " + name);
		}
		helper.assertValueEqual(decoded, List.of(PowerKey.X, PowerKey.Z, PowerKey.NONE, PowerKey.NONE, PowerKey.NONE, PowerKey.NONE),
			Component.literal("decoded keys"));
		helper.assertTrue(KeyPressHandler.handle(p, decoded.get(3)) == null, "an unknown key is rejected");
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
				ItemStack axe = TestUtil.master(helper, "windfall", p.nameAndId());
				p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", p.nameAndId()));
				LoadoutService.get(p);
				int builds = VeldarAttachments.runtime(p).loadoutBuilds();
				p.setItemSlot(EquipmentSlot.MAINHAND, axe);
				helper.assertFalse(LoadoutService.isDirty(p), "no event");
				DispatchReport report = press(helper, p, PowerKey.X);
				helper.assertValueEqual(steps(report), List.of("fell FIRED"), Component.literal("the axe's power"));
				helper.assertValueEqual(VeldarAttachments.runtime(p).loadoutBuilds(), builds + 1, Component.literal("rebuilt once"));
				helper.assertTrue(CooldownService.ready(p, FRENZY), "the old stack's power did not fire");
				helper.assertValueEqual(CooldownService.remainingTicks(p, FELL), 200, Component.literal("fell cooldown"));
				press(helper, p, PowerKey.X);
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
	 * press with a stick -> Раж, not the worn Буревестник; Ночница put on after a bare Z -> Взор.
	 */
	@GameTest
	public void gainedSlotRebuildsOnce(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				// Issued first: an issue is a registry mutation, which makes every loadout stale by itself
				ItemStack serpent = TestUtil.master(helper, "great_serpent", p.nameAndId());
				ItemStack helmet = TestUtil.master(helper, "night_hag", p.nameAndId());
				p.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", p.nameAndId()));
				p.getInventory().setItem(0, new ItemStack(Items.STICK));
				p.getInventory().setItem(1, serpent);
				p.getInventory().setSelectedSlot(0);
				LoadoutService.get(p);
				int builds = VeldarAttachments.runtime(p).loadoutBuilds();
				// What the server does for a hotbar scroll: the selection only
				p.getInventory().setSelectedSlot(1);
				helper.assertFalse(LoadoutService.isDirty(p), "no event");
				DispatchReport x = press(helper, p, PowerKey.X);
				helper.assertValueEqual(steps(x), List.of("frenzy FIRED"), Component.literal("the selected Полоз"));
				helper.assertTrue(Toggles.state(p, STORM_STRIDE), "the worn Буревестник untouched");
				helper.assertValueEqual(VeldarAttachments.runtime(p).loadoutBuilds(), builds + 1, Component.literal("rebuilt once"));

				p.getInventory().setSelectedSlot(0);
				LoadoutService.verified(p);
				int before = VeldarAttachments.runtime(p).loadoutBuilds();
				p.setItemSlot(EquipmentSlot.HEAD, helmet);
				helper.assertFalse(LoadoutService.isDirty(p), "no event for the helmet");
				DispatchReport z = press(helper, p, PowerKey.Z);
				helper.assertValueEqual(steps(z), List.of("gaze FIRED", "dash FIRED"), Component.literal("the helmet answers"));
				helper.assertValueEqual(VeldarAttachments.runtime(p).loadoutBuilds(), before + 1, Component.literal("rebuilt for the helmet"));
			} finally {
				forget(p);
			}
		}, "great_serpent", "night_hag", "storm_petrel");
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
