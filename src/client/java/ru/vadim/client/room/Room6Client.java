package ru.vadim.client.room;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.resources.Identifier;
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
 * - Полноэкранный экран «ВАС ПРЕДАЛИ» 1-в-1 в стиле эмблемы ножа из Комнаты 4 (VHS, клинок, RGB-сдвиг)
 * - Аварийная виньетка и дрожь экрана в Комнате-Прессе
 * - Глухой чёрный экран «НЕЛЬЗЯ ПРЕДАВАТЬ ДРУЗЕЙ»
 * - Атмосферные титры «Киноплёнка 35мм» (Вариант A) с перфорацией, триадой, DEDSITE & dxppelgvnger и досье катки!
 */
public final class Room6Client {
	private static final FontDescription MONO = new FontDescription.Resource(VadimNaTrone.id("pt_mono"));
	private static final FontDescription SANS = new FontDescription.Resource(VadimNaTrone.id("pt_sans"));
	private static final Identifier KNIFE_EMBLEM = VadimNaTrone.id("textures/gui/room4/knife_emblem.png");
	private static final Identifier VIGNETTE = VadimNaTrone.id("textures/gui/room4/vignette.png");

	private static int phase = Room6.PHASE_IDLE;
	private static int phaseTick = 0;
	private static int creditsTicks = 0;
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
		// Синхронизируем таймер «ВАС ПРЕДАЛИ» без дёргания от 4-тиковых пакетов
		if (p.betrayedTicks() <= 0) {
			betrayedTicks = 0;
		} else if (betrayedTicks <= 0 || Math.abs(betrayedTicks - p.betrayedTicks()) > 12) {
			betrayedTicks = p.betrayedTicks();
		}
		pressProgress = p.pressProgress();
		if (p.traitorName() != null) traitorName = p.traitorName();
		if (p.statsSummary() != null && !p.statsSummary().isEmpty()) statsSummary = p.statsSummary();
		if (p.banner() != null && !p.banner().isEmpty()) {
			banner = p.banner();
			bannerTicks = 100;
		}
		if (phase != Room6.PHASE_CREDITS) {
			exitSent = false;
			creditsTicks = 0;
			stopCreditsMusic();
		} else {
			if (prev != Room6.PHASE_CREDITS) {
				creditsTicks = p.phaseTick();
				startCreditsMusic();
			} else if (Math.abs(creditsTicks - p.phaseTick()) > 12) {
				creditsTicks = p.phaseTick();
			}
		}
	}

	private static void startCreditsMusic() {
		stopCreditsMusic();
		Minecraft mc = Minecraft.getInstance();
		creditsMusic = new SimpleSoundInstance(ModSounds.MENU_JAZZ.location(), SoundSource.MUSIC,
				0.60f, 0.96f, SoundInstance.createUnseededRandom(), true, 0,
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
				creditsTicks = 0;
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
		if (phase == Room6.PHASE_CREDITS) {
			creditsTicks++;
			phaseTick++;
		} else if (phase == Room6.PHASE_MORAL || phase == Room6.PHASE_PRESS) {
			phaseTick++;
		}
		// В титрах (после первых 3 сек): Enter или Space возвращает в Бар «Трон»
		if (phase == Room6.PHASE_CREDITS && creditsTicks > 60 && !exitSent && mc.screen == null) {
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
		float pt = dt.getGameTimeDeltaPartialTick(false);

		// 1. АТМОСФЕРНЫЕ ТИТРЫ — ВАРИАНТ A «КИНОПЛЁНКА 35ММ» (полный экран поверх всего!)
		if (phase == Room6.PHASE_CREDITS) {
			renderCredits35mm(g, font, w, h, pt);
			return;
		}

		// 2. ГЛУХОЙ ЧЁРНЫЙ ЭКРАН: «НЕЛЬЗЯ ПРЕДАВАТЬ ДРУЗЕЙ»
		if (phase == Room6.PHASE_MORAL) {
			renderMoral(g, font, w, h, pt);
			return;
		}

		// 3. ЭКРАН УБИТЫХ ДРУЗЕЙ: «ВАС ПРЕДАЛИ» (1-в-1 в стиле выдачи ножа из Комнаты 4!)
		if (betrayedTicks > 0) {
			renderBetrayed(g, font, w, h, pt);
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

	// ======================================================================= экран «ВАС ПРЕДАЛИ» (стиль ножа Комнаты 4)

	private static void renderBetrayed(GuiGraphics g, Font font, int w, int h, float pt) {
		float bt = Math.max(0f, betrayedTicks - pt);
		float in = Mth.clamp((Room6.BETRAYED_LEN - bt) / 10f, 0f, 1f);
		float out = Mth.clamp(bt / 22f, 0f, 1f);
		float a = Mth.clamp(Math.min(in, out), 0f, 1f);
		if (a <= 0.02f) return;

		float k = h / 720f;
		int cx = w / 2, cy = h / 2;
		int ia = Math.max(8, Math.round(a * 255));
		boolean impact = bt > Room6.BETRAYED_LEN - 9;
		float jitterX = impact ? ((localTicks % 2 == 0 ? 1f : -1f) * Math.max(1f, 3.2f * k)) : 0f;
		float chromaShift = Math.max(1f, (impact ? 3.8f : 2.1f) * k);

		// Тёмный плёночный фон #090807 и VHS-полосы — точно как в Room4Client.renderKnifeEmblem
		g.fill(0, 0, w, h, (Math.round(a * 224) << 24) | 0x090807);
		for (int y = 0; y < h; y += 3) {
			g.fill(0, y, w, y + 1, (Math.round(a * 44) << 24));
		}
		if (a > 0.35f) {
			g.blit(RenderPipelines.GUI_TEXTURED, VIGNETTE, 0, 0, 0f, 0f, w, h, 256, 144, 256, 144);
		}

		// Метка сверху: «● УДАР В СПИНУ» (пара к «● ТОЛЬКО ДЛЯ ТЕБЯ» из Комнаты 4)
		String top = "УДАР В СПИНУ";
		float topS = Math.max(0.85f, 16f * k / 9f);
		int topW = Math.round(font.width(mono(top)) * topS);
		int topY = cy - Math.round(142 * k);
		int dot = Math.max(3, Math.round(6 * k));
		g.fill(cx - topW / 2 - dot - Math.round(8 * k), topY + Math.round(3 * k),
				cx - topW / 2 - Math.round(8 * k), topY + Math.round(3 * k) + dot, (ia << 24) | 0xD9453A);
		drawPlain(g, font, mono(top), cx - topW / 2f, topY, topS, (ia << 24) | 0xD9453A);

		// Круглая эмблема окровавленного клинка в центре (128×128 PNG из Комнаты 4 — уже с мягким алым свечением)
		if (a > 0.14f) {
			int emSize = Math.round(118 * k);
			int emX = cx - emSize / 2 + Math.round(jitterX * 0.4f);
			int emY = cy - Math.round(112 * k);
			g.blit(RenderPipelines.GUI_TEXTURED, KNIFE_EMBLEM, emX, emY, 0f, 0f, emSize, emSize, 128, 128, 128, 128);
		}

		// Крупный заголовок «ВАС ПРЕДАЛИ» с RGB-хроматическим сдвигом
		float titleS = Math.max(1.5f, 38f * k / 9f);
		Component title = sans("ВАС ПРЕДАЛИ");
		float titleW = font.width(title) * titleS;
		float titleY = cy + Math.round(24 * k);
		drawChroma(g, font, title, cx - titleW / 2f + jitterX, titleY, titleS, chromaShift, ia);

		// Тонкая алая разделительная полоса (#D9453A)
		int lineW = Math.round(240 * k);
		int lineY = Math.round(titleY + 46 * k);
		g.fill(cx - lineW / 2, lineY, cx + lineW / 2, lineY + Math.max(1, Math.round(2 * k)), (Math.round(a * 200) << 24) | 0xD9453A);

		// Золотая подпись: кто ударил в спину + переход в режим наблюдателя
		String killer = traitorName.isEmpty() ? "Ваш друг" : traitorName;
		String sub = killer + " воткнул нож вам в спину";
		float subS = Math.max(0.85f, 18f * k / 9f);
		int subW = Math.round(font.width(mono(sub)) * subS);
		drawPlain(g, font, mono(sub), cx - subW / 2f, lineY + Math.round(16 * k), subS, (ia << 24) | 0xE8C77A);

		String hint = "Режим наблюдателя — смотри, чем это закончится...";
		float hintS = Math.max(0.72f, 13.5f * k / 9f);
		int hintW = Math.round(font.width(mono(hint)) * hintS);
		int hintA = Math.max(6, Math.round(ia * 0.76f));
		drawPlain(g, font, mono(hint), cx - hintW / 2f, lineY + Math.round(44 * k), hintS, (hintA << 24) | 0xD4C6C0);
	}

	// ======================================================================= экран «НЕЛЬЗЯ ПРЕДАВАТЬ ДРУЗЕЙ»

	private static void renderMoral(GuiGraphics g, Font font, int w, int h, float pt) {
		g.fill(0, 0, w, h, 0xFF000000);
		for (int y = 0; y < h; y += 3) {
			g.fill(0, y, w, y + 1, 0x22000000);
		}
		float k = h / 720f;
		float t = phaseTick + pt;
		float fadeIn = Mth.clamp(t / 18f, 0f, 1f);
		float fadeOut = Mth.clamp((Room6.MORAL_DURATION - t) / 22f, 0f, 1f);
		float a = Math.min(fadeIn, fadeOut);
		int ia = Math.max(4, Math.round(255 * a));

		Component title = sans("НЕЛЬЗЯ ПРЕДАВАТЬ ДРУЗЕЙ");
		float ts = Math.max(1.2f, 34f * k / 9f);
		float tw = font.width(title) * ts;
		float ty = h * 0.44f;
		drawChroma(g, font, title, w / 2f - tw / 2f, ty, ts, Math.max(1f, 1.8f * k), ia);

		if (t > 22f) {
			float subFade = Mth.clamp((t - 22f) / 16f, 0f, 1f) * fadeOut;
			int sa = Math.max(4, Math.round(255 * subFade));
			int lw = Math.round(210 * k);
			int ly = Math.round(ty + 42 * k);
			g.fill(w / 2 - lw / 2, ly, w / 2 + lw / 2, ly + Math.max(1, Math.round(2 * k)), (Math.round(subFade * 200) << 24) | 0xD9453A);
			Component sub = mono("ВАДИМ НА ТРОНЕ · ФИНАЛ ТРИАДЫ");
			float ss = Math.max(0.75f, 15f * k / 9f);
			drawCenteredScaled(g, font, sub, w / 2f, ly + 18f * k, ss, (sa << 24) | 0xE8C77A);
		}
	}

	// ======================================================================= титры Вариант A «Киноплёнка 35мм»

	private static void renderCredits35mm(GuiGraphics g, Font font, int w, int h, float pt) {
		float sec = (creditsTicks + pt) / 20.0f;
		float s = Math.min(w / 640f, h / 360f);

		int stripW = Math.max(16, Math.round(27 * s));
		int topBar = Math.max(20, Math.round(25 * s));
		int botBar = h - Math.max(20, Math.round(25 * s));
		int innerW = Math.max(160, w - stripW * 2);
		int contentW = Math.min(innerW - Math.round(20 * s), Math.round(375 * s));
		float cx = w / 2f;

		// 1. Тёплый кинематографический фон + мягкое янтарное свечение проектора
		g.fill(0, 0, w, h, 0xFF090608);
		int gw1 = Math.round(innerW * 0.78f), gh1 = Math.round((botBar - topBar) * 0.78f);
		g.fill(w / 2 - gw1 / 2, h / 2 - gh1 / 2, w / 2 + gw1 / 2, h / 2 + gh1 / 2, 0x0F9A5828);
		int gw2 = Math.round(innerW * 0.46f), gh2 = Math.round((botBar - topBar) * 0.50f);
		g.fill(w / 2 - gw2 / 2, h / 2 - gh2 / 2, w / 2 + gw2 / 2, h / 2 + gh2 / 2, 0x12C88A38);
		g.blit(RenderPipelines.GUI_TEXTURED, VIGNETTE, 0, 0, 0f, 0f, w, h, 256, 144, 256, 144);

		// 2. Анимированная 35мм перфорация киноплёнки по левому и правому краям
		g.fill(0, 0, stripW, h, 0xFF050405);
		g.fill(w - stripW, 0, w, h, 0xFF050405);
		g.fill(stripW, 0, stripW + 1, h, 0x38D8A84E);
		g.fill(w - stripW - 1, 0, w - stripW, h, 0x38D8A84E);

		int holePitch = Math.max(14, Math.round(23 * s));
		int holeW = Math.max(8, Math.round(13 * s));
		int holeH = Math.max(5, Math.round(9 * s));
		int holePad = Math.max(3, (stripW - holeW) / 2);
		int holeOff = Math.round((sec * 17f * s) % holePitch);
		for (int hy = -holePitch; hy < h + holePitch; hy += holePitch) {
			int py = hy - holeOff;
			// Левый ряд перфорации
			drawBox(g, holePad, py, holeW, holeH, 0xFF171112, 0x45D8A84E);
			// Правый ряд перфорации
			drawBox(g, w - stripW + holePad, py, holeW, holeH, 0xFF171112, 0x45D8A84E);
		}

		// 3. Редкая вертикальная «царапина» плёнки + мягкие сканлайны + лёгкое зерно
		if (Math.sin(sec * 2.7) > 0.86) {
			int sx = stripW + 40 + ((Math.floorMod((int) (sec * 3) * 197, Math.max(1, innerW - 80))));
			g.fill(sx, topBar, sx + 1, botBar, 0x16FFEBD0);
		}
		for (int y = topBar; y < botBar; y += 3) {
			g.fill(stripW, y, w - stripW, y + 1, 0x1D000000);
		}
		int grainSeed = (int) (sec * 16f);
		for (int i = 0; i < 48; i++) {
			int gx = stripW + Math.floorMod((i * 73 + grainSeed * 131) * 17, Math.max(1, innerW));
			int gy = topBar + Math.floorMod((i * 199 + grainSeed * 97) * 13, Math.max(1, botBar - topBar));
			int gcol = (i % 2 == 0) ? 0x0CFFF4DE : 0x14000000;
			g.fill(gx, gy, gx + 2, gy + 2, gcol);
		}

		// 4. Собираем список блоков титров со статистикой этой катки
		String[] parts = statsSummary.split("\n", -1);
		String tr = parts.length > 0 && !parts[0].isEmpty() ? parts[0] : (traitorName.isEmpty() ? "—" : traitorName);
		String vic = parts.length > 1 && !parts[1].isEmpty() ? parts[1] : "—";
		String team = parts.length > 2 && !parts[2].isEmpty() ? parts[2] : "Братва из бара «Трон»";
		String cas = parts.length > 3 && !parts[3].isEmpty() ? parts[3] : "День 3 / 3";

		List<CreditBlock> blocks = buildCreditBlocks(tr, vic, team, cas);
		float totalH = 0f;
		for (CreditBlock b : blocks) totalH += b.gap * s;

		// Плавный скролл снизу вверх; финальный кадр мягко останавливается ровно по центру!
		float startY = botBar - 12f * s;
		float finaleCenterInList = totalH - 50f * s;
		float maxScroll = Math.max(0f, startY + finaleCenterInList - (topBar + botBar) * 0.5f);
		float scrollSpeed = 20.5f * s;
		float scrollDist = Math.min(maxScroll, sec * scrollSpeed);
		float y = startY - scrollDist;

		g.enableScissor(stripW + 1, topBar, w - stripW - 1, botBar);
		for (CreditBlock b : blocks) {
			float bh = b.gap * s;
			if (y + bh > topBar - 18f * s && y < botBar + 24f * s) {
				float topFade = Mth.clamp((y + bh * 0.35f - topBar) / (30f * s), 0f, 1f);
				float botFade = Mth.clamp((botBar - y) / (30f * s), 0f, 1f);
				float fade = Math.min(topFade, botFade);
				if (fade > 0.02f) {
					drawCreditBlock(g, font, b, cx, y, contentW, s, fade, sec);
				}
			}
			y += bh;
		}
		g.disableScissor();

		// 5. Кинематографические полосы (letterbox) + латунные линии + таймкод
		g.fill(0, 0, w, topBar, 0xFF040304);
		g.fill(0, botBar, w, h, 0xFF040304);
		g.fill(stripW, topBar, w - stripW, topBar + 1, 0x78D8A84E);
		g.fill(stripW, botBar - 1, w - stripW, botBar, 0x78D8A84E);

		float metaS = Math.max(0.65f, 0.72f * s);
		int dotSz = Math.max(3, Math.round(4.5f * s));
		int topTextY = Math.round((topBar - 9f * metaS) / 2f);
		g.fill(stripW + Math.round(9 * s), topBar / 2 - dotSz / 2,
				stripW + Math.round(9 * s) + dotSz, topBar / 2 + (dotSz + 1) / 2, 0xFFD9453A);
		drawScaled(g, font, mono("КАССЕТА №3 · ФИНАЛ ТРИАДЫ · 35MM"),
				stripW + Math.round(17 * s), topTextY, metaS, 0xFFE8D6BE);

		int mins = (int) (sec / 60f);
		int secs = (int) (sec % 60f);
		int frames = (int) ((sec - (int) sec) * 24f);
		String tc = String.format("TC %02d:%02d:%02d  ·  Барный джаз", mins, secs, frames);
		Component tcComp = mono(tc);
		float tcW = font.width(tcComp) * metaS;
		drawScaled(g, font, tcComp, w - stripW - Math.round(9 * s) - tcW, topTextY, metaS, 0xFFC9A25B);

		if (creditsTicks > 60) {
			String hint = exitSent ? "Возвращаемся в бар «Трон»..." : "[ ENTER / SPACE ] — вернуться в бар «Трон»";
			int botTextY = botBar + Math.round(((h - botBar) - 9f * metaS) / 2f);
			drawCenteredScaled(g, font, mono(hint), cx, botTextY, metaS, 0xE6DFC896);
		}
	}

	private static List<CreditBlock> buildCreditBlocks(String tr, String vic, String team, String cas) {
		List<CreditBlock> list = new ArrayList<>();
		list.add(CreditBlock.tag("◆  КОНЕЦ ФИЛЬМА · КАССЕТА №3  ◆", 20));
		list.add(CreditBlock.hero("ВАДИМ НА ТРОНЕ", "ЗАКЛЮЧИТЕЛЬНАЯ ГЛАВА ТРИАДЫ", 62));
		list.add(CreditBlock.quote("«Нельзя предавать друзей»", 36));

		list.add(CreditBlock.section("ТРИАДА ЗАВЕРШЕНА", 24));
		list.add(CreditBlock.triad("I", "ГОВНОМЕСЫ", "Чистка мира и битва с Говнозавром Тимофеем", false, 29));
		list.add(CreditBlock.triad("II", "СТРИПУХОЕД ТИМОФЕЙ", "Аномальная зона, Буханка и 16 записок Короля", false, 29));
		list.add(CreditBlock.triad("III", "ВАДИМ НА ТРОНЕ", "Финал истории · Клуб «ТРОН»", true, 42));

		list.add(CreditBlock.section("СОЗДАТЕЛИ ТРИАДЫ", 24));
		list.add(CreditBlock.authors("DEDSITE  &  dxppelgvnger", "Авторы, сценарий, мучения с Fabric 1.21.11", 46));
		list.add(CreditBlock.pair("Код, архитектура, макеты, озвучка", "DEDSITE", 16));
		list.add(CreditBlock.pair("Идеи, кооп-тесты, багрепорты, боль", "dxppelgvnger", 16));
		list.add(CreditBlock.pair("Главный консультант по трону", "Охранник Геннадий (спина)", 32));

		list.add(CreditBlock.section("В ГЛАВНЫХ РОЛЯХ", 24));
		list.add(CreditBlock.team(team, 24));
		list.add(CreditBlock.pair("Главный босс, продюсер и МС", "Вадим на Троне", 15));
		list.add(CreditBlock.pair("Тираж платинового диска", "3 копии (все купила мама)", 15));
		list.add(CreditBlock.pair("Бармен и бывший Говнозавр", "Тимофей", 15));
		list.add(CreditBlock.pair("Розыск «ГОРОД 24»", "Егор Проглотов · Илюха Жопов · Андрей Пиздахуев", 15));
		list.add(CreditBlock.pair("Горячая линия пропавших", "8 (800) 555-35-35", 15));
		list.add(CreditBlock.pair("Не вернулся со смены на заводе", "Серёга (ломал цепь один)", 15));
		list.add(CreditBlock.pair("Транспорт и массовка", "Буханка «Влог конченных» · Опелелёт · Мини-Говнозавры", 15));
		list.add(CreditBlock.pair("Специальные гости из Бэкрумс", "Разлучник и Улыбаки (за свет не платят)", 34));

		list.add(CreditBlock.section("ИТОГИ ЭТОЙ КАТКИ", 24));
		list.add(CreditBlock.dossier(tr, vic, cas + " · «Вадим-Икс» улетел на x1.02", "Раздавлен комнатой-заглушкой", 92));

		list.add(CreditBlock.section("ПРОЙДЕННЫЙ ПУТЬ", 24));
		list.add(CreditBlock.chapter("00", "Бар «Трон» и выпуск «Город 24»", "лопаты не трогать", false, 15));
		list.add(CreditBlock.chapter("01", "Завод «ПРОИЗ ОДСТ О ГО НА»", "три «В» так и лежат", false, 15));
		list.add(CreditBlock.chapter("02", "Комната 1 «Стулья»", "всё бабло ушло на студию", false, 15));
		list.add(CreditBlock.chapter("03", "Комната 2 «Студия Вадим-203»", "4-й раунд — без шансов", false, 15));
		list.add(CreditBlock.chapter("04", "Комната 3 «Мини-мир»", "2 стака дров + стак говна", false, 15));
		list.add(CreditBlock.chapter("05", "Комната 4 «Бэкрумс · Level 0»", "никому не говори про нож", false, 15));
		list.add(CreditBlock.chapter("06", "Комната 5 «Казино Вадима»", "кредит кровью под 300%", false, 15));
		list.add(CreditBlock.chapter("07", "Комната 6 «Клуб ТРОН»", "баттл, удар в спину и пресс", true, 36));

		list.add(CreditBlock.disclaimer(
				"Ни один Говнозавр при создании мода не пострадал.",
				"А вот нервные клетки на 1.21.11 — да.",
				"Пн. ыыыыыыыыыыыы", 52));

		list.add(CreditBlock.finale(
				"СПАСИБО ЗА ИГРУ, РОДНЫЕ!",
				"DEDSITE & dxppelgvnger · Триада 2026",
				"КАССЕТА №3 · КОНЕЦ ПЛЁНКИ", 72));
		return list;
	}

	private static void drawCreditBlock(GuiGraphics g, Font font, CreditBlock b, float cx, float y,
										int contentW, float s, float fade, float sec) {
		int a = Math.max(4, Math.round(255 * fade));
		int gold = (a << 24) | 0xE3B452;
		int warm = (a << 24) | 0xF6EEE2;
		int muted = (a << 24) | 0xB7A7A0;
		int red = (a << 24) | 0xFF4B62;
		int x0 = Math.round(cx - contentW / 2f);

		switch (b.kind) {
			case TAG -> drawCenteredScaled(g, font, mono(b.a), cx, y, 0.78f * s, gold);

			case HERO -> {
				drawCenteredScaled(g, font, sans(b.a), cx, y, 2.35f * s, warm);
				int lw = Math.round(135 * s);
				int ly = Math.round(y + 25f * s);
				g.fill(Math.round(cx) - lw / 2, ly, Math.round(cx) + lw / 2, ly + Math.max(1, Math.round(1.5f * s)),
						(Math.round(190 * fade) << 24) | 0xE3B452);
				drawCenteredScaled(g, font, mono(b.b), cx, ly + 8f * s, 0.86f * s, gold);
			}

			case QUOTE -> drawCenteredScaled(g, font, sans(b.a), cx, y, 1.08f * s, red);

			case SECTION -> {
				drawCenteredScaled(g, font, mono("—  " + b.a + "  —"), cx, y, 0.78f * s, gold);
				int lw = Math.min(Math.round(contentW * 0.62f), Math.round(210 * s));
				int ly = Math.round(y + 10f * s);
				g.fill(Math.round(cx) - lw / 2, ly, Math.round(cx) + lw / 2, ly + 1,
						(Math.round(115 * fade) << 24) | 0xE3B452);
			}

			case TRIAD -> {
				int boxH = Math.round(24 * s);
				int bg = b.highlight ? ((Math.round(38 * fade) << 24) | 0xE3B452) : ((Math.round(205 * fade) << 24) | 0x180E11);
				int border = b.highlight ? ((Math.round(220 * fade) << 24) | 0xE3B452) : ((Math.round(45 * fade) << 24) | 0xFFFFFF);
				drawBox(g, x0, Math.round(y), contentW, boxH, bg, border);

				int badgeW = Math.round(24 * s), badgeH = Math.round(14 * s);
				int bx = x0 + Math.round(6 * s), by = Math.round(y + (boxH - badgeH) / 2f);
				int badgeBg = b.highlight ? ((Math.round(235 * fade) << 24) | 0xE3B452) : ((Math.round(36 * fade) << 24) | 0xFFFFFF);
				g.fill(bx, by, bx + badgeW, by + badgeH, badgeBg);
				drawCenteredScaled(g, font, mono(b.a), bx + badgeW / 2f, by + Math.round(3 * s), 0.78f * s,
						b.highlight ? ((a << 24) | 0x120C08) : warm);

				float tx = bx + badgeW + 8f * s;
				drawScaled(g, font, sans(b.b), tx, y + 3.5f * s, 0.88f * s, b.highlight ? gold : warm);
				float noteS = fitScale(font, sans(b.c), contentW - (tx - x0) - 8f * s, 0.70f * s);
				drawScaled(g, font, sans(b.c), tx, y + 13.5f * s, noteS, muted);
			}

			case AUTHORS -> {
				int boxH = Math.round(36 * s);
				drawBox(g, x0, Math.round(y), contentW, boxH,
						(Math.round(212 * fade) << 24) | 0x180E11,
						(Math.round(145 * fade) << 24) | 0xE3B452);
				float mainS = fitScale(font, mono(b.a), contentW - 18f * s, 1.42f * s);
				drawCenteredScaled(g, font, mono(b.a), cx, y + 7f * s, mainS, (a << 24) | 0xFFF5DC);
				float subS = fitScale(font, sans(b.b), contentW - 18f * s, 0.74f * s);
				drawCenteredScaled(g, font, sans(b.b), cx, y + 23f * s, subS, muted);
			}

			case TEAM -> {
				float ts = fitScale(font, sans(b.a), contentW - 8f * s, 1.12f * s);
				drawCenteredScaled(g, font, sans(b.a), cx, y, ts, (a << 24) | 0xFFFFFF);
			}

			case PAIR -> {
				float split = cx - 8f * s;
				float halfGap = 7f * s;
				float leftMax = (split - halfGap) - x0;
				float rightMax = (x0 + contentW) - (split + halfGap);
				Component lc = sans(b.a), rc = sans(b.b);
				float ls = fitScale(font, lc, leftMax, 0.78f * s);
				float rs = fitScale(font, rc, rightMax, 0.80f * s);
				float lw = font.width(lc) * ls;
				drawScaled(g, font, lc, split - halfGap - lw, y, ls, muted);
				drawScaled(g, font, rc, split + halfGap, y, rs, warm);
			}

			case DOSSIER -> {
				int boxH = Math.round(78 * s);
				drawBox(g, x0, Math.round(y), contentW, boxH,
						(Math.round(220 * fade) << 24) | 0x1A090D,
						(Math.round(165 * fade) << 24) | 0xDC263A);

				// Красная печать «ДЕЛО ЗАКРЫТО» в правом верхнем углу карточки
				int stW = Math.round(74 * s), stH = Math.round(13 * s);
				int stX = x0 + contentW - stW - Math.round(8 * s);
				int stY = Math.round(y + 6 * s);
				drawBox(g, stX, stY, stW, stH, (Math.round(42 * fade) << 24) | 0xDC263A,
						(Math.round(205 * fade) << 24) | 0xFF4458);
				drawCenteredScaled(g, font, mono("ДЕЛО ЗАКРЫТО"), stX + stW / 2f, stY + 3f * s, 0.64f * s,
						(a << 24) | 0xFF6B7D);

				String[] keys = {"ПРЕДАТЕЛЬ С НОЖОМ", "ПАЛИ В СПИНУ", "КАЗИНО ВАДИМА", "СУДЬБА ПРЕДАТЕЛЯ"};
				String[] vals = {b.a, b.b, b.c, b.d};
				int[] cols = {(a << 24) | 0xFF5268, (a << 24) | 0xF3E5D8, (a << 24) | 0xF7D266, (a << 24) | 0xC9B7BE};
				float valX = x0 + Math.round(112 * s);
				for (int i = 0; i < 4; i++) {
					float ry = y + (10f + i * 16.5f) * s;
					float ks = fitScale(font, mono(keys[i]), 96f * s, 0.66f * s);
					drawScaled(g, font, mono(keys[i]), x0 + 10f * s, ry + 0.5f * s, ks, (a << 24) | 0xB88E96);
					float maxVW = (i == 0 ? stX - 6f * s : x0 + contentW - 10f * s) - valX;
					float vs = fitScale(font, sans(vals[i]), Math.max(40f * s, maxVW), 0.78f * s);
					drawScaled(g, font, sans(vals[i]), valX, ry, vs, cols[i]);
				}
			}

			case CHAPTER -> {
				Component numC = mono(b.a);
				Component nameC = sans(b.b);
				Component jokeC = sans(b.c);
				float ns = 0.74f * s;
				float nameS = 0.80f * s;
				float jokeS = 0.68f * s;
				float numW = font.width(numC) * ns;
				float nameW = font.width(nameC) * nameS;
				float jokeW = font.width(jokeC) * jokeS;
				float avail = contentW - numW - 16f * s;
				if (nameW + jokeW > avail && avail > 10f) {
					float shrink = avail / (nameW + jokeW);
					nameS *= shrink;
					jokeS *= shrink;
					jokeW = font.width(jokeC) * jokeS;
				}
				drawScaled(g, font, numC, x0 + 2f * s, y + 0.5f * s, ns, b.highlight ? red : gold);
				drawScaled(g, font, nameC, x0 + numW + 8f * s, y, nameS, b.highlight ? ((a << 24) | 0xFFB3BE) : warm);
				drawScaled(g, font, jokeC, x0 + contentW - 2f * s - jokeW, y + 1f * s, jokeS, muted);
			}

			case DISCLAIMER -> {
				drawCenteredScaled(g, font, sans(b.a), cx, y, 0.76f * s, muted);
				drawCenteredScaled(g, font, sans(b.b), cx, y + 12f * s, 0.76f * s, muted);
				drawCenteredScaled(g, font, mono(b.c), cx, y + 25f * s, 0.74f * s, gold);
			}

			case FINALE -> {
				drawCenteredScaled(g, font, sans(b.a), cx, y, 1.62f * s, (a << 24) | 0xF7E5BE);
				drawCenteredScaled(g, font, mono(b.b), cx, y + 22f * s, 0.82f * s, gold);
				String cursor = (((int) (sec * 2f)) % 2 == 0) ? " ▌" : "  ";
				drawCenteredScaled(g, font, mono(b.c + cursor), cx, y + 36f * s, 0.72f * s, muted);
			}
		}
	}

	private enum BlockKind {
		TAG, HERO, QUOTE, SECTION, TRIAD, AUTHORS, TEAM, PAIR, DOSSIER, CHAPTER, DISCLAIMER, FINALE
	}

	private record CreditBlock(BlockKind kind, String a, String b, String c, String d, boolean highlight, float gap) {
		static CreditBlock tag(String text, float gap) { return new CreditBlock(BlockKind.TAG, text, "", "", "", false, gap); }
		static CreditBlock hero(String title, String sub, float gap) { return new CreditBlock(BlockKind.HERO, title, sub, "", "", false, gap); }
		static CreditBlock quote(String text, float gap) { return new CreditBlock(BlockKind.QUOTE, text, "", "", "", false, gap); }
		static CreditBlock section(String title, float gap) { return new CreditBlock(BlockKind.SECTION, title, "", "", "", false, gap); }
		static CreditBlock triad(String num, String title, String note, boolean hi, float gap) { return new CreditBlock(BlockKind.TRIAD, num, title, note, "", hi, gap); }
		static CreditBlock authors(String main, String sub, float gap) { return new CreditBlock(BlockKind.AUTHORS, main, sub, "", "", false, gap); }
		static CreditBlock team(String text, float gap) { return new CreditBlock(BlockKind.TEAM, text, "", "", "", false, gap); }
		static CreditBlock pair(String left, String right, float gap) { return new CreditBlock(BlockKind.PAIR, left, right, "", "", false, gap); }
		static CreditBlock dossier(String tr, String vic, String cas, String fate, float gap) { return new CreditBlock(BlockKind.DOSSIER, tr, vic, cas, fate, false, gap); }
		static CreditBlock chapter(String num, String name, String joke, boolean hi, float gap) { return new CreditBlock(BlockKind.CHAPTER, num, name, joke, "", hi, gap); }
		static CreditBlock disclaimer(String l1, String l2, String l3, float gap) { return new CreditBlock(BlockKind.DISCLAIMER, l1, l2, l3, "", false, gap); }
		static CreditBlock finale(String title, String sub, String foot, float gap) { return new CreditBlock(BlockKind.FINALE, title, sub, foot, "", false, gap); }
	}

	// ======================================================================= утилиты отрисовки

	private static float fitScale(Font font, Component c, float maxW, float desired) {
		int w = font.width(c);
		if (w <= 0 || maxW <= 0) return desired;
		float cur = w * desired;
		return cur > maxW ? desired * (maxW / cur) : desired;
	}

	private static void drawBox(GuiGraphics g, int x, int y, int w, int h, int bg, int border) {
		g.fill(x, y, x + w, y + h, bg);
		g.fill(x, y, x + w, y + 1, border);
		g.fill(x, y + h - 1, x + w, y + h, border);
		g.fill(x, y + 1, x + 1, y + h - 1, border);
		g.fill(x + w - 1, y + 1, x + w, y + h - 1, border);
	}

	private static void drawChroma(GuiGraphics g, Font font, Component c, float x, float y, float sc, float shift, int alpha) {
		int ca = Math.max(6, Math.round(alpha * 0.62f));
		drawPlain(g, font, c, x - shift, y, sc, (ca << 24) | 0xFF3030);
		drawPlain(g, font, c, x + shift, y, sc, (ca << 24) | 0x3AA0FF);
		drawPlain(g, font, c, x, y, sc, (alpha << 24) | 0xF4F1E6);
	}

	private static Component mono(String s) { return Component.literal(s).withStyle(st -> st.withFont(MONO)); }
	private static Component sans(String s) { return Component.literal(s).withStyle(st -> st.withFont(SANS)); }

	private static void drawPlain(GuiGraphics g, Font font, Component c, float x, float y, float sc, int col) {
		g.pose().pushMatrix();
		g.pose().translate(x, y);
		g.pose().scale(sc, sc);
		g.drawString(font, c, 0, 0, col, false);
		g.pose().popMatrix();
	}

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
