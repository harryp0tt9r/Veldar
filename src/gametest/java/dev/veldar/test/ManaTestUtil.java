package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.ToLongFunction;

import com.mojang.authlib.GameProfile;

import io.netty.channel.embedded.EmbeddedChannel;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.players.NameAndId;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.TagValueInput;

import net.fabricmc.fabric.api.entity.FakePlayer;

import dev.veldar.cooldown.CooldownService;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.ManaSleep;
import dev.veldar.mana.ManaSync;
import dev.veldar.master.MasterService;
import dev.veldar.memory.MemoryDef;
import dev.veldar.memory.MemoryRules;
import dev.veldar.memory.MemoryService;
import dev.veldar.net.ManaPayload;

/**
 * What the Ether tests share: a rig that records every payload the server would send, with the tick it was sent at, and
 * runs the timings of ManaService on a clock the test moves by hand; players in survival that leave nothing behind; a
 * master with a memory tier; a relog. The rig is taken and given back inside one synchronous step, since the clock and
 * the sender are global.
 */
public final class ManaTestUtil {
	record Sent(long tick, ManaPayload payload) {
	}

	static final class Rig implements AutoCloseable {
		final List<Sent> sent = new ArrayList<>();
		long now = 100_000;
		private final BiConsumer<ServerPlayer, ManaPayload> previousSender;
		private final ToLongFunction<MinecraftServer> previousClock;

		Rig() {
			previousSender = ManaSync.setSender((player, payload) -> sent.add(new Sent(now, payload)));
			previousClock = ManaService.setClock(server -> now);
		}

		void advance(long ticks) {
			now += ticks;
		}

		// One second of the once-per-second pass: the clock moves 20 ticks, then the pass runs
		void second(ServerPlayer player) {
			advance(20);
			ManaService.pass(player);
		}

		List<ManaPayload> payloads() {
			return sent.stream().map(Sent::payload).toList();
		}

		void clear() {
			sent.clear();
		}

		@Override
		public void close() {
			ManaSync.setSender(previousSender);
			ManaService.setClock(previousClock);
		}
	}

	// A player in survival that is not in the player list; forget it with done
	static FakePlayer survivor(GameTestHelper helper) {
		return TestUtil.fakePlayer(helper, GameType.SURVIVAL);
	}

	// Everything the Ether remembers of a test player, and its cooldowns, gone
	static void done(ServerPlayer player) {
		ManaService.forget(player);
		ManaSleep.forget(player.getUUID());
		CooldownService.resetAll(player);
		player.getInventory().clearContent();
	}

	// Grants the powers of a worn master without adding that armor's reserve to the fixture.
	static ItemStack guestMaster(GameTestHelper helper, ServerPlayer guest, String path, int stage) {
		ItemStack stack = TestUtil.master(helper, path, TestUtil.player(), stage);
		MasterService.allow(helper.getLevel().getServer(), TestUtil.id(path), guest.nameAndId());
		return stack;
	}

	// A master of the registry at a stage whose primary memory counter sits exactly on a tier's threshold (tier 0: nothing)
	static ItemStack tiered(GameTestHelper helper, String path, NameAndId owner, int stage, int tier) {
		ItemStack stack = TestUtil.master(helper, path, owner, stage);
		MemoryDef def = MemoryRules.def(stack).orElseThrow();
		MemoryService.set(stack, def.counter(), def.threshold(tier));
		return stack;
	}

	/**
	 * The player leaves (saved) and a new entity with the same UUID joins through the player list, as a connection would;
	 * nothing the player's old runtime held is carried over but what the world saved.
	 */
	public static TestUtil.Connected relog(GameTestHelper helper, TestUtil.Connected old) {
		return relog(helper, old, false);
	}

	static TestUtil.Connected relogKeepingInventory(GameTestHelper helper, TestUtil.Connected old) {
		return relog(helper, old, true);
	}

	private static TestUtil.Connected relog(GameTestHelper helper, TestUtil.Connected old, boolean keepInventory) {
		MinecraftServer server = helper.getLevel().getServer();
		GameProfile profile = old.player().getGameProfile();
		if (keepInventory) server.getPlayerList().remove(old.player());
		else old.leave();
		CommonListenerCookie cookie = CommonListenerCookie.createInitial(profile, false);
		ServerPlayer fresh = new ServerPlayer(server, helper.getLevel(), profile, cookie.clientInformation());
		// The login code loads the saved data before the player is placed, as PlayerList.placeNewPlayer does not
		server.getPlayerList().loadPlayerData(new NameAndId(profile.id(), profile.name())).ifPresent(tag ->
			fresh.load(TagValueInput.create(ProblemReporter.DISCARDING, helper.getLevel().registryAccess(), tag)));
		Connection connection = new Connection(PacketFlow.SERVERBOUND);
		EmbeddedChannel channel = new EmbeddedChannel(connection);
		server.getPlayerList().placeNewPlayer(connection, fresh, cookie);
		return new TestUtil.Connected(fresh, channel);
	}
}
