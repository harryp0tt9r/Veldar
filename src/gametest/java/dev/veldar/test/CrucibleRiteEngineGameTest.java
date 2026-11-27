package dev.veldar.test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.artifact.Artifacts;
import dev.veldar.crucible.CrucibleBlockEntity;
import dev.veldar.crucible.PedestalBlockEntity;
import dev.veldar.data.MasterEntry;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.mana.ManaService;
import dev.veldar.rite.crucible.CrucibleRiteCatalog;
import dev.veldar.rite.crucible.CrucibleRiteReserve;
import dev.veldar.rite.crucible.CrucibleRiteRules;
import dev.veldar.rite.crucible.CrucibleRiteService;

public final class CrucibleRiteEngineGameTest {
	private static final BlockPos CENTRE = new BlockPos(5, 1, 5);
	private static final List<String> MASTERS = List.of("iron_heart", "night_hag", "storm_petrel", "starfall", "dry_wind",
		"snake_tongue", "great_serpent", "windfall", "earth_rumble", "lodestar");

	@GameTest
	public void allTenSoloStageTwoSmokeAndExactStacks(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			for (String master : MASTERS) {
				try (Scene scene = new Scene(helper, master, 30, 5)) {
					scene.startAndComplete();
					helper.assertValueEqual(scene.entry().stage(), 2, Component.literal(master + " stage"));
					helper.assertValueEqual(scene.entry().peak(), 2, Component.literal(master + " peak"));
					helper.assertValueEqual(scene.awards, 1, Component.literal(master + " one reserve award"));
					helper.assertValueEqual(ManaService.centi(scene.owner), 700, Component.literal(master + " exact solo price"));
					for (PedestalBlockEntity pedestal : scene.pedestals) {
						helper.assertValueEqual(pedestal.getItem().getCount(), 3, Component.literal("exact shrink leaves three"));
						helper.assertTrue(pedestal.getUpdateTag(TestUtil.regs(helper)).contains("item"), "visible after commit");
					}
					helper.assertValueEqual(Artifacts.notches(scene.crucible.getItem()).entries().stream()
						.filter(notch -> notch.kind().equals("learned_hand")).count(), 1L, Component.literal("one pinned notch"));
				}
			}
		}, MASTERS.toArray(String[]::new));
		helper.succeed();
	}

	@GameTest
	public void gatesAndReservePrices(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			for (int refused : new int[] {27, 29}) {
				try (Scene scene = new Scene(helper, "dry_wind", refused, 2)) {
					helper.assertFalse(CrucibleRiteService.start(scene.owner, scene.crucible), "gate " + refused);
					scene.assertUnchanged(1800);
				}
			}
			for (int reserve : new int[] {30, 32, 38, 49}) {
				try (Scene scene = new Scene(helper, "dry_wind", reserve, 2)) {
					scene.startAndComplete();
					int price = Math.max(3, (35 * reserve + 99) / 100);
					helper.assertValueEqual(1800 - ManaService.centi(scene.owner), price * 100,
						Component.literal("price at reserve " + reserve));
				}
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void oneTwoAndFourPayersWithExactShares(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
				scene.startAndComplete();
				helper.assertValueEqual(ManaService.centi(scene.owner), 700, Component.literal("solo pays eleven"));
			}
			for (int helpers : new int[] {1, 3}) {
				try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
					List<ServerPlayer> payers = scene.addHelpers(helpers);
					if (helpers == 1) {
						CrucibleRiteRules.bindReserveForTest(player -> player.getUUID().equals(scene.owner.getUUID()) ? 30 : 27);
					}
					scene.startAndComplete();
					List<ServerPlayer> ordered = new ArrayList<>(payers);
					ServerPlayer owner = ordered.removeFirst();
					ordered.sort(Comparator.comparing(player -> player.getUUID().toString()));
					ordered.addFirst(owner);
					for (int i = 0; i < ordered.size(); i++) {
						int share = 11 / ordered.size() + (i < 11 % ordered.size() ? 1 : 0);
						helper.assertValueEqual(ManaService.centi(ordered.get(i)), 1800 - share * 100,
							Component.literal("payer " + i + " of " + ordered.size()));
					}
				}
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void helperLeavingTransfersShareToLeader(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
				ServerPlayer helperPlayer = scene.addHelpers(1).get(1);
				helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "rite started");
				helperPlayer.setShiftKeyDown(false);
				scene.tick(160);
				helper.assertValueEqual(ManaService.centi(scene.owner), 700, Component.literal("leader pays all eleven"));
				helper.assertValueEqual(ManaService.centi(helperPlayer), 1800, Component.literal("departed helper pays nothing"));
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void doubleClickRepeatAndLastTickShortfallAreSafe(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
				helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "first click");
				UUID nonce = scene.state().nonce();
				helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "double click is idempotent");
				helper.assertValueEqual(scene.state().nonce(), nonce, Component.literal("same nonce"));
				scene.tick(159);
				ManaService.set(scene.owner, 0);
				scene.tick(1);
				helper.assertTrue(scene.inactive(), "last tick shortfall aborts");
				scene.assertUnchanged(0);
			}
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
				ServerPlayer helperPlayer = scene.addHelpers(1).get(1);
				helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "helper shortfall rite started");
				scene.tick(159);
				ManaService.set(helperPlayer, 0);
				scene.tick(1);
				scene.assertUnchanged(1800);
				helper.assertValueEqual(ManaService.centi(helperPlayer), 0, Component.literal("no partial helper debit"));
			}
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
				scene.startAndComplete();
				helper.assertFalse(CrucibleRiteService.start(scene.owner, scene.crucible), "stage two cannot repeat");
				helper.assertValueEqual(scene.awards, 1, Component.literal("repeat has no reserve award"));
				helper.assertValueEqual(ManaService.centi(scene.owner), 700, Component.literal("repeat spends nothing"));
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void pvpIsFreeAndWorldDamageDistanceDeathAndLogoutChargeOnce(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
				ServerPlayer attacker = scene.addHelpers(0).get(1);
				helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "pvp rite started");
				scene.owner.hurtServer(helper.getLevel(), helper.getLevel().damageSources().playerAttack(attacker), 1.0F);
				scene.tick(1);
				scene.assertUnchanged(1800);
			}
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
				helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "world damage rite started");
				scene.owner.hurtServer(helper.getLevel(), helper.getLevel().damageSources().generic(), 1.0F);
				scene.tick(2);
				scene.assertUnchanged(1200);
			}
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
				helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "mob damage rite started");
				net.minecraft.world.entity.monster.zombie.Zombie zombie = new net.minecraft.world.entity.monster.zombie.Zombie(helper.getLevel());
				scene.owner.hurtServer(helper.getLevel(), helper.getLevel().damageSources().mobAttack(zombie), 1.0F);
				scene.tick(2);
				scene.assertUnchanged(1200);
			}
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
				helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "distance rite started");
				scene.owner.snapTo(scene.owner.getX() + 20, scene.owner.getY(), scene.owner.getZ());
				scene.tick(2);
				scene.assertUnchanged(1200);
			}
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
				helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "death rite started");
				scene.owner.hurtServer(helper.getLevel(), helper.getLevel().damageSources().generic(), 1000.0F);
				scene.tick(2);
				helper.assertTrue(ManaService.centi(scene.owner) <= 1200, "death charges at most one penalty");
			}
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
				helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "logout rite started");
				ServerPlayerEvents.LEAVE.invoker().onLeave(scene.owner);
				scene.tick(2);
				scene.assertUnchanged(1200);
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void structureSwapBreakClaimsAndRestartAreFree(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, "dry_wind", 30, 5)) {
				helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "structure rite started");
				helper.assertValueEqual(scene.state().claims().size(), 5, Component.literal("all claims acquired"));
				helper.assertTrue(scene.pedestals.getFirst().takeItem().isEmpty(), "claimed pedestal rejects manual take");
				helper.getLevel().removeBlock(helper.absolutePos(CENTRE.north(2)), false);
				scene.assertUnchanged(1800);
				helper.assertTrue(scene.crucible.getUpdateTag(TestUtil.regs(helper)).contains("item"), "centre survives");
			}
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
				helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "restart rite started");
				scene.tick(25);
				var saved = scene.pedestals.getFirst().saveWithFullMetadata(TestUtil.regs(helper));
				PedestalBlockEntity fresh = CrucibleTestUtil.freshPedestal(helper, scene.pedestals.getFirst(), saved);
				helper.assertTrue(ItemStack.matches(scene.pedestals.getFirst().getItem(), fresh.getItemForRender()),
					"persistent read is never hidden");
				CrucibleRiteService.abort(helper.getLevel(), helper.absolutePos(CENTRE));
				scene.assertUnchanged(1800);
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void sharedPedestalClaimsAreAtomicAndReleased(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene first = new Scene(helper, "dry_wind", 30, 2);
					Scene second = new Scene(helper, "windfall", 30, 2, null, null, CENTRE.north(4))) {
				CrucibleRiteCatalog.bind(id -> id.equals(TestUtil.id("dry_wind")) || id.equals(TestUtil.id("windfall"))
					? Optional.of(Scene.definition(id)) : Optional.empty());
				helper.assertTrue(CrucibleRiteService.start(first.owner, first.crucible), "first crucible claims shared pedestal");
				helper.assertFalse(CrucibleRiteService.start(second.owner, second.crucible), "second crucible cannot share a claim");
				helper.assertValueEqual(first.state().claims().size(), 5, Component.literal("failed second claim changes nothing"));
				helper.assertTrue(second.inactive(), "second has no partial rite");
				CrucibleRiteService.abort(helper.getLevel(), helper.absolutePos(CENTRE));
				helper.assertTrue(CrucibleRiteService.start(second.owner, second.crucible), "released shared pedestal can be claimed");
				CrucibleRiteService.abort(helper.getLevel(), helper.absolutePos(CENTRE.north(4)));
			}
		}, "dry_wind", "windfall");
		helper.succeed();
	}

	@GameTest
	public void foreignTwinAllowedPlayerAndAutomationCannotPromote(GameTestHelper helper) {
		NameAndId ownerId = TestUtil.player();
		FakePlayer owner = FakePlayer.get(helper.getLevel(), new com.mojang.authlib.GameProfile(ownerId.id(), ownerId.name()));
		owner.setGameMode(GameType.SURVIVAL);
		FakePlayer allowed = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		TestUtil.withMasters(helper, () -> {
			ItemStack genuine = TestUtil.master(helper, "dry_wind", ownerId);
			TestUtil.registry(helper).allow(TestUtil.id("dry_wind"), dev.veldar.artifact.Grant.of(allowed));
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2, owner, genuine)) {
				helper.assertFalse(CrucibleRiteService.start(allowed, scene.crucible), "allowed player is not owner");
				helper.assertValueEqual(scene.entry().stage(), 1, Component.literal("allowed player gets no power"));
				var data = Artifacts.data(genuine);
				ItemStack twin = genuine.copy();
				twin.set(dev.veldar.item.VeldarComponents.ARTIFACT, new dev.veldar.artifact.ArtifactData(data.schema(),
					UUID.randomUUID(), data.master(), data.stage(), data.sockets(), data.owner(), data.allowed(),
					data.accessRevision(), data.season()));
				scene.crucible.takeItem(ownerId.id(), true);
				scene.crucible.placeItem(helper.getLevel(), ownerId.id(), twin);
				helper.assertTrue(scene.crucible.getItem().isEmpty(), "twin cannot enter centre");
			}
			helper.setBlock(CENTRE.below(), Blocks.HOPPER);
			helper.setBlock(CENTRE.above(), Blocks.DISPENSER);
			helper.assertFalse(sceneClassIsContainer(), "no automation container API");
		}, "dry_wind");
		owner.getInventory().clearContent();
		allowed.getInventory().clearContent();
		helper.succeed();
	}

	private static boolean sceneClassIsContainer() {
		return net.minecraft.world.Container.class.isAssignableFrom(CrucibleBlockEntity.class)
			|| net.minecraft.world.Container.class.isAssignableFrom(PedestalBlockEntity.class);
	}

	private static final class Scene implements AutoCloseable {
		private final GameTestHelper helper;
		private final CrucibleBlockEntity crucible;
		private final List<PedestalBlockEntity> pedestals = new ArrayList<>(4);
		private final ServerPlayer owner;
		private final String master;
		private final BlockPos centre;
		private int awards;

		private Scene(GameTestHelper helper, String master, int reserve, int stackCount) {
			this(helper, master, reserve, stackCount, null, null, CENTRE);
		}

		private Scene(GameTestHelper helper, String master, int reserve, int stackCount, @org.jspecify.annotations.Nullable FakePlayer existing,
				@org.jspecify.annotations.Nullable ItemStack existingStack) {
			this(helper, master, reserve, stackCount, existing, existingStack, CENTRE);
		}

		private Scene(GameTestHelper helper, String master, int reserve, int stackCount, @org.jspecify.annotations.Nullable FakePlayer existing,
				@org.jspecify.annotations.Nullable ItemStack existingStack, BlockPos centre) {
			this.helper = helper;
			this.master = master;
			this.centre = centre;
			NameAndId ownerId = existing == null ? TestUtil.player() : existing.nameAndId();
			owner = existing != null ? existing : FakePlayer.get(helper.getLevel(), new com.mojang.authlib.GameProfile(ownerId.id(), ownerId.name()));
			owner.setGameMode(GameType.SURVIVAL);
			BlockPos absolute = helper.absolutePos(centre);
			owner.snapTo(absolute.getX() + 0.5, absolute.getY() + 1, absolute.getZ() + 0.5);
			helper.setBlock(centre, VeldarBlocks.CRUCIBLE);
			crucible = CrucibleTestUtil.crucible(helper, centre);
			ItemStack genuine = existingStack != null ? existingStack.copy() : TestUtil.master(helper, master, ownerId);
			helper.assertTrue(crucible.placeItem(helper.getLevel(), owner.getUUID(), genuine), "genuine centre stack");
			for (Direction direction : List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST)) {
				BlockPos relative = centre.relative(direction, 2);
				helper.setBlock(relative, VeldarBlocks.PEDESTAL);
				PedestalBlockEntity pedestal = CrucibleTestUtil.pedestal(helper, relative);
				pedestal.placeItem(new ItemStack(Items.IRON_INGOT, stackCount));
				pedestals.add(pedestal);
			}
			ManaService.set(owner, 1800);
			CrucibleRiteRules.bindReserveForTest(player -> player.getUUID().equals(owner.getUUID()) ? reserve : 100);
			CrucibleRiteCatalog.bind(id -> id.equals(TestUtil.id(master)) ? Optional.of(definition(id)) : Optional.empty());
			CrucibleRiteReserve.bind(new CrucibleRiteReserve.Source() {
				@Override
				public boolean canAward(ServerPlayer player, UUID instance) {
					return true;
				}

				@Override
				public void award(ServerPlayer player, UUID instance) {
					awards++;
					ManaService.reserveChanged(player);
				}
			});
		}

		private static CrucibleRiteCatalog.Definition definition(net.minecraft.resources.Identifier id) {
			List<CrucibleRiteCatalog.Offering> offerings = new ArrayList<>(4);
			for (int i = 0; i < 4; i++) offerings.add(new CrucibleRiteCatalog.Offering(2,
				(stack, ownerName) -> stack.is(Items.IRON_INGOT)));
			return new CrucibleRiteCatalog.Definition(id, 30, 35, false, offerings);
		}

		private List<ServerPlayer> addHelpers(int count) {
			List<ServerPlayer> result = new ArrayList<>();
			result.add(owner);
			for (int i = 0; i < Math.max(1, count); i++) {
				ServerPlayer player = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
				player.snapTo(owner.getX() + 1 + i, owner.getY(), owner.getZ());
				player.setShiftKeyDown(count > 0);
				ManaService.set(player, 1800);
				TestUtil.registry(helper).allow(TestUtil.id(master), dev.veldar.artifact.Grant.of(player));
				result.add(player);
			}
			return result;
		}

		private void startAndComplete() {
			helper.assertTrue(CrucibleRiteService.start(owner, crucible), "rite starts");
			tick(160);
			helper.assertTrue(inactive(), "rite completed and released claims");
		}

		private void tick(int count) {
			for (int i = 0; i < count && !inactive(); i++) CrucibleRiteService.tick(crucible);
		}

		private CrucibleRiteService.DebugState state() {
			return CrucibleRiteService.state(helper.getLevel(), helper.absolutePos(centre)).orElseThrow();
		}

		private boolean inactive() {
			return CrucibleRiteService.state(helper.getLevel(), helper.absolutePos(centre)).isEmpty();
		}

		private MasterEntry entry() {
			return TestUtil.registry(helper).entry(TestUtil.id(master));
		}

		private void assertUnchanged(int ownerCenti) {
			helper.assertTrue(inactive(), "rite is inactive");
			helper.assertValueEqual(ManaService.centi(owner), ownerCenti, Component.literal("owner balance"));
			helper.assertValueEqual(entry().stage(), 1, Component.literal("stage unchanged"));
			helper.assertValueEqual(awards, 0, Component.literal("no reserve award"));
			for (PedestalBlockEntity pedestal : pedestals) {
				if (!pedestal.isRemoved()) helper.assertTrue(pedestal.getItem().getCount() >= 2, "offerings remain");
			}
		}

		@Override
		public void close() {
			CrucibleRiteService.abort(helper.getLevel(), helper.absolutePos(centre));
			CrucibleRiteCatalog.unbind();
			CrucibleRiteReserve.unbind();
			CrucibleRiteRules.resetReserveForTest();
			owner.getInventory().clearContent();
		}
	}
}
