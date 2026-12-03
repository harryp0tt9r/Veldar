package dev.veldar.test;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.fabric.api.permission.v1.PermissionContext;
import net.fabricmc.fabric.api.permission.v1.PermissionEvents;
import net.fabricmc.fabric.api.permission.v1.PermissionNode;

import dev.veldar.VeldarPermissions;
import dev.veldar.access.AccessResult;
import dev.veldar.access.AccessService;
import dev.veldar.access.Reconciler;
import dev.veldar.access.StrangerGuard;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Grant;
import dev.veldar.data.MasterRegistry;
import dev.veldar.item.VeldarComponents;
import dev.veldar.master.MasterService;
import dev.veldar.text.AdminChannel;
import dev.veldar.text.Texts;

// Who a stack answers to (§2.8), the stranger rules of A45 (no hit, no mining, no use, worn pieces slip off; twins and
// blanks for everyone; admins too, D15), refusal notices and their windows, and who counts as an admin (A56)
public class AccessGameTest {
	// Players this test grants veldar:admin through the permission API, as LuckPerms would
	private static final Set<UUID> PERMITTED = ConcurrentHashMap.newKeySet();

	static {
		PermissionEvents.ON_REQUEST.register(new PermissionEvents.OnRequest() {
			@Override
			public <T> @Nullable T handlePermissionRequest(PermissionContext context, PermissionNode<T> permission) {
				if (!permission.key().equals(VeldarPermissions.ADMIN) || !PERMITTED.contains(context.uuid())) return null;
				@SuppressWarnings("unchecked")
				T granted = (T) Boolean.TRUE;
				return granted;
			}
		});
	}

	@GameTest
	public void matrix(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		Identifier id = TestUtil.id("dry_wind");
		TestUtil.withMasters(helper, () -> {
			MasterRegistry registry = TestUtil.registry(helper);
			NameAndId owner = TestUtil.player();
			NameAndId allowed = TestUtil.player();
			NameAndId stranger = TestUtil.player();
			ItemStack sword = TestUtil.master(helper, "dry_wind", owner);
			MasterService.allow(server, id, allowed);
			expect(helper, registry, owner, sword, AccessResult.GRANTED, "master owner");
			expect(helper, registry, allowed, sword, AccessResult.GRANTED, "master allowed");
			expect(helper, registry, stranger, sword, AccessResult.DENIED, "master stranger");
			expect(helper, registry, owner, twinOf(sword), AccessResult.TWIN, "twin for its snapshot owner");
			expect(helper, registry, owner, unknownId(sword), AccessResult.TWIN, "unknown id");
			expect(helper, registry, owner, new ItemStack(TestUtil.def("dry_wind").item()), AccessResult.BLANK, "blank master");

			ItemStack framed = TestUtil.framed(helper, Items.DIAMOND_SWORD, owner);
			expect(helper, registry, owner, framed, AccessResult.GRANTED, "player artifact owner");
			expect(helper, registry, stranger, framed, AccessResult.DENIED, "player artifact stranger");
			ArtifactData fd = framed.get(VeldarComponents.ARTIFACT);
			framed.set(VeldarComponents.ARTIFACT, fd.withAccess(fd.owner(), List.of(Grant.of(allowed)), fd.accessRevision() + 1));
			expect(helper, registry, allowed, framed, AccessResult.GRANTED, "player artifact allowed");
			expect(helper, registry, owner, new ItemStack(Items.DIAMOND_SWORD), AccessResult.NOT_ARTIFACT, "plain sword");
			helper.assertFalse(AccessService.isMasterStack(framed), "a player artifact is no master stack");
			helper.assertTrue(AccessService.isMasterStack(sword) && AccessService.isMasterStack(new ItemStack(TestUtil.def("lodestar").item())),
				"genuine and blank are master stacks");

			// The snapshot never decides: deny and setOwner act at once, wherever the stack is
			MasterService.deny(server, id, allowed.id());
			expect(helper, registry, allowed, sword, AccessResult.DENIED, "denied allowed");
			MasterService.deny(server, id, owner.id());
			expect(helper, registry, owner, sword, AccessResult.DENIED, "deny takes ownership");
			helper.assertTrue(registry.entry(id).owner().isEmpty(), "no owner after deny");
			MasterService.setOwner(server, id, stranger);
			expect(helper, registry, stranger, sword, AccessResult.GRANTED, "new owner");
			expect(helper, registry, owner, sword, AccessResult.DENIED, "old owner keeps nothing");

			// canUse brings the snapshot up to date first
			FakePlayer holder = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			MasterService.setOwner(server, id, holder.nameAndId());
			helper.assertValueEqual(AccessService.canUse(holder, sword), AccessResult.GRANTED, Component.literal("canUse"));
			helper.assertValueEqual(sword.get(VeldarComponents.ARTIFACT).owner(), Optional.of(Grant.of(holder)), Component.literal("snapshot followed"));
			helper.assertValueEqual(sword.get(VeldarComponents.ARTIFACT).stage(), 1, Component.literal("snapshot stage followed"));
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void strangerCannotAttack(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withMasters(helper, () -> {
			FakePlayer owner = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			FakePlayer stranger = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			FakePlayer creative = TestUtil.fakePlayer(helper, GameType.CREATIVE);
			ItemStack sword = TestUtil.master(helper, "dry_wind", owner.nameAndId());

			stranger.setItemSlot(EquipmentSlot.MAINHAND, sword.copy());
			assertNoHit(helper, stranger, "stranger");
			helper.assertValueEqual(noticeKey(stranger), Texts.DENY, Component.literal("stranger notice"));
			creative.setItemSlot(EquipmentSlot.MAINHAND, sword.copy());
			assertNoHit(helper, creative, "creative stranger");

			owner.setItemSlot(EquipmentSlot.MAINHAND, sword.copy());
			assertHit(helper, owner, "owner");
			MasterService.allow(server, TestUtil.id("dry_wind"), stranger.nameAndId());
			assertHit(helper, stranger, "allowed player");

			// A twin and a blank are silent for everyone, the snapshot's own owner included
			owner.setItemSlot(EquipmentSlot.MAINHAND, twinOf(sword));
			assertNoHit(helper, owner, "twin");
			helper.assertValueEqual(noticeKey(owner), Texts.TWIN, Component.literal("twin notice"));
			owner.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(TestUtil.def("dry_wind").item()));
			assertNoHit(helper, owner, "blank");
			helper.assertValueEqual(noticeKey(owner), Texts.BLANK, Component.literal("blank notice"));
			// Control: a plain sword hits
			stranger.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.NETHERITE_SWORD));
			assertHit(helper, stranger, "plain sword");
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void strangerCannotMine(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		BlockPos rel = new BlockPos(1, 1, 1);
		BlockPos pos = helper.absolutePos(rel);
		TestUtil.withMasters(helper, () -> {
			FakePlayer owner = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			FakePlayer stranger = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			FakePlayer creative = TestUtil.fakePlayer(helper, GameType.CREATIVE);
			ItemStack pickaxe = TestUtil.master(helper, "great_serpent", owner.nameAndId());
			helper.setBlock(rel, Blocks.STONE);

			stranger.setItemSlot(EquipmentSlot.MAINHAND, pickaxe.copy());
			helper.assertValueEqual(AttackBlockCallback.EVENT.invoker().interact(stranger, level, InteractionHand.MAIN_HAND, pos, Direction.UP),
				InteractionResult.FAIL, Component.literal("mining does not start"));
			helper.assertFalse(stranger.gameMode.destroyBlock(pos), "the stranger's break is refused");
			helper.assertBlockPresent(Blocks.STONE, rel);
			helper.assertValueEqual(noticeKey(stranger), Texts.DENY, Component.literal("stranger notice"));
			// Creative breaks at once on START_DESTROY_BLOCK: refused there too (no creative exception)
			creative.setItemSlot(EquipmentSlot.MAINHAND, pickaxe.copy());
			startDestroy(creative, pos, level);
			helper.assertBlockPresent(Blocks.STONE, rel);

			owner.setItemSlot(EquipmentSlot.MAINHAND, pickaxe.copy());
			helper.assertValueEqual(AttackBlockCallback.EVENT.invoker().interact(owner, level, InteractionHand.MAIN_HAND, pos, Direction.UP),
				InteractionResult.PASS, Component.literal("the owner starts mining"));
			// Twin and blank, even in the snapshot owner's hand
			owner.setItemSlot(EquipmentSlot.MAINHAND, twinOf(pickaxe));
			helper.assertFalse(owner.gameMode.destroyBlock(pos), "twin breaks nothing");
			owner.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(TestUtil.def("great_serpent").item()));
			helper.assertFalse(owner.gameMode.destroyBlock(pos), "blank breaks nothing");
			helper.assertBlockPresent(Blocks.STONE, rel);

			owner.setItemSlot(EquipmentSlot.MAINHAND, pickaxe.copy());
			helper.assertTrue(owner.gameMode.destroyBlock(pos), "the owner breaks");
			helper.assertBlockPresent(Blocks.AIR, rel);
			// Control for the creative path: the owner in creative breaks at once
			helper.setBlock(rel, Blocks.STONE);
			owner.setGameMode(GameType.CREATIVE);
			startDestroy(owner, pos, level);
			helper.assertBlockPresent(Blocks.AIR, rel);
		}, "great_serpent");
		TestUtil.itemsNear(helper, rel, 4).forEach(ItemEntity::discard);
		helper.succeed();
	}

	@GameTest
	public void strangerCannotUse(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		BlockPos rel = new BlockPos(1, 1, 1);
		BlockPos pos = helper.absolutePos(rel);
		BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
		TestUtil.withMasters(helper, () -> {
			FakePlayer owner = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			FakePlayer stranger = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			ItemStack bow = TestUtil.master(helper, "snake_tongue", owner.nameAndId());
			ItemStack star = TestUtil.master(helper, "lodestar", owner.nameAndId());
			ItemStack axe = TestUtil.master(helper, "windfall", owner.nameAndId());
			owner.getInventory().setItem(9, new ItemStack(Items.ARROW, 4));
			stranger.getInventory().setItem(9, new ItemStack(Items.ARROW, 4));

			// The bow does not draw
			stranger.setItemSlot(EquipmentSlot.MAINHAND, bow.copy());
			helper.assertValueEqual(use(stranger, InteractionHand.MAIN_HAND), InteractionResult.FAIL, Component.literal("stranger bow"));
			helper.assertFalse(stranger.isUsingItem(), "the stranger's bow does not draw");
			helper.assertValueEqual(noticeKey(stranger), Texts.DENY, Component.literal("bow notice"));
			stranger.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
			stranger.setItemSlot(EquipmentSlot.OFFHAND, bow.copy());
			use(stranger, InteractionHand.OFF_HAND);
			helper.assertFalse(stranger.isUsingItem(), "nor from the other hand");
			stranger.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
			owner.setItemSlot(EquipmentSlot.MAINHAND, bow.copy());
			use(owner, InteractionHand.MAIN_HAND);
			helper.assertTrue(owner.isUsingItem() && owner.getUseItem().is(TestUtil.def("snake_tongue").item()), "the owner draws");
			helper.assertFalse(StrangerGuard.enforceUse(owner), "the owner's draw goes on");
			// Control: the owner's full draw shoots on release
			drawFully(owner);
			owner.releaseUsingItem();
			helper.assertValueEqual(arrowsNear(helper).size(), 1, Component.literal("arrows after the owner's release"));
			arrowsNear(helper).forEach(Entity::discard);
			// The owner changes mid-draw: the release shoots nothing, before any sweep
			use(owner, InteractionHand.MAIN_HAND);
			drawFully(owner);
			MasterService.setOwner(level.getServer(), TestUtil.id("snake_tongue"), stranger.nameAndId());
			owner.releaseUsingItem();
			helper.assertTrue(arrowsNear(helper).isEmpty(), "a bow that stopped answering mid-draw shoots nothing");
			helper.assertValueEqual(noticeKey(owner), Texts.DENY, Component.literal("release notice"));
			// A draw that is not released is ended by the sweep
			MasterService.setOwner(level.getServer(), TestUtil.id("snake_tongue"), owner.nameAndId());
			use(owner, InteractionHand.MAIN_HAND);
			helper.assertTrue(owner.isUsingItem(), "drawn again");
			MasterService.setOwner(level.getServer(), TestUtil.id("snake_tongue"), stranger.nameAndId());
			Reconciler.sweep(level.getServer(), List.of(owner));
			helper.assertFalse(owner.isUsingItem(), "the draw stopped when the bow stopped answering");
			MasterService.setOwner(level.getServer(), TestUtil.id("snake_tongue"), owner.nameAndId());

			// The star is not raised
			stranger.setItemSlot(EquipmentSlot.MAINHAND, star.copy());
			use(stranger, InteractionHand.MAIN_HAND);
			helper.assertFalse(stranger.isUsingItem(), "the stranger's star stays down");
			owner.setItemSlot(EquipmentSlot.MAINHAND, twinOf(star));
			use(owner, InteractionHand.MAIN_HAND);
			helper.assertFalse(owner.isUsingItem(), "a twin star stays down");
			owner.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(TestUtil.def("lodestar").item()));
			use(owner, InteractionHand.MAIN_HAND);
			helper.assertFalse(owner.isUsingItem(), "a blank star stays down");
			owner.setItemSlot(EquipmentSlot.MAINHAND, star.copy());
			helper.assertValueEqual(use(owner, InteractionHand.MAIN_HAND), InteractionResult.CONSUME, Component.literal("owner star"));
			helper.assertTrue(owner.isUsingItem(), "the owner raises the star");
			owner.stopUsingItem();

			// Use on a block: the stranger's axe strips nothing
			helper.setBlock(rel, Blocks.OAK_LOG);
			stranger.setItemSlot(EquipmentSlot.MAINHAND, axe.copy());
			stranger.gameMode.useItemOn(stranger, level, stranger.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
			helper.assertBlockPresent(Blocks.OAK_LOG, rel);
			owner.setItemSlot(EquipmentSlot.MAINHAND, axe.copy());
			owner.gameMode.useItemOn(owner, level, owner.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
			helper.assertBlockPresent(Blocks.STRIPPED_OAK_LOG, rel);
			helper.setBlock(rel, Blocks.AIR);
		}, "snake_tongue", "lodestar", "windfall");
		helper.succeed();
	}

	@GameTest
	public void wornArmorSlipsOff(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withMasters(helper, () -> {
			FakePlayer owner = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			FakePlayer stranger = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			FakePlayer allowed = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			ItemStack hag = TestUtil.master(helper, "night_hag", owner.nameAndId());
			MasterService.allow(server, TestUtil.id("night_hag"), allowed.nameAndId());

			// The equipment event queues the check; the end of the tick runs it
			stranger.setItemSlot(EquipmentSlot.HEAD, hag.copy());
			ServerEntityEvents.EQUIPMENT_CHANGE.invoker().onChange(stranger, EquipmentSlot.HEAD, ItemStack.EMPTY, stranger.getItemBySlot(EquipmentSlot.HEAD));
			helper.assertTrue(StrangerGuard.isPending(stranger), "queued by the equipment event");
			helper.assertTrue(StrangerGuard.enforceWorn(stranger), "moved off");
			helper.assertTrue(stranger.getItemBySlot(EquipmentSlot.HEAD).isEmpty(), "head is empty");
			helper.assertTrue(slotOf(stranger, hag) >= 0, "the helmet is in the inventory");
			helper.assertValueEqual(noticeKey(stranger), Texts.ARMOR_OFF_DENY, Component.literal("slip notice"));
			helper.assertFalse(StrangerGuard.enforceWorn(stranger), "nothing more to move");

			// Owner and allowed keep theirs
			owner.setItemSlot(EquipmentSlot.HEAD, hag.copy());
			helper.assertFalse(StrangerGuard.enforceWorn(owner), "owner keeps it");
			helper.assertFalse(owner.getItemBySlot(EquipmentSlot.HEAD).isEmpty(), "owner still wears it");
			allowed.setItemSlot(EquipmentSlot.HEAD, hag.copy());
			helper.assertFalse(StrangerGuard.enforceWorn(allowed), "allowed keeps it");

			// A twin and a blank slip off the snapshot owner too
			ItemStack petrel = TestUtil.master(helper, "storm_petrel", owner.nameAndId());
			owner.setItemSlot(EquipmentSlot.LEGS, twinOf(petrel));
			owner.setItemSlot(EquipmentSlot.FEET, new ItemStack(TestUtil.def("starfall").item()));
			helper.assertTrue(StrangerGuard.enforceWorn(owner), "twin and blank moved");
			helper.assertTrue(owner.getItemBySlot(EquipmentSlot.LEGS).isEmpty() && owner.getItemBySlot(EquipmentSlot.FEET).isEmpty(), "legs and feet empty");
			helper.assertFalse(owner.getItemBySlot(EquipmentSlot.HEAD).isEmpty(), "the genuine helmet stays");
			helper.assertValueEqual(noticeKey(owner), Texts.ARMOR_OFF_SILENT, Component.literal("silent slip notice"));

			// The sweep does it as well
			FakePlayer swept = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			swept.setItemSlot(EquipmentSlot.HEAD, hag.copy());
			Reconciler.sweep(server, List.of(swept));
			helper.assertTrue(swept.getItemBySlot(EquipmentSlot.HEAD).isEmpty() && slotOf(swept, hag) >= 0, "the sweep moved it");

			// A full inventory in survival: dropped at the feet, and it never despawns (ItemEntity.INFINITE_LIFETIME)
			FakePlayer full = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			for (int i = 0; i < 36; i++) full.getInventory().setItem(i, new ItemStack(Items.DIRT));
			ItemStack heart = TestUtil.master(helper, "iron_heart", owner.nameAndId());
			full.setItemSlot(EquipmentSlot.CHEST, heart.copy());
			helper.assertTrue(StrangerGuard.enforceWorn(full), "survival: moved");
			helper.assertTrue(full.getItemBySlot(EquipmentSlot.CHEST).isEmpty(), "survival: chest empty");
			List<ItemEntity> dropped = TestUtil.itemsNear(helper, new BlockPos(2, 1, 2), 3).stream().filter(e -> sameUuid(e.getItem(), heart)).toList();
			helper.assertValueEqual(dropped.size(), 1, Component.literal("survival: one dropped chestplate"));
			helper.assertValueEqual(dropped.getFirst().getAge(), -32768, Component.literal("survival: the drop never despawns"));
			helper.assertValueEqual(noticeKey(full), Texts.ARMOR_DROP_DENY, Component.literal("survival: drop notice"));
			dropped.forEach(ItemEntity::discard);

			// Creative with a full inventory: the creative pickup of a stack that does not fit deletes it, so no plain item
			// gives up its slot and the drop is meant for someone else: the registry owner of a genuine master
			FakePlayer creative = TestUtil.fakePlayer(helper, GameType.CREATIVE);
			for (int i = 0; i < 36; i++) creative.getInventory().setItem(i, new ItemStack(i == 35 ? Items.STONE : Items.DIRT));
			creative.setItemSlot(EquipmentSlot.CHEST, heart.copy());
			helper.assertTrue(StrangerGuard.enforceWorn(creative), "creative: moved");
			helper.assertTrue(creative.getItemBySlot(EquipmentSlot.CHEST).isEmpty(), "creative: chest empty");
			helper.assertTrue(creative.getInventory().getItem(35).is(Items.STONE), "creative: the last plain item keeps its slot");
			helper.assertTrue(TestUtil.itemsNear(helper, new BlockPos(2, 1, 2), 3).stream().noneMatch(e -> e.getItem().is(Items.STONE) || e.getItem().is(Items.DIRT)),
				"creative: no plain item dropped");
			List<ItemEntity> creativeDrop = TestUtil.itemsNear(helper, new BlockPos(2, 1, 2), 3).stream().filter(e -> sameUuid(e.getItem(), heart)).toList();
			helper.assertValueEqual(creativeDrop.size(), 1, Component.literal("creative: one dropped chestplate"));
			helper.assertValueEqual(noticeKey(creative), Texts.ARMOR_DROP_DENY, Component.literal("creative: drop notice"));
			// Once the pickup delay is over (fake players are not ticked, so their touch is called here): the wearer's
			// touch leaves the drop alone, the owner's takes it
			ItemEntity drop = creativeDrop.getFirst();
			drop.setNoPickUpDelay();
			drop.playerTouch(creative);
			helper.assertTrue(drop.isAlive() && drop.getItem().getCount() == 1, "creative: the wearer's pickup does not delete the drop");
			helper.assertTrue(creative.getInventory().getItem(35).is(Items.STONE), "creative: the inventory is unchanged");
			drop.playerTouch(owner);
			helper.assertTrue(drop.isRemoved() && slotOf(owner, heart) >= 0, "creative: the owner picks the chestplate up");
			// A blank has no owner: nobody picks it up, it waits for an admin and never despawns
			creative.setItemSlot(EquipmentSlot.FEET, new ItemStack(TestUtil.def("starfall").item()));
			helper.assertTrue(StrangerGuard.enforceWorn(creative), "creative blank: moved");
			List<ItemEntity> blankDrop = TestUtil.itemsNear(helper, new BlockPos(2, 1, 2), 3).stream()
				.filter(e -> e.getItem().is(TestUtil.def("starfall").item())).toList();
			helper.assertValueEqual(blankDrop.size(), 1, Component.literal("creative blank: one drop"));
			blankDrop.getFirst().setNoPickUpDelay();
			blankDrop.getFirst().playerTouch(creative);
			blankDrop.getFirst().playerTouch(owner);
			helper.assertTrue(blankDrop.getFirst().isAlive(), "creative blank: no one picks it up");
			helper.assertValueEqual(blankDrop.getFirst().getAge(), -32768, Component.literal("creative blank: the drop never despawns"));
			helper.assertValueEqual(noticeKey(creative), Texts.ARMOR_DROP_SILENT, Component.literal("creative blank: drop notice"));
			blankDrop.forEach(ItemEntity::discard);
		}, "night_hag", "storm_petrel", "iron_heart");
		helper.succeed();
	}

	/**
	 * The equipment event queues the wearer and the end of the tick moves the piece. A fake player is in no player list,
	 * so neither the start-of-tick check nor the sweep visits it: only that flush can pass this test.
	 */
	@GameTest
	public void equipmentEventFlushedAtTickEnd(GameTestHelper helper) {
		Item blank = TestUtil.def("night_hag").item();
		FakePlayer wearer = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		wearer.setItemSlot(EquipmentSlot.HEAD, new ItemStack(blank));
		ServerEntityEvents.EQUIPMENT_CHANGE.invoker().onChange(wearer, EquipmentSlot.HEAD, ItemStack.EMPTY, wearer.getItemBySlot(EquipmentSlot.HEAD));
		helper.assertTrue(StrangerGuard.isPending(wearer), "queued by the equipment event");
		helper.assertTrue(wearer.getItemBySlot(EquipmentSlot.HEAD).is(blank), "worn until the end of the tick");
		helper.runAfterDelay(1, () -> {
			helper.assertTrue(wearer.getItemBySlot(EquipmentSlot.HEAD).isEmpty(), "head empty after the tick");
			helper.assertTrue(wearer.getInventory().getItem(0).is(blank), "the blank is in the first slot");
			helper.assertFalse(StrangerGuard.isPending(wearer), "the queue is empty");
			helper.assertValueEqual(noticeKey(wearer), Texts.ARMOR_OFF_SILENT, Component.literal("slip notice"));
			helper.succeed();
		});
	}

	/**
	 * Online players: a piece put on between two ticks comes off at the start of the next tick, before the level tick and
	 * the equipment detection. The mock player is in the player list, and the piece goes on in a tick whose end runs no
	 * sweep; the equipment detection of the next tick comes after the start, so only the start-of-tick check can pass.
	 */
	@GameTest
	@SuppressWarnings("removal") // the mock player is the only ServerPlayer that joins the player list here
	public void startOfTickCheck(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		Item blank = TestUtil.def("starfall").item();
		ServerPlayer online = helper.makeMockServerPlayerInLevel();
		Runnable equip = () -> online.setItemSlot(EquipmentSlot.FEET, new ItemStack(blank));
		Runnable check = () -> {
			try {
				helper.assertTrue(online.getItemBySlot(EquipmentSlot.FEET).isEmpty(), "feet empty at the next tick");
				helper.assertTrue(online.getInventory().getItem(0).is(blank), "the blank is in the first slot");
				helper.assertValueEqual(noticeKey(online), Texts.ARMOR_OFF_SILENT, Component.literal("slip notice"));
			} finally {
				// The mock player joined the real player list: leave nobody behind
				online.getInventory().clearContent();
				server.getPlayerList().remove(online);
			}
			helper.succeed();
		};
		if (server.getTickCount() % Reconciler.SWEEP_PERIOD != 0) {
			equip.run();
			helper.runAfterDelay(1, check);
		} else {
			helper.runAfterDelay(1, equip);
			helper.runAfterDelay(2, check);
		}
	}

	@GameTest
	public void noticesThrottled(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer stranger = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			ItemStack sword = TestUtil.master(helper, "dry_wind", TestUtil.player());
			stranger.setItemSlot(EquipmentSlot.MAINHAND, sword.copy());
			helper.assertTrue(AccessService.lastNotice(stranger.getUUID()) == null, "no notice yet");
			helper.assertValueEqual(StrangerGuard.refuseHeld(stranger, stranger.getMainHandItem()), InteractionResult.FAIL, Component.literal("first"));
			helper.assertValueEqual(AccessService.lastNotice(stranger.getUUID()).count(), 1, Component.literal("one notice"));
			for (int i = 0; i < 5; i++) StrangerGuard.refuseHeld(stranger, stranger.getMainHandItem());
			helper.assertValueEqual(AccessService.lastNotice(stranger.getUUID()).count(), 1, Component.literal("repeats within the window are dropped"));
			stranger.setItemSlot(EquipmentSlot.MAINHAND, twinOf(sword));
			StrangerGuard.refuseHeld(stranger, stranger.getMainHandItem());
			AccessService.Notice notice = AccessService.lastNotice(stranger.getUUID());
			helper.assertValueEqual(notice.count(), 2, Component.literal("another notice goes out"));
			helper.assertValueEqual(notice.key(), Texts.TWIN, Component.literal("twin notice"));
			// A plain item is never refused
			stranger.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.NETHERITE_SWORD));
			helper.assertValueEqual(StrangerGuard.refuseHeld(stranger, stranger.getMainHandItem()), InteractionResult.PASS, Component.literal("plain"));
		}, "dry_wind");
		helper.succeed();
	}

	// The same refusal goes out again once its window has passed, and so does an admin report
	@GameTest(maxTicks = AccessService.NOTICE_WINDOW + 20)
	public void throttleWindowsExpire(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		// A blank master: no registry state has to live across ticks
		FakePlayer holder = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		holder.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(TestUtil.def("windfall").item()));
		StrangerGuard.refuseHeld(holder, holder.getMainHandItem());
		StrangerGuard.refuseHeld(holder, holder.getMainHandItem());
		helper.assertValueEqual(AccessService.lastNotice(holder.getUUID()).count(), 1, Component.literal("one notice within the window"));
		String key = "window:" + UUID.randomUUID();
		int window = 5;
		Component report = Component.literal("Проверка окна отчёта");
		helper.assertTrue(AdminChannel.sendThrottled(server, key, window, report), "first report");
		helper.assertFalse(AdminChannel.sendThrottled(server, key, window, report), "repeat within the window dropped");
		helper.runAfterDelay(window + 1, () -> helper.assertTrue(AdminChannel.sendThrottled(server, key, window, report), "report again after the window"));
		helper.runAfterDelay(AccessService.NOTICE_WINDOW + 1, () -> {
			StrangerGuard.refuseHeld(holder, holder.getMainHandItem());
			AccessService.Notice notice = AccessService.lastNotice(holder.getUUID());
			helper.assertValueEqual(notice.count(), 2, Component.literal("notices after the window"));
			helper.assertValueEqual(notice.key(), Texts.BLANK, Component.literal("blank notice"));
			helper.succeed();
		});
	}

	/**
	 * D15: an admin holding a master that does not answer to them is refused like anyone, whether an operator of level 2,
	 * granted veldar:admin, or an operator in creative. Admin rights open admin commands only.
	 */
	@GameTest
	public void adminsHaveNoBypass(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		ServerLevel level = helper.getLevel();
		BlockPos rel = new BlockPos(1, 1, 1);
		BlockPos pos = helper.absolutePos(rel);
		FakePlayer op = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		FakePlayer permitted = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		FakePlayer creativeOp = TestUtil.fakePlayer(helper, GameType.CREATIVE);
		TestUtil.withMasters(helper, () -> {
			try {
				TestUtil.op(server, op.nameAndId(), LevelBasedPermissionSet.GAMEMASTER);
				TestUtil.op(server, creativeOp.nameAndId(), LevelBasedPermissionSet.GAMEMASTER);
				PERMITTED.add(permitted.getUUID());
				NameAndId owner = TestUtil.player();
				ItemStack sword = TestUtil.master(helper, "dry_wind", owner);
				ItemStack pickaxe = TestUtil.master(helper, "great_serpent", owner);
				ItemStack bow = TestUtil.master(helper, "snake_tongue", owner);
				helper.setBlock(rel, Blocks.STONE);
				for (FakePlayer admin : List.of(op, permitted, creativeOp)) {
					String who = admin == op ? "op" : admin == permitted ? "veldar:admin" : "creative op";
					helper.assertTrue(VeldarPermissions.isAdmin(admin), who + " is an admin");
					admin.setItemSlot(EquipmentSlot.MAINHAND, sword.copy());
					assertNoHit(helper, admin, who);
					helper.assertValueEqual(noticeKey(admin), Texts.DENY, Component.literal(who + ": deny notice"));
					admin.setItemSlot(EquipmentSlot.MAINHAND, pickaxe.copy());
					helper.assertValueEqual(AttackBlockCallback.EVENT.invoker().interact(admin, level, InteractionHand.MAIN_HAND, pos, Direction.UP),
						InteractionResult.FAIL, Component.literal(who + ": mining does not start"));
					startDestroy(admin, pos, level);
					helper.assertFalse(admin.gameMode.destroyBlock(pos), who + ": the break is refused");
					helper.assertBlockPresent(Blocks.STONE, rel);
					admin.getInventory().setItem(9, new ItemStack(Items.ARROW, 4));
					admin.setItemSlot(EquipmentSlot.MAINHAND, bow.copy());
					helper.assertValueEqual(use(admin, InteractionHand.MAIN_HAND), InteractionResult.FAIL, Component.literal(who + ": bow"));
					helper.assertFalse(admin.isUsingItem(), who + ": the bow does not draw");
				}
				helper.setBlock(rel, Blocks.AIR);
			} finally {
				TestUtil.deop(server, op.nameAndId());
				TestUtil.deop(server, creativeOp.nameAndId());
				PERMITTED.remove(permitted.getUUID());
			}
		}, "dry_wind", "great_serpent", "snake_tongue");
		helper.succeed();
	}

	@GameTest
	public void permissions(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		// Operator status is looked up by profile, so a fake player works as well as a connected one
		FakePlayer mock = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		FakePlayer permitted = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		FakePlayer plain = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		try {
			helper.assertFalse(VeldarPermissions.isAdmin(mock), "a plain player is no admin");
			TestUtil.op(server, mock.nameAndId(), LevelBasedPermissionSet.MODERATOR);
			helper.assertFalse(VeldarPermissions.isAdmin(mock), "op level 1 is not enough");
			TestUtil.op(server, mock.nameAndId(), LevelBasedPermissionSet.GAMEMASTER);
			helper.assertTrue(VeldarPermissions.isAdmin(mock), "op level 2 is an admin");
			helper.assertTrue(VeldarPermissions.isAdmin(mock.createCommandSourceStack()), "and so is its command source");
			TestUtil.deop(server, mock.nameAndId());
			helper.assertFalse(VeldarPermissions.isAdmin(mock), "deopped");

			helper.assertFalse(VeldarPermissions.isAdmin(permitted), "no permission yet");
			PERMITTED.add(permitted.getUUID());
			helper.assertTrue(VeldarPermissions.isAdmin(permitted), "veldar.admin through the permission API");
			helper.assertTrue(VeldarPermissions.isAdmin(permitted.createCommandSourceStack()), "also as a command source");
			helper.assertFalse(VeldarPermissions.isAdmin(plain), "another player stays plain");
			helper.assertTrue(VeldarPermissions.isAdmin(server.createCommandSourceStack()), "the console");
		} finally {
			TestUtil.deop(server, mock.nameAndId());
			PERMITTED.remove(permitted.getUUID());
		}
		helper.succeed();
	}

	private static void expect(GameTestHelper helper, MasterRegistry registry, NameAndId who, ItemStack stack, AccessResult expected, String what) {
		helper.assertValueEqual(AccessService.check(who.id(), stack, registry), expected, Component.literal(what));
	}

	// The same master id on a foreign instance: what a reissue leaves behind
	static ItemStack twinOf(ItemStack genuine) {
		ItemStack twin = genuine.copy();
		ArtifactData d = genuine.get(VeldarComponents.ARTIFACT);
		twin.set(VeldarComponents.ARTIFACT, new ArtifactData(d.schema(), UUID.randomUUID(), d.master(), d.stage(), d.sockets(), d.owner(),
			d.allowed(), d.accessRevision(), d.season()));
		return twin;
	}

	private static ItemStack unknownId(ItemStack genuine) {
		ItemStack stack = genuine.copy();
		ArtifactData d = genuine.get(VeldarComponents.ARTIFACT);
		stack.set(VeldarComponents.ARTIFACT, new ArtifactData(d.schema(), d.instance(), Optional.of(TestUtil.id("s2_test")), d.stage(),
			d.sockets(), d.owner(), d.allowed(), d.accessRevision(), d.season()));
		return stack;
	}

	private static String noticeKey(ServerPlayer player) {
		AccessService.Notice notice = AccessService.lastNotice(player.getUUID());
		return notice == null ? "(none)" : notice.key();
	}

	private static void assertNoHit(GameTestHelper helper, FakePlayer attacker, String what) {
		Zombie zombie = helper.spawnWithNoFreeWill(EntityTypes.ZOMBIE, new BlockPos(1, 1, 1));
		float before = zombie.getHealth();
		attacker.attack(zombie);
		helper.assertValueEqual(zombie.getHealth(), before, Component.literal(what + ": zombie health"));
		zombie.discard();
	}

	private static void assertHit(GameTestHelper helper, FakePlayer attacker, String what) {
		Zombie zombie = helper.spawnWithNoFreeWill(EntityTypes.ZOMBIE, new BlockPos(1, 1, 1));
		float before = zombie.getHealth();
		attacker.attack(zombie);
		helper.assertTrue(zombie.getHealth() < before, what + " hits: " + zombie.getHealth() + " of " + before);
		zombie.discard();
	}

	private static InteractionResult use(FakePlayer player, InteractionHand hand) {
		return player.gameMode.useItem(player, player.level(), player.getItemInHand(hand), hand);
	}

	private static void startDestroy(FakePlayer player, BlockPos pos, ServerLevel level) {
		player.gameMode.handleBlockBreakAction(pos, ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK, Direction.UP, level.getMaxY(), 0);
	}

	// A fake player is not ticked, so its use timer never runs: set it as after a full draw (20 ticks)
	private static void drawFully(FakePlayer player) {
		try {
			Field remaining = LivingEntity.class.getDeclaredField("useItemRemaining");
			remaining.setAccessible(true);
			remaining.setInt(player, player.getUseItem().getUseDuration(player) - 20);
		} catch (ReflectiveOperationException e) {
			throw new AssertionError("no field useItemRemaining", e);
		}
	}

	private static List<AbstractArrow> arrowsNear(GameTestHelper helper) {
		Vec3 c = Vec3.atCenterOf(helper.absolutePos(new BlockPos(2, 1, 2)));
		return helper.getLevel().getEntitiesOfClass(AbstractArrow.class, new AABB(c, c).inflate(6));
	}

	// The inventory slot holding this instance (by UUID: the snapshot may have been brought up to date), or -1
	private static int slotOf(ServerPlayer player, ItemStack instance) {
		for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
			if (sameUuid(player.getInventory().getItem(i), instance)) return i;
		}
		return -1;
	}

	private static boolean sameUuid(ItemStack a, ItemStack b) {
		ArtifactData da = a.get(VeldarComponents.ARTIFACT);
		ArtifactData db = b.get(VeldarComponents.ARTIFACT);
		return da != null && db != null && da.instance().equals(db.instance()) && a.is(b.getItem());
	}
}
