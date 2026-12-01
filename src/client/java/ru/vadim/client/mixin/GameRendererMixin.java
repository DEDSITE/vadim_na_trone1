package ru.vadim.client.mixin;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.vadim.client.render.FlashlightLights;
import ru.vadim.client.render.HorrorPost;

@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
	/** Пост-эффект сразу после отрисовки мира (вместе с рукой), до интерфейса. */
	@Inject(method = "render", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/LevelRenderer;doEntityOutline()V", shift = At.Shift.AFTER))
	private void vadim$horrorPost(DeltaTracker deltaTracker, boolean renderLevel, CallbackInfo ci) {
		HorrorPost.render(deltaTracker.getGameTimeDeltaTicks());
	}

	/** Катсцена с новостями, зум камеры оператора в комнате 4 и зум на MC Вадима в комнате 6! */
	@com.llamalad7.mixinextras.injector.ModifyReturnValue(method = "getFov", at = @At("RETURN"))
	private float vadim$newsFov(float fov, net.minecraft.client.Camera camera, float partialTick, boolean useFovSetting) {
		if (useFovSetting && ru.vadim.client.news.ClientNews.active()) return 60f;
		if (useFovSetting && ru.vadim.client.room.Room4CameraClient.nightActive()) return fov * ru.vadim.client.room.Room4CameraClient.fovScale();
		if (useFovSetting) {
			float r6 = ru.vadim.client.room.Room6BattleClient.fovScale();
			if (Math.abs(r6 - 1.0f) > 0.0005f) return fov * r6;
		}
		return fov;
	}

	/** Камера видеонаблюдения в цеху + плавное наведение камеры на MC Вадима во время его куплета в комнате 6. */
	@Inject(method = "renderLevel", at = @At("HEAD"))
	private void vadim$cctv(DeltaTracker deltaTracker, CallbackInfo ci) {
		ru.vadim.client.zavod.CctvFeed.render(deltaTracker);
		ru.vadim.client.room.Room6BattleClient.onRenderFrame();
	}

	/** Финал завода: качание в газу, падение на бок, подъём с пола + тряска лифта комнаты 4. */
	@Inject(method = "bobHurt", at = @At("HEAD"))
	private void vadim$finalPose(com.mojang.blaze3d.vertex.PoseStack pose, float partial, CallbackInfo ci) {
		ru.vadim.client.zavod.ZavodFinalClient.applyPose(pose, partial);
		ru.vadim.client.room.Room1Client.applyPose(pose, partial);
		ru.vadim.client.room.Room4Client.applyPose(pose, partial);
		ru.vadim.client.room.Room6Client.applyPose(pose, partial);
	}

	/** Рука в первом лице рисуется в другой системе координат — гасим для неё фонари. */
	@Inject(method = "renderLevel", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/GameRenderer;renderItemInHand(FZLorg/joml/Matrix4f;)V"))
	private void vadim$beforeHand(DeltaTracker deltaTracker, CallbackInfo ci) {
		FlashlightLights.beforeHand();
	}
}
