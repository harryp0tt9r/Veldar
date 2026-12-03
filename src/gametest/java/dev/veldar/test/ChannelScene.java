package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import dev.veldar.artifact.Grant;
import dev.veldar.channel.Channel;
import dev.veldar.channel.ChannelService;
import dev.veldar.combat.CombatClock;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.data.HearthData;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.hearth.HearthService;
import dev.veldar.item.LodestarItem;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.mana.ManaService;
import dev.veldar.power.DispatchReport;
import dev.veldar.power.KeyPressHandler;
import dev.veldar.power.PowerKey;

/**
 * What the tests of «К огню» and the channel share (0.2.13): a real survival player of the player list (a FakePlayer
 * takes no damage, and a connected one is never ticked, so the scene plays the server's tick by hand with
 * ChannelService.tick) holding a genuine Путеводная Звезда of his own at stage 1 and a memory tier the test chooses (the
 * reserve is 10 + 3 per tier: with tier 3 the flask holds 19 and a refund that was paid twice shows, where at tier 0 the
 * flask would cut it), a lit Hearth with its block at the test's A with air over it, the Ether at exactly 10, and the combat
 * clock, the Hearth's data, the blocks and the registry entry saved. close ends a channel that is still running without a
 * word, puts everything back and everyone leaves. The Hearth, the registry and the combat clock are global, so a scene is
 * taken and given back inside one synchronous step.
 */
final class ChannelScene implements AutoCloseable {
	static final BlockPos A = new BlockPos(5, 1, 5);
	static final Identifier LODESTAR = TestUtil.id("lodestar");
	static final Identifier HEARTH_PATH = TestUtil.id("hearth_path");

	final GameTestHelper helper;
	final MinecraftServer server;
	final ServerLevel level;
	TestUtil.Connected connection;
	ServerPlayer player;
	final ItemStack star;
	// The Hearth's block, absolute, and where the traveller arrives
	final BlockPos hearth;
	final Vec3 arrival;
	final Vec3 start;
	// Everything the player was sent since the test last looked
	final List<Object> log = new ArrayList<>();
	private final MasterRegistry registry;
	private final Optional<MasterEntry> savedEntry;
	private final Optional<GlobalPos> savedPoint;
	private final Optional<Grant> savedKeeper;
	private final BlockState[] savedBlocks = new BlockState[3];
	private final Map<UUID, Long> combat = CombatClock.snapshot();
	private final List<TestUtil.Connected> others = new ArrayList<>();
	private boolean left;

	ChannelScene(GameTestHelper helper, int tier) {
		this.helper = helper;
		this.level = helper.getLevel();
		this.server = level.getServer();
		registry = TestUtil.registry(helper);
		savedEntry = Optional.ofNullable(registry.entry(LODESTAR));
		HearthData data = HearthData.get(server);
		savedPoint = data.point();
		savedKeeper = data.keeper();
		connection = TestUtil.connect(helper);
		player = connection.player();
		player.setGameMode(GameType.SURVIVAL);
		// A joined player takes no damage until its client reports the world loaded
		player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
		star = ManaTestUtil.tiered(helper, "lodestar", player.nameAndId(), 1, tier);
		player.setItemSlot(EquipmentSlot.MAINHAND, star);
		hearth = helper.absolutePos(A);
		for (int i = 0; i < 3; i++) savedBlocks[i] = level.getBlockState(hearth.above(i));
		level.setBlockAndUpdate(hearth, VeldarBlocks.LAST_HEARTH.defaultBlockState());
		level.setBlockAndUpdate(hearth.above(), Blocks.AIR.defaultBlockState());
		level.setBlockAndUpdate(hearth.above(2), Blocks.AIR.defaultBlockState());
		data.set(GlobalPos.of(level.dimension(), hearth), Grant.of(player));
		HearthService.refreshPointers(server);
		start = helper.absoluteVec(new Vec3(2.5, 1, 2.5));
		player.snapTo(start.x, start.y, start.z);
		arrival = new Vec3(hearth.getX() + 0.5, hearth.getY() + 1.0, hearth.getZ() + 0.5);
		CooldownService.resetAll(player);
		ManaService.set(player, 1000);
		CombatClock.clear(player);
		drain();
	}

	/** Another player of the player list in survival, loaded, standing where the Hearth's column can be seen. */
	TestUtil.Connected observer(double x, double y, double z) {
		TestUtil.Connected c = TestUtil.connect(helper);
		c.player().setGameMode(GameType.SURVIVAL);
		c.player().connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
		Vec3 at = helper.absoluteVec(new Vec3(x, y, z));
		c.player().snapTo(at.x, at.y, at.z);
		others.add(c);
		c.sent();
		return c;
	}

	int ether() {
		return ManaService.centi(player);
	}

	int cooldown() {
		return CooldownService.remainingTicks(player, HEARTH_PATH);
	}

	@Nullable Channel channel() {
		return ChannelService.of(player);
	}

	// A press of X through the handler the payload receiver calls
	DispatchReport pressX() {
		DispatchReport report = KeyPressHandler.handle(player, PowerKey.X);
		if (report == null) helper.fail("the press of X was not dispatched");
		return report;
	}

	/** The use key down with the star in the main hand: the item's own use, as the server calls it. */
	DispatchReport hold() {
		((LodestarItem) star.getItem()).use(level, player, InteractionHand.MAIN_HAND);
		DispatchReport report = VeldarAttachments.runtime(player).lastReport();
		if (report == null) helper.fail("the held key left no report");
		return report;
	}

	/** The player leaves the player list (his state saved) and is not there to leave again in close. */
	void leave() {
		connection.leave();
		left = true;
	}

	/** The player leaves and a new entity of his joins, as a connection would (the inventory is not carried: leaving clears it). */
	void relog() {
		connection = ManaTestUtil.relog(helper, connection);
		player = connection.player();
		player.setGameMode(GameType.SURVIVAL);
		player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
		drain();
	}

	/** n ticks of the channel, as the scheduler runs them for every channelling player. */
	void ticks(int n) {
		for (int i = 0; i < n; i++) ChannelService.tick(player);
	}

	/** Everything the player was sent since the last call. */
	List<Object> drain() {
		List<Object> sent = connection.sent();
		log.addAll(sent);
		return sent;
	}

	static List<String> overlays(List<Object> sent) {
		return TestUtil.Connected.only(sent, ClientboundSystemChatPacket.class).stream().filter(ClientboundSystemChatPacket::overlay)
			.map(packet -> packet.content().getString()).toList();
	}

	static List<ClientboundSoundPacket> sounds(List<Object> sent, String id) {
		return TestUtil.Connected.only(sent, ClientboundSoundPacket.class).stream()
			.filter(packet -> packet.getSound().value().location().toString().equals(id)).toList();
	}

	static List<ClientboundLevelParticlesPacket> particles(List<Object> sent) {
		return TestUtil.Connected.only(sent, ClientboundLevelParticlesPacket.class);
	}

	@Override
	public void close() {
		// A channel a test left running ends without a word and gives its price back, so the next one starts clean
		ChannelService.end(player, ChannelService.Reason.GONE, false);
		CooldownService.resetAll(player);
		ManaTestUtil.done(player);
		for (TestUtil.Connected c : others) {
			ManaTestUtil.done(c.player());
			c.leave();
		}
		if (!left) connection.leave();
		for (int i = 0; i < 3; i++) level.setBlockAndUpdate(hearth.above(i), savedBlocks[i]);
		HearthData.get(server).restore(savedPoint, savedKeeper);
		HearthService.refreshPointers(server);
		registry.restore(LODESTAR, savedEntry.orElse(null));
		CombatClock.restore(combat);
	}
}
