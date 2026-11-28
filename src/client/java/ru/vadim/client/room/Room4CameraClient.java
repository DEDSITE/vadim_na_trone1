package ru.vadim.client.room;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.sounds.SoundEvents;
import org.lwjgl.glfw.GLFW;
import ru.vadim.VadimNaTrone;
import ru.vadim.item.ModItems;
import ru.vadim.net.HubPayloads;

/**
 * Комната 4 (7г): камера оператора на клиенте (VLOGCAM из Стрипухоеда).
 * Включение/выключение полноэкранного ночного режима — СТРОГО клавишей N (ПКМ не трогаем, чтобы не мешать активации меток/выхода/розеток).
 * Колесо мыши — зум (1x..4x). При взятии камеры в руку снизу на пару секунд появляется подсказка «[N] — ночной режим».
 */
public final class Room4CameraClient {
	private static final FontDescription MONO = new FontDescription.Resource(VadimNaTrone.id("pt_mono"));
	private static KeyMapping nightKey;
	private static boolean night = false;
	private static boolean lastSent = false;
	private static float zoom = 1f, zoomTarget = 1f;
	private static int battery = 100;
	private static int handHintTicks = 0;
	private static boolean wasHolding = false;

	private Room4CameraClient() {}

	public static void register() {
		nightKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
				"key.vadim_na_trone.cam_night",
				InputConstants.Type.KEYSYM,
				GLFW.GLFW_KEY_N,
				KeyMapping.Category.MISC
		));
	}

	public static void onBattery(HubPayloads.Room4Battery p) {
		battery = Math.max(0, Math.min(100, p.battery()));
		if (battery <= 0 && night) {
			night = false;
			zoom = zoomTarget = 1f;
		}
	}

	public static boolean holding() {
		Minecraft mc = Minecraft.getInstance();
		return mc.player != null && mc.player.getMainHandItem().is(ModItems.CAMERA);
	}

	public static boolean nightActive() {
		return night && holding() && battery > 0;
	}

	public static float fovScale() {
		return nightActive() ? 1f / zoom : 1f;
	}

	public static void scroll(double dy) {
		if (!nightActive()) return;
		zoomTarget = (float) Math.max(1.0, Math.min(4.0, zoomTarget * (dy > 0 ? 1.2 : 0.83)));
	}

	public static void tick(Minecraft mc) {
		boolean hold = holding();
		if (hold && !wasHolding) {
			handHintTicks = 75;   // ~3.7 с снизу подсказка «N — ночной режим»
		}
		wasHolding = hold;
		if (handHintTicks > 0) handHintTicks--;

		if (!hold) {
			night = false;
			zoom = zoomTarget = 1f;
		} else if (mc.screen == null && nightKey != null) {
			while (nightKey.consumeClick()) {
				if (!night && battery <= 0) {
					mc.player.playSound(SoundEvents.STONE_BUTTON_CLICK_OFF, 0.5f, 0.5f);
				} else {
					night = !night;
					if (!night) zoomTarget = 1f;
					mc.player.playSound(SoundEvents.STONE_BUTTON_CLICK_ON, 0.45f, night ? 1.25f : 0.85f);
				}
			}
		}
		zoom += (zoomTarget - zoom) * 0.35f;

		boolean active = nightActive();
		if (active != lastSent) {
			lastSent = active;
			if (mc.player != null && ClientPlayNetworking.canSend(HubPayloads.Room4CamState.TYPE))
				ClientPlayNetworking.send(new HubPayloads.Room4CamState(active));
		}
	}

	public static void render(GuiGraphics g, DeltaTracker dt) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || !holding() || mc.options.hideGui) return;
		Font font = mc.font;
		int w = g.guiWidth(), h = g.guiHeight();
		float k = h / 720f;

		// Если ночной режим выключен — показываем краткую подсказку снизу, которая плавно пропадает через ~3.5 с
		if (!nightActive()) {
			if (handHintTicks > 0) {
				float a = handHintTicks > 20 ? 1f : handHintTicks / 20f;
				int alpha = Math.max(6, Math.round(a * 235));
				String txt = "[N] — ночной режим";
				float sc = Math.max(1f, 16f * k / 9f);
				Component c = mono(txt);
				int tw = Math.round(font.width(c) * sc);
				int tx = (w - tw) / 2, ty = h - Math.round(64 * k);
				g.fill(tx - 10, ty - 5, tx + tw + 10, ty + Math.round(9 * sc) + 5, (Math.round(a * 150) << 24) | 0x0B0C0A);
				draw(g, font, c, tx, ty, sc, (alpha << 24) | 0xE8F2E2);
			}
			return;
		}

		// Полноэкранный ночной режим камеры оператора: лёгкий зелёный тон + компактная плашка сверху по центру (углы чистые, без прицела)
		g.fill(0, 0, w, h, 0x2A104818);

		float sc = Math.max(1f, 15f * k / 9f);
		int barH = Math.round(30 * k);
		int barW = Math.round(280 * k);
		int bx0 = (w - barW) / 2, by0 = Math.round(14 * k);
		// полупрозрачная тёмно-зелёная плашка с тонкой рамкой
		int border = 0xAA5EE86E;
		g.fill(bx0, by0, bx0 + barW, by0 + barH, 0xA80B180E);
		g.fill(bx0, by0, bx0 + barW, by0 + 1, border);
		g.fill(bx0, by0 + barH - 1, bx0 + barW, by0 + barH, border);
		g.fill(bx0, by0, bx0 + 1, by0 + barH, border);
		g.fill(bx0 + barW - 1, by0, bx0 + barW, by0 + barH, border);

		int midY = by0 + barH / 2;
		int textY = midY - Math.round(4.5f * sc);

		// значок [NV] слева в плашке
		int nvX = bx0 + Math.round(10 * k);
		int nvW = Math.round(30 * k), nvH = Math.round(18 * k), nvY = midY - nvH / 2;
		g.fill(nvX, nvY, nvX + nvW, nvY + nvH, 0xCC7BFF88);
		draw(g, font, mono("NV"), nvX + Math.round(6 * k), textY, sc, 0xFF0A140C);

		// шкала зума W — T по центру плашки
		int zw = Math.round(88 * k);
		int zx = bx0 + Math.round(68 * k);
		draw(g, font, mono("W"), zx - Math.round(15 * k), textY, sc * 0.9f, 0xDD96FF9E);
		draw(g, font, mono("T"), zx + zw + Math.round(6 * k), textY, sc * 0.9f, 0xDD96FF9E);
		g.fill(zx, midY, zx + zw, midY + 1, 0xCC7BFF88);
		float zk = (float) (Math.log(zoom) / Math.log(4.0));
		int px = zx + Math.round(zk * (zw - 3));
		g.fill(px, midY - Math.round(5 * k), px + Math.max(2, Math.round(3 * k)), midY + Math.round(6 * k), 0xFFFFFFFF);

		// компактная иконка батареи + процент справа в плашке
		int batCol = battery <= 20 ? 0xFFFF453A : battery <= 45 ? 0xFFE8C77A : 0xFF7BFF88;
		int icX = bx0 + barW - Math.round(78 * k);
		int icW = Math.round(24 * k), icH = Math.round(12 * k), icY = midY - icH / 2;
		g.fill(icX, icY, icX + icW, icY + 1, batCol);
		g.fill(icX, icY + icH - 1, icX + icW, icY + icH, batCol);
		g.fill(icX, icY, icX + 1, icY + icH, batCol);
		g.fill(icX + icW - 1, icY, icX + icW, icY + icH, batCol);
		g.fill(icX + icW, icY + Math.round(3 * k), icX + icW + Math.max(2, Math.round(2 * k)), icY + icH - Math.round(3 * k), batCol);
		int fillW = Math.round((icW - 4) * (battery / 100f));
		if (fillW > 0) g.fill(icX + 2, icY + 2, icX + 2 + fillW, icY + icH - 2, batCol);
		draw(g, font, mono(battery + "%"), icX + icW + Math.round(6 * k), textY, sc * 0.95f, batCol);
	}

	private static Component mono(String t) {
		return Component.literal(t).withStyle(st -> st.withFont(MONO));
	}

	private static void draw(GuiGraphics g, Font font, Component c, float x, float y, float s, int color) {
		g.pose().pushMatrix();
		g.pose().translate(x, y);
		g.pose().scale(s, s);
		g.drawString(font, c, 0, 0, color, false);
		g.pose().popMatrix();
	}
}
