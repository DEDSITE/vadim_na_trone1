package ru.vadim.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.state.CameraRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.vadim.client.ClientZone;

/** Комната 4 «Бэкрумс»: скрываем ники игроков над головами (чтобы не палить друг друга сквозь стены и не отличать Разлучника по нику). */
@Mixin(AvatarRenderer.class)
public abstract class Room4HideNameTagMixin {
	@Inject(method = "submitNameTag(Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/CameraRenderState;)V",
			at = @At("HEAD"), cancellable = true)
	private void vadim$hidePlayerNameInRoom4(AvatarRenderState state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState cam, CallbackInfo ci) {
		if (ClientZone.room4()) ci.cancel();
	}
}
