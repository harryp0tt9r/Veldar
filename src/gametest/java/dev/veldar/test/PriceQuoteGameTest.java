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

	@GameTest
	public void masterPowerRepeatsAndQuotesOnlyAnEtherRefusal(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> TestUtil.withStub(PATROL, () -> {
			FakePlayer player = ManaTestUtil.survivor(helper);
			try (Recorder recorder = new Recorder()) {
				player.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", player.nameAndId(), 1));
				ManaService.set(player, 900);
				// Even a timer left in the display or server store cannot gate this master power.
				var stack = player.getItemBySlot(EquipmentSlot.HEAD);
				var timed = new dev.veldar.power.PowerGrant(PATROL, dev.veldar.power.GrantSource.FUSION,
					PowerKey.X, 0, List.of(), 0, 400, java.util.Map.of());
				CooldownService.start(dev.veldar.power.PowerContext.of(player, stack, timed));
				helper.assertTrue(!CooldownService.ready(player, PATROL), "stale timer present");
				for (int remaining : new int[]{500, 100}) {
					helper.assertValueEqual(press(helper, player, PowerKey.X).outcome(PATROL).orElseThrow(),
						DispatchReport.Outcome.FIRED, "each accepted press applies immediately");
					helper.assertValueEqual(ManaService.centi(player), remaining, "one price per press");
				}
				helper.assertTrue(recorder.payloads().isEmpty(), "accepted presses need no price quote");
				helper.assertValueEqual(press(helper, player, PowerKey.X).outcome(PATROL).orElseThrow(),
					DispatchReport.Outcome.NO_MANA, "the next press refuses for Ether");
				helper.assertValueEqual(ManaService.centi(player), 100, "a refused press spends nothing");
				helper.assertValueEqual(recorder.payloads(), List.of(new PriceQuotePayload(400, PriceQuotePayload.REFUSED)),
					"the client receives the price of the refused press");
			} finally {
				ManaTestUtil.done(player);
			}
		}), "night_hag");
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
				helper.assertValueEqual(recorder.payloads(), List.of(new PriceQuotePayload(400, PriceQuotePayload.REFUSED)), Component.literal("its price"));
				recorder.quotes.clear();
				ManaService.set(p, 100);
				helper.assertValueEqual(press(helper, p, PowerKey.X).steps().getFirst().outcome().name(), "NO_MANA", Component.literal("short by price"));
				helper.assertValueEqual(recorder.payloads(), List.of(new PriceQuotePayload(400, PriceQuotePayload.REFUSED)), Component.literal("the same price"));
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
					helper.assertValueEqual(press(helper, p, PowerKey.X).steps().getFirst().outcome().name(), "FIRED", Component.literal("the repeat is also free"));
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
