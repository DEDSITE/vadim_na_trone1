package ru.vadim.client.room;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;
import ru.vadim.VadimNaTrone;
import ru.vadim.client.ClientZone;
import ru.vadim.net.HubPayloads;
import ru.vadim.sound.ModSounds;
import ru.vadim.world.Room6;

import java.util.ArrayList;
import java.util.List;

/**
 * Клиент Комнаты 6 «Клуб ТРОН» + Финальные экраны:
 * - Скрытая пульсация для носителя ножа в фазе предательства («Пришло время. Один удар ножом.»)
 * - Полноэкранный VHS-экран «ВАС ПРЕДАЛИ» для убитых друзей перед спектатором
 * - Аварийная виньетка и дрожь экрана в Комнате-Прессе
 * - Глухой чёрный экран «НЕЛЬЗЯ ПРЕДАВАТЬ ДРУЗЕЙ»
 * - Атмосферные кинематографичные титры с зерном, виньеткой, музыкой и статистикой катки!
 */
public final class Room6Client {
	private static final FontDescription MONO = new FontDescription.Resource(VadimNaTrone.id("pt_mono"));
	private static final FontDescription SANS = new FontDescription.Resource(VadimNaTrone.id("pt_sans"));

	private static int phase = Room6.PHASE_IDLE;
	private static int phaseTick = 0;
	private static int aliveCount = 0;
	private static boolean hasKnife = false;
	private static int betrayedTicks = 0;
	private static float pressProgress = 0f;
	private static String traitorName = "";
	private static String statsSummary = "";
	private static String banner = "";
	private static int bannerTicks = 0;
	private static int localTicks = 0;
	private static boolean exitSent = false;
	private static SoundInstance creditsMusic = null;

	private Room6Client() {}

	public static int phase() { return phase; }
	public static float pressShake() {
		if (!ClientZone.room6() || phase != Room6.PHASE_PRESS) return 0f;
		return 0.35f + pressProgress * 1.45f;
	}

	/** Кинематографическая тряска камеры в Комнате-Прессе при сдвигающихся стенах! */
	public static void applyPose(com.mojang.blaze3d.vertex.PoseStack pose, float partial) {
		float sh = pressShake();
		if (sh <= 0.01f) return;
		float t = localTicks + partial;
		float rx = (float) (Math.sin(t * 1.9) * 0.9 + Math.cos(t * 3.7) * 0.6) * sh;
		float rz = (float) (Math.cos(t * 2.3) * 1.1 + Math.sin(t * 4.1) * 0.7) * sh;
		pose.mulPose(com.mojang.math.Axis.XP.rotationDegrees(rx));
		pose.mulPose(com.mojang.math.Axis.ZP.rotationDegrees(rz));
	}

	public static void onState(HubPayloads.Room6State p) {
		int prev = phase;
		phase = p.phase();
		phaseTick = p.phaseTick();
		aliveCount = p.aliveCount();
		hasKnife = p.hasKnife();
		betrayedTicks = p.betrayedTicks();
		pressProgress = p.pressProgress();
		if (p.traitorName() != null) traitorName = p.traitorName();
		if (p.statsSummary() != null && !p.statsSummary().isEmpty()) statsSummary = p.statsSummary();
		if (p.banner() != null && !p.banner().isEmpty()) {
			banner = p.banner();
			bannerTicks = 100;
		}
		if (phase != Room6.PHASE_CREDITS) {
			exitSent = false;
			stopCreditsMusic();
		} else if (prev != Room6.PHASE_CREDITS) {
			startCreditsMusic();
		}
	}

	private static void startCreditsMusic() {
		stopCreditsMusic();
		Minecraft mc = Minecraft.getInstance();
		creditsMusic = new SimpleSoundInstance(ModSounds.MENU_JAZZ.location(), SoundSource.MUSIC,
				0.55f, 0.96f, SoundInstance.createUnseededRandom(), true, 0,
				SoundInstance.Attenuation.NONE, 0, 0, 0, true);
		mc.getSoundManager().play(creditsMusic);
	}

	private static void stopCreditsMusic() {
		if (creditsMusic != null) {
			Minecraft.getInstance().getSoundManager().stop(creditsMusic);
			creditsMusic = null;
		}
	}

	public static void tick(Minecraft mc) {
		if (!ClientZone.room6() || mc.player == null) {
			if (phase != Room6.PHASE_IDLE || creditsMusic != null) {
				phase = Room6.PHASE_IDLE;
				betrayedTicks = 0;
				bannerTicks = 0;
				hasKnife = false;
				pressProgress = 0f;
				exitSent = false;
				stopCreditsMusic();
			}
			return;
		}
		localTicks++;
		if (bannerTicks > 0) bannerTicks--;
		if (betrayedTicks > 0) betrayedTicks--;
		if (phase == Room6.PHASE_CREDITS || phase == Room6.PHASE_MORAL || phase == Room6.PHASE_PRESS) {
			phaseTick++;
		}
		// В титрах (после первых 3 сек): Enter или Space возвращает в Бар «Трон»
		if (phase == Room6.PHASE_CREDITS && phaseTick > 60 && !exitSent && mc.screen == null) {
			var win = mc.getWindow();
			if (GLFW.glfwGetKey(win.handle(), GLFW.GLFW_KEY_ENTER) == GLFW.GLFW_PRESS
					|| GLFW.glfwGetKey(win.handle(), GLFW.GLFW_KEY_SPACE) == GLFW.GLFW_PRESS) {
				exitSent = true;
				ClientPlayNetworking.send(new HubPayloads.Room6Act(1));
			}
		}
	}

	public static void render(GuiGraphics g, DeltaTracker dt) {
		if (!ClientZone.room6()) return;
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null) return;
		Font font = mc.font;
		int w = g.guiWidth(), h = g.guiHeight();

		// 1. АТМОСФЕРНЫЕ ТИТРЫ (полный экран поверх всего!)
		if (phase == Room6.PHASE_CREDITS) {
			renderCredits(g, font, w, h, dt.getGameTimeDeltaPartialTick(false));
			return;
		}

		// 2. ГЛУХОЙ ЧЁРНЫЙ ЭКРАН: «НЕЛЬЗЯ ПРЕДАВАТЬ ДРУЗЕЙ»
		if (phase == Room6.PHASE_MORAL) {
			g.fill(0, 0, w, h, 0xFF000000);
			float fadeIn = Mth.clamp(phaseTick / 18.0f, 0f, 1f);
			float fadeOut = Mth.clamp((Room6.MORAL_DURATION - phaseTick) / 20.0f, 0f, 1f);
			int a = Math.max(4, Math.round(255 * Math.min(fadeIn, fadeOut)));
			int white = (a << 24) | 0xF5EFE6;
			int subCol = (Math.round(a * 0.65f) << 24) | 0xC8A29A;
			Component title = sans("НЕЛЬЗЯ ПРЕДАВАТЬ ДРУЗЕЙ");
			drawCenteredScaled(g, font, title, w / 2f, h * 0.46f, 2.05f, white);
			if (phaseTick > 30) {
				Component sub = mono("ВАДИМ НА ТРОНЕ");
				drawCenteredScaled(g, font, sub, w / 2f, h * 0.56f, 0.9f, subCol);
			}
			return;
		}

		// 3. ЭКРАН УБИТЫХ ДРУЗЕЙ: «ВАС ПРЕДАЛИ» (багровый VHS-экран перед спектатором!)
		if (betrayedTicks > 0) {
			float fade = betrayedTicks < 22 ? betrayedTicks / 22.0f : 1.0f;
			int bgA = Math.round(238 * fade);
			g.fill(0, 0, w, h, (bgA << 24) | 0x160306);
			// Тонкие VHS-полосы
			for (int y = 0; y < h; y += 4) {
				g.fill(0, y, w, y + 1, (Math.round(52 * fade) << 24));
			}
			// Багровые края
			int redEdge = (Math.round(135 * fade) << 24) | 0x990F22;
			g.fill(0, 0, w, 18, redEdge);
			g.fill(0, h - 18, w, h, redEdge);

			float jitterX = (betrayedTicks > 65) ? ((localTicks % 2 == 0 ? 1 : -1) * 2.5f) : 0f;
			int txtA = Math.max(4, Math.round(255 * fade));
			drawCenteredScaled(g, font, sans("ВАС ПРЕДАЛИ"), w / 2f + jitterX, h * 0.40f, 2.85f, (txtA << 24) | 0xFF2D46);
			String killer = traitorName.isEmpty() ? "Ваш друг" : traitorName;
			drawCenteredScaled(g, font, mono(killer + " воткнул нож вам в спину"), w / 2f, h * 0.53f, 1.05f, (txtA << 24) | 0xF5E6E0);
			drawCenteredScaled(g, font, mono("Режим наблюдателя — смотри, чем это закончится..."), w / 2f, h * 0.61f, 0.82f, (Math.round(txtA * 0.72f) << 24) | 0xB8A6AD);
			return;
		}

		// 4. АВАРИЙНАЯ КРАСНАЯ ВИНЬЕТКА В КОМНАТЕ-ПРЕССЕ
		if (phase == Room6.PHASE_PRESS) {
			float pulse = 0.45f + 0.55f * Mth.abs(Mth.sin(localTicks * 0.25f));
			int a = Math.round((55 + pressProgress * 125) * pulse);
			int col = (Math.min(200, a) << 24) | 0xA80C1E;
			int border = Math.round(16 + pressProgress * 34);
			g.fill(0, 0, w, border, col);
			g.fill(0, h - border, w, h, col);
			g.fill(0, border, border, h - border, col);
			g.fill(w - border, border, w, h - border, col);
			drawCenteredScaled(g, font, mono("СТЕНЫ СЖИМАЮТСЯ!"), w / 2f, 24, 1.05f, 0xFFFF5566);
		}

		// 5. СКРЫТАЯ ПУЛЬСАЦИЯ ТОЛЬКО ДЛЯ НОСИТЕЛЯ НОЖА В ФАЗЕ ПРЕДАТЕЛЬСТВА
		if (phase == Room6.PHASE_BETRAYAL && hasKnife && aliveCount > 1) {
			float pulse = 0.5f + 0.5f * Mth.sin(localTicks * 0.14f);
			int edgeA = Math.round(32 + pulse * 54);
			int red = (edgeA << 24) | 0xB80E24;
			g.fill(0, 0, w, 8, red);
			g.fill(0, h - 8, w, h, red);
			g.fill(0, 8, 8, h - 8, red);
			g.fill(w - 8, 8, w, h - 8, red);
			int bw = 230, bh = 22, bx = (w - bw) / 2, by = h - 62;
			g.fill(bx, by, bx + bw, by + bh, 0xCC180408);
			g.fill(bx, by, bx + bw, by + 1, 0xCCEF4444);
			drawCenteredScaled(g, font, mono("ПРИШЛО ВРЕМЯ · ОДИН УДАР НОЖОМ (ЛКМ)"), w / 2f, by + 7, 0.78f, 0xFFFF8899);
		}

		// 6. КОМПАКТНАЯ ПЛАШКА В ПРАВОМ ВЕРХНЕМ УГЛУ (статус Клуба «ТРОН» — в баттле скрываем, чтобы не мешать ShowHud!)
		if (phase != Room6.PHASE_BATTLE) {
			int pw = 166, ph = phase == Room6.PHASE_IDLE ? 42 : 32, px = w - pw - 8, py = 8;
			g.fill(px - 1, py - 1, px + pw + 1, py + ph + 1, phase >= Room6.PHASE_BETRAYAL ? 0xCCDC2626 : 0xCCA855F7);
			g.fill(px, py, px + pw, py + ph, 0xD4120A14);
			drawScaled(g, font, mono("КЛУБ «ТРОН»"), px + 6, py + 5, 0.78f, 0xFFFF8899);
			String stText = switch (phase) {
				case Room6.PHASE_BETRAYAL -> aliveCount > 1 ? "ВЫЙДЕТ 1 · ЖИВЫХ: " + aliveCount : "ДВЕРЬ ОТКРЫТА!";
				case Room6.PHASE_PRESS -> "ПРЕСС · " + Math.round(pressProgress * 100) + "%";
				default -> "ФИНАЛЬНАЯ АРЕНА";
			};
			int stCol = phase >= Room6.PHASE_BETRAYAL ? (aliveCount <= 1 ? 0xFF4ADE80 : 0xFFF87171) : 0xFFFDE047;
			drawScaled(g, font, sans(stText), px + 6, py + 17, 0.76f, stCol);
			if (phase == Room6.PHASE_IDLE) {
				drawScaled(g, font, mono("[K] Микрофон · ПКМ — играть"), px + 6, py + 30, 0.70f, 0xFF6EE6FF);
			}
		}

		// 7. СРОЧНЫЙ БАННЕР ВВЕРХУ ПО ЦЕНТРУ
		if (bannerTicks > 0 && !banner.isEmpty()) {
			float alpha = bannerTicks < 18 ? bannerTicks / 18.0f : 1.0f;
			int ba = Math.round(215 * alpha);
			int ta = Math.max(4, Math.round(255 * alpha));
			Component bc = sans(banner);
			int tw = Math.round(font.width(bc) * 0.92f) + 20;
			int bx = (w - tw) / 2, by = 14;
			g.fill(bx - 1, by - 1, bx + tw + 1, by + 19, (ba << 24) | 0xE02840);
			g.fill(bx, by, bx + tw, by + 18, (ba << 24) | 0x16090F);
			drawCenteredScaled(g, font, bc, w / 2f, by + 5, 0.92f, (ta << 24) | 0xFFF3E6);
		}
	}

	/** Полноэкранные атмосферные киноплёночные титры со статистикой этой катки. */
	private static void renderCredits(GuiGraphics g, Font font, int w, int h, float pt) {
		// Глубокий тёплый киноплёночный фон
		g.fill(0, 0, w, h, 0xFF090609);
		// Лёгкие плёночные полосы развёртки
		for (int y = 0; y < h; y += 3) {
			g.fill(0, y, w, y + 1, 0x1F000000);
		}
		// Тёплая кинематографическая рамка (letterbox)
		g.fill(0, 0, w, 22, 0xFF040304);
		g.fill(0, h - 24, w, h, 0xFF040304);
		g.fill(0, 22, w, 23, 0x44C99A3B);
		g.fill(0, h - 25, w, h - 24, 0x44C99A3B);

		// Парсим статистику из statsSummary (traitor \n victims \n team \n casinoDay)
		String[] parts = statsSummary.split("\n", -1);
		String tr = parts.length > 0 && !parts[0].isEmpty() ? parts[0] : (traitorName.isEmpty() ? "—" : traitorName);
		String vic = parts.length > 1 && !parts[1].isEmpty() ? parts[1] : "—";
		String team = parts.length > 2 && !parts[2].isEmpty() ? parts[2] : "Герои бара «Трон»";
		String cas = parts.length > 3 && !parts[3].isEmpty() ? parts[3] : "День 3/3";

		List<CreditLine> lines = new ArrayList<>();
		lines.add(new CreditLine("КОНЕЦ ФИЛЬМА", 0.95f, 0xFFD8A84E, true, 16));
		lines.add(new CreditLine("ВАДИМ НА ТРОНЕ", 2.25f, 0xFFF7EFE4, false, 36));
		lines.add(new CreditLine("«Нельзя предавать друзей»", 1.0f, 0xFFE0485C, false, 44));

		lines.add(new CreditLine("— В РОЛЯХ —", 0.9f, 0xFFD8A84E, true, 18));
		lines.add(new CreditLine(team, 1.15f, 0xFFFFFFFF, false, 26));
		lines.add(new CreditLine("Главный босс и продюсер:  Вадим на Троне", 0.95f, 0xFFD0C4CC, false, 16));
		lines.add(new CreditLine("Бармен и свидетель:  Тимофей", 0.95f, 0xFFD0C4CC, false, 16));
		lines.add(new CreditLine("Охрана мини-мира:  Мини-Говнозавры", 0.95f, 0xFFD0C4CC, false, 36));

		lines.add(new CreditLine("— ИТОГИ ЭТОЙ КАТКИ —", 0.9f, 0xFFD8A84E, true, 18));
		lines.add(new CreditLine("Предатель с ножом:  " + tr, 1.05f, 0xFFFF6B7A, false, 18));
		lines.add(new CreditLine("Пали в спину:  " + vic, 0.95f, 0xFFE5D7DE, false, 18));
		lines.add(new CreditLine("Казино Вадима:  " + cas, 0.95f, 0xFFFDE047, false, 18));
		lines.add(new CreditLine("Судьба предателя:  Раздавлен комнатой-заглушкой", 0.95f, 0xFFC8B8C0, false, 38));

		lines.add(new CreditLine("— ПРОЙДЕННЫЙ ПУТЬ —", 0.9f, 0xFFD8A84E, true, 18));
		lines.add(new CreditLine("00 · Бар «Трон» и выпуск «Город 24»", 0.9f, 0xFFCFC3CA, false, 15));
		lines.add(new CreditLine("01 · Заброшенный Завод («ПРОИЗ ОДСТ О ГО НА»)", 0.9f, 0xFFCFC3CA, false, 15));
		lines.add(new CreditLine("02 · Комната 1 «Стулья»", 0.9f, 0xFFCFC3CA, false, 15));
		lines.add(new CreditLine("03 · Комната 2 «Студия Вадим-203»", 0.9f, 0xFFCFC3CA, false, 15));
		lines.add(new CreditLine("04 · Комната 3 «Мини-мир»", 0.9f, 0xFFCFC3CA, false, 15));
		lines.add(new CreditLine("05 · Комната 4 «Бэкрумс · Level 0»", 0.9f, 0xFFCFC3CA, false, 15));
		lines.add(new CreditLine("06 · Комната 5 «Казино Вадима» и Каторга", 0.9f, 0xFFCFC3CA, false, 15));
		lines.add(new CreditLine("07 · Комната 6 «Клуб ТРОН» · Финал", 0.9f, 0xFFFF8899, false, 44));

		lines.add(new CreditLine("СПАСИБО ЗА ИГРУ, РОДНЫЕ!", 1.45f, 0xFFF5E6C4, false, 24));
		lines.add(new CreditLine("КАССЕТА №1 · КОНЕЦ ПЛЁНКИ", 0.85f, 0xFF9C8D96, true, 20));

		// Плавный скролл снизу вверх (~18 px/сек)
		float sec = (phaseTick + pt) / 20.0f;
		float y = h - 34f - sec * 19.5f;
		for (CreditLine cl : lines) {
			if (y > 24 && y < h - 28) {
				// Мягкое затухание у верхней и нижней границ кадра
				float topFade = Mth.clamp((y - 24f) / 36f, 0f, 1f);
				float botFade = Mth.clamp((h - 28f - y) / 36f, 0f, 1f);
				int a = Math.max(4, Math.round(255 * Math.min(topFade, botFade)));
				int col = (a << 24) | (cl.color & 0x00FFFFFF);
				Component comp = cl.isMono ? mono(cl.text) : sans(cl.text);
				drawCenteredScaled(g, font, comp, w / 2f, y, cl.scale, col);
			}
			y += cl.gap;
		}

		// Вверху слева — «плёночный» таймкод, внизу — подсказка выхода
		drawScaled(g, font, mono("ПЛЁНКА ФИНАЛ · ТИТРЫ"), 12, 7, 0.78f, 0x99E5D5C5);
		if (phaseTick > 60) {
			String hint = exitSent ? "Возвращаемся в бар «Трон»..." : "[ENTER / SPACE] — вернуться в бар «Трон»";
			drawCenteredScaled(g, font, mono(hint), w / 2f, h - 16, 0.78f, 0xCCDFC896);
		}
	}

	private record CreditLine(String text, float scale, int color, boolean isMono, float gap) {}

	private static Component mono(String s) { return Component.literal(s).withStyle(st -> st.withFont(MONO)); }
	private static Component sans(String s) { return Component.literal(s).withStyle(st -> st.withFont(SANS)); }

	private static void drawScaled(GuiGraphics g, Font font, Component c, float x, float y, float sc, int col) {
		g.pose().pushMatrix();
		g.pose().translate(x, y);
		g.pose().scale(sc, sc);
		g.drawString(font, c, 0, 0, col, true);
		g.pose().popMatrix();
	}

	private static void drawCenteredScaled(GuiGraphics g, Font font, Component c, float cx, float y, float sc, int col) {
		float w = font.width(c) * sc;
		drawScaled(g, font, c, cx - w / 2f, y, sc, col);
	}
}
