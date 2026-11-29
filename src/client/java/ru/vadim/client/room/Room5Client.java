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

/** Клиент Комнаты 5 «Казино Вадима»: роскошный золотой HUD баланса/Банка, таймер ивентов и баннеры событий. */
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

	private Room5Client() {}

	public static void onState(HubPayloads.Room5State p) {
		money = p.money();
		bank = p.bank();
		goal = Math.max(1, p.goal());
		eventId = p.eventId();
		eventSec = p.eventSec();
		taxSec = p.taxSec();
		won = p.won();
		if (p.banner() != null && !p.banner().isEmpty()) {
			banner = p.banner();
			bannerTicks = 100;
		}
	}

	public static void tick(Minecraft mc) {
		if (!ClientZone.room5() || mc.player == null) {
			bannerTicks = 0;
			eventId = 0;
			return;
		}
		ticks++;
		if (bannerTicks > 0) bannerTicks--;
	}

	public static void render(GuiGraphics g, DeltaTracker dt) {
		if (!ClientZone.room5()) return;
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null) return;
		Font font = mc.font;
		int w = g.guiWidth(), h = g.guiHeight();

		// Эффект сбоя проводки при ивенте EV_BLACKOUT
		if (eventId == Room5.EV_BLACKOUT && (ticks % 17 < 3 || ticks % 29 == 0)) {
			g.fill(0, 0, w, h, 0x6606020A);
		}

		// Правый верхний HUD-блок «КАЗИНО ВАДИМА»
		int pw = 186, ph = 74;
		int px = w - pw - 12, py = 12;
		g.fill(px - 2, py - 2, px + pw + 2, py + ph + 2, 0xDDEAB308); // золотая рамка
		g.fill(px, py, px + pw, py + ph, 0xDF180814);                 // бордово-тёмный фон

		g.drawString(font, mono("★ КАЗИНО ВАДИМА ★"), px + 8, py + 6, 0xFFFACC15, false);
		g.drawString(font, sans("Фишки: "), px + 8, py + 20, 0xFFE2E8F0, false);
		g.drawString(font, mono("$" + money), px + 54, py + 20, 0xFF4ADE80, false);

		g.drawString(font, sans("Банк: "), px + 8, py + 33, 0xFFE2E8F0, false);
		g.drawString(font, mono("$" + bank + " / $" + goal), px + 46, py + 33, won ? 0xFF4ADE80 : 0xFFFDE047, false);

		// Прогресс-бар Банка
		int bx = px + 8, by = py + 46, bw = pw - 16, bh = 7;
		g.fill(bx, by, bx + bw, by + bh, 0xFF2E1226);
		int fill = Math.round(bw * Math.min(1f, bank / (float) goal));
		g.fill(bx, by, bx + fill, by + bh, won ? 0xFF22C55E : 0xFFEAB308);

		// Нижняя строка: ивент или отсчёт до аренды
		String sub;
		int subCol;
		if (won) {
			sub = "СЕЙФ НА ЮГЕ ОТКРЫТ!";
			subCol = 0xFF4ADE80;
		} else if (eventId != Room5.EV_NONE) {
			sub = switch (eventId) {
				case Room5.EV_GOLD_SLOTS -> "★ СЛОТЫ ×2 (" + eventSec + "с)";
				case Room5.EV_HOT_DUCKS -> "🦆 УТКИ ×5 (" + eventSec + "с)";
				case Room5.EV_BLACKOUT -> "⚡ СБОЙ СВЕТА (" + eventSec + "с)";
				default -> "💰 ЗОЛОТАЯ ФИШКА (" + eventSec + "с)";
			};
			subCol = 0xFFF472B6;
		} else {
			int m = taxSec / 60, s = taxSec % 60;
			sub = String.format("Аренда -$300 через %d:%02d", m, s);
			subCol = 0xFFA1A1AA;
		}
		g.drawString(font, mono(sub), px + 8, py + 58, subCol, false);

		// Срочный баннер сверху по центру
		if (bannerTicks > 0 && !banner.isEmpty()) {
			float a = bannerTicks > 18 ? 1f : bannerTicks / 18f;
			int ia = Math.max(12, Math.round(a * 245));
			Component c = mono(banner);
			int bw2 = font.width(c);
			int cx = (w - bw2) / 2, cy = Math.round(h * 0.14f);
			g.fill(cx - 14, cy - 7, cx + bw2 + 14, cy + 16, (Math.round(a * 205) << 24) | 0x1A0816);
			g.fill(cx - 14, cy - 8, cx + bw2 + 14, cy - 6, (ia << 24) | 0xFACC15);
			g.fill(cx - 14, cy + 15, cx + bw2 + 14, cy + 17, (ia << 24) | 0xFACC15);
			g.drawString(font, c, cx, cy, (ia << 24) | 0xFEF08A, false);
		}
	}

	private static Component mono(String t) { return Component.literal(t).withStyle(st -> st.withFont(MONO)); }
	private static Component sans(String t) { return Component.literal(t).withStyle(st -> st.withFont(SANS)); }
}
