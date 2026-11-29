package ru.vadim.world;

import com.mojang.math.Transformation;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Brightness;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import ru.vadim.VadimNaTrone;
import ru.vadim.block.Room5Blocks;
import ru.vadim.net.HubPayloads;
import ru.vadim.sound.ModSounds;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * 4 игры Комнаты 5 «Казино Вадима»:
 *  1. Слот-машины «777 Вадим» (4 автомата на западе, 3D-барабаны, «горячий автомат ×2», Череп Вадима).
 *  2. Блэкджек «21» (2 стола на востоке + кооп-шулерство: друг за спиной дилера видит его закрытую карту!).
 *  3. Колесо Фортуны (огромное 3D-колесо на юго-западе, вращается на весь зал с трещоткой, 8 секторов).
 *  4. Гонки уточек «DUCK RACE» (юго-восток, 4 цветные дорожки, живые плывущие утки, одна случайно чуть быстрее, ×3.5 / ×5!).
 */
public final class Room5Games {
	private static final String SLOT_PREFIX = "vadim_r5_slot_";
	private static final String BJ_PREFIX = "vadim_r5_bj_";
	private static final String WHEEL_TAG = "vadim_r5_wheel_btn";
	private static final String DUCK_PREFIX = "vadim_r5_duck_";

	// --- 1. СЛОТ-МАШИНЫ (4 шт. вдоль западной стены) ---
	private static final int[] SLOT_Z = {-10, -4, 4, 10};
	private static final int SLOT_X = Room5.X0 + 3;
	private static final SlotMachine[] slots = new SlotMachine[4];
	private static int hotSlot = 0;
	private static long nextHotSwap = 0L;

	// --- 2. БЛЭКДЖЕК (2 стола вдоль восточной стены) ---
	private static final int[] BJ_Z = {-8, 8};
	private static final int BJ_X = Room5.X1 - 5;
	private static final BjSession[] bjTables = new BjSession[2];
	private static final Display.TextDisplay[] bjPeekDisplays = new Display.TextDisplay[2];

	// --- 3. КОЛЕСО ФОРТУНЫ (юго-запад) ---
	private static final double WHEEL_X = Room5.X0 + 10.5, WHEEL_Y = Room5.FLOOR + 4.4, WHEEL_Z = Room5.Z1 - 4.5;
	private static Display.ItemDisplay wheelDisc;
	private static Display.TextDisplay wheelInfo;
	private static float wheelAngle = 0f;
	private static float wheelVel = 0f;
	private static boolean wheelSpinning = false;
	private static UUID wheelSpinner;
	private static int lastSectorTick = -1;

	// --- 4. ГОНКИ УТОЧЕК (юго-восток, бегут справа налево: от X1-3 к CX+7) ---
	private static final int DUCK_X_START = Room5.X1 - 3;
	private static final int DUCK_X_FINISH = Room5.CX + 7;
	private static final int DUCK_Z0 = Room5.Z1 - 9; // 4 дорожки: DUCK_Z0 + 0, +2, +4, +6 (шаг 1 или 2 -> делаем шаг 1: z=13,14,15,16)
	private static final String[] DUCK_NAMES = {"Красная #1", "Жёлтая #2", "Зелёная #3", "Синяя #4"};
	private static final ChatFormatting[] DUCK_COLORS = {ChatFormatting.RED, ChatFormatting.YELLOW, ChatFormatting.GREEN, ChatFormatting.AQUA};
	private static final Display.ItemDisplay[] duckEnts = new Display.ItemDisplay[4];
	private static Display.TextDisplay duckBoard;
	private static int duckPhase = 0; // 0 ожидание ставок, 1 отсчёт 8 с, 2 гонка!, 3 финиш-пауза
	private static int duckTimer = 0;
	private static int duckFavored = 0;
	private static final double[] duckPos = new double[4]; // 0.0 (старт) .. 1.0 (финиш)
	private static final Map<UUID, int[]> duckBets = new HashMap<>(); // player -> int[4] ставки на каждую утку

	private Room5Games() {}

	// ======================================================================= постройка конструкций игр

	static void buildStructures(ServerLevel l) {
		BlockState gold = Blocks.GOLD_BLOCK.defaultBlockState();
		BlockState neonG = Room5Blocks.NEON_GOLD.defaultBlockState();
		BlockState neonP = Room5Blocks.NEON_PURPLE.defaultBlockState();
		BlockState purp = Blocks.PURPLE_CONCRETE.defaultBlockState();
		BlockState black = Blocks.BLACK_CONCRETE.defaultBlockState();
		BlockState darkOak = Blocks.DARK_OAK_PLANKS.defaultBlockState();
		BlockState felt = Room5Blocks.FELT.defaultBlockState();

		// 1. 4 Слот-машины (лицом на восток +X)
		for (int i = 0; i < 4; i++) {
			int sz = SLOT_Z[i];
			for (int dz = -1; dz <= 1; dz++) {
				set(l, SLOT_X - 1, Room5.FLOOR + 1, sz + dz, purp);
				set(l, SLOT_X - 1, Room5.FLOOR + 2, sz + dz, black);
				set(l, SLOT_X - 1, Room5.FLOOR + 3, sz + dz, purp);
				set(l, SLOT_X - 1, Room5.FLOOR + 4, sz + dz, dz == 0 ? neonG : gold);
				set(l, SLOT_X, Room5.FLOOR + 1, sz + dz, dz == 0 ? gold : darkOak);
			}
			// Рычаг сбоку автомата
			set(l, SLOT_X, Room5.FLOOR + 2, sz + 2, Blocks.LEVER.defaultBlockState()
					.setValue(LeverBlock.FACE, AttachFace.WALL).setValue(LeverBlock.FACING, Direction.SOUTH));
		}

		// 2. 2 Стола Блэкджека (зелёное сукно, дилер с восточной стороны x=BJ_X+2, игроки подходят с запада x=BJ_X-2)
		for (int i = 0; i < 2; i++) {
			int bz = BJ_Z[i];
			for (int dx = -1; dx <= 1; dx++) {
				for (int dz = -2; dz <= 2; dz++) {
					set(l, BJ_X + dx, Room5.FLOOR + 1, bz + dz, (dx == 0 && Math.abs(dz) <= 1) ? felt : darkOak);
				}
			}
			// Стулья для игроков с западной стороны стола
			for (int dz : new int[]{-1, 0, 1}) {
				set(l, BJ_X - 2, Room5.FLOOR + 1, bz + dz, Blocks.DARK_OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.EAST));
			}
			// Лампа над столом
			set(l, BJ_X, Room5.FLOOR + 5, bz, Blocks.IRON_CHAIN.defaultBlockState());
			set(l, BJ_X, Room5.FLOOR + 4, bz, Blocks.LANTERN.defaultBlockState().setValue(LanternBlock.HANGING, true));
		}

		// 3. Сцена Колеса Фортуны (юго-запад, x = X0+7..X0+13, z = Z1-6..Z1-2)
		int wx = (int) Math.floor(WHEEL_X), wz = (int) Math.floor(WHEEL_Z);
		for (int dx = -3; dx <= 3; dx++) for (int dz = -2; dz <= 2; dz++) {
			set(l, wx + dx, Room5.FLOOR + 1, wz + dz, (Math.abs(dx) == 3 || Math.abs(dz) == 2) ? gold : purp);
		}
		// Подставка сзади колеса
		for (int y = Room5.FLOOR + 2; y <= Room5.FLOOR + 6; y++) {
			set(l, wx, y, wz + 1, gold);
			set(l, wx - 2, y, wz + 1, neonP);
			set(l, wx + 2, y, wz + 1, neonP);
		}
		// Золотой треугольник-указатель сверху колеса
		set(l, wx, Room5.FLOOR + 7, wz, neonG);
		// Тумба-кнопка запуска перед колесом
		set(l, wx, Room5.FLOOR + 2, wz - 3, gold);
		set(l, wx, Room5.FLOOR + 3, wz - 3, neonG);

		// 4. Арена «DUCK RACE» (юго-восток, x = DUCK_X_FINISH..DUCK_X_START, z = DUCK_Z0..DUCK_Z0+5)
		BlockState[] lanes = {
				Blocks.RED_CONCRETE.defaultBlockState(),
				Blocks.YELLOW_CONCRETE.defaultBlockState(),
				Blocks.LIME_CONCRETE.defaultBlockState(),
				Blocks.LIGHT_BLUE_CONCRETE.defaultBlockState()
		};
		for (int x = DUCK_X_FINISH - 1; x <= DUCK_X_START + 1; x++) {
			for (int dz = -1; dz <= 4; dz++) {
				int z = DUCK_Z0 + dz;
				boolean frame = x == DUCK_X_FINISH - 1 || x == DUCK_X_START + 1 || dz == -1 || dz == 4;
				set(l, x, Room5.FLOOR + 1, z, frame ? darkOak : lanes[dz]);
				if (frame && (x == DUCK_X_FINISH - 1 || x == DUCK_X_START + 1) && (dz == -1 || dz == 4)) {
					set(l, x, Room5.FLOOR + 2, z, gold);
					set(l, x, Room5.FLOOR + 3, z, gold);
				}
			}
		}
		// Шахматная арка финиша на x = DUCK_X_FINISH
		for (int dz = -1; dz <= 4; dz++) {
			set(l, DUCK_X_FINISH, Room5.FLOOR + 4, DUCK_Z0 + dz, (dz & 1) == 0 ? Blocks.WHITE_CONCRETE.defaultBlockState() : black);
		}
		set(l, DUCK_X_FINISH, Room5.FLOOR + 2, DUCK_Z0 - 1, gold);
		set(l, DUCK_X_FINISH, Room5.FLOOR + 3, DUCK_Z0 - 1, gold);
		set(l, DUCK_X_FINISH, Room5.FLOOR + 2, DUCK_Z0 + 4, gold);
		set(l, DUCK_X_FINISH, Room5.FLOOR + 3, DUCK_Z0 + 4, gold);

		// 4 цветные кнопки ставок вдоль переднего (северного) края арены (z = DUCK_Z0 - 2)
		int[] btnX = {DUCK_X_FINISH + 1, DUCK_X_FINISH + 4, DUCK_X_FINISH + 7, DUCK_X_FINISH + 10};
		for (int i = 0; i < 4; i++) {
			set(l, btnX[i], Room5.FLOOR + 1, DUCK_Z0 - 2, lanes[i]);
			set(l, btnX[i], Room5.FLOOR + 2, DUCK_Z0 - 2, gold);
		}
	}

	static void spawnEntities(ServerLevel l) {
		// 1. Слот-машины: 3 барабана + кнопка + подпись
		for (int i = 0; i < 4; i++) {
			SlotMachine sm = new SlotMachine(i, SLOT_Z[i]);
			slots[i] = sm;
			for (int r = 0; r < 3; r++) {
				Display.ItemDisplay d = EntityType.ITEM_DISPLAY.create(l, EntitySpawnReason.TRIGGERED);
				if (d != null) {
					d.setItemStack(slotIcon(r));
					d.setItemTransform(ItemDisplayContext.NONE);
					d.setBrightnessOverride(Brightness.FULL_BRIGHT);
					d.setPos(SLOT_X - 0.42, Room5.FLOOR + 2.55, SLOT_Z[i] - 0.72 + r * 0.72);
					// Смотрят на восток (+X) -> rotateY(-90°) для item/generated (лицо -Z)
					d.setTransformation(new Transformation(null, new Quaternionf().rotateY((float) Math.toRadians(-90)), new Vector3f(0.68f), null));
					d.addTag(Room5.TAG);
					Room5.live.add(d);
					l.addFreshEntity(d);
					sm.reels[r] = d;
				}
			}
			sm.label = Room5.spawnText(l, SLOT_X + 0.1, Room5.FLOOR + 4.9, SLOT_Z[i] + 0.5, 0.75f, Display.BillboardConstraints.VERTICAL);
			updateSlotLabel(sm);
			Room5.spawnButton(l, SLOT_PREFIX + i, SLOT_X + 0.2, Room5.FLOOR + 1.0, SLOT_Z[i] + 0.5, 1.6f, 2.8f);
		}

		// 2. Столы Блэкджека: крупье-манекен + кнопка стола + скрытая подсказка за спиной крупье
		for (int i = 0; i < 2; i++) {
			bjTables[i] = null;
			ArmorStand dealer = EntityType.ARMOR_STAND.create(l, EntitySpawnReason.TRIGGERED);
			if (dealer != null) {
				dealer.setPos(BJ_X + 2.1, Room5.FLOOR + 1, BJ_Z[i] + 0.5);
				dealer.setYRot(90f); // смотрит на запад (к игрокам)
				dealer.setInvulnerable(true);
				dealer.setNoGravity(true);
				dealer.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.GOLDEN_HELMET));
				dealer.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
				dealer.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.NETHERITE_LEGGINGS));
				dealer.addTag(Room5.TAG);
				Room5.live.add(dealer);
				l.addFreshEntity(dealer);
			}
			Room5.spawnLabel(l, BJ_X + 0.5, Room5.FLOOR + 3.1, BJ_Z[i] + 0.5,
					Component.literal("🃏 БЛЭКДЖЕК «21»\n").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
							.append(Component.literal("ПКМ — сесть за стол ($100–$500)").withStyle(ChatFormatting.GRAY)));
			Room5.spawnButton(l, BJ_PREFIX + i, BJ_X + 0.5, Room5.FLOOR + 1.0, BJ_Z[i] + 0.5, 2.4f, 1.8f);

			// Секретный дисплей ЗА СПИНОЙ крупье (лицом к восточной стене — видит только друг, зашедший за спину!)
			Display.TextDisplay peek = Room5.spawnText(l, BJ_X + 2.85, Room5.FLOOR + 2.25, BJ_Z[i] + 0.5, 0.7f, Display.BillboardConstraints.FIXED);
			if (peek != null) {
				peek.setYRot(-90f); // текст виден тем, кто стоит ЗА дилером (с восточной стороны, x > BJ_X + 2.85)
				peek.setText(Component.empty());
				bjPeekDisplays[i] = peek;
			}
		}

		// 3. Огромное 3D Колесо Фортуны (4.6×4.6 блока, лицом на север -Z)
		wheelDisc = EntityType.ITEM_DISPLAY.create(l, EntitySpawnReason.TRIGGERED);
		if (wheelDisc != null) {
			ItemStack wst = new ItemStack(Items.PAPER);
			wst.set(DataComponents.ITEM_MODEL, VadimNaTrone.id("room5_wheel"));
			wheelDisc.setItemStack(wst);
			wheelDisc.setItemTransform(ItemDisplayContext.NONE);
			wheelDisc.setBrightnessOverride(Brightness.FULL_BRIGHT);
			wheelDisc.setViewRange(3.0f);
			wheelDisc.setPos(WHEEL_X, WHEEL_Y, WHEEL_Z);
			wheelDisc.setTransformation(new Transformation(null, new Quaternionf(), new Vector3f(4.6f), null));
			wheelDisc.addTag(Room5.TAG);
			Room5.live.add(wheelDisc);
			l.addFreshEntity(wheelDisc);
		}
		wheelInfo = Room5.spawnText(l, WHEEL_X, Room5.FLOOR + 3.7, WHEEL_Z - 3.0, 0.78f, Display.BillboardConstraints.VERTICAL);
		updateWheelLabel("🎡 КОЛЕСО ФОРТУНЫ\nПКМ: крутить за $500 (до ×5!)");
		Room5.spawnButton(l, WHEEL_TAG, WHEEL_X, Room5.FLOOR + 1.5, WHEEL_Z - 3.0, 1.6f, 2.2f);

		// 4. Гонки уточек (4 утки + 4 кнопки ставок + табло гонки)
		int[] btnX = {DUCK_X_FINISH + 1, DUCK_X_FINISH + 4, DUCK_X_FINISH + 7, DUCK_X_FINISH + 10};
		for (int i = 0; i < 4; i++) {
			duckPos[i] = 0.0;
			Display.ItemDisplay d = EntityType.ITEM_DISPLAY.create(l, EntitySpawnReason.TRIGGERED);
			if (d != null) {
				ItemStack dst = new ItemStack(Items.PAPER);
				dst.set(DataComponents.ITEM_MODEL, VadimNaTrone.id("room5_duck_" + i));
				d.setItemStack(dst);
				d.setItemTransform(ItemDisplayContext.NONE);
				d.setBrightnessOverride(Brightness.FULL_BRIGHT);
				d.setPos(DUCK_X_START + 0.4, Room5.FLOOR + 2.45, DUCK_Z0 + i + 0.5);
				// Утки на спрайте смотрят влево (-X), лицом к зрителю с севера (-Z) -> идеально без поворота!
				d.setTransformation(new Transformation(null, null, new Vector3f(0.95f), null));
				d.addTag(Room5.TAG);
				Room5.live.add(d);
				l.addFreshEntity(d);
				duckEnts[i] = d;
			}
			Room5.spawnButton(l, DUCK_PREFIX + i, btnX[i] + 0.5, Room5.FLOOR + 1.0, DUCK_Z0 - 1.5, 1.2f, 2.0f);
			Room5.spawnLabel(l, btnX[i] + 0.5, Room5.FLOOR + 3.1, DUCK_Z0 - 1.5,
					Component.literal("🦆 " + DUCK_NAMES[i] + "\n").withStyle(DUCK_COLORS[i], ChatFormatting.BOLD)
							.append(Component.literal("ПКМ $100 · Shift $300").withStyle(ChatFormatting.GRAY)));
		}
		duckBoard = Room5.spawnText(l, (DUCK_X_FINISH + DUCK_X_START) * 0.5 + 0.5, Room5.FLOOR + 5.2, DUCK_Z0 + 1.5, 1.05f, Display.BillboardConstraints.VERTICAL);
		updateDuckBoard("🦆 DUCK RACE · ГОНКИ УТОЧЕК\nСделай ставку на любую утку! Выигрыш ×3.5");
	}

	private static ItemStack slotIcon(int sym) {
		ItemStack st = new ItemStack(Items.PAPER);
		st.set(DataComponents.ITEM_MODEL, VadimNaTrone.id("room5_slot_" + Math.floorMod(sym, 6)));
		return st;
	}

	private static void set(ServerLevel l, int x, int y, int z, BlockState st) {
		l.setBlock(new BlockPos(x, y, z), st, Block.UPDATE_CLIENTS);
	}

	// ======================================================================= регистрация и интеракции

	public static void register() {
		ServerPlayNetworking.registerGlobalReceiver(HubPayloads.Room5BlackjackAct.TYPE,
				(p, ctx) -> ctx.server().execute(() -> handleBjAct(ctx.player(), p)));
	}

	static boolean onInteract(ServerLevel l, ServerPlayer p, Entity ent) {
		for (String tag : ent.getTags()) {
			if (tag.startsWith(SLOT_PREFIX)) {
				int idx = Integer.parseInt(tag.substring(SLOT_PREFIX.length()));
				startSlot(l, p, idx);
				return true;
			}
			if (tag.startsWith(BJ_PREFIX)) {
				int idx = Integer.parseInt(tag.substring(BJ_PREFIX.length()));
				openBlackjack(l, p, idx);
				return true;
			}
			if (tag.equals(WHEEL_TAG)) {
				startWheel(l, p);
				return true;
			}
			if (tag.startsWith(DUCK_PREFIX)) {
				int lane = Integer.parseInt(tag.substring(DUCK_PREFIX.length()));
				betDuck(l, p, lane);
				return true;
			}
		}
		return false;
	}

	// ======================================================================= 1. СЛОТ-МАШИНЫ

	private static final class SlotMachine {
		final int id, z;
		final Display.ItemDisplay[] reels = new Display.ItemDisplay[3];
		Display.TextDisplay label;
		boolean spinning;
		int spinTick;
		int[] target = new int[3];
		UUID player;
		SlotMachine(int id, int z) { this.id = id; this.z = z; }
	}

	private static void startSlot(ServerLevel l, ServerPlayer p, int idx) {
		if (idx < 0 || idx >= slots.length || slots[idx] == null) return;
		SlotMachine sm = slots[idx];
		if (sm.spinning) {
			p.displayClientMessage(Component.literal("Барабаны ещё крутятся!").withStyle(ChatFormatting.YELLOW), true);
			return;
		}
		if (!Room5.spendMoney(l.getServer(), p.getUUID(), 100)) {
			p.displayClientMessage(Component.literal("Нужно $100! Возьми «Кредит кровью» в центре зала.").withStyle(ChatFormatting.RED), true);
			return;
		}
		sm.spinning = true;
		sm.spinTick = 0;
		sm.player = p.getUUID();
		Random r = new Random();
		boolean lucky = Room5.hasLuck(p.getUUID(), l.getServer()) || idx == hotSlot;
		for (int k = 0; k < 3; k++) sm.target[k] = rollSlotSymbol(r, lucky);
		// Небольшой шанс подкрутить яркую тройку для азарта
		if (lucky && r.nextFloat() < 0.14f) {
			int sym = r.nextFloat() < 0.25f ? 0 : (1 + r.nextInt(3));
			sm.target[0] = sm.target[1] = sm.target[2] = sym;
		}
		l.playSound(null, SLOT_X, Room5.FLOOR + 2.5, sm.z + 0.5, SoundEvents.LEVER_CLICK, SoundSource.BLOCKS, 1.0f, 0.9f);
	}

	private static int rollSlotSymbol(Random r, boolean lucky) {
		int v = r.nextInt(100);
		if (v < (lucky ? 14 : 9)) return 0;      // 7
		if (v < (lucky ? 30 : 22)) return 1;     // Корона
		if (v < (lucky ? 48 : 38)) return 2;     // Алмаз
		if (v < 66) return 3;                    // Вишня
		if (v < (lucky ? 88 : 82)) return 4;     // Говно Вадима
		return 5;                                // Череп Вадима (шок!)
	}

	private static void finishSlot(ServerLevel l, SlotMachine sm) {
		sm.spinning = false;
		ServerPlayer p = sm.player == null ? null : l.getServer().getPlayerList().getPlayer(sm.player);
		int a = sm.target[0], b = sm.target[1], c = sm.target[2];
		int mult = (Room5.activeEvent() == Room5.EV_GOLD_SLOTS || sm.id == hotSlot) ? 2 : 1;
		int skulls = (a == 5 ? 1 : 0) + (b == 5 ? 1 : 0) + (c == 5 ? 1 : 0);

		if (skulls >= 2) {
			l.playSound(null, SLOT_X, Room5.FLOOR + 2.5, sm.z + 0.5, ModSounds.ZAVOD_SPARK, SoundSource.BLOCKS, 1.2f, 0.8f);
			l.sendParticles(ParticleTypes.ELECTRIC_SPARK, SLOT_X + 0.3, Room5.FLOOR + 2.5, sm.z + 0.5, 25, 0.4, 0.4, 0.4, 0.2);
			if (p != null) {
				p.displayClientMessage(Component.literal("💀 ЧЕРЕП ВАДИМА! Автомат шарахнул током (−2♥)!").withStyle(ChatFormatting.RED, ChatFormatting.BOLD), true);
				p.hurtServer(l, l.damageSources().magic(), 4.0f);
			}
			return;
		}
		int win = 0;
		if (a == b && b == c) {
			win = (a == 0 ? 2000 : a == 1 ? 1200 : a == 2 ? 800 : 450) * mult;
			l.playSound(null, SLOT_X, Room5.FLOOR + 2.5, sm.z + 0.5, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.BLOCKS, 1.0f, 1.2f);
			l.sendParticles(ParticleTypes.TOTEM_OF_UNDYING, SLOT_X + 0.5, Room5.FLOOR + 2.6, sm.z + 0.5, 35, 0.5, 0.5, 0.5, 0.2);
			if (a == 0 && p != null) Room5.notifyAll(l, "🔥 " + p.getName().getString() + " СОРВАЛ 777 ДЖЕКПОТ (+$" + win + ")! 🔥");
		} else if ((a == b && a != 5) || (b == c && b != 5) || (a == c && a != 5)) {
			win = 200 * mult;
			l.playSound(null, SLOT_X, Room5.FLOOR + 2.5, sm.z + 0.5, SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.BLOCKS, 0.9f, 1.3f);
		}
		if (p != null) {
			if (win > 0) {
				Room5.addMoney(l.getServer(), p.getUUID(), win);
				p.displayClientMessage(Component.literal("🎰 Выигрыш: +$" + win + (mult > 1 ? " (×2 БОНУС!)" : "")).withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD), true);
			} else {
				p.displayClientMessage(Component.literal("Мимо… Покрути ещё!").withStyle(ChatFormatting.GRAY), true);
			}
		}
	}

	private static void updateSlotLabel(SlotMachine sm) {
		if (sm.label == null || sm.label.isRemoved()) return;
		boolean hot = sm.id == hotSlot || Room5.activeEvent() == Room5.EV_GOLD_SLOTS;
		sm.label.setText(Component.literal(hot ? "★ ГОРЯЧИЙ СЛОТ ×2 ★\n" : "🎰 СЛОТ «777»\n")
				.withStyle(hot ? ChatFormatting.GOLD : ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD)
				.append(Component.literal("ПКМ — крутить ($100)").withStyle(ChatFormatting.GRAY)));
	}

	// ======================================================================= 2. БЛЭКДЖЕК «21» + КООП-ШУЛЕРСТВО

	private static final String[] RANKS = {"2", "3", "4", "5", "6", "7", "8", "9", "10", "J", "Q", "K", "A"};
	private static final String[] SUITS = {"♠", "♥", "♦", "♣"};

	private static final class BjSession {
		final UUID player;
		int bet;
		int status; // 0 выбор ставки, 1 ход игрока, 2 завершён
		final List<Integer> playerCards = new ArrayList<>();
		final List<Integer> dealerCards = new ArrayList<>();
		String message = "Выбери ставку и начинай!";
		BjSession(UUID player) { this.player = player; }
	}

	private static void openBlackjack(ServerLevel l, ServerPlayer p, int table) {
		if (table < 0 || table >= 2) return;
		BjSession cur = bjTables[table];
		if (cur != null && !cur.player.equals(p.getUUID()) && cur.status == 1) {
			ServerPlayer owner = l.getServer().getPlayerList().getPlayer(cur.player);
			if (owner != null && owner.distanceToSqr(BJ_X, Room5.FLOOR + 1, BJ_Z[table]) < 36) {
				p.displayClientMessage(Component.literal("За этим столом играет " + owner.getName().getString()
						+ " — зайди за спину крупье, чтобы спалить его карту!").withStyle(ChatFormatting.YELLOW), true);
				return;
			}
		}
		if (cur == null || !cur.player.equals(p.getUUID())) {
			cur = new BjSession(p.getUUID());
			bjTables[table] = cur;
		}
		sendBjState(l, p, table, cur);
	}

	private static void handleBjAct(ServerPlayer p, HubPayloads.Room5BlackjackAct act) {
		ServerLevel l = (ServerLevel) p.level();
		int t = act.table();
		if (t < 0 || t >= 2 || !Room5.in(p)) return;
		BjSession s = bjTables[t];
		if (s == null || !s.player.equals(p.getUUID())) return;

		if (act.action() == 4) { // закрыть стол
			if (s.status != 1) bjTables[t] = null;
			updateBjPeek(t);
			return;
		}
		if (act.action() == 0) { // раздать с выбранной ставкой
			int bet = Math.max(100, Math.min(500, act.bet()));
			if (!Room5.spendMoney(l.getServer(), p.getUUID(), bet)) {
				s.message = "Не хватает фишек ($" + bet + ")!";
				sendBjState(l, p, t, s);
				return;
			}
			Random r = new Random();
			s.bet = bet;
			s.playerCards.clear();
			s.dealerCards.clear();
			s.playerCards.add(r.nextInt(52));
			s.playerCards.add(r.nextInt(52));
			s.dealerCards.add(r.nextInt(52));
			s.dealerCards.add(r.nextInt(52));
			s.status = 1;
			s.message = "Твой ход! (Друг за спиной дилера видит скрытую карту)";
			l.playSound(null, BJ_X, Room5.FLOOR + 2, BJ_Z[t], SoundEvents.BOOK_PAGE_TURN, SoundSource.BLOCKS, 1.0f, 1.1f);
			if (handScore(s.playerCards) == 21) {
				finishBj(l, p, t, s, true);
				return;
			}
			updateBjPeek(t);
			sendBjState(l, p, t, s);
			return;
		}
		if (s.status != 1) return;
		Random r = new Random();
		if (act.action() == 1 || act.action() == 3) { // 1 = Ещё, 3 = Удвоить
			if (act.action() == 3) {
				if (!Room5.spendMoney(l.getServer(), p.getUUID(), s.bet)) {
					s.message = "Не хватает фишек для удвоения!";
					sendBjState(l, p, t, s);
					return;
				}
				s.bet *= 2;
			}
			s.playerCards.add(r.nextInt(52));
			l.playSound(null, BJ_X, Room5.FLOOR + 2, BJ_Z[t], SoundEvents.BOOK_PAGE_TURN, SoundSource.BLOCKS, 1.0f, 1.2f);
			int ps = handScore(s.playerCards);
			if (ps > 21) {
				s.status = 2;
				s.message = "Перебор (" + ps + ")! Ставка −$" + s.bet + " сгорела.";
				l.playSound(null, BJ_X, Room5.FLOOR + 2, BJ_Z[t], SoundEvents.NOTE_BLOCK_BASS.value(), SoundSource.BLOCKS, 0.9f, 0.5f);
				updateBjPeek(t);
				sendBjState(l, p, t, s);
				return;
			}
			if (act.action() == 3 || ps == 21) {
				finishBj(l, p, t, s, false);
				return;
			}
			sendBjState(l, p, t, s);
			return;
		}
		if (act.action() == 2) { // Хватит -> ходит дилер
			finishBj(l, p, t, s, false);
		}
	}

	private static void finishBj(ServerLevel l, ServerPlayer p, int t, BjSession s, boolean naturalBj) {
		Random r = new Random();
		while (!naturalBj && handScore(s.dealerCards) < 17) {
			s.dealerCards.add(r.nextInt(52));
		}
		int ps = handScore(s.playerCards);
		int ds = handScore(s.dealerCards);
		s.status = 2;
		if (naturalBj && ds != 21) {
			int win = (int) Math.round(s.bet * 2.5);
			Room5.addMoney(l.getServer(), p.getUUID(), win);
			s.message = "★ БЛЭКДЖЕК 21! Выигрыш +$" + win + "!";
			l.playSound(null, BJ_X, Room5.FLOOR + 2, BJ_Z[t], SoundEvents.PLAYER_LEVELUP, SoundSource.BLOCKS, 0.9f, 1.2f);
		} else if (ds > 21 || ps > ds) {
			int win = s.bet * 2;
			Room5.addMoney(l.getServer(), p.getUUID(), win);
			s.message = "ПОБЕДА (" + ps + " против " + ds + ")! +$" + win + "!";
			l.playSound(null, BJ_X, Room5.FLOOR + 2, BJ_Z[t], SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.BLOCKS, 1.0f, 1.25f);
		} else if (ps == ds) {
			Room5.addMoney(l.getServer(), p.getUUID(), s.bet);
			s.message = "Ничья (" + ps + "). Ставка $" + s.bet + " возвращена.";
			l.playSound(null, BJ_X, Room5.FLOOR + 2, BJ_Z[t], SoundEvents.NOTE_BLOCK_PLING.value(), SoundSource.BLOCKS, 0.8f, 1.0f);
		} else {
			s.message = "Дилер Вадим выиграл (" + ds + " против " + ps + ").";
			l.playSound(null, BJ_X, Room5.FLOOR + 2, BJ_Z[t], SoundEvents.NOTE_BLOCK_BASS.value(), SoundSource.BLOCKS, 0.9f, 0.55f);
		}
		updateBjPeek(t);
		sendBjState(l, p, t, s);
	}

	/** Обновляет секретную табличку ЗА СПИНОЙ крупье (кооп-шулерство: друг видит закрытую карту дилера!). */
	private static void updateBjPeek(int t) {
		Display.TextDisplay d = bjPeekDisplays[t];
		if (d == null || d.isRemoved()) return;
		BjSession s = bjTables[t];
		if (s == null || s.status != 1 || s.dealerCards.size() < 2) {
			d.setText(Component.empty());
			return;
		}
		String hidden = cardName(s.dealerCards.get(1));
		int total = handScore(s.dealerCards);
		d.setText(Component.literal("👀 ЗАКРЫТАЯ КАРТА:\n").withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD)
				.append(Component.literal(hidden + "  (у дилера " + total + ")").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD)));
	}

	private static void sendBjState(ServerLevel l, ServerPlayer p, int table, BjSession s) {
		if (!ServerPlayNetworking.canSend(p, HubPayloads.Room5Blackjack.TYPE)) return;
		String pc = formatCards(s.playerCards, false);
		String dc = formatCards(s.dealerCards, s.status == 1);
		int ps = handScore(s.playerCards);
		int ds = s.status == 1 && !s.dealerCards.isEmpty() ? cardValue(s.dealerCards.get(0)) : handScore(s.dealerCards);
		ServerPlayNetworking.send(p, new HubPayloads.Room5Blackjack(
				table, s.bet, Room5.money(l.getServer(), p.getUUID()), pc, ps, dc, ds, s.status, s.message));
	}

	private static String cardName(int c) { return RANKS[c % 13] + SUITS[(c / 13) % 4]; }

	private static int cardValue(int c) {
		int r = c % 13;
		if (r <= 8) return r + 2;
		if (r <= 11) return 10;
		return 11;
	}

	private static int handScore(List<Integer> cards) {
		int sum = 0, aces = 0;
		for (int c : cards) {
			int v = cardValue(c);
			sum += v;
			if (v == 11) aces++;
		}
		while (sum > 21 && aces > 0) { sum -= 10; aces--; }
		return sum;
	}

	private static String formatCards(List<Integer> cards, boolean hideSecond) {
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < cards.size(); i++) {
			if (i > 0) sb.append(' ');
			sb.append(hideSecond && i == 1 ? "??" : cardName(cards.get(i)));
		}
		return sb.toString();
	}

	// ======================================================================= 3. КОЛЕСО ФОРТУНЫ (гигантское 3D)

	private static void startWheel(ServerLevel l, ServerPlayer p) {
		if (wheelSpinning) {
			p.displayClientMessage(Component.literal("Колесо уже крутится — смотри!").withStyle(ChatFormatting.YELLOW), true);
			return;
		}
		if (!Room5.spendMoney(l.getServer(), p.getUUID(), 500)) {
			p.displayClientMessage(Component.literal("Ставка на Колесо Фортуны — $500!").withStyle(ChatFormatting.RED), true);
			return;
		}
		wheelSpinning = true;
		wheelSpinner = p.getUUID();
		wheelVel = 0.42f + new Random().nextFloat() * 0.24f;
		lastSectorTick = -1;
		updateWheelLabel("🎡 КРУТИТСЯ…\nСтавка $500 от " + p.getName().getString());
		l.playSound(null, WHEEL_X, WHEEL_Y, WHEEL_Z, SoundEvents.PISTON_EXTEND, SoundSource.BLOCKS, 1.0f, 1.2f);
	}

	private static void finishWheel(ServerLevel l) {
		wheelSpinning = false;
		// Вычисляем сектор под верхним указателем (соответствует wheel_disc.png: 8 секторов по 45°)
		float norm = ((-wheelAngle) % 6.2831853f + 6.2831853f) % 6.2831853f;
		int sector = ((int) Math.floor(norm / (Math.PI / 4.0))) & 7;
		ServerPlayer sp = wheelSpinner == null ? null : l.getServer().getPlayerList().getPlayer(wheelSpinner);
		String who = sp != null ? sp.getName().getString() : "Игрок";

		String banner;
		switch (sector) {
			case 0 -> { // x5!
				if (sp != null) Room5.addMoney(l.getServer(), sp.getUUID(), 2500);
				banner = "🔥 КОЛЕСО ×5! " + who + " ВЫИГРАЛ $2 500! 🔥";
				l.sendParticles(ParticleTypes.TOTEM_OF_UNDYING, WHEEL_X, WHEEL_Y, WHEEL_Z - 1.0, 45, 1.2, 1.2, 0.5, 0.25);
				l.playSound(null, WHEEL_X, WHEEL_Y, WHEEL_Z, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.BLOCKS, 1.2f, 1.1f);
			}
			case 1 -> { // ШОК всем!
				banner = "⚡ КОЛЕСО: ШОК ВСЕМ ОТ ВАДИМА (−2♥)! ⚡";
				for (ServerPlayer pl : Room5.playersInRoom5(l)) {
					if (!pl.isSpectator() && !pl.isCreative()) pl.hurtServer(l, l.damageSources().magic(), 4.0f);
				}
				l.playSound(null, WHEEL_X, WHEEL_Y, WHEEL_Z, ModSounds.ZAVOD_SPARK, SoundSource.BLOCKS, 1.4f, 0.8f);
			}
			case 2 -> { // x2
				if (sp != null) Room5.addMoney(l.getServer(), sp.getUUID(), 1000);
				banner = "✨ КОЛЕСО ×2: " + who + " +$1 000!";
				l.playSound(null, WHEEL_X, WHEEL_Y, WHEEL_Z, SoundEvents.PLAYER_LEVELUP, SoundSource.BLOCKS, 1.0f, 1.2f);
			}
			case 3 -> { // ПУСТО
				banner = "💀 КОЛЕСО: ПУСТО! $500 сгорели.";
				l.playSound(null, WHEEL_X, WHEEL_Y, WHEEL_Z, SoundEvents.NOTE_BLOCK_BASS.value(), SoundSource.BLOCKS, 1.1f, 0.5f);
			}
			case 4 -> { // +$300 ВСЕМ
				for (ServerPlayer pl : Room5.playersInRoom5(l)) Room5.addMoney(l.getServer(), pl.getUUID(), 300);
				banner = "🎁 КОЛЕСО: ПОДАРОК ВСЕМ ПО +$300!";
				l.playSound(null, WHEEL_X, WHEEL_Y, WHEEL_Z, SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.BLOCKS, 1.2f, 1.4f);
			}
			case 5 -> { // -15% из Банка!
				int steal = (int) (Room5.bank(l.getServer()) * 0.15);
				if (steal > 0) Room5.addBank(l, -steal);
				banner = "😈 КОЛЕСО: ВАДИМ УКРАЛ $" + steal + " ИЗ БАНКА!";
				l.playSound(null, WHEEL_X, WHEEL_Y, WHEEL_Z, SoundEvents.WITHER_HURT, SoundSource.BLOCKS, 1.0f, 0.7f);
			}
			case 6 -> { // x3
				if (sp != null) Room5.addMoney(l.getServer(), sp.getUUID(), 1500);
				banner = "👑 КОЛЕСО ×3: " + who + " +$1 500!";
				l.playSound(null, WHEEL_X, WHEEL_Y, WHEEL_Z, SoundEvents.PLAYER_LEVELUP, SoundSource.BLOCKS, 1.1f, 1.3f);
			}
			default -> { // СПИН (возврат + бесплатный повтор!)
				if (sp != null) Room5.addMoney(l.getServer(), sp.getUUID(), 500);
				banner = "🔄 КОЛЕСО: ВОЗВРАТ $500 — КРУТИ ЕЩЁ!";
				l.playSound(null, WHEEL_X, WHEEL_Y, WHEEL_Z, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.BLOCKS, 1.1f, 1.3f);
			}
		}
		Room5.notifyAll(l, banner);
		updateWheelLabel("🎡 КОЛЕСО ФОРТУНЫ\nПКМ: крутить за $500 (до ×5!)");
	}

	private static void updateWheelLabel(String txt) {
		if (wheelInfo == null || wheelInfo.isRemoved()) return;
		wheelInfo.setText(Component.literal(txt).withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
	}

	// ======================================================================= 4. ГОНКИ УТОЧЕК («DUCK RACE»)

	private static void betDuck(ServerLevel l, ServerPlayer p, int lane) {
		if (lane < 0 || lane > 3) return;
		if (duckPhase >= 2) {
			p.displayClientMessage(Component.literal("Гонка уже идёт! Жди финиша!").withStyle(ChatFormatting.YELLOW), true);
			return;
		}
		int bet = p.isShiftKeyDown() ? 300 : 100;
		if (!Room5.spendMoney(l.getServer(), p.getUUID(), bet)) {
			p.displayClientMessage(Component.literal("Не хватает $" + bet + " для ставки на утку!").withStyle(ChatFormatting.RED), true);
			return;
		}
		int[] arr = duckBets.computeIfAbsent(p.getUUID(), k -> new int[4]);
		arr[lane] += bet;
		l.playSound(null, DUCK_X_FINISH + 5, Room5.FLOOR + 2, DUCK_Z0 + 1, SoundEvents.CHICKEN_AMBIENT, SoundSource.BLOCKS, 0.8f, 1.2f + lane * 0.1f);
		p.displayClientMessage(Component.literal("🦆 Ставка $" + bet + " на " + DUCK_NAMES[lane] + " принята! (всего на неё: $" + arr[lane] + ")")
				.withStyle(DUCK_COLORS[lane], ChatFormatting.BOLD), true);
		if (duckPhase == 0) {
			duckPhase = 1;
			duckTimer = 160; // 8 секунд на ставки для всей команды
			Room5.notifyAll(l, "🦆 ГОНКИ УТОЧЕК НАЧНУТСЯ ЧЕРЕЗ 8 С — ДЕЛАЙТЕ СТАВКИ!");
		}
	}

	public static void debugStartDuckRace(ServerLevel l) {
		duckPhase = 2;
		duckTimer = 0;
		duckFavored = new Random().nextInt(4);
		for (int i = 0; i < 4; i++) duckPos[i] = 0.0;
		updateDuckBoard("🦆 ГОНКА ИДЁТ! БОЛЕЙТЕ ЗА СВОЮ УТКУ!");
		l.playSound(null, DUCK_X_FINISH + 5, Room5.FLOOR + 2.5, DUCK_Z0 + 1.5, SoundEvents.BELL_BLOCK, SoundSource.BLOCKS, 1.4f, 1.2f);
	}

	private static void tickDuckRace(ServerLevel l, long now) {
		if (duckPhase == 1) {
			duckTimer--;
			if (duckTimer % 20 == 0) {
				int sec = duckTimer / 20;
				double mult = Room5.activeEvent() == Room5.EV_HOT_DUCKS ? 5.0 : 3.5;
				updateDuckBoard("🦆 DUCK RACE · СТАРТ ЧЕРЕЗ " + sec + " С!\nДелайте ставки (выигрыш ×" + mult + ")");
			}
			if (duckTimer <= 0) debugStartDuckRace(l);
			return;
		}
		if (duckPhase == 2) {
			Random r = new Random();
			int winner = -1;
			for (int i = 0; i < 4; i++) {
				// Одна случайная утка слегка быстрее (+12%), но у всех случайные рывки и просадки — гонка всегда живая и интригующая!
				double base = (i == duckFavored) ? 0.0086 : 0.0077;
				double burst = (r.nextFloat() < 0.18f) ? (r.nextDouble() * 0.009) : 0.0;
				double stumble = (r.nextFloat() < 0.10f) ? -0.003 : 0.0;
				duckPos[i] = Math.min(1.0, duckPos[i] + Math.max(0.002, base + burst + stumble));
				if (duckEnts[i] != null && !duckEnts[i].isRemoved()) {
					double x = DUCK_X_START + 0.4 - duckPos[i] * (DUCK_X_START - DUCK_X_FINISH + 0.1);
					double hop = Math.abs(Math.sin(now * 0.45 + i * 1.3)) * 0.14;
					duckEnts[i].setPosRotInterpolationDuration(2);
					duckEnts[i].teleportTo(x, Room5.FLOOR + 2.45 + hop, DUCK_Z0 + i + 0.5);
				}
				if (duckPos[i] >= 1.0 && winner < 0) winner = i;
			}
			if (now % 14 == 0) {
				l.playSound(null, (DUCK_X_FINISH + DUCK_X_START) * 0.5, Room5.FLOOR + 2.2, DUCK_Z0 + 1.5,
						SoundEvents.CHICKEN_AMBIENT, SoundSource.BLOCKS, 0.5f, 1.1f + r.nextFloat() * 0.4f);
			}
			if (winner >= 0) {
				duckPhase = 3;
				duckTimer = 80; // 4 с пауза перед возвратом на старт
				double mult = Room5.activeEvent() == Room5.EV_HOT_DUCKS ? 5.0 : 3.5;
				int totalPaid = 0;
				for (var e : duckBets.entrySet()) {
					int betOnWin = e.getValue()[winner];
					if (betOnWin > 0) {
						int win = (int) Math.round(betOnWin * mult);
						Room5.addMoney(l.getServer(), e.getKey(), win);
						totalPaid += win;
						ServerPlayer pl = l.getServer().getPlayerList().getPlayer(e.getKey());
						if (pl != null) {
							pl.displayClientMessage(Component.literal("🏆 Твоя утка (" + DUCK_NAMES[winner] + ") ПОБЕДИЛА! +$" + win + "!")
									.withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD), true);
						}
					}
				}
				duckBets.clear();
				l.sendParticles(ParticleTypes.TOTEM_OF_UNDYING, DUCK_X_FINISH + 0.5, Room5.FLOOR + 3.0, DUCK_Z0 + winner + 0.5, 40, 0.6, 0.6, 0.6, 0.25);
				l.playSound(null, DUCK_X_FINISH + 0.5, Room5.FLOOR + 2.5, DUCK_Z0 + winner + 0.5,
						SoundEvents.PLAYER_LEVELUP, SoundSource.BLOCKS, 1.2f, 1.3f);
				updateDuckBoard("🏆 ПОБЕДИЛА " + DUCK_NAMES[winner].toUpperCase() + "!\nВыплачено игрокам: $" + totalPaid);
				Room5.notifyAll(l, "🦆 DUCK RACE: ПОБЕДИЛА " + DUCK_NAMES[winner].toUpperCase() + "!" + (totalPaid > 0 ? " (+$" + totalPaid + ")" : ""));
			}
			return;
		}
		if (duckPhase == 3 && --duckTimer <= 0) {
			duckPhase = 0;
			for (int i = 0; i < 4; i++) {
				duckPos[i] = 0.0;
				if (duckEnts[i] != null && !duckEnts[i].isRemoved()) {
					duckEnts[i].teleportTo(DUCK_X_START + 0.4, Room5.FLOOR + 2.45, DUCK_Z0 + i + 0.5);
				}
			}
			updateDuckBoard("🦆 DUCK RACE · ГОНКИ УТОЧЕК\nСделай ставку на любую утку! Выигрыш ×3.5");
		}
	}

	private static void updateDuckBoard(String txt) {
		if (duckBoard == null || duckBoard.isRemoved()) return;
		duckBoard.setText(Component.literal(txt).withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
	}

	// ======================================================================= общий тик всех игр

	static void tick(ServerLevel l, List<ServerPlayer> here, long now) {
		Random r = new Random();

		// Ротация «горячего» слота каждые 45 с + золотые искры над ним
		if (now >= nextHotSwap) {
			nextHotSwap = now + 900;
			hotSlot = r.nextInt(4);
			for (SlotMachine sm : slots) if (sm != null) updateSlotLabel(sm);
		}
		if (now % 10 == 0 && slots[hotSlot] != null) {
			l.sendParticles(new DustParticleOptions(0xFACC15, 1.1f), SLOT_X + 0.2, Room5.FLOOR + 3.6, slots[hotSlot].z + 0.5, 4, 0.35, 0.25, 0.5, 0.02);
		}

		// Тик 4 слот-машин
		for (SlotMachine sm : slots) {
			if (sm == null || !sm.spinning) continue;
			sm.spinTick++;
			for (int k = 0; k < 3; k++) {
				int stopAt = 16 + k * 9;
				if (sm.spinTick < stopAt && sm.spinTick % 2 == 0) {
					if (sm.reels[k] != null) sm.reels[k].setItemStack(slotIcon(r.nextInt(6)));
				} else if (sm.spinTick == stopAt) {
					if (sm.reels[k] != null) sm.reels[k].setItemStack(slotIcon(sm.target[k]));
					l.playSound(null, SLOT_X, Room5.FLOOR + 2.5, sm.z + 0.5, SoundEvents.NOTE_BLOCK_HAT.value(), SoundSource.BLOCKS, 0.9f, 1.0f + k * 0.25f);
				}
			}
			if (sm.spinTick >= 38) finishSlot(l, sm);
		}

		// Тик гигантского Колеса Фортуны
		if (wheelSpinning && wheelDisc != null && !wheelDisc.isRemoved()) {
			wheelAngle += wheelVel;
			wheelVel *= 0.968f;
			wheelDisc.setTransformationInterpolationDuration(1);
			wheelDisc.setTransformation(new Transformation(null, new Quaternionf().rotateZ(wheelAngle), new Vector3f(4.6f), null));
			int secNow = (int) Math.floor((wheelAngle % 6.2831853f + 6.2831853f) / (Math.PI / 4.0));
			if (secNow != lastSectorTick) {
				lastSectorTick = secNow;
				l.playSound(null, WHEEL_X, WHEEL_Y, WHEEL_Z, SoundEvents.NOTE_BLOCK_HAT.value(), SoundSource.BLOCKS, 0.95f, 1.35f);
			}
			if (wheelVel < 0.008f) finishWheel(l);
		}

		// Тик Гонок уточек
		tickDuckRace(l, now);
	}

	static void resetAll(ServerLevel l) {
		for (SlotMachine sm : slots) if (sm != null) { sm.spinning = false; sm.spinTick = 0; updateSlotLabel(sm); }
		bjTables[0] = bjTables[1] = null;
		updateBjPeek(0);
		updateBjPeek(1);
		wheelSpinning = false;
		wheelVel = 0f;
		duckPhase = 0;
		duckTimer = 0;
		duckBets.clear();
		for (int i = 0; i < 4; i++) {
			duckPos[i] = 0.0;
			if (duckEnts[i] != null && !duckEnts[i].isRemoved()) {
				duckEnts[i].teleportTo(DUCK_X_START + 0.4, Room5.FLOOR + 2.45, DUCK_Z0 + i + 0.5);
			}
		}
		updateDuckBoard("🦆 DUCK RACE · ГОНКИ УТОЧЕК\nСделай ставку на любую утку! Выигрыш ×3.5");
	}
}
