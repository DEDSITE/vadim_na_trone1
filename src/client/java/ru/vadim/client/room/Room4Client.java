package ru.vadim.client.room;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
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
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import ru.vadim.VadimNaTrone;
import ru.vadim.client.ClientZone;
import ru.vadim.sound.ModSounds;
import ru.vadim.world.Room4;

/**
 * Комната 4 «Бэкрумс», клиент:
 *  - VHS-фильтр (REC, CAM N, таймкод, развёртка, виньетка, сбой от Разлучника)
 *  - Скримеры (kind 1 — улыбака, kind 2 — Скинволкер/Разлучник)
 *  - Всплывашка цифры связисту
 *  - 7д: полноэкранная эмблема ножа (вариант A «Плёнка / VHS»), баннеры смерти/возрождения,
 *    индикатор призрака в лифте, тряска и затемнение поездки лифта.
 */
public final class Room4Client {
	private static final FontDescription MONO = new FontDescription.Resource(VadimNaTrone.id("pt_mono"));
	private static final FontDescription SANS = new FontDescription.Resource(VadimNaTrone.id("pt_sans"));
	private static final Identifier VIGNETTE = VadimNaTrone.id("textures/gui/room4/vignette.png");
	private static final Identifier SMILER = VadimNaTrone.id("textures/item/room4/smiler.png");
	private static final Identifier KNIFE_EMBLEM = VadimNaTrone.id("textures/gui/room4/knife_emblem.png");

	/** Сбой картинки 0..1 (выставляет логика разлучника/ударов). */
	public static float glitch = 0f;
	private static float glitchTarget = 0f;
	private static int ticks = -1, cam = 1, ambWait = 600, scream = 0, screamKind = 1;
	private static int digitIdx = 0, digitVal = 0, digitTicks = 0;

	// 7д: состояние лифта, призрака, ножа и баннера
	private static int liftPhase = 0, liftIn = 0, liftTotal = 0;
	private static float liftFade = 0f;
	private static boolean ghost = false;
	private static int knifeTicks = 0;
	private static final int KNIFE_LEN = 135; // 6.75 с
	private static String bannerText = "";
	private static int bannerTicks = 0;

	private static SoundInstance amb;
	private static final java.util.Random rnd = new java.util.Random();

	private Room4Client() {}

	/** Активна ли аварийная паника после ввода кода лифта (свет моргает, Разлучник охотится). */
	public static boolean isPanic() {
		return ClientZone.room4() && liftPhase < 0;
	}

	/** Скример: kind 1 — улыбака, kind 2 — Скинволкер (чёрная пустота + белые глаза). */
	public static void onFx(ru.vadim.net.HubPayloads.Room4Fx p) {
		screamKind = p.kind();
		scream = 18;
	}

	/** Всплывашка цифры связисту после звонка: «ПЕРВАЯ ЦИФРА — 5» на 6 секунд. */
	public static void onDigit(ru.vadim.net.HubPayloads.Room4Digit p) {
		digitIdx = p.index();
		digitVal = p.digit();
		digitTicks = 120;
	}

	/** Состояние 7д с сервера: сбой VHS, лифт, призрак, эмблема ножа, баннеры. */
	public static void onFinalState(ru.vadim.net.HubPayloads.Room4FinalState p) {
		glitchTarget = Mth.clamp(p.glitch(), 0f, 1f);
		liftPhase = p.liftPhase();
		liftIn = p.liftIn();
		liftTotal = p.liftTotal();
		ghost = p.ghost();
		if (p.showKnife()) knifeTicks = KNIFE_LEN;
		if (p.banner() != null && !p.banner().isEmpty()) {
			bannerText = p.banner();
			bannerTicks = 95;
		}
	}

	/** Тряска камеры во время поездки лифта вверх (вызывается из GameRendererMixin.bobHurt). */
	public static void applyPose(PoseStack pose, float partial) {
		if (!ClientZone.room4() || liftPhase <= 0) return;
		float t = ticks + partial;
		float str = liftPhase == 1 ? 1.0f : Math.max(0f, 1f - liftFade);
		float roll = (float) (Math.sin(t * 2.3) * 1.1 + Math.sin(t * 5.7) * 0.45) * str;
		float pitch = (float) (Math.cos(t * 3.1) * 0.85 + Math.sin(t * 6.3) * 0.35) * str;
		pose.mulPose(Axis.ZP.rotationDegrees(roll));
		pose.mulPose(Axis.XP.rotationDegrees(pitch));
	}

	public static void tick(Minecraft mc) {
		if (!ClientZone.room4() || mc.player == null) {
			ticks = -1;
			glitch = 0f;
			glitchTarget = 0f;
			liftPhase = 0;
			liftFade = 0f;
			ghost = false;
			knifeTicks = 0;
			bannerTicks = 0;
			if (amb != null) { mc.getSoundManager().stop(amb); amb = null; }
			ambWait = 600;
			return;
		}
		if (ticks < 0) {   // только вошли: номер камеры = ближайший спавн сектора
			double bd = Double.MAX_VALUE;
			for (int s = 0; s < 3; s++) {
				Vec3 sp = Room4.spawn(s);
				double d = mc.player.distanceToSqr(sp);
				if (d < bd) { bd = d; cam = s + 1; }
			}
			ticks = 0;
		}
		ticks++;
		glitch += (glitchTarget - glitch) * 0.25f;
		if (scream > 0) scream--;
		if (digitTicks > 0) digitTicks--;
		if (knifeTicks > 0) knifeTicks--;
		if (bannerTicks > 0) bannerTicks--;
		if (liftPhase == 2) liftFade = Math.min(1f, liftFade + 0.045f);
		else liftFade = Math.max(0f, liftFade - 0.08f);

		// фоновые треки: раз в 40–120 с, если ничего не играет (во время паники лифта отключаем, играет panic_amb)
		if (liftPhase < 0) {
			if (amb != null) { mc.getSoundManager().stop(amb); amb = null; }
		} else {
			if (amb != null && !mc.getSoundManager().isActive(amb)) amb = null;
			if (amb == null && --ambWait <= 0) {
				amb = SimpleSoundInstance.forUI(ModSounds.ROOM4_AMB[rnd.nextInt(ModSounds.ROOM4_AMB.length)], 1f, 0.3f);
				mc.getSoundManager().play(amb);
				ambWait = 800 + rnd.nextInt(1600);
			}
		}
	}

	public static void render(GuiGraphics g, DeltaTracker dt) {
		if (!ClientZone.room4() || ticks < 0) return;
		Minecraft mc = Minecraft.getInstance();
		int w = g.guiWidth(), h = g.guiHeight();
		float k = h / 720f;
		float gl = Math.max(0f, Math.min(1f, scream > 0 ? 1f : glitch));
		// тон плёнки и мягкая развёртка (вариант A)
		g.fill(0, 0, w, h, 0x18302810);
		for (int y = 0; y < h; y += 3) g.fill(0, y, w, y + 1, 0x0D000000);
		// катящаяся полоса
		int band = (int) ((ticks * 0.9f) % (h + 30)) - 15;
		g.fill(0, band, w, band + Math.max(2, Math.round(5 * k)), 0x0AFFFFFF);
		// сбой: съехавшие полосы и шум внизу
		if (gl > 0.01f) {
			java.util.Random r = new java.util.Random(ticks / 2);
			int n = 2 + Math.round(gl * 7);
			for (int i = 0; i < n; i++) {
				int y = r.nextInt(h), bh = 1 + r.nextInt(Math.max(2, Math.round(10 * k)));
				int a = (int) (gl * (30 + r.nextInt(60)));
				g.fill(0, y, w, y + bh, (a << 24) | 0xFFFFFF);
			}
			int ny = Math.round(h * 0.78f);
			for (int x = 0; x < w; x += 3) if (r.nextFloat() < 0.5f) g.fill(x, ny, x + 2, ny + Math.round(16 * k), ((int) (gl * 110) << 24) | 0xE0E0E0);
		}
		if (scream > 0) {
			java.util.Random r = new java.util.Random(ticks);
			if (screamKind == 2) {
				// Скример Скинволкера: непроглядная чернота + 2 белых пронзительных глаза
				g.fill(0, 0, w, h, (scream % 4 == 0 ? 0xD8200606 : 0xF5030305));
				int ox = r.nextInt(27) - 13, oy = r.nextInt(27) - 13;
				int eye = Math.max(8, Math.round(22 * k));
				int sep = Math.round(92 * k);
				int cy = h / 2 + oy - Math.round(10 * k);
				g.fill(w / 2 - sep + ox - eye, cy - eye, w / 2 - sep + ox + eye, cy + eye, 0x55FFFFFF);
				g.fill(w / 2 + sep + ox - eye, cy - eye, w / 2 + sep + ox + eye, cy + eye, 0x55FFFFFF);
				int dot = Math.max(4, Math.round(9 * k));
				g.fill(w / 2 - sep + ox - dot, cy - dot, w / 2 - sep + ox + dot, cy + dot, 0xFFFFFFFF);
				g.fill(w / 2 + sep + ox - dot, cy - dot, w / 2 + sep + ox + dot, cy + dot, 0xFFFFFFFF);
			} else {
				// Скример улыбаки
				int size = Math.round(h * (1.25f + (18 - scream) * 0.03f));
				int sx = (w - size) / 2 + r.nextInt(31) - 15, sy = (h - size) / 2 + r.nextInt(31) - 15;
				g.fill(0, 0, w, h, (scream % 3 == 0 ? 0xC0FFFFFF : 0xE0000000));
				g.blit(RenderPipelines.GUI_TEXTURED, SMILER, sx, sy, 0f, 0f, size, size, 64, 64, 64, 64);
			}
		}
		// чёрная виньетка (два прохода, чтобы края были выраженными, как на макете)
		g.blit(RenderPipelines.GUI_TEXTURED, VIGNETTE, 0, 0, 0f, 0f, w, h, 256, 144, 256, 144);
		g.blit(RenderPipelines.GUI_TEXTURED, VIGNETTE, 0, 0, 0f, 0f, w, h, 256, 144, 256, 144);
		// надписи
		Font font = mc.font;
		float s = 34f * k / 9f;   // ~34 px на 720
		int pad = Math.round(40 * k);
		int shift = Math.max(1, Math.round((1.2f + gl * 2.5f) * k * 2));
		boolean on = (ticks / 20) % 2 == 0;
		if (on) {
			int r = Math.round(10 * k), cx = pad + r, cy = pad + Math.round(17 * k);
			g.fill(cx - r, cy - r + 2, cx + r, cy + r - 2, 0xFFFF2B2B);
			g.fill(cx - r + 2, cy - r, cx + r - 2, cy + r, 0xFFFF2B2B);
		}
		vtext(g, font, "REC", pad + Math.round(30 * k), pad, s, shift);
		String c = "CAM " + cam;
		vtext(g, font, c, w - pad - Math.round(font.width(mono(c)) * s), pad, s, shift);
		int f = ticks % 20, sec = ticks / 20;
		String tc = String.format("SP  %02d:%02d:%02d:%02d", sec / 3600, (sec / 60) % 60, sec % 60, f * 30 / 20);
		int by = h - pad - Math.round(9 * s) - Math.round(46 * k);   // над хотбаром
		vtext(g, font, tc, pad, by, s, shift);
		String date = "НОЯ 26 1996";
		vtext(g, font, date, w - pad - Math.round(font.width(mono(date)) * s), by, s, shift);

		if (gl > 0.6f && (ticks / 3) % 2 == 0) {
			String t = "TRACKING";
			float ts = s * 1.4f;
			vtext(g, font, t, Math.round((w - font.width(mono(t)) * ts) / 2f), Math.round(h * 0.45f), ts, shift * 2);
		}
		if (digitTicks > 0) {
			String ord = digitIdx == 1 ? "ПЕРВАЯ ЦИФРА — " : digitIdx == 2 ? "ВТОРАЯ ЦИФРА — " : "ТРЕТЬЯ ЦИФРА — ";
			String msg = ord + digitVal;
			float ds = s * 1.15f;
			int dw = Math.round(font.width(mono(msg)) * ds);
			int dx = (w - dw) / 2, dy = Math.round(h * 0.16f);
			int px = Math.round(18 * k), py = Math.round(10 * k);
			g.fill(dx - px, dy - py, dx + dw + px, dy + Math.round(9 * ds) + py, 0xB80E0D0B);
			vtext(g, font, msg, dx, dy, ds, shift);
		}
		// Индикатор призрака (зашёл в лифт)
		if (ghost && liftPhase <= 0) {
			String gMsg = "ПРИЗРАК · В ЛИФТЕ " + liftIn + "/" + Math.max(1, liftTotal) + " · ГОЛОС 10 БЛ.";
			float gs = Math.max(1f, 16f * k / 9f);
			int gw = Math.round(font.width(mono(gMsg)) * gs);
			int gx = (w - gw) / 2, gy = Math.round(46 * k);
			g.fill(gx - 12, gy - 5, gx + gw + 12, gy + Math.round(9 * gs) + 5, 0xAA0C1018);
			draw(g, font, mono(gMsg), gx, gy, gs, 0xFFE6F0FF);
		}
		// Баннер смерти / возрождения / вайпа
		if (bannerTicks > 0 && !bannerText.isEmpty()) {
			float ba = bannerTicks > 18 ? 1f : bannerTicks / 18f;
			int alpha = Math.max(8, Math.round(ba * 240));
			float bs = s * 1.05f;
			int bw = Math.round(font.width(mono(bannerText)) * bs);
			int bx = (w - bw) / 2, by2 = Math.round(h * 0.24f);
			int px = Math.round(20 * k), py = Math.round(10 * k);
			g.fill(bx - px, by2 - py, bx + bw + px, by2 + Math.round(9 * bs) + py, (Math.round(ba * 185) << 24) | 0x0C0909);
			int col = bannerText.contains("ВОЗРОЖД") ? ((alpha << 24) | 0xE8C77A) : ((alpha << 24) | 0xFF453A);
			draw(g, font, mono(bannerText), bx, by2, bs, col);
		}
		// Полноэкранная эмблема ножа (вариант A «Плёнка / VHS», утверждён Димой)
		if (knifeTicks > 0) {
			renderKnifeEmblem(g, font, w, h, k, shift);
		}
		// Плавное затемнение в конце поездки лифта
		if (liftFade > 0.01f) {
			g.fill(0, 0, w, h, ((int) (Mth.clamp(liftFade, 0f, 1f) * 255) << 24));
		}
	}

	private static void renderKnifeEmblem(GuiGraphics g, Font font, int w, int h, float k, int shift) {
		float in = Math.min(1f, (KNIFE_LEN - knifeTicks) / 14f);
		float out = Math.min(1f, knifeTicks / 24f);
		float a = Mth.clamp(Math.min(in, out), 0f, 1f);
		if (a <= 0.02f) return;

		// Тёмный полупрозрачный фон с VHS-полосами
		g.fill(0, 0, w, h, (Math.round(a * 222) << 24) | 0x090807);
		for (int y = 0; y < h; y += 3) g.fill(0, y, w, y + 1, (Math.round(a * 42) << 24));

		int cx = w / 2, cy = h / 2;
		int ia = Math.max(8, Math.round(a * 255));

		// Метка «● ТОЛЬКО ДЛЯ ТЕБЯ»
		String top = "ТОЛЬКО ДЛЯ ТЕБЯ";
		float topS = Math.max(1f, 16f * k / 9f);
		int topW = Math.round(font.width(mono(top)) * topS);
		int topY = cy - Math.round(138 * k);
		int dot = Math.max(3, Math.round(6 * k));
		g.fill(cx - topW / 2 - dot - Math.round(8 * k), topY + Math.round(4 * k),
				cx - topW / 2 - Math.round(8 * k), topY + Math.round(4 * k) + dot, (ia << 24) | 0xD9453A);
		draw(g, font, mono(top), cx - topW / 2f, topY, topS, (ia << 24) | 0xD9453A);

		// Эмблема клинка в центре (128×128 PNG)
		int emSize = Math.round(118 * k);
		g.blit(RenderPipelines.GUI_TEXTURED, KNIFE_EMBLEM, cx - emSize / 2, cy - Math.round(108 * k),
				0f, 0f, emSize, emSize, 128, 128, 128, 128);

		// Основной текст (2 строки с лёгким хроматическим сдвигом)
		float titleS = Math.max(1.2f, 28f * k / 9f);
		String l1 = "ТОЛЬКО НЕ ГОВОРИ НИКОМУ,";
		String l2 = "ЧТО У ТЕБЯ НОЖ";
		int w1 = Math.round(font.width(sans(l1)) * titleS);
		int w2 = Math.round(font.width(sans(l2)) * titleS);
		int y1 = cy + Math.round(24 * k);
		int y2 = y1 + Math.round(34 * k);
		drawChroma(g, font, sans(l1), cx - w1 / 2f, y1, titleS, shift, ia);
		drawChroma(g, font, sans(l2), cx - w2 / 2f, y2, titleS, shift, ia);

		// Тонкая красная разделительная полоса
		int lineW = Math.round(220 * k);
		int lineY = y2 + Math.round(42 * k);
		g.fill(cx - lineW / 2, lineY, cx + lineW / 2, lineY + Math.max(1, Math.round(2 * k)), (Math.round(a * 195) << 24) | 0xD9453A);

		// Подпись «Воспользуйся, когда придёт время»
		String sub = "Воспользуйся, когда придёт время";
		float subS = Math.max(1f, 18f * k / 9f);
		int subW = Math.round(font.width(mono(sub)) * subS);
		draw(g, font, mono(sub), cx - subW / 2f, lineY + Math.round(16 * k), subS, (ia << 24) | 0xE8C77A);
	}

	private static void drawChroma(GuiGraphics g, Font font, Component c, float x, float y, float s, int shift, int a) {
		int ca = Math.max(6, Math.round(a * 0.6f));
		draw(g, font, c, x - shift, y, s, (ca << 24) | 0xFF3030);
		draw(g, font, c, x + shift, y, s, (ca << 24) | 0x3AA0FF);
		draw(g, font, c, x, y, s, (a << 24) | 0xF4F1E6);
	}

	private static Component mono(String t) { return Component.literal(t).withStyle(st -> st.withFont(MONO)); }
	private static Component sans(String t) { return Component.literal(t).withStyle(st -> st.withFont(SANS)); }

	/** Текст «с плёнки»: красная и синяя копии со сдвигом, сверху белый. */
	private static void vtext(GuiGraphics g, Font font, String t, int x, int y, float s, int shift) {
		Component c = mono(t);
		draw(g, font, c, x - shift, y, s, 0xA0FF3030);
		draw(g, font, c, x + shift, y, s, 0xA03AA0FF);
		draw(g, font, c, x, y, s, 0xF0F4F1E6);
	}

	private static void draw(GuiGraphics g, Font font, Component c, float x, float y, float s, int color) {
		g.pose().pushMatrix();
		g.pose().translate(x, y);
		g.pose().scale(s, s);
		g.drawString(font, c, 0, 0, color, false);
		g.pose().popMatrix();
	}
}
