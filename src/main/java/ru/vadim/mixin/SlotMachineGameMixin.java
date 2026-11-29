package ru.vadim.mixin;

import fr.minevegas.casino.SlotMachineGame;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Фикс слот-машин MineVegas: 2 вишенки/яблочка на ЛЮБЫХ позициях (1+2, 2+3 или 1+3)
 * засчитываются как выигрышная комбинация 2 вишенок (x3, строка 6), а не забирают ставку.
 */
@Mixin(value = SlotMachineGame.class, remap = false)
public abstract class SlotMachineGameMixin {
	@Inject(method = "evaluate(III)Lfr/minevegas/casino/SlotMachineGame$Result;", at = @At("RETURN"), cancellable = true, remap = false)
	private static void vadim$anyTwoCherries(int a, int b, int c, CallbackInfoReturnable<SlotMachineGame.Result> cir) {
		SlotMachineGame.Result res = cir.getReturnValue();
		if (res != null && res.multiplier() >= 3) return;
		int cherries = (a == SlotMachineGame.CHERRY ? 1 : 0)
				+ (b == SlotMachineGame.CHERRY ? 1 : 0)
				+ (c == SlotMachineGame.CHERRY ? 1 : 0);
		if (cherries == 2) {
			cir.setReturnValue(new SlotMachineGame.Result(3, 6, SlotMachineGame.Kind.WIN));
		}
	}
}
