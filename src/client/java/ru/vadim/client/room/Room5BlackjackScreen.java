package ru.vadim.client.room;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import ru.vadim.net.HubPayloads;

/** Экран стола Блэкджека «21» в Комнате 5 «Казино Вадима». */
public class Room5BlackjackScreen extends Screen {
	private HubPayloads.Room5Blackjack st;

	public Room5BlackjackScreen(HubPayloads.Room5Blackjack st) {
		super(Component.literal("Блэкджек «21»"));
		this.st = st;
	}

	public static void onPacket(HubPayloads.Room5Blackjack p) {
		Minecraft mc = Minecraft.getInstance();
		mc.execute(() -> {
			if (mc.screen instanceof Room5BlackjackScreen scr && scr.st.table() == p.table()) {
				scr.st = p;
				scr.rebuildWidgets();
			} else {
				mc.setScreen(new Room5BlackjackScreen(p));
			}
		});
	}

	@Override
	protected void init() {
		int cx = width / 2, cy = height / 2;
		if (st.status() == 1) {
			// Ход игрока: Ещё / Хватит / Удвоить
			addRenderableWidget(Button.builder(Component.literal("Ещё карту"), b -> send(1, 0))
					.bounds(cx - 135, cy + 56, 84, 22).build());
			addRenderableWidget(Button.builder(Component.literal("Хватит"), b -> send(2, 0))
					.bounds(cx - 42, cy + 56, 84, 22).build());
			addRenderableWidget(Button.builder(Component.literal("Удвоить ×2"), b -> send(3, 0))
					.bounds(cx + 51, cy + 56, 84, 22).build());
		} else {
			// Выбор ставки: $100 / $250 / $500 + Выход
			addRenderableWidget(Button.builder(Component.literal("Ставка $100"), b -> send(0, 100))
					.bounds(cx - 140, cy + 48, 88, 22).build());
			addRenderableWidget(Button.builder(Component.literal("Ставка $250"), b -> send(0, 250))
					.bounds(cx - 44, cy + 48, 88, 22).build());
			addRenderableWidget(Button.builder(Component.literal("Ставка $500"), b -> send(0, 500))
					.bounds(cx + 52, cy + 48, 88, 22).build());
			addRenderableWidget(Button.builder(Component.literal("Встать из-за стола"), b -> onClose())
					.bounds(cx - 70, cy + 76, 140, 20).build());
		}
	}

	private void send(int action, int bet) {
		ClientPlayNetworking.send(new HubPayloads.Room5BlackjackAct(st.table(), action, bet));
	}

	@Override
	public void onClose() {
		send(4, 0);
		super.onClose();
	}

	@Override
	public void render(GuiGraphics g, int mx, int my, float pt) {
		int cx = width / 2, cy = height / 2;
		int pw = 320, ph = 216;
		int x0 = cx - pw / 2, y0 = cy - ph / 2;

		// Затемнение + зелёное сукно с золотой окантовкой
		g.fill(0, 0, width, height, 0x8808040A);
		g.fill(x0 - 3, y0 - 3, x0 + pw + 3, y0 + ph + 3, 0xFFEAB308);
		g.fill(x0, y0, x0 + pw, y0 + ph, 0xF00D3B22);
		g.fill(x0 + 6, y0 + 6, x0 + pw - 6, y0 + ph - 6, 0xFF10482A);

		// Шапка: название + баланс + текущая ставка
		g.drawCenteredString(font, "🃏 БЛЭКДЖЕК «21» — СТОЛ #" + (st.table() + 1), cx, y0 + 12, 0xFFFACC15);
		g.drawString(font, "Фишки: $" + st.money(), x0 + 14, y0 + 26, 0xFF4ADE80, false);
		String betStr = st.bet() > 0 ? ("Ставка: $" + st.bet()) : "Ставка не выбрана";
		g.drawString(font, betStr, x0 + pw - 14 - font.width(betStr), y0 + 26, 0xFFFDE047, false);

		// Карты дилера
		String dLbl = "Дилер Вадим (" + (st.status() == 1 ? (st.dealerScore() + " + ?") : st.dealerScore()) + ")";
		g.drawString(font, dLbl, x0 + 16, y0 + 44, 0xFFD1FAE5, false);
		drawCards(g, st.dealerCards(), x0 + 16, y0 + 57);

		// Карты игрока
		String pLbl = "Твои карты (" + st.playerScore() + ")";
		g.drawString(font, pLbl, x0 + 16, y0 + 96, 0xFFFFFFFF, false);
		drawCards(g, st.playerCards(), x0 + 16, y0 + 109);

		// Статус / подсказка
		if (st.message() != null && !st.message().isEmpty()) {
			g.drawCenteredString(font, st.message(), cx, y0 + 144, 0xFFFEF08A);
		}
		super.render(g, mx, my, pt);
	}

	private void drawCards(GuiGraphics g, String cardsStr, int x, int y) {
		if (cardsStr == null || cardsStr.isEmpty()) return;
		String[] parts = cardsStr.split(" ");
		int cx = x;
		for (String card : parts) {
			if (card.isEmpty()) continue;
			int cw = 32, ch = 30;
			if (card.equals("??")) {
				g.fill(cx, y, cx + cw, y + ch, 0xFF7F1D1D);
				g.fill(cx + 2, y + 2, cx + cw - 2, y + ch - 2, 0xFF991B1B);
				g.drawCenteredString(font, "?", cx + cw / 2, y + 11, 0xFFFACC15);
			} else {
				boolean red = card.contains("♥") || card.contains("♦");
				g.fill(cx, y, cx + cw, y + ch, 0xFFE5E7EB);
				g.fill(cx + 1, y + 1, cx + cw - 1, y + ch - 1, 0xFFFFFFFF);
				g.drawCenteredString(font, card, cx + cw / 2, y + 11, red ? 0xFFDC2626 : 0xFF111827);
			}
			cx += cw + 6;
		}
	}

	@Override
	public boolean isPauseScreen() { return false; }
}
