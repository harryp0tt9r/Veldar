package dev.veldar.test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.jspecify.annotations.Nullable;

import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.tree.ArgumentCommandNode;
import com.mojang.brigadier.tree.CommandNode;
import com.mojang.brigadier.tree.RootCommandNode;

import io.netty.buffer.Unpooled;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.KeybindContents;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.game.ClientboundCommandsPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.fabric.api.permission.v1.PermissionContext;
import net.fabricmc.fabric.api.permission.v1.PermissionEvents;
import net.fabricmc.fabric.api.permission.v1.PermissionNode;
import net.fabricmc.loader.api.FabricLoader;

import dev.veldar.VeldarPermissions;
import dev.veldar.access.AccessResult;
import dev.veldar.access.AccessService;
import dev.veldar.access.Reconciler;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.ArtifactMemory;
import dev.veldar.artifact.Artifacts;
import dev.veldar.artifact.Grant;
import dev.veldar.command.Delivery;
import dev.veldar.command.TargetArgument;
import dev.veldar.command.TargetOrAllArgument;
import dev.veldar.command.VeldarCommands;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.item.VeldarComponents;
import dev.veldar.item.VeldarItems;
import dev.veldar.master.MasterDef;
import dev.veldar.master.MasterService;
import dev.veldar.master.Masters;
import dev.veldar.memory.MemoryCounter;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerGrant;
import dev.veldar.power.Powers;
import dev.veldar.text.AdminChannel;
import dev.veldar.text.Cues.Cue;
import dev.veldar.text.Texts;
import dev.veldar.upgrade.UpgradeLoader;
import dev.veldar.upgrade.UpgradeTable;
import dev.veldar.upgrade.Upgrades;

/**
 * The /veldar commands (§8, A61/A62): replies by their exact Russian text, registry and stack effects, the admin gate
 * and the command tree a client gets. Every test mutates, asserts and restores the shared registry in one step.
 */
public class CommandsGameTest {
	private static final List<String> ADMIN_SUBCOMMANDS = List.of(Texts.CMD_GIVE, Texts.CMD_FRAME, Texts.CMD_OWNER, Texts.CMD_ALLOW,
		Texts.CMD_DENY, Texts.CMD_STAGE, Texts.CMD_TUNE, Texts.CMD_ACCESS, Texts.CMD_INFO, Texts.CMD_LIST, Texts.CMD_MEMORY, Texts.CMD_COOLDOWN_RESET,
		Texts.CMD_MANA, Texts.CMD_HEARTH);
	private static final Identifier BINDWEED = TestUtil.id("bindweed");

	// Players granted veldar:admin through the permission API, as LuckPerms would grant it
	private static final Set<UUID> GRANTED = ConcurrentHashMap.newKeySet();

	static {
		PermissionEvents.ON_REQUEST.register(new PermissionEvents.OnRequest() {
			@Override
			public <T> @Nullable T handlePermissionRequest(PermissionContext context, PermissionNode<T> permission) {
				if (!permission.key().equals(VeldarPermissions.ADMIN) || !GRANTED.contains(context.uuid())) return null;
				@SuppressWarnings("unchecked")
				T granted = (T) Boolean.TRUE;
				return granted;
			}
		});
	}

	// The command tree as a client decodes it: literals and arguments, executable where the server says so
	private static final ClientboundCommandsPacket.NodeBuilder<CommandSourceStack> NODES = new ClientboundCommandsPacket.NodeBuilder<>() {
		@Override
		public ArgumentBuilder<CommandSourceStack, ?> createLiteral(String id) {
			return LiteralArgumentBuilder.literal(id);
		}

		@Override
		public ArgumentBuilder<CommandSourceStack, ?> createArgument(String id, ArgumentType<?> type, @Nullable Identifier suggestions) {
			return RequiredArgumentBuilder.argument(id, type);
		}

		@Override
		public ArgumentBuilder<CommandSourceStack, ?> configure(ArgumentBuilder<CommandSourceStack, ?> builder, boolean executable,
				boolean restricted) {
			if (executable) builder.executes(context -> 1);
			return builder;
		}
	};

	// give issues at stage 1 (ISSUED_STAGE) to the target and hands it over; a second give of an issued master is refused
	@GameTest
	public void giveRefusesSecond(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.Connected a = TestUtil.connect(helper);
		try {
			TestUtil.withMasters(helper, () -> {
				TestUtil.registry(helper).restore(TestUtil.id("great_serpent"), null);
				String name = a.player().getPlainTextName();
				expect(helper, server, console(server), "veldar give Полоз " + name, "[Наследие] Полоз: владелец - " + name + ", ступень 1.");
				MasterEntry entry = TestUtil.registry(helper).entry(TestUtil.id("great_serpent"));
				helper.assertTrue(entry != null && entry.isOwner(a.player().getUUID()) && entry.stage() == MasterRegistry.ISSUED_STAGE,
					"issued at stage 1 to the target: " + entry);
				List<ItemStack> given = stacksOf(a.player(), VeldarItems.GREAT_SERPENT);
				helper.assertTrue(given.size() == 1 && Artifacts.data(given.getFirst()).instance().equals(entry.instance()),
					"the genuine instance in the inventory: " + given);
				helper.assertTrue(AdminChannel.recent().contains("Полоз: владелец - " + name + ", ступень 1."), "reported to admins and the log");

				expectFailure(helper, server, console(server), "veldar give полоз " + name,
					"Полоз: уже есть владелец - " + name + ". Выдать новую: /veldar give great_serpent " + name + " reissue");
				helper.assertValueEqual(TestUtil.registry(helper).entry(TestUtil.id("great_serpent")), entry, Component.literal("entry unchanged"));
				helper.assertValueEqual(stacksOf(a.player(), VeldarItems.GREAT_SERPENT).size(), 1, Component.literal("no second stack"));
			}, "great_serpent");
		} finally {
			a.leave();
		}
		helper.succeed();
	}

	/**
	 * The optional stage of give (0.2.1): 1 when left out (the issued stage), 1 to 3 when written, before the nickname and
	 * before reissue; the registry entry and the stack's snapshot carry it; a number outside 1-3 is answered with the
	 * range and changes nothing; the longer lines parse.
	 */
	@GameTest
	public void giveStageArgument(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.Connected a = TestUtil.connect(helper);
		FakePlayer self = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		try {
			TestUtil.withMasters(helper, () -> {
				MasterRegistry registry = TestUtil.registry(helper);
				Identifier serpent = TestUtil.id("great_serpent");
				registry.restore(serpent, null);
				String name = a.player().getPlainTextName();
				helper.assertValueEqual(MasterRegistry.ISSUED_STAGE, 1, Component.literal("the default stage is 1"));
				expect(helper, server, console(server), "veldar give Полоз " + name, "[Наследие] Полоз: владелец - " + name + ", ступень 1.");
				helper.assertValueEqual(registry.entry(serpent).stage(), 1, Component.literal("default stage in the registry"));

				// The stage before the nickname, and before reissue
				expect(helper, server, console(server), "veldar give Полоз 3 " + name + " reissue",
					"[Наследие] Полоз: владелец - " + name + ", ступень 3. Прежняя копия замолчала.");
				MasterEntry entry = registry.entry(serpent);
				helper.assertValueEqual(entry.stage(), 3, Component.literal("stage 3 in the registry"));
				ItemStack given = stacksOf(a.player(), VeldarItems.GREAT_SERPENT).stream()
					.filter(stack -> Artifacts.data(stack).instance().equals(entry.instance())).findFirst().orElseThrow();
				helper.assertValueEqual(Artifacts.data(given).stage(), 3, Component.literal("and on the stack"));
				expect(helper, server, console(server), "veldar give great_serpent 2 " + name + " reissue",
					"[Наследие] Полоз: владелец - " + name + ", ступень 2. Прежняя копия замолчала.");
				helper.assertValueEqual(registry.entry(serpent).stage(), 2, Component.literal("stage 2"));

				// The sender is the default target: a stage and reissue, a stage alone for an unissued master
				expect(helper, server, admin(self), "veldar give Полоз 3 reissue",
					"[Наследие] Полоз: владелец - " + self.getPlainTextName() + ", ступень 3. Прежняя копия замолчала.");
				registry.restore(TestUtil.id("dry_wind"), null);
				expect(helper, server, admin(self), "veldar give Суховей 2", "[Наследие] Суховей: владелец - " + self.getPlainTextName() + ", ступень 2.");
				helper.assertValueEqual(registry.entry(TestUtil.id("dry_wind")).stage(), 2, Component.literal("a stage alone"));
				// An issued master stays refused without reissue, whatever the stage
				expectFailure(helper, server, admin(self), "veldar give Суховей 3",
					"Суховей: уже есть владелец - " + self.getPlainTextName() + ". Выдать новую: /veldar give dry_wind " + self.getPlainTextName() + " reissue");
				helper.assertValueEqual(registry.entry(TestUtil.id("dry_wind")).stage(), 2, Component.literal("unchanged"));

				// Outside 1-3: the range, nothing issued or changed
				MasterEntry before = registry.entry(serpent);
				for (String bad : List.of("0", "4", "16", "-1")) {
					expectFailure(helper, server, console(server), "veldar give Полоз " + bad + " " + name + " reissue", "Выдать можно со ступенью от 1 до 3.");
					expectFailure(helper, server, admin(self), "veldar give Полоз " + bad + " reissue", "Выдать можно со ступенью от 1 до 3.");
				}
				helper.assertValueEqual(registry.entry(serpent), before, Component.literal("a refused stage changes nothing"));
				registry.restore(TestUtil.id("lodestar"), null);
				expectFailure(helper, server, admin(self), "veldar give lodestar 9", "Выдать можно со ступенью от 1 до 3.");
				helper.assertTrue(registry.entry(TestUtil.id("lodestar")) == null, "nothing issued for a bad stage");

				// The lines parse in the tree, and the nickname still works without a stage
				for (String line : List.of("veldar give great_serpent", "veldar give great_serpent reissue", "veldar give great_serpent 2",
						"veldar give great_serpent 2 reissue", "veldar give great_serpent 2 " + name, "veldar give great_serpent 2 " + name + " reissue",
						"veldar give great_serpent " + name, "veldar give great_serpent " + name + " reissue")) {
					helper.assertTrue(TestUtil.parses(server, console(server), line), line + " parses");
				}
				helper.assertFalse(TestUtil.parses(server, console(server), "veldar give great_serpent reissue 2"), "reissue is last");
			}, "great_serpent", "dry_wind", "lodestar");
		} finally {
			a.leave();
			self.getInventory().clearContent();
		}
		helper.succeed();
	}

	// reissue replaces the instance: the old stack falls silent; an unissued master with reissue is a first issue
	@GameTest
	public void giveReissue(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.Connected a = TestUtil.connect(helper);
		FakePlayer self = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		try {
			TestUtil.withMasters(helper, () -> {
				MasterRegistry registry = TestUtil.registry(helper);
				String name = a.player().getPlainTextName();
				ItemStack old = TestUtil.master(helper, "great_serpent", a.player().nameAndId());
				a.player().getInventory().setItem(9, old);
				expect(helper, server, console(server), "veldar give great_serpent " + name + " reissue",
					"[Наследие] Полоз: владелец - " + name + ", ступень 1. Прежняя копия замолчала.");
				MasterEntry entry = registry.entry(TestUtil.id("great_serpent"));
				helper.assertFalse(entry.instance().equals(Artifacts.data(old).instance()), "a new instance");
				helper.assertValueEqual(AccessService.check(a.player().getUUID(), old, registry), AccessResult.TWIN, Component.literal("the old one"));
				List<ItemStack> serpents = stacksOf(a.player(), VeldarItems.GREAT_SERPENT);
				helper.assertTrue(serpents.size() == 2 && serpents.stream().anyMatch(s -> Artifacts.data(s).instance().equals(entry.instance())),
					"the old and the new stack: " + serpents);

				registry.restore(TestUtil.id("dry_wind"), null);
				expect(helper, server, console(server), "veldar give Суховей " + name + " reissue", "[Наследие] Суховей: владелец - " + name + ", ступень 1.");
				// The sender is the default target; reissue right after the master
				expect(helper, server, admin(self), "veldar give Суховей reissue",
					"[Наследие] Суховей: владелец - " + self.getPlainTextName() + ", ступень 1. Прежняя копия замолчала.");
				helper.assertTrue(registry.entry(TestUtil.id("dry_wind")).isOwner(self.getUUID()), "the sender got it");
				helper.assertValueEqual(stacksOf(self, VeldarItems.DRY_WIND).size(), 1, Component.literal("in the sender's inventory"));
			}, "great_serpent", "dry_wind");
		} finally {
			a.leave();
			self.getInventory().clearContent();
		}
		helper.succeed();
	}

	// A target who owns another master is issued anyway, with no extra line (0.2.14)
	@GameTest
	public void giveIssuesToOwnerOfAnotherMaster(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.Connected a = TestUtil.connect(helper);
		try {
			TestUtil.withMasters(helper, () -> {
				String name = a.player().getPlainTextName();
				TestUtil.master(helper, "night_hag", a.player().nameAndId());
				TestUtil.registry(helper).restore(TestUtil.id("great_serpent"), null);
				expect(helper, server, console(server), "veldar give Полоз " + name, "[Наследие] Полоз: владелец - " + name + ", ступень 1.");
				helper.assertTrue(TestUtil.registry(helper).entry(TestUtil.id("great_serpent")).isOwner(a.player().getUUID()), "issued anyway");
				expect(helper, server, console(server), "veldar give Полоз " + name + " reissue",
					"[Наследие] Полоз: владелец - " + name + ", ступень 1. Прежняя копия замолчала.");
				TestUtil.registry(helper).restore(TestUtil.id("night_hag"), null);
				expect(helper, server, console(server), "veldar give Полоз " + name + " reissue",
					"[Наследие] Полоз: владелец - " + name + ", ступень 1. Прежняя копия замолчала.");
			}, "great_serpent", "night_hag");
		} finally {
			a.leave();
		}
		helper.succeed();
	}

	// A full inventory: the master lies at the target's feet, only the target picks it up, and the target is told
	@GameTest
	public void giveFullInventoryDrops(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.Connected a = TestUtil.connect(helper);
		FakePlayer other = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		List<ItemEntity> drops = new ArrayList<>();
		try {
			TestUtil.withMasters(helper, () -> {
				ServerPlayer target = a.player();
				target.setGameMode(GameType.SURVIVAL);
				fill(target.getInventory());
				TestUtil.registry(helper).restore(TestUtil.id("great_serpent"), null);
				a.sent();
				String name = target.getPlainTextName();
				expect(helper, server, console(server), "veldar give Полоз " + name, "[Наследие] Полоз: владелец - " + name + ", ступень 1.");
				drops.addAll(serpentsNear(helper));
				helper.assertValueEqual(drops.size(), 1, Component.literal("one master at the feet"));
				ItemEntity drop = drops.getFirst();
				MasterEntry entry = TestUtil.registry(helper).entry(TestUtil.id("great_serpent"));
				helper.assertTrue(Artifacts.data(drop.getItem()).instance().equals(entry.instance()), "the genuine instance dropped");
				helper.assertValueEqual(chats(a.sent()), List.of(), Component.literal("no line"));
				helper.assertTrue(CueLog.heard(target).contains(Cue.REFUSE), "the full inventory sounds the refusal");
				helper.assertValueEqual(stacksOf(target, VeldarItems.GREAT_SERPENT).size(), 0, Component.literal("nothing in the full inventory"));

				drop.playerTouch(other);
				helper.assertTrue(drop.isAlive() && stacksOf(other, VeldarItems.GREAT_SERPENT).isEmpty(), "another player cannot pick it up");
				target.getInventory().setItem(0, ItemStack.EMPTY);
				drop.playerTouch(target);
				helper.assertTrue(!drop.isAlive() && stacksOf(target, VeldarItems.GREAT_SERPENT).size() == 1, "the target picks it up");
			}, "great_serpent");
		} finally {
			drops.forEach(ItemEntity::discard);
			a.leave();
			other.getInventory().clearContent();
		}
		helper.succeed();
	}

	/**
	 * A dead target (still on the death screen) is refused before the registry is touched: what it got now would be gone
	 * on respawn (no keepInventory), while the registry named it the owner. Alive again, the same give works.
	 */
	@GameTest
	public void giveDeadTargetRefused(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.Connected a = TestUtil.connect(helper);
		try {
			TestUtil.withMasters(helper, () -> {
				MasterRegistry registry = TestUtil.registry(helper);
				ServerPlayer target = a.player();
				String name = target.getPlainTextName();
				target.setGameMode(GameType.SURVIVAL);
				registry.restore(TestUtil.id("great_serpent"), null);
				target.setHealth(0);
				helper.assertFalse(target.isAlive(), "dead");
				String dead = "Игрок " + name + " сейчас мёртв: выдай после возрождения.";
				expectFailure(helper, server, console(server), "veldar give Полоз " + name, dead);
				helper.assertTrue(registry.entry(TestUtil.id("great_serpent")) == null, "not issued");
				helper.assertTrue(stacksOf(target, VeldarItems.GREAT_SERPENT).isEmpty(), "nothing in the dead inventory");
				if (FabricLoader.getInstance().isDevelopmentEnvironment()) {
					expectFailure(helper, server, console(server), "execute as " + target.getUUID() + " run veldar dev all", "Сначала возродитесь.");
					helper.assertTrue(registry.entry(TestUtil.id("great_serpent")) == null, "dev all issued nothing");
				}

				target.setHealth(target.getMaxHealth());
				expect(helper, server, console(server), "veldar give Полоз " + name, "[Наследие] Полоз: владелец - " + name + ", ступень 1.");
				MasterEntry entry = registry.entry(TestUtil.id("great_serpent"));
				target.setHealth(0);
				expectFailure(helper, server, console(server), "veldar give Полоз " + name + " reissue", dead);
				helper.assertValueEqual(registry.entry(TestUtil.id("great_serpent")), entry, Component.literal("reissue left the entry alone"));
			}, allPaths());
		} finally {
			a.player().setHealth(a.player().getMaxHealth());
			a.leave();
		}
		helper.succeed();
	}

	/**
	 * The creative trap: Inventory.add of a creative player with no room reports success and deletes the item, so
	 * Delivery checks for a free slot first and drops; with room the item goes into the inventory.
	 */
	@GameTest
	public void deliveryCreativeFull(GameTestHelper helper) {
		TestUtil.Connected a = TestUtil.connect(helper);
		List<ItemEntity> drops = new ArrayList<>();
		try {
			TestUtil.withMasters(helper, () -> {
				ServerPlayer target = a.player();
				target.setGameMode(GameType.CREATIVE);
				Inventory inventory = target.getInventory();
				fill(inventory);
				ItemStack probe = new ItemStack(Items.STICK);
				helper.assertTrue(inventory.add(probe) && probe.isEmpty() && inventory.getFreeSlot() < 0,
					"vanilla: a creative add with no room empties the stack and reports success");
				ItemStack master = TestUtil.master(helper, "great_serpent", target.nameAndId());
				UUID instance = Artifacts.data(master).instance();
				helper.assertValueEqual(Delivery.giveOrDrop(target, master), Delivery.Result.DROPPED, Component.literal("full creative inventory"));
				drops.addAll(serpentsNear(helper));
				helper.assertTrue(drops.size() == 1 && Artifacts.data(drops.getFirst().getItem()).instance().equals(instance),
					"the master survives at the feet: " + drops);

				inventory.setItem(7, ItemStack.EMPTY);
				ItemStack second = TestUtil.master(helper, "dry_wind", target.nameAndId());
				helper.assertValueEqual(Delivery.giveOrDrop(target, second), Delivery.Result.GIVEN, Component.literal("a free slot"));
				helper.assertTrue(inventory.getItem(7).is(VeldarItems.DRY_WIND), "in the free slot");
			}, "great_serpent", "dry_wind");
		} finally {
			drops.forEach(ItemEntity::discard);
			a.leave();
		}
		helper.succeed();
	}

	// frame makes the held item a player artifact of its holder; refusals; the holder's loadout goes stale
	@GameTest
	public void frameHand(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		TestUtil.Connected b = TestUtil.connect(helper);
		try {
			String sword = new ItemStack(Items.DIAMOND_SWORD).getHoverName().getString();
			p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.DIAMOND_SWORD));
			LoadoutService.get(p);
			helper.assertFalse(LoadoutService.isDirty(p), "fresh loadout");
			expect(helper, server, admin(p), "veldar frame", "[Наследие] " + sword + ": теперь артефакт, владелец - " + p.getPlainTextName() + ", гнёзд 2.");
			ArtifactData data = Artifacts.data(p.getMainHandItem());
			helper.assertTrue(data != null && data.isOwner(p.getUUID()) && data.master().isEmpty() && data.sockets().size() == 2, "framed: " + data);
			helper.assertTrue(LoadoutService.isDirty(p), "the loadout is stale after frame");
			expectFailure(helper, server, admin(p), "veldar frame", "Это уже артефакт.");
			p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.STICK));
			expectFailure(helper, server, admin(p), "veldar frame", "Эту вещь нельзя оправить.");
			p.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
			expectFailure(helper, server, admin(p), "veldar frame", "Возьми вещь в основную руку.");

			ServerPlayer other = b.player();
			String pickaxe = new ItemStack(Items.NETHERITE_PICKAXE).getHoverName().getString();
			expectFailure(helper, server, console(server), "veldar frame " + other.getPlainTextName(),
				"У игрока " + other.getPlainTextName() + " в основной руке ничего нет.");
			other.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.NETHERITE_PICKAXE));
			expect(helper, server, console(server), "veldar frame " + other.getPlainTextName(),
				"[Наследие] " + pickaxe + ": теперь артефакт, владелец - " + other.getPlainTextName() + ", гнёзд 3.");
			helper.assertTrue(Artifacts.data(other.getMainHandItem()).isOwner(other.getUUID()), "owned by its holder");
		} finally {
			p.getInventory().clearContent();
			b.leave();
		}
		helper.succeed();
	}

	// owner, allow and deny of a master by id and by alias; all; the 16-player cap; an unissued master
	@GameTest
	public void ownerAllowDenyMaster(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withMasters(helper, () -> {
			MasterRegistry registry = TestUtil.registry(helper);
			for (MasterDef def : Masters.all()) registry.restore(def.id(), null);
			NameAndId x = TestUtil.known(server);
			NameAndId y = TestUtil.known(server);
			NameAndId z = TestUtil.known(server);
			Identifier serpent = TestUtil.id("great_serpent");
			TestUtil.master(helper, "great_serpent", x);
			TestUtil.master(helper, "night_hag", x);
			CommandSourceStack console = console(server);

			expect(helper, server, console, "veldar owner Полоз " + y.name(), "[Наследие] Полоз: владелец - " + y.name() + ", ступень 1.");
			helper.assertTrue(registry.entry(serpent).isOwner(y.id()) && !registry.entry(serpent).grants(x.id()), "the new owner alone");
			expectFailure(helper, server, console, "veldar owner great_serpent " + y.name(), "Полоз: " + y.name() + " уже владелец.");
			expect(helper, server, console, "veldar allow great_serpent " + z.name(), "[Наследие] Полоз: допуск - " + z.name() + ".");
			helper.assertTrue(registry.entry(serpent).isAllowed(z.id()), "allowed");
			expectFailure(helper, server, console, "veldar allow dyrnir " + z.name(), "Полоз: " + z.name() + " уже в допуске.");
			expect(helper, server, console, "veldar deny полоз " + y.name(), "[Наследие] Полоз: владелец - никто, допуск - " + z.name() + ".");
			helper.assertTrue(registry.entry(serpent).owner().isEmpty(), "deny takes the ownership too");
			expectFailure(helper, server, console, "veldar deny полоз " + y.name(), "Полоз: " + y.name() + " не в допуске.");

			// all: every issued master, in table order
			expect(helper, server, console, "veldar allow все " + y.name(), "[Наследие] Ночница: допуск - " + y.name() + ".",
				"[Наследие] Полоз: допуск - " + z.name() + ", " + y.name() + ".");
			helper.assertTrue(registry.entry(serpent).isAllowed(y.id()) && registry.entry(TestUtil.id("night_hag")).isAllowed(y.id()), "both");
			expectFailure(helper, server, console, "veldar allow all " + y.name(), y.name() + ": уже в допуске ко всем выданным вещам мастеров.");
			expect(helper, server, console, "veldar deny all " + y.name(), "[Наследие] Ночница: допуск - никто.",
				"[Наследие] Полоз: допуск - " + z.name() + ".");
			expectFailure(helper, server, console, "veldar deny all " + y.name(), y.name() + ": допуска к выданным вещам мастеров нет.");
			expectFailure(helper, server, console, "veldar allow Суховей " + z.name(), "Вещь мастера Суховей ещё не выдана. Выдать: /veldar give dry_wind <ник>");

			// The allowed list holds 16 players
			for (int i = registry.entry(serpent).allowed().size(); i < ArtifactData.MAX_ALLOWED; i++) MasterService.allow(server, serpent, TestUtil.player());
			expectFailure(helper, server, console, "veldar allow great_serpent " + y.name(), "Полоз: допуск полон, не больше 16 игроков.");
			helper.assertFalse(registry.entry(serpent).grants(y.id()), "not added past the cap");
			// all with one list full: that one is named, the others still change
			expect(helper, server, console, "veldar allow all " + y.name(), "Полоз: допуск полон, не больше 16 игроков.",
				"[Наследие] Ночница: допуск - " + y.name() + ".");
			helper.assertTrue(registry.entry(TestUtil.id("night_hag")).isAllowed(y.id()) && !registry.entry(serpent).grants(y.id()),
				"allowed where there was room");
			// Every list full: the refusal, once
			Identifier hag = TestUtil.id("night_hag");
			for (int i = registry.entry(hag).allowed().size(); i < ArtifactData.MAX_ALLOWED; i++) MasterService.allow(server, hag, TestUtil.player());
			NameAndId w = TestUtil.known(server);
			helper.assertValueEqual(TestUtil.command(server, console, "veldar allow all " + w.name()),
				new TestUtil.Reply(false, List.of("Ночница, Полоз: допуск полон, не больше 16 игроков.")), Component.literal("all lists full"));
			helper.assertFalse(registry.entry(hag).grants(w.id()) || registry.entry(serpent).grants(w.id()), "nobody added past the cap");

			for (MasterDef def : Masters.all()) registry.restore(def.id(), null);
			expectFailure(helper, server, console, "veldar allow all " + y.name(), "Ни одна вещь мастера ещё не выдана.");
		}, allPaths());
		helper.succeed();
	}

	// A new owner finds the master at «очнулась» at most (A47); the memory on the stack stays
	@GameTest
	public void ownerCapsStage(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withMasters(helper, () -> {
			MasterRegistry registry = TestUtil.registry(helper);
			Identifier serpent = TestUtil.id("great_serpent");
			ItemStack stack = TestUtil.master(helper, "great_serpent", TestUtil.player());
			stack.set(VeldarComponents.MEMORY, ArtifactMemory.EMPTY.set(MemoryCounter.ORES_MINED, 1000));
			MasterService.setStage(server, serpent, 3);
			NameAndId y = TestUtil.known(server);
			expect(helper, server, console(server), "veldar owner Полоз " + y.name(), "[Наследие] Полоз: владелец - " + y.name() + ", ступень 1.");
			helper.assertValueEqual(registry.entry(serpent).stage(), 1, Component.literal("stage capped"));
			Reconciler.reconcile(stack, null, registry);
			ArtifactData data = Artifacts.data(stack);
			helper.assertTrue(data.stage() == 1 && data.isOwner(y.id()), "the snapshot follows: " + data);
			helper.assertValueEqual(Artifacts.memory(stack).get(MemoryCounter.ORES_MINED), 1000, Component.literal("memory kept"));

			MasterService.setStage(server, serpent, 0);
			NameAndId z = TestUtil.known(server);
			expect(helper, server, console(server), "veldar owner Полоз " + z.name(), "[Наследие] Полоз: владелец - " + z.name() + ", ступень 0.");
			helper.assertValueEqual(registry.entry(serpent).stage(), 0, Component.literal("a lower stage stays"));
		}, "great_serpent");
		helper.succeed();
	}

	// hand + the genuine master: owner, allow and deny change it by its id; owner caps the stage (A47) and keeps the memory
	@GameTest
	public void handGenuineMaster(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		try {
			TestUtil.withMasters(helper, () -> {
				MasterRegistry registry = TestUtil.registry(helper);
				Identifier serpent = TestUtil.id("great_serpent");
				ItemStack genuine = TestUtil.master(helper, "great_serpent", p.nameAndId());
				genuine.set(VeldarComponents.MEMORY, ArtifactMemory.EMPTY.set(MemoryCounter.ORES_MINED, 1000));
				MasterService.setStage(server, serpent, 3);
				p.setItemSlot(EquipmentSlot.MAINHAND, genuine);
				NameAndId y = TestUtil.known(server);
				NameAndId z = TestUtil.known(server);
				LoadoutService.get(p);

				expect(helper, server, admin(p), "veldar owner hand " + y.name(), "[Наследие] Полоз: владелец - " + y.name() + ", ступень 1.");
				helper.assertTrue(registry.entry(serpent).isOwner(y.id()) && registry.entry(serpent).stage() == 1, "owner and stage by id");
				helper.assertValueEqual(Artifacts.memory(p.getMainHandItem()).get(MemoryCounter.ORES_MINED), 1000, Component.literal("memory kept"));
				helper.assertTrue(LoadoutService.isDirty(p), "the loadout is stale after owner hand");
				expect(helper, server, admin(p), "veldar allow hand " + z.name(), "[Наследие] Полоз: допуск - " + z.name() + ".");
				helper.assertTrue(registry.entry(serpent).isAllowed(z.id()), "allowed in the registry");
				expectFailure(helper, server, admin(p), "veldar allow рука " + z.name(), "Полоз: " + z.name() + " уже в допуске.");
				expect(helper, server, admin(p), "veldar deny hand " + z.name(), "[Наследие] Полоз: допуск - никто.");
				expectFailure(helper, server, admin(p), "veldar deny hand " + z.name(), "Полоз: " + z.name() + " не в допуске.");
				expect(helper, server, admin(p), "veldar deny hand " + y.name(), "[Наследие] Полоз: владелец - никто, допуск - никто.");
				helper.assertTrue(registry.entry(serpent).owner().isEmpty() && registry.entry(serpent).allowed().isEmpty(), "nobody left");
			}, "great_serpent");
		} finally {
			p.getInventory().clearContent();
		}
		helper.succeed();
	}

	// hand + a player artifact: owner, allow and deny write its own component (revision + 1); the loadout goes stale
	@GameTest
	public void ownerHandPlayerArtifact(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		try {
			NameAndId y = TestUtil.known(server);
			NameAndId z = TestUtil.known(server);
			ItemStack sword = TestUtil.framed(helper, Items.DIAMOND_SWORD, p.nameAndId());
			ArtifactData framed = Artifacts.data(sword);
			sword.set(VeldarComponents.ARTIFACT, framed.withAccess(framed.owner(), List.of(Grant.of(y)), framed.accessRevision()));
			p.setItemSlot(EquipmentSlot.MAINHAND, sword);
			String name = sword.getHoverName().getString();
			int revision = Artifacts.data(sword).accessRevision();
			LoadoutService.get(p);

			expect(helper, server, admin(p), "veldar owner hand " + y.name(), "[Наследие] " + name + ": владелец - " + y.name() + ", ступень 0.");
			ArtifactData data = Artifacts.data(p.getMainHandItem());
			helper.assertTrue(data.isOwner(y.id()) && !data.isAllowed(y.id()) && data.accessRevision() == revision + 1, "new owner: " + data);
			helper.assertTrue(LoadoutService.isDirty(p), "the loadout is stale after owner hand");
			expectFailure(helper, server, admin(p), "veldar owner hand " + y.name(), name + ": " + y.name() + " уже владелец.");

			expect(helper, server, admin(p), "veldar allow рука " + z.name(), "[Наследие] " + name + ": допуск - " + z.name() + ".");
			helper.assertTrue(Artifacts.data(p.getMainHandItem()).isAllowed(z.id()), "allowed in the component");
			expect(helper, server, admin(p), "veldar deny hand " + y.name(), "[Наследие] " + name + ": владелец - никто, допуск - " + z.name() + ".");
			data = Artifacts.data(p.getMainHandItem());
			helper.assertTrue(data.owner().isEmpty() && data.isAllowed(z.id()) && data.accessRevision() == revision + 3, "owner gone: " + data);
			expectFailure(helper, server, admin(p), "veldar deny hand " + y.name(), name + ": " + y.name() + " не в допуске.");

			// A player artifact's allowed list holds 16 players too
			data = Artifacts.data(p.getMainHandItem());
			List<Grant> sixteen = new ArrayList<>(data.allowed());
			while (sixteen.size() < ArtifactData.MAX_ALLOWED) sixteen.add(Grant.of(TestUtil.player()));
			p.getMainHandItem().set(VeldarComponents.ARTIFACT, data.withAccess(data.owner(), sixteen, data.accessRevision()));
			expectFailure(helper, server, admin(p), "veldar allow hand " + y.name(), name + ": допуск полон, не больше 16 игроков.");
			helper.assertValueEqual(Artifacts.data(p.getMainHandItem()).allowed(), sixteen, Component.literal("not added past the cap"));

			p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.STICK));
			expectFailure(helper, server, admin(p), "veldar owner hand " + y.name(), "В руке не артефакт.");
			p.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
			expectFailure(helper, server, admin(p), "veldar allow hand " + y.name(), "Возьми вещь в основную руку.");
		} finally {
			p.getInventory().clearContent();
		}
		helper.succeed();
	}

	// owner hand makes an unissued master (with a snapshot, or blank from a vanilla /give) the genuine one (A48); a twin
	// is refused, and so are the other hand commands on a master nobody owns yet
	@GameTest
	public void ownerHandAdopts(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		try {
			TestUtil.withMasters(helper, () -> {
				MasterRegistry registry = TestUtil.registry(helper);
				Identifier windfall = TestUtil.id("windfall");
				NameAndId y = TestUtil.known(server);
				ItemStack lost = TestUtil.master(helper, "windfall", TestUtil.player());
				registry.restore(windfall, null);
				p.setItemSlot(EquipmentSlot.MAINHAND, lost);
				expectFailure(helper, server, admin(p), "veldar allow hand " + y.name(),
					"Вещь мастера Бурелом в руке ещё ничья. Назначь владельца: /veldar owner hand <ник>");
				expect(helper, server, admin(p), "veldar owner hand " + y.name(), "[Наследие] Бурелом: ничья копия стала настоящей, владелец - " + y.name() + ".");
				helper.assertTrue(registry.entry(windfall).instance().equals(Artifacts.data(lost).instance()) && registry.entry(windfall).isOwner(y.id()),
					"the stack is the genuine instance now");

				// Reissued elsewhere: the held stack is a twin
				TestUtil.master(helper, "windfall", y);
				expectFailure(helper, server, admin(p), "veldar owner hand " + y.name(), "В руке двойник: Бурелом молчит.");
				expectFailure(helper, server, admin(p), "veldar stage hand 1", "В руке двойник: Бурелом молчит.");

				// Blank: the master's item without veldar:artifact
				registry.restore(windfall, null);
				p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(VeldarItems.WINDFALL));
				expect(helper, server, admin(p), "veldar owner hand " + y.name(), "[Наследие] Бурелом: пустая копия стала настоящей, владелец - " + y.name() + ".");
				ArtifactData data = Artifacts.data(p.getMainHandItem());
				helper.assertTrue(data != null && data.master().equals(Optional.of(windfall)) && data.instance().equals(registry.entry(windfall).instance())
					&& registry.entry(windfall).stage() == MasterRegistry.OWNER_CHANGE_STAGE, "the blank became genuine: " + data);

				// A blank of a master issued already can never be adopted: the refusal names the owner, it repeats no command
				MasterEntry issued = registry.entry(windfall);
				p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(VeldarItems.WINDFALL));
				NameAndId z = TestUtil.known(server);
				String taken = "Вещь мастера Бурелом уже выдана, владелец " + y.name() + ": пустая копия в руке не станет настоящей.";
				for (String command : List.of("veldar owner hand " + z.name(), "veldar allow hand " + z.name(), "veldar deny hand " + y.name(),
						"veldar stage hand 1")) {
					expectFailure(helper, server, admin(p), command, taken);
				}
				helper.assertValueEqual(registry.entry(windfall), issued, Component.literal("the entry is unchanged"));
				helper.assertTrue(Artifacts.data(p.getMainHandItem()) == null, "the blank stays blank");
			}, "windfall");
		} finally {
			p.getInventory().clearContent();
		}
		helper.succeed();
	}

	// `execute as <player> run veldar owner hand <name>` edits that player's held stack; the console alone has no hand
	@GameTest
	public void executeAsHand(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.Connected b = TestUtil.connect(helper);
		try {
			ServerPlayer holder = b.player();
			NameAndId y = TestUtil.known(server);
			ItemStack sword = TestUtil.framed(helper, Items.DIAMOND_SWORD, holder.nameAndId());
			holder.setItemSlot(EquipmentSlot.MAINHAND, sword);
			String name = sword.getHoverName().getString();
			expectFailure(helper, server, console(server), "veldar owner hand " + y.name(), "Команда только для игрока.");
			expect(helper, server, console(server), "execute as " + holder.getUUID() + " run veldar owner hand " + y.name(),
				"[Наследие] " + name + ": владелец - " + y.name() + ", ступень 0.");
			helper.assertTrue(Artifacts.data(holder.getMainHandItem()).isOwner(y.id()), "the other player's stack changed");
		} finally {
			b.leave();
		}
		helper.succeed();
	}

	// stage of a master by name and by hand (the registry), and of a held player artifact (its component)
	@GameTest
	public void stageMasterAndHand(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		try {
			TestUtil.withMasters(helper, () -> {
				MasterRegistry registry = TestUtil.registry(helper);
				Identifier serpent = TestUtil.id("great_serpent");
				ItemStack genuine = TestUtil.master(helper, "great_serpent", p.nameAndId());
				expect(helper, server, console(server), "veldar stage Полоз 3", "[Наследие] Полоз: ступень 3 «помнит».");
				helper.assertValueEqual(registry.entry(serpent).stage(), 3, Component.literal("registry stage"));
				p.setItemSlot(EquipmentSlot.MAINHAND, genuine);
				expect(helper, server, admin(p), "veldar stage hand 0", "[Наследие] Полоз: ступень 0 «спит».");
				helper.assertValueEqual(registry.entry(serpent).stage(), 0, Component.literal("a held genuine master by its id"));

				ItemStack sword = TestUtil.framed(helper, Items.DIAMOND_SWORD, p.nameAndId());
				p.setItemSlot(EquipmentSlot.MAINHAND, sword);
				LoadoutService.get(p);
				expect(helper, server, admin(p), "veldar stage hand 5", "[Наследие] " + sword.getHoverName().getString() + ": ступень 5.");
				helper.assertValueEqual(Artifacts.data(p.getMainHandItem()).stage(), 5, Component.literal("component stage"));
				helper.assertTrue(LoadoutService.isDirty(p), "the loadout is stale after stage hand");
				// Only stages 0 to 3 have names; info shows a higher one as a number alone
				TestUtil.Reply info = TestUtil.command(server, admin(p), "veldar info");
				helper.assertTrue(info.succeeded() && info.lines().get(3).equals("  Ступень: 5"), "info of stage 5: " + info);
				expectFailure(helper, server, console(server), "veldar stage hand 1", "Команда только для игрока.");
			}, "great_serpent");
		} finally {
			p.getInventory().clearContent();
		}
		helper.succeed();
	}

	// A master's stage goes from 0 to its maximum (3); beyond the argument range nothing parses
	@GameTest
	public void stageAboveMaxRefused(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withMasters(helper, () -> {
			MasterRegistry registry = TestUtil.registry(helper);
			Identifier serpent = TestUtil.id("great_serpent");
			TestUtil.master(helper, "great_serpent", TestUtil.player());
			expectFailure(helper, server, console(server), "veldar stage Полоз 4", "Ступень вещи мастера: от 0 до 3.");
			helper.assertValueEqual(registry.entry(serpent).stage(), MasterRegistry.ISSUED_STAGE, Component.literal("unchanged"));
			helper.assertFalse(TestUtil.command(server, console(server), "veldar stage Полоз 16").succeeded(), "16 is out of the argument range");
			helper.assertFalse(TestUtil.parses(server, console(server), "veldar stage Полоз 16"), "16 does not parse");
			expect(helper, server, console(server), "veldar stage Полоз 3", "[Наследие] Полоз: ступень 3 «помнит».");
			expectFailure(helper, server, console(server), "veldar stage Полоз 3", "Полоз: ступень уже 3 «помнит».");
			registry.restore(TestUtil.id("dry_wind"), null);
			expectFailure(helper, server, console(server), "veldar stage Суховей 1", "Вещь мастера Суховей ещё не выдана. Выдать: /veldar give dry_wind <ник>");
		}, "great_serpent", "dry_wind");
		helper.succeed();
	}

	// all («все») only where the argument takes it: allow and deny; elsewhere the word does not parse
	@GameTest
	public void allOnlyWhereAllowed(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		CommandSourceStack console = console(server);
		NameAndId y = TestUtil.known(server);
		for (String word : List.of("all", "все", "ALL")) {
			for (String command : List.of("veldar owner " + word + " " + y.name(), "veldar stage " + word + " 1", "veldar info " + word,
					"veldar give " + word)) {
				expectFailure(helper, server, console, command, "Здесь нужна одна вещь, а не " + word + ".");
				helper.assertFalse(TestUtil.parses(server, console, command), command + " must not parse");
			}
			helper.assertTrue(TestUtil.parses(server, console, "veldar allow " + word + " " + y.name()), "allow " + word + " parses");
			helper.assertTrue(TestUtil.parses(server, console, "veldar deny " + word + " " + y.name()), "deny " + word + " parses");
		}
		helper.succeed();
	}

	// access, info (by id and by hand: every kind) and list, answered to the sender
	@GameTest
	public void accessInfoList(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		Identifier unknown = TestUtil.id("not_in_table");
		try {
			TestUtil.withMasters(helper, () -> {
				MasterRegistry registry = TestUtil.registry(helper);
				for (MasterDef def : Masters.all()) registry.restore(def.id(), null);
				NameAndId x = TestUtil.known(server);
				NameAndId y = TestUtil.known(server);
				NameAndId nobody = TestUtil.known(server);
				TestUtil.master(helper, "night_hag", y);
				ItemStack serpent = TestUtil.master(helper, "great_serpent", x);
				MasterService.allow(server, TestUtil.id("great_serpent"), y);
				CommandSourceStack console = console(server);

				expect(helper, server, console, "veldar access " + y.name(), "[Наследие] " + y.name() + ": допуск - Ночница (владелец), Полоз.");
				expect(helper, server, console, "veldar access " + nobody.name(), "[Наследие] " + nobody.name() + ": допуска нет.");
				expect(helper, server, admin(p), "veldar access", "[Наследие] " + p.getPlainTextName() + ": допуска нет.");

				MasterEntry entry = registry.entry(TestUtil.id("great_serpent"));
				expect(helper, server, console, "veldar info Полоз", "[Наследие] Сведения: Полоз", "  Вид: вещь мастера",
					"  Код: veldar:great_serpent, прежний код: dyrnir", "  Ступень: 1 «очнулась»", "  Владелец: " + x.name(),
					"  Допуск: " + y.name(), "  Экземпляр: " + entry.instance());
				expect(helper, server, console, "veldar info valgrim", "[Наследие] Сведения: Суховей", "  Вид: не выдана",
					"  Код: veldar:dry_wind, прежний код: valgrim");

				p.setItemSlot(EquipmentSlot.MAINHAND, serpent);
				expect(helper, server, admin(p), "veldar info", "[Наследие] Сведения: Полоз", "  Вид: вещь мастера",
					"  Код: veldar:great_serpent, прежний код: dyrnir", "  Ступень: 1 «очнулась»", "  Гнёзда: нет", "  Владелец: " + x.name(),
					"  Допуск: " + y.name(), "  Память: нет", "  Зарубок: 1", "  Сезон: 1, схема: 1", "  Экземпляр: " + entry.instance(),
					"  Последний держатель: " + p.getPlainTextName());
				ItemStack twin = serpent.copy();
				ArtifactData twinData = Artifacts.data(serpent);
				twin.set(VeldarComponents.ARTIFACT, new ArtifactData(twinData.schema(), UUID.randomUUID(), twinData.master(), twinData.stage(),
					twinData.sockets(), twinData.owner(), twinData.allowed(), twinData.accessRevision(), twinData.season()));
				p.setItemSlot(EquipmentSlot.MAINHAND, twin);
				TestUtil.Reply twinReply = TestUtil.command(server, admin(p), "veldar info hand");
				helper.assertTrue(twinReply.succeeded() && twinReply.lines().get(1).equals("  Вид: двойник"), "a twin: " + twinReply);

				ItemStack sword = TestUtil.framed(helper, Items.DIAMOND_SWORD, p.nameAndId());
				p.setItemSlot(EquipmentSlot.MAINHAND, sword);
				ArtifactData framed = Artifacts.data(sword);
				expect(helper, server, admin(p), "veldar info рука", "[Наследие] Сведения: " + sword.getHoverName().getString(), "  Вид: артефакт",
					"  Код: minecraft:diamond_sword", "  Ступень: 0 «спит»", "  Гнёзда: пусто, пусто", "  Владелец: " + p.getPlainTextName(),
					"  Допуск: никто", "  Память: нет", "  Зарубок: 1", "  Сезон: 1, схема: 1", "  Экземпляр: " + framed.instance());
				p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(VeldarItems.WINDFALL));
				expect(helper, server, admin(p), "veldar info", "[Наследие] Сведения: Бурелом", "  Вид: пустая",
					"  Код: veldar:windfall, прежний код: hrodvar");
				// A held master nobody owns, and one whose id the table does not know
				ItemStack lost = TestUtil.master(helper, "dry_wind", x);
				registry.restore(TestUtil.id("dry_wind"), null);
				p.setItemSlot(EquipmentSlot.MAINHAND, lost);
				TestUtil.Reply unissued = TestUtil.command(server, admin(p), "veldar info");
				helper.assertTrue(unissued.succeeded() && unissued.lines().subList(1, 3).equals(List.of("  Вид: не выдана",
					"  Код: veldar:dry_wind, прежний код: valgrim")), "a held unissued master: " + unissued);
				ItemStack odd = serpent.copy();
				ArtifactData oddData = Artifacts.data(serpent);
				odd.set(VeldarComponents.ARTIFACT, new ArtifactData(oddData.schema(), UUID.randomUUID(), Optional.of(unknown), 0,
					oddData.sockets(), oddData.owner(), oddData.allowed(), oddData.accessRevision(), oddData.season()));
				p.setItemSlot(EquipmentSlot.MAINHAND, odd);
				TestUtil.Reply notInTable = TestUtil.command(server, admin(p), "veldar info");
				helper.assertTrue(notInTable.succeeded() && notInTable.lines().subList(1, 3).equals(List.of("  Вид: нет в таблице",
					"  Код: veldar:not_in_table")), "a held id the table does not know: " + notInTable);
				expectFailure(helper, server, admin(p), "veldar owner hand " + x.name(), "В руке вещь мастера, которой нет в таблице: veldar:not_in_table.");
				expectFailure(helper, server, admin(p), "veldar give рука", "Выдать можно только вещь мастера по имени.");

				p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.STICK));
				expectFailure(helper, server, admin(p), "veldar info", "В руке не артефакт.");
				p.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
				expectFailure(helper, server, admin(p), "veldar info", "Возьми вещь в основную руку.");
				expectFailure(helper, server, console, "veldar info", "Команда только для игрока.");

				registry.restore(unknown, new MasterEntry(UUID.randomUUID(), Optional.empty(), List.of(), 0, 1, 0L, Optional.empty()));
				expect(helper, server, console, "veldar list", "[Наследие] Вещи мастеров:", "  Железное Сердце: ещё не выдавали",
					"  Ночница: владелец - " + y.name() + ", допуск - никто, ступень 1 «очнулась»", "  Буревестник: ещё не выдавали", "  Звездопад: ещё не выдавали",
					"  Суховей: ещё не выдавали", "  Змееуст: ещё не выдавали",
					"  Полоз: владелец - " + x.name() + ", допуск - " + y.name() + ", ступень 1 «очнулась», последний держатель - " + p.getPlainTextName(),
					"  Бурелом: ещё не выдавали", "  Гул Земли: ещё не выдавали", "  Путеводная Звезда: ещё не выдавали",
					"  veldar:not_in_table: нет в таблице вещей мастеров, молчит.");
			}, allPaths());
		} finally {
			TestUtil.registry(helper).restore(unknown, null);
			p.getInventory().clearContent();
		}
		helper.succeed();
	}

	// memory sets a counter of the held artifact (the primary one by default), and the loadout goes stale
	@GameTest
	public void memorySet(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		try {
			TestUtil.withMasters(helper, () -> {
				ItemStack serpent = TestUtil.master(helper, "great_serpent", p.nameAndId());
				p.setItemSlot(EquipmentSlot.MAINHAND, serpent);
				LoadoutService.get(p);
				expect(helper, server, admin(p), "veldar memory 1000", "[Наследие] Полоз: память 1000, уровень 2.");
				helper.assertValueEqual(Artifacts.memory(p.getMainHandItem()).get(MemoryCounter.ORES_MINED), 1000, Component.literal("primary counter"));
				helper.assertTrue(LoadoutService.isDirty(p), "the loadout is stale after memory");
				LoadoutService.get(p);
				expect(helper, server, admin(p), "veldar memory 7 kills", "[Наследие] Полоз: счётчик памяти kills - 7.");
				helper.assertValueEqual(Artifacts.memory(p.getMainHandItem()).get(MemoryCounter.KILLS), 7, Component.literal("a named counter"));
				helper.assertTrue(LoadoutService.isDirty(p), "stale again");
				// Suggestions: the definition's counter and those on the stack (Brigadier sorts them)
				List<String> suggested = server.getCommands().getDispatcher().getCompletionSuggestions(
					server.getCommands().getDispatcher().parse("veldar memory 5 ", admin(p))).join().getList().stream().map(Suggestion::getText).toList();
				helper.assertValueEqual(suggested, List.of(MemoryCounter.KILLS, MemoryCounter.ORES_MINED), Component.literal("counter suggestions"));
				expectFailure(helper, server, admin(p), "veldar memory 3 Bad", "Такого счётчика памяти быть не может: Bad.");

				ItemStack sword = TestUtil.framed(helper, Items.DIAMOND_SWORD, p.nameAndId());
				p.setItemSlot(EquipmentSlot.MAINHAND, sword);
				expect(helper, server, admin(p), "veldar memory 51", "[Наследие] " + sword.getHoverName().getString() + ": память 51, уровень 1.");
				// Sixteen counters: a seventeenth is refused, the stack keeps what it had
				ArtifactMemory full = ArtifactMemory.EMPTY;
				for (int i = 0; i < ArtifactMemory.MAX_COUNTERS; i++) full = full.set("counter_" + i, i);
				p.getMainHandItem().set(VeldarComponents.MEMORY, full);
				expectFailure(helper, server, admin(p), "veldar memory 5 extra", "У вещи уже шестнадцать счётчиков памяти, новый extra не добавить.");
				helper.assertValueEqual(Artifacts.memory(p.getMainHandItem()), full, Component.literal("memory unchanged"));
				p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(VeldarItems.WINDFALL));
				expectFailure(helper, server, admin(p), "veldar memory 5", "Возьми артефакт в основную руку.");
				p.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
				expectFailure(helper, server, admin(p), "veldar memory 5", "Возьми артефакт в основную руку.");
			}, "great_serpent");
		} finally {
			p.getInventory().clearContent();
		}
		helper.succeed();
	}

	// No negative memory (D22): the argument does not take it; 0 is fine
	@GameTest
	public void memoryNegativeRefused(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		try {
			ItemStack sword = TestUtil.framed(helper, Items.DIAMOND_SWORD, p.nameAndId());
			sword.set(VeldarComponents.MEMORY, ArtifactMemory.EMPTY.set(MemoryCounter.KILLS, 5));
			p.setItemSlot(EquipmentSlot.MAINHAND, sword);
			helper.assertFalse(TestUtil.command(server, admin(p), "veldar memory -5").succeeded(), "-5 refused");
			helper.assertFalse(TestUtil.parses(server, admin(p), "veldar memory -5"), "-5 does not parse");
			helper.assertValueEqual(Artifacts.memory(p.getMainHandItem()).get(MemoryCounter.KILLS), 5, Component.literal("unchanged"));
			expect(helper, server, admin(p), "veldar memory 0", "[Наследие] " + sword.getHoverName().getString() + ": память 0, уровень 0.");
			helper.assertValueEqual(Artifacts.memory(p.getMainHandItem()).get(MemoryCounter.KILLS), 0, Component.literal("zero"));
		} finally {
			p.getInventory().clearContent();
		}
		helper.succeed();
	}

	// cooldown-reset ends every cooldown of the sender or of an online player
	@GameTest
	public void cooldownResetClears(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		TestUtil.Connected b = TestUtil.connect(helper);
		try {
			TestUtil.withMasters(helper, () -> {
				PowerGrant grant = Powers.masterGrants(TestUtil.id("great_serpent")).stream().filter(g -> g.power().equals(BINDWEED)).findFirst().orElseThrow();
				ItemStack mine = TestUtil.master(helper, "great_serpent", p.nameAndId());
				CooldownService.start(PowerContext.of(p, mine, grant));
				CooldownService.start(PowerContext.of(b.player(), mine, grant));
				helper.assertFalse(CooldownService.ready(p, BINDWEED) || CooldownService.ready(b.player(), BINDWEED), "both cooling down");
				expect(helper, server, admin(p), "veldar cooldown-reset", "[Наследие] " + p.getPlainTextName() + ": перезарядки сброшены.");
				helper.assertTrue(CooldownService.ready(p, BINDWEED), "the sender's cooldowns are over");
				helper.assertFalse(p.getCooldowns().isOnCooldown(CooldownService.probe(BINDWEED)), "the display group is gone too");
				helper.assertFalse(CooldownService.ready(b.player(), BINDWEED), "the other player's still runs");
				expect(helper, server, console(server), "veldar cooldown-reset " + b.player().getPlainTextName(),
					"[Наследие] " + b.player().getPlainTextName() + ": перезарядки сброшены.");
				helper.assertTrue(CooldownService.ready(b.player(), BINDWEED), "the named player's cooldowns are over");
			}, "great_serpent");
		} finally {
			CooldownService.resetAll(p);
			CooldownService.resetAll(b.player());
			b.leave();
		}
		helper.succeed();
	}

	@GameTest
	public void tuneMasterLifecycle(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		UpgradeTable before = Upgrades.table();
		Identifier master = TestUtil.id("dry_wind");
		Identifier alpha = Identifier.parse("veldar-test:alpha");
		Identifier zeta = Identifier.parse("veldar-test:zeta");
		try {
			TestUtil.withMasters(helper, () -> {
				UpgradeLoader.reloadFrom(server.getResourceManager(), server.registryAccess());
				MasterRegistry registry = TestUtil.registry(helper);
				TestUtil.master(helper, "great_serpent", TestUtil.player());
				MasterEntry other = registry.entry(TestUtil.id("great_serpent"));
				registry.restore(TestUtil.id("lodestar"), null);
				CommandSourceStack console = console(server);
				CommandSourceStack op = admin(p);

				var dispatcher = server.getCommands().getDispatcher();
				List<String> masters = dispatcher.getCompletionSuggestions(dispatcher.parse("veldar tune ", console)).join().getList()
					.stream().map(Suggestion::getText).toList();
				helper.assertTrue(masters.contains("dry_wind"), "master suggestions: " + masters);
				List<String> tuning = dispatcher.getCompletionSuggestions(dispatcher.parse("veldar tune dry_wind ", console)).join().getList()
					.stream().map(Suggestion::getText).toList();
				helper.assertValueEqual(tuning, List.of("all", alpha.toString(), zeta.toString()), Component.literal("tuning suggestions"));
				for (String command : List.of("veldar tune dry_wind veldar-test:alpha", "veldar tune dry_wind veldar-test:alpha force",
						"veldar tune dry_wind all", "veldar tune dry_wind all force")) {
					helper.assertTrue(TestUtil.parses(server, console, command), command + " parses");
				}
				helper.assertFalse(TestUtil.parses(server, console, "veldar tune dry_wind veldar-test:alpha forced"), "only literal force is last");

				expectFailure(helper, server, console, "veldar tune lodestar veldar-test:alpha force",
					"Вещь мастера Путеводная Звезда ещё не выдана. Выдать: /veldar give lodestar <ник>");
				helper.assertTrue(registry.entry(TestUtil.id("lodestar")) == null, "an unissued master stays unissued");
				TestUtil.master(helper, "dry_wind", TestUtil.player());
				MasterEntry initial = registry.entry(master);
				expectFailure(helper, server, console, "veldar tune dry_wind veldar-test:alpha force",
					"Суховей: доводка veldar-test:alpha недоступна на текущей ступени.");
				expectFailure(helper, server, console, "veldar tune dry_wind veldar-test:missing force", "Суховей: неизвестная доводка veldar-test:missing.");
				helper.assertValueEqual(registry.entry(master), initial, Component.literal("failed tuning keeps the entry and revision"));
				helper.assertValueEqual(registry.entry(TestUtil.id("great_serpent")), other, Component.literal("failed tuning keeps another master"));

				expect(helper, server, console, "veldar stage dry_wind 2", "[Наследие] Суховей: ступень 2 «узнала руку».");
				expect(helper, server, console, "veldar tune dry_wind veldar-test:alpha", "[Наследие] Суховей: доводка veldar-test:alpha получена.");
				MasterEntry tuned = registry.entry(master);
				helper.assertTrue(tuned.tuning().contains(alpha), "alpha acquired");
				expectFailure(helper, server, op, "veldar tune dry_wind veldar-test:alpha", "Суховей: доводка veldar-test:alpha уже получена.");
				helper.assertValueEqual(registry.entry(master), tuned, Component.literal("repeat keeps the revision"));
				expectFailure(helper, server, console, "veldar tune dry_wind all", "Суховей: получены доступные доводки, остальным не хватает ступени.");
				helper.assertValueEqual(registry.entry(master), tuned, Component.literal("partial repeat is idempotent"));

				expect(helper, server, console, "veldar stage dry_wind 3", "[Наследие] Суховей: ступень 3 «помнит».");
				GRANTED.add(p.getUUID());
				CommandSourceStack permitted = p.createCommandSourceStack();
				helper.assertTrue(VeldarPermissions.isAdmin(permitted), "veldar:admin permission grants tune");
				expect(helper, server, permitted, "veldar tune dry_wind veldar-test:zeta force", "[Наследие] Суховей: доводка veldar-test:zeta получена.");
				MasterEntry complete = registry.entry(master);
				expectFailure(helper, server, console, "veldar tune dry_wind all force", "Суховей: все доступные доводки уже получены.");
				helper.assertValueEqual(registry.entry(master), complete, Component.literal("repeated all changes nothing"));

				TestUtil.master(helper, "dry_wind", TestUtil.player(), 3);
				expect(helper, server, op, "veldar tune dry_wind all", "[Наследие] Суховей: все доступные доводки получены.");
				helper.assertValueEqual(registry.entry(master).tuning(), Set.of(alpha, zeta), Component.literal("all acquires every published tuning"));
				helper.assertValueEqual(registry.entry(TestUtil.id("great_serpent")), other, Component.literal("all leaves another master alone"));
			}, "dry_wind", "great_serpent", "lodestar");
		} finally {
			GRANTED.remove(p.getUUID());
			Upgrades.restore(before);
			p.getInventory().clearContent();
		}
		helper.succeed();
	}

	// From the console, commands that default to the sender want a nickname; hand commands and memory want a player
	@GameTest
	public void consoleNeedsNick(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		CommandSourceStack console = console(server);
		expectFailure(helper, server, console, "veldar give Полоз", "Из консоли укажи ник: /veldar give <вещь> [1-3] <ник> [reissue]");
		expectFailure(helper, server, console, "veldar give Полоз reissue", "Из консоли укажи ник: /veldar give <вещь> [1-3] <ник> [reissue]");
		expectFailure(helper, server, console, "veldar frame", "Из консоли укажи ник: /veldar frame <ник>");
		expectFailure(helper, server, console, "veldar access", "Из консоли укажи ник: /veldar access <ник>");
		expectFailure(helper, server, console, "veldar cooldown-reset", "Из консоли укажи ник: /veldar cooldown-reset <ник>");
		NameAndId y = TestUtil.known(server);
		for (String command : List.of("veldar memory 3", "veldar owner hand " + y.name(), "veldar allow hand " + y.name(),
				"veldar deny hand " + y.name(), "veldar stage hand 1", "veldar info", "veldar info hand")) {
			expectFailure(helper, server, console, command, "Команда только для игрока.");
		}
		// The console's help has no keybinds: a keybind flattened on the server would print its raw id
		TestUtil.Reply help = TestUtil.command(server, console, "veldar help");
		helper.assertTrue(help.succeeded() && help.lines().get(1).equals(
			"  Способность артефакта - сила вещи в руке, иначе сила брони."), "console help: " + help);
		helper.assertTrue(help.lines().stream().noneMatch(line -> line.contains("key.veldar")), "no raw key ids: " + help);
		helper.succeed();
	}

	// A player who is no admin: every admin subcommand is missing (refused, does not parse); help works without admin lines
	@GameTest
	public void nonAdminRefused(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		TestUtil.withMasters(helper, () -> {
			MasterRegistry registry = TestUtil.registry(helper);
			ItemStack held = TestUtil.framed(helper, Items.DIAMOND_SWORD, p.nameAndId());
			p.setItemSlot(EquipmentSlot.MAINHAND, held);
			MasterEntry before = registry.entry(TestUtil.id("great_serpent"));
			CommandSourceStack plain = p.createCommandSourceStack();
			helper.assertFalse(VeldarPermissions.isAdmin(plain), "a plain player");
			String me = p.getPlainTextName();
			List<String> commands = new ArrayList<>(List.of("veldar give Полоз", "veldar give Полоз " + me + " reissue", "veldar frame",
				"veldar owner Полоз " + me, "veldar owner hand " + me, "veldar allow all " + me, "veldar deny all " + me, "veldar stage Полоз 1",
				"veldar stage hand 3", "veldar tune dry_wind veldar-test:alpha force", "veldar tune dry_wind all", "veldar access", "veldar info Полоз", "veldar info", "veldar list", "veldar memory 1", "veldar cooldown-reset",
				"veldar mana", "veldar mana " + me, "veldar mana " + me + " set 5", "veldar mana " + me + " add 5", "veldar mana " + me + " full",
				"veldar mana " + me + " reserve", "veldar mana stats", "veldar mana stats " + me, "veldar mana " + me + " stats",
				"veldar mana " + me + " growth clear", "veldar mana " + me + " growth awakening on", "veldar hearth", "veldar hearth give", "veldar hearth give " + me, "veldar hearth clear", "veldar dev all",
				"veldar dev cooldown bindweed"));
			for (String command : commands) {
				helper.assertFalse(TestUtil.command(server, plain, command).succeeded(), command + " must be refused");
				helper.assertFalse(TestUtil.parses(server, plain, command), command + " must not parse");
			}
			helper.assertTrue(Objects.equals(registry.entry(TestUtil.id("great_serpent")), before), "the registry is unchanged");
			helper.assertValueEqual(Artifacts.data(p.getMainHandItem()).stage(), 0, Component.literal("the held artifact is unchanged"));
			helper.assertTrue(Artifacts.memory(p.getMainHandItem()).counters().isEmpty(), "no memory written");

			// Help: the player part only, with the keys as keybinds (the client shows the bound keys)
			for (String command : List.of("veldar help", "veldar")) {
				List<Component> components = new ArrayList<>();
				TestUtil.Reply help = TestUtil.command(server, plain, command, components);
				helper.assertTrue(help.succeeded() && help.lines().size() == 7, command + ": " + help);
				helper.assertValueEqual(help.lines().subList(4, 7), List.of("  /veldar help - эта справка.",
					"  Владелец и допуск вещи видны в её подсказке.", "  /veldar hud <что> <значение> - настройки флакона."), Component.literal(command + " player lines"));
				helper.assertTrue(keybind(components.get(1), "key.veldar.ability") && keybind(components.get(2), "key.veldar.armor_ability")
					&& keybind(components.get(3), "key.veldar.reserve_1"), "X, Z and H are keybinds");
				helper.assertTrue(help.lines().stream().noneMatch(line -> line.contains("/veldar give")), "no admin lines: " + help);
			}
		}, "great_serpent");
		p.getInventory().clearContent();
		helper.succeed();
	}

	// Admins get the admin lines; every command a help line names is a subcommand of the tree
	@GameTest
	public void helpAdminVsPlayer(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		List<Component> components = new ArrayList<>();
		TestUtil.Reply help = TestUtil.command(server, admin(p), "veldar help", components);
		helper.assertTrue(help.succeeded(), "help: " + help);
		helper.assertValueEqual(help.lines().getFirst(), "[Наследие] Наследие Велдаров: клавиши и команды", Component.literal("header"));
		helper.assertTrue(keybind(components.get(1), "key.veldar.ability") && keybind(components.get(2), "key.veldar.armor_ability")
			&& keybind(components.get(3), "key.veldar.reserve_1"), "keybinds");
		helper.assertValueEqual(help.lines().subList(4, help.lines().size()), List.of(
			"  /veldar help - эта справка.",
			"  Владелец и допуск вещи видны в её подсказке.",
			"  /veldar hud <что> <значение> - настройки флакона.",
			"  /veldar give <вещь> [1-3] [ник] [reissue] - вручить вещь.",
			"  /veldar frame [ник] - сделать артефакт из вещи в руке.",
			"  /veldar owner <вещь> <ник> - назначить владельца.",
			"  /veldar allow <вещь|all> <ник> - дать допуск.",
			"  /veldar deny <вещь|all> <ник> - забрать допуск и владение.",
			"  /veldar stage <вещь> <ступень> - выставить ступень.",
			"  /veldar tune <вещь> <доводка|all> [force] - доводки.",
			"  /veldar access [ник] - к чему допущен игрок.",
			"  /veldar info [вещь], /veldar list - сведения о вещах.",
			"  /veldar memory <число> [счётчик] - память вещи в руке.",
			"  /veldar cooldown-reset [ник] - сбросить перезарядки.",
			"  /veldar mana <ник> [set|add|full|reserve|stats|growth]",
			"  /veldar hearth [give [ник]|clear] - Последний Очаг."), Component.literal("admin help"));
		// A click on a help line types the command up to its first placeholder; each names a subcommand of the tree
		CommandNode<CommandSourceStack> root = server.getCommands().getDispatcher().getRoot().getChild(Texts.CMD_ROOT);
		List<String> clicks = new ArrayList<>();
		for (Component line : components) clicks.addAll(TestUtil.clickCommands(line));
		helper.assertValueEqual(clicks.size(), 16, Component.literal("commands named in the admin help: " + clicks));
		for (String click : clicks) {
			String[] words = click.substring(1).trim().split(" ");
			helper.assertTrue(words[0].equals(Texts.CMD_ROOT) && root.getChild(words[1]) != null, click + " names a subcommand");
		}
		helper.assertTrue(clicks.contains("/veldar list") && TestUtil.parses(server, admin(p), "/veldar list"), "the full command parses");

		TestUtil.Reply player = TestUtil.command(server, p.createCommandSourceStack(), "veldar help");
		helper.assertValueEqual(player.lines(), help.lines().subList(0, 7), Component.literal("a player gets the first seven lines"));
		helper.succeed();
	}

	/**
	 * The whole admin help fits the 20 rows of the chat at its default width (0.2.5; the client test counts the rows the chat
	 * really draws, with the real font: «the admin help takes 20 of 20 chat rows»). The server has no font, so this is its
	 * estimate, calibrated on that measurement: a row holds a line of up to 60 characters (the longest line that fitted, the
	 * «deny» line, is 60 characters and 320 px; the lines of 55 to 59 take 281 to 306 px), and a longer one wraps. The count is the
	 * lines plus the wraps; a line added, or one grown past a row, breaks it. Adding a help line means shortening another first.
	 */
	@GameTest
	public void adminHelpFitsTwentyChatRows(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		TestUtil.Reply help = TestUtil.command(server, admin(p), "veldar help");
		int rows = 0;
		for (String line : help.lines()) {
			// The server prints the keybinds as their raw ids; the client shows the one letter of the key
			String plain = (line.startsWith("[Наследие] ") ? line.substring("[Наследие] ".length()) : line).replaceAll("key\\.veldar\\.[a-z_0-9]+", "Я");
			rows += (plain.length() + 59) / 60;
			helper.assertTrue(plain.length() <= 60, "a help line of " + plain.length() + " characters would wrap: " + plain);
		}
		helper.assertTrue(rows <= 20, "the admin help takes " + rows + " rows of 20");
		helper.assertTrue(help.lines().size() <= 20, "and has " + help.lines().size() + " lines");
		TestUtil.Reply player = TestUtil.command(server, p.createCommandSourceStack(), "veldar help");
		helper.assertTrue(player.lines().size() == 7, "the player's help is 7 lines: " + player.lines().size());
		helper.succeed();
	}

	/**
	 * The tree a client gets (encoded and decoded): only help and hud under /veldar for a player; every subcommand, with the two
	 * target types, once opped (vanilla resends it) or granted veldar:admin (the watch resends it); back on removal.
	 */
	@GameTest
	public void treeFollowsAdmin(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.Connected a = TestUtil.connect(helper);
		ServerPlayer player = a.player();
		List<String> admin = new ArrayList<>(ADMIN_SUBCOMMANDS);
		admin.add(Texts.CMD_HELP);
		admin.add(Texts.CMD_HUD);
		if (FabricLoader.getInstance().isDevelopmentEnvironment()) admin.add(Texts.CMD_DEV);
		List<String> adminTree = admin.stream().sorted().toList();
		// What everyone has: help, and the flask's settings (0.2.5), which his own client answers
		List<String> playerTree = List.of(Texts.CMD_HELP, Texts.CMD_HUD);
		try {
			helper.assertValueEqual(subcommands(server, a.sent()), playerTree, Component.literal("the join tree of a player"));

			TestUtil.op(server, player.nameAndId(), LevelBasedPermissionSet.GAMEMASTER);
			List<Object> opped = a.sent();
			helper.assertValueEqual(subcommands(server, opped), adminTree, Component.literal("opped: vanilla resends the tree"));
			RootCommandNode<CommandSourceStack> tree = decoded(server, opped);
			CommandNode<CommandSourceStack> veldar = tree.getChild(Texts.CMD_ROOT);
			helper.assertTrue(argumentType(veldar.getChild(Texts.CMD_GIVE).getChild(VeldarCommands.ARG_TARGET)) instanceof TargetArgument,
				"give takes veldar:target");
			helper.assertTrue(argumentType(veldar.getChild(Texts.CMD_ALLOW).getChild(VeldarCommands.ARG_TARGET)) instanceof TargetOrAllArgument,
				"allow takes veldar:target_or_all");
			helper.assertTrue(veldar.getCommand() != null && veldar.getChild(Texts.CMD_HELP).getCommand() != null, "/veldar and help run");
			TestUtil.deop(server, player.nameAndId());
			helper.assertValueEqual(subcommands(server, a.sent()), playerTree, Component.literal("deopped"));

			GRANTED.add(player.getUUID());
			helper.assertTrue(VeldarCommands.watchAdmins(server) >= 1, "the watch saw the new permission");
			helper.assertValueEqual(subcommands(server, a.sent()), adminTree, Component.literal("granted veldar:admin"));
			helper.assertValueEqual(VeldarCommands.watchAdmins(server), 0, Component.literal("nothing changed since"));
			GRANTED.remove(player.getUUID());
			VeldarCommands.watchAdmins(server);
			helper.assertValueEqual(subcommands(server, a.sent()), playerTree, Component.literal("permission taken"));
		} finally {
			GRANTED.remove(player.getUUID());
			TestUtil.deop(server, player.nameAndId());
			a.leave();
		}
		helper.succeed();
	}

	/**
	 * Who hears a change: the sender gets the reply once, every other online admin the same line, the log too. Under
	 * `execute as` the reply still goes to the sender (once), and the player it ran as is told like any other admin.
	 */
	@GameTest
	public void reportsReachEachAdminOnce(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.Connected a = TestUtil.connect(helper);
		TestUtil.Connected b = TestUtil.connect(helper);
		try {
			TestUtil.withMasters(helper, () -> {
				ServerPlayer sender = a.player();
				ServerPlayer other = b.player();
				TestUtil.op(server, sender.nameAndId(), LevelBasedPermissionSet.GAMEMASTER);
				TestUtil.op(server, other.nameAndId(), LevelBasedPermissionSet.GAMEMASTER);
				TestUtil.master(helper, "great_serpent", TestUtil.player());
				NameAndId y = TestUtil.known(server);
				NameAndId z = TestUtil.known(server);
				String otherName = other.getPlainTextName();
				List<List<String>> runs = List.of(
					List.of("veldar owner Полоз " + y.name(), "[Наследие] Полоз: владелец - " + y.name() + ", ступень 1."),
					List.of("veldar allow Полоз " + z.name(), "[Наследие] Полоз: допуск - " + z.name() + "."),
					List.of("veldar deny Полоз " + z.name(), "[Наследие] Полоз: допуск - никто."),
					List.of("veldar stage Полоз 3", "[Наследие] Полоз: ступень 3 «помнит»."),
					List.of("veldar cooldown-reset " + otherName, "[Наследие] " + otherName + ": перезарядки сброшены."));
				a.sent();
				b.sent();
				for (List<String> run : runs) {
					server.getCommands().performPrefixedCommand(sender.createCommandSourceStack(), run.get(0));
					heardOnce(helper, a, b, run.get(0), run.get(1));
				}

				ItemStack sword = TestUtil.framed(helper, Items.DIAMOND_SWORD, other.nameAndId());
				other.setItemSlot(EquipmentSlot.MAINHAND, sword);
				String name = sword.getHoverName().getString();
				String command = "execute as " + other.getUUID() + " run veldar owner hand " + y.name();
				server.getCommands().performPrefixedCommand(sender.createCommandSourceStack(), command);
				heardOnce(helper, a, b, command, "[Наследие] " + name + ": владелец - " + y.name() + ", ступень 0.");
				helper.assertTrue(Artifacts.data(other.getMainHandItem()).isOwner(y.id()), "the stack of the player it ran as");
				// From the console every online admin hears it, the player it ran as included
				command = "execute as " + other.getUUID() + " run veldar stage hand 1";
				server.getCommands().performPrefixedCommand(console(server), command);
				heardOnce(helper, a, b, command, "[Наследие] " + name + ": ступень 1 «очнулась».");
			}, "great_serpent");
		} finally {
			TestUtil.deop(server, a.player().nameAndId());
			TestUtil.deop(server, b.player().nameAndId());
			a.leave();
			b.leave();
		}
		helper.succeed();
	}

	// Both admins got the line once since the last look, and the log has it last
	private static void heardOnce(GameTestHelper helper, TestUtil.Connected a, TestUtil.Connected b, String command, String line) {
		helper.assertValueEqual(chats(a.sent()), List.of(line), Component.literal(command + ": the sender"));
		helper.assertValueEqual(chats(b.sent()), List.of(line), Component.literal(command + ": the other admin"));
		helper.assertValueEqual(AdminChannel.recent().getLast(), line.substring("[Наследие] ".length()), Component.literal(command + ": the log"));
	}

	/**
	 * Profile arguments: exactly one player (a selector that finds several is refused); suggestions are the online
	 * names and every name the registry keeps, so an offline owner completes too.
	 */
	@GameTest
	public void profiles(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.Connected a = TestUtil.connect(helper);
		TestUtil.Connected b = TestUtil.connect(helper);
		try {
			TestUtil.withMasters(helper, () -> {
				NameAndId offline = TestUtil.known(server);
				TestUtil.master(helper, "great_serpent", offline);
				MasterEntry before = TestUtil.registry(helper).entry(TestUtil.id("great_serpent"));
				int online = server.getPlayerList().getPlayerCount();
				expectFailure(helper, server, console(server), "veldar allow great_serpent @a", "Нужен ровно один игрок, а нашлось: " + online + ".");
				helper.assertValueEqual(TestUtil.registry(helper).entry(TestUtil.id("great_serpent")), before, Component.literal("nobody allowed"));
				expect(helper, server, console(server), "veldar allow great_serpent @p[name=" + a.player().getPlainTextName() + "]",
					"[Наследие] Полоз: допуск - " + a.player().getPlainTextName() + ".");

				var dispatcher = server.getCommands().getDispatcher();
				List<String> names = dispatcher.getCompletionSuggestions(dispatcher.parse("veldar owner Полоз ", console(server))).join().getList()
					.stream().map(Suggestion::getText).toList();
				helper.assertTrue(names.containsAll(List.of(offline.name(), a.player().getPlainTextName(), b.player().getPlainTextName())),
					"online names and the registry's: " + names);
			}, "great_serpent");
		} finally {
			a.leave();
			b.leave();
		}
		helper.succeed();
	}

	/**
	 * The reply format the user approved on 16.10: a reply that names a master reads «Имя: поле - значение», so no word
	 * has to agree with the name. Every approved example, by its exact text, with the example names.
	 */
	@GameTest
	public void replyFormat(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.Connected anya = TestUtil.connect(helper, "Аня");
		FakePlayer admin = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		try {
			TestUtil.withMasters(helper, () -> {
				MasterRegistry registry = TestUtil.registry(helper);
				registry.restore(TestUtil.id("great_serpent"), null);
				registry.restore(TestUtil.id("night_hag"), null);
				CommandSourceStack console = console(server);
				// A Cyrillic nickname reaches the player argument quoted
				String target = "\"Аня\"";
				expect(helper, server, console, "veldar give Полоз " + target, "[Наследие] Полоз: владелец - Аня, ступень 1.");
				expectFailure(helper, server, console, "veldar give Полоз " + target,
					"Полоз: уже есть владелец - Аня. Выдать новую: /veldar give great_serpent Аня reissue");
				expect(helper, server, console, "veldar give Полоз " + target + " reissue",
					"[Наследие] Полоз: владелец - Аня, ступень 1. Прежняя копия замолчала.");

				TestUtil.known(server, "Боря");
				TestUtil.known(server, "Вера");
				expect(helper, server, console, "veldar owner Полоз Боря", "[Наследие] Полоз: владелец - Боря, ступень 1.");
				expect(helper, server, console, "veldar owner Полоз Аня", "[Наследие] Полоз: владелец - Аня, ступень 1.");
				expect(helper, server, console, "veldar owner Полоз Вера", "[Наследие] Полоз: владелец - Вера, ступень 1.");
				expect(helper, server, console, "veldar allow Полоз Аня", "[Наследие] Полоз: допуск - Аня.");
				expect(helper, server, console, "veldar allow Полоз Боря", "[Наследие] Полоз: допуск - Аня, Боря.");
				expect(helper, server, console, "veldar deny Полоз Аня", "[Наследие] Полоз: допуск - Боря.");
				expect(helper, server, console, "veldar deny Полоз Боря", "[Наследие] Полоз: допуск - никто.");
				expect(helper, server, console, "veldar stage Полоз 3", "[Наследие] Полоз: ступень 3 «помнит».");
				// Deny takes the ownership too; an issued master with no owner left
				expect(helper, server, console, "veldar deny Полоз Вера", "[Наследие] Полоз: владелец - никто, допуск - никто.");
				expectFailure(helper, server, console, "veldar give Полоз " + target,
					"Полоз: копия уже выдана, владельца нет. Выдать новую: /veldar give great_serpent Аня reissue");

				// access: owned first, marked, then the masters the player is only allowed to
				expect(helper, server, console, "veldar owner Полоз Аня", "[Наследие] Полоз: владелец - Аня, ступень 1.");
				expectFailure(helper, server, console, "veldar allow Полоз Аня", "Полоз: владелец - Аня, допуск не нужен.");
				TestUtil.master(helper, "night_hag", TestUtil.known(server, "Вера"));
				expect(helper, server, console, "veldar allow Ночница Аня", "[Наследие] Ночница: допуск - Аня.");
				expect(helper, server, console, "veldar access Аня", "[Наследие] Аня: допуск - Полоз (владелец), Ночница.");
				expect(helper, server, console, "veldar access Боря", "[Наследие] Боря: допуска нет.");
				expect(helper, server, console, "veldar cooldown-reset " + target, "[Наследие] Аня: перезарядки сброшены.");

				// memory and adopt work on the held stack of the sender
				admin.setItemSlot(EquipmentSlot.MAINHAND, stacksOf(anya.player(), VeldarItems.GREAT_SERPENT).getFirst().copy());
				expect(helper, server, admin(admin), "veldar memory 120", "[Наследие] Полоз: память 120, уровень 1.");
				registry.restore(TestUtil.id("great_serpent"), null);
				admin.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(VeldarItems.GREAT_SERPENT));
				expect(helper, server, admin(admin), "veldar owner hand Аня", "[Наследие] Полоз: пустая копия стала настоящей, владелец - Аня.");
			}, "great_serpent", "night_hag");
		} finally {
			anya.leave();
			admin.getInventory().clearContent();
		}
		helper.succeed();
	}

	private static CommandSourceStack console(MinecraftServer server) {
		return server.createCommandSourceStack();
	}

	private static CommandSourceStack admin(ServerPlayer player) {
		return player.createCommandSourceStack().withPermission(LevelBasedPermissionSet.GAMEMASTER);
	}

	private static String[] allPaths() {
		return Masters.all().stream().map(MasterDef::path).toArray(String[]::new);
	}

	// The command succeeds with exactly these lines
	private static void expect(GameTestHelper helper, MinecraftServer server, CommandSourceStack source, String command, String... lines) {
		helper.assertValueEqual(TestUtil.command(server, source, command), new TestUtil.Reply(true, Arrays.asList(lines)), Component.literal(command));
	}

	// The command fails, and its first line is this (a parse error adds the context line)
	private static void expectFailure(GameTestHelper helper, MinecraftServer server, CommandSourceStack source, String command, String first) {
		TestUtil.Reply reply = TestUtil.command(server, source, command);
		helper.assertTrue(!reply.succeeded() && !reply.lines().isEmpty() && reply.lines().getFirst().equals(first),
			command + ": expected the failure «" + first + "», got " + reply);
	}

	private static List<ItemStack> stacksOf(ServerPlayer player, Item item) {
		List<ItemStack> out = new ArrayList<>();
		Inventory inventory = player.getInventory();
		for (int i = 0; i < inventory.getContainerSize(); i++) {
			if (inventory.getItem(i).is(item)) out.add(inventory.getItem(i));
		}
		return out;
	}

	private static List<ItemEntity> serpentsNear(GameTestHelper helper) {
		return TestUtil.itemsNear(helper, new BlockPos(2, 1, 2), 4).stream().filter(e -> e.getItem().is(VeldarItems.GREAT_SERPENT)).toList();
	}

	// Every slot of the main inventory taken
	private static void fill(Inventory inventory) {
		for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) inventory.setItem(i, new ItemStack(Items.DIRT, 64));
	}

	private static List<String> chats(List<Object> sent) {
		return TestUtil.Connected.only(sent, ClientboundSystemChatPacket.class).stream().filter(packet -> !packet.overlay())
			.map(packet -> packet.content().getString()).toList();
	}

	// The last tree sent, through the packet codec as a client receives it
	private static RootCommandNode<CommandSourceStack> decoded(MinecraftServer server, List<Object> sent) {
		List<ClientboundCommandsPacket> trees = TestUtil.Connected.only(sent, ClientboundCommandsPacket.class);
		if (trees.isEmpty()) throw new AssertionError("no command tree sent");
		FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
		ClientboundCommandsPacket.STREAM_CODEC.encode(buf, trees.getLast());
		ClientboundCommandsPacket packet = ClientboundCommandsPacket.STREAM_CODEC.decode(buf);
		return packet.getRoot(Commands.createValidationContext(server.registryAccess()), NODES);
	}

	private static List<String> subcommands(MinecraftServer server, List<Object> sent) {
		CommandNode<CommandSourceStack> veldar = decoded(server, sent).getChild(Texts.CMD_ROOT);
		return veldar == null ? List.of() : veldar.getChildren().stream().map(CommandNode::getName).sorted().toList();
	}

	private static @Nullable ArgumentType<?> argumentType(@Nullable CommandNode<CommandSourceStack> node) {
		return node instanceof ArgumentCommandNode<CommandSourceStack, ?> argument ? argument.getType() : null;
	}

	// A help line: the indent, then the translatable line whose first argument is the keybind
	private static boolean keybind(Component line, String key) {
		for (Component part : line.getSiblings()) {
			if (part.getContents() instanceof TranslatableContents translatable && translatable.getArgs().length > 0
				&& translatable.getArgs()[0] instanceof Component arg && arg.getContents().equals(new KeybindContents(key))) {
				return true;
			}
		}
		return false;
	}
}
