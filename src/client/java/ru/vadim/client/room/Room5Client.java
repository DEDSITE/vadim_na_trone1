package ru.vadim.client.room;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import ru.vadim.VadimNaTrone;
import ru.vadim.client.ClientZone;
import ru.vadim.net.HubPayloads;
import ru.vadim.world.Room5;

/**
 * Клиент Комнаты 5 «Казино Вадима»:
 * Вариант B (одобрен Димой) — ультра-компактная латунно-ореховая карточка в правом верхнем углу (без битых символов).
 */
public final class Room5Client {
	private static final FontDescription MONO = new FontDescription.Resource(VadimNaTrone.id("pt_mono"));
	private static final FontDescription SANS = new FontDescription.Resource(VadimNaTrone.id("pt_sans"));

	private static int money = Room5.START_MONEY;
	private static int bank = 0;
	private static int goal = Room5.GOAL;
	private static int eventId = 0;
	private static int eventSec = 0;
	private static int taxSec = 90;
	private static boolean won = false;
	private static String banner = "";
	private static int bannerTicks = 0;
	private static int ticks = 0;
	private static float arrivalFade = 0f;
	private static int arrivalHold = 0;

	private Room5Client() {}

	public static void onState(HubPayloads.Room5State p) {
		money = p.money();
		bank = p.bank();
		goal = Math.max(1, p.goal());
		if (p.eventId() == Room5.EV_LIFT_ARRIVAL) {
			// Бесшовный подхват чёрного экрана после поездки лифта из Комнаты 4 → плавное прояснение перед золотыми дверями!
			arrivalFade = 1.0f;
			arrivalHold = 12;
			eventId = Room5.EV_NONE;
		} else {
			eventId = p.eventId();
		}
		eventSec = p.eventSec();
		taxSec = p.taxSec();
		won = p.won();
		if (p.banner() != null && !p.banner().isEmpty()) {
			banner = sanitize(p.banner());
			bannerTicks = 95;
		}
	}

	/** Убираем эмодзи/звёзды, которых нет в pt_mono, чтобы никогда не было квадратиков []. */
	private static String sanitize(String s) {
		return s.replace("★", "").replace("🔥", "").replace("🦆", "").replace("💰", "")
				.replace("⚡", "").replace("💀", "").replace("🎁", "").replace("😈", "")
				.replace("👑", "").replace("🔄", "").replace("✨", "").replace("🏆", "").trim();
	}

	public static void tick(Minecraft mc) {
		if (!ClientZone.room5() || mc.player == null) {
			bannerTicks = 0;
			eventId = 0;
			arrivalFade = 0f;
			arrivalHold = 0;
			return;
		}
		ticks++;
		if (bannerTicks > 0) bannerTicks--;
		if (arrivalHold > 0) arrivalHold--;
		else if (arrivalFade > 0f) arrivalFade = Math.max(0f, arrivalFade - 0.045f);
	}

	public static void render(GuiGraphics g, DeltaTracker dt) {
		if (!ClientZone.room5()) return;
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null) return;
		Font font = mc.font;
		int w = g.guiWidth(), h = g.guiHeight();

		// Эффект сбоя проводки при ивенте EV_BLACKOUT
		if (eventId == Room5.EV_BLACKOUT && (ticks % 17 < 3 || ticks % 29 == 0)) {
			g.fill(0, 0, w, h, 0x5506020A);
		}

		// Вариант B (уменьшенный): компактная латунно-ореховая карточка 134×46 в правом верхнем углу (с днём 1/3..3/3)
		int day = goal <= Room5.DAY_GOALS[0] ? 1 : goal <= Room5.DAY_GOALS[1] ? 2 : 3;
		int rent = Room5.dayRent(day);
		int pw = 134, ph = 46;
		int px = w - pw - 8, py = 8;
		g.fill(px - 1, py - 1, px + pw + 1, py + ph + 1, 0xCCCA8A04); // тонкая латунная рамка 1px
		g.fill(px, py, px + pw, py + ph, 0xD4170B0A);                 // тёмный орех

		float sc = 0.78f;
		// Строка 1: Д1/3 · ФИШКИ    $500
		drawScaled(g, font, sans("Д" + day + "/3 · ФИШКИ"), px + 6, py + 5, sc, 0xFFD6C2A3);
		String mStr = "$" + money;
		drawScaled(g, font, mono(mStr), px + pw - 6 - font.width(mono(mStr)) * sc, py + 5, sc, 0xFF4ADE80);

		// Строка 2: БАНК   $2450 / 5k
		drawScaled(g, font, sans("БАНК"), px + 6, py + 16, sc, 0xFFD6C2A3);
		String bStr = "$" + bank + " / " + (goal / 1000) + "k";
		drawScaled(g, font, mono(bStr), px + pw - 6 - font.width(mono(bStr)) * sc, py + 16, sc, won ? 0xFF4ADE80 : 0xFFFDE047);

		// Тонкая полоска прогресса (3px)
		int bx = px + 6, by = py + 27, bw = pw - 12, bh = 3;
		g.fill(bx, by, bx + bw, by + bh, 0xFF331B16);
		int fill = Math.round(bw * Math.min(1f, bank / (float) goal));
		g.fill(bx, by, bx + fill, by + bh, won ? 0xFF22C55E : 0xFFEAB308);

		// Строка 3: компактный таймер аренды (по текущему дню) или ивент
		String sub;
		int subCol;
		if (won) {
			sub = "СЕЙФ ОТКРЫТ!";
			subCol = 0xFF4ADE80;
		} else if (eventId != Room5.EV_NONE) {
			sub = switch (eventId) {
				case Room5.EV_GOLD_SLOTS -> "СЛОТЫ x2 · " + eventSec + "с";
				case Room5.EV_HOT_DUCKS -> "УТКИ x5 · " + eventSec + "с";
				case Room5.EV_BLACKOUT -> "СБОЙ СВЕТА · " + eventSec + "с";
				default -> "ЗОЛ. ФИШКА · " + eventSec + "с";
			};
			subCol = 0xFFF472B6;
		} else {
			int m = taxSec / 60, s = taxSec % 60;
			sub = String.format("Аренда -$%d · %d:%02d", rent, m, s);
			subCol = 0xFFA8A29E;
		}
		drawScaled(g, font, mono(sub), px + pw - 6 - font.width(mono(sub)) * 0.70f, py + 34, 0.70f, subCol);

		// Компактный баннер событий сверху по центру
		if (bannerTicks > 0 && !banner.isEmpty()) {
			float a = bannerTicks > 18 ? 1f : bannerTicks / 18f;
			int ia = Math.max(12, Math.round(a * 240));
			Component c = mono(banner);
			float bsc = 0.9f;
			int bw2 = Math.round(font.width(c) * bsc);
			int cx = (w - bw2) / 2, cy = Math.round(h * 0.11f);
			g.fill(cx - 10, cy - 5, cx + bw2 + 10, cy + 12, (Math.round(a * 195) << 24) | 0x170B0A);
			g.fill(cx - 10, cy - 6, cx + bw2 + 10, cy - 5, (ia << 24) | 0xCA8A04);
			g.fill(cx - 10, cy + 12, cx + bw2 + 10, cy + 13, (ia << 24) | 0xCA8A04);
			drawScaled(g, font, c, cx, cy, bsc, (ia << 24) | 0xFEF08A);
		}

		// Плавное загорание экрана в кабине золотого лифта после переезда из Комнаты 4
		if (arrivalFade > 0.01f) {
			int fa = Math.min(255, Math.max(0, Math.round(arrivalFade * 255f)));
			g.fill(0, 0, w, h, fa << 24);
		}
	}

	private static void drawScaled(GuiGraphics g, Font font, Component c, float x, float y, float s, int color) {
		g.pose().pushMatrix();
		g.pose().translate(x, y);
		g.pose().scale(s, s);
		g.drawString(font, c, 0, 0, color, false);
		g.pose().popMatrix();
	}

	private static Component mono(String t) { return Component.literal(t).withStyle(st -> st.withFont(MONO)); }
	private static Component sans(String t) { return Component.literal(t).withStyle(st -> st.withFont(SANS)); }
}
