package ru.vadim.client.mixin;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.contextualbar.LocatorBarRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.vadim.client.ClientZone;

/** Комната 4 «Бэкрумс»: убираем ванильный компас-локатор игроков над хотбаром. */
@Mixin(LocatorBarRenderer.class)
public abstract class Room4HideLocatorBarMixin {
	@Inject(method = "renderBackground", at = @At("HEAD"), cancellable = true)
	private void vadim$hideLocatorBg(GuiGraphics g, DeltaTracker dt, CallbackInfo ci) {
		if (ClientZone.room4()) ci.cancel();
	}

	@Inject(method = "render", at = @At("HEAD"), cancellable = true)
	private void vadim$hideLocatorDots(GuiGraphics g, DeltaTracker dt, CallbackInfo ci) {
		if (ClientZone.room4()) ci.cancel();
	}
}
