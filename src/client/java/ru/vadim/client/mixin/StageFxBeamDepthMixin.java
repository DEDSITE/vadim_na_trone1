package ru.vadim.client.mixin;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;

/**
 * Убирает запись в depth-буфер у аддитивного pipeline/lightning (RenderTypes.lightning()),
 * которым рисуются лучи прожекторов StageFX.
 *
 * Без этого каждый луч прожектора записывал свой конус в буфер глубины и «проедал»
 * невидимые дыры в LED-экране Room6LedScreen, TextDisplay, ItemDisplay и других лучах позади себя!
 * Depth-тест (LEQUAL) сохраняется, поэтому стены, фермы, Вадим и микрофоны по-прежнему перекрывают лучи.
 */
@Mixin(RenderPipeline.Builder.class)
public abstract class StageFxBeamDepthMixin {
	@Shadow
	private Optional<Identifier> location;

	@Shadow
	private Optional<Boolean> writeDepth;

	@Inject(method = "build", at = @At("HEAD"))
	private void vadim$disableDepthWriteForBeams(CallbackInfoReturnable<RenderPipeline> cir) {
		if (location.isPresent() && "pipeline/lightning".equals(location.get().getPath())) {
			writeDepth = Optional.of(false);
		}
	}
}
