package ru.vadim.net;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import ru.vadim.VadimNaTrone;

public final class HubPayloads {
	private HubPayloads() {}

	/** Отсчёт перед стартом: 3, 2, 1, 0 = поехали. */
	public record Countdown(int n) implements CustomPacketPayload {
		public static final Type<Countdown> TYPE = new Type<>(VadimNaTrone.id("countdown"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Countdown> CODEC =
				StreamCodec.composite(ByteBufCodecs.VAR_INT, Countdown::n, Countdown::new);
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/** Хаб: открыть Служебный терминал (без спойлеров; partyConnected = сигнал уже активен у кого-то в пати). */
	public record OpenHubTerminal(boolean partyConnected) implements CustomPacketPayload {
		public static final Type<OpenHubTerminal> TYPE = new Type<>(VadimNaTrone.id("open_hub_terminal"));
		public static final StreamCodec<RegistryFriendlyByteBuf, OpenHubTerminal> CODEC =
				StreamCodec.composite(ByteBufCodecs.BOOL, OpenHubTerminal::partyConnected, OpenHubTerminal::new);
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/** Снять кадр для главного меню (клиент прячет интерфейс и делает скриншот). */
	public record MenuShot() implements CustomPacketPayload {
		public static final Type<MenuShot> TYPE = new Type<>(VadimNaTrone.id("menu_shot"));
		public static final StreamCodec<RegistryFriendlyByteBuf, MenuShot> CODEC = StreamCodec.unit(new MenuShot());
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/** Катсцена с новостями: старт / пересинхронизация — startTick = сколько тиков прошло от старта (может быть < 0). */
	public record NewsStart(long startTick, boolean skipped) implements CustomPacketPayload {
		public static final Type<NewsStart> TYPE = new Type<>(VadimNaTrone.id("news_start"));
		public static final StreamCodec<RegistryFriendlyByteBuf, NewsStart> CODEC =
				StreamCodec.composite(ByteBufCodecs.VAR_LONG, NewsStart::startTick, ByteBufCodecs.BOOL, NewsStart::skipped, NewsStart::new);
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/** Сколько игроков уже проголосовали за пропуск. */
	public record NewsVotes(int votes, int total) implements CustomPacketPayload {
		public static final Type<NewsVotes> TYPE = new Type<>(VadimNaTrone.id("news_votes"));
		public static final StreamCodec<RegistryFriendlyByteBuf, NewsVotes> CODEC =
				StreamCodec.composite(ByteBufCodecs.VAR_INT, NewsVotes::votes, ByteBufCodecs.VAR_INT, NewsVotes::total, NewsVotes::new);
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/** Конец катсцены: moved = игроков перенесли ко входу в заброшку (иначе — отменили, остаёмся в баре). */
	public record NewsEnd(boolean moved) implements CustomPacketPayload {
		public static final Type<NewsEnd> TYPE = new Type<>(VadimNaTrone.id("news_end"));
		public static final StreamCodec<RegistryFriendlyByteBuf, NewsEnd> CODEC =
				StreamCodec.composite(ByteBufCodecs.BOOL, NewsEnd::moved, NewsEnd::new);
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/** Клиент → сервер: голос за пропуск катсцены. */
	public record NewsSkip() implements CustomPacketPayload {
		public static final Type<NewsSkip> TYPE = new Type<>(VadimNaTrone.id("news_skip"));
		public static final StreamCodec<RegistryFriendlyByteBuf, NewsSkip> CODEC = StreamCodec.unit(new NewsSkip());
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/** Завод, взлом двери: подсказка внизу экрана (0 — нет) и прогресс 0..1. */
	public record ZavodHint(int hint, float progress) implements CustomPacketPayload {
		public static final Type<ZavodHint> TYPE = new Type<>(VadimNaTrone.id("zavod_hint"));
		public static final StreamCodec<RegistryFriendlyByteBuf, ZavodHint> CODEC =
				StreamCodec.composite(ByteBufCodecs.VAR_INT, ZavodHint::hint, ByteBufCodecs.FLOAT, ZavodHint::progress, ZavodHint::new);
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/** Завод: открыть журнал охранника. */
	public record ZavodJournal() implements CustomPacketPayload {
		public static final Type<ZavodJournal> TYPE = new Type<>(VadimNaTrone.id("zavod_journal"));
		public static final StreamCodec<RegistryFriendlyByteBuf, ZavodJournal> CODEC = StreamCodec.unit(new ZavodJournal());
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/** Финал завода (3г): phase 1 — захлопнулась гермодверь, 2 — газ (elapsed — тиков от начала газа), 3 — очнулись в комнате. */
	public record ZavodFinal(int phase, int elapsed) implements CustomPacketPayload {
		public static final Type<ZavodFinal> TYPE = new Type<>(VadimNaTrone.id("zavod_final"));
		public static final StreamCodec<RegistryFriendlyByteBuf, ZavodFinal> CODEC =
				StreamCodec.composite(ByteBufCodecs.VAR_INT, ZavodFinal::phase, ByteBufCodecs.VAR_INT, ZavodFinal::elapsed, ZavodFinal::new);
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/**
	 * Комната 1 (этап 4): состояние для клиента. phase — Room1.P_*, phaseTick — тиков от начала фазы,
	 * timeLeft — тиков до конца таймера, seatYaw — куда смотрит стул (NaN — не сидишь), tied — привязан (встать нельзя),
	 * intro — с полным вступлением (false — перезапуск после проигрыша).
	 */
	public record Room1State(int phase, int phaseTick, int timeLeft, float seatYaw, boolean tied, boolean intro) implements CustomPacketPayload {
		public static final Type<Room1State> TYPE = new Type<>(VadimNaTrone.id("room1_state"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Room1State> CODEC = StreamCodec.composite(
				ByteBufCodecs.VAR_INT, Room1State::phase, ByteBufCodecs.VAR_INT, Room1State::phaseTick, ByteBufCodecs.VAR_INT, Room1State::timeLeft,
				ByteBufCodecs.FLOAT, Room1State::seatYaw, ByteBufCodecs.BOOL, Room1State::tied, ByteBufCodecs.BOOL, Room1State::intro, Room1State::new);
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/** Комната 1: открыть экран кодового замка (result: 0 — открыть, 1 — код верный, 2 — неверный). */
	public record Room1Keypad(int result) implements CustomPacketPayload {
		public static final Type<Room1Keypad> TYPE = new Type<>(VadimNaTrone.id("room1_keypad"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Room1Keypad> CODEC =
				StreamCodec.composite(ByteBufCodecs.VAR_INT, Room1Keypad::result, Room1Keypad::new);
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/** Клиент → сервер: набранный на замке код. */
	public record Room1Code(String code) implements CustomPacketPayload {
		public static final Type<Room1Code> TYPE = new Type<>(VadimNaTrone.id("room1_code"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Room1Code> CODEC =
				StreamCodec.composite(ByteBufCodecs.stringUtf8(8), Room1Code::code, Room1Code::new);
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/** Клиент → сервер: голос за пропуск вступления комнаты 1. */
	public record Room1Skip() implements CustomPacketPayload {
		public static final Type<Room1Skip> TYPE = new Type<>(VadimNaTrone.id("room1_skip"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Room1Skip> CODEC = StreamCodec.unit(new Room1Skip());
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/**
	 * Комната 2 «Студия» (этап 5): состояние для клиента. phase — Room2.P_*, phaseTick — тиков от начала фазы,
	 * lives — жизни (3..0), locked — сидишь в кабинке и встать нельзя, shocks — счётчик ударов током (вспышка при росте).
	 */
	public record Room2State(int phase, int phaseTick, int lives, boolean locked, int shocks) implements CustomPacketPayload {
		public static final Type<Room2State> TYPE = new Type<>(VadimNaTrone.id("room2_state"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Room2State> CODEC = StreamCodec.composite(
				ByteBufCodecs.VAR_INT, Room2State::phase, ByteBufCodecs.VAR_INT, Room2State::phaseTick, ByteBufCodecs.VAR_INT, Room2State::lives,
				ByteBufCodecs.BOOL, Room2State::locked, ByteBufCodecs.VAR_INT, Room2State::shocks, Room2State::new);
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/** Комната 3 «Мини-мир»: фаза, тик фазы, сколько осталось (тики). */
	public record Room3State(int phase, int phaseTick, int timeLeft) implements CustomPacketPayload {
		public static final Type<Room3State> TYPE = new Type<>(VadimNaTrone.id("room3_state"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Room3State> CODEC = StreamCodec.composite(
				ByteBufCodecs.VAR_INT, Room3State::phase, ByteBufCodecs.VAR_INT, Room3State::phaseTick, ByteBufCodecs.VAR_INT, Room3State::timeLeft,
				Room3State::new);
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/**
	 * Комната 4 (7б): экран щитка. sector — 0..2, values — сила тока 5 рубильников, mask — какие включены,
	 * zoneMin..zoneMax — зелёная зона, result: 0 — открыть/обновить, 1 — короткое замыкание, 2 — ток подан.
	 */
	public record Room4Panel(int sector, java.util.List<Integer> values, int mask, int zoneMin, int zoneMax, int result) implements CustomPacketPayload {
		public static final Type<Room4Panel> TYPE = new Type<>(VadimNaTrone.id("room4_panel"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Room4Panel> CODEC = StreamCodec.composite(
				ByteBufCodecs.VAR_INT, Room4Panel::sector, ByteBufCodecs.VAR_INT.apply(ByteBufCodecs.list(8)), Room4Panel::values,
				ByteBufCodecs.VAR_INT, Room4Panel::mask, ByteBufCodecs.VAR_INT, Room4Panel::zoneMin, ByteBufCodecs.VAR_INT, Room4Panel::zoneMax,
				ByteBufCodecs.VAR_INT, Room4Panel::result, Room4Panel::new);
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/** Комната 4 (7б), клиент → сервер: рубильники щитка (mask) и «ПОДАТЬ ТОК» (supply). */
	public record Room4PanelAct(int sector, int mask, boolean supply) implements CustomPacketPayload {
		public static final Type<Room4PanelAct> TYPE = new Type<>(VadimNaTrone.id("room4_panel_act"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Room4PanelAct> CODEC = StreamCodec.composite(
				ByteBufCodecs.VAR_INT, Room4PanelAct::sector, ByteBufCodecs.VAR_INT, Room4PanelAct::mask, ByteBufCodecs.BOOL, Room4PanelAct::supply, Room4PanelAct::new);
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/** Комната 4: эффект на экране игрока. kind 1 — скример улыбаки. */
	public record Room4Fx(int kind) implements CustomPacketPayload {
		public static final Type<Room4Fx> TYPE = new Type<>(VadimNaTrone.id("room4_fx"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Room4Fx> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT, Room4Fx::kind, Room4Fx::new);
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/** Комната 4 (7в): всплывашка цифры связисту — index 1..3 («ПЕРВАЯ/ВТОРАЯ/ТРЕТЬЯ ЦИФРА»), digit 0..9. */
	public record Room4Digit(int index, int digit) implements CustomPacketPayload {
		public static final Type<Room4Digit> TYPE = new Type<>(VadimNaTrone.id("room4_digit"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Room4Digit> CODEC = StreamCodec.composite(
				ByteBufCodecs.VAR_INT, Room4Digit::index, ByteBufCodecs.VAR_INT, Room4Digit::digit, Room4Digit::new);
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/** Комната 4 (7в): панель кода выхода — result: 0 открыть, 1 неверный код, 2 открыто. */
	public record Room4Keypad(int result) implements CustomPacketPayload {
		public static final Type<Room4Keypad> TYPE = new Type<>(VadimNaTrone.id("room4_keypad"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Room4Keypad> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT, Room4Keypad::result, Room4Keypad::new);
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/** Комната 4 (7в), клиент → сервер: введённый на панели выхода 3-значный код. */
	public record Room4KeypadAct(String code) implements CustomPacketPayload {
		public static final Type<Room4KeypadAct> TYPE = new Type<>(VadimNaTrone.id("room4_keypad_act"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Room4KeypadAct> CODEC = StreamCodec.composite(ByteBufCodecs.stringUtf8(8), Room4KeypadAct::code, Room4KeypadAct::new);
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/** Комната 4 (7г), клиент → сервер: включён ли ночной режим камеры оператора. */
	public record Room4CamState(boolean night) implements CustomPacketPayload {
		public static final Type<Room4CamState> TYPE = new Type<>(VadimNaTrone.id("room4_cam_state"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Room4CamState> CODEC = StreamCodec.composite(ByteBufCodecs.BOOL, Room4CamState::night, Room4CamState::new);
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/** Комната 4 (7г), сервер → клиент: заряд батареи камеры оператора (0..100). */
	public record Room4Battery(int battery) implements CustomPacketPayload {
		public static final Type<Room4Battery> TYPE = new Type<>(VadimNaTrone.id("room4_battery"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Room4Battery> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT, Room4Battery::battery, Room4Battery::new);
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/**
	 * Комната 4 (7д), сервер → клиент: состояние разлучника, лифта, призраков и ножа.
	 * glitch — сбой VHS 0..1; liftPhase — 0 нет, 1 поездка (тряска), 2 затемнение;
	 * liftIn/liftTotal — сколько зашло в лифт; ghost — ты сейчас призрак; showKnife — показать эмблему ножа (1 раз);
	 * banner — срочное сообщение (например, «Friend умер» или «Friend возрождён»).
	 */
	public record Room4FinalState(float glitch, int liftPhase, int liftIn, int liftTotal, boolean ghost, boolean showKnife, String banner) implements CustomPacketPayload {
		public static final Type<Room4FinalState> TYPE = new Type<>(VadimNaTrone.id("room4_final_state"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Room4FinalState> CODEC = StreamCodec.composite(
				ByteBufCodecs.FLOAT, Room4FinalState::glitch,
				ByteBufCodecs.VAR_INT, Room4FinalState::liftPhase,
				ByteBufCodecs.VAR_INT, Room4FinalState::liftIn,
				ByteBufCodecs.VAR_INT, Room4FinalState::liftTotal,
				ByteBufCodecs.BOOL, Room4FinalState::ghost,
				ByteBufCodecs.BOOL, Room4FinalState::showKnife,
				ByteBufCodecs.stringUtf8(64), Room4FinalState::banner,
				Room4FinalState::new);
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/**
	 * Комната 5 «Казино Вадима», сервер → клиент: баланс игрока, общий банк, цель, активный ивент Вадима,
	 * секунды до следующего налога/ивента, флаг победы и срочный баннер.
	 */
	public record Room5State(int money, int bank, int goal, int eventId, int eventSec, int taxSec, boolean won, String banner) implements CustomPacketPayload {
		public static final Type<Room5State> TYPE = new Type<>(VadimNaTrone.id("room5_state"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Room5State> CODEC = StreamCodec.of(
				(buf, v) -> {
					buf.writeVarInt(v.money);
					buf.writeVarInt(v.bank);
					buf.writeVarInt(v.goal);
					buf.writeVarInt(v.eventId);
					buf.writeVarInt(v.eventSec);
					buf.writeVarInt(v.taxSec);
					buf.writeBoolean(v.won);
					buf.writeUtf(v.banner, 80);
				},
				buf -> new Room5State(buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
						buf.readVarInt(), buf.readVarInt(), buf.readBoolean(), buf.readUtf(80))
		);
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/** Комната 5: состояние стола Блэкджека (status: 0 выбор ставки, 1 ход игрока, 2 раунд завершён). */
	public record Room5Blackjack(int table, int bet, int money, String playerCards, int playerScore,
			String dealerCards, int dealerScore, int status, String message) implements CustomPacketPayload {
		public static final Type<Room5Blackjack> TYPE = new Type<>(VadimNaTrone.id("room5_bj"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Room5Blackjack> CODEC = StreamCodec.of(
				(buf, v) -> {
					buf.writeVarInt(v.table);
					buf.writeVarInt(v.bet);
					buf.writeVarInt(v.money);
					buf.writeUtf(v.playerCards, 64);
					buf.writeVarInt(v.playerScore);
					buf.writeUtf(v.dealerCards, 64);
					buf.writeVarInt(v.dealerScore);
					buf.writeVarInt(v.status);
					buf.writeUtf(v.message, 80);
				},
				buf -> new Room5Blackjack(buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readUtf(64),
						buf.readVarInt(), buf.readUtf(64), buf.readVarInt(), buf.readVarInt(), buf.readUtf(80))
		);
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/** Комната 5, клиент → сервер: действие за столом Блэкджека (0 ставка/раздать, 1 ещё, 2 хватит, 3 удвоить, 4 выйти). */
	public record Room5BlackjackAct(int table, int action, int bet) implements CustomPacketPayload {
		public static final Type<Room5BlackjackAct> TYPE = new Type<>(VadimNaTrone.id("room5_bj_act"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Room5BlackjackAct> CODEC = StreamCodec.composite(
				ByteBufCodecs.VAR_INT, Room5BlackjackAct::table,
				ByteBufCodecs.VAR_INT, Room5BlackjackAct::action,
				ByteBufCodecs.VAR_INT, Room5BlackjackAct::bet,
				Room5BlackjackAct::new);
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/** Комната 5: состояние Краш-Ракеты «Вадим-Икс» для игрового экрана в стиле MineVegas + Lucky Jet. */
	public record Room5CrashState(boolean open, int phase, int phaseTick, double mult, double crashAt,
			int yourChips, int yourBet, boolean yourCashed, double yourCashMult, int yourWinChips,
			String betsText, String historyText) implements CustomPacketPayload {
		public static final Type<Room5CrashState> TYPE = new Type<>(VadimNaTrone.id("room5_crash"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Room5CrashState> CODEC = StreamCodec.of(
				(buf, v) -> {
					buf.writeBoolean(v.open);
					buf.writeVarInt(v.phase);
					buf.writeVarInt(v.phaseTick);
					buf.writeDouble(v.mult);
					buf.writeDouble(v.crashAt);
					buf.writeVarInt(v.yourChips);
					buf.writeVarInt(v.yourBet);
					buf.writeBoolean(v.yourCashed);
					buf.writeDouble(v.yourCashMult);
					buf.writeVarInt(v.yourWinChips);
					buf.writeUtf(v.betsText, 512);
					buf.writeUtf(v.historyText, 128);
				},
				buf -> new Room5CrashState(buf.readBoolean(), buf.readVarInt(), buf.readVarInt(),
						buf.readDouble(), buf.readDouble(), buf.readVarInt(), buf.readVarInt(),
						buf.readBoolean(), buf.readDouble(), buf.readVarInt(),
						buf.readUtf(512), buf.readUtf(128))
		);
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/** Комната 5, клиент → сервер: действие на экране Краш-Ракеты (0 поставить amount фишек, 1 стоп/забрать, 2 закрыть экран). */
	public record Room5CrashAct(int action, int amount) implements CustomPacketPayload {
		public static final Type<Room5CrashAct> TYPE = new Type<>(VadimNaTrone.id("room5_crash_act"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Room5CrashAct> CODEC = StreamCodec.composite(
				ByteBufCodecs.VAR_INT, Room5CrashAct::action,
				ByteBufCodecs.VAR_INT, Room5CrashAct::amount,
				Room5CrashAct::new);
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/**
	 * Комната 6 «Клуб ТРОН» + Финал, сервер → клиент:
	 * phase: 0 IDLE, 1 INTRO, 2 BATTLE, 3 BETRAYAL (дверь «Выйдет только один»), 4 PRESS (сжимаются стены),
	 *        5 MORAL («Нельзя предавать друзей»), 6 CREDITS (атмосферные титры).
	 */
	public record Room6State(int phase, int phaseTick, int aliveCount, boolean hasKnife,
			int betrayedTicks, float pressProgress, String traitorName, String statsSummary, String banner) implements CustomPacketPayload {
		public static final Type<Room6State> TYPE = new Type<>(VadimNaTrone.id("room6_state"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Room6State> CODEC = StreamCodec.of(
				(buf, v) -> {
					buf.writeVarInt(v.phase);
					buf.writeVarInt(v.phaseTick);
					buf.writeVarInt(v.aliveCount);
					buf.writeBoolean(v.hasKnife);
					buf.writeVarInt(v.betrayedTicks);
					buf.writeFloat(v.pressProgress);
					buf.writeUtf(v.traitorName, 48);
					buf.writeUtf(v.statsSummary, 512);
					buf.writeUtf(v.banner, 96);
				},
				buf -> new Room6State(buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readBoolean(),
						buf.readVarInt(), buf.readFloat(), buf.readUtf(48), buf.readUtf(512), buf.readUtf(96))
		);
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/** Комната 6, клиент → сервер: действие из титров (1 = вернуться в бар «Трон»). */
	public record Room6Act(int action) implements CustomPacketPayload {
		public static final Type<Room6Act> TYPE = new Type<>(VadimNaTrone.id("room6_act"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Room6Act> CODEC = StreamCodec.composite(
				ByteBufCodecs.VAR_INT, Room6Act::action, Room6Act::new);
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/** Комната 6, сервер → клиент: открыть экран настройки и проверки микрофона (по /vadim mic). */
	public record Room6OpenMic() implements CustomPacketPayload {
		public static final Type<Room6OpenMic> TYPE = new Type<>(VadimNaTrone.id("room6_open_mic"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Room6OpenMic> CODEC = StreamCodec.unit(new Room6OpenMic());
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/** Комната 6 (9в): синхронизация рэп-баттла 2–3 MC vs Вадим (5 раундов, смена битов, ShowHud + Vosk). */
	public record Room6BattleState(int subPhase, int roundNum, int maxRounds, int teamPts, int vadimPts,
			String beatId, double roundBeat, int subTick, int subDuration, int turnIndex, String activeMcName, boolean yourTurn,
			String rosterText, String vadimVerseText, String allRhymesText, String gradesText, float teamAcc,
			int verdictWinner, String verdictMvp, String verdictWorst, String verdictComment,
			boolean judgeOnline) implements CustomPacketPayload {
		public static final Type<Room6BattleState> TYPE = new Type<>(VadimNaTrone.id("room6_battle"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Room6BattleState> CODEC = StreamCodec.of(
				(buf, v) -> {
					buf.writeVarInt(v.subPhase);
					buf.writeVarInt(v.roundNum);
					buf.writeVarInt(v.maxRounds);
					buf.writeVarInt(v.teamPts);
					buf.writeVarInt(v.vadimPts);
					buf.writeUtf(v.beatId, 16);
					buf.writeDouble(v.roundBeat);
					buf.writeVarInt(v.subTick);
					buf.writeVarInt(v.subDuration);
					buf.writeVarInt(v.turnIndex);
					buf.writeUtf(v.activeMcName, 48);
					buf.writeBoolean(v.yourTurn);
					buf.writeUtf(v.rosterText, 192);
					buf.writeUtf(v.vadimVerseText, 640);
					buf.writeUtf(v.allRhymesText, 384);
					buf.writeUtf(v.gradesText, 128);
					buf.writeFloat(v.teamAcc);
					buf.writeVarInt(v.verdictWinner);
					buf.writeUtf(v.verdictMvp, 48);
					buf.writeUtf(v.verdictWorst, 48);
					buf.writeUtf(v.verdictComment, 768);
					buf.writeBoolean(v.judgeOnline);
				},
				buf -> new Room6BattleState(
						buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
						buf.readUtf(16), buf.readDouble(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
						buf.readUtf(48), buf.readBoolean(),
						buf.readUtf(192), buf.readUtf(640), buf.readUtf(384), buf.readUtf(128), buf.readFloat(),
						buf.readVarInt(), buf.readUtf(48), buf.readUtf(48), buf.readUtf(768), buf.readBoolean())
		);
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/** Комната 6 (9в), клиент → сервер: мгновенная оценка строки от локального Vosk / ритма (1 МИМО, 2 ПРОХЛАДНО, 3 ХОЛОДНО, 4 COLD). */
	public record Room6LineGrade(int roundNum, int turnIndex, int lineIdx, int grade, String heardWord) implements CustomPacketPayload {
		public static final Type<Room6LineGrade> TYPE = new Type<>(VadimNaTrone.id("room6_line_grade"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Room6LineGrade> CODEC = StreamCodec.of(
				(buf, v) -> {
					buf.writeVarInt(v.roundNum);
					buf.writeVarInt(v.turnIndex);
					buf.writeVarInt(v.lineIdx);
					buf.writeVarInt(v.grade);
					buf.writeUtf(v.heardWord, 48);
				},
				buf -> new Room6LineGrade(buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readUtf(48))
		);
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/** Комната 6 (9в), клиент → сервер: клиент сообщает, настроен ли у него ключ ИИ-судьи. */
	public record Room6JudgeReady(boolean ready, String provider) implements CustomPacketPayload {
		public static final Type<Room6JudgeReady> TYPE = new Type<>(VadimNaTrone.id("room6_judge_ready"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Room6JudgeReady> CODEC = StreamCodec.composite(
				ByteBufCodecs.BOOL, Room6JudgeReady::ready,
				ByteBufCodecs.stringUtf8(32), Room6JudgeReady::provider,
				Room6JudgeReady::new);
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/** Комната 6 (9в), клиент → сервер: чанк записи голоса MC (16 kHz IMA-ADPCM, до 16 КБ + локальная расшифровка Vosk в чанке 0). */
	public record Room6AudioChunk(int roundNum, int turnIndex, int chunkIdx, int totalChunks,
			float speechRatio, float rhythmScore, String transcript, byte[] data) implements CustomPacketPayload {
		public static final Type<Room6AudioChunk> TYPE = new Type<>(VadimNaTrone.id("room6_audio_chunk"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Room6AudioChunk> CODEC = StreamCodec.of(
				(buf, v) -> {
					buf.writeVarInt(v.roundNum);
					buf.writeVarInt(v.turnIndex);
					buf.writeVarInt(v.chunkIdx);
					buf.writeVarInt(v.totalChunks);
					buf.writeFloat(v.speechRatio);
					buf.writeFloat(v.rhythmScore);
					buf.writeUtf(v.transcript == null ? "" : v.transcript, 512);
					buf.writeByteArray(v.data);
				},
				buf -> new Room6AudioChunk(buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
						buf.readFloat(), buf.readFloat(), buf.readUtf(512), buf.readByteArray(20480))
		);
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/** Комната 6 (9в), сервер → клиент-судья: пересылка чанка аудио и расшифровки каждого MC клиенту с ключом! */
	public record Room6JudgeRelay(int roundNum, int playerIdx, int totalPlayers, String playerName,
			String rhymes, String vadimVerse, float speechRatio, float rhythmScore, String transcript,
			int chunkIdx, int totalChunks, byte[] data) implements CustomPacketPayload {
		public static final Type<Room6JudgeRelay> TYPE = new Type<>(VadimNaTrone.id("room6_judge_relay"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Room6JudgeRelay> CODEC = StreamCodec.of(
				(buf, v) -> {
					buf.writeVarInt(v.roundNum);
					buf.writeVarInt(v.playerIdx);
					buf.writeVarInt(v.totalPlayers);
					buf.writeUtf(v.playerName, 48);
					buf.writeUtf(v.rhymes, 128);
					buf.writeUtf(v.vadimVerse, 384);
					buf.writeFloat(v.speechRatio);
					buf.writeFloat(v.rhythmScore);
					buf.writeUtf(v.transcript == null ? "" : v.transcript, 512);
					buf.writeVarInt(v.chunkIdx);
					buf.writeVarInt(v.totalChunks);
					buf.writeByteArray(v.data);
				},
				buf -> new Room6JudgeRelay(buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
						buf.readUtf(48), buf.readUtf(128), buf.readUtf(384),
						buf.readFloat(), buf.readFloat(), buf.readUtf(512),
						buf.readVarInt(), buf.readVarInt(), buf.readByteArray(20480))
		);
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}

	/** Комната 6 (9в), клиент-судья → сервер: готовый вердикт ИИ-судьи по раунду. */
	public record Room6JudgeVerdict(int roundNum, boolean ok, boolean teamWon, int teamScore, int vadimScore,
			String mvpName, String worstName, String comment, String roast, String error) implements CustomPacketPayload {
		public static final Type<Room6JudgeVerdict> TYPE = new Type<>(VadimNaTrone.id("room6_judge_verdict"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Room6JudgeVerdict> CODEC = StreamCodec.of(
				(buf, v) -> {
					buf.writeVarInt(v.roundNum);
					buf.writeBoolean(v.ok);
					buf.writeBoolean(v.teamWon);
					buf.writeVarInt(v.teamScore);
					buf.writeVarInt(v.vadimScore);
					buf.writeUtf(v.mvpName, 48);
					buf.writeUtf(v.worstName, 48);
					buf.writeUtf(v.comment, 260);
					buf.writeUtf(v.roast, 260);
					buf.writeUtf(v.error, 128);
				},
				buf -> new Room6JudgeVerdict(buf.readVarInt(), buf.readBoolean(), buf.readBoolean(),
						buf.readVarInt(), buf.readVarInt(), buf.readUtf(48), buf.readUtf(48),
						buf.readUtf(260), buf.readUtf(260), buf.readUtf(128))
		);
		@Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
	}
}
