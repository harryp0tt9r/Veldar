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

import com.mojang.authlib.GameProfile;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DynamicOps;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;

import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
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
import dev.veldar.artifact.Notch;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.item.VeldarComponents;
import dev.veldar.master.MasterDef;
import dev.veldar.master.MasterService;
import dev.veldar.master.Masters;

/**
 * Test harness rules: every mock player is named test-mock-player, so distinct players are FakePlayers with random
 * profiles; mock players always report CREATIVE, so game-mode cases use FakePlayers too.
 */
public final class TestUtil {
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
}
