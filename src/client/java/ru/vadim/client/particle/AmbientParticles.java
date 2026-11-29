package ru.vadim.client.particle;

import net.minecraft.client.Minecraft;
import net.minecraft.util.RandomSource;
import ru.vadim.client.ClientZone;
import ru.vadim.particle.ModParticles;

/** Пылинки в воздухе бара: медленно висят, видны в тёплом свете ламп. */
public final class AmbientParticles {
	private AmbientParticles() {}

	public static void tick(Minecraft mc) {
		if (mc.level == null || mc.player == null || mc.isPaused()) return;
		RandomSource r = mc.level.random;
		if (ClientZone.zavod()) {   // пыль в цеху — вокруг игрока, видна в свете ламп
			if (!ru.vadim.world.Zavod.insideShop(mc.player.getX(), mc.player.getY(), mc.player.getZ())) return;
			for (int i = 0; i < 3; i++) {
				double x = mc.player.getX() + (r.nextDouble() - 0.5) * 24, y = mc.player.getEyeY() + (r.nextDouble() - 0.5) * 6,
						z = mc.player.getZ() + (r.nextDouble() - 0.5) * 24;
				if (ru.vadim.world.Zavod.insideShop(x, y, z)) mc.level.addParticle(ModParticles.DUST, x, y, z, 0, 0, 0);
			}
			return;
		}
		if (ClientZone.room5()) {   // пылинки в казино — плотное мягкое кружение в тёплом свете люстр и под куполом Ротонды, как в баре!
			for (int i = 0; i < 6; i++) {
				double x = mc.player.getX() + (r.nextDouble() - 0.5) * 26, y = 64.4 + r.nextDouble() * 8.2,
						z = mc.player.getZ() + (r.nextDouble() - 0.5) * 26;
				if (ru.vadim.world.Room5.inRoom5(x, z)) mc.level.addParticle(ModParticles.DUST, x, y, z, 0, 0, 0);
			}
			// Дополнительный столб пылинок прямо под центральной 3-ярусной люстрой Ротонды
			for (int i = 0; i < 2; i++) {
				double x = ru.vadim.world.Room5.CX + 0.5 + (r.nextDouble() - 0.5) * 9.0;
				double y = 65.2 + r.nextDouble() * 8.5;
				double z = ru.vadim.world.Room5.CZ + 0.5 + (r.nextDouble() - 0.5) * 9.0;
				mc.level.addParticle(ModParticles.DUST, x, y, z, 0, 0, 0);
			}
			return;
		}
		if (ClientZone.room6()) {   // пылинки в лучах клубных софитов андеграунд-клуба «ТРОН»
			for (int i = 0; i < 6; i++) {
				double x = mc.player.getX() + (r.nextDouble() - 0.5) * 24, y = 64.5 + r.nextDouble() * 9.5,
						z = mc.player.getZ() + (r.nextDouble() - 0.5) * 24;
				if (ru.vadim.world.Room6.inRoom6(x, z)) mc.level.addParticle(ModParticles.DUST, x, y, z, 0, 0, 0);
			}
			return;
		}
		if (!ClientZone.hub()) return;
		for (int i = 0; i < 2; i++) {
			double x = -9 + r.nextDouble() * 19, y = 64.3 + r.nextDouble() * 4.4, z = -10 + r.nextDouble() * 13;
			if (mc.player.distanceToSqr(x, y, z) > 14 * 14) continue;
			mc.level.addParticle(ModParticles.DUST, x, y, z, 0, 0, 0);
		}
	}
}
