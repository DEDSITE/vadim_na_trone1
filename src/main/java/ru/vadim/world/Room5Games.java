package ru.vadim.world;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

import java.util.List;

/**
 * Заглушка совместимости: все 7 анимированных 3D-игр Комнаты 5 (Слоты, Блэкджек «21», Рулетка Красное/Чёрное,
 * Утиные бега, Колесо Фортуны, Плинко и Покер) теперь работают напрямую на блоках MineVegas Casino (1.21.11)
 * с физическими фишками Вадима ($100) через датапак-тег data/roulettecasino/tags/item/bets.json.
 */
public final class Room5Games {
	private Room5Games() {}

	public static void register() {}

	static boolean onInteract(ServerLevel l, ServerPlayer p, Entity e) { return false; }

	static void tick(ServerLevel l, List<ServerPlayer> here, long now) {}

	static void resetAll(ServerLevel l) {}

	public static void debugStartDuckRace(ServerLevel l) {}
}
