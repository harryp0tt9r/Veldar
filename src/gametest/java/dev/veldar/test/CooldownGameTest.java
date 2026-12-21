package dev.veldar.test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.tree.CommandNode;

import io.netty.channel.embedded.EmbeddedChannel;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemCooldowns;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.TagValueOutput;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;

import dev.veldar.VeldarPermissions;
import dev.veldar.access.AccessResult;
import dev.veldar.access.AccessService;
import dev.veldar.artifact.ArtifactMemory;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.data.CooldownState;
import dev.veldar.data.PowerToggles;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.item.VeldarComponents;
import dev.veldar.master.MasterDef;
import dev.veldar.master.MasterService;
import dev.veldar.master.Masters;
import dev.veldar.memory.MemoryCounter;
import dev.veldar.memory.MemoryDef;
import dev.veldar.power.GrantSource;
import dev.veldar.artifact.Artifacts;
import dev.veldar.power.ManaClass;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerGrant;
import dev.veldar.power.PowerKey;
import dev.veldar.power.Powers;
import dev.veldar.power.table.PowerRules;
import dev.veldar.power.table.PowerTables;
import dev.veldar.text.Texts;

/**
 * Cooldowns (§5.4 with A57): kept in server memory by player UUID, one per power id, shown on a group no stack owns;
 * they survive respawn and relog, never reach the disk and end with the server.
 */
public class CooldownGameTest {
	private static final Identifier BINDWEED = TestUtil.id("bindweed");
	private static final Identifier ADDER = TestUtil.id("adder");
	private static final Identifier BULWARK = TestUtil.id("bulwark");

	private static PowerGrant grant(ItemStack stack, Identifier power) {
		return Powers.grant(stack, power).orElseThrow(() -> new AssertionError("no " + power + " on " + stack));
	}

	private static PowerContext ctx(ServerPlayer player, ItemStack stack, Identifier power) {
		return PowerContext.of(player, stack, timed(grant(stack, power)));
	}

	// The display copy: the power's group cools down in the player's vanilla ItemCooldowns
	private static boolean displayed(ServerPlayer player, Identifier power) {
		return player.getCooldowns().isOnCooldown(CooldownService.probe(power));
	}

	private static long now(GameTestHelper helper) {
		return helper.getLevel().getServer().overworld().getGameTime();
	}

	@GameTest
	public void startAndReady(GameTestHelper helper) {
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		ItemStack[] pick = new ItemStack[1];
		TestUtil.withMasters(helper, () -> pick[0] = TestUtil.master(helper, "great_serpent", p.nameAndId()), "great_serpent");
		helper.assertTrue(CooldownService.ready(p, BINDWEED), "ready before the start");
		long started = now(helper);
		helper.assertValueEqual(CooldownService.start(ctx(p, pick[0], BINDWEED)), 160, Component.literal("bindweed length"));
		helper.assertFalse(CooldownService.ready(p, BINDWEED), "not ready after the start");
		helper.assertValueEqual(CooldownService.remainingTicks(p, BINDWEED), 160, Component.literal("remaining at once"));
		helper.assertValueEqual(CooldownService.state(p.getUUID()).endGameTime(), Map.of(BINDWEED, started + 160), Component.literal("stored end"));
		helper.assertTrue(displayed(p, BINDWEED), "display group started");
		helper.assertValueEqual(p.getCooldowns().getCooldownPercent(CooldownService.probe(BINDWEED), 0F), 1F, Component.literal("full sweep"));
		helper.assertValueEqual(Texts.duration(CooldownService.remainingTicks(p, BINDWEED)).getString(), "8 с", Component.literal("remaining time"));

		// A three-tick grant of another power: ready again after it ran out, and the next write drops it
		PowerGrant shortGrant = new PowerGrant(ADDER, GrantSource.FUSION, grant(pick[0], BINDWEED).key(), 10, List.of(), 0, 3, Map.of());
		helper.assertValueEqual(CooldownService.start(PowerContext.of(p, pick[0], shortGrant)), 3, Component.literal("short length"));
		// A player with only the short one: once it ran out, the next write removes the player from the store
		FakePlayer brief = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		CooldownService.start(PowerContext.of(brief, new ItemStack(Items.STICK), shortGrant));
		helper.runAfterDelay(5, () -> {
			helper.assertTrue(CooldownService.snapshot().containsKey(brief.getUUID()), "the expired entry waits for a write");
			helper.assertValueEqual(CooldownService.resync(brief), 0, Component.literal("nothing left to show"));
			helper.assertFalse(CooldownService.snapshot().containsKey(brief.getUUID()), "no empty map left behind");
			long passed = now(helper) - started;
			helper.assertValueEqual(CooldownService.remainingTicks(p, BINDWEED), (int) (160 - passed), Component.literal("bindweed counts down"));
			helper.assertTrue(CooldownService.ready(p, ADDER), "the short one ran out");
			helper.assertValueEqual(CooldownService.state(p.getUUID()).endGameTime().keySet(), Set.of(BINDWEED, ADDER),
				Component.literal("expired entry kept until the next write"));
			CooldownService.start(ctx(p, pick[0], BINDWEED));
			helper.assertValueEqual(CooldownService.state(p.getUUID()).endGameTime().keySet(), Set.of(BINDWEED), Component.literal("pruned on write"));
			helper.assertValueEqual(CooldownService.remainingTicks(p, BINDWEED), 160, Component.literal("restarted"));
			CooldownService.resetAll(p);
			helper.succeed();
		});
	}

	@GameTest
	public void durationFormat(GameTestHelper helper) {
		Map<Integer, String> expected = Map.of(0, "0 с", 1, "1 с", 20, "1 с", 21, "2 с", 900, "45 с", 1200, "1 мин", 1800, "1 мин 30 с",
			2400, "2 мин", 3600, "3 мин", 1199, "1 мин");
		expected.forEach((ticks, text) -> helper.assertValueEqual(Texts.duration(ticks).getString(), text, Component.literal(ticks + " ticks")));
		// 59.05 seconds round up to a whole minute
		helper.assertValueEqual(Texts.duration(1181).getString(), "1 мин", Component.literal("1181 ticks"));
		helper.succeed();
	}

	@GameTest
	public void resetAllClearsEverything(GameTestHelper helper) {
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		TestUtil.withMasters(helper, () -> {
			ItemStack pick = TestUtil.master(helper, "great_serpent", p.nameAndId());
			ItemStack bow = TestUtil.master(helper, "snake_tongue", p.nameAndId());
			CooldownService.start(ctx(p, pick, BINDWEED));
			CooldownService.start(ctx(p, bow, ADDER));
			helper.assertValueEqual(CooldownService.state(p.getUUID()).endGameTime().size(), 2, Component.literal("two running"));
			CooldownService.resetAll(p);
			helper.assertTrue(CooldownService.ready(p, BINDWEED) && CooldownService.ready(p, ADDER), "both ready");
			helper.assertFalse(CooldownService.snapshot().containsKey(p.getUUID()), "the player left the store");
			helper.assertFalse(displayed(p, BINDWEED) || displayed(p, ADDER), "display groups removed");
		}, "great_serpent", "snake_tongue");
		helper.succeed();
	}

	// One cooldown per player and power id: two stacks of the same master share it; another player has none
	@GameTest
	public void sharedByPowerId(GameTestHelper helper) {
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		FakePlayer other = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		TestUtil.withMasters(helper, () -> {
			ItemStack older = TestUtil.master(helper, "great_serpent", p.nameAndId());
			ItemStack genuine = TestUtil.master(helper, "great_serpent", p.nameAndId());
			CooldownService.start(ctx(p, genuine, BINDWEED));
			long end = CooldownService.state(p.getUUID()).endGameTime().get(BINDWEED);
			CooldownService.start(ctx(p, older, BINDWEED));
			helper.assertValueEqual(CooldownService.state(p.getUUID()).endGameTime(), Map.of(BINDWEED, end), Component.literal("one entry, same end"));
			ItemCooldowns cooldowns = p.getCooldowns();
			helper.assertValueEqual(cooldowns.getCooldownGroup(CooldownService.probe(BINDWEED)), CooldownService.group(BINDWEED),
				Component.literal("the probe's group"));
			helper.assertValueEqual(CooldownService.group(BINDWEED), Identifier.fromNamespaceAndPath("veldar", "power/bindweed"), Component.literal("group id"));
			helper.assertFalse(cooldowns.isOnCooldown(genuine) || cooldowns.isOnCooldown(older), "no stack's own group");
			helper.assertTrue(CooldownService.ready(other, BINDWEED), "per player");
			CooldownService.resetAll(p);
		}, "great_serpent");
		helper.succeed();
	}

	// Memory tier 2 (and 3) shortens an event by a quarter, rounded up; tiers 0 and 1 keep the base; a work lock is never
	// cut; the floor is -40% (the numbers are the table's rules)
	@GameTest
	public void memoryTierShortens(GameTestHelper helper) {
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		Identifier bulwark = TestUtil.id("bulwark");
		TestUtil.withMasters(helper, () -> {
			ItemStack chest = TestUtil.master(helper, "iron_heart", p.nameAndId());
			MemoryDef memory = TestUtil.def("iron_heart").memory();
			int[][] rows = {{0, 3000}, {memory.t1(), 3000}, {memory.t2() - 1, 3000}, {memory.t2(), 2250}, {memory.t3(), 2250}};
			for (int[] row : rows) {
				chest.set(VeldarComponents.MEMORY, ArtifactMemory.EMPTY.set(MemoryCounter.HITS_TAKEN, row[0]));
				helper.assertValueEqual(CooldownService.duration(ctx(p, chest, bulwark)), row[1], Component.literal("bulwark at " + row[0] + " hits"));
			}
			// Another counter does not count
			chest.set(VeldarComponents.MEMORY, ArtifactMemory.EMPTY.set(MemoryCounter.KILLS, memory.t3()));
			helper.assertValueEqual(CooldownService.duration(ctx(p, chest, bulwark)), 3000, Component.literal("not the primary counter"));
			// Rounded up: 103 x 0.75 = 77.25 gives 78, where rounding to the nearest or down would give 77
			chest.set(VeldarComponents.MEMORY, ArtifactMemory.EMPTY.set(MemoryCounter.HITS_TAKEN, memory.t2()));
			PowerGrant odd = new PowerGrant(bulwark, GrantSource.FUSION, PowerKey.Z, 20, List.of(), 2, 103, Map.of(), 14, Optional.of(ManaClass.EVENT));
			helper.assertValueEqual(CooldownService.duration(PowerContext.of(p, chest, odd)), 78, Component.literal("ceil(0.75 x 103)"));
			helper.assertValueEqual(CooldownService.start(PowerContext.of(p, chest, odd)), 78, Component.literal("start uses the duration"));
			// The stored length follows: a short cooldown at tier 2
			helper.assertValueEqual(CooldownService.remainingTicks(p, bulwark), 78, Component.literal("stored remaining"));
			// The same length as a lock is not cut, whatever the tier
			PowerGrant lock = new PowerGrant(bulwark, GrantSource.FUSION, PowerKey.Z, 20, List.of(), 2, 103, Map.of(), 14, Optional.of(ManaClass.WORK));
			helper.assertValueEqual(CooldownService.duration(PowerContext.of(p, chest, lock)), 103, Component.literal("a lock at tier 2"));
			// Вьюн's own lock on a pickaxe at tier 2: its 160 ticks stay
			ItemStack pick = TestUtil.master(helper, "great_serpent", p.nameAndId());
			pick.set(VeldarComponents.MEMORY, ArtifactMemory.EMPTY.set(MemoryCounter.ORES_MINED, TestUtil.def("great_serpent").memory().t3()));
			helper.assertValueEqual(CooldownService.duration(ctx(p, pick, BINDWEED)), 160, Component.literal("bindweed is a lock"));
			PowerRules rules = PowerTables.server().rules();
			helper.assertValueEqual(rules.cooldownFloor(), 0.60, Component.literal("floor"));
			helper.assertValueEqual(rules.memoryFactor(), 0.75, Component.literal("memory factor"));
			helper.assertValueEqual(rules.memoryTier(), 2, Component.literal("memory tier"));
			CooldownService.resetAll(p);
		}, "iron_heart", "great_serpent");
		// A player artifact's group default memory: a framed sword at kills t2, a free power with a pause of its own
		ItemStack sword = TestUtil.framed(helper, Items.NETHERITE_SWORD, p.nameAndId());
		sword.set(VeldarComponents.MEMORY, ArtifactMemory.EMPTY.set(MemoryCounter.KILLS, 500));
		PowerGrant fusion = new PowerGrant(BINDWEED, GrantSource.FUSION, PowerKey.X, 10, List.of(), 0, 400, Map.of());
		helper.assertValueEqual(CooldownService.duration(PowerContext.of(p, sword, fusion)), 300, Component.literal("group default tier 2"));
		helper.succeed();
	}

	// A stack with a MEMORY component and no ArtifactData does not crash the duration: it answers with stage 0, the cut stands
	@GameTest
	public void memoryStackWithoutArtifactDataDoesNotCrash(GameTestHelper helper) {
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		ItemStack bare = new ItemStack(Items.NETHERITE_SWORD);
		bare.set(VeldarComponents.MEMORY, ArtifactMemory.EMPTY.set(MemoryCounter.KILLS, 500));
		helper.assertTrue(Artifacts.data(bare) == null, "no artifact data on the stack");
		PowerGrant grant = new PowerGrant(BINDWEED, GrantSource.FUSION, PowerKey.X, 10, List.of(), 0, 400, Map.of(), 14, Optional.of(ManaClass.EVENT));
		helper.assertValueEqual(CooldownService.duration(PowerContext.of(p, bare, grant)), 300, Component.literal("cut kept at stage 0"));
		helper.succeed();
	}

	/**
	 * 0.2.14: the memory cut belongs to stage 1. A chest an admin issued at stage 2 with the tier-2 memory gets the full 3000 at
	 * once; the stage is the registry's (a re-stage with no new stack changes the next start); a cooldown already running keeps
	 * the length it started with when the stage is raised.
	 */
	@GameTest
	public void memoryCutIsForStageOneOnly(GameTestHelper helper) {
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		Identifier bulwark = TestUtil.id("bulwark");
		TestUtil.withMasters(helper, () -> {
			int t2 = TestUtil.def("iron_heart").memory().t2();
			ItemStack chest = TestUtil.master(helper, "iron_heart", p.nameAndId(), 2);
			chest.set(VeldarComponents.MEMORY, ArtifactMemory.EMPTY.set(MemoryCounter.HITS_TAKEN, t2));
			helper.assertValueEqual(CooldownService.duration(ctx(p, chest, bulwark)), 3000, Component.literal("issued at stage 2: no cut at tier 2"));
			// Stage 1 in the registry: the cut, on the very same stack (the registry wins over the stack's snapshot)
			MasterService.setStage(helper.getLevel().getServer(), TestUtil.id("iron_heart"), 1);
			helper.assertValueEqual(CooldownService.duration(ctx(p, chest, bulwark)), 2250, Component.literal("re-staged to 1: the cut"));
			helper.assertValueEqual(CooldownService.start(ctx(p, chest, bulwark)), 2250, Component.literal("started at stage 1 with the cut"));
			// Raised to 2 while it runs: the running one is not touched, the next start is long
			MasterService.setStage(helper.getLevel().getServer(), TestUtil.id("iron_heart"), 2);
			helper.assertTrue(CooldownService.remainingTicks(p, bulwark) <= 2250 && CooldownService.remainingTicks(p, bulwark) > 2200,
				"the running cooldown keeps its length: " + CooldownService.remainingTicks(p, bulwark));
			helper.assertValueEqual(CooldownService.duration(ctx(p, chest, bulwark)), 3000, Component.literal("the next start is the full one"));
			CooldownService.resetAll(p);
			// A work lock and a player's own artifact (stage 0, no registry entry) are as before
			ItemStack sword = TestUtil.framed(helper, Items.NETHERITE_SWORD, p.nameAndId());
			sword.set(VeldarComponents.MEMORY, ArtifactMemory.EMPTY.set(MemoryCounter.KILLS, 500));
			PowerGrant fusion = new PowerGrant(BINDWEED, GrantSource.FUSION, PowerKey.X, 10, List.of(), 0, 400, Map.of());
			helper.assertValueEqual(CooldownService.duration(PowerContext.of(p, sword, fusion)), 300, Component.literal("a framed sword (stage 0) keeps the group default cut"));
		}, "iron_heart");
		helper.succeed();
	}

	// The power's group is no stack's group: the master bow and pickaxe stay usable, the star still raises
	@GameTest
	public void doesNotBlockUse(GameTestHelper helper) {
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		TestUtil.withMasters(helper, () -> {
			ItemStack bow = TestUtil.master(helper, "snake_tongue", p.nameAndId());
			ItemStack pick = TestUtil.master(helper, "great_serpent", p.nameAndId());
			ItemStack star = TestUtil.master(helper, "lodestar", p.nameAndId());
			CooldownService.start(ctx(p, bow, ADDER));
			CooldownService.start(ctx(p, pick, BINDWEED));
			CooldownService.start(ctx(p, star, TestUtil.id("hearth_path")));
			ItemCooldowns cooldowns = p.getCooldowns();
			helper.assertFalse(cooldowns.isOnCooldown(bow), "the master bow is not on cooldown");
			helper.assertFalse(cooldowns.isOnCooldown(pick), "the master pickaxe is not on cooldown");
			helper.assertFalse(cooldowns.isOnCooldown(star), "the star is not on cooldown");
			helper.assertTrue(cooldowns.getCooldownPercent(CooldownService.probe(ADDER), 0F) > 0F, "the adder probe sweeps");
			helper.assertValueEqual(cooldowns.getCooldownGroup(bow), TestUtil.id("snake_tongue"), Component.literal("the bow keeps its item group"));
			// A real use through the game mode: the star is raised although К огню cools down
			p.setItemSlot(EquipmentSlot.MAINHAND, star);
			InteractionResult result = p.gameMode.useItem(p, helper.getLevel(), star, InteractionHand.MAIN_HAND);
			helper.assertTrue(result.consumesAction(), "the use went through: " + result);
			helper.assertTrue(p.isUsingItem(), "the star is raised");
			p.stopUsingItem();
			CooldownService.resetAll(p);
		}, "snake_tongue", "great_serpent", "lodestar");
		helper.succeed();
	}

	// PlayerList.respawn makes a new player: the stored cooldown is still there and the respawn resync shows it on it
	@GameTest
	@SuppressWarnings("removal") // the mock player is the only ServerPlayer that PlayerList.respawn accepts here
	public void persistsAcrossRespawn(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		ServerPlayer player = helper.makeMockServerPlayerInLevel();
		ServerPlayer fresh = null;
		try {
			ItemStack pick = new ItemStack(TestUtil.def("great_serpent").item());
			CooldownService.start(PowerContext.of(player, pick, grantOf(BINDWEED)));
			int before = CooldownService.remainingTicks(player, BINDWEED);
			fresh = server.getPlayerList().respawn(player, false, Entity.RemovalReason.KILLED);
			helper.assertTrue(fresh != player, "respawn makes a new player");
			helper.assertValueEqual(CooldownService.remainingTicks(fresh, BINDWEED), before, Component.literal("store entry after the respawn"));
			helper.assertTrue(displayed(fresh, BINDWEED), "ItemCooldowns group on the new player");
			helper.assertValueEqual(fresh.getCooldowns().getCooldownPercent(CooldownService.probe(BINDWEED), 0F), 1F,
				Component.literal("resynced with what is left"));
			CooldownService.resetAll(fresh);
		} finally {
			ServerPlayer listed = fresh != null ? fresh : player;
			listed.getInventory().clearContent();
			server.getPlayerList().remove(listed);
		}
		helper.succeed();
	}

	/**
	 * A relog: the player leaves (saved to the world's player data) and a new player entity with the same UUID joins
	 * through the player list, as a connection would; the cooldown is still there and the join resync shows it.
	 */
	@GameTest
	@SuppressWarnings("removal")
	public void survivesRelog(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		ServerPlayer first = helper.makeMockServerPlayerInLevel();
		GameProfile profile = first.getGameProfile();
		ServerPlayer second = null;
		try {
			CooldownService.start(PowerContext.of(first, new ItemStack(Items.STICK), grantOf(BINDWEED)));
			long end = CooldownService.state(first.getUUID()).endGameTime().get(BINDWEED);
			first.getInventory().clearContent();
			server.getPlayerList().remove(first);
			helper.assertTrue(server.getPlayerList().getPlayer(profile.id()) == null, "left");
			helper.assertValueEqual(CooldownService.state(profile.id()).endGameTime(), Map.of(BINDWEED, end), Component.literal("kept while away"));

			CommonListenerCookie cookie = CommonListenerCookie.createInitial(profile, false);
			second = new ServerPlayer(server, helper.getLevel(), profile, cookie.clientInformation());
			Connection connection = new Connection(PacketFlow.SERVERBOUND);
			new EmbeddedChannel(connection);
			server.getPlayerList().placeNewPlayer(connection, second, cookie);
			helper.assertTrue(second != first && second.getUUID().equals(first.getUUID()), "a new entity with the same UUID");
			helper.assertValueEqual(CooldownService.remainingTicks(second, BINDWEED), (int) (end - now(helper)),
				Component.literal("remaining after the relog"));
			helper.assertTrue(displayed(second, BINDWEED), "the join resync put the group back");
			CooldownService.resetAll(second);
		} finally {
			if (second != null) {
				second.getInventory().clearContent();
				server.getPlayerList().remove(second);
			} else if (server.getPlayerList().getPlayer(first.getUUID()) != null) {
				server.getPlayerList().remove(first);
			}
		}
		helper.succeed();
	}

	/**
	 * A57: nothing of a cooldown is in the player's saved data (the attachments are saved: the toggles are there), and
	 * the server-stop hook empties the store. The store is shared by every test, so it is put back in the same step.
	 */
	@GameTest
	public void notSavedToDisk(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		p.setAttached(VeldarAttachments.TOGGLES, PowerToggles.EMPTY.with(TestUtil.id("atonement"), false));
		CooldownService.start(PowerContext.of(p, new ItemStack(Items.STICK), grantOf(BINDWEED)));
		TagValueOutput out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, TestUtil.regs(helper));
		p.saveWithoutId(out);
		CompoundTag tag = out.buildResult();
		String text = tag.toString();
		helper.assertTrue(text.contains("veldar:toggles"), "the attachments are saved: " + text);
		helper.assertTrue(text.contains("veldar:atonement"), "the toggle is saved");
		helper.assertFalse(text.contains("veldar:bindweed") || text.contains("veldar:power") || text.contains("veldar:cooldowns"),
			"no cooldown in the saved player: " + text);
		CompoundTag attachments = tag.getCompoundOrEmpty("fabric:attachments");
		helper.assertValueEqual(attachments.keySet().stream().filter(k -> k.startsWith("veldar:")).toList(), List.of("veldar:toggles"),
			Component.literal("saved veldar attachments"));

		Map<UUID, CooldownState> saved = CooldownService.snapshot();
		try {
			helper.assertTrue(saved.containsKey(p.getUUID()), "running before the stop");
			CooldownService.onServerStopped(server);
			helper.assertTrue(CooldownService.snapshot().isEmpty(), "the stop hook empties the store");
			helper.assertTrue(CooldownService.ready(p, BINDWEED), "ready after the stop");
		} finally {
			CooldownService.restore(saved);
		}
		helper.assertFalse(CooldownService.ready(p, BINDWEED), "store put back");
		CooldownService.resetAll(p);
		helper.succeed();
	}

	// The level change and join handlers put a lost display group back (the client's new player starts empty)
	@GameTest
	public void resyncHandlers(GameTestHelper helper) {
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		CooldownService.start(PowerContext.of(p, new ItemStack(Items.STICK), grantOf(BINDWEED)));
		p.getCooldowns().removeCooldown(CooldownService.group(BINDWEED));
		helper.assertFalse(displayed(p, BINDWEED), "display lost");
		ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.invoker().afterChangeLevel(p, helper.getLevel(), helper.getLevel());
		helper.assertTrue(displayed(p, BINDWEED), "back after a level change");
		p.getCooldowns().removeCooldown(CooldownService.group(BINDWEED));
		ServerPlayerEvents.JOIN.invoker().onJoin(p);
		helper.assertTrue(displayed(p, BINDWEED), "back after a join");
		helper.assertValueEqual(CooldownService.resync(p), 1, Component.literal("one group resent"));
		CooldownService.resetAll(p);
		helper.assertValueEqual(CooldownService.resync(p), 0, Component.literal("nothing after a reset"));
		helper.succeed();
	}

	/**
	 * Resync puts the ticks left on the display copy, not the full length and not the end time: after k more ticks of the
	 * player's ItemCooldowns the sweep stands at (left - k) / left, and it ends together with the stored cooldown.
	 */
	@GameTest
	public void resyncSendsWhatIsLeft(GameTestHelper helper) {
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		PowerGrant table = grantOf(BINDWEED);
		PowerGrant grant = new PowerGrant(BINDWEED, table.source(), table.key(), table.priority(), List.of(), 0, 200, Map.of());
		helper.assertValueEqual(CooldownService.start(PowerContext.of(p, new ItemStack(Items.STICK), grant)), 200, Component.literal("length"));
		helper.runAfterDelay(10, () -> {
			int left = CooldownService.remainingTicks(p, BINDWEED);
			helper.assertTrue(left > 100 && left < 200, "time passed: " + left);
			ItemCooldowns cooldowns = p.getCooldowns();
			cooldowns.removeCooldown(CooldownService.group(BINDWEED));
			helper.assertValueEqual(CooldownService.resync(p), 1, Component.literal("one group resent"));
			int k = left / 2;
			for (int i = 0; i < k; i++) cooldowns.tick();
			float expected = (float) (left - k) / left;
			float percent = cooldowns.getCooldownPercent(CooldownService.probe(BINDWEED), 0F);
			helper.assertTrue(Math.abs(percent - expected) < 1e-4F, "swept over the " + left + " ticks left: " + percent + " instead of " + expected);
			for (int i = k; i < left - 1; i++) cooldowns.tick();
			helper.assertTrue(displayed(p, BINDWEED), "still shown one tick before the end");
			cooldowns.tick();
			helper.assertFalse(displayed(p, BINDWEED), "the display ends with what was left");
			CooldownService.resetAll(p);
			helper.succeed();
		});
	}

	/**
	 * The development helper (runClient only), under /veldar dev since 0.1.11: open to admins, not to a plain player; it
	 * starts a power through the service with the stack that carries it, answers in Russian, refuses what changed nothing;
	 * give, frame, stage and reset left it for the real commands; /veldar-dev now contains only crucible diagnostics.
	 */
	@GameTest
	public void devCommand(GameTestHelper helper) {
		if (!FabricLoader.getInstance().isDevelopmentEnvironment()) {
			helper.succeed();
			return;
		}
		MinecraftServer server = helper.getLevel().getServer();
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		FakePlayer empty = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		TestUtil.withMasters(helper, () -> {
			try {
				devCommandSteps(helper, server, p, empty);
			} finally {
				CooldownService.resetAll(p);
				CooldownService.resetAll(empty);
				p.getInventory().clearContent();
				empty.getInventory().clearContent();
			}
		}, Masters.all().stream().map(MasterDef::path).toArray(String[]::new));
		helper.succeed();
	}

	private static void devCommandSteps(GameTestHelper helper, MinecraftServer server, FakePlayer p, FakePlayer empty) {
		CommandSourceStack admin = p.createCommandSourceStack().withPermission(LevelBasedPermissionSet.GAMEMASTER);
		ItemStack chest = TestUtil.master(helper, "iron_heart", p.nameAndId());
		chest.set(VeldarComponents.MEMORY, ArtifactMemory.EMPTY.set(MemoryCounter.HITS_TAKEN, TestUtil.def("iron_heart").memory().t2()));
		p.getInventory().setItem(5, chest);
		// Neither an admin nor the host of a singleplayer world: the command is not there
		TestUtil.Reply guest = TestUtil.command(server, p.createCommandSourceStack(), "veldar dev cooldown bulwark");
		helper.assertFalse(guest.succeeded(), "a plain player is refused: " + guest);
		helper.assertFalse(VeldarPermissions.isAdmin(p.createCommandSourceStack()), "the plain source is no admin");
		helper.assertTrue(CooldownService.ready(p, BULWARK), "nothing started for a plain player");

		expectReply(helper, server, admin, "veldar dev cooldown bulwark", false, "У вас нет вещи с этой силой и перезарядкой.");
		helper.assertValueEqual(CooldownService.remainingTicks(p, BULWARK), 0, Component.literal("a master grant cannot start a cooldown"));
		expectReply(helper, server, empty.createCommandSourceStack().withPermission(LevelBasedPermissionSet.GAMEMASTER),
			"veldar dev cooldown bulwark", false, "У вас нет вещи с этой силой и перезарядкой.");
		helper.assertTrue(CooldownService.ready(empty, BULWARK), "nothing carries it: refused");
		// A word that is no valid path is no power and no master, not a broken command
		expectReply(helper, server, admin, "veldar dev cooldown Bulwark", false, "Нет такой силы.");
		expectReply(helper, server, admin, "veldar dev cooldown nothing", false, "Нет такой силы.");
		expectReply(helper, server, admin, "veldar dev stranger Great_serpent", false, "Нет такой вещи мастера.");
		// The real commands do these now (point: the lit Hearth aims the lodestar, 0.1.13). Absent from the tree, not merely
		// failing: the old frame and stage would fail here too (nothing in the hand, the stage already 2)
		for (String gone : List.of("veldar dev give storm_petrel", "veldar dev frame", "veldar dev stage iron_heart 2", "veldar dev reset",
				"veldar-dev cooldown bulwark", "veldar dev point")) {
			helper.assertFalse(TestUtil.parses(server, admin, gone), gone + " is gone");
			helper.assertFalse(TestUtil.command(server, admin, gone).succeeded(), gone + " is refused");
		}
		CommandNode<CommandSourceStack> dev = server.getCommands().getDispatcher().getRoot().getChild(Texts.CMD_ROOT).getChild(Texts.CMD_DEV);
		helper.assertValueEqual(dev.getChildren().stream().map(CommandNode::getName).sorted().toList(), List.of("all", "cooldown", "obelisk", "stranger"),
			Component.literal("what the helper keeps (the obelisk helpers of 0.2.7 included)"));
		CommandNode<CommandSourceStack> crucibleRoot = server.getCommands().getDispatcher().getRoot().getChild("veldar-dev");
		helper.assertTrue(crucibleRoot != null, "the development crucible root is registered");
		helper.assertValueEqual(crucibleRoot.getChildren().stream().map(CommandNode::getName).toList(), List.of("crucible"),
			Component.literal("the separate root contains only crucible diagnostics"));
		helper.assertValueEqual(crucibleRoot.getChild("crucible").getChildren().stream().map(CommandNode::getName).sorted().toList(),
			List.of("abort", "seed", "state"), Component.literal("crucible debug actions"));
		helper.assertValueEqual(CooldownService.remainingTicks(p, BULWARK), 0, Component.literal("the gone reset did nothing"));

		// Registry writes say what happened; a write that changed nothing is a refusal
		TestUtil.registry(helper).restore(TestUtil.id("night_hag"), null);
		expectReply(helper, server, admin, "veldar dev stranger night_hag", false, "Эта вещь мастера ещё не выдана.");
		expectReply(helper, server, admin, "veldar dev stranger iron_heart", true, "Владелец теперь Аня, вы чужой.");
		expectReply(helper, server, admin, "veldar dev stranger iron_heart", false, "Уже так, ничего не изменилось.");

		// all: every master reissued to the caller, through the same delivery as /veldar give
		expectReply(helper, server, empty.createCommandSourceStack().withPermission(LevelBasedPermissionSet.GAMEMASTER), "veldar dev all", true,
			"Выданы все вещи мастеров.");
		for (MasterDef def : Masters.all()) {
			helper.assertTrue(empty.getInventory().hasAnyMatching(stack -> stack.is(def.item())
				&& AccessService.check(empty.getUUID(), stack, TestUtil.registry(helper)) == AccessResult.GRANTED), def.path() + " given and genuine");
		}

		// The real reset ends the cooldown the helper started
		expectReply(helper, server, admin, "veldar cooldown-reset", true, "[Наследие] " + p.getPlainTextName() + ": перезарядки сброшены.");
		helper.assertTrue(CooldownService.ready(p, BULWARK), "reset");
	}

	private static void expectReply(GameTestHelper helper, MinecraftServer server, CommandSourceStack source, String command, boolean succeeds,
			String line) {
		helper.assertValueEqual(TestUtil.command(server, source, command), new TestUtil.Reply(succeeds, List.of(line)), Component.literal(command));
	}

	// Exercise the generic timer with synthetic, non-master grants.
	static PowerGrant timed(PowerGrant grant) {
		int ticks = switch (grant.power().getPath()) {
			case "bindweed" -> 160;
			case "adder" -> 200;
			case "bulwark" -> 3000;
			case "hearth_path" -> 3600;
			default -> throw new IllegalArgumentException(grant.power().toString());
		};
		return new PowerGrant(grant.power(), GrantSource.FUSION, grant.key(), grant.priority(), grant.conditions(),
			grant.minStage(), ticks, grant.params(), grant.mana(), grant.manaClass());
	}

	// The grant of the table for a power, whatever stack the context names
	private static PowerGrant grantOf(Identifier power) {
		return timed(Powers.masterGrants(power.equals(BINDWEED) ? TestUtil.id("great_serpent") : TestUtil.id("snake_tongue")).stream()
			.filter(g -> g.power().equals(power)).findFirst().orElseThrow());
	}
}
