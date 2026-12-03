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
	private static final Identifier UNDERCUT = TestUtil.id("undercut");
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

	// X: the main hand first. Полоз in the hand and Ночница worn: Вьюн fires and starts its cooldown, the helmet is untouched
	@GameTest
	public void xMainHandFirst(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", p.nameAndId(), 2));
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId()));
				DispatchReport report = press(helper, p, PowerKey.X);
				helper.assertValueEqual(steps(report), List.of("bindweed FIRED"), Component.literal("steps"));
				helper.assertValueEqual(CooldownService.remainingTicks(p, BINDWEED), 160, Component.literal("bindweed cooldown"));
				helper.assertTrue(CooldownService.ready(p, PATROL), "the helmet's patrol untouched");
				helper.assertValueEqual(report.line(), "[Наследие] Вьюн" + STUB, Component.literal("line"));
				helper.assertValueEqual(VeldarAttachments.runtime(p).pressesAccepted(), 1, Component.literal("accepted"));
				helper.assertTrue(VeldarAttachments.runtime(p).lastReport() == report, "the report is kept");
			} finally {
				forget(p);
			}
		}, "great_serpent", "night_hag");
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
			helper.assertValueEqual(steps(report), List.of("undercut FIRED"), Component.literal("steps"));
			helper.assertFalse(Toggles.state(p, UNDERCUT), "toggled off");
			helper.assertValueEqual(report.line(), "[Наследие] Подруб: выключен", Component.literal("line"));
			helper.assertTrue(CooldownService.state(p.getUUID()).isEmpty(), "a toggle has no cooldown");
			helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("undercut FIRED"), Component.literal("again"));
			helper.assertTrue(Toggles.state(p, UNDERCUT), "toggled on again");
			helper.assertTrue(VeldarAttachments.toggles(p).states().isEmpty(), "on stores nothing");
		}, "dry_wind", "storm_petrel"));
		helper.succeed();
	}

	// A toggle as the player gets it: its line, and for the Подруб the stroke of the axe (0.2.11; the other toggles are silent)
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
				helper.assertValueEqual(overlays(off), List.of("[Наследие] Подруб: выключен"), Component.literal("off line"));
				helper.assertValueEqual(sounds(off), List.of("minecraft:item.axe.strip 0.7 1.0"), Component.literal("the axe strikes"));
				helper.assertValueEqual(chats(off), List.of(), Component.literal("no chat"));
				press(helper, p, PowerKey.X);
				List<Object> on = connected.sent();
				helper.assertValueEqual(overlays(on), List.of("[Наследие] Подруб: включён"), Component.literal("on line"));
				helper.assertValueEqual(sounds(on), List.of("minecraft:item.axe.strip 0.7 1.0"), Component.literal("and again"));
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
				helper.assertValueEqual(steps(noPower), List.of("undercut DENIED"), Component.literal("the worn piece refused silently"));
				helper.assertValueEqual(overlays(connected.sent()), List.of("[Наследие] Суховей: у вещи нет силы на эту клавишу."),
					Component.literal("no power notice"));
				// A plain item and nothing worn: silence
				p.setItemSlot(EquipmentSlot.LEGS, ItemStack.EMPTY);
				p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.STICK));
				press(helper, p, PowerKey.X);
				helper.assertValueEqual(overlays(connected.sent()), List.of(), Component.literal("silence"));
			}, "dry_wind", "storm_petrel"));
		} finally {
			connected.leave();
		}
		helper.succeed();
	}

	/**
	 * Armor X by priority (Skript KEY:23-37): empty hand looking at the floor -> the boots' active (leap); empty hand into
	 * open air -> the helmet's toggle (atonement); a stick in the hand -> the leggings' toggle (undercut).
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
				helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("leap SKIPPED", "atonement SKIPPED", "undercut FIRED"),
					Component.literal("stick"));
				helper.assertFalse(Toggles.state(p, UNDERCUT), "the leggings' toggle off");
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
			helper.assertValueEqual(steps(report), List.of("leap DENIED", "undercut FIRED"), Component.literal("steps"));
			helper.assertValueEqual(report.line(), "[Наследие] Подруб: выключен", Component.literal("only the toggle"));
			helper.assertValueEqual(report.chat(), List.of(), Component.literal("no chat"));
			helper.assertFalse(Toggles.state(p, UNDERCUT), "toggled off");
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
			helper.assertValueEqual(report.line(), "[Наследие] Полоз не признаёт вас: нужен допуск.", Component.literal("line"));
			helper.assertTrue(CooldownService.ready(p, BINDWEED), "no cooldown");
			helper.assertValueEqual(report.chat(), List.of(), Component.literal("no hint for a player"));
			helper.assertTrue(Toggles.state(p, UNDERCUT), "the armor was not reached");
		}, "great_serpent", "storm_petrel"));
		helper.succeed();
	}

	// A twin: silent but for its notice, no cooldown, and the press is used up: the worn Буревестник stays
	@GameTest
	public void xTwinRefused(GameTestHelper helper) {
		TestUtil.withLegacyX(() -> TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			ItemStack twin = TestUtil.master(helper, "great_serpent", p.nameAndId(), 2);
			TestUtil.master(helper, "great_serpent", p.nameAndId(), 2);
			p.setItemSlot(EquipmentSlot.MAINHAND, twin);
			p.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", p.nameAndId()));
			DispatchReport report = press(helper, p, PowerKey.X);
			helper.assertValueEqual(steps(report), List.of("bindweed TWIN"), Component.literal("steps"));
			helper.assertValueEqual(report.line(), "[Наследие] Полоз молчит: это двойник.", Component.literal("line"));
			helper.assertTrue(CooldownService.ready(p, BINDWEED), "no cooldown");
			helper.assertTrue(Toggles.state(p, UNDERCUT), "the armor was not reached");
		}, "great_serpent", "storm_petrel"));
		helper.succeed();
	}

	/**
	 * A held blank Полоз (its item from /give, no veldar:artifact) uses up X as the twin does: no entries walked, its
	 * notice, and the worn Буревестник stays on.
	 */
	@GameTest
	public void xHeldBlankLikeTwin(GameTestHelper helper) {
		TestUtil.withLegacyX(() -> TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(TestUtil.def("great_serpent").item()));
				p.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", p.nameAndId()));
				DispatchReport report = press(helper, p, PowerKey.X);
				helper.assertValueEqual(steps(report), List.of(), Component.literal("steps"));
				helper.assertValueEqual(report.line(), "[Наследие] Полоз молчит: эту вещь ещё не вручили.", Component.literal("line"));
				helper.assertValueEqual(report.chat(), List.of(), Component.literal("no chat"));
				helper.assertTrue(CooldownService.ready(p, BINDWEED), "no cooldown");
				helper.assertTrue(Toggles.state(p, UNDERCUT), "the armor was not reached");
				// With the hand empty the same press reaches the armor
				p.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
				helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("undercut FIRED"), Component.literal("empty hand"));
				helper.assertFalse(Toggles.state(p, UNDERCUT), "toggled off");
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
			helper.assertValueEqual(report.line(), "[Наследие] Полоз: вещь ещё не пробудилась для этой силы.", Component.literal("line"));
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
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", p.nameAndId(), 2));
				helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("bindweed FIRED"), Component.literal("first"));
				long end = CooldownService.state(p.getUUID()).endGameTime().get(BINDWEED);
				DispatchReport second = press(helper, p, PowerKey.X);
				helper.assertValueEqual(steps(second), List.of("bindweed ON_COOLDOWN"), Component.literal("second"));
				helper.assertValueEqual(second.line(), "[Наследие] Вьюн: 8 с", Component.literal("time left"));
				helper.assertValueEqual(CooldownService.state(p.getUUID()).endGameTime().get(BINDWEED), end, Component.literal("end unchanged"));
			} finally {
				forget(p);
			}
		}, "great_serpent");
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
				helper.assertValueEqual(report.line(), "[Наследие] Обход" + STUB, Component.literal("line"));
				helper.assertValueEqual(CooldownService.remainingTicks(p, PATROL), 400, Component.literal("the lock"));
				helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("patrol ON_COOLDOWN"), Component.literal("a second press"));
				CooldownService.resetAll(p);
				p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.STICK));
				DispatchReport stick = press(helper, p, PowerKey.X);
				helper.assertValueEqual(steps(stick), List.of("patrol SKIPPED"), Component.literal("a stick in the hand"));
				helper.assertTrue(stick.actionBar().isEmpty() && stick.chat().isEmpty(), "silent");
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
		TestUtil.withFreePowers(() -> TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				p.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", p.nameAndId(), 2));
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId(), 2));
				p.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", p.nameAndId(), 2));
				DispatchReport ready = press(helper, p, PowerKey.Z);
				helper.assertValueEqual(steps(ready), List.of("wicket FIRED", "bulwark FIRED"), Component.literal("all ready"));
				helper.assertTrue(CooldownService.ready(p, WAYMARKS), "waymarks untouched");
				helper.assertValueEqual(ready.line(), "[Наследие] Калитка" + STUB + " · Заслон" + STUB, Component.literal("two in one line"));

				CooldownService.resetAll(p);
				ItemStack helmet = p.getItemBySlot(EquipmentSlot.HEAD);
				CooldownService.start(PowerContext.of(p, helmet, Powers.grant(helmet, WICKET).orElseThrow()));
				DispatchReport cooling = press(helper, p, PowerKey.Z);
				helper.assertValueEqual(steps(cooling), List.of("wicket ON_COOLDOWN", "bulwark FIRED", "waymarks FIRED"), Component.literal("one cooling"));
				helper.assertValueEqual(cooling.fired(), List.of(BULWARK, WAYMARKS), Component.literal("fired"));
				helper.assertValueEqual(cooling.line(), "[Наследие] Калитка: 2 мин · Заслон" + STUB + " · Вешки" + STUB,
					Component.literal("time left in the line"));
			} finally {
				forget(p);
			}
		}, "iron_heart", "night_hag", "storm_petrel"));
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
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				p.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", p.nameAndId(), 2));
				p.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", TestUtil.player(), 2));
				DispatchReport fired = press(helper, p, PowerKey.Z);
				helper.assertValueEqual(steps(fired), List.of("bulwark FIRED", "waymarks DENIED"), Component.literal("steps"));
				helper.assertValueEqual(fired.line(), "[Наследие] Заслон" + STUB, Component.literal("the stranger's piece is silent"));
				helper.assertValueEqual(fired.chat(), List.of(), Component.literal("no chat"));

				CooldownService.resetAll(p);
				MasterService.setStage(server, TestUtil.id("iron_heart"), 1);
				DispatchReport refused = press(helper, p, PowerKey.Z);
				helper.assertValueEqual(steps(refused), List.of("bulwark STAGE", "waymarks DENIED"), Component.literal("both refused"));
				helper.assertValueEqual(refused.line(), "[Наследие] Железное Сердце: вещь ещё не пробудилась для этой силы.",
					Component.literal("the first refusal by priority"));
			} finally {
				forget(p);
			}
		}, "iron_heart", "storm_petrel");
		helper.succeed();
	}

	/**
	 * A precheck refusal does not count toward the two Z powers (FT-D13): Заслон refuses, Калитка and Вешки fire (the
	 * helmet is walked first, then the refusal), and the refusal's notice joins the line. The effect is put back in the
	 * same step.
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
		PowerEffect previous = PowerEffects.register(BULWARK, picky);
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
					helper.assertValueEqual(report.line(), "[Наследие] Калитка" + STUB + " · Камень не отзывается. · Вешки" + STUB,
						Component.literal("line"));
				} finally {
					forget(p);
				}
			}, "iron_heart", "night_hag", "storm_petrel"));
		} finally {
			PowerEffects.register(BULWARK, previous);
		}
		helper.assertTrue(PowerEffects.isStub(BULWARK), "the stub is back");
		helper.succeed();
	}

	/**
	 * What the player receives for Z: one action bar packet with every action bar notice and remainder joined by « · »,
	 * and a chat notice as a chat line of its own (Вешки given an effect that answers in chat, put back in the same step).
	 */
	@GameTest
	public void zMergedLine(GameTestHelper helper) {
		TestUtil.Connected connected = TestUtil.connect(helper);
		PowerEffect chatty = ctx -> EffectResult.success(Notice.chat(Component.literal("Вешки встали вдоль дороги.")));
		PowerEffect previous = PowerEffects.register(WAYMARKS, chatty);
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
				helper.assertValueEqual(overlays(sent), List.of("[Наследие] Калитка: 2 мин · Заслон" + STUB),
					Component.literal("one action bar line"));
				helper.assertValueEqual(chats(sent), List.of("[Наследие] Вешки встали вдоль дороги."), Component.literal("the chat notice apart"));
				helper.assertValueEqual(report.fired(), List.of(BULWARK, WAYMARKS), Component.literal("fired"));
				CooldownService.resetAll(p);
			}, "iron_heart", "night_hag", "storm_petrel"));
		} finally {
			PowerEffects.register(WAYMARKS, previous);
			connected.leave();
		}
		helper.assertTrue(PowerEffects.isStub(WAYMARKS), "the stub is back");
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

				// Железное Сердце at stage 1: Заслон needs 2, which is said instead of the hint
				p.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", p.nameAndId()));
				MasterService.setStage(server, TestUtil.id("iron_heart"), 1);
				DispatchReport stage = press(helper, p, PowerKey.Z);
				helper.assertValueEqual(steps(stage), List.of("bulwark STAGE"), Component.literal("stage steps"));
				helper.assertValueEqual(overlays(connected.sent()), List.of("[Наследие] Железное Сердце: вещь ещё не пробудилась для этой силы."),
					Component.literal("stage notice"));

				// A stranger's Ночница: silent in the walk, said at the end
				p.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", TestUtil.player()));
				DispatchReport denied = press(helper, p, PowerKey.Z);
				helper.assertValueEqual(steps(denied), List.of("wicket DENIED"), Component.literal("deny steps"));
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
					helper.assertValueEqual(refused.line(), "[Наследие] Здесь нечего добывать.", Component.literal("precheck notice"));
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
		helper.assertTrue(PowerEffects.isStub(BINDWEED), "the stub is back");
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
			helper.assertTrue(Toggles.state(p, UNDERCUT), "nothing toggled");
			p.setGameMode(GameType.SURVIVAL);
			helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("undercut FIRED"), Component.literal("in survival"));
			helper.assertFalse(Toggles.state(p, UNDERCUT), "toggled");

			p.setHealth(0F);
			helper.assertTrue(KeyPressHandler.handle(p, PowerKey.X) == null, "a dead player is ignored");
			helper.assertValueEqual(VeldarAttachments.runtime(p).pressesAccepted(), 1, Component.literal("one accepted"));
			helper.assertFalse(Toggles.state(p, UNDERCUT), "still off");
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

	// Toggles persist (D10): Подруб switched off stays off on the respawned player (copyOnDeath)
	@GameTest
	@SuppressWarnings("removal") // the mock player is the only ServerPlayer that PlayerList.respawn accepts here
	public void toggleState(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withLegacyX(() -> TestUtil.withMasters(helper, () -> {
			ServerPlayer player = helper.makeMockServerPlayerInLevel();
			ServerPlayer fresh = null;
			try {
				player.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", player.nameAndId()));
				helper.assertValueEqual(steps(press(helper, player, PowerKey.X)), List.of("undercut FIRED"), Component.literal("flip"));
				helper.assertValueEqual(VeldarAttachments.toggles(player).states(), Map.of(UNDERCUT, false), Component.literal("stored off"));
				fresh = server.getPlayerList().respawn(player, false, Entity.RemovalReason.KILLED);
				helper.assertTrue(fresh != player, "a new player entity");
				helper.assertFalse(Toggles.state(fresh, UNDERCUT), "still off after the respawn");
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
		helper.assertTrue(CooldownService.ready(p, BINDWEED), "no cooldown");

		p.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
		p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(TestUtil.def("iron_heart").item()));
		DispatchReport worn = press(helper, p, PowerKey.Z);
		helper.assertValueEqual(worn.line(), "[Наследие] Железное Сердце молчит: эту вещь ещё не вручили.", Component.literal("worn blank on Z"));
		// Железное Сердце has nothing on X: X stays silent; Ночница has
		helper.assertValueEqual(press(helper, p, PowerKey.X).line(), "", Component.literal("no X power on the blank chest"));
		p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(TestUtil.def("night_hag").item()));
		helper.assertValueEqual(press(helper, p, PowerKey.X).line(), "[Наследие] Ночница молчит: эту вещь ещё не вручили.",
			Component.literal("worn blank on X"));
		// Its Обход needs an empty hand: with a stick a twin would be skipped, so the blank is silent too
		p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.STICK));
		DispatchReport stick = press(helper, p, PowerKey.X);
		helper.assertTrue(stick.actionBar().isEmpty() && stick.chat().isEmpty(), "a blank whose condition fails is silent: " + stick);
		helper.succeed();
	}

	/**
	 * A worn blank takes the place in the loadout order its twin would: a blank Железное Сердце (Заслон, priority 20, the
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
			helper.assertValueEqual(report.line(), "[Наследие] Железное Сердце молчит: эту вещь ещё не вручили.", Component.literal("the blank first"));
			// With the blank off, the remembered deny is said
			p.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
			helper.assertValueEqual(press(helper, p, PowerKey.Z).line(), "[Наследие] Буревестник не признаёт вас: нужен допуск.", Component.literal("then the deny"));
			// A stranger's helmet comes before the chest in the loadout: its deny is first, the blank after it
			p.setItemSlot(EquipmentSlot.LEGS, ItemStack.EMPTY);
			p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(TestUtil.def("iron_heart").item()));
			p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", TestUtil.player(), 2));
			helper.assertValueEqual(press(helper, p, PowerKey.Z).line(), "[Наследие] Ночница не признаёт вас: нужен допуск.", Component.literal("the deny first"));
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
				helper.assertValueEqual(steps(report), List.of("smoke FIRED"), Component.literal("the axe's power"));
				helper.assertValueEqual(VeldarAttachments.runtime(p).loadoutBuilds(), builds + 1, Component.literal("rebuilt once"));
				helper.assertTrue(CooldownService.ready(p, BINDWEED), "the old stack's power did not fire");
				helper.assertValueEqual(CooldownService.remainingTicks(p, SMOKE), 300, Component.literal("smoke cooldown"));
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
		TestUtil.withFreePowers(() -> TestUtil.withLegacyX(() -> TestUtil.withMasters(helper, () -> {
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
				helper.assertTrue(Toggles.state(p, UNDERCUT), "the worn Буревестник untouched");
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
		}, "great_serpent", "night_hag", "storm_petrel")));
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
