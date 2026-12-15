package dev.veldar.test;

import java.nio.file.Files;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import net.minecraft.client.CameraType;
import net.minecraft.client.sounds.SoundEventListener;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.skeleton.Skeleton;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;

import dev.veldar.Veldar;
import dev.veldar.client.ClientSigns;
import dev.veldar.client.SignRow;
import dev.veldar.client.VeldarKeys;
import dev.veldar.combat.Bulwark;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.drought.Drought;
import dev.veldar.item.VeldarItems;
import dev.veldar.mana.ManaService;
import dev.veldar.master.MasterService;
import dev.veldar.master.Masters;
import dev.veldar.sign.SignIds;
import dev.veldar.windfall.Berserk;
import dev.veldar.windfall.Smoke;

@SuppressWarnings("UnstableApiUsage")
public final class BulwarkThirstClientGameTest implements FabricClientGameTest {
	@Override
	public void runTest(ClientGameTestContext context) {
		AtomicBoolean observing = new AtomicBoolean();
		AtomicBoolean receivedText = new AtomicBoolean();
		ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
			if (!observing.get()) return;
			if (message.getContents() instanceof TranslatableContents text
					&& (text.getKey().equals("multiplayer.player.joined") || text.getKey().equals("multiplayer.player.left"))) return;
			receivedText.set(true);
		});
		Set<Identifier> heard = ConcurrentHashMap.newKeySet();
		SoundEventListener listener = (sound, data, range) -> heard.add(sound.getIdentifier());
		context.runOnClient(mc -> mc.getSoundManager().addListener(listener));
		try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
			singleplayer.getConnection().waitForChunksRender();
			BlockPos origin = buildScene(singleplayer);
			context.waitFor(mc -> mc.player.blockPosition().equals(origin) && VeldarKeys.gateOpen(mc), 50);
			context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
			observing.set(true);
			soloBulwark(context, singleplayer, origin, heard);
			bulwark(context, singleplayer, origin, heard);
			thirst(context, singleplayer, origin, heard);
			smoke(context, singleplayer, origin, heard);
			check(!receivedText.get(), "the powers sent no chat or action bar text");
		} finally {
			observing.set(false);
			context.runOnClient(mc -> {
				mc.getSoundManager().removeListener(listener);
				mc.options.setCameraType(CameraType.FIRST_PERSON);
			});
		}
	}

	private static BlockPos buildScene(TestSingleplayerContext singleplayer) {
		return singleplayer.getServer().computeOnServer(server -> {
			server.setDifficulty(Difficulty.NORMAL, true);
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			player.setGameMode(GameType.SURVIVAL);
			var level = player.level();
			BlockPos origin = player.blockPosition().above(24);
			for (BlockPos floor : BlockPos.betweenClosed(origin.offset(-8, -1, -6), origin.offset(8, -1, 15))) {
				level.setBlockAndUpdate(floor, Blocks.POLISHED_DEEPSLATE.defaultBlockState());
			}
			teleport(player, origin);
			ChillTestUtil.credits(player, 40);
			ManaService.fill(player);
			return origin;
		});
	}

	private static int reserve() {
		return ClientSigns.get().stream().map(ClientSigns.Shown::sign).filter(sign -> sign.id().equals(SignIds.BULWARK))
			.mapToInt(sign -> {
				check(SignRow.spriteOf(sign).equals(Veldar.id("sign/bulwark")), "the reserve has its own HUD sprite");
				return sign.number();
			}).findFirst().orElse(0);
	}

	private static void soloBulwark(ClientGameTestContext context, TestSingleplayerContext singleplayer, BlockPos origin, Set<Identifier> heard) {
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			ItemStack chest = master(player, "iron_heart");
			chest.remove(DataComponents.ENCHANTMENTS);
			player.setItemSlot(EquipmentSlot.CHEST, chest);
			player.setHealth(20);
		});
		context.waitFor(mc -> mc.player.getItemBySlot(EquipmentSlot.CHEST).is(VeldarItems.IRON_HEART), 40);
		context.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT));
		context.getInput().lookAt(origin.south(4).above());
		context.getInput().pressKey(VeldarKeys.ARMOR);
		context.waitFor(mc -> reserve() == 12, 40);
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			check(server.getPlayerList().getPlayerCount() == 1, "the owner is alone in the world");
			player.hurtServer(player.level(), player.damageSources().fall(), 10);
			check(player.getHealth() == 16, "solo fall hit took four of ten");
		});
		context.waitFor(mc -> reserve() == 6 && heard.contains(SoundEvents.IRON_HIT.location())
			&& particles(mc.particleEngine.countParticles()) >= 8, 30);
		shot(context, "bulwark_solo_fall");
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			player.setHealth(20);
			player.damageCooldownTime = 0;
			CooldownService.resetAll(player);
			ManaService.fill(player);
		});
		heard.remove(SoundEvents.CHAIN_PLACE.location());
	}

	private static void bulwark(ClientGameTestContext context, TestSingleplayerContext singleplayer, BlockPos origin, Set<Identifier> heard) {
		record Scene(TestUtil.Connected connection, Husk attacker) {
		}
		Scene scene = singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			TestUtil.Connected connection = TestUtil.connect(player.level(), Vec3.atBottomCenterOf(origin.south(5)), "Shieldmate");
			connection.player().setGameMode(GameType.SURVIVAL);
			connection.player().connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
			connection.player().setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.TURTLE_HELMET));
			ItemStack chest = master(player, "iron_heart");
			chest.remove(DataComponents.ENCHANTMENTS);
			player.setItemSlot(EquipmentSlot.CHEST, chest);
			return new Scene(connection, husk(player, origin.south(5).east(2), 80));
		});
		ServerPlayer ally = scene.connection().player();
		try {
			context.waitFor(mc -> mc.level.getEntity(ally.getId()) != null && mc.player.getItemBySlot(EquipmentSlot.CHEST).is(VeldarItems.IRON_HEART), 60);
			context.runOnClient(mc -> {
				mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
				mc.gui.hud.getChat().clearMessages(false);
			});
			context.getInput().lookAt(origin.south(4).east(3).above());
			context.getInput().pressKey(VeldarKeys.ARMOR);
			context.waitFor(mc -> heard.contains(SoundEvents.CHAIN_PLACE.location()) && reserve() == 12 && particles(mc.particleEngine.countParticles()) >= 8, 40);
			shot(context, "bulwark_linked");
			float transferred = singleplayer.getServer().computeOnServer(server -> {
				ServerPlayer wearer = singleplayer.getConnection().getServerPlayer();
				check(Bulwark.protects(wearer, ally), "Z placed a link to the online survival player");
				float wearerHealth = wearer.getHealth();
				float allyHealth = ally.getHealth();
				ally.hurtServer(ally.level(), ally.damageSources().mobAttack(scene.attacker()), 4);
				float share = wearerHealth - wearer.getHealth();
				check(ally.getHealth() == allyHealth && share > 0 && share <= 2, "one share was transferred through the wearer's armor");
				return share;
			});
			context.waitFor(mc -> heard.contains(SoundEvents.CHAIN_HIT.location()) && reserve() == Math.ceil(12 - transferred), 30);
			shot(context, "bulwark_intercept");
			singleplayer.getServer().runOnServer(server -> {
				ServerPlayer wearer = singleplayer.getConnection().getServerPlayer();
				float wearerHealth = wearer.getHealth();
				wearer.damageCooldownTime = 0;
				wearer.hurtServer(wearer.level(), wearer.damageSources().fall(), 15);
				check(wearer.getHealth() == wearerHealth - 6, "a personal hit spent nine points from the same reserve");
			});
			float last = 12 - transferred - 9;
			context.waitFor(mc -> reserve() == Math.ceil(last), 25);
			singleplayer.getServer().runOnServer(server -> {
				ServerPlayer wearer = singleplayer.getConnection().getServerPlayer();
				float wearerHealth = wearer.getHealth();
				float allyHealth = ally.getHealth();
				wearer.damageCooldownTime = 0;
				wearer.hurtServer(wearer.level(), wearer.damageSources().fall(), 8);
				float wounded = wearerHealth - 8 + last;
				check(Math.abs(wearer.getHealth() - wounded) < 0.0001F, "the owner used only the last shared reserve");
				check(!Bulwark.protects(wearer, ally), "exhaustion removed the link");
				ally.hurtServer(ally.level(), ally.damageSources().mobAttack(scene.attacker()), 4);
				check(ally.getHealth() < allyHealth && Math.abs(wearer.getHealth() - wounded) < 0.0001F, "the next hit stayed on the ally");
			});
			context.waitFor(mc -> reserve() == 0 && heard.contains(SoundEvents.IRON_BREAK.location())
				&& heard.contains(SoundEvents.CHAIN_BREAK.location()), 30);
			shot(context, "bulwark_shared_exhausted");
		} finally {
			singleplayer.getServer().runOnServer(server -> {
				scene.attacker().discard();
				scene.connection().leave();
				singleplayer.getConnection().getServerPlayer().setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
			});
		}
	}

	private static void thirst(ClientGameTestContext context, TestSingleplayerContext singleplayer, BlockPos origin, Set<Identifier> heard) {
		record Group(Husk center, Husk left, Husk right) {
		}
		Group group = singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			player.getInventory().setSelectedSlot(0);
			player.getInventory().setItem(0, master(player, "dry_wind"));
			player.getFoodData().setFoodLevel(12);
			player.setHealth(10);
			ManaService.fill(player);
			return new Group(husk(player, origin.south(3), 80), husk(player, origin.south(4).east(2), 80),
				husk(player, origin.south(4).west(2), 80));
		});
		int id = group.center().getId();
		context.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
		context.waitFor(mc -> mc.level.getEntity(id) != null && mc.level.getEntity(group.left().getId()) != null
			&& mc.level.getEntity(group.right().getId()) != null && mc.player.getMainHandItem().is(VeldarItems.DRY_WIND), 40);
		singleplayer.getServer().runOnServer(server -> {
			Husk target = (Husk) server.overworld().getEntity(id);
			Drought.lay(target, 5);
			check(Drought.dried(target), "the target is visibly dried before X");
		});
		context.waitFor(mc -> scale((LivingEntity) mc.level.getEntity(id)) < 0.9, 40);
		context.getInput().lookAt(origin.south(3).above());
		context.waitTicks(4);
		shot(context, "thirst_dried");
		heard.remove(SoundEvents.WITHER_SKELETON_AMBIENT.location());
		context.getInput().pressKey(VeldarKeys.ABILITY);
		context.waitFor(mc -> heard.contains(SoundEvents.WITHER_SKELETON_AMBIENT.location())
			&& scale((LivingEntity) mc.level.getEntity(id)) > 0.99
			&& particles(mc.particleEngine.countParticles()) >= 8, 40);
		shot(context, "thirst_burst");
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			Husk target = (Husk) server.overworld().getEntity(id);
			check(Drought.stacks(target) == 0 && target.getHealth() == 72.5F, "X consumed the stacks and dealt 7.5 damage");
			check(group.left().getHealth() == 72.5F && group.right().getHealth() == 72.5F, "X hit the group once per mob");
			check(player.getHealth() == 10 && player.getFoodData().getFoodLevel() == 12, "X kept health and food unchanged");
			group.center().discard();
			group.left().discard();
			group.right().discard();
		});
	}

	private static void smoke(ClientGameTestContext context, TestSingleplayerContext singleplayer, BlockPos origin, Set<Identifier> heard) {
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			player.getInventory().setItem(0, master(player, "windfall"));
			ManaService.fill(player);
			player.setHealth(20);
		});
		context.waitFor(mc -> mc.player.getMainHandItem().is(VeldarItems.WINDFALL), 40);
		context.getInput().lookAt(origin.south(2).above());
		context.getInput().pressKey(VeldarKeys.ABILITY);
		context.waitFor(mc -> heard.contains(SoundEvents.RAVAGER_ROAR.location()), 30);

		int id = singleplayer.getServer().computeOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			Skeleton archer = EntityTypes.SKELETON.create(player.level(), EntitySpawnReason.COMMAND);
			Vec3 at = Vec3.atBottomCenterOf(origin.south(2));
			archer.snapTo(at.x, at.y, at.z);
			archer.setPersistenceRequired();
			archer.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0);
			archer.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
			archer.setTarget(player);
			player.level().addFreshEntity(archer);
			archer.reassessWeaponGoal();
			return archer.getId();
		});
		context.waitFor(mc -> mc.level.getEntity(id) instanceof Skeleton archer && archer.isUsingItem(), 60);
		context.getInput().pressKey(VeldarKeys.THIRD);
		context.waitFor(mc -> heard.contains(SoundEvents.PLAYER_ATTACK_SWEEP.location())
			&& particles(mc.particleEngine.countParticles()) >= 20, 35);
		shot(context, "smoke_sweep");
		context.getInput().pressKey(options -> options.keyAttack);
		context.waitFor(mc -> mc.level.getEntity(id) instanceof Skeleton archer && archer.hurtTime > 0, 20);
		singleplayer.getServer().runOnServer(server -> {
			ServerPlayer player = singleplayer.getConnection().getServerPlayer();
			Skeleton archer = (Skeleton) player.level().getEntity(id);
			check(CooldownService.remainingTicks(player, Smoke.POWER) > 0, "H interrupted the draw and started the lock");
			check(Berserk.raging(player), "H left Berserk running");
			check(archer.getHealth() < archer.getMaxHealth(), "the follow-up attack hit the archer");
			archer.discard();
		});
	}

	private static Husk husk(ServerPlayer player, BlockPos cell, float health) {
		Husk husk = EntityTypes.HUSK.create(player.level(), EntitySpawnReason.COMMAND);
		Vec3 at = Vec3.atBottomCenterOf(cell);
		husk.snapTo(at.x, at.y, at.z);
		husk.setNoAi(true);
		husk.setPersistenceRequired();
		husk.getAttribute(Attributes.MAX_HEALTH).setBaseValue(health);
		husk.setHealth(health);
		player.level().addFreshEntity(husk);
		return husk;
	}

	private static double scale(LivingEntity entity) {
		return entity.getAttributeValue(Attributes.SCALE);
	}

	private static ItemStack master(ServerPlayer player, String id) {
		return MasterService.reissue(player.level().getServer(), Masters.byId(Veldar.id(id)).orElseThrow(), player.nameAndId(), 2).stack();
	}

	private static void teleport(ServerPlayer player, BlockPos cell) {
		Vec3 at = Vec3.atBottomCenterOf(cell);
		player.teleportTo(at.x, at.y, at.z);
	}

	private static int particles(String debug) {
		return Integer.parseInt(debug.substring(debug.indexOf("T ") + 2).trim());
	}

	private static void shot(ClientGameTestContext context, String name) {
		check(Files.isRegularFile(context.takeScreenshot(name)), "saved " + name);
	}

	private static void check(boolean passed, String message) {
		if (!passed) throw new AssertionError(message);
	}
}
