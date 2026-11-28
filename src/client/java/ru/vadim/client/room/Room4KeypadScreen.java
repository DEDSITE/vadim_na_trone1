package ru.vadim.client.room;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.sounds.SoundEvents;
import org.lwjgl.glfw.GLFW;
import ru.vadim.VadimNaTrone;
import ru.vadim.net.HubPayloads;

/**
 * Комната 4 (7в): экран панели 3-значного кода выхода у лифта. Стиль советского металлического замка (как щиток электрика):
 * «ВЫХОД · КОД ДОСТУПА», красный 3-значный дисплей, лампа ЗАКРЫТО/ОТКРЫТО, кнопки 1–9, СБРОС, 0, ВВОД.
 * Ввод мышью или с клавиатуры (0–9, Backspace, Enter).
 */
public final class Room4KeypadScreen extends Screen {
	private static final FontDescription MONO = new FontDescription.Resource(VadimNaTrone.id("pt_mono"));
	private static final int VW = 300, VH = 370;
	private static final String[] KEYS = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "СБРОС", "0", "ВВОД"};
	private static Room4KeypadScreen open;

	private String typed = "";
	private int pressed = -1, pressedFor = 0;
	private int result = 0, resultTicks = 0;
	private boolean waiting = false;

	private Room4KeypadScreen() {
		super(Component.literal("Код доступа"));
		open = this;
	}

	public static void onPacket(HubPayloads.Room4Keypad p) {
		Minecraft mc = Minecraft.getInstance();
		if (p.result() == 0) { mc.setScreen(new Room4KeypadScreen()); return; }
		if (open != null && mc.screen == open) {
			open.result = p.result();
			open.resultTicks = p.result() == 2 ? 28 : 20;
			open.waiting = false;
		}
	}

	@Override public boolean isPauseScreen() { return false; }

	@Override public void renderBackground(GuiGraphics g, int mx, int my, float pt) {}

	@Override public void removed() { if (open == this) open = null; }

	@Override
	public void tick() {
		if (pressedFor > 0) pressedFor--;
		if (resultTicks > 0 && --resultTicks == 0) {
			if (result == 2) onClose();
			else { typed = ""; result = 0; }
		}
	}

	private float scale() { return Math.min((width - 30f) / VW, (height - 30f) / VH); }
	private int ox() { return Math.round((width - VW * scale()) / 2f); }
	private int oy() { return Math.round((height - VH * scale()) / 2f); }

	private static int bx(int idx) { return 28 + (idx % 3) * 84; }
	private static int by(int idx) { return 128 + (idx / 3) * 54; }
	private static final int BW = 76, BH = 46;

	@Override
	public void render(GuiGraphics g, int mx, int my, float pt) {
		g.fill(0, 0, width, height, 0xB8000000);
		float s = scale();
		double lx = (mx - ox()) / s, ly = (my - oy()) / s;
		g.pose().pushMatrix();
		g.pose().translate(ox(), oy());
		g.pose().scale(s, s);

		// металлический корпус и винты
		g.fill(-4, -4, VW + 4, VH + 4, 0xFF1F211E);
		g.fill(0, 0, VW, VH, 0xFF474A45);
		g.fill(4, 4, VW - 4, VH - 4, 0xFF393C38);
		for (int[] c : new int[][]{{10, 10}, {VW - 18, 10}, {10, VH - 18}, {VW - 18, VH - 18}})
			g.fill(c[0], c[1], c[0] + 8, c[1] + 8, 0xFF7B7F78);

		// шапка
		textCentered(g, "ВЫХОД · КОД ДОСТУПА", VW / 2f, 18, 1.15f, 0xFFE6DFC3);

		// 3-значный дисплей
		g.fill(26, 46, 220, 102, 0xFF141111);
		g.fill(28, 48, 218, 100, 0xFF1D1313);
		if (result == 2) g.fill(28, 48, 218, 100, 0x5530C040);
		if (result == 1 && (resultTicks / 3) % 2 == 0) g.fill(28, 48, 218, 100, 0x77D82E24);
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < 3; i++) {
			if (i > 0) sb.append(" - ");
			sb.append(i < typed.length() ? typed.charAt(i) : '_');
		}
		String disp = result == 2 ? "ОТКРЫТО" : result == 1 ? "ОШИБКА" : sb.toString();
		int dcol = result == 2 ? 0xFF6FE86A : 0xFFFF382C;
		textCentered(g, disp, 123f, 64, 2.2f, dcol);

		// индикатор ЗАКРЫТО / ОТКРЫТО
		boolean ok = result == 2;
		g.fill(236, 56, 260, 80, 0xFF232522);
		g.fill(240, 60, 256, 76, ok ? 0xFF4FD13E : 0xFFC93026);
		textCentered(g, ok ? "ОТКР." : "ЗАКР.", 248f, 86, 0.78f, 0xFFCFC9AD);

		// кнопки 1..9, СБРОС, 0, ВВОД
		for (int i = 0; i < KEYS.length; i++) {
			int x = bx(i), y = by(i);
			boolean hover = lx >= x && lx < x + BW && ly >= y && ly < y + BH;
			boolean down = i == pressed && pressedFor > 0;
			int base = i == 9 ? 0xFF8C2A24 : i == 11 ? 0xFF2D6E32 : 0xFF565A54;
			if (hover) base = i == 9 ? 0xFFA6342D : i == 11 ? 0xFF39873F : 0xFF696E67;
			if (down) base = 0xFF2B2D2A;
			g.fill(x, y, x + BW, y + BH, 0xFF1F211E);
			g.fill(x + 2, y + 2, x + BW - 2, y + BH - 2, base);
			float sc = (i == 9 || i == 11) ? 1.05f : 1.7f;
			int ty = y + (i == 9 || i == 11 ? 18 : 15);
			textCentered(g, KEYS[i], x + BW / 2f, ty, sc, 0xFFF2ECD6);
		}
		textCentered(g, "ESC — закрыть", VW / 2f, VH - 20, 0.85f, 0xFFB8B298);
		g.pose().popMatrix();
	}

	private void press(int i) {
		if (waiting || resultTicks > 0) return;
		pressed = i;
		pressedFor = 4;
		minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.STONE_BUTTON_CLICK_ON, 1.5f, 0.45f));
		if (i == 9) typed = typed.isEmpty() ? "" : typed.substring(0, typed.length() - 1);
		else if (i == 11) submit();
		else if (typed.length() < 3) typed += KEYS[i];
	}

	private void submit() {
		if (typed.length() < 3) return;
		waiting = true;
		ClientPlayNetworking.send(new HubPayloads.Room4KeypadAct(typed));
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent e, boolean dbl) {
		if (e.button() == 0) {
			float s = scale();
			double lx = (e.x() - ox()) / s, ly = (e.y() - oy()) / s;
			for (int i = 0; i < KEYS.length; i++) {
				int x = bx(i), y = by(i);
				if (lx >= x && lx < x + BW && ly >= y && ly < y + BH) { press(i); return true; }
			}
		}
		return super.mouseClicked(e, dbl);
	}

	@Override
	public boolean keyPressed(KeyEvent e) {
		int k = e.key();
		if (k >= GLFW.GLFW_KEY_1 && k <= GLFW.GLFW_KEY_9) { press(k - GLFW.GLFW_KEY_1); return true; }
		if (k >= GLFW.GLFW_KEY_KP_1 && k <= GLFW.GLFW_KEY_KP_9) { press(k - GLFW.GLFW_KEY_KP_1); return true; }
		if (k == GLFW.GLFW_KEY_0 || k == GLFW.GLFW_KEY_KP_0) { press(10); return true; }
		if (k == GLFW.GLFW_KEY_BACKSPACE || k == GLFW.GLFW_KEY_DELETE) { press(9); return true; }
		if (k == GLFW.GLFW_KEY_ENTER || k == GLFW.GLFW_KEY_KP_ENTER) { press(11); return true; }
		return super.keyPressed(e);
	}

	private void textCentered(GuiGraphics g, String t, float cx, float y, float sc, int color) {
		Component c = Component.literal(t).withStyle(st -> st.withFont(MONO));
		float w = font.width(c) * sc;
		g.pose().pushMatrix();
		g.pose().translate(cx - w / 2f, y);
		g.pose().scale(sc, sc);
		g.drawString(font, c, 0, 0, color, false);
		g.pose().popMatrix();
	}
}
