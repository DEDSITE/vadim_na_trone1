package ru.vadim.mixin;

import com.mojang.datafixers.util.Pair;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import ru.vadim.item.ModItems;

import java.util.ArrayList;
import java.util.List;

/**
 * Комната 4 (7д): невидимый нож — другие игроки не видят его ни в руке, ни от 3-го лица.
 * ClientboundSetEquipmentPacket уходит только наблюдателям (сам владелец видит свой инвентарь напрямую),
 * поэтому подмена KNIFE -> EMPTY в этом пакете полностью скрывает предмет от остальных клиентов.
 */
@Mixin(ClientboundSetEquipmentPacket.class)
public abstract class HideKnifeMixin {
	@ModifyVariable(method = "<init>(ILjava/util/List;)V", at = @At("HEAD"), argsOnly = true)
	private static List<Pair<EquipmentSlot, ItemStack>> vadim$hideKnife(List<Pair<EquipmentSlot, ItemStack>> slots) {
		boolean has = false;
		for (var p : slots) {
			if (p.getSecond().is(ModItems.KNIFE)) { has = true; break; }
		}
		if (!has) return slots;
		List<Pair<EquipmentSlot, ItemStack>> out = new ArrayList<>(slots.size());
		for (var p : slots) {
			out.add(p.getSecond().is(ModItems.KNIFE) ? Pair.of(p.getFirst(), ItemStack.EMPTY) : p);
		}
		return out;
	}
}
