package ru.vadim.client.mixin;

import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ru.vadim.VadimNaTrone;
import ru.vadim.client.room.Room4CameraClient;

/**
 * Комната 4 (Оператор): скрытые стрелки Вадима и скрытый знак лифта видны ТОЛЬКО при включённом ночном режиме камеры (N).
 * Активированные (золотые) стрелки имеют другую модель (room4_mark_lit) и видны всем всегда.
 */
@Mixin(EntityRenderer.class)
public abstract class OperatorNightVisionMixin {
	private static final Identifier HIDDEN_MARK = VadimNaTrone.id("room4_mark_hidden");
	private static final Identifier EXIT_MARK = VadimNaTrone.id("room4_exit_mark");

	@Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true)
	private void vadim$onlyInNightVision(Entity e, Frustum frustum, double x, double y, double z, CallbackInfoReturnable<Boolean> cir) {
		if (Room4CameraClient.nightActive()) return;
		if (e instanceof Display.ItemDisplay d) {
			Identifier model = d.getItemStack().get(DataComponents.ITEM_MODEL);
			if (HIDDEN_MARK.equals(model) || EXIT_MARK.equals(model)) {
				cir.setReturnValue(false);
			}
		}
	}
}
