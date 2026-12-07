package dev.veldar.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.Model;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.layers.EquipmentLayerRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.resources.model.EquipmentClientInfo.LayerType;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.equipment.EquipmentAsset;
import net.minecraft.world.item.equipment.EquipmentAssets;

import dev.veldar.Veldar;
import dev.veldar.client.ClientPatrol;
import dev.veldar.item.VeldarItems;

@Mixin(EquipmentLayerRenderer.class)
abstract class PatrolHelmetLayerMixin {
	private static final ResourceKey<EquipmentAsset> VELDAR_PATROL_MARK =
		ResourceKey.create(EquipmentAssets.ROOT_ID, Veldar.id("night_hag_patrol_trim"));

	@Shadow
	public abstract <S> void renderLayers(LayerType layer, ResourceKey<EquipmentAsset> asset, Model<? super S> model,
		S state, ItemStack stack, PoseStack pose, SubmitNodeCollector output, int light, Identifier playerTexture, int outline, int order);

	@Inject(method = "renderLayers(Lnet/minecraft/client/resources/model/EquipmentClientInfo$LayerType;Lnet/minecraft/resources/ResourceKey;Lnet/minecraft/client/model/Model;Ljava/lang/Object;Lnet/minecraft/world/item/ItemStack;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;ILnet/minecraft/resources/Identifier;II)V",
		at = @At("TAIL"))
	private <S> void veldar$patrolTrim(LayerType layer, ResourceKey<EquipmentAsset> asset, Model<? super S> model,
		S state, ItemStack stack, PoseStack pose, SubmitNodeCollector output, int light, Identifier playerTexture, int outline, int order,
		CallbackInfo ci) {
		if (layer != LayerType.HUMANOID || !stack.is(VeldarItems.NIGHT_HAG)
			|| !(state instanceof AvatarRenderState avatar) || !ClientPatrol.helmetLit(avatar.id)) return;
		renderLayers(layer, VELDAR_PATROL_MARK, model, state, ItemStack.EMPTY, pose, output, LightCoordsUtil.FULL_BRIGHT, null, outline, order + 2);
	}
}
