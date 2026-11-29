package ru.vadim.client;

import net.minecraft.client.Camera;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.material.FogType;

/**
 * Атмосфера мода: туман, тёплый свет, пост-эффект. Работает в хабе (ночной город) и на заводе.
 * Дальше сюда добавятся комнаты Вадима.
 */
public final class ClientAtmo {
	/** Ночной город: тёмно-синий туман, улица уходит в темноту. */
	private static final float[] HUB_FOG = {0.035f, 0.042f, 0.065f};
	/** Завод: холодный серо-зелёный туман, сырость и пыль. */
	private static final float[] ZAVOD_FOG = {0.042f, 0.050f, 0.050f};

	private ClientAtmo() {}

	public static void tick() {}

	public static boolean active() { return ClientZone.hub() || ClientZone.zavod() || (ClientZone.rooms() && !ClientZone.room3() && !ClientZone.room4() && !ClientZone.room5Mine()); }
	/** 0..1 — насколько темно (для пост-эффекта: виньетка, зерно). */
	public static float darkness() { return ClientZone.hub() ? 0.55f : ClientZone.zavod() ? 0.5f : ClientZone.room5() ? 0.36f : ClientZone.room6() ? 0.42f : ClientZone.rooms() ? (ClientZone.studio() ? 0.35f : 0.6f) : 0f; }
	public static float chase() { return 0f; }
	/** 1 — уютная сцена (бар / казино / клуб): цвета не приглушаем, виньетка мягче. */
	public static float cozy() { return (ClientZone.hub() || ClientZone.room5() || ClientZone.room6()) ? 1f : 0f; }

	public static boolean fogApplies(Camera camera) {
		if (!active() && !ClientZone.room4()) return false;   // бэкрумс: только чёрный туман, без пост-эффекта
		if (camera.getFluidInCamera() != FogType.NONE) return false;
		Entity e = camera.entity();
		return !(e instanceof LivingEntity living
				&& (living.hasEffect(MobEffects.BLINDNESS) || living.hasEffect(MobEffects.DARKNESS)));
	}

	/** Газ (3г): туман зеленеет и сгущается. */
	private static final float[] GAS_FOG = {0.10f, 0.20f, 0.05f};
	/** Казино (комната 5): лёгкий бархатный фиолетовый дымок вдалеке. */
	private static final float[] CASINO_FOG = {0.09f, 0.03f, 0.12f};
	/** Клуб «ТРОН» (комната 6): андеграундный дым под софитами (тёмно-багровый). */
	private static final float[] CLUB_FOG = {0.08f, 0.02f, 0.06f};

	public static float[] fogColor() {
		if (ClientZone.room4()) return new float[]{0f, 0f, 0f};   // бэкрумс: чёрный туман, как в Стрипухоеде
		if (ClientZone.room5()) return CASINO_FOG.clone();
		if (ClientZone.room6()) return CLUB_FOG.clone();
		float[] c = (ClientZone.hub() ? HUB_FOG : ZAVOD_FOG).clone();
		float g = ru.vadim.client.zavod.ZavodFinalClient.green();
		for (int i = 0; i < 3; i++) c[i] += (GAS_FOG[i] - c[i]) * g;
		return c;
	}
	public static float fogStart() {
		float base = ClientZone.room4()
				? (ru.vadim.client.room.Room4CameraClient.nightActive() ? 18f : 6f)
				: ClientZone.room5() ? 32f
				: ClientZone.room6() ? 24f
				: ClientZone.hub() ? 18f : ClientZone.studio() ? 8f : ClientZone.rooms() ? 2f : 6f;
		return base * (1f - ru.vadim.client.zavod.ZavodFinalClient.green());
	}
	public static float fogEnd() {
		float base = ClientZone.room4()
				? (ru.vadim.client.room.Room4CameraClient.nightActive() ? 45f : 30f)
				: ClientZone.room5() ? 95f
				: ClientZone.room6() ? 82f
				: ClientZone.hub() ? 72f : ClientZone.studio() ? 44f : ClientZone.rooms() ? 30f : 84f;
		return base + (7f - base) * ru.vadim.client.zavod.ZavodFinalClient.green();
	}
}
