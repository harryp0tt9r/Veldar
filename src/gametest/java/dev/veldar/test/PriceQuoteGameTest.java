package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.cooldown.CooldownService;
import dev.veldar.mana.ManaRules;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.PriceQuotes;
import dev.veldar.net.PriceQuotePayload;
import dev.veldar.power.DispatchReport;
import dev.veldar.power.KeyPressHandler;
import dev.veldar.power.PowerKey;
import dev.veldar.sign.SignIds;
import dev.veldar.sign.SignService;

/**
 * The price quote (0.2.5, docs/dev/MANA_CORE.md, «HUD: drop gauge», cost preview): the dispatcher tells the player's own client
 * the price of a power he pressed on cooldown (a quote that only shows the slice) or that the Ether refused (a quote that also
 * flashes the flask red: the Ether is short, or the remainder rule keeps it for another power). A press that works says nothing,
 * nor does a power that costs nothing, nor a refusal that is not about the price (a stage too low). The recorder takes the
 * sender of the quotes for one synchronous step.
 */
public class PriceQuoteGameTest {
	private static final Identifier BINDWEED = TestUtil.id("bindweed");
	private static final Identifier PATROL = TestUtil.id("patrol");

	private record Quote(ServerPlayer player, PriceQuotePayload payload) {
	}

	// Takes the sender of the quotes, gives it back on close
	private static final class Recorder implements AutoCloseable {
		final List<Quote> quotes = new ArrayList<>();
		private final BiConsumer<ServerPlayer, PriceQuotePayload> before = PriceQuotes.setSender((player, payload) -> quotes.add(new Quote(player, payload)));

		List<PriceQuotePayload> payloads() {
			return quotes.stream().map(Quote::payload).toList();
		}

		@Override
		public void close() {
			PriceQuotes.setSender(before);
		}
	}

	private static DispatchReport press(GameTestHelper helper, FakePlayer player, PowerKey key) {
		DispatchReport report = KeyPressHandler.handle(player, key);
		if (report == null) helper.fail("press of " + key + " was not dispatched");
		return report;
	}

	/**
	 * Вьюн (the Полоз pickaxe at stage 2, price 6): 3.99 of 10 is refused and the quote is 600, kind refused; at 6.00 the press
	 * runs an empty search without a quote. During its lock the next press uses the wait sign. Ordinary cooldowns still quote.
	 */
	@GameTest
	public void refusedPaymentsQuoteThePriceAndBindweedCooldownUsesItsSign(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			try (Recorder recorder = new Recorder()) {
				p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", p.nameAndId(), 2));
				ManaService.set(p, 399);
				helper.assertValueEqual(press(helper, p, PowerKey.X).steps().getFirst().outcome().name(), "REFUSED", Component.literal("the self-funded road refuses"));
				helper.assertValueEqual(recorder.payloads(), List.of(new PriceQuotePayload(600, PriceQuotePayload.REFUSED)),
					Component.literal("the Ether refused: the price, flagged refused"));
				helper.assertTrue(recorder.quotes.getFirst().player() == p, "to the one who pressed");

				recorder.quotes.clear();
				ManaService.set(p, 600);
				helper.assertValueEqual(press(helper, p, PowerKey.X).steps().getFirst().outcome().name(), "FIRED", Component.literal("it works"));
				helper.assertValueEqual(recorder.payloads(), List.of(), Component.literal("a press that works says nothing"));

				ManaService.set(p, 1000);
				helper.assertValueEqual(press(helper, p, PowerKey.X).steps().getFirst().outcome().name(), "ON_COOLDOWN", Component.literal("the lock runs"));
				helper.assertTrue(SignService.has(p, SignIds.BINDWEED_WAIT), "the lock shows the wait icon");
				helper.assertTrue(recorder.payloads().isEmpty(), "Bindweed on cooldown sends no quote");

				TestUtil.withStub(PATROL, () -> {
					p.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
					p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId(), 1));
					helper.assertValueEqual(press(helper, p, PowerKey.X).outcome(PATROL).orElseThrow(), DispatchReport.Outcome.FIRED,
						"a normal activation");
					helper.assertValueEqual(press(helper, p, PowerKey.X).outcome(PATROL).orElseThrow(), DispatchReport.Outcome.ON_COOLDOWN,
						"a normal cooldown");
					helper.assertValueEqual(recorder.payloads(), List.of(new PriceQuotePayload(200, PriceQuotePayload.COOLDOWN)),
						"the ordinary quote still shows the price without a refusal flash");
				});
			} finally {
				SignService.forget(p.getUUID());
				ManaTestUtil.done(p);
			}
		}, "great_serpent", "night_hag");
		helper.succeed();
	}

	/**
	 * The remainder rule is a refusal for the Ether too: the Обход (work, 2) at 13 of a reserve of 19 with the Калитка (12) to
	 * keep is refused and quotes 200 as refused; the one that is short by price says its own price.
	 */
	@GameTest
	public void theRemainderRuleQuotesToo(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			try (Recorder recorder = new Recorder()) {
				p.getInventory().setItem(20, ManaTestUtil.tiered(helper, "dry_wind", p.nameAndId(), 1, 3));
				helper.assertValueEqual(ManaRules.reserve(p), 19, Component.literal("reserve 19"));
				p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId(), 2));
				ManaService.set(p, 1300);
				helper.assertValueEqual(press(helper, p, PowerKey.X).steps().getFirst().outcome().name(), "REMAINDER", Component.literal("the rule"));
				helper.assertValueEqual(recorder.payloads(), List.of(new PriceQuotePayload(200, PriceQuotePayload.REFUSED)), Component.literal("its price"));
				recorder.quotes.clear();
				ManaService.set(p, 100);
				helper.assertValueEqual(press(helper, p, PowerKey.X).steps().getFirst().outcome().name(), "NO_MANA", Component.literal("short by price"));
				helper.assertValueEqual(recorder.payloads(), List.of(new PriceQuotePayload(200, PriceQuotePayload.REFUSED)), Component.literal("the same price"));
			} finally {
				ManaTestUtil.done(p);
			}
		}, "night_hag", "dry_wind");
		helper.succeed();
	}

	/** A power that costs nothing has no price to show, and a stage that is too low is no refusal of the price. */
	@GameTest
	public void freePowersAndOtherRefusalsSayNothing(GameTestHelper helper) {
		TestUtil.withStub(BINDWEED, () -> TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			try (Recorder recorder = new Recorder()) {
				// Stage 1: Вьюн is a stage 2 power
				p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", p.nameAndId(), 1));
				ManaService.set(p, 0);
				helper.assertValueEqual(press(helper, p, PowerKey.X).steps().getFirst().outcome().name(), "STAGE", Component.literal("a stage too low"));
				helper.assertValueEqual(recorder.payloads(), List.of(), Component.literal("no quote for it"));
				TestUtil.withFreePowers(() -> {
					p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", p.nameAndId(), 2));
					CooldownService.resetAll(p);
					helper.assertValueEqual(press(helper, p, PowerKey.X).steps().getFirst().outcome().name(), "FIRED", Component.literal("free, it works"));
					helper.assertValueEqual(press(helper, p, PowerKey.X).steps().getFirst().outcome().name(), "ON_COOLDOWN", Component.literal("free, cooling"));
				});
				helper.assertValueEqual(recorder.payloads(), List.of(), Component.literal("a free power has no price to quote"));
			} finally {
				ManaTestUtil.done(p);
			}
		}, "great_serpent"));
		helper.succeed();
	}

	// The quote on the wire: the price in a variable int and the kind in a byte
	@GameTest
	public void quoteSurvivesTheWire(GameTestHelper helper) {
		for (PriceQuotePayload payload : List.of(new PriceQuotePayload(1400, PriceQuotePayload.REFUSED),
				new PriceQuotePayload(25, PriceQuotePayload.REFUSED), new PriceQuotePayload(0, PriceQuotePayload.COOLDOWN),
				new PriceQuotePayload(12000, PriceQuotePayload.COOLDOWN))) {
			helper.assertValueEqual(TestUtil.streamRoundTrip(PriceQuotePayload.STREAM_CODEC, payload), payload, Component.literal("round trip"));
		}
		helper.succeed();
	}
}
