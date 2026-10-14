package dev.veldar.test;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Optional;

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;

import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.ArtifactFactory;
import dev.veldar.artifact.ArtifactMemory;
import dev.veldar.artifact.Artifacts;
import dev.veldar.artifact.Notch;
import dev.veldar.artifact.Notches;
import dev.veldar.item.VeldarComponents;
import dev.veldar.memory.MemoryCounter;

// Client game tests: `./gradlew runClientGameTest` (locally, and in CI under xvfb-run, see
// .github/workflows/build.yml). Screenshots: build/run/clientGameTest/screenshots/
@SuppressWarnings("UnstableApiUsage")
public class VeldarClientGameTest implements FabricClientGameTest {
	private static final int SWORD_SLOT = 0;
	private static final int PLAIN_SLOT = 1;
	private static final int HOTBAR_MENU_START = 36;
	private static final List<String> KEEPERS = List.of("Торвальд", "Ингрид", "Бьорн", "Сигрун");

	@Override
	public void runTest(ClientGameTestContext context) {
		TestWorldSave save;
		Components before;
		try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
			save = singleplayer.getWorldSave();
			singleplayer.getConnection().waitForChunksRender();
			context.takeScreenshot("veldar-world");
			before = framedSword(context, singleplayer);
		}

		// The framed sword is the same instance after the world is saved and opened again
		try (TestSingleplayerContext singleplayer = save.open()) {
			singleplayer.getConnection().waitForChunksRender();
			Components after = singleplayer.getServer().computeOnServer(server ->
				Components.of(singleplayer.getConnection().getServerPlayer().getInventory().getItem(SWORD_SLOT)));
			check(before.equals(after), "framed sword changed across reopen: " + before + " -> " + after);
		}
	}

	// 0.1.6: a held diamond sword framed in place, its tooltip with and without Shift, notches on a plain sword
	private static Components framedSword(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			player.getInventory().setItem(SWORD_SLOT, new ItemStack(Items.DIAMOND_SWORD));
			ItemStack plain = new ItemStack(Items.IRON_SWORD);
			plain.set(VeldarComponents.NOTCHES, Notches.EMPTY.add(new Notch(Notch.ISSUED, List.of("Сигрун"), 2, Optional.empty(), false)));
			player.getInventory().setItem(PLAIN_SLOT, plain);
			player.getInventory().setSelectedSlot(SWORD_SLOT);
		});
		context.waitFor(mc -> mc.player.getMainHandItem().is(Items.DIAMOND_SWORD)
			&& mc.player.getInventory().getItem(PLAIN_SLOT).has(VeldarComponents.NOTCHES));

		// Framed in place on the server: only the slot sync brings the components to the client
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			ItemStack held = player.getMainHandItem();
			ArtifactFactory.Result result = ArtifactFactory.frame(held, player.nameAndId(), Notch.day(server));
			check(result == ArtifactFactory.Result.FRAMED, "frame: " + result);
			held.set(VeldarComponents.MEMORY, ArtifactMemory.EMPTY.bump(MemoryCounter.KILLS, 51));
			for (int i = 0; i < KEEPERS.size(); i++) {
				Artifacts.addNotch(held, new Notch(Notch.ISSUED, List.of(KEEPERS.get(i)), i + 1, Optional.empty(), false));
			}
		});
		context.waitFor(mc -> Artifacts.notches(mc.player.getMainHandItem()).size() == 1 + KEEPERS.size()
			&& mc.player.getMainHandItem().has(VeldarComponents.MEMORY));

		String name = context.computeOnClient(mc -> mc.player.getGameProfile().name());
		List<String> lines = tooltip(context, SWORD_SLOT);
		expectLines(lines, "Артефакт", "Владелец: " + name, "Допуск: никто", "Гнёзда: пусто, пусто", "Память: 51 побеждённых",
			"Помнит первую победу.", "Зарубки:", " Вручена: Ингрид (день 2)", " Вручена: Сигрун (день 4)", "ещё 2: держите Shift");
		check(lines.stream().noneMatch(l -> l.contains("Оправлена")), "the oldest notches stay hidden without Shift: " + lines);
		List<String> plain = tooltip(context, PLAIN_SLOT);
		expectLines(plain, "Зарубки:", " Вручена: Сигрун (день 2)");
		check(!plain.contains("Артефакт"), "notches alone do not make an artifact: " + plain);

		context.getInput().pressKey(options -> options.keyInventory);
		context.waitForScreen(InventoryScreen.class);
		hover(context, SWORD_SLOT);
		context.takeScreenshot("tooltip_framed_sword");
		context.getInput().holdShift();
		context.waitTicks(2);
		List<String> shifted = tooltip(context, SWORD_SLOT);
		expectLines(shifted, " Оправлена для " + name + " (день 0)", " Вручена: Торвальд (день 1)");
		check(!shifted.contains("ещё 2: держите Shift"), "Shift shows every notch: " + shifted);
		context.takeScreenshot("tooltip_notches_shift");
		context.getInput().releaseShift();
		hover(context, PLAIN_SLOT);
		context.takeScreenshot("tooltip_notches_plain");
		context.setScreen(() -> null);

		Components snapshot = singleplayer.getServer().computeOnServer(server ->
			Components.of(singleplayer.getConnection().getServerPlayer().getInventory().getItem(SWORD_SLOT)));
		check(snapshot.artifact() != null && snapshot.memory() != null && snapshot.notches() != null, "server stack is framed: " + snapshot);
		return snapshot;
	}

	// Tooltip text of a hotbar stack, built on the client thread as the inventory screen builds it
	private static List<String> tooltip(ClientGameTestContext context, int hotbarSlot) {
		return context.computeOnClient(mc -> {
			ItemStack stack = mc.player.getInventory().getItem(hotbarSlot);
			List<String> lines = stack.getTooltipLines(Item.TooltipContext.of(mc.level), mc.player, TooltipFlag.NORMAL)
				.stream().map(Component::getString).toList();
			check(lines.stream().noneMatch(l -> l.contains("veldar.")), "untranslated key in " + lines);
			return lines;
		});
	}

	private static void hover(ClientGameTestContext context, int hotbarSlot) {
		double[] at = context.computeOnClient(mc -> {
			AbstractContainerScreen<?> screen = (AbstractContainerScreen<?>) mc.gui.screen();
			Slot slot = screen.getMenu().getSlot(HOTBAR_MENU_START + hotbarSlot);
			double scale = (double) mc.getWindow().getScreenWidth() / mc.getWindow().getGuiScaledWidth();
			return new double[] {
				(intField(screen, "leftPos") + slot.x + 8) * scale,
				(intField(screen, "topPos") + slot.y + 8) * scale};
		});
		context.getInput().setCursorPos(at[0], at[1]);
		context.waitTicks(2);
	}

	private static int intField(AbstractContainerScreen<?> screen, String name) {
		try {
			Field field = AbstractContainerScreen.class.getDeclaredField(name);
			field.setAccessible(true);
			return field.getInt(screen);
		} catch (ReflectiveOperationException e) {
			throw new AssertionError("no field " + name, e);
		}
	}

	private static void expectLines(List<String> lines, String... expected) {
		for (String line : expected) check(lines.contains(line), "tooltip lacks \"" + line + "\": " + lines);
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}

	private record Components(ArtifactData artifact, ArtifactMemory memory, Notches notches) {
		static Components of(ItemStack stack) {
			return new Components(stack.get(VeldarComponents.ARTIFACT), stack.get(VeldarComponents.MEMORY), stack.get(VeldarComponents.NOTCHES));
		}
	}
}
