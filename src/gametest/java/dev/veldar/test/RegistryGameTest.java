package dev.veldar.test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.mojang.serialization.DynamicOps;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.SavedDataStorage;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;

import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.Veldar;
import dev.veldar.access.AccessResult;
import dev.veldar.access.AccessService;
import dev.veldar.access.Reconciler;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.ArtifactMemory;
import dev.veldar.artifact.ArtifactSchema;
import dev.veldar.artifact.Artifacts;
import dev.veldar.artifact.Grant;
import dev.veldar.artifact.Notch;
import dev.veldar.artifact.OpalData;
import dev.veldar.artifact.VeldarSeason;
import dev.veldar.block.BlockBreaker;
import dev.veldar.data.HearthData;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.item.VeldarComponents;
import dev.veldar.master.MasterDef;
import dev.veldar.master.MasterItems;
import dev.veldar.master.MasterService;
import dev.veldar.master.Masters;
import dev.veldar.net.MasterViewPayload;
import dev.veldar.power.LoadoutService;
import dev.veldar.recall.Recall;
import dev.veldar.rumble.WideDig;

// The world registry of the masters (veldar:masters) and the Hearth data: codecs, dirty marks, issue, owner, stage,
// adopt, the queries and the client view. Every test that touches the server's registry restores it in the same step.
public class RegistryGameTest {
	private static final Identifier IRON_HEART = Veldar.id("iron_heart");
	private static final Identifier LODESTAR = Veldar.id("lodestar");
	private static final Identifier NOT_IN_TABLE = Veldar.id("not_in_table");

	@GameTest
	public void codecRoundTrip(GameTestHelper helper) {
		Grant a = grant("Аня");
		Grant b = grant("Миша");
		Grant c = grant("Олег");
		MasterRegistry registry = new MasterRegistry();
		registry.issue(LODESTAR, b, UUID.randomUUID(), 77L);
		registry.deny(LODESTAR, b.id());
		registry.issue(IRON_HEART, a, UUID.randomUUID(), 1234L);
		registry.allow(IRON_HEART, b);
		registry.allow(IRON_HEART, c);
		registry.setStage(IRON_HEART, 3);
		registry.noteHolder(IRON_HEART, c);

		MasterRegistry back = TestUtil.nbtRoundTrip(helper, MasterRegistry.CODEC, registry);
		helper.assertValueEqual(back.entries(), registry.entries(), Component.literal("entries after NBT"));
		helper.assertValueEqual(List.copyOf(back.entries().keySet()), List.of(IRON_HEART, LODESTAR), Component.literal("table order"));
		MasterEntry heart = back.entry(IRON_HEART);
		helper.assertValueEqual(heart.owner(), Optional.of(a), Component.literal("owner"));
		helper.assertValueEqual(heart.allowed(), List.of(b, c), Component.literal("allowed"));
		helper.assertValueEqual(heart.stage(), 3, Component.literal("stage"));
		helper.assertValueEqual(heart.revision(), 4, Component.literal("revision: issue, two allows, stage"));
		helper.assertValueEqual(heart.issuedTick(), 1234L, Component.literal("issued tick"));
		helper.assertValueEqual(heart.lastHolder(), Optional.of(c), Component.literal("last holder"));
		helper.assertTrue(back.entry(LODESTAR).owner().isEmpty(), "deny took the owner away");

		// Stored under the namespaced id, as the design requires
		CompoundTag tag = (CompoundTag) MasterRegistry.CODEC.encodeStart(ops(helper), registry).getOrThrow();
		helper.assertValueEqual(tag.getCompoundOrEmpty("masters").keySet(), Set.of("veldar:iron_heart", "veldar:lodestar"),
			Component.literal("stored keys"));
		helper.assertValueEqual(tag.getInt("v"), Optional.of(MasterRegistry.FORMAT), Component.literal("format"));

		HearthData hearth = new HearthData();
		GlobalPos point = GlobalPos.of(helper.getLevel().dimension(), helper.absolutePos(new BlockPos(1, 1, 1)));
		hearth.set(point, a);
		HearthData hearthBack = TestUtil.nbtRoundTrip(helper, HearthData.CODEC, hearth);
		helper.assertValueEqual(hearthBack.point(), Optional.of(point), Component.literal("hearth point"));
		helper.assertValueEqual(hearthBack.keeper(), Optional.of(a), Component.literal("hearth keeper"));
		HearthData empty = TestUtil.nbtRoundTrip(helper, HearthData.CODEC, new HearthData());
		helper.assertTrue(empty.point().isEmpty() && empty.keeper().isEmpty(), "empty hearth data stays empty");
		helper.succeed();
	}

	@GameTest
	public void markDirty(GameTestHelper helper) {
		MasterRegistry r = new MasterRegistry();
		Grant a = grant("Аня");
		Grant b = grant("Миша");
		Grant c = grant("Олег");
		helper.assertFalse(r.isDirty(), "a fresh registry is clean");
		dirty(helper, r, "issue", () -> r.issue(IRON_HEART, a, UUID.randomUUID(), 5L));
		helper.assertValueEqual(r.entry(IRON_HEART).revision(), 1, Component.literal("first revision"));
		dirty(helper, r, "allow", () -> r.allow(IRON_HEART, b));
		clean(helper, r, "allow again", () -> r.allow(IRON_HEART, b));
		clean(helper, r, "allow the owner", () -> r.allow(IRON_HEART, a));
		dirty(helper, r, "allow under a new name", () -> r.allow(IRON_HEART, new Grant(b.id(), "Мишаня")));
		helper.assertValueEqual(r.entry(IRON_HEART).allowed(), List.of(new Grant(b.id(), "Мишаня")), Component.literal("renamed, not doubled"));
		dirty(helper, r, "set stage", () -> r.setStage(IRON_HEART, 3));
		clean(helper, r, "same stage", () -> r.setStage(IRON_HEART, 3));
		dirty(helper, r, "set owner", () -> r.setOwner(IRON_HEART, c));
		clean(helper, r, "same owner", () -> r.setOwner(IRON_HEART, c));
		dirty(helper, r, "deny", () -> r.deny(IRON_HEART, b.id()));
		clean(helper, r, "deny again", () -> r.deny(IRON_HEART, b.id()));
		int revision = r.entry(IRON_HEART).revision();
		helper.assertValueEqual(revision, 6, Component.literal("one revision per change"));
		dirty(helper, r, "note holder", () -> r.noteHolder(IRON_HEART, b));
		clean(helper, r, "same holder", () -> r.noteHolder(IRON_HEART, b));
		dirty(helper, r, "refresh names", () -> r.refreshNames(c.id(), "Олежка"));
		clean(helper, r, "same names", () -> r.refreshNames(c.id(), "Олежка"));
		helper.assertValueEqual(r.entry(IRON_HEART).owner(), Optional.of(new Grant(c.id(), "Олежка")), Component.literal("owner renamed"));
		helper.assertValueEqual(r.entry(IRON_HEART).revision(), revision, Component.literal("holder and names do not bump the revision"));
		dirty(helper, r, "restore", () -> r.restore(IRON_HEART, null));
		helper.assertTrue(r.entry(IRON_HEART) == null, "restore(null) removes");
		dirty(helper, r, "adopt", () -> r.adopt(IRON_HEART, UUID.randomUUID(), a, 1, 0L));
		clean(helper, r, "second adopt", () -> r.adopt(IRON_HEART, UUID.randomUUID(), b, 1, 0L));
		clean(helper, r, "no entry", () -> r.setOwner(LODESTAR, a));

		// The allowed list holds 16 players
		r.restore(LODESTAR, null);
		r.issue(LODESTAR, a, UUID.randomUUID(), 0L);
		for (int i = 0; i < ArtifactData.MAX_ALLOWED; i++) {
			helper.assertValueEqual(r.allow(LODESTAR, grant("Гость")), MasterRegistry.Change.CHANGED, Component.literal("allow " + i));
		}
		clean(helper, r, "allow past the limit", () -> helper.assertValueEqual(r.allow(LODESTAR, grant("Лишний")), MasterRegistry.Change.FULL,
			Component.literal("seventeenth")));
		helper.assertValueEqual(r.entry(LODESTAR).allowed().size(), ArtifactData.MAX_ALLOWED, Component.literal("still 16"));
		helper.assertValueEqual(TestUtil.nbtRoundTrip(helper, MasterRegistry.CODEC, r).entry(LODESTAR), r.entry(LODESTAR),
			Component.literal("a full list saves"));

		HearthData hearth = new HearthData();
		helper.assertFalse(hearth.isDirty(), "fresh hearth data is clean");
		hearth.set(GlobalPos.of(helper.getLevel().dimension(), BlockPos.ZERO), a);
		helper.assertTrue(hearth.isDirty(), "hearth set marks dirty");
		hearth.setDirty(false);
		hearth.clear();
		helper.assertTrue(hearth.isDirty(), "hearth clear marks dirty");
		helper.succeed();
	}

	// An id the table does not know decodes, is listed after the table's ids and is written back unchanged
	@GameTest
	public void unknownIdKept(GameTestHelper helper) {
		Grant a = grant("Аня");
		MasterRegistry r = new MasterRegistry();
		r.issue(NOT_IN_TABLE, a, UUID.randomUUID(), 9L);
		r.issue(Identifier.fromNamespaceAndPath("aaa", "zzz"), a, UUID.randomUUID(), 9L);
		r.issue(LODESTAR, a, UUID.randomUUID(), 9L);
		r.issue(IRON_HEART, a, UUID.randomUUID(), 9L);
		helper.assertValueEqual(List.copyOf(r.entries().keySet()),
			List.of(IRON_HEART, LODESTAR, Identifier.fromNamespaceAndPath("aaa", "zzz"), NOT_IN_TABLE), Component.literal("order"));
		MasterRegistry loaded = TestUtil.nbtRoundTrip(helper, MasterRegistry.CODEC, r);
		helper.assertValueEqual(loaded.entry(NOT_IN_TABLE), r.entry(NOT_IN_TABLE), Component.literal("unknown entry decoded"));
		MasterRegistry saved = TestUtil.nbtRoundTrip(helper, MasterRegistry.CODEC, loaded);
		helper.assertValueEqual(saved.entries(), r.entries(), Component.literal("survives a second save"));
		// A stack of the unknown id is invalid even for its snapshot owner
		ItemStack stack = new ItemStack(Items.NETHERITE_SWORD);
		stack.set(VeldarComponents.ARTIFACT, new ArtifactData(ArtifactSchema.CURRENT, r.entry(NOT_IN_TABLE).instance(), Optional.of(NOT_IN_TABLE),
			2, List.of(), Optional.of(a), List.of(), 1, VeldarSeason.CURRENT));
		helper.assertValueEqual(AccessService.check(a.id(), stack, r), AccessResult.INVALID, Component.literal("unknown id"));
		helper.succeed();
	}

	// R5: a malformed entry is dropped as the world loads it (resultOrPartial), the other entries stay
	@GameTest
	public void malformedEntryDropped(GameTestHelper helper) {
		Grant a = grant("Аня");
		MasterRegistry r = new MasterRegistry();
		r.issue(IRON_HEART, a, UUID.randomUUID(), 1L);
		r.issue(LODESTAR, a, UUID.randomUUID(), 1L);
		CompoundTag tag = (CompoundTag) MasterRegistry.CODEC.encodeStart(ops(helper), r).getOrThrow();
		CompoundTag broken = new CompoundTag();
		broken.put("instance", StringTag.valueOf("не uuid"));
		broken.put("stage", IntTag.valueOf(2));
		tag.getCompoundOrEmpty("masters").put("veldar:lodestar", broken);
		List<String> errors = new ArrayList<>();
		Optional<MasterRegistry> loaded = MasterRegistry.CODEC.parse(ops(helper), tag).resultOrPartial(errors::add);
		helper.assertTrue(loaded.isPresent(), "partial result present: " + errors);
		helper.assertFalse(errors.isEmpty(), "the broken entry is reported");
		helper.assertValueEqual(loaded.get().entry(IRON_HEART), r.entry(IRON_HEART), Component.literal("good entry kept"));
		helper.assertTrue(loaded.get().entry(LODESTAR) == null, "broken entry dropped");
		helper.succeed();
	}

	@GameTest
	public void issueAndReissue(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		MasterDef def = TestUtil.def("dry_wind");
		TestUtil.withMasters(helper, () -> {
			MasterRegistry registry = TestUtil.registry(helper);
			registry.restore(def.id(), null);
			NameAndId owner = TestUtil.player();
			MasterService.Issued first = MasterService.issue(server, def, owner).orElseThrow();
			ArtifactData d = first.stack().get(VeldarComponents.ARTIFACT);
			MasterEntry entry = registry.entry(def.id());
			helper.assertValueEqual(entry, first.entry(), Component.literal("returned entry"));
			helper.assertValueEqual(d.instance(), entry.instance(), Component.literal("the stack is the genuine instance"));
			helper.assertValueEqual(d.master(), Optional.of(def.id()), Component.literal("master id"));
			helper.assertValueEqual(d.owner(), Optional.of(Grant.of(owner)), Component.literal("owner"));
			helper.assertValueEqual(d.stage(), 1, Component.literal("issued at stage 1"));
			helper.assertValueEqual(d.stage(), MasterRegistry.ISSUED_STAGE, Component.literal("the issued stage constant"));
			helper.assertValueEqual(d.accessRevision(), entry.revision(), Component.literal("snapshot revision"));
			helper.assertTrue(first.stack().is(def.item()), "own item");
			helper.assertTrue(EnchantmentHelper.getItemEnchantmentLevel(TestUtil.regs(helper).lookupOrThrow(Registries.ENCHANTMENT)
				.getOrThrow(Enchantments.SHARPNESS), first.stack()) == 5, "Skript enchantments");
			Notch notch = Artifacts.notches(first.stack()).entries().getLast();
			helper.assertValueEqual(notch.kind(), Notch.ISSUED, Component.literal("issued notch"));
			helper.assertTrue(notch.pinned(), "issued notch is pinned");
			helper.assertValueEqual(notch.who(), Optional.of(owner.id()), Component.literal("notch who"));
			helper.assertValueEqual(notch.args(), List.of(owner.name()), Component.literal("notch args"));
			helper.assertValueEqual(AccessService.check(owner.id(), first.stack(), registry), AccessResult.GRANTED, Component.literal("owner"));

			// A second issue is refused and changes nothing
			helper.assertTrue(MasterService.issue(server, def, TestUtil.player()).isEmpty(), "second issue refused");
			helper.assertValueEqual(registry.entry(def.id()), entry, Component.literal("entry unchanged"));

			NameAndId next = TestUtil.player();
			MasterService.Issued second = MasterService.reissue(server, def, next);
			ArtifactData d2 = second.stack().get(VeldarComponents.ARTIFACT);
			helper.assertFalse(d2.instance().equals(d.instance()), "reissue mints a new instance");
			helper.assertValueEqual(registry.entry(def.id()).revision(), entry.revision() + 1, Component.literal("revision grew"));
			helper.assertValueEqual(AccessService.check(owner.id(), first.stack(), registry), AccessResult.DENIED, Component.literal("the previous owner lost access to the old stack"));
			helper.assertValueEqual(AccessService.check(next.id(), first.stack(), registry), AccessResult.GRANTED,
				Component.literal("the new owner can use the old stack"));
			helper.assertValueEqual(AccessService.check(next.id(), second.stack(), registry), AccessResult.GRANTED, Component.literal("new owner"));
			helper.assertValueEqual(AccessService.check(owner.id(), second.stack(), registry), AccessResult.DENIED, Component.literal("old owner"));
			helper.assertTrue(registry.markLost(def.id(), d2.instance()), "the second issuance is lost");
			helper.assertValueEqual(AccessService.check(next.id(), first.stack(), registry), AccessResult.INVALID,
				"the retired stack cannot borrow access from a lost primary");

			MasterService.Issued third = MasterService.reissue(server, def, next);
			helper.assertValueEqual(AccessService.check(next.id(), third.stack(), registry), AccessResult.GRANTED, "the fresh issuance grants access");
			helper.assertValueEqual(AccessService.check(next.id(), second.stack(), registry), AccessResult.INVALID,
				"the lost stack cannot borrow access from a later issuance");
			MasterViewPayload view = TestUtil.streamRoundTrip(MasterViewPayload.STREAM_CODEC, MasterViewPayload.of(registry));
			helper.assertFalse(view.exact(def.id(), d2.instance()).grants(next.id()), "the client also sees the older lost issuance");
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void setOwnerCapsStage(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		Identifier id = Veldar.id("windfall");
		TestUtil.withMasters(helper, () -> {
			MasterRegistry registry = TestUtil.registry(helper);
			NameAndId a = TestUtil.player();
			NameAndId b = TestUtil.player();
			NameAndId c = TestUtil.player();
			TestUtil.master(helper, "windfall", a);
			helper.assertValueEqual(MasterService.allow(server, id, b), MasterRegistry.Change.CHANGED, Component.literal("allow b"));
			helper.assertValueEqual(MasterService.setOwner(server, id, c), MasterRegistry.Change.CHANGED, Component.literal("owner c"));
			MasterEntry e = registry.entry(id);
			helper.assertValueEqual(e.stage(), 1, Component.literal("stage capped at 1"));
			helper.assertValueEqual(e.owner(), Optional.of(Grant.of(c)), Component.literal("new owner"));
			helper.assertValueEqual(e.allowed(), List.of(Grant.of(b)), Component.literal("allowed kept"));
			helper.assertValueEqual(AccessService.canUse(a.id(), id, registry), AccessResult.DENIED, Component.literal("old owner keeps nothing"));
			helper.assertValueEqual(MasterService.setOwner(server, id, b), MasterRegistry.Change.CHANGED, Component.literal("owner b"));
			helper.assertTrue(registry.entry(id).allowed().isEmpty(), "the new owner leaves the allowed list");
			helper.assertValueEqual(MasterService.setStage(server, id, 3), MasterRegistry.Change.CHANGED, Component.literal("stage 3"));
			helper.assertValueEqual(registry.entry(id).stage(), 3, Component.literal("stage set"));
			helper.assertValueEqual(MasterService.setStage(server, id, 3), MasterRegistry.Change.UNCHANGED, Component.literal("same stage"));
			helper.assertValueEqual(MasterService.setStage(server, id, 4), MasterRegistry.Change.OUT_OF_RANGE, Component.literal("stage 4"));
			helper.assertValueEqual(MasterService.setStage(server, id, -1), MasterRegistry.Change.OUT_OF_RANGE, Component.literal("stage -1"));
			helper.assertValueEqual(registry.entry(id).stage(), 3, Component.literal("refused stages change nothing"));
			// A stage 0 master drops no further on an owner change
			MasterService.setStage(server, id, 0);
			MasterService.setOwner(server, id, a);
			helper.assertValueEqual(registry.entry(id).stage(), 0, Component.literal("stage 0 stays 0"));
			registry.restore(id, null);
			helper.assertValueEqual(MasterService.setOwner(server, id, a), MasterRegistry.Change.NO_ENTRY, Component.literal("unissued"));
		}, "windfall");
		helper.succeed();
	}

	@GameTest
	public void adoptOnlyWhenUnissued(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withMasters(helper, () -> {
			MasterRegistry registry = TestUtil.registry(helper);
			NameAndId a = TestUtil.player();
			NameAndId b = TestUtil.player();

			// A stack with a snapshot (a lost world file): its instance and stage, the snapshot follows the new entry
			MasterDef heart = TestUtil.def("iron_heart");
			registry.restore(heart.id(), null);
			UUID instance = UUID.randomUUID();
			ItemStack stack = MasterItems.create(heart, server.registryAccess(), new ArtifactData(ArtifactSchema.CURRENT, instance,
				Optional.of(heart.id()), 3, List.of(), Optional.of(Grant.of(b)), List.of(), 9, VeldarSeason.CURRENT));
			helper.assertValueEqual(MasterService.adopt(server, stack, a), MasterService.AdoptResult.ADOPTED, Component.literal("adopt"));
			MasterEntry e = registry.entry(heart.id());
			helper.assertValueEqual(e.instance(), instance, Component.literal("instance kept"));
			helper.assertValueEqual(e.stage(), 3, Component.literal("snapshot stage kept"));
			helper.assertValueEqual(e.owner(), Optional.of(Grant.of(a)), Component.literal("adopted for a"));
			ArtifactData d = stack.get(VeldarComponents.ARTIFACT);
			helper.assertValueEqual(d.owner(), Optional.of(Grant.of(a)), Component.literal("snapshot owner follows"));
			helper.assertValueEqual(d.accessRevision(), e.revision(), Component.literal("snapshot revision follows"));
			helper.assertValueEqual(AccessService.check(a.id(), stack, registry), AccessResult.GRANTED, Component.literal("genuine for a"));
			helper.assertValueEqual(MasterService.adopt(server, stack.copy(), b), MasterService.AdoptResult.ALREADY_ISSUED,
				Component.literal("second adopt"));
			helper.assertValueEqual(registry.entry(heart.id()), e, Component.literal("entry unchanged"));

			// A stage beyond the master's maximum is clamped
			MasterDef night = TestUtil.def("night_hag");
			registry.restore(night.id(), null);
			ItemStack high = MasterItems.create(night, server.registryAccess(), new ArtifactData(ArtifactSchema.CURRENT, UUID.randomUUID(),
				Optional.of(night.id()), 7, List.of(), Optional.empty(), List.of(), 0, VeldarSeason.CURRENT));
			MasterService.adopt(server, high, a);
			helper.assertValueEqual(registry.entry(night.id()).stage(), 3, Component.literal("stage clamped to 3"));
			helper.assertValueEqual(high.get(VeldarComponents.ARTIFACT).stage(), 3, Component.literal("snapshot stage clamped"));

			// A blank master from a vanilla /give (A48): silent until adopted, then a genuine instance
			MasterDef star = TestUtil.def("lodestar");
			MasterDef sword = TestUtil.def("dry_wind");
			registry.restore(sword.id(), null);
			ItemStack blank = new ItemStack(sword.item());
			helper.assertValueEqual(AccessService.check(a.id(), blank, registry), AccessResult.BLANK, Component.literal("blank before"));
			helper.assertValueEqual(MasterService.adopt(server, blank, a), MasterService.AdoptResult.ADOPTED, Component.literal("blank adopt"));
			ArtifactData bd = blank.get(VeldarComponents.ARTIFACT);
			MasterEntry be = registry.entry(sword.id());
			helper.assertTrue(bd != null && bd.master().equals(Optional.of(sword.id())), "blank got the master id: " + bd);
			helper.assertValueEqual(bd.instance(), be.instance(), Component.literal("blank is the genuine instance"));
			helper.assertValueEqual(be.stage(), 1, Component.literal("blank adopted at stage 1"));
			helper.assertValueEqual(bd.stage(), 1, Component.literal("blank snapshot stage"));
			helper.assertTrue(blank.isEnchanted() && EnchantmentHelper.getItemEnchantmentLevel(TestUtil.regs(helper)
				.lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.LOOTING), blank) == 3,
				"blank got the Skript enchantments");
			helper.assertTrue(blank.has(VeldarComponents.MEMORY), "blank got memory");
			helper.assertValueEqual(Artifacts.notches(blank).entries().getLast().kind(), Notch.ISSUED, Component.literal("blank issued notch"));
			helper.assertValueEqual(AccessService.check(a.id(), blank, registry), AccessResult.GRANTED, Component.literal("blank now answers to a"));
			helper.assertValueEqual(MasterService.adopt(server, new ItemStack(sword.item()), b), MasterService.AdoptResult.ALREADY_ISSUED,
				Component.literal("second blank refused"));

			// Not masters
			helper.assertValueEqual(MasterService.adopt(server, new ItemStack(Items.DIAMOND_SWORD), a), MasterService.AdoptResult.NOT_A_MASTER,
				Component.literal("plain sword"));
			helper.assertValueEqual(MasterService.adopt(server, TestUtil.framed(helper, Items.DIAMOND_SWORD, a), a), MasterService.AdoptResult.NOT_A_MASTER,
				Component.literal("player artifact"));
			ItemStack unknown = new ItemStack(star.item());
			unknown.set(VeldarComponents.ARTIFACT, new ArtifactData(ArtifactSchema.CURRENT, UUID.randomUUID(), Optional.of(NOT_IN_TABLE), 1, List.of(),
				Optional.empty(), List.of(), 0, VeldarSeason.CURRENT));
			helper.assertValueEqual(MasterService.adopt(server, unknown, a), MasterService.AdoptResult.UNKNOWN_MASTER, Component.literal("unknown id"));
			helper.assertTrue(registry.entry(NOT_IN_TABLE) == null, "no entry for the unknown id");
		}, "iron_heart", "night_hag", "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void ownedByVsMastersOf(GameTestHelper helper) {
		MasterRegistry r = new MasterRegistry();
		Grant a = grant("Аня");
		Grant b = grant("Миша");
		r.issue(LODESTAR, b, UUID.randomUUID(), 0L);
		r.issue(IRON_HEART, a, UUID.randomUUID(), 0L);
		r.allow(IRON_HEART, b);
		helper.assertValueEqual(r.ownedBy(a.id()), List.of(IRON_HEART), Component.literal("a owns"));
		helper.assertValueEqual(r.ownedBy(b.id()), List.of(LODESTAR), Component.literal("b owns"));
		helper.assertValueEqual(r.mastersOf(b.id()), List.of(IRON_HEART, LODESTAR), Component.literal("b may use, table order"));
		helper.assertValueEqual(r.mastersOf(a.id()), List.of(IRON_HEART), Component.literal("a may use"));
		helper.assertTrue(r.ownedBy(UUID.randomUUID()).isEmpty() && r.mastersOf(UUID.randomUUID()).isEmpty(), "a stranger has none");
		helper.assertValueEqual(AccessService.canUse(b.id(), IRON_HEART, r), AccessResult.GRANTED, Component.literal("allowed by id"));
		helper.assertValueEqual(AccessService.canUse(UUID.randomUUID(), IRON_HEART, r), AccessResult.DENIED, Component.literal("stranger by id"));
		helper.assertValueEqual(AccessService.canUse(a.id(), Veldar.id("starfall"), r), AccessResult.INVALID, Component.literal("unissued by id"));
		helper.succeed();
	}

	@GameTest
	public void viewMatchesRegistry(GameTestHelper helper) {
		MasterRegistry r = new MasterRegistry();
		Grant a = grant("Аня");
		Grant b = grant("Миша");
		r.issue(IRON_HEART, a, UUID.randomUUID(), 0L);
		r.allow(IRON_HEART, b);
		r.setStage(IRON_HEART, 3);
		r.issue(LODESTAR, b, UUID.randomUUID(), 0L);
		r.deny(LODESTAR, b.id());
		r.issue(NOT_IN_TABLE, a, UUID.randomUUID(), 0L);
		MasterViewPayload view = MasterViewPayload.of(r);
		helper.assertValueEqual(view.entries().keySet(), r.entries().keySet(), Component.literal("same ids"));
		r.entries().forEach((id, e) -> helper.assertValueEqual(view.entries().get(id),
			new MasterViewPayload.Entry(e.instance(), e.owner(), e.allowed(), e.stage()), Component.literal("projection of " + id)));
		MasterViewPayload back = TestUtil.streamRoundTrip(MasterViewPayload.STREAM_CODEC, view);
		helper.assertValueEqual(back, view, Component.literal("view after the stream"));

		// Past the stream limit the table's masters stay in and the rest is cut
		MasterRegistry big = new MasterRegistry();
		for (MasterDef def : Masters.all()) big.issue(def.id(), a, UUID.randomUUID(), 0L);
		for (int i = 0; i < 70; i++) big.issue(Veldar.id(String.format("extra_%02d", i)), a, UUID.randomUUID(), 0L);
		MasterViewPayload capped = MasterViewPayload.of(big);
		helper.assertValueEqual(capped.entries().size(), MasterViewPayload.MAX_ENTRIES, Component.literal("capped"));
		for (MasterDef def : Masters.all()) helper.assertTrue(capped.entries().containsKey(def.id()), "capped view keeps " + def.id());
		helper.assertValueEqual(TestUtil.streamRoundTrip(MasterViewPayload.STREAM_CODEC, capped), capped, Component.literal("capped view encodes"));

		// The stream codec itself refuses one entry more, both ways; the decode input is complete, so only the limit fails
		Map<Identifier, MasterViewPayload.Entry> over = new LinkedHashMap<>();
		for (int i = 0; i <= MasterViewPayload.MAX_ENTRIES; i++) {
			over.put(Veldar.id(String.format("over_%02d", i)), new MasterViewPayload.Entry(UUID.randomUUID(), Optional.of(a), List.of(), 0));
		}
		boolean encodeFailed = false;
		try {
			MasterViewPayload.STREAM_CODEC.encode(Unpooled.buffer(), new MasterViewPayload(over));
		} catch (RuntimeException expected) {
			encodeFailed = true;
		}
		helper.assertTrue(encodeFailed, (MasterViewPayload.MAX_ENTRIES + 1) + " entries must fail to encode");
		ByteBuf raw = Unpooled.buffer();
		ByteBufCodecs.VAR_INT.encode(raw, over.size());
		over.forEach((id, e) -> {
			Identifier.STREAM_CODEC.encode(raw, id);
			MasterViewPayload.Entry.STREAM_CODEC.encode(raw, e);
		});
		boolean decodeFailed = false;
		try {
			MasterViewPayload.STREAM_CODEC.decode(raw);
		} catch (RuntimeException expected) {
			decodeFailed = true;
		}
		helper.assertTrue(decodeFailed, (MasterViewPayload.MAX_ENTRIES + 1) + " entries must fail to decode");
		helper.succeed();
	}

	@GameTest
	public void legacyWorldReopensWithIndependentInstances(GameTestHelper helper) throws Exception {
		MinecraftServer server = helper.getLevel().getServer();
		Identifier id = Veldar.id("earth_rumble");
		Grant owner = grant("Старый");
		Grant reader = grant("Гость");
		Grant recipient = grant("Новый");
		UUID first = UUID.randomUUID();
		UUID second = UUID.randomUUID();
		MasterEntry legacy = new MasterEntry(first, Optional.of(owner), List.of(reader), 2, 3, Set.of(WideDig.POWER),
			7, 42L, Optional.of(reader));
		ArtifactData legacySnapshot = new ArtifactData(2, first, Optional.of(id), 2, List.of(),
			legacy.owner(), legacy.allowed(), legacy.revision(), VeldarSeason.CURRENT);
		ItemStack legacyStack = MasterItems.create(TestUtil.def("earth_rumble"), server.registryAccess(), legacySnapshot);
		Artifacts.addNotch(legacyStack, new Notch("awakening", List.of("3"), 2, Optional.of(owner.id()), true));

		Path path = Files.createTempDirectory("veldar-master-migration-");
		Path file = path.resolve("veldar/masters.dat");
		try {
			// Write a SavedData envelope, then place the exact 0.6.13 registry layout inside it.
			try (SavedDataStorage old = new SavedDataStorage(path, server.getFixerUpper(), server.registryAccess())) {
				old.computeIfAbsent(MasterRegistry.TYPE).restore(id, legacy);
				old.saveAndJoin();
			}
			CompoundTag envelope = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
			CompoundTag v1 = new CompoundTag();
			v1.putInt("v", 1);
			v1.put("masters", envelope.getCompoundOrEmpty("data").getCompoundOrEmpty("masters"));
			envelope.put("data", v1);
			NbtIo.writeCompressed(envelope, file);

			var expectedCore = new OpalData(Optional.of(Veldar.id("shovel")), List.of(WideDig.POWER), OpalData.FULL, Optional.empty());
			MasterEntry migrated = legacy.withOpal(Optional.of(expectedCore), legacy.revision());
			MasterEntry transferred;
			try (SavedDataStorage opened = new SavedDataStorage(path, server.getFixerUpper(), server.registryAccess())) {
				MasterRegistry loaded = opened.computeIfAbsent(MasterRegistry.TYPE);
				helper.assertValueEqual(loaded.entry(id, first), migrated, Component.literal("all v1 registry fields survived"));
				helper.assertValueEqual(AccessService.check(reader.id(), legacyStack, loaded), AccessResult.GRANTED,
					Component.literal("the old grant remains effective"));
				Reconciler.reconcile(legacyStack, null, loaded);
				helper.assertValueEqual(Artifacts.data(legacyStack).upgrades(), List.of(WideDig.POWER), Component.literal("v1 tuning"));
				helper.assertValueEqual(legacyStack.get(VeldarComponents.OPAL), expectedCore, Component.literal("v1 tuned core"));
				loaded.issueAdditional(id, owner, second, 43L, 3);
				loaded.allow(id, second, recipient);
				transferred = loaded.transfer(id, second, owner.id(), recipient);
				opened.saveAndJoin();
			}
			CompoundTag saved = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap()).getCompoundOrEmpty("data");
			helper.assertValueEqual(saved.getInt("v").orElseThrow(), 3, Component.literal("upgraded on disk"));
			try (SavedDataStorage reopened = new SavedDataStorage(path, server.getFixerUpper(), server.registryAccess())) {
				MasterRegistry loaded = reopened.computeIfAbsent(MasterRegistry.TYPE);
				helper.assertValueEqual(loaded.entry(id, first), migrated, Component.literal("the v1 instance after reopening"));
				helper.assertValueEqual(loaded.entry(id, second), transferred, Component.literal("the transferred instance after reopening"));
				helper.assertTrue(loaded.entry(id, second).isOwner(recipient.id()) && loaded.entry(id, second).allowed().isEmpty(),
					"the recipient is now the sole owner of the second instance");
				ItemStack reloaded = TestUtil.roundTripNbt(helper, legacyStack);
				helper.assertTrue(TestUtil.sameInstance(reloaded, legacyStack), "the legacy stack keeps its notch and tuning");
			}
		} finally {
			Files.deleteIfExists(file);
			Files.deleteIfExists(file.getParent());
			Files.deleteIfExists(path);
		}
		helper.succeed();
	}

	@GameTest
	public void v2CoreMigrationIsOneTimeForEachInstance(GameTestHelper helper) {
		Identifier id = Veldar.id("earth_rumble");
		Grant owner = grant("Старый");
		Grant ally = grant("Гость");
		UUID first = UUID.randomUUID();
		UUID second = UUID.randomUUID();
		var fixture = new MasterRegistry();
		fixture.restore(id, new MasterEntry(first, Optional.of(owner), List.of(ally), 2, 3, Set.of(WideDig.POWER), 7, 42,
			Optional.of(ally)));
		fixture.issueAdditional(id, owner, second, 43, 2);
		CompoundTag old = (CompoundTag) MasterRegistry.CODEC.encodeStart(ops(helper), fixture).getOrThrow();
		old.putInt("v", 2);
		old.getCompoundOrEmpty("additional").getListOrEmpty(id.toString()).getCompoundOrEmpty(0).remove("opal");
		MasterRegistry migrated = MasterRegistry.CODEC.parse(ops(helper), old).getOrThrow();
		MasterEntry issued = migrated.entry(id, first);
		helper.assertValueEqual(issued.opal().orElseThrow(), new OpalData(Optional.of(Veldar.id("shovel")), List.of(WideDig.POWER),
			OpalData.FULL, Optional.empty()), "v2 primary tuning moved to a full core");
		helper.assertValueEqual(migrated.entry(id, second).opal().orElseThrow(), OpalData.CLEAN.charged(), "v2 additional issuance migrated");
		helper.assertTrue(migrated.changeOpal(id, issued, Optional.empty()), "the migrated core can be removed");

		MasterRegistry reopened = TestUtil.nbtRoundTrip(helper, MasterRegistry.CODEC, migrated);
		var oldSnapshot = new ArtifactData(2, first, Optional.of(id), 2, List.of(), issued.owner(), issued.allowed(),
			issued.revision(), VeldarSeason.CURRENT, List.of(WideDig.POWER));
		ItemStack fromContainer = MasterItems.create(TestUtil.def(id.getPath()), TestUtil.regs(helper), oldSnapshot);
		Artifacts.addNotch(fromContainer, new Notch("awakening", List.of("3"), 2, Optional.of(owner.id()), true));
		fromContainer.setDamageValue(37);
		var reloaded = TestUtil.roundTripNbt(helper, fromContainer);
		Reconciler.reconcile(reloaded, null, reopened);
		helper.assertTrue(reopened.entry(id, first).opal().isEmpty() && !reloaded.has(VeldarComponents.OPAL),
			"neither reopening nor an old container snapshot restores a removed core");
		helper.assertValueEqual(Artifacts.data(reloaded).upgrades(), List.of(), "the extracted tuning does not remain on the gear");
		helper.assertValueEqual(Artifacts.data(reloaded).instance(), first, "instance preserved");
		helper.assertValueEqual(Artifacts.data(reloaded).allowed(), List.of(ally), "access preserved");
		helper.assertValueEqual(Artifacts.data(reloaded).stage(), 2, "stage preserved");
		helper.assertValueEqual(Artifacts.notches(reloaded), Artifacts.notches(fromContainer), "notches preserved");
		helper.assertValueEqual(reloaded.getDamageValue(), 37, "wear preserved");
		helper.assertValueEqual(reopened.entry(id, second).opal().orElseThrow(), OpalData.CLEAN.charged(),
			"another issuance keeps its own core after reopening");
		helper.succeed();
	}

	@GameTest
	public void transferOnlySelectedInstance(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		Identifier id = Veldar.id("earth_rumble");
		TestUtil.Connected giverConnection = TestUtil.connect(helper);
		TestUtil.Connected recipientConnection = TestUtil.connect(helper);
		try {
			TestUtil.withMasters(helper, () -> {
				var giver = giverConnection.player();
				var recipient = recipientConnection.player();
				giver.setGameMode(GameType.SURVIVAL);
				recipient.setGameMode(GameType.SURVIVAL);
				MasterRegistry registry = TestUtil.registry(helper);
				ItemStack first = TestUtil.master(helper, "earth_rumble", giver.nameAndId());
				UUID firstId = Artifacts.data(first).instance();
				MasterEntry primary = registry.entry(id);
				String additional = "veldar give earth_rumble 2 " + giver.getPlainTextName() + " additional";
				TestUtil.Reply issue = TestUtil.command(server, server.createCommandSourceStack(), additional);
				helper.assertTrue(issue.succeeded(), "the additional give command succeeds: " + issue);
				ItemStack second = giver.getMainHandItem();
				UUID secondId = Artifacts.data(second).instance();
				helper.assertFalse(firstId.equals(secondId), "the two stacks have distinct ids");
				try {
					String setStage = "veldar stage hand 3";
					String tune = "veldar tune hand veldar:wide_dig";
					var admin = giver.createCommandSourceStack().withPermission(LevelBasedPermissionSet.GAMEMASTER);
					helper.assertTrue(TestUtil.command(server, admin, setStage).succeeded(), "stage hand selects the second UUID");
					helper.assertTrue(TestUtil.command(server, admin, tune).succeeded(), "tune hand selects the second UUID");
					registry.setStage(id, secondId, 2);
					Grant guest = grant("Гость");
					registry.allow(id, secondId, guest);
					registry.allow(id, secondId, Grant.of(recipient));
					Artifacts.addNotch(second, new Notch("awakening", List.of("5"), 4, Optional.of(giver.getUUID()), true));
					second.set(VeldarComponents.MEMORY, ArtifactMemory.EMPTY.set("ores_mined", 150));
					var notches = Artifacts.notches(second);
					MasterEntry before = registry.entry(id, secondId);
					helper.assertFalse(Artifacts.notches(first).equals(notches), "notches belong to the physical stack");
					helper.assertValueEqual(registry.entry(id, firstId), primary, Component.literal("identity-scoped state mutations"));
					helper.assertTrue(!primary.grants(guest.id()) && before.grants(guest.id()), "the guest can use the second stack only");

					giver.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STICK));
					giver.getMainHandItem().set(VeldarComponents.ARTIFACT, Artifacts.data(second));
					helper.assertValueEqual(MasterService.transfer(giver, recipient), MasterService.TransferResult.INVALID_ITEM,
						Component.literal("matching UUID on a different item is not genuine"));
					giver.setItemInHand(InteractionHand.MAIN_HAND, first);
					ItemStack reissued = TestUtil.master(helper, "earth_rumble", giver.nameAndId());
					MasterEntry newPrimary = registry.entry(id);
					helper.assertValueEqual(MasterService.transfer(giver, recipient), MasterService.TransferResult.INVALID_ITEM,
						Component.literal("the superseded stack cannot be transferred"));
					helper.assertValueEqual(AccessService.check(giver.getUUID(), first, registry), AccessResult.GRANTED,
						Component.literal("the superseded stack still has legacy basic access"));
					helper.assertValueEqual(registry.entry(id, secondId), before, Component.literal("primary reissue leaves the second untouched"));

					giver.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
					recipient.setItemInHand(InteractionHand.MAIN_HAND, second);
					helper.assertValueEqual(MasterService.transfer(recipient, giver), MasterService.TransferResult.NOT_OWNER,
						Component.literal("a guest cannot transfer the stack"));
					recipient.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
					giver.setItemInHand(InteractionHand.MAIN_HAND, second);
					while (recipient.getInventory().getFreeSlot() >= 0) {
						recipient.getInventory().setItem(recipient.getInventory().getFreeSlot(), new ItemStack(Items.STONE, 64));
					}
					helper.assertValueEqual(MasterService.transfer(giver, recipient), MasterService.TransferResult.INVENTORY_FULL,
						Component.literal("a full inventory is refused before moving the stack"));
					helper.assertTrue(giver.getMainHandItem() == second && registry.entry(id, secondId).equals(before),
						"failed transfers leave the stack and registration in place");
					recipient.getInventory().clearContent();
					String transfer = "veldar transfer " + recipient.getPlainTextName();
					TestUtil.Reply delivery = TestUtil.command(server, giver.createCommandSourceStack(), transfer);
					helper.assertTrue(delivery.succeeded(), "the owner can transfer without administrator privileges: " + delivery);

					MasterEntry after = registry.entry(id, secondId);
					helper.assertTrue(giver.getMainHandItem().isEmpty() && recipient.getMainHandItem() == second, "moves the actual stack");
					helper.assertValueEqual(after, new MasterEntry(secondId, Optional.of(Grant.of(recipient)), List.of(guest),
						before.stage(), before.peak(), before.tuning(), before.revision() + 1, before.issuedTick(), Optional.of(Grant.of(recipient)), before.opal()),
						Component.literal("transfer preserves progress and updates access"));
					helper.assertValueEqual(Artifacts.notches(second), notches, Component.literal("physical notches stay intact"));
					helper.assertValueEqual(Artifacts.memory(second).get("ores_mined"), 150, Component.literal("physical memory stays intact"));
					helper.assertValueEqual(AccessService.check(giver.getUUID(), second, registry), AccessResult.DENIED,
						Component.literal("the former owner loses access"));
					helper.assertTrue(LoadoutService.rebuild(recipient).sounding().stream().anyMatch(power ->
						power.instance().equals(secondId) && power.power().id().equals(WideDig.POWER)), "the recipient gets the tuned power");
					recipient.setXRot(90F);
					BlockPos centre = new BlockPos(2, 2, 2);
					BlockPos neighbour = centre.east();
					helper.setBlock(neighbour, Blocks.DIRT);
					PlayerBlockBreakEvents.AFTER.invoker().afterBlockBreak(helper.getLevel(), recipient, helper.absolutePos(centre),
						Blocks.DIRT.defaultBlockState(), null);
					BlockBreaker.runPasses(List.of(recipient), 1);
					helper.assertBlockPresent(Blocks.AIR, neighbour);

					helper.assertFalse(Recall.press(giver), "the former owner cannot recall the transferred item");
					helper.assertValueEqual(registry.entry(id, Artifacts.data(reissued).instance()), newPrimary,
						Component.literal("transfer does not alter the other instance"));

					MasterViewPayload view = TestUtil.streamRoundTrip(MasterViewPayload.STREAM_CODEC, MasterViewPayload.of(registry));
					helper.assertValueEqual(view.exact(id, secondId), MasterViewPayload.Entry.of(after), Component.literal("additional view entry"));
					helper.assertValueEqual(view.exact(id, newPrimary.instance()), MasterViewPayload.Entry.of(newPrimary), Component.literal("primary view entry"));
				} finally {
					registry.discardAdditional(id, secondId);
				}
			}, "earth_rumble");
		} finally {
			recipientConnection.leave();
			giverConnection.leave();
		}
		helper.succeed();
	}

	@GameTest
	public void restoreRoundTrip(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		Identifier id = Veldar.id("earth_rumble");
		TestUtil.withMasters(helper, () -> {
			MasterRegistry registry = TestUtil.registry(helper);
			TestUtil.master(helper, "earth_rumble", TestUtil.player());
			MasterEntry snapshot = registry.entry(id);
			MasterService.setOwner(server, id, TestUtil.player());
			MasterService.allow(server, id, TestUtil.player());
			helper.assertFalse(Objects.equals(registry.entry(id), snapshot), "mutated");
			registry.restore(id, snapshot);
			helper.assertValueEqual(registry.entry(id), snapshot, Component.literal("restored"));
			registry.restore(id, null);
			helper.assertTrue(registry.entry(id) == null, "restore(null) removes");
			helper.assertFalse(registry.entries().containsKey(id), "not listed");
		}, "earth_rumble");
		helper.succeed();
	}

	private static Grant grant(String name) {
		return new Grant(UUID.randomUUID(), name);
	}

	private static DynamicOps<Tag> ops(GameTestHelper helper) {
		return TestUtil.regs(helper).createSerializationContext(NbtOps.INSTANCE);
	}

	private static void dirty(GameTestHelper helper, MasterRegistry r, String what, Runnable action) {
		r.setDirty(false);
		action.run();
		helper.assertTrue(r.isDirty(), what + " marks dirty");
	}

	private static void clean(GameTestHelper helper, MasterRegistry r, String what, Runnable action) {
		r.setDirty(false);
		action.run();
		helper.assertFalse(r.isDirty(), what + " leaves it clean");
	}
}
