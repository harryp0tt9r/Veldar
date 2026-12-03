package dev.veldar;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.server.permissions.Permissions;

/**
 * Who is an admin (A56): an operator of game-master level (op level 2) or anyone granted the permission veldar:admin
 * through fabric-permission-api-v1 (LuckPerms maps it to the node veldar.admin). Either one is enough: the vanilla
 * level is checked first, so a permission plugin can add admins but not take an operator's rights away. Admins have
 * no bypass of the access rules (D15); this only opens admin commands and admin reports.
 */
public final class VeldarPermissions {
	public static final Identifier ADMIN = Veldar.id("admin");

	private VeldarPermissions() {
	}

	public static boolean isAdmin(ServerPlayer player) {
		return isOperator(player.permissions()) || player.checkPermission(ADMIN, false);
	}

	// The console and command blocks run at operator level, so they pass by the first check
	public static boolean isAdmin(CommandSourceStack source) {
		return isOperator(source.permissions()) || source.checkPermission(ADMIN, false);
	}

	private static boolean isOperator(PermissionSet permissions) {
		return permissions.hasPermission(Permissions.COMMANDS_GAMEMASTER);
	}
}
