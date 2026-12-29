package dev.veldar.test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEventListener;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.GameType;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

import dev.veldar.Veldar;
import dev.veldar.client.ChillOverlay;
import dev.veldar.client.ClientMana;
import dev.veldar.client.ClientSigns;
import dev.veldar.client.ManaHud;
import dev.veldar.client.SignRow;
import dev.veldar.hud.HudConfig;
import dev.veldar.hud.HudRect;
import dev.veldar.mana.ManaService;
import dev.veldar.net.ManaPayload;
import dev.veldar.net.SignsPayload;
import dev.veldar.sign.Sign;

@SuppressWarnings("UnstableApiUsage")
public final class ChillClientGameTest implements FabricClientGameTest {
	private static final List<String> SHOTS = List.of("chill_035_warm", "chill_035_chill", "chill_035_frost", "chill_035_void",
		"chill_035_day", "chill_035_night", "chill_035_bed_warm", "chill_035_cold_six_signs_flask", "chill_035_vanilla_powder_snow");
	private static final Map<String, Path> SCREENSHOTS = new HashMap<>();

	@Override
	public void runTest(ClientGameTestContext context) {
		try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
			singleplayer.getConnection().waitForChunksRender();
			context.runOnClient(mc -> HudConfig.DEFAULT.with(HudConfig.Setting.DISPLAY, "always")
				.with(HudConfig.Setting.REDUCE_MOTION, "true").apply());
			singleplayer.getServer().runOnServer(server -> singleplayer.getConnection().getServerPlayer().setGameMode(GameType.SURVIVAL));
			pureChecks();
			zone(context, singleplayer, 5000, 5000, ManaRulesZones.WARM, (byte) 0, "chill_035_warm");
			zone(context, singleplayer, 1000, 5000, ManaRulesZones.CHILL, (byte) 0, "chill_035_chill");
			zone(context, singleplayer, 400, 5000, ManaRulesZones.FROST, (byte) 0, "chill_035_frost");
			zone(context, singleplayer, 50, 5000, ManaRulesZones.VOID, (byte) 0, "chill_035_void");
			singleplayer.getServer().runOnServer(server -> server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set 1000"));
			context.waitTicks(3);
			shot(context, "chill_035_day");
			singleplayer.getServer().runOnServer(server -> server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set 13000"));
			context.waitTicks(10);
			shot(context, "chill_035_night");
			zone(context, singleplayer, 400, 5000, ManaRulesZones.FROST, ManaPayload.FLAG_BED_WARM, "chill_035_bed_warm");
			sixSigns(context, singleplayer);
			vanillaPowderSnow(context, singleplayer);
			coldAudio(context, singleplayer);
			narrowAndHidden(context);
			checkScreenshots();
		} finally {
			ClientSigns.clear();
			HudConfig.DEFAULT.apply();
		}
		context.waitFor(mc -> mc.getConnection() == null, 20);
		context.waitTicks(4);
		context.runOnClient(mc -> {
			ClientMana.View voidMana = new ClientMana.View(50, 5000, 0, ManaRulesZones.VOID, (byte) 0);
			float base = ChillOverlay.alpha(voidMana, 0F, true);
			float expected = base * (0.85F + 0.15F * net.minecraft.util.Mth.sin((float) (Math.PI / 60.0)));
			check(Math.abs(ChillOverlay.alpha(voidMana, 0.5F, false) - expected) < 0.00001F,
				"disconnect resets the frost pulse and menu ticks do not advance it");
		});
	}

	private static void pureChecks() {
		check(ChillOverlay.TEXTURE.toString().equals("minecraft:textures/misc/powder_snow_outline.png"), "the exact vanilla outline texture is used");
		ClientMana.View chill = new ClientMana.View(1000, 5000, 0, (byte) 1, (byte) 0);
		ClientMana.View frost = new ClientMana.View(400, 5000, 0, (byte) 2, (byte) 0);
		ClientMana.View voidMana = new ClientMana.View(50, 5000, 0, (byte) 3, (byte) 0);
		check(ChillOverlay.alpha(chill, 0F, true) < ChillOverlay.alpha(frost, 0F, true), "frost is stronger than chill");
		check(ChillOverlay.alpha(frost, 0F, true) < ChillOverlay.alpha(voidMana, 0F, true), "void is stronger than frost");
		check(ChillOverlay.alpha(new ClientMana.View(50, 1000, 0, (byte) 3, (byte) 0), 0F, true) > 0F,
			"visual teaching remains at reserve <= 15");
		var withBelt = new ClientMana.View(50, 3000, 0, (byte) 3, ManaPayload.FLAG_BELT);
		var withoutBelt = new ClientMana.View(50, 1000, 0, (byte) 3, (byte) 0);
		check(ChillOverlay.alpha(withBelt, 0F, true) == ChillOverlay.alpha(withoutBelt, 0F, true),
			"a belt does not increase fog strength at the same personal reserve and cold zone");
		List<ClientSigns.Shown> masters = masters(6);
		List<ClientSigns.Shown> row = SignRow.withCold(masters, 2, false);
		check(row.size() == SignRow.MAX, "cold plus six masters still has six signs");
		check(row.getFirst().sign().id().equals(Veldar.id("frost")), "cold takes the first place");
		check(row.getLast().sign().id().equals(masters.get(4).sign().id()), "the last master sign is displaced");
		check(SignRow.withCold(masters, 2, true).size() == 6, "creative adds no cold sign");
		check(SignRow.layout(row, 480, 270, null).size() == 6, "the placed row has no seventh sign");
	}

	private static void zone(ClientGameTestContext context, TestSingleplayerContext singleplayer, int centi, int maxCenti,
			byte zone, byte flags, String name) {
		context.runOnClient(mc -> ManaHud.receive(new ManaPayload(centi, maxCenti, 0, zone, flags)));
		context.waitFor(mc -> ClientMana.get() != null && ClientMana.get().zone() == zone, 20);
		context.waitTicks(2);
		shot(context, name);
		check(context.computeOnClient(mc -> mc.player.getTicksFrozen() == 0), name + " does not set vanilla ticksFrozen");
	}

	private static void sixSigns(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		context.runOnClient(mc -> {
			ClientSigns.receive(new SignsPayload(masters(6).stream().map(ClientSigns.Shown::sign).toList()));
			ManaHud.receive(new ManaPayload(400, 5000, 0, (byte) 2, (byte) 0));
		});
		context.waitTicks(3);
		List<SignRow.Placed> placed = context.computeOnClient(mc -> SignRow.layout(
			SignRow.withCold(ClientSigns.get(), ClientMana.get().zone(), mc.player.isCreative()), 480, 270, null));
		check(placed.size() == 6 && placed.getFirst().shown().sign().id().equals(Veldar.id("frost")), "the visible cold row is capped at six");
		int before = ManaHud.draws();
		shot(context, "chill_035_cold_six_signs_flask");
		check(ManaHud.draws() > before, "the existing ManaHud flask is drawn beside the cold row");
	}

	private static void vanillaPowderSnow(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		context.runOnClient(mc -> {
			ClientSigns.clear();
			ManaHud.receive(new ManaPayload(5000, 5000, 0, (byte) 0, (byte) 0));
			mc.player.setTicksFrozen(mc.player.getTicksRequiredToFreeze());
		});
		context.waitTicks(3);
		check(context.computeOnClient(mc -> mc.player.getTicksFrozen() > 0), "vanilla powder-snow fixture has real freezing ticks");
		shot(context, "chill_035_vanilla_powder_snow");
		context.runOnClient(mc -> mc.player.setTicksFrozen(0));
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			check(player.getTicksFrozen() == 0, "the separate vanilla client fixture does not alter server freezing state");
		});
	}

	private static void coldAudio(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		// The real server must not replace the injected zones with a low-reserve reminder.
		singleplayer.getServer().runOnServer(server -> ManaService.fill(singleplayer.getConnection().getServerPlayer()));
		context.waitFor(mc -> ClientMana.get() != null && ClientMana.get().centi() == ClientMana.get().maxCenti(), 30);
		context.waitTicks(32);
		double master = context.computeOnClient(mc -> mc.options.getSoundSourceOptionInstance(SoundSource.MASTER).get());
		double ambient = context.computeOnClient(mc -> mc.options.getSoundSourceOptionInstance(SoundSource.AMBIENT).get());
		List<SoundInstance> beds = new ArrayList<>();
		List<SoundInstance> entries = new ArrayList<>();
		SoundEventListener listener = (sound, definition, range) -> {
			// The engine also notifies listeners periodically while the same loop plays.
			if (sound.getIdentifier().equals(Veldar.id("ether.critical")) && !beds.contains(sound)) beds.add(sound);
			if (sound.getIdentifier().equals(Veldar.id("ether.void_entry"))) entries.add(sound);
		};
		context.runOnClient(mc -> {
			mc.options.getSoundSourceOptionInstance(SoundSource.MASTER).set(1.0);
			mc.options.getSoundSourceOptionInstance(SoundSource.AMBIENT).set(1.0);
			mc.getSoundManager().addListener(listener);
			setEther(5000, ManaRulesZones.WARM);
		});
		try {
			context.waitTicks(4);
			check(context.computeOnClient(mc -> beds.isEmpty() && entries.isEmpty()), "warm Ether is silent");
			context.runOnClient(mc -> setEther(1499, ManaRulesZones.CHILL));
			context.waitFor(mc -> beds.size() == 1 && beds.getFirst().getVolume() > 0.18F, 30);
			float chillGain = context.computeOnClient(mc -> beds.getFirst().getVolume());
			context.runOnClient(mc -> setEther(440, ManaRulesZones.FROST));
			context.waitFor(mc -> beds.getFirst().getVolume() > chillGain + 0.09F, 30);
			check(context.computeOnClient(mc -> beds.size() == 1 && entries.isEmpty()), "frost deepens the bed before the void accent");
			context.runOnClient(mc -> setEther(72, ManaRulesZones.VOID));
			context.waitFor(mc -> entries.size() == 1 && beds.getFirst().getVolume() > 0.55F, 30);
			for (int i = 0; i < 4; i++) {
				context.runOnClient(mc -> setEther(105, ManaRulesZones.FROST));
				context.waitTicks(2);
				context.runOnClient(mc -> setEther(95, ManaRulesZones.VOID));
				context.waitTicks(2);
			}
			check(context.computeOnClient(mc -> beds.size() == 1 && entries.size() == 1 && mc.getSoundManager().isActive(beds.getFirst())),
				"rapid crossings reuse the bed and do not replay the void accent");
			context.runOnClient(mc -> setEther(440, ManaRulesZones.FROST));
			context.waitTicks(36);
			context.runOnClient(mc -> setEther(95, ManaRulesZones.VOID));
			context.waitFor(mc -> entries.size() == 2, 20);
			check(context.computeOnClient(mc -> beds.size() == 1), "a new void accent plays after a sustained recovery");

			context.runOnClient(mc -> setEther(5000, ManaRulesZones.WARM));
			context.waitFor(mc -> !mc.getSoundManager().isActive(beds.getFirst()), 70);
			context.waitTicks(34);
			context.runOnClient(mc -> {
				mc.options.getSoundSourceOptionInstance(SoundSource.AMBIENT).set(0.0);
				setEther(60, ManaRulesZones.VOID);
			});
			context.waitTicks(20);
			check(context.computeOnClient(mc -> beds.size() == 1 && entries.size() == 2), "muted ambience starts neither sound");
			context.runOnClient(mc -> mc.options.getSoundSourceOptionInstance(SoundSource.AMBIENT).set(1.0));
			context.waitFor(mc -> beds.size() == 2 && entries.size() == 3 && beds.getLast().getVolume() > 0.55F, 60);
			context.runOnClient(mc -> setEther(5000, ManaRulesZones.WARM));
			context.waitFor(mc -> !mc.getSoundManager().isActive(beds.getLast()), 70);
		} finally {
			context.runOnClient(mc -> {
				mc.getSoundManager().removeListener(listener);
				mc.options.getSoundSourceOptionInstance(SoundSource.MASTER).set(master);
				mc.options.getSoundSourceOptionInstance(SoundSource.AMBIENT).set(ambient);
			});
		}
	}

	private static void narrowAndHidden(ClientGameTestContext context) {
		int width = context.computeOnClient(mc -> mc.getWindow().getScreenWidth());
		int height = context.computeOnClient(mc -> mc.getWindow().getScreenHeight());
		HudConfig original = HudConfig.current();
		try {
			context.getInput().resizeWindow(640, 360);
			context.runOnClient(mc -> {
				HudConfig.DEFAULT.with(HudConfig.Setting.DISPLAY, "always").with(HudConfig.Setting.TEXT, "off")
					.with(HudConfig.Setting.CORNER, "bottom_left").with(HudConfig.Setting.OFFSET_X, "72").apply();
				ClientSigns.receive(new SignsPayload(masters(6).stream().map(ClientSigns.Shown::sign).toList()));
				setEther(430, ManaRulesZones.FROST);
			});
			context.waitTicks(3);
			check(context.computeOnClient(mc -> {
				int w = mc.getWindow().getGuiScaledWidth(), h = mc.getWindow().getGuiScaledHeight();
				var blocked = ManaHud.footprint(w, h);
				if (blocked == null || blocked.isEmpty()) return false;
				var visible = SignRow.withCold(ClientSigns.get(), ManaRulesZones.FROST, false);
				return SignRow.layout(visible, w, h, blocked).stream()
					.noneMatch(slot -> HudRect.meetsAny(blocked, slot.x(), slot.y(), 16, 16));
			}), "narrow signs avoid the flask");
			context.takeScreenshot("ether_compact_signs");
			context.runOnClient(mc -> mc.gui.hud.toggle());
			try {
				context.waitTicks(2);
				int before = context.computeOnClient(mc -> ManaHud.draws());
				context.takeScreenshot("ether_f1_hidden");
				check(context.computeOnClient(mc -> ManaHud.draws() == before), "F1 hides the flask");
			} finally {
				context.runOnClient(mc -> mc.gui.hud.toggle());
			}
		} finally {
			context.runOnClient(mc -> {
				original.apply();
				ClientSigns.clear();
			});
			context.getInput().resizeWindow(width, height);
		}
	}

	private static void setEther(int centi, byte zone) {
		ManaHud.receive(new ManaPayload(centi, 5000, 0, zone, (byte) 0));
	}

	private static List<ClientSigns.Shown> masters(int count) {
		List<ClientSigns.Shown> signs = new ArrayList<>();
		for (int i = 0; i < count; i++) signs.add(new ClientSigns.Shown(new Sign(Veldar.id("test_" + i), 0, 0, Sign.NO_NUMBER), 0));
		return signs;
	}

	private static void shot(ClientGameTestContext context, String name) {
		Path path = context.takeScreenshot(name);
		SCREENSHOTS.put(name, path);
		check(Files.isRegularFile(path) && size(path) > 0, "screenshot was automatically created: " + path);
	}

	private static void checkScreenshots() {
		for (String name : SHOTS) {
			Path path = SCREENSHOTS.get(name);
			check(path != null && Files.isRegularFile(path) && size(path) > 0, "required screenshot is present: " + name);
		}
	}

	private static long size(Path path) {
		try {
			return Files.size(path);
		} catch (java.io.IOException error) {
			throw new IllegalStateException(error);
		}
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}

	private static final class ManaRulesZones {
		private static final byte WARM = 0;
		private static final byte CHILL = 1;
		private static final byte FROST = 2;
		private static final byte VOID = 3;
	}
}
