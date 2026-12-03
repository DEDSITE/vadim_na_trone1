package ru.vadim.world;

import com.mojang.math.Transformation;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import fr.minevegas.casinosound.CasinoStation;
import fr.minevegas.casinosound.SpeakerBlockEntity;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetHealthPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Brightness;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Interaction;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import ru.vadim.VadimNaTrone;
import ru.vadim.block.ModBlocks;
import ru.vadim.block.Room5Blocks;
import ru.vadim.entity.CroupierEntity;
import ru.vadim.entity.ModEntities;
import ru.vadim.item.ModItems;
import ru.vadim.net.HubPayloads;
import ru.vadim.sound.ModSounds;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * Комната 5 «Казино Вадима» (этап 8 — Люкс-зал 45×45 в стиле Хаба + MineVegas Casino 1.1.2 + наши 3D-элементы):
 *  - Зал 45×45 (x 400..444, z −22..22, пол y=63, потолок y=73, купол Ротонды y=76).
 *  - Все 7 живых 3D-игр из MineVegas Casino (Слоты, Блэкджек «21», Рулетка Красное/Чёрное, Утиные бега,
 *    Колесо Фортуны, Плинко и VIP-Покер) работают напрямую на физических фишках Вадима ($100/шт.)!
 *  - Архитектура Хаб-люкс: одобренные ковры + ореховые панели с золотом, мрамор с золотыми прожилками,
 *    8 парадных колонн Ротонды, 3-ярусная хрустальная люстра в куполе, люстры и бархатные диваны MineVegas,
 *    стойки с канатами, ТВ-экраны с правилами, Бар «У Вадима» + Концертный Рояль, Арт-Деко Лифт «Этаж 5» на входе
 *    и огромный Бронированный Сейф «$10,000» на выходе в Комнату 6!
 *  - Синхронный лаунж-джаз из 6 треков через колонки MineVegas (casinosound:casino_speaker) + плотная золотая пыль.
 */
public final class Room5 {
	public static final int X0 = 400, X1 = 444, Z0 = -22, Z1 = 22;
	public static final int CX = 422, CZ = 0;
	public static final int FLOOR = 63, CEIL = 73, DOME = 76;
	public static final Vec3 SPAWN = new Vec3(CX + 0.5, FLOOR + 1, Z0 + 3.5);
	public static final Vec3 LIFT_CABIN = new Vec3(CX + 0.5, FLOOR + 1, Z0 - 1.5);
	public static final Vec3 POOP_RETURN_POS = new Vec3(CX + 3.0, FLOOR + 2, CZ + 3.5);
	public static final Vec3 ROOM6_SPAWN = new Vec3(CX + 0.5, FLOOR + 1, 34.5);

	public static final int CHIP_VALUE = 50;
	public static final int START_CHIPS = 10;
	public static final int START_MONEY = START_CHIPS * CHIP_VALUE; // $500
	public static final int MAX_DAYS = 3;
	public static final int[] DAY_GOALS = {5_000, 10_000, 20_000}; // День 1: $5k → День 2: $10k → День 3: $20k (итого $35k!)
	public static final int[] DAY_RENT = {150, 300, 500};
	public static final int GOAL = DAY_GOALS[0];
	public static final int TAX_PERIOD = 1800; // 90 секунд
	public static final int EV_LIFT_ARRIVAL = -1;
	public static final int EV_NONE = 0, EV_GOLD_SLOTS = 1, EV_HOT_DUCKS = 2, EV_BLACKOUT = 3, EV_GOLD_CHIP = 4;

	static final String TAG = "vadim_r5";
	private static final String BANK_BTN = "vadim_r5_bank", BLOOD_BTN = "vadim_r5_blood",
			REVIVE_BTN = "vadim_r5_revive", BAR_BTN = "vadim_r5_bar", GOLD_CHIP_TAG = "vadim_r5_gchip",
			MINE_BTN = "vadim_r5_go_mine", POOP_BTN = "vadim_r5_poop";

	static final List<Entity> live = new ArrayList<>();
	private static Display.TextDisplay bankBoard;
	private static Display.TextDisplay statusBoard;
	private static Display.ItemDisplay vaultDoorEnt;
	private static Display.ItemDisplay elevatorLeftEnt;
	private static Display.ItemDisplay elevatorRightEnt;
	private static int elevatorTimer = 0; // 1..66: приезд из Комнаты 4 и плавное открытие золотых дверей
	private static Entity[] goldChipEnt;
	private static int activeEvent = EV_NONE;
	private static int eventTicks = 0;
	private static int taxTimer = TAX_PERIOD;
	private static final Set<UUID> deadPlayers = new HashSet<>();
	private static final Set<UUID> enteredHealthy = new HashSet<>();
	private static final Map<UUID, String> pendingBanner = new HashMap<>();
	private static final Map<UUID, Long> lastInteract = new HashMap<>();
	private static boolean vaultOpened = false;

	private Room5() {}

	public static boolean inRoom5(double x, double z) {
		return x >= X0 - 1.0 && x <= X1 + 1.0 && z >= Z0 - 5.0 && z <= Z1 + 8.5;
	}

	public static boolean in(Entity e) {
		return e.level().dimension() == Places.ROOMS && inRoom5(e.getX(), e.getZ());
	}

	/** Сытость без естественного регена (уровень 17): бегать можно, здоровье само НЕ растёт. */
	public static boolean managesFood(ServerPlayer p) {
		return (in(p) || Room5Mine.in(p)) && !p.isSpectator();
	}

	public static int dayGoal(int day) {
		int idx = Math.max(0, Math.min(DAY_GOALS.length - 1, day - 1));
		return DAY_GOALS[idx];
	}

	public static int dayRent(int day) {
		int idx = Math.max(0, Math.min(DAY_RENT.length - 1, day - 1));
		return DAY_RENT[idx];
	}

	public static int currentGoal(MinecraftServer server) { return dayGoal(state(server).day); }
	public static int currentDay(MinecraftServer server) { return state(server).day; }

	public static int activeEvent() { return activeEvent; }

	// ======================================================================= хелперы блоков (MineVegas + Macaw's + ванилла)

	static BlockState bs(ServerLevel l, String spec, String fallback) {
		BlockState s = parseBlock(l, spec);
		if (s == null && fallback != null) s = parseBlock(l, fallback);
		return s != null ? s : Blocks.AIR.defaultBlockState();
	}

	private static BlockState parseBlock(ServerLevel l, String spec) {
		try {
			return BlockStateParser.parseForBlock(l.holderLookup(Registries.BLOCK), spec, false).blockState();
		} catch (Exception e) {
			return null;
		}
	}

	private static void set(ServerLevel l, int x, int y, int z, BlockState st) {
		l.setBlock(new BlockPos(x, y, z), st, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
	}

	private static void setShaped(ServerLevel l, List<BlockPos> reshape, int x, int y, int z, BlockState st) {
		BlockPos p = new BlockPos(x, y, z);
		l.setBlock(p, st, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
		reshape.add(p);
	}

	/** Ставит мультиблочную конструкцию MineVegas (слоты, столы, рулетка, утки, колесо, плинко, люстры, ТВ, вывески). */
	private static void placeMulti(ServerLevel l, int x, int y, int z, String spec, String fallback) {
		BlockState st = parseBlock(l, spec);
		BlockPos pos = new BlockPos(x, y, z);
		if (st != null && !st.isAir()) {
			l.setBlock(pos, st, Block.UPDATE_ALL);
			try {
				st.getBlock().setPlacedBy(l, pos, st, null, ItemStack.EMPTY);
			} catch (Exception e) {
				VadimNaTrone.LOG.warn("[room5] setPlacedBy failed for {}: {}", spec, e.toString());
			}
		} else if (fallback != null) {
			l.setBlock(pos, bs(l, fallback, "minecraft:air"), Block.UPDATE_CLIENTS);
		}
	}

	/** Ставит и сразу включает музыкальную колонку MineVegas (6 синхронных лаунж-джаз треков). */
	private static void placeSpeaker(ServerLevel l, int x, int y, int z, String facing) {
		BlockPos pos = new BlockPos(x, y, z);
		BlockState st = parseBlock(l, "casinosound:casino_speaker[face=wall,facing=" + facing + ",on=true]");
		if (st == null || st.isAir()) {
			set(l, x, y, z, ModBlocks.SPEAKER.defaultBlockState().setValue(ModBlocks.Facing.FACING, Direction.byName(facing)));
			return;
		}
		l.setBlock(pos, st, Block.UPDATE_ALL);
		try {
			CasinoStation.get(l).enable(pos, l);
			if (l.getBlockEntity(pos) instanceof SpeakerBlockEntity be) {
				be.refreshClock();
			}
		} catch (Throwable t) {
			VadimNaTrone.LOG.warn("[room5] Не удалось включить колонку MineVegas в {}: {}", pos, t.toString());
		}
	}

	// ======================================================================= постройка люкс-зала 45×45 (стиль Хаба + MineVegas)

	public static void build(ServerLevel l) {
		long t0 = System.currentTimeMillis();
		clearEntities(l);
		List<BlockPos> reshape = new ArrayList<>();

		// Очистка всей коробки перед постройкой (важно для мультиблоков MineVegas!)
		BlockState air = Blocks.AIR.defaultBlockState();
		BlockState black = Blocks.BLACK_CONCRETE.defaultBlockState();
		for (int x = X0 - 1; x <= X1 + 1; x++) {
			for (int z = Z0 - 1; z <= Z1 + 1; z++) {
				for (int y = FLOOR - 1; y <= DOME + 3; y++) {
					set(l, x, y, z, air);
				}
			}
		}

		// Палитра: одобренные ковры + мрамор/орех MineVegas casinodeco + Macaw's!
		BlockState carpet = Room5Blocks.CARPET.defaultBlockState();
		BlockState carpetAlt = Room5Blocks.CARPET_ALT.defaultBlockState();
		BlockState wallDamask = Room5Blocks.WALL.defaultBlockState();
		BlockState neonP = Room5Blocks.NEON_PURPLE.defaultBlockState();

		BlockState baseboard = bs(l, "casinodeco:dark_oak_baseboard", "vadim_na_trone:casino_wall_trim");
		BlockState dadoRail = bs(l, "casinodeco:dark_oak_dado_rail", "vadim_na_trone:casino_wall_trim");
		BlockState gildedPanel = bs(l, "casinodeco:gilded_dark_oak_paneling", "vadim_na_trone:casino_wall");
		BlockState diamondPanel = bs(l, "casinodeco:dark_oak_diamond_panel", "vadim_na_trone:casino_wall");
		BlockState cornice = bs(l, "casinodeco:dark_oak_cornice", "minecraft:dark_oak_planks");
		BlockState pilaster = bs(l, "casinodeco:dark_oak_pilaster", "minecraft:stripped_dark_oak_log[axis=y]");

		BlockState blackMarble = bs(l, "casinodeco:gold_veined_black_marble", "minecraft:polished_blackstone");
		BlockState obsidianMarble = bs(l, "casinodeco:obsidian_marble", "minecraft:polished_blackstone_bricks");
		BlockState ivoryMarble = bs(l, "casinodeco:ivory_marble", "minecraft:smooth_quartz");
		BlockState checkerFloor = bs(l, "casinodeco:ivory_black_checkers", "minecraft:polished_deepslate");
		BlockState rubyVelvet = bs(l, "casinodeco:ruby_velvet", "minecraft:red_wool");

		BlockState darkOak = Blocks.DARK_OAK_PLANKS.defaultBlockState();
		BlockState darkLogY = bs(l, "minecraft:stripped_dark_oak_log[axis=y]", "minecraft:dark_oak_planks");
		BlockState darkLogX = bs(l, "minecraft:stripped_dark_oak_log[axis=x]", "minecraft:dark_oak_planks");
		BlockState darkLogZ = bs(l, "minecraft:stripped_dark_oak_log[axis=z]", "minecraft:dark_oak_planks");
		BlockState quartz = Blocks.QUARTZ_PILLAR.defaultBlockState();
		BlockState frog = Blocks.OCHRE_FROGLIGHT.defaultBlockState();

		BlockState goldChain = bs(l, "mcwlights:golden_chain[axis=y]", "minecraft:iron_chain");
		BlockState tavernLamp = bs(l, "mcwlights:tavern_lantern[hanging=true]", "minecraft:lantern[hanging=true]");
		BlockState candle3 = bs(l, "mcwlights:golden_triple_candle_holder", "minecraft:candle[candles=3,lit=true]");
		BlockState greenLamp = bs(l, "mcwlights:green_lamp", "minecraft:lantern");
		BlockState velvetRope = bs(l, "casinodeco:velvet_rope_post", "minecraft:dark_oak_fence");

		// 1. ВНЕШНЯЯ ОБОЛОЧКА 45×45, ОДОБРЕННЫЕ КОВРЫ, СТЕНЫ С ЗОЛОТЫМИ ПАНЕЛЯМИ И КУПОЛ РОТОНДЫ
		for (int x = X0 - 1; x <= X1 + 1; x++) {
			for (int z = Z0 - 1; z <= Z1 + 1; z++) {
				int dx = x - CX, dz = z - CZ;
				boolean border = x < X0 || x > X1 || z < Z0 || z > Z1;
				set(l, x, FLOOR - 1, z, black);
				set(l, x, DOME + 1, z, black);
				if (border) {
					for (int y = FLOOR; y <= DOME; y++) set(l, x, y, z, black);
					continue;
				}

				// Полы: одобренные Димой ковры + чёрный мрамор с золотыми прожилками (без дешёвых золотых блоков!)
				boolean inBar = dx <= -9 && dz <= -14;
				boolean inSlots = dx <= -12 && dz >= -12 && dz <= 10;
				boolean inBj = dx >= 12 && dz >= -9 && dz <= 10;
				boolean inWheel = dx <= -7 && dz >= 11;
				boolean inDuck = dx >= 7 && dz >= 11;
				boolean inPoker = dx >= 9 && dz <= -11;
				boolean runner = Math.abs(dx) <= 2 && Math.abs(dz) >= 6;
				BlockState fl;
				if (inBar) fl = checkerFloor;
				else if (runner) fl = rubyVelvet;
				else if (Math.abs(dx) == 3 && Math.abs(dz) >= 6) fl = blackMarble;
				else if (inSlots || inBj || inWheel || inDuck || inPoker) fl = carpetAlt;
				else fl = carpet;
				set(l, x, FLOOR, z, fl);

				boolean isWall = x == X0 || x == X1 || z == Z0 || z == Z1;
				double distC = Math.hypot(dx, dz);
				int ceilY = distC <= 11.2 ? DOME : CEIL;

				for (int y = FLOOR + 1; y <= DOME; y++) {
					if (isWall) {
						if (y == FLOOR + 1) set(l, x, y, z, baseboard);
						else if (y == FLOOR + 2) set(l, x, y, z, dadoRail);
						else if (y == FLOOR + 3 || y == FLOOR + 7) set(l, x, y, z, gildedPanel);
						else if (y == FLOOR + 8) set(l, x, y, z, cornice);
						else if (y == FLOOR + 9) set(l, x, y, z, obsidianMarble);
						else if (y < CEIL) set(l, x, y, z, ((x + z) & 1) == 0 ? wallDamask : diamondPanel);
						else set(l, x, y, z, black);
					} else if (y < ceilY) {
						set(l, x, y, z, air);
					} else if (y == ceilY) {
						if (distC <= 11.2) {
							// Купол Ротонды: тёплое золотистое свечение по кольцу + деликатный фиолетовый акцент
							if (distC >= 9.6) set(l, x, y, z, frog);
							else if (distC >= 8.2) set(l, x, y, z, darkOak);
							else if (distC >= 4.5 && distC <= 5.6) set(l, x, y, z, neonP);
							else set(l, x, y, z, (dx == 0 || dz == 0) ? darkOak : obsidianMarble);
						} else {
							// Кессонный потолок в стиле Хаба: балки тёмного дуба + мраморные кессоны + тёплый свет
							boolean bx = (x - X0) % 6 == 0, bz = (z - Z0) % 6 == 0;
							if (bx && bz) {
								set(l, x, y, z, darkOak);
								set(l, x, y - 1, z, darkOak);
							} else if (bx) {
								set(l, x, y, z, darkLogZ);
							} else if (bz) {
								set(l, x, y, z, darkLogX);
							} else {
								boolean centerLight = (x - X0) % 6 == 3 && (z - Z0) % 6 == 3;
								set(l, x, y, z, centerLight ? frog : obsidianMarble);
							}
						}
					} else {
						set(l, x, y, z, black);
					}
				}
				// Барабан перехода купола (y 73..75)
				if (!isWall && distC > 10.2 && distC <= 11.6) {
					for (int y = CEIL; y < DOME; y++) set(l, x, y, z, y == CEIL + 1 ? frog : ivoryMarble);
				}
			}
		}

		// 2. СТЕНОВЫЕ ПИЛЯСТРЫ, БРА MINEVEGAS, БАРХАТНЫЕ ШТОРЫ И ГИРЛЯНДЫ (строго вплотную к стенам!)
		for (int p = -18; p <= 18; p += 6) {
			// Запад и Восток
			for (int side : new int[]{-1, 1}) {
				int wx = side < 0 ? X0 + 1 : X1 - 1;
				String facing = side < 0 ? "east" : "west";
				for (int y = FLOOR + 1; y <= CEIL - 2; y++) setShaped(l, reshape, wx, y, CZ + p, pilaster);
				set(l, wx + (side < 0 ? 1 : -1), FLOOR + 5, CZ + p,
						bs(l, "casinodeco:chandelier_wall_sconce[facing=" + facing + "]",
								"mcwlights:golden_wall_candle_holder[facing=" + facing + "]"));
				// Бархатные шторы между пилястрами (не перекрываем автоматы на западе, вешаем в верхнем ярусе!)
				if (Math.abs(p) < 16) {
					for (int dz : new int[]{-2, 2}) {
						set(l, wx, FLOOR + 7, CZ + p + dz, bs(l, "mcwwindows:golden_curtain_rod[facing=" + facing + "]", "minecraft:dark_oak_slab"));
						for (int y = FLOOR + 4; y <= FLOOR + 6; y++) {
							set(l, wx, y, CZ + p + dz, bs(l, "mcwwindows:red_curtain[facing=" + facing + "]", "minecraft:air"));
						}
					}
				}
			}
			// Север и Юг (кроме порталов Лифта и Сейфа)
			if (Math.abs(p) > 5) {
				for (int side : new int[]{-1, 1}) {
					int wz = side < 0 ? Z0 + 1 : Z1 - 1;
					String facing = side < 0 ? "south" : "north";
					for (int y = FLOOR + 1; y <= CEIL - 2; y++) setShaped(l, reshape, CX + p, y, wz, pilaster);
					set(l, CX + p, FLOOR + 5, wz + (side < 0 ? 1 : -1),
							bs(l, "casinodeco:chandelier_wall_sconce[facing=" + facing + "]",
									"mcwlights:golden_wall_candle_holder[facing=" + facing + "]"));
				}
			}
		}
		// Тонкие тёплые гирлянды по верхнему фризу (y = CEIL - 1 = 72) вдоль всех стен
		for (int x = X0 + 2; x <= X1 - 2; x++) {
			if ((x - CX) % 6 == 0) continue;
			set(l, x, CEIL - 1, Z0 + 1, bs(l, "mcwholidays:yellow_tiny_string_lights[facing=south,twinkle=true]", "minecraft:air"));
			set(l, x, CEIL - 1, Z1 - 1, bs(l, "mcwholidays:yellow_tiny_string_lights[facing=north,twinkle=true]", "minecraft:air"));
		}
		for (int z = Z0 + 2; z <= Z1 - 2; z++) {
			if ((z - CZ) % 6 == 0) continue;
			set(l, X0 + 1, CEIL - 1, z, bs(l, "mcwholidays:yellow_tiny_string_lights[facing=east,twinkle=true]", "minecraft:air"));
			set(l, X1 - 1, CEIL - 1, z, bs(l, "mcwholidays:yellow_tiny_string_lights[facing=west,twinkle=true]", "minecraft:air"));
		}

		// 3. 8 ПАРАДНЫХ КОЛОНН РОТОНДЫ (обрамляют красную дорожку как на рефе 2 — по центру проход свободен!)
		int[][] rotCols = {{-4, -10}, {4, -10}, {-4, 10}, {4, 10}, {-10, -4}, {-10, 4}, {10, -4}, {10, 4}};
		for (int[] c : rotCols) {
			int cx = CX + c[0], cz = CZ + c[1];
			set(l, cx, FLOOR + 1, cz, blackMarble);
			for (int y = FLOOR + 2; y <= CEIL - 2; y++) set(l, cx, y, cz, quartz);
			set(l, cx, CEIL - 1, cz, darkOak);
			set(l, cx, CEIL, cz, ivoryMarble);
		}
		// Золотая цепь от вершины купола к нашей главной 3-ярусной хрустальной люстре (y=75..74)
		set(l, CX, DOME - 1, CZ, goldChain);
		set(l, CX, DOME - 2, CZ, goldChain);

		// 8 НАСТОЯЩИХ 2-ЯРУСНЫХ ЛЮСТР MINEVEGAS СО СВЕЧАМИ (part=10 крепится прямо к потолку y=CEIL-1 и сама строит цепи + 3×3!)
		int[][] chands = {{-15, -8}, {-15, 2}, {15, -6}, {15, 4}, {-15, 15}, {14, 15}, {-14, -17}, {14, -15}};
		for (int[] ch : chands) {
			placeMulti(l, CX + ch[0], CEIL - 1, CZ + ch[1], "casinodeco:casino_chandelier[part=10]", "mcwlights:golden_chandelier");
		}

		// 4. ЦЕНТРАЛЬНЫЙ VIP-ПОДИУМ «БАНК ВАДИМА» (восьмиугольный мрамор + бархатные канаты + касса MineVegas!)
		for (int dx = -5; dx <= 5; dx++) {
			for (int dz = -5; dz <= 5; dz++) {
				if (Math.abs(dx) + Math.abs(dz) > 8) continue;
				boolean rim = Math.abs(dx) == 5 || Math.abs(dz) == 5 || Math.abs(dx) + Math.abs(dz) == 8;
				set(l, CX + dx, FLOOR + 1, CZ + dz, rim ? ivoryMarble : blackMarble);
			}
		}
		// Парадные лестницы с севера и юга
		BlockState stairS = bs(l, "casinodeco:ivory_marble_stairs[facing=south]", "minecraft:smooth_quartz_stairs[facing=south]");
		BlockState stairN = bs(l, "casinodeco:ivory_marble_stairs[facing=north]", "minecraft:smooth_quartz_stairs[facing=north]");
		for (int dx = -2; dx <= 2; dx++) {
			set(l, CX + dx, FLOOR + 1, CZ - 6, stairS);
			set(l, CX + dx, FLOOR + 1, CZ + 6, stairN);
		}
		// Золотые стойки с красным бархатным канатом по периметру подиума (юго-запад и юго-восток оставляем открытыми для стоек Каторги и Приёмки говна!)
		int[][] ropes = {
				{-4, -4}, {-3, -4}, {3, -4}, {4, -4},
				{-4, 4}, {-3, 4}, {3, 4}, {4, 4},
				{-4, -3}, {4, -3}
		};
		for (int[] rp : ropes) setShaped(l, reshape, CX + rp[0], FLOOR + 2, CZ + rp[1], velvetRope);
		// VIP-стойка кассы из чёрного мрамора и ореха MineVegas + кассовый аппарат, кейс с фишками, табличка и зелёные лампы!
		BlockState bankBar = bs(l, "casinodeco:black_marble_bar", "mcwfurnitures:dark_oak_counter[facing=south]");
		for (int dx = -2; dx <= 2; dx++) {
			setShaped(l, reshape, CX + dx, FLOOR + 2, CZ - 2, bankBar);
			setShaped(l, reshape, CX + dx, FLOOR + 2, CZ + 2, bankBar);
		}
		for (int dz = -1; dz <= 1; dz++) {
			setShaped(l, reshape, CX - 2, FLOOR + 2, CZ + dz, bankBar);
			setShaped(l, reshape, CX + 2, FLOOR + 2, CZ + dz, bankBar);
		}
		set(l, CX, FLOOR + 3, CZ - 2, bs(l, "casinodeco:cash_register[facing=north]", "minecraft:gold_block"));
		set(l, CX - 1, FLOOR + 3, CZ - 2, bs(l, "casinodeco:chip_case[facing=north,open=true]", "minecraft:air"));
		set(l, CX + 1, FLOOR + 3, CZ - 2, bs(l, "casinodeco:casino_chip_pile[facing=north]", "minecraft:air"));
		set(l, CX, FLOOR + 3, CZ + 2, bs(l, "casinodeco:reception_plaque[facing=south]", "minecraft:air"));
		set(l, CX - 2, FLOOR + 3, CZ - 2, greenLamp);
		set(l, CX + 2, FLOOR + 3, CZ - 2, greenLamp);
		set(l, CX - 2, FLOOR + 3, CZ + 2, greenLamp);
		set(l, CX + 2, FLOOR + 3, CZ + 2, greenLamp);
		// Столики для 3D-Чаши «Кредит кровью» (запад) и 3D-Звонка «Выкуп друга» (восток)
		setShaped(l, reshape, CX - 4, FLOOR + 2, CZ, bs(l, "casinodeco:wood_table", "mcwfurnitures:dark_oak_end_table"));
		setShaped(l, reshape, CX + 4, FLOOR + 2, CZ, bs(l, "casinodeco:wood_table", "mcwfurnitures:dark_oak_end_table"));
		// Юго-запад ресепшена: стойка «КАТОРЖНЫЕ РАБОТЫ» (телепорт на добычу говна)
		set(l, CX - 4, FLOOR + 2, CZ + 2, Blocks.BARREL.defaultBlockState());
		set(l, CX - 5, FLOOR + 2, CZ + 2, Blocks.IRON_BARS.defaultBlockState());
		set(l, CX - 5, FLOOR + 3, CZ + 2, Blocks.IRON_BARS.defaultBlockState());
		set(l, CX - 5, FLOOR + 4, CZ + 2, Blocks.LANTERN.defaultBlockState());
		// Юго-восток ресепшена: отдельная структура «ПРИЁМКА ГОВНА» (бункер + котёл + золотая окантовка + фонарь)
		set(l, CX + 4, FLOOR + 2, CZ + 2, Blocks.HOPPER.defaultBlockState());
		set(l, CX + 5, FLOOR + 2, CZ + 2, Blocks.GOLD_BLOCK.defaultBlockState());
		set(l, CX + 4, FLOOR + 2, CZ + 3, Blocks.CAULDRON.defaultBlockState());
		set(l, CX + 5, FLOOR + 2, CZ + 3, Blocks.DARK_OAK_PLANKS.defaultBlockState());
		set(l, CX + 5, FLOOR + 3, CZ + 2, Blocks.IRON_BARS.defaultBlockState());
		set(l, CX + 5, FLOOR + 4, CZ + 2, Blocks.LANTERN.defaultBlockState());
		set(l, CX + 5, FLOOR + 3, CZ + 3, Blocks.GREEN_CARPET.defaultBlockState());

		// 5. БАР «У ВАДИМА» НА СЕВЕРО-ЗАПАДЕ (ДНК Хаба «Бар Трон» + барная серия MineVegas!) + СЦЕНА РОЯЛЯ
		BlockState walnutBar = bs(l, "casinodeco:walnut_bar", "mcwfurnitures:dark_oak_counter[facing=south]");
		BlockState stoolN = bs(l, "roulettecasino:casino_stool[facing=north]", "mcwfurnitures:dark_oak_stool_chair");
		for (int dx = -19; dx <= -11; dx++) {
			setShaped(l, reshape, CX + dx, FLOOR + 1, CZ - 16, walnutBar);
			setShaped(l, reshape, CX + dx, FLOOR + 1, CZ - 20, bs(l, "mcwfurnitures:dark_oak_drawer_counter[facing=south]", "minecraft:dark_oak_planks"));
			if ((dx & 1) == 0) set(l, CX + dx, FLOOR + 1, CZ - 15, stoolN);
			// Задние полки с бутылками и стеклом MineVegas!
			set(l, CX + dx, FLOOR + 2, CZ - 20, bs(l, (dx % 2 == 0) ? "casinodeco:bottle_display_shelf[facing=south]" : "casinodeco:glass_display_shelf[facing=south]", "mcwholidays:three_potions[facing=south]"));
			set(l, CX + dx, FLOOR + 3, CZ - 20, bs(l, "casinodeco:bottle_display_shelf[facing=south]", "minecraft:dark_oak_slab[type=top]"));
			// Балка над стойкой + гирлянда прямо в выемке (как в баре Хаба!)
			set(l, CX + dx, FLOOR + 5, CZ - 16, darkOak);
		}
		for (int y = FLOOR + 2; y <= FLOOR + 5; y++) {
			set(l, CX - 19, y, CZ - 16, darkLogY);
			set(l, CX - 11, y, CZ - 16, darkLogY);
		}
		set(l, CX - 17, FLOOR + 4, CZ - 16, tavernLamp);
		set(l, CX - 15, FLOOR + 4, CZ - 16, tavernLamp);
		set(l, CX - 13, FLOOR + 4, CZ - 16, tavernLamp);
		// На барной стойке — шампанское, рюмки, поднос и бутылки MineVegas!
		set(l, CX - 18, FLOOR + 2, CZ - 16, bs(l, "casinodeco:champagne_coupes[facing=south,count=3]", "minecraft:air"));
		set(l, CX - 16, FLOOR + 2, CZ - 16, bs(l, "casinodeco:casino_bottles[facing=south,count=3]", "minecraft:air"));
		set(l, CX - 14, FLOOR + 2, CZ - 16, bs(l, "casinodeco:serving_tray[facing=south]", "minecraft:air"));
		set(l, CX - 12, FLOOR + 2, CZ - 16, bs(l, "casinodeco:shot_glasses[facing=south,count=3]", "minecraft:air"));
		// Красный ковёр-сцена под Концертный Рояль рядом с Баром!
		for (int dx = -12; dx <= -7; dx++) for (int dz = -13; dz <= -9; dz++) set(l, CX + dx, FLOOR, CZ + dz, rubyVelvet);

		// 6. СЕВЕРО-ВОСТОК: VIP-ПОКЕР, БАРХАТНЫЙ ДИВАННЫЙ ЛАУНЖ И ГИГАНТСКИЕ КОСТИ!
		placeMulti(l, CX + 13, FLOOR + 1, CZ - 14, "roulettecasino:poker_table[facing=south,part=5]", "minecraft:dark_oak_planks");
		set(l, CX + 13, FLOOR + 1, CZ - 16, bs(l, "roulettecasino:casino_chair[facing=south]", "mcwfurnitures:dark_oak_modern_chair[facing=south]"));
		set(l, CX + 14, FLOOR + 1, CZ - 16, bs(l, "roulettecasino:casino_chair[facing=south]", "mcwfurnitures:dark_oak_modern_chair[facing=south]"));
		set(l, CX + 13, FLOOR + 1, CZ - 12, bs(l, "roulettecasino:casino_chair[facing=north]", "mcwfurnitures:dark_oak_modern_chair[facing=north]"));
		set(l, CX + 14, FLOOR + 1, CZ - 12, bs(l, "roulettecasino:casino_chair[facing=north]", "mcwfurnitures:dark_oak_modern_chair[facing=north]"));
		set(l, CX + 11, FLOOR + 1, CZ - 14, bs(l, "roulettecasino:casino_chair[facing=east]", "mcwfurnitures:dark_oak_modern_chair[facing=east]"));
		set(l, CX + 16, FLOOR + 1, CZ - 14, bs(l, "roulettecasino:casino_chair[facing=west]", "mcwfurnitures:dark_oak_modern_chair[facing=west]"));
		// Бархатный угловой диван MineVegas + стеклянный столик с шампанским + табличка VIP
		for (int dz = -20; dz <= -17; dz++) setShaped(l, reshape, CX + 20, FLOOR + 1, CZ + dz, bs(l, "casinodeco:casino_sofa[facing=west]", "mcwfurnitures:red_couch[facing=west]"));
		for (int dx = 16; dx <= 19; dx++) setShaped(l, reshape, CX + dx, FLOOR + 1, CZ - 20, bs(l, "casinodeco:casino_sofa[facing=south]", "mcwfurnitures:red_couch[facing=south]"));
		setShaped(l, reshape, CX + 17, FLOOR + 1, CZ - 18, bs(l, "casinodeco:glass_coffee_table", "mcwfurnitures:dark_oak_coffee_table"));
		setShaped(l, reshape, CX + 18, FLOOR + 1, CZ - 18, bs(l, "casinodeco:glass_coffee_table", "mcwfurnitures:dark_oak_coffee_table"));
		set(l, CX + 17, FLOOR + 2, CZ - 18, bs(l, "casinodeco:champagne_coupes[facing=south,count=2]", "minecraft:air"));
		set(l, CX + 18, FLOOR + 2, CZ - 18, bs(l, "casinodeco:vip_only_plaque[facing=south]", "minecraft:air"));
		// Гигантские игральные кости на северо-востоке (как на рефе 2!)
		buildGiantDie(l, CX + 7, FLOOR + 1, CZ - 20, Blocks.WHITE_CONCRETE.defaultBlockState(), Blocks.BLACK_CONCRETE.defaultBlockState());
		buildGiantDie(l, CX + 8, FLOOR + 4, CZ - 19, Blocks.RED_CONCRETE.defaultBlockState(), Blocks.WHITE_CONCRETE.defaultBlockState());

		// 7. ЗАПАДНОЕ КРЫЛО: 6 ЖИВЫХ СЛОТ-АВТОМАТОВ MINEVEGAS + РУЛЕТКА №1 (КРАСНОЕ/ЧЁРНОЕ)!
		int[] slotZ = {-10, -7, -4, 0, 3, 6};
		BlockState stoolW = bs(l, "roulettecasino:casino_stool[facing=west]", "mcwfurnitures:dark_oak_stool_chair");
		for (int sz : slotZ) {
			placeMulti(l, X0 + 2, FLOOR + 1, CZ + sz, "roulettecasino:slot_machine[facing=east,half=lower]", "minecraft:dark_oak_planks");
			set(l, X0 + 4, FLOOR + 1, CZ + sz, stoolW);
		}
		// Рулетка №1 на западном островке (2×2) + 4 стула!
		placeMulti(l, CX - 14, FLOOR + 1, CZ - 2, "roulettecasino:roulette_table[part=0]", "minecraft:dark_oak_planks");
		set(l, CX - 15, FLOOR + 1, CZ - 2, bs(l, "roulettecasino:casino_stool[facing=east]", "mcwfurnitures:dark_oak_stool_chair"));
		set(l, CX - 12, FLOOR + 1, CZ - 1, bs(l, "roulettecasino:casino_stool[facing=west]", "mcwfurnitures:dark_oak_stool_chair"));
		set(l, CX - 14, FLOOR + 1, CZ - 3, bs(l, "roulettecasino:casino_stool[facing=south]", "mcwfurnitures:dark_oak_stool_chair"));
		set(l, CX - 13, FLOOR + 1, CZ, bs(l, "roulettecasino:casino_stool[facing=north]", "mcwfurnitures:dark_oak_stool_chair"));
		// Вывеска и ТВ с правилами слотов на западной стене (чистим шторы в зоне крепления)
		clearWallSlot(l, X0 + 1, CZ - 3, 0, 1, 3);
		clearWallSlot(l, X0 + 1, CZ + 7, 0, 1, 3);
		placeMulti(l, X0 + 1, FLOOR + 5, CZ - 2, "casinodeco:casino_sign[facing=east,part=0]", null);
		placeMulti(l, X0 + 1, FLOOR + 5, CZ + 8, "roulettecasino:casino_tv_large[facing=east,on=true,part=0,screen=3]", null);

		// 8. ВОСТОЧНОЕ КРЫЛО: 2 VIP-СТОЛА БЛЭКДЖЕКА MINEVEGAS (С 3D-КРУПЬЕ!) + РУЛЕТКА №2!
		BlockState chairE = bs(l, "roulettecasino:casino_chair[facing=east]", "mcwfurnitures:dark_oak_modern_chair[facing=east]");
		for (int bz : new int[]{-5, 3}) {
			placeMulti(l, X1 - 5, FLOOR + 1, CZ + bz, "roulettecasino:blackjack_table[facing=west,part=5]", "minecraft:dark_oak_planks");
			for (int dz : new int[]{-1, 0, 1, 2}) set(l, X1 - 7, FLOOR + 1, CZ + bz + dz, chairE);
			// Подвесной фонарь на золотой цепи прямо над каждым столом Блэкджека!
			for (int y = FLOOR + 6; y <= CEIL - 1; y++) set(l, X1 - 5, y, CZ + bz, goldChain);
			set(l, X1 - 5, FLOOR + 5, CZ + bz, tavernLamp);
		}
		// Рулетка №2 на востоке (2×2)
		placeMulti(l, CX + 11, FLOOR + 1, CZ + 7, "roulettecasino:roulette_table[part=0]", "minecraft:dark_oak_planks");
		set(l, CX + 10, FLOOR + 1, CZ + 7, bs(l, "roulettecasino:casino_stool[facing=east]", "mcwfurnitures:dark_oak_stool_chair"));
		set(l, CX + 13, FLOOR + 1, CZ + 8, bs(l, "roulettecasino:casino_stool[facing=west]", "mcwfurnitures:dark_oak_stool_chair"));
		// Вывеска и ТВ Блэкджека на восточной стене (чистим шторы в зоне крепления)
		clearWallSlot(l, X1 - 1, CZ - 2, 0, 1, 3);
		clearWallSlot(l, X1 - 1, CZ - 9, 0, 1, 3);
		placeMulti(l, X1 - 1, FLOOR + 5, CZ - 1, "casinodeco:casino_sign[facing=west,part=0]", null);
		placeMulti(l, X1 - 1, FLOOR + 5, CZ - 8, "roulettecasino:casino_tv_large[facing=west,on=true,part=0,screen=2]", null);

		// 9. ЮГО-ЗАПАД: СЦЕНА КОЛЕСА ФОРТУНЫ MINEVEGAS + 2 АВТОМАТА ПЛИНКО!
		for (int dx = -18; dx <= -11; dx++) {
			for (int dz = 15; dz <= 20; dz++) {
				boolean rim = dx == -18 || dx == -11 || dz == 15 || dz == 20;
				set(l, CX + dx, FLOOR + 1, CZ + dz, rim ? ivoryMarble : rubyVelvet);
			}
		}
		set(l, CX - 18, FLOOR + 2, CZ + 15, candle3);
		set(l, CX - 11, FLOOR + 2, CZ + 15, candle3);
		placeMulti(l, CX - 15, FLOOR + 2, CZ + 18, "roulettecasino:fortune_wheel[facing=north,part=1]", "minecraft:gold_block");
		// 2 живых Плинко (запад + юг рядом с колесом!)
		placeMulti(l, X0 + 2, FLOOR + 1, CZ + 12, "roulettecasino:plinko[facing=east,part=1]", "minecraft:dark_oak_planks");
		placeMulti(l, CX - 9, FLOOR + 1, Z1 - 2, "roulettecasino:plinko[facing=north,part=1]", "minecraft:dark_oak_planks");
		placeMulti(l, CX - 15, FLOOR + 6, Z1 - 1, "roulettecasino:casino_tv_large[facing=north,on=true,part=0,screen=4]", null);

		// 10. ЮГО-ВОСТОК: 2 СТОЛА «УТИНЫЕ БЕГА / DUCK DERBY» MINEVEGAS!
		BlockState stoolS = bs(l, "roulettecasino:casino_stool[facing=south]", "mcwfurnitures:dark_oak_stool_chair");
		placeMulti(l, CX + 10, FLOOR + 1, Z1 - 6, "roulettecasino:duck_derby[facing=north,part=10]", "minecraft:dark_oak_planks");
		placeMulti(l, CX + 16, FLOOR + 1, Z1 - 6, "roulettecasino:duck_derby[facing=north,part=10]", "minecraft:dark_oak_planks");
		for (int dx : new int[]{9, 10, 11, 15, 16, 17}) set(l, CX + dx, FLOOR + 1, Z1 - 7, stoolS);
		placeMulti(l, CX + 13, FLOOR + 5, Z1 - 1, "roulettecasino:casino_tv_large[facing=north,on=true,part=0,screen=5]", null);

		// 11. УЮТНЫЕ ЛАУНЖ-ОСТРОВКИ В ПРОХОДАХ (на северо-восточном пятачке CX+8, CZ-8 стоит 3D-площадка Краш-Ракеты!)
		buildCozyIsland(l, reshape, CX - 10, CZ + 8, greenLamp);
		buildCozyIsland(l, reshape, CX - 9, CZ - 1, candle3);
		buildCozyIsland(l, reshape, CX + 9, CZ + 1, greenLamp);

		// 12. 6 ВКЛЮЧЁННЫХ КОЛОНОК MINEVEGAS ПО ПЕРИМЕТРУ (синхронный лаунж-джаз из 6 треков!)
		placeSpeaker(l, X0 + 1, FLOOR + 7, Z0 + 2, "east");
		placeSpeaker(l, X1 - 1, FLOOR + 7, Z0 + 2, "west");
		placeSpeaker(l, X0 + 1, FLOOR + 7, Z1 - 2, "east");
		placeSpeaker(l, X1 - 1, FLOOR + 7, Z1 - 2, "west");
		placeSpeaker(l, X0 + 1, FLOOR + 7, CZ, "east");
		placeSpeaker(l, X1 - 1, FLOOR + 7, CZ, "west");

		// 13. СЕВЕР: КАБИНА ЗОЛОТОГО ЛИФТА «ЭТАЖ 5» + ПОРТАЛ + БАРХАТНЫЕ КАНАТЫ ВДОЛЬ КРАСНОЙ ДОРОЖКИ
		for (int dx = -3; dx <= 3; dx++) {
			for (int y = FLOOR + 1; y <= FLOOR + 5; y++) {
				boolean doorHole = Math.abs(dx) <= 1 && y <= FLOOR + 3;
				set(l, CX + dx, y, Z0, doorHole ? air : obsidianMarble);
			}
		}
		// Уютная мраморно-золотая кабина лифта прямо за северными золотыми дверями (z = Z0-4..Z0-1)
		for (int dx = -2; dx <= 2; dx++) {
			for (int z = Z0 - 4; z <= Z0 - 1; z++) {
				boolean shell = Math.abs(dx) == 2 || z == Z0 - 4;
				set(l, CX + dx, FLOOR - 1, z, black);
				set(l, CX + dx, FLOOR, z, shell ? obsidianMarble : (dx == 0 ? rubyVelvet : blackMarble));
				for (int y = FLOOR + 1; y <= FLOOR + 3; y++) {
					if (shell) set(l, CX + dx, y, z, y == FLOOR + 1 ? dadoRail : gildedPanel);
					else set(l, CX + dx, y, z, air);
				}
				set(l, CX + dx, FLOOR + 4, z, (dx == 0 && z == Z0 - 2) ? frog : darkOak);
				set(l, CX + dx, FLOOR + 5, z, black);
			}
		}
		for (int dz = -19; dz <= -13; dz += 2) {
			setShaped(l, reshape, CX - 3, FLOOR + 1, CZ + dz, velvetRope);
			setShaped(l, reshape, CX + 3, FLOOR + 1, CZ + dz, velvetRope);
		}

		// 14. ЮГ: ПОРТАЛ БРОНИРОВАННОГО СЕЙФА «$10,000» + КОРИДОР В КОМНАТУ 6
		buildVaultFrame(l, state(l.getServer()).won);
		buildRoom6Stub(l);

		// Подгоняем стыки всей модульной мебели (диваны, барные стойки, канаты, столики, пилястры)
		for (int pass = 0; pass < 2; pass++) {
			for (BlockPos p : reshape) {
				BlockState cur = l.getBlockState(p);
				BlockState upd = Block.updateFromNeighbourShapes(cur, l, p);
				if (upd != cur) l.setBlock(p, upd, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
			}
		}

		// 15. Наши 3D-экспонаты (Люстра Ротонды, Лифт, Сейф, Рояль, Пальмы, Чаша, Звонок) + Краш-Ракета + живые NPC + таблички!
		Room5Crash.build(l);
		spawnDecorAndBank(l);

		VadimNaTrone.LOG.info("[room5] Люкс-Казино Вадима 45×45 (MineVegas + Хаб-люкс) построено за {} мс", System.currentTimeMillis() - t0);
	}

	private static void clearWallSlot(ServerLevel l, int x, int z, int dx, int dz, int len) {
		BlockState air = Blocks.AIR.defaultBlockState();
		for (int i = 0; i < len; i++) {
			for (int y = FLOOR + 4; y <= FLOOR + 7; y++) {
				set(l, x + dx * i, y, z + dz * i, air);
			}
		}
	}

	private static void buildCozyIsland(ServerLevel l, List<BlockPos> reshape, int cx, int cz, BlockState topLamp) {
		setShaped(l, reshape, cx, FLOOR + 1, cz, bs(l, "casinodeco:wood_table", "mcwfurnitures:dark_oak_end_table"));
		set(l, cx, FLOOR + 2, cz, topLamp);
		set(l, cx - 1, FLOOR + 1, cz, bs(l, "roulettecasino:casino_stool[facing=east]", "mcwfurnitures:dark_oak_stool_chair"));
		set(l, cx + 1, FLOOR + 1, cz, bs(l, "roulettecasino:casino_stool[facing=west]", "mcwfurnitures:dark_oak_stool_chair"));
	}

	private static void buildGiantDie(ServerLevel l, int x0, int y0, int z0, BlockState body, BlockState dot) {
		for (int dx = 0; dx < 3; dx++) for (int dy = 0; dy < 3; dy++) for (int dz = 0; dz < 3; dz++) {
			boolean pip = (dy == 2 && dx == 1 && dz == 1)
					|| (dz == 2 && ((dx == 0 && dy == 0) || (dx == 2 && dy == 2) || (dx == 1 && dy == 1)))
					|| (dx == 0 && ((dz == 0 && dy == 2) || (dz == 2 && dy == 0)));
			set(l, x0 + dx, y0 + dy, z0 + dz, pip ? dot : body);
		}
	}

	public static void buildVaultFrame(ServerLevel l, boolean open) {
		BlockState air = Blocks.AIR.defaultBlockState();
		BlockState blackMarble = bs(l, "casinodeco:gold_veined_black_marble", "minecraft:polished_blackstone");
		BlockState obsidian = bs(l, "casinodeco:obsidian_marble", "minecraft:polished_blackstone_bricks");
		for (int x = CX - 4; x <= CX + 4; x++) {
			for (int y = FLOOR + 1; y <= FLOOR + 6; y++) {
				boolean doorHole = Math.abs(x - CX) <= 2 && y <= FLOOR + 4;
				boolean frame = Math.abs(x - CX) == 3 || y == FLOOR + 5;
				if (doorHole) {
					set(l, x, y, Z1, open ? air : obsidian);
					set(l, x, y, Z1 + 1, open ? air : obsidian);
				} else {
					set(l, x, y, Z1, frame ? blackMarble : obsidian);
					set(l, x, y, Z1 + 1, obsidian);
				}
			}
		}
		vaultOpened = open;
		// Поворачиваем нашу 3D-дверь Сейфа (закрыта -> на портале; открыта -> распахнута вбок!)
		updateVaultDoorEntity(l, open);
	}

	private static void updateVaultDoorEntity(ServerLevel l, boolean open) {
		if (vaultDoorEnt == null || vaultDoorEnt.isRemoved()) return;
		vaultDoorEnt.setPosRotInterpolationDuration(8);
		vaultDoorEnt.setTransformationInterpolationDelay(0);
		vaultDoorEnt.setTransformationInterpolationDuration(8);
		if (open) {
			// ItemDisplay сам разворачивает модель на 180°, поэтому 180° = закрыто (штурвал на -Z в зал), 75° = распахнуто на -105° внутрь зала!
			vaultDoorEnt.setPos(CX + 2.40, FLOOR + 2.8, Z1 - 2.65);
			vaultDoorEnt.setTransformation(new Transformation(null, new Quaternionf().rotateY((float) Math.toRadians(75f)), new Vector3f(2.4f), null));
		} else {
			vaultDoorEnt.setPos(CX + 0.5, FLOOR + 2.8, Z1 - 0.35);
			vaultDoorEnt.setTransformation(new Transformation(null, new Quaternionf().rotateY((float) Math.toRadians(180f)), new Vector3f(2.4f), null));
		}
	}

	private static void setElevatorBarriers(ServerLevel l, boolean blocked) {
		BlockState st = blocked ? Blocks.BARRIER.defaultBlockState() : Blocks.AIR.defaultBlockState();
		for (int dx = -1; dx <= 1; dx++) {
			for (int y = FLOOR + 1; y <= FLOOR + 3; y++) {
				l.setBlock(new BlockPos(CX + dx, y, Z0), st, Block.UPDATE_ALL);
			}
		}
	}

	/** Плавно сдвигает две золотые створки лифта НАРУЖУ в стороны (0.0 = закрыты, 1.0 = разъехались в простенки). */
	private static void applyElevatorDoors(ServerLevel l, float openAmt) {
		// В ItemDisplay встроен поворот на 180° по Y, поэтому модель -X (elevator_left) стоит на мировом +X и уходит в +slide, а elevator_right — в -slide!
		double slide = Math.max(0.0, Math.min(1.0, openAmt)) * 1.55;
		if (elevatorLeftEnt != null && !elevatorLeftEnt.isRemoved()) {
			elevatorLeftEnt.setPosRotInterpolationDuration(2);
			elevatorLeftEnt.setPos(CX + 0.5 + slide, FLOOR + 2.1, Z0 + 0.88);
		}
		if (elevatorRightEnt != null && !elevatorRightEnt.isRemoved()) {
			elevatorRightEnt.setPosRotInterpolationDuration(2);
			elevatorRightEnt.setPos(CX + 0.5 - slide, FLOOR + 2.1, Z0 + 0.88);
		}
	}

	/** Полное восстановление ХП и сброс эффектов/инерции при переходе в Комнату 5 (с принудительной синхронизацией клиенту!). */
	private static void restoreFullHealth(ServerPlayer p) {
		p.fallDistance = 0f;
		p.setDeltaMovement(Vec3.ZERO);
		p.clearFire();
		p.removeAllEffects();
		p.setAbsorptionAmount(0f);
		p.setHealth(p.getMaxHealth());
		p.getFoodData().setFoodLevel(17);
		p.getFoodData().setSaturation(0f);
		p.resetSentInfo();
		p.connection.send(new ClientboundSetHealthPacket(p.getHealth(), 17, 0f));
	}

	/** Кинематографичный приезд из Комнаты 4: игроки появляются в кабине лифта в темноте → свет загорается → ДИНЬ! → разъезжаются золотые двери! */
	public static void startElevatorArrival(ServerLevel l, List<ServerPlayer> players) {
		if (bankBoard == null || bankBoard.isRemoved()) setup(l);
		elevatorTimer = 1;
		setElevatorBarriers(l, true);
		applyElevatorDoors(l, 0.0f);
		CState st = state(l.getServer());
		int goal = dayGoal(st.day);
		double[][] offs = {{0.0, 0.0}, {-0.65, -0.55}, {0.65, -0.55}, {0.0, -0.95}};
		int idx = 0;
		for (ServerPlayer p : players) {
			if (p.isPassenger()) p.stopRiding();
			Room4Final.deduplicateKnife(p);
			Room5Mine.stripMinePick(p);
			if (!p.isCreative()) p.setGameMode(GameType.ADVENTURE);
			double[] o = offs[idx++ % offs.length];
			p.teleportTo(l, LIFT_CABIN.x + o[0], LIFT_CABIN.y, LIFT_CABIN.z + o[1], Set.of(), 0f, 0f, true);
			restoreFullHealth(p);
			enteredHealthy.add(p.getUUID());
			if (!st.started.contains(p.getUUID().toString())) {
				st.started.add(p.getUUID().toString());
				st.setDirty();
				giveChips(p, START_CHIPS);
			}
			// Сразу очищаем любые подсказки из Комнаты 4 (про лифт/призрака) и шлём EV_LIFT_ARRIVAL (-1)!
			if (ServerPlayNetworking.canSend(p, HubPayloads.ZavodHint.TYPE)) {
				ServerPlayNetworking.send(p, new HubPayloads.ZavodHint(0, 0f));
			}
			if (ServerPlayNetworking.canSend(p, HubPayloads.Room5State.TYPE)) {
				ServerPlayNetworking.send(p, new HubPayloads.Room5State(
						money(p), st.bank, goal, EV_LIFT_ARRIVAL, 0, (taxTimer + 19) / 20, st.won, ""));
			}
		}
	}

	/** Глухой чёрный проход за открытым сейфом в Комнату 6 (без заглушек — шаг в темноту переносит в Клуб «ТРОН»!). */
	private static void buildRoom6Stub(ServerLevel l) {
		BlockState air = Blocks.AIR.defaultBlockState();
		BlockState black = Blocks.BLACK_CONCRETE.defaultBlockState();
		// Чистим всю старую область заглушки и строим герметичный чёрный портальный коридор за сейфом
		for (int x = CX - 6; x <= CX + 6; x++) {
			for (int z = Z1 + 2; z <= 40; z++) {
				for (int y = 62; y <= 70; y++) {
					boolean insidePassage = z >= Z1 + 2 && z <= Z1 + 7 && Math.abs(x - CX) <= 1 && y >= FLOOR + 1 && y <= FLOOR + 4;
					boolean passageShell = z >= Z1 + 2 && z <= Z1 + 8 && Math.abs(x - CX) <= 2 && y >= FLOOR && y <= FLOOR + 5;
					if (insidePassage) {
						set(l, x, y, z, air);
					} else if (passageShell) {
						set(l, x, y, z, black);
					} else {
						set(l, x, y, z, air);
					}
				}
			}
		}
		for (var e : l.getEntities(EntityType.TEXT_DISPLAY, en -> en.getTags().contains("vadim_r6_stub"))) e.discard();
	}

	// ======================================================================= дисплеи, наши 3D-экспонаты и живые NPC

	public static void setup(ServerLevel l) {
		clearEntities(l);
		spawnDecorAndBank(l);
		Room5Crash.setup(l);
		// Убеждаемся, что все 6 колонок MineVegas активированы после перезапуска сервера
		int[][] spks = {{X0 + 1, Z0 + 2}, {X1 - 1, Z0 + 2}, {X0 + 1, Z1 - 2}, {X1 - 1, Z1 - 2}, {X0 + 1, CZ}, {X1 - 1, CZ}};
		for (int[] sp : spks) {
			BlockPos pos = new BlockPos(sp[0], FLOOR + 7, sp[1]);
			try {
				if (l.getBlockEntity(pos) instanceof SpeakerBlockEntity be) {
					CasinoStation.get(l).enable(pos, l);
					be.refreshClock();
				}
			} catch (Throwable ignored) {}
		}
	}

	private static void clearEntities(ServerLevel l) {
		for (Entity e : live) if (e != null && !e.isRemoved()) e.discard();
		live.clear();
		bankBoard = null;
		statusBoard = null;
		vaultDoorEnt = null;
		elevatorLeftEnt = null;
		elevatorRightEnt = null;
		goldChipEnt = null;
		List<Entity> stale = new ArrayList<>();
		for (Entity e : l.getAllEntities()) if (e.getTags().contains(TAG)) stale.add(e);
		stale.forEach(Entity::discard);
	}

	static CroupierEntity spawnCroupier(ServerLevel l, double x, double y, double z, float yawDeg) {
		CroupierEntity c = ModEntities.CROUPIER.create(l, EntitySpawnReason.TRIGGERED);
		if (c == null) return null;
		c.setPos(x, y, z);
		c.setHomeYaw(yawDeg);
		c.addTag(TAG);
		live.add(c);
		l.addFreshEntity(c);
		return c;
	}

	static Display.ItemDisplay spawnModel(ServerLevel l, String modelId, double x, double y, double z, float yawDeg, float scale) {
		Display.ItemDisplay d = EntityType.ITEM_DISPLAY.create(l, EntitySpawnReason.TRIGGERED);
		if (d == null) return null;
		ItemStack st = new ItemStack(Items.PAPER);
		st.set(DataComponents.ITEM_MODEL, VadimNaTrone.id(modelId));
		d.setItemStack(st);
		d.setItemTransform(ItemDisplayContext.NONE);
		d.setBrightnessOverride(Brightness.FULL_BRIGHT);
		d.setViewRange(3.5f);
		d.setPos(x, y, z);
		d.setTransformation(new Transformation(null, new Quaternionf().rotateY((float) Math.toRadians(yawDeg)), new Vector3f(scale), null));
		d.addTag(TAG);
		live.add(d);
		l.addFreshEntity(d);
		return d;
	}

	private static void spawnDecorAndBank(ServerLevel l) {
		// 1. НАШИ 7 ФИРМЕННЫХ 3D-МОДЕЛЕЙ (Сейф, Лифт, Хрустальная Люстра Ротонды, Рояль, Пальмы, Чаша, Звонок!)
		// Главная 3-ярусная Хрустально-Золотая Люстра строго на цепи от купола (y_top=32 -> 74.0)
		spawnModel(l, "room5_grand_chandelier", CX + 0.5, 69.8, CZ + 0.5, 0f, 2.8f);
		// Арт-Деко Лифт «Этаж 5» на северной стене: неподвижная рама с циферблатом + 2 разъезжающиеся золотые створки!
		spawnModel(l, "room5_elevator_frame", CX + 0.5, FLOOR + 2.1, Z0 + 0.85, 0f, 2.2f);
		elevatorLeftEnt = spawnModel(l, "room5_elevator_left", CX + 0.5, FLOOR + 2.1, Z0 + 0.88, 0f, 2.2f);
		elevatorRightEnt = spawnModel(l, "room5_elevator_right", CX + 0.5, FLOOR + 2.1, Z0 + 0.88, 0f, 2.2f);
		applyElevatorDoors(l, elevatorTimer > 0 ? 0.0f : 1.0f);
		// Бронированный Сейф выхода на южной стене: отдельная неподвижная рама + 100% сплошная поворотная бронедверь (yaw=180 -> штурвал смотрит в зал)!
		spawnModel(l, "room5_vault_frame", CX + 0.5, FLOOR + 2.8, Z1 - 0.35, 180f, 2.4f);
		vaultDoorEnt = spawnModel(l, "room5_vault_door", CX + 0.5, FLOOR + 2.8, Z1 - 0.35, 180f, 2.4f);
		updateVaultDoorEntity(l, state(l.getServer()).won);
		// Концертный Рояль на красной сцене рядом с Баром «У Вадима»
		spawnModel(l, "room5_grand_piano", CX - 9.5, FLOOR + 1.725, CZ - 11.0, 35f, 1.45f);
		// Пальмы в мраморных кадках (фланки Лифта, Сейфа и углов зала)
		double[][] palms = {
				{CX - 4.5, Z0 + 2.5}, {CX + 5.5, Z0 + 2.5},
				{CX - 5.5, Z1 - 2.5}, {CX + 6.5, Z1 - 2.5},
				{X0 + 2.5, CZ - 12.5}, {X1 - 2.5, CZ + 19.5}
		};
		for (double[] pm : palms) spawnModel(l, "room5_palm_planter", pm[0], FLOOR + 1.775, pm[1], 0f, 1.55f);

		// 2. Живые NPC: Кассир в центральной VIP-кассе Банка + Бармен в Баре «У Вадима»
		spawnCroupier(l, CX + 0.5, FLOOR + 2.0, CZ + 0.5, 180f);
		spawnCroupier(l, CX - 15.0, FLOOR + 1.0, CZ - 18.0, 0f);

		// 3. Табло Банка Вадима над центральной кассой
		bankBoard = spawnText(l, CX + 0.5, FLOOR + 5.8, CZ + 0.5, 1.35f, Display.BillboardConstraints.VERTICAL);
		statusBoard = spawnText(l, CX + 0.5, FLOOR + 4.95, CZ + 0.5, 0.78f, Display.BillboardConstraints.VERTICAL);
		updateBankBoard(l.getServer());

		// 4. Интеракции VIP-Кассы (Банк, 3D-Чаша Кредита кровью, 3D-Звонок Выкупа, Каторга, Приёмка, Бар)
		spawnButton(l, BANK_BTN, CX + 0.5, FLOOR + 2.0, CZ + 0.5, 3.2f, 2.5f);
		spawnLabel(l, CX + 0.5, FLOOR + 4.3, CZ + 0.5,
				Component.literal("КАССА БАНКА (3 ДНЯ)\n").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
						.append(Component.literal("ПКМ: сдать 10 фиш. ($500) · Shift: 1 ($50)").withStyle(ChatFormatting.GRAY)));

		// 3D-Чаша «Кредит кровью» на западном столике подиума
		spawnModel(l, "room5_blood_chalice", CX - 3.5, FLOOR + 3.425, CZ + 0.5, 0f, 0.85f);
		spawnButton(l, BLOOD_BTN, CX - 3.5, FLOOR + 2.0, CZ + 0.5, 1.5f, 2.2f);
		spawnLabel(l, CX - 3.5, FLOOR + 4.35, CZ + 0.5,
				Component.literal("КРЕДИТ КРОВЬЮ\n").withStyle(ChatFormatting.RED, ChatFormatting.BOLD)
						.append(Component.literal("ПКМ: -3 сердца -> +6 фишек ($300) · Без регена!").withStyle(ChatFormatting.YELLOW)));

		// 3D-Звонок «Выкуп друга» на восточном столике подиума (1 раз на игрока!)
		spawnModel(l, "room5_revive_bell", CX + 4.5, FLOOR + 3.40, CZ + 0.5, 0f, 0.80f);
		spawnButton(l, REVIVE_BTN, CX + 4.5, FLOOR + 2.0, CZ + 0.5, 1.5f, 2.2f);
		spawnLabel(l, CX + 4.5, FLOOR + 4.35, CZ + 0.5,
				Component.literal("ВЫКУП ДРУГА\n").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
						.append(Component.literal("ПКМ: -10 фишек ($500) · 1 раз на игрока").withStyle(ChatFormatting.GRAY)));

		// Кнопка «Каторжные работы» (юго-запад ресепшена: добыча говна без монстров)
		spawnItemIcon(l, new ItemStack(Items.IRON_PICKAXE), CX - 3.5, FLOOR + 3.55, CZ + 2.5, 0.85f);
		spawnButton(l, MINE_BTN, CX - 3.5, FLOOR + 2.0, CZ + 2.5, 1.7f, 2.3f);
		spawnLabel(l, CX - 3.5, FLOOR + 4.35, CZ + 2.5,
				Component.literal("КАТОРЖНЫЕ РАБОТЫ\n").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
						.append(Component.literal("ПКМ: копать говно (" + Room5Mine.POOP_PER_CHIP + " говна = 1 фишка)").withStyle(ChatFormatting.YELLOW)));

		// Отдельная структура «Приёмка говна» (юго-восток ресепшена: сдача 5 говна = 1 фишка $50!)
		spawnItemIcon(l, new ItemStack(ru.vadim.block.Room3Blocks.GOVNO_ITEM), CX + 4.5, FLOOR + 3.50, CZ + 2.5, 0.85f);
		spawnButton(l, POOP_BTN, CX + 4.5, FLOOR + 2.0, CZ + 2.5, 1.9f, 2.3f);
		spawnLabel(l, CX + 4.5, FLOOR + 4.35, CZ + 2.5,
				Component.literal("ПРИЁМКА ГОВНА\n").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
						.append(Component.literal("ПКМ: сдать говно (" + Room5Mine.POOP_PER_CHIP + " шт. = 1 фишка / $" + CHIP_VALUE + ")").withStyle(ChatFormatting.YELLOW)));

		// Коктейль в Баре «У Вадима» (только скорость, без лечения!)
		spawnButton(l, BAR_BTN, CX - 15.0, FLOOR + 1.0, CZ - 15.8, 2.4f, 2.0f);
		spawnLabel(l, CX - 15.0, FLOOR + 3.35, CZ - 15.8,
				Component.literal("БАР «У ВАДИМА»\n").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD)
						.append(Component.literal("ПКМ: 2 фишки ($100) -> Скорость 60с").withStyle(ChatFormatting.GRAY)));
	}

	private static void spawnItemIcon(ServerLevel l, ItemStack stack, double x, double y, double z, float scale) {
		Display.ItemDisplay d = EntityType.ITEM_DISPLAY.create(l, EntitySpawnReason.TRIGGERED);
		if (d == null) return;
		d.setItemStack(stack);
		d.setItemTransform(ItemDisplayContext.NONE);
		d.setBillboardConstraints(Display.BillboardConstraints.VERTICAL);
		d.setBrightnessOverride(Brightness.FULL_BRIGHT);
		d.setPos(x, y, z);
		d.setTransformation(new Transformation(null, null, new Vector3f(scale), null));
		d.addTag(TAG);
		live.add(d);
		l.addFreshEntity(d);
	}

	static Display.TextDisplay spawnText(ServerLevel l, double x, double y, double z, float scale, Display.BillboardConstraints bb) {
		Display.TextDisplay t = EntityType.TEXT_DISPLAY.create(l, EntitySpawnReason.TRIGGERED);
		if (t == null) return null;
		t.setPos(x, y, z);
		t.setBillboardConstraints(bb);
		t.setBrightnessOverride(Brightness.FULL_BRIGHT);
		t.setBackgroundColor(0x99140B0A);
		t.setViewRange(2.8f);
		t.setTransformation(new Transformation(null, null, new Vector3f(scale), null));
		t.addTag(TAG);
		live.add(t);
		l.addFreshEntity(t);
		return t;
	}

	static void spawnLabel(ServerLevel l, double x, double y, double z, Component txt) {
		Display.TextDisplay t = spawnText(l, x, y, z, 0.62f, Display.BillboardConstraints.VERTICAL);
		if (t != null) t.setText(txt);
	}

	static Interaction spawnButton(ServerLevel l, String roleTag, double x, double y, double z, float w, float h) {
		Interaction in = EntityType.INTERACTION.create(l, EntitySpawnReason.TRIGGERED);
		if (in == null) return null;
		in.setPos(x, y, z);
		in.setWidth(w);
		in.setHeight(h);
		in.setResponse(true);
		in.addTag(TAG);
		in.addTag(roleTag);
		live.add(in);
		l.addFreshEntity(in);
		return in;
	}

	// ======================================================================= регистрация событий

	public static void register() {
		ServerTickEvents.END_SERVER_TICK.register(Room5::tick);
		ServerEntityEvents.ENTITY_LOAD.register((e, level) -> {
			if (level.dimension() != Places.ROOMS) return;
			if (e.getTags().contains("vadim_r6_stub")) { e.discard(); return; }
			// Физические фишки НЕ удаляем — их выдают автоматы MineVegas и игроки кидают друг другу!
			if (e.getTags().contains(TAG) && !live.contains(e)) e.discard();
		});
		UseEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
			if (level.dimension() != Places.ROOMS || hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
			if (!in(player)) return InteractionResult.PASS;
			if (level.isClientSide() || !(player instanceof ServerPlayer sp)) {
				if (entity instanceof net.minecraft.world.entity.player.Player && player.getMainHandItem().is(ModItems.CHIP)) {
					return InteractionResult.SUCCESS;
				}
				return InteractionResult.PASS;
			}
			boolean chipGift = entity instanceof ServerPlayer target && sp.getMainHandItem().is(ModItems.CHIP) && !target.isSpectator();
			boolean ownBtn = entity.getTags().contains(BANK_BTN) || entity.getTags().contains(BLOOD_BTN)
					|| entity.getTags().contains(REVIVE_BTN) || entity.getTags().contains(MINE_BTN)
					|| entity.getTags().contains(POOP_BTN) || entity.getTags().contains(BAR_BTN)
					|| entity.getTags().contains(GOLD_CHIP_TAG);
			if (!chipGift && !ownBtn) return InteractionResult.PASS;

			long now = level.getServer().getTickCount();
			if (now - lastInteract.getOrDefault(sp.getUUID(), -10L) < 5) return InteractionResult.SUCCESS;
			lastInteract.put(sp.getUUID(), now);

			if (chipGift) {
				giveChipsToFriend((ServerLevel) level, sp, (ServerPlayer) entity);
				return InteractionResult.SUCCESS;
			}
			if (entity.getTags().contains(BANK_BTN)) { depositBank((ServerLevel) level, sp); return InteractionResult.SUCCESS; }
			if (entity.getTags().contains(BLOOD_BTN)) { bloodLoan((ServerLevel) level, sp); return InteractionResult.SUCCESS; }
			if (entity.getTags().contains(REVIVE_BTN)) { buyRevive((ServerLevel) level, sp); return InteractionResult.SUCCESS; }
			if (entity.getTags().contains(MINE_BTN)) { Room5Mine.enter((ServerLevel) level, sp); return InteractionResult.SUCCESS; }
			if (entity.getTags().contains(POOP_BTN)) { depositPoop((ServerLevel) level, sp); return InteractionResult.SUCCESS; }
			if (entity.getTags().contains(BAR_BTN)) { buyCocktail((ServerLevel) level, sp); return InteractionResult.SUCCESS; }
			if (entity.getTags().contains(GOLD_CHIP_TAG)) { grabGoldChip((ServerLevel) level, sp); return InteractionResult.SUCCESS; }
			return InteractionResult.PASS;
		});
		ServerLivingEntityEvents.ALLOW_DEATH.register((e, src, amt) -> {
			if (!(e instanceof ServerPlayer p) || !in(p)) return true;
			onDeath(p);
			return false;
		});
		Room5Games.register();
	}

	// ======================================================================= экономика: ФИЗИЧЕСКИЕ фишки Вадима ($100/шт.)

	public static int countChips(ServerPlayer p) {
		int total = 0;
		for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
			ItemStack st = p.getInventory().getItem(i);
			if (st.is(ModItems.CHIP)) total += st.getCount();
		}
		return total;
	}

	public static int money(ServerPlayer p) { return countChips(p) * CHIP_VALUE; }

	public static void giveChips(ServerPlayer p, int count) {
		if (count <= 0) return;
		int left = count;
		while (left > 0) {
			int add = Math.min(64, left);
			ItemStack stack = new ItemStack(ModItems.CHIP, add);
			if (!p.getInventory().add(stack)) p.drop(stack, false);
			left -= add;
		}
	}

	public static boolean takeChips(ServerPlayer p, int count) {
		if (countChips(p) < count) return false;
		int left = count;
		for (int i = 0; i < p.getInventory().getContainerSize() && left > 0; i++) {
			ItemStack st = p.getInventory().getItem(i);
			if (!st.is(ModItems.CHIP)) continue;
			int take = Math.min(left, st.getCount());
			st.shrink(take);
			left -= take;
		}
		return true;
	}

	public static void clearChips(ServerPlayer p) {
		for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
			if (p.getInventory().getItem(i).is(ModItems.CHIP)) p.getInventory().setItem(i, ItemStack.EMPTY);
		}
	}

	public static int bank(MinecraftServer server) { return state(server).bank; }

	public static void addBank(ServerLevel l, int delta) {
		CState st = state(l.getServer());
		if (st.won) return;
		int goal = dayGoal(st.day);
		st.bank = Math.max(0, st.bank + delta);
		if (st.bank >= goal) {
			if (st.day < MAX_DAYS) {
				int doneDay = st.day;
				st.day++;
				st.bank = 0;
				taxTimer = TAX_PERIOD;
				st.setDirty();
				updateBankBoard(l.getServer());
				int nextGoal = dayGoal(st.day);
				notifyAll(l, "ДЕНЬ " + doneDay + " ЗАКРЫТ! ДЕНЬ " + st.day + "/" + MAX_DAYS + " · ЦЕЛЬ $" + nextGoal + "!");
				for (ServerPlayer p : playersInRoom5(l)) {
					p.connection.send(new ClientboundSoundPacket(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(SoundEvents.PLAYER_LEVELUP),
							SoundSource.MASTER, p.getX(), p.getEyeY(), p.getZ(), 1.0f, 1.15f, l.getRandom().nextLong()));
					p.displayClientMessage(Component.literal("Вадим доволен! День " + doneDay + " закрыт — переходим на День "
							+ st.day + "/" + MAX_DAYS + " (цель $" + nextGoal + ", аренда -$" + dayRent(st.day) + ")!")
							.withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD), false);
				}
				l.sendParticles(ParticleTypes.TOTEM_OF_UNDYING, CX + 0.5, FLOOR + 3.5, CZ + 0.5, 45, 1.2, 1.0, 1.2, 0.25);
				return;
			}
			st.bank = goal;
			st.setDirty();
			updateBankBoard(l.getServer());
			winCasino(l);
			return;
		}
		st.setDirty();
		updateBankBoard(l.getServer());
	}

	public static void notifyAll(ServerLevel l, String banner) {
		for (ServerPlayer p : playersInRoom5(l)) pendingBanner.put(p.getUUID(), banner);
	}

	public static void enter(ServerLevel l, ServerPlayer p) {
		Room4Final.deduplicateKnife(p);
		Room5Mine.stripMinePick(p);
		if (!p.isCreative()) p.setGameMode(GameType.ADVENTURE);
		p.teleportTo(l, SPAWN.x, SPAWN.y, SPAWN.z, Set.of(), 0f, 0f, true);
		restoreFullHealth(p);
		enteredHealthy.add(p.getUUID());
		CState st = state(l.getServer());
		if (!st.started.contains(p.getUUID().toString())) {
			st.started.add(p.getUUID().toString());
			st.setDirty();
			giveChips(p, START_CHIPS);
		}
		if (ServerPlayNetworking.canSend(p, HubPayloads.ZavodHint.TYPE)) {
			ServerPlayNetworking.send(p, new HubPayloads.ZavodHint(0, 0f));
		}
		pendingBanner.put(p.getUUID(), "КАЗИНО ВАДИМА · ДЕНЬ " + st.day + "/" + MAX_DAYS + " · ЦЕЛЬ $" + dayGoal(st.day) + "!");
	}

	private static void depositBank(ServerLevel l, ServerPlayer p) {
		CState st = state(l.getServer());
		if (st.won) {
			p.displayClientMessage(Component.literal("Сейф уже открыт — бегите на юг!").withStyle(ChatFormatting.GREEN), true);
			return;
		}
		int goal = dayGoal(st.day);
		int have = countChips(p);
		int want = p.isShiftKeyDown() ? 1 : 10;
		int needChips = Math.max(1, (goal - st.bank + CHIP_VALUE - 1) / CHIP_VALUE);
		int chips = Math.min(have, Math.min(want, needChips));
		if (chips <= 0) {
			p.displayClientMessage(Component.literal("Нет фишек! Возьми «Кредит кровью», сходи на «Каторжные работы» или попроси у друзей!").withStyle(ChatFormatting.RED), true);
			return;
		}
		takeChips(p, chips);
		int amt = chips * CHIP_VALUE;
		int prevDay = st.day;
		addBank(l, amt);
		l.playSound(null, CX + 0.5, FLOOR + 2.5, CZ + 0.5, SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.BLOCKS, 1.0f, 1.25f);
		l.sendParticles(new DustParticleOptions(0xFACC15, 1.4f), CX + 0.5, FLOOR + 3.2, CZ + 0.5, 18, 0.4, 0.4, 0.4, 0.05);
		if (st.day == prevDay && !st.won) {
			p.displayClientMessage(Component.literal("Сдано в Банк: " + chips + " фиш. (+$" + amt + ") · День " + st.day + "/" + MAX_DAYS + ": $" + st.bank + " / $" + goal)
					.withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD), true);
		}
	}

	private static void giveChipsToFriend(ServerLevel l, ServerPlayer from, ServerPlayer to) {
		int chips = Math.min(2, countChips(from));
		if (chips <= 0) return;
		takeChips(from, chips);
		giveChips(to, chips);
		int amt = chips * CHIP_VALUE;
		l.playSound(null, to.getX(), to.getY(), to.getZ(), SoundEvents.ITEM_PICKUP, SoundSource.PLAYERS, 0.8f, 1.4f);
		from.displayClientMessage(Component.literal("Передал " + chips + " фиш. ($" + amt + ") -> " + to.getName().getString()).withStyle(ChatFormatting.GREEN), true);
		to.displayClientMessage(Component.literal(from.getName().getString() + " передал тебе +" + chips + " фиш. ($" + amt + ")!").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD), true);
	}

	private static void bloodLoan(ServerLevel l, ServerPlayer p) {
		if (p.isSpectator()) return;
		giveChips(p, 6);
		l.playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.WITHER_HURT, SoundSource.PLAYERS, 0.7f, 0.7f);
		l.sendParticles(new DustParticleOptions(0xDC2626, 1.5f), p.getX(), p.getY() + 1.0, p.getZ(), 24, 0.4, 0.5, 0.4, 0.05);
		p.displayClientMessage(Component.literal("Кредит кровью: -3 сердца -> +6 фишек ($300)!").withStyle(ChatFormatting.RED, ChatFormatting.BOLD), true);
		p.hurtServer(l, l.damageSources().magic(), 6.0f);
	}

	private static void depositPoop(ServerLevel l, ServerPlayer p) {
		int rate = Room5Mine.POOP_PER_CHIP;
		int have = Room5Mine.countGovno(p);
		if (have < rate) {
			p.displayClientMessage(Component.literal("Нужно минимум " + rate + " говна на 1 фишку ($" + CHIP_VALUE + ")! Сейчас у тебя: " + have + " шт. — иди на Каторгу!")
					.withStyle(ChatFormatting.YELLOW), true);
			return;
		}
		int chips = Room5Mine.takePoopForChips(p, rate);
		if (chips <= 0) return;
		int spent = chips * rate;
		int rem = Room5Mine.countGovno(p);
		giveChips(p, chips);
		l.playSound(null, CX + 4.5, FLOOR + 2.6, CZ + 2.5, SoundEvents.COMPOSTER_FILL_SUCCESS, SoundSource.BLOCKS, 1.0f, 0.9f);
		l.playSound(null, CX + 4.5, FLOOR + 2.6, CZ + 2.5, SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.BLOCKS, 0.9f, 1.3f);
		l.sendParticles(new DustParticleOptions(0x4ADE80, 1.35f), CX + 4.5, FLOOR + 3.2, CZ + 2.5, 22, 0.35, 0.35, 0.35, 0.05);
		p.displayClientMessage(Component.literal("Сдано " + spent + " говна -> +" + chips + " фиш. ($" + (chips * CHIP_VALUE) + ")"
				+ (rem > 0 ? " · осталось " + rem + " говна" : "!"))
				.withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD), true);
	}

	private static void buyRevive(ServerLevel l, ServerPlayer p) {
		if (deadPlayers.isEmpty()) {
			p.displayClientMessage(Component.literal("Все живы — выкупать некого!").withStyle(ChatFormatting.GRAY), true);
			return;
		}
		CState st = state(l.getServer());
		UUID targetId = null;
		for (UUID id : deadPlayers) {
			if (!st.revivedOnce.contains(id.toString())) {
				targetId = id;
				break;
			}
		}
		if (targetId == null) {
			p.displayClientMessage(Component.literal("Упавшие игроки уже использовали свой единственный выкуп (1 раз на человека)!").withStyle(ChatFormatting.RED), true);
			return;
		}
		if (!takeChips(p, 10)) {
			p.displayClientMessage(Component.literal("Нужно 10 фишек ($500) на выкуп друга!").withStyle(ChatFormatting.RED), true);
			return;
		}
		deadPlayers.remove(targetId);
		st.revivedOnce.add(targetId.toString());
		st.setDirty();
		ServerPlayer target = l.getServer().getPlayerList().getPlayer(targetId);
		if (target != null) {
			if (!target.isCreative()) target.setGameMode(GameType.ADVENTURE);
			target.teleportTo(l, CX + 0.5, FLOOR + 2.0, CZ + 3.5, Set.of(), 180f, 0f, true);
			restoreFullHealth(target);
			l.sendParticles(ParticleTypes.TOTEM_OF_UNDYING, CX + 0.5, FLOOR + 2.8, CZ + 3.5, 30, 0.4, 0.5, 0.4, 0.15);
			l.playSound(null, CX + 0.5, FLOOR + 2.5, CZ + 3.5, SoundEvents.TOTEM_USE, SoundSource.PLAYERS, 0.9f, 1.0f);
			notifyAll(l, target.getName().getString() + " ВЫКУПЛЕН (БОЛЬШЕ ВЫКУПИТЬ НЕЛЬЗЯ)!");
		}
	}

	private static void buyCocktail(ServerLevel l, ServerPlayer p) {
		if (!takeChips(p, 2)) {
			p.displayClientMessage(Component.literal("Коктейль стоит 2 фишки ($100)!").withStyle(ChatFormatting.RED), true);
			return;
		}
		// Реген убран специально — чтобы игроки не абузили Кредит кровью через бар!
		p.addEffect(new MobEffectInstance(MobEffects.SPEED, 1200, 0, false, false));
		l.playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.GENERIC_DRINK.value(), SoundSource.PLAYERS, 0.9f, 1.1f);
		p.displayClientMessage(Component.literal("Фирменный коктейль Вадима! Ускорение на 60 сек!").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD), true);
	}

	private static void onDeath(ServerPlayer p) {
		ServerLevel l = (ServerLevel) p.level();
		CState st = state(l.getServer());
		p.setHealth(p.getMaxHealth());
		deadPlayers.add(p.getUUID());
		p.setGameMode(GameType.SPECTATOR);
		List<ServerPlayer> all = playersInRoom5(l);
		List<ServerPlayer> miners = Room5Mine.playersInMine(l);
		int alive = 0;
		for (ServerPlayer o : all) if (!deadPlayers.contains(o.getUUID()) && !o.isCreative()) alive++;
		for (ServerPlayer o : miners) if (!deadPlayers.contains(o.getUUID()) && !o.isCreative() && !o.isSpectator()) alive++;
		if (alive == 0) {
			notifyAll(l, "ВСЕ СГОРЕЛИ В ДОЛГАХ · КАЗИНО СБРОШЕНО!");
			resetAll(l);
			for (ServerPlayer o : all) {
				clearChips(o);
				Room5Mine.takeAllGovno(o);
				enter(l, o);
			}
			for (ServerPlayer o : miners) {
				clearChips(o);
				Room5Mine.takeAllGovno(o);
				enter(l, o);
			}
			return;
		}
		if (st.revivedOnce.contains(p.getUUID().toString())) {
			notifyAll(l, p.getName().getString() + " ПОГИБ НАВСЕГДА (ВЫКУП УЖЕ ИСПОЛЬЗОВАН)!");
			p.displayClientMessage(Component.literal("Ты уже был выкуплен 1 раз — больше возродиться в казино нельзя!").withStyle(ChatFormatting.RED, ChatFormatting.BOLD), false);
		} else {
			notifyAll(l, p.getName().getString() + " УПАЛ В ДОЛГИ · ВЫКУП 10 ФИШЕК (1 РАЗ)!");
		}
	}

	private static void winCasino(ServerLevel l) {
		CState st = state(l.getServer());
		st.won = true;
		st.setDirty();
		activeEvent = EV_NONE;
		eventTicks = 0;
		clearGoldChip();
		buildVaultFrame(l, true);
		updateBankBoard(l.getServer());
		notifyAll(l, "ВСЕ 3 ДНЯ ЗАКРЫТЫ! БРОНИРОВАННЫЙ СЕЙФ НА ЮГЕ ОТКРЫТ!");
		for (ServerPlayer p : playersInRoom5(l)) {
			p.connection.send(new ClientboundSoundPacket(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(SoundEvents.UI_TOAST_CHALLENGE_COMPLETE),
					SoundSource.MASTER, p.getX(), p.getEyeY(), p.getZ(), 1.0f, 1.0f, l.getRandom().nextLong()));
		}
		l.sendParticles(ParticleTypes.TOTEM_OF_UNDYING, CX + 0.5, FLOOR + 3.0, Z1 - 1.5, 80, 2.0, 2.0, 1.0, 0.3);
	}

	// ======================================================================= ивенты Вадима

	public static void triggerRandomEvent(ServerLevel l, int forced) {
		CState st = state(l.getServer());
		if (st.won) return;
		Random r = new Random();
		if (forced < 0 && st.bank > 0) {
			int take = Math.min(st.bank, dayRent(st.day));
			st.bank -= take;
			st.setDirty();
			updateBankBoard(l.getServer());
		}
		int ev = forced > 0 ? forced : (r.nextBoolean() ? EV_GOLD_CHIP : EV_BLACKOUT);
		activeEvent = ev;
		clearGoldChip();
		if (ev == EV_BLACKOUT) {
			eventTicks = 300;
			notifyAll(l, "СБОЙ ПРОВОДКИ КАЗИНО! ОСТОРОЖНО — ИСКРЫ!");
			soundAll(l, ModSounds.ROOM4_LIGHTS_OUT, 1.0f);
		} else {
			activeEvent = EV_GOLD_CHIP;
			eventTicks = 600;
			spawnGoldChip(l);
			notifyAll(l, "В ЗАЛЕ ПОЯВИЛАСЬ ЗОЛОТАЯ ФИШКА (+8 ФИШЕК / $400) — ХВАТАЙТЕ!");
			soundAll(l, SoundEvents.AMETHYST_BLOCK_CHIME, 1.3f);
		}
	}

	private static void spawnGoldChip(ServerLevel l) {
		clearGoldChip();
		Random r = new Random();
		double[][] spots = {
				{CX - 11.5, CZ - 7.5}, {CX + 10.5, CZ - 7.5}, {CX - 11.5, CZ + 6.5},
				{CX + 10.5, CZ + 5.5}, {CX - 6.5, CZ - 12.5}, {CX + 6.5, CZ + 11.5}
		};
		double[] s = spots[r.nextInt(spots.length)];
		Display.ItemDisplay d = EntityType.ITEM_DISPLAY.create(l, EntitySpawnReason.TRIGGERED);
		if (d == null) return;
		d.setItemStack(new ItemStack(ModItems.CHIP));
		d.setItemTransform(ItemDisplayContext.NONE);
		d.setBrightnessOverride(Brightness.FULL_BRIGHT);
		d.setGlowingTag(true);
		d.setPos(s[0], FLOOR + 1.9, s[1]);
		d.setTransformation(new Transformation(null, null, new Vector3f(1.45f), null));
		d.addTag(TAG);
		d.addTag(GOLD_CHIP_TAG);
		Interaction in = spawnButton(l, GOLD_CHIP_TAG, s[0], FLOOR + 1.0, s[1], 1.5f, 1.8f);
		live.add(d);
		l.addFreshEntity(d);
		goldChipEnt = new Entity[]{d, in};
	}

	private static void clearGoldChip() {
		if (goldChipEnt != null) {
			for (Entity e : goldChipEnt) if (e != null && !e.isRemoved()) { live.remove(e); e.discard(); }
			goldChipEnt = null;
		}
	}

	private static void grabGoldChip(ServerLevel l, ServerPlayer p) {
		if (goldChipEnt == null) return;
		Vec3 pos = goldChipEnt[0].position();
		clearGoldChip();
		activeEvent = EV_NONE;
		eventTicks = 0;
		giveChips(p, 8);
		l.sendParticles(ParticleTypes.TOTEM_OF_UNDYING, pos.x, pos.y, pos.z, 28, 0.5, 0.5, 0.5, 0.2);
		soundAll(l, SoundEvents.EXPERIENCE_ORB_PICKUP, 1.4f);
		notifyAll(l, p.getName().getString() + " ПОЙМАЛ ЗОЛОТУЮ ФИШКУ (+8 ФИШЕК / $400)!");
	}

	private static void soundAll(ServerLevel l, net.minecraft.sounds.SoundEvent ev, float pitch) {
		for (ServerPlayer p : playersInRoom5(l)) {
			p.connection.send(new ClientboundSoundPacket(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(ev),
					SoundSource.MASTER, p.getX(), p.getEyeY(), p.getZ(), 0.85f, pitch, l.getRandom().nextLong()));
		}
	}

	// ======================================================================= основной тик

	private static void tick(MinecraftServer server) {
		ServerLevel l = Places.rooms(server);
		if (l == null) return;
		if (!enteredHealthy.isEmpty()) {
			enteredHealthy.removeIf(id -> {
				ServerPlayer sp = server.getPlayerList().getPlayer(id);
				return sp == null || (!in(sp) && !Room5Mine.in(sp));
			});
		}
		List<ServerPlayer> here = playersInRoom5(l);
		if (here.isEmpty()) return;
		long now = server.getTickCount();
		CState st = state(server);

		// При любом новом входе в Комнату 5 (лифт из 4-й, телепорт, перезаход — кроме возврата с Каторги) сразу восстанавливаем 100% ХП!
		for (ServerPlayer p : here) {
			if (!p.isSpectator() && enteredHealthy.add(p.getUUID())) {
				restoreFullHealth(p);
			}
		}

		if (bankBoard == null || bankBoard.isRemoved()) setup(l);
		if (st.won != vaultOpened) buildVaultFrame(l, st.won);

		// Анимация прибытия лифта из Комнаты 4: пауза в темноте → свет загорается → ДИНЬ! → золотые двери разъезжаются!
		if (elevatorTimer > 0) {
			elevatorTimer++;
			if (elevatorTimer == 8) {
				l.playSound(null, LIFT_CABIN.x, LIFT_CABIN.y + 1.5, LIFT_CABIN.z, ModSounds.ZAVOD_HATCH_MOVE, SoundSource.BLOCKS, 0.7f, 0.72f);
			} else if (elevatorTimer == 14) {
				l.playSound(null, LIFT_CABIN.x, LIFT_CABIN.y + 1.5, LIFT_CABIN.z, SoundEvents.IRON_TRAPDOOR_CLOSE, SoundSource.BLOCKS, 0.85f, 0.6f);
			} else if (elevatorTimer == 32) {
				l.playSound(null, CX + 0.5, FLOOR + 2.5, Z0 + 0.5, SoundEvents.BELL_BLOCK, SoundSource.BLOCKS, 1.2f, 1.45f);
				l.playSound(null, CX + 0.5, FLOOR + 2.5, Z0 + 0.5, SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.BLOCKS, 0.9f, 1.55f);
				notifyAll(l, "ЭТАЖ 5 · КАЗИНО ВАДИМА!");
			} else if (elevatorTimer == 36) {
				l.playSound(null, CX + 0.5, FLOOR + 2.2, Z0 + 0.8, ModSounds.ZAVOD_HATCH_MOVE, SoundSource.BLOCKS, 0.85f, 1.15f);
				l.playSound(null, CX + 0.5, FLOOR + 2.2, Z0 + 0.8, SoundEvents.IRON_DOOR_OPEN, SoundSource.BLOCKS, 0.9f, 0.8f);
			}
			if (elevatorTimer >= 36 && elevatorTimer <= 64) {
				float t = (elevatorTimer - 36) / 28.0f;
				float ease = 1.0f - (1.0f - t) * (1.0f - t);
				applyElevatorDoors(l, ease);
			}
			if (elevatorTimer == 46) {
				setElevatorBarriers(l, false);
				for (ServerPlayer p : here) {
					if (!p.isSpectator() && p.getHealth() < p.getMaxHealth()) restoreFullHealth(p);
				}
				l.sendParticles(new DustParticleOptions(0xFACC15, 1.3f), CX + 0.5, FLOOR + 2.3, Z0 + 1.1, 28, 1.1, 0.9, 0.3, 0.04);
			}
			if (elevatorTimer >= 66) {
				elevatorTimer = 0;
				setElevatorBarriers(l, false);
				applyElevatorDoors(l, 1.0f);
			}
		}

		for (ServerPlayer p : here) {
			if (st.won && !p.isSpectator() && p.getZ() >= Z1 + 1.4 && Math.abs(p.getX() - (CX + 0.5)) <= 2.6) {
				// Прошли через открытый Сейф → попадаем в Комнату 6 «Клуб ТРОН»!
				Room6.enter(l, p);
				continue;
			}
			if (!p.isSpectator() && !p.isCreative() && now % 10 == 0) {
				// Держим голод строго на 17 (без насыщения): бегать можно, но авторегена здоровья от голода НЕТ!
				p.getFoodData().setFoodLevel(17);
				p.getFoodData().setSaturation(0f);
			}
			if (p.isSpectator() && !p.isCreative()) {
				double cx = Math.max(X0 + 1.0, Math.min(X1 - 1.0, p.getX()));
				double cz = Math.max(Z0 + 1.0, Math.min(Z1 - 1.0, p.getZ()));
				double cy = Math.max(FLOOR + 1.0, Math.min(CEIL - 1.5, p.getY()));
				if (cx != p.getX() || cz != p.getZ() || cy != p.getY()) p.teleportTo(l, cx, cy, cz, Set.of(), p.getYRot(), p.getXRot(), false);
			}
		}

		if (!st.won) {
			if (eventTicks > 0) {
				eventTicks--;
				if (activeEvent == EV_GOLD_CHIP && goldChipEnt != null && goldChipEnt[0] instanceof Display.ItemDisplay d) {
					d.setTransformation(new Transformation(null, new Quaternionf().rotateY((now * 0.14f) % 6.283f), new Vector3f(1.45f), null));
					if (now % 6 == 0) l.sendParticles(new DustParticleOptions(0xFACC15, 1.2f), d.getX(), d.getY(), d.getZ(), 3, 0.3, 0.3, 0.3, 0.02);
				}
				if (activeEvent == EV_BLACKOUT && now % 15 == 0) {
					Random r = new Random();
					ServerPlayer pick = here.get(r.nextInt(here.size()));
					l.sendParticles(ParticleTypes.ELECTRIC_SPARK, pick.getX() + r.nextDouble() * 4 - 2, FLOOR + 3.5, pick.getZ() + r.nextDouble() * 4 - 2, 12, 0.4, 0.4, 0.4, 0.15);
					l.playSound(null, pick.getX(), pick.getY(), pick.getZ(), ModSounds.ZAVOD_SPARK, SoundSource.BLOCKS, 0.7f, 1.1f);
				}
				if (eventTicks == 0) {
					activeEvent = EV_NONE;
					clearGoldChip();
				}
			}
			if (--taxTimer <= 0) {
				taxTimer = TAX_PERIOD;
				triggerRandomEvent(l, -1);
			}
		}

		if (now % 10 == 0) updateBankBoard(server);

		if (now % 4 == 0 || !pendingBanner.isEmpty()) {
			int evSec = (eventTicks + 19) / 20;
			int txSec = (taxTimer + 19) / 20;
			int curGoal = dayGoal(st.day);
			for (ServerPlayer p : here) {
				if (!ServerPlayNetworking.canSend(p, HubPayloads.Room5State.TYPE)) continue;
				String bn = pendingBanner.remove(p.getUUID());
				ServerPlayNetworking.send(p, new HubPayloads.Room5State(
						money(p), st.bank, curGoal, activeEvent, evSec, txSec, st.won, bn == null ? "" : bn));
			}
		}
	}

	private static void updateBankBoard(MinecraftServer server) {
		if (bankBoard == null || bankBoard.isRemoved()) return;
		CState st = state(server);
		int goal = dayGoal(st.day);
		bankBoard.setText(Component.literal("БАНК ВАДИМА · ДЕНЬ " + st.day + "/" + MAX_DAYS + "\n").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
				.append(Component.literal("$" + st.bank + " / $" + goal)
						.withStyle(st.won ? ChatFormatting.GREEN : ChatFormatting.YELLOW, ChatFormatting.BOLD)));
		if (statusBoard != null && !statusBoard.isRemoved()) {
			if (st.won) {
				statusBoard.setText(Component.literal("ВСЕ 3 ДНЯ ЗАКРЫТЫ · СЕЙФ ОТКРЫТ!").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD));
			} else if (activeEvent != EV_NONE) {
				String ev = activeEvent == EV_BLACKOUT ? "СБОЙ ПРОВОДКИ КАЗИНО" : "ИЩИТЕ ЗОЛОТУЮ ФИШКУ (+$400)!";
				statusBoard.setText(Component.literal(ev + " (" + ((eventTicks + 19) / 20) + "с)").withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD));
			} else {
				statusBoard.setText(Component.literal("Аренда (-$" + dayRent(st.day) + ") через " + ((taxTimer + 19) / 20) + "с").withStyle(ChatFormatting.GRAY));
			}
		}
	}

	static List<ServerPlayer> playersInRoom5(ServerLevel l) {
		List<ServerPlayer> out = new ArrayList<>();
		for (ServerPlayer p : l.players()) if (in(p)) out.add(p);
		return out;
	}

	public static void resetAll(ServerLevel l) {
		CState st = state(l.getServer());
		st.bank = 0;
		st.day = 1;
		st.won = false;
		st.started.clear();
		st.revivedOnce.clear();
		st.setDirty();
		deadPlayers.clear();
		enteredHealthy.clear();
		activeEvent = EV_NONE;
		eventTicks = 0;
		taxTimer = TAX_PERIOD;
		elevatorTimer = 0;
		setElevatorBarriers(l, false);
		applyElevatorDoors(l, 1.0f);
		clearGoldChip();
		buildVaultFrame(l, false);
		updateBankBoard(l.getServer());
		Room5Mine.setup(l);
		Room5Crash.reset(l);
	}

	public static void debugWin(ServerLevel l) {
		CState st = state(l.getServer());
		st.day = MAX_DAYS;
		st.setDirty();
		addBank(l, dayGoal(MAX_DAYS));
	}

	public static String debug(MinecraftServer server) {
		CState st = state(server);
		return "Казино Вадима: День " + st.day + "/" + MAX_DAYS + ", банк $" + st.bank + "/$" + dayGoal(st.day)
				+ ", фишка=$" + CHIP_VALUE + ", победа=" + st.won
				+ ", выкуплено=" + st.revivedOnce.size()
				+ ", ивент=" + activeEvent + " (" + eventTicks + "т), аренда -$" + dayRent(st.day) + " через " + (taxTimer / 20) + "с";
	}

	static CState state(MinecraftServer server) {
		return server.overworld().getDataStorage().computeIfAbsent(CState.TYPE);
	}

	static final class CState extends SavedData {
		static final Codec<CState> CODEC = RecordCodecBuilder.create(i -> i.group(
				Codec.INT.fieldOf("bank").forGetter(s -> s.bank),
				Codec.BOOL.fieldOf("won").forGetter(s -> s.won),
				Codec.STRING.listOf().optionalFieldOf("started", List.of()).forGetter(s -> new ArrayList<>(s.started)),
				Codec.STRING.listOf().optionalFieldOf("revived_once", List.of()).forGetter(s -> new ArrayList<>(s.revivedOnce)),
				Codec.INT.optionalFieldOf("day", 1).forGetter(s -> s.day)
		).apply(i, (b, w, st, rv, dy) -> {
			CState s = new CState();
			s.bank = b;
			s.won = w;
			s.started.addAll(st);
			s.revivedOnce.addAll(rv);
			s.day = Math.max(1, Math.min(MAX_DAYS, dy));
			return s;
		}));
		static final SavedDataType<CState> TYPE = new SavedDataType<>("vadim_room5_casino_v2", CState::new, CODEC, null);
		int bank = 0;
		int day = 1;
		boolean won = false;
		final Set<String> started = new HashSet<>();
		final Set<String> revivedOnce = new HashSet<>();
	}
}
