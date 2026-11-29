package ru.vadim.client;

import net.minecraft.client.Minecraft;
import ru.vadim.world.Places;

/** Где сейчас игрок (по измерению). */
public final class ClientZone {
	private ClientZone() {}

	public static boolean hub() {
		Minecraft mc = Minecraft.getInstance();
		return mc.level != null && mc.level.dimension() == Places.HUB;
	}

	public static boolean rooms() {
		Minecraft mc = Minecraft.getInstance();
		return mc.level != null && mc.level.dimension() == Places.ROOMS;
	}

	public static boolean zavod() {
		Minecraft mc = Minecraft.getInstance();
		return mc.level != null && mc.level.dimension() == Places.ZAVOD;
	}

	/** Комната 3 «Мини-мир» (светлый мир 40×40, x 41..80). */
	public static boolean room3() {
		var mc = net.minecraft.client.Minecraft.getInstance();
		return rooms() && mc.player != null && ru.vadim.world.Room3.inRoom3(mc.player.getX(), mc.player.getZ());
	}

	/** Комната 4 «Бэкрумс» (лабиринт Level 0, x 200..350). */
	public static boolean room4() {
		var mc = net.minecraft.client.Minecraft.getInstance();
		return rooms() && mc.player != null && ru.vadim.world.Room4.inRoom4(mc.player.getX(), mc.player.getZ());
	}

	/** Комната 5 «Казино Вадима» (роскошный зал 45×45, x 400..444). */
	public static boolean room5() {
		var mc = net.minecraft.client.Minecraft.getInstance();
		return rooms() && mc.player != null && ru.vadim.world.Room5.inRoom5(mc.player.getX(), mc.player.getZ());
	}

	/** Каторжные работы (Говношахта Вадима, светлый мини-мир x 500..526). */
	public static boolean room5Mine() {
		var mc = net.minecraft.client.Minecraft.getInstance();
		return rooms() && mc.player != null && ru.vadim.world.Room5Mine.in(mc.player.getX(), mc.player.getZ());
	}

	/** Комната 6 «Клуб ТРОН» (андеграунд-арена + Комната-Пресс, x 598..647). */
	public static boolean room6() {
		var mc = net.minecraft.client.Minecraft.getInstance();
		return rooms() && mc.player != null && ru.vadim.world.Room6.inRoom6(mc.player.getX(), mc.player.getZ());
	}

	/** Студия (комната 2): в измерении комнат и внутри зала студии. */
	public static boolean studio() {
		var mc = net.minecraft.client.Minecraft.getInstance();
		return rooms() && mc.player != null && ru.vadim.world.Room2.inStudio(mc.player.getX(), mc.player.getZ());
	}
}
