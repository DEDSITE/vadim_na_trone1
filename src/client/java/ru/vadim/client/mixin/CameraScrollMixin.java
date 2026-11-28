package ru.vadim.client.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.vadim.client.room.Room4CameraClient;

/** Комната 4 (7г): колесо мыши в ночном режиме камеры оператора — зум вместо смены слота. */
@Mixin(MouseHandler.class)
public abstract class CameraScrollMixin {
	@Inject(method = "onScroll", at = @At("HEAD"), cancellable = true)
	private void vadim$camZoom(long window, double dx, double dy, CallbackInfo ci) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.screen == null && Room4CameraClient.nightActive() && window == mc.getWindow().handle() && dy != 0) {
			Room4CameraClient.scroll(dy);
			ci.cancel();
		}
	}
}
