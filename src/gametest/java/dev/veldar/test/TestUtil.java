package dev.veldar.test;

import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.UnaryOperator;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.ParseResults;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DynamicOps;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;

import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.Connection;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.FakePlayer;

import dev.veldar.Veldar;
import dev.veldar.artifact.ArtifactFactory;
import dev.veldar.artifact.Grant;
import dev.veldar.artifact.Notch;
import dev.veldar.data.HearthData;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.hearth.HearthService;
import dev.veldar.item.VeldarComponents;
import dev.veldar.master.MasterDef;
import dev.veldar.master.MasterService;
import dev.veldar.master.Masters;
import dev.veldar.power.GrantSource;
import dev.veldar.power.ManaClass;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerCondition;
import dev.veldar.power.PowerDef;
import dev.veldar.power.PowerEffects;
import dev.veldar.power.PowerGrant;
import dev.veldar.power.PowerKey;
import dev.veldar.power.table.PowerTable;
import dev.veldar.power.table.PowerTables;
import dev.veldar.upgrade.UpgradeTable;
import dev.veldar.upgrade.Upgrades;

/**
 * Test harness rules: every mock player is named test-mock-player, so distinct players are FakePlayers with random
 * profiles (or connect() players when the packets they get matter); mock players always report CREATIVE, so game-mode
 * cases use FakePlayers too.
 */
public final class TestUtil {
	static {
		// The shared record of the cues (CueLog) is listening before any test can make one
		CueLog.global();
	}

	private TestUtil() {
	}

	public static RegistryAccess regs(GameTestHelper helper) {
		return helper.getLevel().registryAccess();
	}

	// A player identity with a random UUID and a unique 12-character name
	public static NameAndId player() {
		return new NameAndId(UUID.randomUUID(), "vt" + HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextLong()).substring(0, 10));
	}

	public static FakePlayer fakePlayer(GameTestHelper helper, GameType mode) {
		NameAndId who = player();
		FakePlayer p = FakePlayer.get(helper.getLevel(), new GameProfile(who.id(), who.name()));
		p.setGameMode(mode);
		Vec3 at = helper.absoluteVec(new Vec3(2.5, 1, 2.5));
		p.snapTo(at.x, at.y, at.z);
		return p;
	}

	public static ItemStack framed(GameTestHelper helper, Item item, NameAndId owner) {
		ItemStack stack = new ItemStack(item);
		ArtifactFactory.Result result = ArtifactFactory.frame(stack, owner, Notch.day(helper.getLevel().getServer()));
		if (result != ArtifactFactory.Result.FRAMED) helper.fail("frame " + item + ": " + result);
		return stack;
	}

	public static ItemStack roundTripNbt(GameTestHelper helper, ItemStack stack) {
		DynamicOps<Tag> ops = regs(helper).createSerializationContext(NbtOps.INSTANCE);
		Tag tag = ItemStack.CODEC.encodeStart(ops, stack).getOrThrow();
		return ItemStack.CODEC.parse(ops, tag).getOrThrow();
	}

	public static ItemStack roundTripNet(GameTestHelper helper, ItemStack stack) {
		RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), regs(helper));
		ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, stack);
		return ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
	}

	public static <T> T nbtRoundTrip(GameTestHelper helper, Codec<T> codec, T value) {
		DynamicOps<Tag> ops = regs(helper).createSerializationContext(NbtOps.INSTANCE);
		return codec.parse(ops, codec.encodeStart(ops, value).getOrThrow()).getOrThrow();
	}

	public static <T> T streamRoundTrip(StreamCodec<ByteBuf, T> codec, T value) {
		ByteBuf buf = Unpooled.buffer();
		codec.encode(buf, value);
		T result = codec.decode(buf);
		if (buf.isReadable()) throw new IllegalStateException(buf.readableBytes() + " bytes left after decode");
		return result;
	}

	// The same artifact instance: equal stacks and equal veldar components
	public static boolean sameInstance(ItemStack a, ItemStack b) {
		return ItemStack.matches(a, b)
			&& Objects.equals(a.get(VeldarComponents.ARTIFACT), b.get(VeldarComponents.ARTIFACT))
			&& Objects.equals(a.get(VeldarComponents.MEMORY), b.get(VeldarComponents.MEMORY))
			&& Objects.equals(a.get(VeldarComponents.NOTCHES), b.get(VeldarComponents.NOTCHES));
	}

	public static void assertSame(GameTestHelper helper, ItemStack expected, ItemStack actual, String what) {
		helper.assertTrue(sameInstance(expected, actual), what + ": expected " + describe(expected) + ", got " + describe(actual));
	}

	public static String describe(ItemStack stack) {
		return stack + " " + stack.getComponentsPatch();
	}

	public static MasterRegistry registry(GameTestHelper helper) {
		return MasterRegistry.get(helper.getLevel().getServer());
	}

	public static MasterDef def(String path) {
		return Masters.byId(Veldar.id(path)).orElseThrow();
	}

	public static Identifier id(String path) {
		return Veldar.id(path);
	}

	/**
	 * Issues the master to owner through MasterService, replacing any earlier entry. Only inside withMasters: the
	 * registry is shared by every test, so a test mutates, asserts and restores it in one synchronous step.
	 */
	public static ItemStack master(GameTestHelper helper, String path, NameAndId owner) {
		return MasterService.reissue(helper.getLevel().getServer(), def(path), owner).stack();
	}

	// As master, at a given stage (the issued stage is 1 since 0.2.1; most powers of a test need 2 or 3)
	public static ItemStack master(GameTestHelper helper, String path, NameAndId owner, int stage) {
		return MasterService.reissue(helper.getLevel().getServer(), def(path), owner, stage).stack();
	}

	/**
	 * Runs body with the registry entries of the named masters saved before and put back after, also when an assertion
	 * fails (TestUtil.snapshot/restore of the design, in one step).
	 */
	public static void withMasters(GameTestHelper helper, Runnable body, String... paths) {
		MasterRegistry registry = registry(helper);
		Map<Identifier, Optional<MasterEntry>> saved = new LinkedHashMap<>();
		for (String path : paths) saved.put(Veldar.id(path), Optional.ofNullable(registry.entry(Veldar.id(path))));
		try {
			body.run();
		} finally {
			saved.forEach((id, entry) -> registry.restore(id, entry.orElse(null)));
		}
	}

	/**
	 * Runs body with the Hearth's point and keeper saved before and put back after, also when an assertion fails, then
	 * aims the online lodestars again: the Hearth data is shared by every test (R10), so a test mutates, asserts and
	 * restores it in one synchronous step.
	 */
	public static void withHearth(GameTestHelper helper, Runnable body) {
		MinecraftServer server = helper.getLevel().getServer();
		HearthData data = HearthData.get(server);
		Optional<GlobalPos> point = data.point();
		Optional<Grant> keeper = data.keeper();
		try {
			body.run();
		} finally {
			data.restore(point, keeper);
			HearthService.refreshPointers(server);
		}
	}

	// Operator at game-master level; one-argument op gives level 0 on the game test server
	public static void op(MinecraftServer server, NameAndId who, LevelBasedPermissionSet level) {
		server.getPlayerList().op(who, Optional.of(level), Optional.empty());
	}

	public static void deop(MinecraftServer server, NameAndId who) {
		server.getPlayerList().deop(who);
	}

	// Admin channel lines that mention this text, from the first index on
	public static List<String> adminLinesWith(List<String> recent, String text) {
		List<String> out = new ArrayList<>();
		for (String line : recent) {
			if (line.contains(text)) out.add(line);
		}
		return out;
	}

	public static List<ItemEntity> itemsNear(GameTestHelper helper, BlockPos relative, double radius) {
		Vec3 c = Vec3.atCenterOf(helper.absolutePos(relative));
		return helper.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(c, c).inflate(radius));
	}

	// What a command said back, and whether it succeeded (ran and returned more than 0)
	public record Reply(boolean succeeded, List<String> lines) {
	}

	public static Reply command(MinecraftServer server, CommandSourceStack source, String command) {
		return command(server, source, command, new ArrayList<>());
	}

	// As command, also collecting the components the command sent back (keybinds, click events)
	public static Reply command(MinecraftServer server, CommandSourceStack source, String command, List<Component> components) {
		List<String> lines = new ArrayList<>();
		boolean[] succeeded = {false};
		CommandSource sink = new CommandSource() {
			@Override
			public void sendSystemMessage(Component message) {
				lines.add(message.getString());
				components.add(message);
			}

			@Override
			public boolean acceptsSuccess() {
				return true;
			}

			@Override
			public boolean acceptsFailure() {
				return true;
			}

			@Override
			public boolean shouldInformAdmins() {
				return false;
			}
		};
		server.getCommands().performPrefixedCommand(source.withSource(sink).withCallback((ok, result) -> succeeded[0] = ok && result > 0), command);
		return new Reply(succeeded[0], lines);
	}

	// Whether the command parses to its end in the server's tree, for this source, and ends on a node that runs
	public static boolean parses(MinecraftServer server, CommandSourceStack source, String command) {
		ParseResults<CommandSourceStack> parse = server.getCommands().getDispatcher().parse(Commands.trimOptionalPrefix(command), source);
		return parse.getExceptions().isEmpty() && !parse.getReader().canRead() && parse.getContext().getCommand() != null;
	}

	// The commands a click on the component puts into the chat box (ClickEvent.SuggestCommand), arguments included, in order
	public static List<String> clickCommands(Component component) {
		List<String> out = new ArrayList<>();
		collectClicks(component, out);
		return out;
	}

	private static void collectClicks(Component component, List<String> out) {
		if (component.getStyle().getClickEvent() instanceof ClickEvent.SuggestCommand(String command) && !out.contains(command)) out.add(command);
		if (component.getContents() instanceof TranslatableContents translatable) {
			for (Object arg : translatable.getArgs()) {
				if (arg instanceof Component part) collectClicks(part, out);
			}
		}
		for (Component sibling : component.getSiblings()) collectClicks(sibling, out);
	}

	// A profile known to the server's name cache, as GameProfileArgument resolves names (no lookup outside)
	public static NameAndId known(MinecraftServer server) {
		NameAndId who = player();
		server.services().nameToIdCache().add(who);
		return who;
	}

	/**
	 * A profile under a given name with a random UUID, known to the name cache: replies that name players read as the
	 * user's examples («Аня», «Боря»). The cache keeps the last profile of a name, so resolve it in the same step.
	 */
	public static NameAndId known(MinecraftServer server, String name) {
		NameAndId who = new NameAndId(UUID.randomUUID(), name);
		server.services().nameToIdCache().add(who);
		return who;
	}

	/**
	 * A distinct player in the player list over an in-memory channel, placed in the test area, so what the server sends
	 * it can be read back. Leave it in the same step (leave), also when an assertion fails.
	 */
	public record Connected(ServerPlayer player, EmbeddedChannel channel) {
		// What was sent to the player since the last call: packets, and the channel's own setup messages
		public List<Object> sent() {
			channel.flushOutbound();
			List<Object> out = new ArrayList<>();
			for (Object message = channel.readOutbound(); message != null; message = channel.readOutbound()) out.add(message);
			return out;
		}

		public static <T> List<T> only(List<Object> sent, Class<T> type) {
			return sent.stream().filter(type::isInstance).map(type::cast).toList();
		}

		public void leave() {
			player.getInventory().clearContent();
			ObeliskTestUtil.dispose(player.level().getServer(), player);
			player.level().getServer().getPlayerList().remove(player);
		}
	}

	public static Connected connect(GameTestHelper helper) {
		return connect(helper, player().name());
	}

	// As connect, under a given name (online targets are still addressed by UUID in commands)
	public static Connected connect(GameTestHelper helper, String name) {
		MinecraftServer server = helper.getLevel().getServer();
		NameAndId who = new NameAndId(UUID.randomUUID(), name);
		GameProfile profile = new GameProfile(who.id(), who.name());
		CommonListenerCookie cookie = CommonListenerCookie.createInitial(profile, false);
		ServerPlayer player = new ServerPlayer(server, helper.getLevel(), profile, cookie.clientInformation());
		Connection connection = new Connection(PacketFlow.SERVERBOUND);
		EmbeddedChannel channel = new EmbeddedChannel(connection);
		server.getPlayerList().placeNewPlayer(connection, player, cookie);
		Vec3 at = helper.absoluteVec(new Vec3(2.5, 1, 2.5));
		player.snapTo(at.x, at.y, at.z);
		// A death of this player is vanilla (no obelisk) unless a test opts in: ObeliskTestUtil.optIn
		ObeliskTestUtil.optOut(player);
		return new Connected(player, channel);
	}

	/**
	 * Runs body with the server's power table replaced by edit(current), the stubs and the loadouts following it, and the
	 * table put back as it was after, also when an assertion fails. The table is shared by every test, so a test mutates,
	 * asserts and restores it in one synchronous step.
	 */
	public static void withTable(UnaryOperator<PowerTable> edit, Runnable body) {
		PowerTable saved = PowerTables.server();
		try {
			PowerTable edited = PowerTables.publish(edit.apply(saved));
			PowerEffects.reconcile(edited);
			LoadoutService.invalidateAll();
			body.run();
		} finally {
			PowerTables.restore(saved);
			PowerEffects.reconcile(saved);
			LoadoutService.invalidateAll();
		}
	}

	public static void withUpgrades(UpgradeTable table, Runnable body) {
		UpgradeTable saved = Upgrades.table();
		try {
			Upgrades.restore(table);
			LoadoutService.invalidateAll();
			body.run();
		} finally {
			Upgrades.restore(saved);
			LoadoutService.invalidateAll();
		}
	}

	/** Runs a generic dispatcher test with the standard stub and restores the shipped effect afterwards. */
	public static void withStub(Identifier power, Runnable body) {
		var previous = PowerEffects.register(power, PowerEffects.STUB);
		try {
			body.run();
		} finally {
			PowerEffects.register(power, previous);
		}
	}

	/**
	 * Runs body on the server's table with every price taken off (no Ether, no class): the tests of the dispatcher's walk
	 * are about who fires and what is said, not about what it costs, and the Ether tests (ManaGameTest) use the shipped
	 * prices. Put back after, also when an assertion fails.
	 */
	public static void withFreePowers(Runnable body) {
		withTable(table -> {
			Map<Identifier, List<PowerGrant>> masters = new LinkedHashMap<>();
			table.masters().forEach((master, grants) -> masters.put(master, grants.stream().map(g -> new PowerGrant(g.power(), g.source(), g.key(),
				g.priority(), g.conditions(), g.minStage(), g.cooldownTicks(), g.params(), 0, Optional.empty(), g.requiresTuning())).toList()));
			return new PowerTable(table.defs(), masters, table.rules(), table.revision());
		}, body);
	}

	// The table with one power's default for a never-flipped toggle replaced
	public static PowerTable withDefaultOn(PowerTable base, String power, boolean on) {
		Map<Identifier, PowerDef> defs = new LinkedHashMap<>(base.defs());
		defs.put(Veldar.id(power), defs.get(Veldar.id(power)).withDefaultOn(on));
		return new PowerTable(defs, base.masters(), base.rules(), base.revision());
	}

	// The table with some params of one power replaced, the others kept
	public static PowerTable withParams(PowerTable base, String power, Map<String, Float> params) {
		Map<Identifier, PowerDef> defs = new LinkedHashMap<>(base.defs());
		PowerDef def = defs.get(Veldar.id(power));
		Map<String, Float> merged = new LinkedHashMap<>(def.params());
		merged.putAll(params);
		defs.put(def.id(), new PowerDef(def.id(), def.kind(), merged, def.property(), def.strength(), def.silentInCombat(), def.drip(), def.defaultOn(), def.skill()));
		return new PowerTable(defs, base.masters(), base.rules(), base.revision());
	}

	// The table with one master's grants replaced by edit(its grants)
	public static PowerTable withMasterGrants(PowerTable base, String master, UnaryOperator<List<PowerGrant>> edit) {
		Map<Identifier, List<PowerGrant>> masters = new LinkedHashMap<>(base.masters());
		masters.put(Veldar.id(master), edit.apply(base.masterGrants(Veldar.id(master))));
		return new PowerTable(base.defs(), masters, base.rules(), base.revision());
	}

	/**
	 * The grant the shipped axe had until it was switched off for play (0.2.13): the Подруб on H, stage 1, 160 ticks, 2 of the
	 * Ether, class work. The tests of the Подруб put it back by hand; the shipped table does not have it.
	 */
	public static final PowerGrant AXE_UNDERCUT = new PowerGrant(Veldar.id("undercut"), GrantSource.MASTER, PowerKey.H, 10, List.of(), 1, 160,
		Map.of(), 2, Optional.of(ManaClass.WORK));

	// The table with the Подруб on the axe again, in front of its other grants
	public static PowerTable withAxeUndercut(PowerTable base) {
		return withMasterGrants(base, "windfall", grants -> {
			if (grants.stream().anyMatch(g -> g.power().equals(AXE_UNDERCUT.power()))) return grants;
			List<PowerGrant> out = new ArrayList<>();
			out.add(AXE_UNDERCUT);
			out.addAll(grants);
			return out;
		});
	}

	/** Runs body on the server's table with the Подруб on the axe again; the table is put back after. */
	public static void withAxeUndercut(Runnable body) {
		withTable(TestUtil::withAxeUndercut, body);
	}

	// Every grant of the power in the server's table, over all masters
	public static List<PowerGrant> grantsOf(Identifier power) {
		return PowerTables.server().allGrants().stream().filter(g -> g.power().equals(power)).toList();
	}

	// A master grant of an existing power in the shape tests need it
	public static PowerGrant grant(String power, PowerKey key, int priority, int minStage, int cooldown, PowerCondition... conditions) {
		return new PowerGrant(Veldar.id(power), GrantSource.MASTER, key, priority, List.of(conditions), minStage, cooldown, Map.of());
	}

	/**
	 * The armor-X shapes of the 0.1 table, which the 0.2 data does not have, for the tests of the dispatcher's walk: a
	 * toggle on the helmet's X with an empty hand (atonement, priority 20), a toggle on the leggings' X (undercut,
	 * priority 30) and a conditional active on the boots' X (leap, priority 10, an empty hand and a block in the
	 * crosshair, stage 2, 800 ticks). The helmet, leggings and boots keep their other grants; their own X grants are gone.
	 * The sword has no X grant either (as in the 0.1 table), so a held Суховей leaves X to the armor.
	 */
	public static void withLegacyX(Runnable body) {
		withTable(table -> {
			// The 0.1 toggles read on until flipped (the shipped Подруб reads off since 0.2.4)
			table = withDefaultOn(table, "undercut", true);
			table = withMasterGrants(table, "night_hag", grants -> replace(grants, "patrol", grant("atonement", PowerKey.X, 20, 1, 0,
				PowerCondition.EMPTY_MAIN_HAND)));
			table = withMasterGrants(table, "storm_petrel", grants -> {
				List<PowerGrant> out = new ArrayList<>(grants);
				out.add(grant("undercut", PowerKey.X, 30, 1, 0));
				return out;
			});
			table = withMasterGrants(table, "dry_wind", grants -> grants.stream().filter(g -> g.key() != PowerKey.X).toList());
			return withMasterGrants(table, "starfall", grants -> replace(grants, "leap", grant("leap", PowerKey.X, 10, 2, 800,
				PowerCondition.EMPTY_MAIN_HAND, PowerCondition.LOOKING_AT_BLOCK)));
		}, body);
	}

	// The grants with the one of this power swapped for another
	public static List<PowerGrant> replace(List<PowerGrant> grants, String power, PowerGrant with) {
		List<PowerGrant> out = new ArrayList<>();
		for (PowerGrant grant : grants) out.add(grant.power().equals(Veldar.id(power)) ? with : grant);
		return out;
	}
}
