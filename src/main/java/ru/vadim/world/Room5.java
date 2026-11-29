package ru.vadim.world;

import com.mojang.math.Transformation;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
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
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.LightBlock;
import net.minecraft.world.level.block.StairBlock;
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
 * Комната 5 «Казино Вадима» (этап 8 — визуальная переработка с мебелью/светом Macaw's, кастомными 3D-моделями и NPC):
 * Зал 45×45×12 (x 400..444, z −22..22, пол 63, потолок 75, купол 78):
 *  - Одобренные Димой полы (бордово-золотой и сине-золотой ковёр), мраморные колонны, бархатные красные шторы,
 *    золотые люстры Macaw's на цепях прямо от балок купола, настенные гирлянды, VIP-лаунжи с диванами и столиками,
 *    4 колонки по углам (играет джаз из колонок, как в баре) и пылинки в воздухе!
 *  - В центре: восьмиугольная VIP-Касса «БАНК ВАДИМА» со стойкой dark_oak_counter, золотой решёткой,
 *    живым NPC-Кассиром, 3D-чашей «Кредит кровью» слева и 3D-звонком «Выкуп друга» справа.
 */
public final class Room5 {
	public static final int X0 = 400, X1 = 444, Z0 = -22, Z1 = 22;
	public static final int CX = 422, CZ = 0;
	public static final int FLOOR = 63, CEIL = 75, DOME = 78;
	public static final Vec3 SPAWN = new Vec3(CX + 0.5, FLOOR + 1, Z0 + 3.5);
	public static final Vec3 ROOM6_SPAWN = new Vec3(CX + 0.5, FLOOR + 1, 34.5);

	public static final int GOAL = 10_000;
	public static final int START_MONEY = 500;
	public static final int TAX_PERIOD = 1800; // 90 секунд
	public static final int TAX_AMOUNT = 300;
	public static final int EV_NONE = 0, EV_GOLD_SLOTS = 1, EV_HOT_DUCKS = 2, EV_BLACKOUT = 3, EV_GOLD_CHIP = 4;

	static final String TAG = "vadim_r5";
	private static final String BANK_BTN = "vadim_r5_bank", BLOOD_BTN = "vadim_r5_blood",
			REVIVE_BTN = "vadim_r5_revive", BAR_BTN = "vadim_r5_bar", GOLD_CHIP_TAG = "vadim_r5_gchip";

	static final List<Entity> live = new ArrayList<>();
	private static Display.TextDisplay bankBoard;
	private static Display.TextDisplay statusBoard;
	private static Entity[] goldChipEnt;
	private static int activeEvent = EV_NONE;
	private static int eventTicks = 0;
	private static int taxTimer = TAX_PERIOD;
	private static final Set<UUID> deadPlayers = new HashSet<>();
	private static final Map<UUID, Long> luckUntil = new HashMap<>();
	private static final Map<UUID, String> pendingBanner = new HashMap<>();
	private static final Map<UUID, Long> lastInteract = new HashMap<>();
	private static boolean vaultOpened = false;

	private Room5() {}

	public static boolean inRoom5(double x, double z) {
		return x >= X0 - 1.0 && x <= X1 + 1.0 && z >= Z0 - 1.0 && z <= Z1 + 2.5;
	}

	public static boolean in(Entity e) {
		return e.level().dimension() == Places.ROOMS && inRoom5(e.getX(), e.getZ());
	}

	public static int activeEvent() { return activeEvent; }
	public static boolean hasLuck(UUID id, MinecraftServer server) { return luckUntil.getOrDefault(id, 0L) > server.getTickCount(); }

	// ======================================================================= хелпер для блоков Macaw's (как в Bar.java)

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
		set(l, x, y, z, st);
		reshape.add(new BlockPos(x, y, z));
	}

	// ======================================================================= постройка зала 45×45

	public static void build(ServerLevel l) {
		long t0 = System.currentTimeMillis();
		clearEntities(l);
		List<BlockPos> reshape = new ArrayList<>();

		BlockState air = Blocks.AIR.defaultBlockState();
		BlockState black = Blocks.BLACK_CONCRETE.defaultBlockState();
		BlockState carpet = Room5Blocks.CARPET.defaultBlockState();
		BlockState carpetAlt = Room5Blocks.CARPET_ALT.defaultBlockState();
		BlockState wall = Room5Blocks.WALL.defaultBlockState();
		BlockState trim = Room5Blocks.WALL_TRIM.defaultBlockState();
		BlockState neonP = Room5Blocks.NEON_PURPLE.defaultBlockState();
		BlockState neonG = Room5Blocks.NEON_GOLD.defaultBlockState();
		BlockState gold = Blocks.GOLD_BLOCK.defaultBlockState();
		BlockState quartz = Blocks.QUARTZ_PILLAR.defaultBlockState();
		BlockState smoothQ = Blocks.SMOOTH_QUARTZ.defaultBlockState();
		BlockState darkOak = Blocks.DARK_OAK_PLANKS.defaultBlockState();
		BlockState darkLog = Blocks.STRIPPED_DARK_OAK_LOG.defaultBlockState();
		BlockState purpConc = Blocks.PURPLE_CONCRETE.defaultBlockState();
		BlockState goldChain = bs(l, "mcwlights:golden_chain[axis=y]", "minecraft:iron_chain");
		BlockState goldChand = bs(l, "mcwlights:golden_chandelier", "minecraft:lantern[hanging=true]");
		BlockState smallChand = bs(l, "mcwlights:copper_small_chandelier", "minecraft:lantern[hanging=true]");
		BlockState candle3 = bs(l, "mcwlights:golden_triple_candle_holder", "minecraft:candle[candles=3,lit=true]");
		BlockState tavernLamp = bs(l, "mcwlights:tavern_lantern[hanging=true]", "minecraft:lantern[hanging=true]");

		// 1. Внешняя оболочка 45×45, одобренные полы и кессонный потолок с куполом
		for (int x = X0 - 1; x <= X1 + 1; x++) {
			for (int z = Z0 - 1; z <= Z1 + 1; z++) {
				boolean border = x < X0 || x > X1 || z < Z0 || z > Z1;
				set(l, x, FLOOR - 1, z, black);
				set(l, x, DOME + 1, z, black);
				if (border) {
					for (int y = FLOOR; y <= DOME; y++) set(l, x, y, z, black);
					continue;
				}
				// Полы (одобрены Димой — оставляем!)
				boolean inSlots = x <= X0 + 8 && z >= -14 && z <= 14;
				boolean inBj = x >= X1 - 9 && z >= -14 && z <= 14;
				boolean inWheel = x <= CX - 7 && z >= 10;
				boolean inDuck = x >= CX + 5 && z >= 10;
				boolean runner = Math.abs(x - CX) <= 2;
				BlockState fl = runner ? Blocks.RED_WOOL.defaultBlockState()
						: (inSlots || inBj || inWheel || inDuck) ? carpetAlt : carpet;
				if (Math.abs(x - CX) == 3) fl = gold;
				set(l, x, FLOOR, z, fl);

				boolean isWall = x == X0 || x == X1 || z == Z0 || z == Z1;
				double distC = Math.hypot(x - CX, z - CZ);
				int ceilY = distC <= 13.5 ? DOME : CEIL;
				for (int y = FLOOR + 1; y <= DOME; y++) {
					if (isWall) {
						if (y <= FLOOR + 2) set(l, x, y, z, trim);
						else if (y == CEIL - 1) set(l, x, y, z, ((x + z) % 3 == 0) ? neonP : neonG);
						else if (y < CEIL) set(l, x, y, z, wall);
						else set(l, x, y, z, black);
					} else if (y < ceilY) {
						set(l, x, y, z, air);
					} else if (y == ceilY) {
						// Купол: фиолетовая неоновая полоса по кромке, золотой кант и тёмное дерево/обсидиан
						if (distC <= 13.5 && distC >= 11.4) set(l, x, y, z, neonP);
						else if (distC <= 6.8 && distC >= 5.5) set(l, x, y, z, neonG);
						else if (distC <= 13.5) set(l, x, y, z, (x == CX || z == CZ) ? darkOak : purpConc);
						else {
							boolean beam = ((x - X0) % 7 == 0) || ((z - Z0) % 7 == 0);
							set(l, x, y, z, beam ? darkOak : Blocks.POLISHED_BLACKSTONE.defaultBlockState());
						}
					} else {
						set(l, x, y, z, black);
					}
				}
				// Стена перехода купола (y 75..77)
				if (!isWall && distC > 12.6 && distC <= 14.3) {
					for (int y = CEIL; y < DOME; y++) set(l, x, y, z, y == CEIL ? neonP : smoothQ);
				}
			}
		}

		// 2. Потолочные балки под куполом и НАСТОЯЩИЕ люстры Macaw's НА ЗОЛОТЫХ ЦЕПЯХ (ничего не висит в воздухе!)
		for (int d = -12; d <= 12; d++) {
			set(l, CX + d, DOME - 1, CZ, darkOak);
			set(l, CX, DOME - 1, CZ + d, darkOak);
		}
		// Главная центральная люстра (золотая цепь с потолка y=77 до 73 -> золотая люстра Macaw's на 72)
		for (int y = 73; y <= DOME - 1; y++) set(l, CX, y, CZ, goldChain);
		set(l, CX, 72, CZ, goldChand);
		// 4 симметричные люстры вокруг купола (цепь от y=77 до 74 -> люстра на 73)
		for (int[] off : new int[][]{{-6, -6}, {6, -6}, {-6, 6}, {6, 6}}) {
			for (int y = 74; y <= DOME - 1; y++) set(l, CX + off[0], y, CZ + off[1], goldChain);
			set(l, CX + off[0], 73, CZ + off[1], goldChand);
		}
		// 4 люстры в основных крыльях зала (цепь от потолка y=74 до 73 -> люстра на 72)
		for (int[] off : new int[][]{{-14, -14}, {14, -14}, {-14, 14}, {14, 14}, {-15, 0}, {15, 0}}) {
			set(l, CX + off[0], CEIL - 1, CZ + off[1], goldChain);
			set(l, CX + off[0], CEIL - 2, CZ + off[1], goldChain);
			set(l, CX + off[0], CEIL - 3, CZ + off[1], smallChand);
		}

		// Ровный тёплый невидимый свет по всему залу 45×45
		for (int gx = X0 + 4; gx <= X1 - 4; gx += 6) {
			for (int gz = Z0 + 4; gz <= Z1 - 4; gz += 6) {
				set(l, gx, 71, gz, Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 15));
				set(l, gx, 67, gz, Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 14));
			}
		}

		// 3. 8 мраморных колонн с золотыми капителями + настенные золотые подсвечники Macaw's
		int[][] pillars = {
				{CX - 11, CZ - 11}, {CX + 11, CZ - 11}, {CX - 11, CZ + 11}, {CX + 11, CZ + 11},
				{CX - 11, CZ}, {CX + 11, CZ}, {CX, CZ - 12}, {CX, CZ + 12}
		};
		for (int[] p : pillars) {
			int px = p[0], pz = p[1];
			set(l, px, FLOOR + 1, pz, gold);
			for (int y = FLOOR + 2; y <= CEIL - 2; y++) set(l, px, y, pz, quartz);
			set(l, px, CEIL - 1, pz, gold);
			// Настенные золотые бра на колоннах (прилегают к колонне, НЕ висят в воздухе!)
			set(l, px, FLOOR + 5, pz - 1, bs(l, "mcwlights:golden_wall_candle_holder[facing=north]", "minecraft:wall_torch[facing=north]"));
			set(l, px, FLOOR + 5, pz + 1, bs(l, "mcwlights:golden_wall_candle_holder[facing=south]", "minecraft:wall_torch[facing=south]"));
		}

		// 4. ГИРЛЯНДЫ СТРОГО НА СТЕНАХ + БАРХАТНЫЕ КРАСНЫЕ ШТОРЫ (mcwwindows:red_curtain + mcwholidays:string_lights)
		BlockState strSouth = bs(l, "mcwholidays:yellow_string_lights[facing=south,twinkle=true]", "minecraft:air");
		BlockState strNorth = bs(l, "mcwholidays:yellow_string_lights[facing=north,twinkle=true]", "minecraft:air");
		BlockState strEast = bs(l, "mcwholidays:yellow_string_lights[facing=east,twinkle=true]", "minecraft:air");
		BlockState strWest = bs(l, "mcwholidays:yellow_string_lights[facing=west,twinkle=true]", "minecraft:air");
		for (int x = X0 + 2; x <= X1 - 2; x++) {
			set(l, x, CEIL - 2, Z0 + 1, strSouth);
			set(l, x, CEIL - 2, Z1 - 1, strNorth);
		}
		for (int z = Z0 + 2; z <= Z1 - 2; z++) {
			set(l, X0 + 1, CEIL - 2, z, strEast);
			set(l, X1 - 1, CEIL - 2, z, strWest);
		}
		// Бархатные красные шторы вдоль всех 4 стен (на золотых карнизах!)
		for (int x : new int[]{X0 + 4, X0 + 15, X1 - 15, X1 - 4}) {
			placeCurtain(l, x, Z0 + 1, "south");
			placeCurtain(l, x, Z1 - 1, "north");
		}
		for (int z : new int[]{Z0 + 6, Z1 - 6}) {
			placeCurtain(l, X0 + 1, z, "east");
			placeCurtain(l, X1 - 1, z, "west");
		}

		// 5. 4 КОЛОНКИ (ModBlocks.SPEAKER) по углам зала — из них позиционно играет джаз (как в Баре Тимофея!)
		set(l, X0 + 1, FLOOR + 6, Z0 + 1, ModBlocks.SPEAKER.defaultBlockState().setValue(ModBlocks.Facing.FACING, Direction.SOUTH));
		set(l, X1 - 1, FLOOR + 6, Z0 + 1, ModBlocks.SPEAKER.defaultBlockState().setValue(ModBlocks.Facing.FACING, Direction.SOUTH));
		set(l, X0 + 1, FLOOR + 6, Z1 - 1, ModBlocks.SPEAKER.defaultBlockState().setValue(ModBlocks.Facing.FACING, Direction.NORTH));
		set(l, X1 - 1, FLOOR + 6, Z1 - 1, ModBlocks.SPEAKER.defaultBlockState().setValue(ModBlocks.Facing.FACING, Direction.NORTH));

		// 6. Центральный ВОСЬМИУГОЛЬНЫЙ VIP-ПОДИУМ «БАНК ВАДИМА» с реальной кассовой стойкой Macaw's!
		for (int x = CX - 4; x <= CX + 4; x++) {
			for (int z = CZ - 4; z <= CZ + 4; z++) {
				int manh = Math.abs(x - CX) + Math.abs(z - CZ);
				if (manh > 7) continue; // скруглённые углы — восьмиугольник!
				boolean rim = Math.abs(x - CX) == 4 || Math.abs(z - CZ) == 4 || manh == 7;
				set(l, x, FLOOR + 1, z, rim ? gold : Blocks.RED_WOOL.defaultBlockState());
				if (manh == 7) {
					// Золотые тумбы с канделябрами по углам восьмиугольника
					set(l, x, FLOOR + 2, z, darkLog);
					set(l, x, FLOOR + 3, z, candle3);
				}
			}
		}
		// 4 парадные лестницы на подиум
		for (int d = -1; d <= 1; d++) {
			set(l, CX + d, FLOOR + 1, CZ - 5, Blocks.SMOOTH_QUARTZ_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.SOUTH));
			set(l, CX + d, FLOOR + 1, CZ + 5, Blocks.SMOOTH_QUARTZ_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.NORTH));
			set(l, CX - 5, FLOOR + 1, CZ + d, Blocks.SMOOTH_QUARTZ_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.EAST));
			set(l, CX + 5, FLOOR + 1, CZ + d, Blocks.SMOOTH_QUARTZ_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.WEST));
		}
		// Настоящая кассовая будка Банка (П-образная стойка dark_oak_counter + решётка кассы + козырёк на столбиках)
		for (int x = CX - 1; x <= CX + 1; x++) {
			setShaped(l, reshape, x, FLOOR + 2, CZ - 1, bs(l, "mcwfurnitures:dark_oak_counter[facing=south]", "minecraft:dark_oak_planks"));
			setShaped(l, reshape, x, FLOOR + 2, CZ + 1, bs(l, "mcwfurnitures:dark_oak_counter[facing=north]", "minecraft:dark_oak_planks"));
			set(l, x, FLOOR + 4, CZ - 1, darkOak);
			set(l, x, FLOOR + 4, CZ + 1, darkOak);
			set(l, x, FLOOR + 4, CZ, neonG);
		}
		set(l, CX - 1, FLOOR + 3, CZ - 1, Blocks.IRON_BARS.defaultBlockState());
		set(l, CX + 1, FLOOR + 3, CZ - 1, Blocks.IRON_BARS.defaultBlockState());
		set(l, CX - 1, FLOOR + 3, CZ + 1, Blocks.IRON_BARS.defaultBlockState());
		set(l, CX + 1, FLOOR + 3, CZ + 1, Blocks.IRON_BARS.defaultBlockState());
		// Слева на подиуме: столик для 3D-чаши «Кредит кровью»; справа: столик для 3D-звонка «Выкуп друга»
		setShaped(l, reshape, CX - 3, FLOOR + 2, CZ, bs(l, "mcwfurnitures:dark_oak_end_table", "minecraft:dark_oak_planks"));
		setShaped(l, reshape, CX + 3, FLOOR + 2, CZ, bs(l, "mcwfurnitures:dark_oak_end_table", "minecraft:dark_oak_planks"));

		// 7. Бар «У Вадима» на северо-западе — настоящая мебель Macaw's, бутылки и фонари на балке!
		for (int x = X0 + 3; x <= X0 + 13; x++) {
			setShaped(l, reshape, x, FLOOR + 1, Z0 + 5, bs(l, "mcwfurnitures:dark_oak_counter[facing=south]", "minecraft:dark_oak_planks"));
			setShaped(l, reshape, x, FLOOR + 1, Z0 + 1, bs(l, "mcwfurnitures:dark_oak_drawer_counter[facing=south]", "minecraft:dark_oak_planks"));
			if (x % 2 == 0) set(l, x, FLOOR + 1, Z0 + 6, bs(l, "mcwfurnitures:dark_oak_stool_chair", "minecraft:dark_oak_stairs[facing=north]"));
			if (x % 3 == 0) set(l, x, FLOOR + 2, Z0 + 1, bs(l, "mcwholidays:three_potions[facing=south]", "minecraft:candle[candles=2,lit=true]"));
			// Балка над стойкой + подвесные фонари (крепятся к балке, НЕ висят в воздухе!)
			set(l, x, FLOOR + 5, Z0 + 5, darkOak);
		}
		for (int y = FLOOR + 2; y <= FLOOR + 5; y++) {
			set(l, X0 + 3, y, Z0 + 5, darkLog);
			set(l, X0 + 13, y, Z0 + 5, darkLog);
		}
		set(l, X0 + 6, FLOOR + 4, Z0 + 5, tavernLamp);
		set(l, X0 + 10, FLOOR + 4, Z0 + 5, tavernLamp);
		set(l, X0 + 8, FLOOR + 2, Z0 + 5, bs(l, "mcwholidays:pair_of_potions[facing=south]", "minecraft:brewing_stand"));
		set(l, X0 + 5, FLOOR + 2, Z0 + 5, candle3);
		set(l, X0 + 11, FLOOR + 2, Z0 + 5, candle3);

		// 8. 4 УЮТНЫЕ VIP-ЛАУНЖ ЗОНЫ с диванами Macaw's, кофейными столиками, креслами, свечами и бутылками!
		buildLounge(l, reshape, CX - 8, CZ - 15, "south");
		buildLounge(l, reshape, CX + 8, CZ - 15, "south");
		buildLounge(l, reshape, X0 + 10, CZ, "east");
		buildLounge(l, reshape, X1 - 10, CZ, "west");

		// 9. Гигантские игральные кости на северо-востоке (как на рефе 2!)
		buildGiantDie(l, X1 - 7, FLOOR + 1, Z0 + 3, Blocks.WHITE_CONCRETE.defaultBlockState(), Blocks.BLACK_CONCRETE.defaultBlockState());
		buildGiantDie(l, X1 - 6, FLOOR + 4, Z0 + 4, Blocks.RED_CONCRETE.defaultBlockState(), Blocks.WHITE_CONCRETE.defaultBlockState());

		// 10. Северная парадная арка входа из Комнаты 4
		for (int x = CX - 2; x <= CX + 2; x++) {
			for (int y = FLOOR + 1; y <= FLOOR + 4; y++) {
				if (Math.abs(x - CX) == 2 || y == FLOOR + 4) set(l, x, y, Z0, gold);
				else set(l, x, y, Z0, Blocks.IRON_BLOCK.defaultBlockState());
			}
		}

		// 11. Южный Золотой Сейф выхода + коридор в Комнату 6
		buildVaultFrame(l, state(l.getServer()).won);
		buildRoom6Stub(l);

		// 12. Конструкции 4 игр (с мебелью Macaw's!)
		Room5Games.buildStructures(l, reshape);

		// Подгоняем стыки всей мебели Macaw's (диваны, стойки, столики)
		for (int pass = 0; pass < 2; pass++) {
			for (BlockPos p : reshape) {
				BlockState cur = l.getBlockState(p);
				BlockState upd = Block.updateFromNeighbourShapes(cur, l, p);
				if (upd != cur) l.setBlock(p, upd, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
			}
		}

		// 13. Неоновые вывески, живые NPC и 3D-модели игр
		spawnDecorAndBank(l);
		Room5Games.spawnEntities(l);

		VadimNaTrone.LOG.info("[room5] Роскошное Казино Вадима 45×45 построено за {} мс", System.currentTimeMillis() - t0);
	}

	private static void placeCurtain(ServerLevel l, int x, int z, String facing) {
		BlockState rod = bs(l, "mcwwindows:golden_curtain_rod[facing=" + facing + "]", "minecraft:gold_block");
		BlockState curt = bs(l, "mcwwindows:red_curtain[facing=" + facing + "]", "minecraft:red_wool");
		set(l, x, FLOOR + 7, z, rod);
		for (int y = FLOOR + 3; y <= FLOOR + 6; y++) set(l, x, y, z, curt);
	}

	private static void buildLounge(ServerLevel l, List<BlockPos> reshape, int cx, int cz, String facing) {
		BlockState couch = bs(l, "mcwfurnitures:red_couch[facing=" + facing + "]", "minecraft:red_wool");
		BlockState table = bs(l, "mcwfurnitures:dark_oak_coffee_table", "minecraft:dark_oak_slab");
		BlockState pots = bs(l, "mcwholidays:three_potions[facing=" + facing + "]", "minecraft:candle[candles=2,lit=true]");
		BlockState candle = bs(l, "mcwlights:golden_double_candle_holder", "minecraft:candle[candles=2,lit=true]");
		if (facing.equals("south")) {
			for (int dx = -1; dx <= 1; dx++) setShaped(l, reshape, cx + dx, FLOOR + 1, cz, couch);
			setShaped(l, reshape, cx, FLOOR + 1, cz + 2, table);
			set(l, cx, FLOOR + 2, cz + 2, pots);
			setShaped(l, reshape, cx - 2, FLOOR + 1, cz + 1, bs(l, "mcwfurnitures:dark_oak_end_table", "minecraft:dark_oak_planks"));
			set(l, cx - 2, FLOOR + 2, cz + 1, candle);
		} else if (facing.equals("east")) {
			for (int dz = -1; dz <= 1; dz++) setShaped(l, reshape, cx, FLOOR + 1, cz + dz, couch);
			setShaped(l, reshape, cx + 2, FLOOR + 1, cz, table);
			set(l, cx + 2, FLOOR + 2, cz, candle);
		} else {
			for (int dz = -1; dz <= 1; dz++) setShaped(l, reshape, cx, FLOOR + 1, cz + dz, couch);
			setShaped(l, reshape, cx - 2, FLOOR + 1, cz, table);
			set(l, cx - 2, FLOOR + 2, cz, pots);
		}
	}

	private static void buildGiantDie(ServerLevel l, int x0, int y0, int z0, BlockState body, BlockState dot) {
		for (int dx = 0; dx < 3; dx++) for (int dy = 0; dy < 3; dy++) for (int dz = 0; dz < 3; dz++) {
			boolean centerFace = (dx == 1 && dy == 1) || (dx == 1 && dz == 1) || (dy == 1 && dz == 1);
			boolean cornerDots = (dx == 0 || dx == 2) && (dy == 0 || dy == 2) && dz == 2;
			set(l, x0 + dx, y0 + dy, z0 + dz, (centerFace || cornerDots) ? dot : body);
		}
	}

	public static void buildVaultFrame(ServerLevel l, boolean open) {
		vaultOpened = open;
		BlockState gold = Blocks.GOLD_BLOCK.defaultBlockState();
		BlockState neonG = Room5Blocks.NEON_GOLD.defaultBlockState();
		BlockState doorBlk = open ? Blocks.AIR.defaultBlockState() : Blocks.IRON_BLOCK.defaultBlockState();
		for (int x = CX - 3; x <= CX + 3; x++) {
			for (int y = FLOOR + 1; y <= FLOOR + 5; y++) {
				boolean frame = Math.abs(x - CX) == 3 || y == FLOOR + 5;
				set(l, x, y, Z1, frame ? ((x + y) % 2 == 0 ? gold : neonG) : doorBlk);
				if (!frame && open) set(l, x, y, Z1 + 1, Blocks.AIR.defaultBlockState());
				else if (!frame) set(l, x, y, Z1 + 1, Blocks.GOLD_BLOCK.defaultBlockState());
			}
		}
	}

	private static void buildRoom6Stub(ServerLevel l) {
		BlockState air = Blocks.AIR.defaultBlockState();
		BlockState gray = Blocks.GRAY_CONCRETE.defaultBlockState();
		BlockState smooth = Blocks.SMOOTH_STONE.defaultBlockState();
		for (int z = Z1 + 2; z <= 29; z++) {
			for (int x = CX - 2; x <= CX + 2; x++) {
				for (int y = FLOOR; y <= FLOOR + 5; y++) {
					boolean wall = Math.abs(x - CX) == 2 || y == FLOOR || y == FLOOR + 5;
					set(l, x, y, z, wall ? gray : air);
				}
			}
		}
		for (int x = CX - 6; x <= CX + 6; x++) for (int z = 29; z <= 40; z++) for (int y = 62; y <= 70; y++) {
			boolean shell = x == CX - 6 || x == CX + 6 || z == 29 || z == 40 || y == 62 || y == 70;
			if (z == 29 && Math.abs(x - CX) <= 1 && y >= 64 && y <= 67) set(l, x, y, z, air);
			else set(l, x, y, z, shell ? gray : (y == 63 ? smooth : air));
		}
		set(l, CX, 68, 34, Blocks.LANTERN.defaultBlockState().setValue(LanternBlock.HANGING, true));
		set(l, CX, 69, 34, Blocks.IRON_CHAIN.defaultBlockState());
		for (var e : l.getEntities(EntityType.TEXT_DISPLAY, en -> en.getTags().contains("vadim_r6_stub"))) e.discard();
		var t = EntityType.TEXT_DISPLAY.create(l, EntitySpawnReason.TRIGGERED);
		if (t != null) {
			t.setPos(CX + 0.5, 66.2, 39.2);
			t.setYRot(180f);
			t.setText(Component.literal("КОМНАТА 6\n").withColor(0xFACC15)
					.append(Component.literal("в разработке").withColor(0xA0A0A0)));
			t.setBackgroundColor(0);
			t.setTransformation(new Transformation(null, null, new Vector3f(1.6f), null));
			t.addTag("vadim_r6_stub");
			l.addFreshEntity(t);
		}
	}

	// ======================================================================= дисплеи, 3D-предметы подиума и живые NPC

	public static void setup(ServerLevel l) {
		clearEntities(l);
		spawnDecorAndBank(l);
		Room5Games.spawnEntities(l);
	}

	private static void clearEntities(ServerLevel l) {
		for (Entity e : live) if (e != null && !e.isRemoved()) e.discard();
		live.clear();
		bankBoard = null;
		statusBoard = null;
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
		d.setViewRange(3.0f);
		d.setPos(x, y, z);
		d.setTransformation(new Transformation(null, new Quaternionf().rotateY((float) Math.toRadians(yawDeg)), new Vector3f(scale), null));
		d.addTag(TAG);
		live.add(d);
		l.addFreshEntity(d);
		return d;
	}

	private static void spawnDecorAndBank(ServerLevel l) {
		// Неоновые вывески на стенах
		spawnModel(l, "room5_neon_crown", CX + 0.5, 70.6, Z1 - 0.14, 0f, 5.0f);
		spawnModel(l, "room5_neon_crown", X1 - 8.5, 70.2, Z0 + 0.16, 180f, 4.4f);
		spawnModel(l, "room5_neon_777", X0 + 0.16, 70.4, CZ + 0.5, -90f, 4.8f);
		spawnModel(l, "room5_neon_bj", X1 - 0.16, 70.4, CZ + 0.5, 90f, 4.8f);
		spawnModel(l, "room5_neon_wheel", X0 + 10.5, 71.0, Z1 - 0.16, 0f, 4.2f);
		spawnModel(l, "room5_neon_duck", X1 - 10.5, 71.0, Z1 - 0.16, 0f, 4.2f);

		// Живой NPC-Кассир внутри центральной VIP-кассы Банка + NPC-Бармен за баром!
		spawnCroupier(l, CX + 0.5, FLOOR + 2.0, CZ + 0.5, 180f);
		spawnCroupier(l, X0 + 8.5, FLOOR + 1.0, Z0 + 3.5, 0f);

		// Табло Банка Вадима прямо над козырьком кассы
		bankBoard = spawnText(l, CX + 0.5, FLOOR + 6.0, CZ + 0.5, 1.35f, Display.BillboardConstraints.VERTICAL);
		statusBoard = spawnText(l, CX + 0.5, FLOOR + 5.15, CZ + 0.5, 0.80f, Display.BillboardConstraints.VERTICAL);
		updateBankBoard(l.getServer());

		// Интеракции VIP-кассы (Банк, 3D-чаша Кредита кровью, 3D-звонок Выкупа)
		spawnButton(l, BANK_BTN, CX + 0.5, FLOOR + 2.0, CZ + 0.5, 2.4f, 2.4f);
		spawnLabel(l, CX + 0.5, FLOOR + 4.55, CZ + 0.5,
				Component.literal("КАССА БАНКА\n").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
						.append(Component.literal("ПКМ: внести $500 · Shift: $100").withStyle(ChatFormatting.GRAY)));

		// 3D-модель чаши «Кредит кровью» на столике слева
		spawnModel(l, "room5_blood_chalice", CX - 2.5, FLOOR + 3.42, CZ + 0.5, 0f, 0.9f);
		spawnButton(l, BLOOD_BTN, CX - 2.5, FLOOR + 2.0, CZ + 0.5, 1.3f, 2.0f);
		spawnLabel(l, CX - 2.5, FLOOR + 4.35, CZ + 0.5,
				Component.literal("КРЕДИТ КРОВЬЮ\n").withStyle(ChatFormatting.RED, ChatFormatting.BOLD)
						.append(Component.literal("ПКМ: -3 сердца -> +$500").withStyle(ChatFormatting.YELLOW)));

		// 3D-модель изумрудного звонка «Выкуп друга» на столике справа
		spawnModel(l, "room5_revive_bell", CX + 3.5, FLOOR + 3.35, CZ + 0.5, 0f, 0.85f);
		spawnButton(l, REVIVE_BTN, CX + 3.5, FLOOR + 2.0, CZ + 0.5, 1.3f, 2.0f);
		spawnLabel(l, CX + 3.5, FLOOR + 4.35, CZ + 0.5,
				Component.literal("ВЫКУП ДРУГА\n").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
						.append(Component.literal("ПКМ: -$500 -> воскресить").withStyle(ChatFormatting.GRAY)));

		// Коктейль удачи у бара
		spawnButton(l, BAR_BTN, X0 + 8.5, FLOOR + 1.0, Z0 + 5.5, 1.8f, 1.8f);
		spawnLabel(l, X0 + 8.5, FLOOR + 3.25, Z0 + 5.5,
				Component.literal("БАР · КОКТЕЙЛЬ УДАЧИ\n").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD)
						.append(Component.literal("ПКМ: $150 -> Удача + скорость 60с").withStyle(ChatFormatting.GRAY)));
	}

	static Display.TextDisplay spawnText(ServerLevel l, double x, double y, double z, float scale, Display.BillboardConstraints bb) {
		Display.TextDisplay t = EntityType.TEXT_DISPLAY.create(l, EntitySpawnReason.TRIGGERED);
		if (t == null) return null;
		t.setPos(x, y, z);
		t.setBillboardConstraints(bb);
		t.setBrightnessOverride(Brightness.FULL_BRIGHT);
		t.setBackgroundColor(0x9912080A);
		t.setViewRange(2.5f);
		t.setTransformation(new Transformation(null, null, new Vector3f(scale), null));
		t.addTag(TAG);
		live.add(t);
		l.addFreshEntity(t);
		return t;
	}

	static void spawnLabel(ServerLevel l, double x, double y, double z, Component txt) {
		Display.TextDisplay t = spawnText(l, x, y, z, 0.65f, Display.BillboardConstraints.VERTICAL);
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
			if (e instanceof ItemEntity ie && ie.getItem().is(ModItems.CHIP)) {
				ie.discard();
				return;
			}
			if (e.getTags().contains(TAG) && !live.contains(e)) e.discard();
		});
		UseEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
			if (level.dimension() != Places.ROOMS || hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
			if (!in(player)) return InteractionResult.PASS;
			if (level.isClientSide() || !(player instanceof ServerPlayer sp)) return InteractionResult.SUCCESS;
			long now = level.getServer().getTickCount();
			if (now - lastInteract.getOrDefault(sp.getUUID(), -10L) < 5) return InteractionResult.SUCCESS;
			lastInteract.put(sp.getUUID(), now);

			if (entity instanceof ServerPlayer target && sp.getMainHandItem().is(ModItems.CHIP) && !target.isSpectator()) {
				giveMoneyToFriend((ServerLevel) level, sp, target);
				return InteractionResult.SUCCESS;
			}
			if (entity.getTags().contains(BANK_BTN)) { depositBank((ServerLevel) level, sp); return InteractionResult.SUCCESS; }
			if (entity.getTags().contains(BLOOD_BTN)) { bloodLoan((ServerLevel) level, sp); return InteractionResult.SUCCESS; }
			if (entity.getTags().contains(REVIVE_BTN)) { buyRevive((ServerLevel) level, sp); return InteractionResult.SUCCESS; }
			if (entity.getTags().contains(BAR_BTN)) { buyCocktail((ServerLevel) level, sp); return InteractionResult.SUCCESS; }
			if (entity.getTags().contains(GOLD_CHIP_TAG)) { grabGoldChip((ServerLevel) level, sp); return InteractionResult.SUCCESS; }
			if (Room5Games.onInteract((ServerLevel) level, sp, entity)) return InteractionResult.SUCCESS;
			return InteractionResult.PASS;
		});
		ServerLivingEntityEvents.ALLOW_DEATH.register((e, src, amt) -> {
			if (!(e instanceof ServerPlayer p) || !in(p)) return true;
			onDeath(p);
			return false;
		});
		Room5Games.register();
	}

	// ======================================================================= экономика: деньги, банк, кредит кровью, выкуп

	public static int money(MinecraftServer server, UUID id) {
		CState st = state(server);
		return st.money.computeIfAbsent(id.toString(), k -> START_MONEY);
	}

	public static void addMoney(MinecraftServer server, UUID id, int delta) {
		CState st = state(server);
		int cur = st.money.computeIfAbsent(id.toString(), k -> START_MONEY);
		st.money.put(id.toString(), Math.max(0, cur + delta));
		st.setDirty();
	}

	public static boolean spendMoney(MinecraftServer server, UUID id, int amount) {
		if (money(server, id) < amount) return false;
		addMoney(server, id, -amount);
		return true;
	}

	public static int bank(MinecraftServer server) { return state(server).bank; }

	public static void addBank(ServerLevel l, int delta) {
		CState st = state(l.getServer());
		st.bank = Math.max(0, Math.min(GOAL, st.bank + delta));
		st.setDirty();
		updateBankBoard(l.getServer());
		if (st.bank >= GOAL && !st.won) {
			winCasino(l);
		}
	}

	public static void notifyAll(ServerLevel l, String banner) {
		for (ServerPlayer p : playersInRoom5(l)) pendingBanner.put(p.getUUID(), banner);
	}

	public static void enter(ServerLevel l, ServerPlayer p) {
		if (!p.isCreative()) p.setGameMode(GameType.ADVENTURE);
		p.teleportTo(l, SPAWN.x, SPAWN.y, SPAWN.z, Set.of(), 0f, 0f, true);
		p.fallDistance = 0;
		p.setHealth(p.getMaxHealth());
		ensureChipItem(p);
		money(l.getServer(), p.getUUID());
		pendingBanner.put(p.getUUID(), "КАЗИНО ВАДИМА · СОБЕРИТЕ $10 000 В БАНК!");
	}

	private static void ensureChipItem(ServerPlayer p) {
		if (p.isSpectator()) return;
		if (!p.getInventory().contains(new ItemStack(ModItems.CHIP))) {
			p.getInventory().add(new ItemStack(ModItems.CHIP));
		}
	}

	private static void depositBank(ServerLevel l, ServerPlayer p) {
		CState st = state(l.getServer());
		if (st.won) {
			p.displayClientMessage(Component.literal("Сейф уже открыт — бегите на юг!").withStyle(ChatFormatting.GREEN), true);
			return;
		}
		int cur = money(l.getServer(), p.getUUID());
		int want = p.isShiftKeyDown() ? 100 : 500;
		int amt = Math.min(cur, want);
		if (amt <= 0) {
			p.displayClientMessage(Component.literal("Нет фишек! Возьми «Кредит кровью» слева или попроси у друзей!").withStyle(ChatFormatting.RED), true);
			return;
		}
		int need = GOAL - st.bank;
		amt = Math.min(amt, need);
		spendMoney(l.getServer(), p.getUUID(), amt);
		addBank(l, amt);
		l.playSound(null, CX + 0.5, FLOOR + 2.5, CZ + 0.5, SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.BLOCKS, 1.0f, 1.25f);
		l.sendParticles(new DustParticleOptions(0xFACC15, 1.4f), CX + 0.5, FLOOR + 3.2, CZ + 0.5, 18, 0.4, 0.4, 0.4, 0.05);
		p.displayClientMessage(Component.literal("Внесено в Банк: +$" + amt + " (всего $" + st.bank + " / $" + GOAL + ")").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD), true);
	}

	private static void giveMoneyToFriend(ServerLevel l, ServerPlayer from, ServerPlayer to) {
		int amt = Math.min(200, money(l.getServer(), from.getUUID()));
		if (amt <= 0) {
			from.displayClientMessage(Component.literal("У тебя $0 — нечем делиться!").withStyle(ChatFormatting.RED), true);
			return;
		}
		spendMoney(l.getServer(), from.getUUID(), amt);
		addMoney(l.getServer(), to.getUUID(), amt);
		l.playSound(null, to.getX(), to.getY(), to.getZ(), SoundEvents.ITEM_PICKUP, SoundSource.PLAYERS, 0.8f, 1.4f);
		from.displayClientMessage(Component.literal("Передал $" + amt + " игроку " + to.getName().getString()).withStyle(ChatFormatting.GREEN), true);
		to.displayClientMessage(Component.literal(from.getName().getString() + " скинул тебе +$" + amt + "!").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD), true);
	}

	private static void bloodLoan(ServerLevel l, ServerPlayer p) {
		if (p.isSpectator()) return;
		addMoney(l.getServer(), p.getUUID(), 500);
		l.playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.WITHER_HURT, SoundSource.PLAYERS, 0.7f, 0.7f);
		l.sendParticles(new DustParticleOptions(0xDC2626, 1.5f), p.getX(), p.getY() + 1.0, p.getZ(), 24, 0.4, 0.5, 0.4, 0.05);
		p.displayClientMessage(Component.literal("Кредит кровью: -3 сердца -> +$500 фишек!").withStyle(ChatFormatting.RED, ChatFormatting.BOLD), true);
		p.hurtServer(l, l.damageSources().magic(), 6.0f);
	}

	private static void buyRevive(ServerLevel l, ServerPlayer p) {
		if (deadPlayers.isEmpty()) {
			p.displayClientMessage(Component.literal("Все живы — выкупать некого!").withStyle(ChatFormatting.GRAY), true);
			return;
		}
		if (!spendMoney(l.getServer(), p.getUUID(), 500)) {
			p.displayClientMessage(Component.literal("Нужно $500 на выкуп друга!").withStyle(ChatFormatting.RED), true);
			return;
		}
		UUID targetId = deadPlayers.iterator().next();
		deadPlayers.remove(targetId);
		ServerPlayer target = l.getServer().getPlayerList().getPlayer(targetId);
		if (target != null) {
			if (!target.isCreative()) target.setGameMode(GameType.ADVENTURE);
			target.setHealth(target.getMaxHealth());
			target.teleportTo(l, CX + 0.5, FLOOR + 2.0, CZ + 2.5, Set.of(), 180f, 0f, true);
			ensureChipItem(target);
			l.sendParticles(ParticleTypes.TOTEM_OF_UNDYING, CX + 0.5, FLOOR + 2.8, CZ + 2.5, 30, 0.4, 0.5, 0.4, 0.15);
			l.playSound(null, CX + 0.5, FLOOR + 2.5, CZ + 2.5, SoundEvents.TOTEM_USE, SoundSource.PLAYERS, 0.9f, 1.0f);
			notifyAll(l, target.getName().getString() + " ВЫКУПЛЕН ИЗ ДОЛГОВ!");
		}
	}

	private static void buyCocktail(ServerLevel l, ServerPlayer p) {
		if (!spendMoney(l.getServer(), p.getUUID(), 150)) {
			p.displayClientMessage(Component.literal("Коктейль Удачи стоит $150!").withStyle(ChatFormatting.RED), true);
			return;
		}
		luckUntil.put(p.getUUID(), l.getServer().getTickCount() + 1200L);
		p.addEffect(new MobEffectInstance(MobEffects.SPEED, 1200, 0, false, false));
		l.playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.GENERIC_DRINK.value(), SoundSource.PLAYERS, 0.9f, 1.1f);
		p.displayClientMessage(Component.literal("Коктейль Удачи! +шанс выигрыша и скорость на 60 с!").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD), true);
	}

	private static void onDeath(ServerPlayer p) {
		ServerLevel l = (ServerLevel) p.level();
		p.setHealth(p.getMaxHealth());
		deadPlayers.add(p.getUUID());
		p.setGameMode(GameType.SPECTATOR);
		List<ServerPlayer> all = playersInRoom5(l);
		int alive = 0;
		for (ServerPlayer o : all) if (!deadPlayers.contains(o.getUUID()) && !o.isCreative()) alive++;
		if (alive == 0) {
			notifyAll(l, "ВСЕ СГОРЕЛИ В ДОЛГАХ · КАЗИНО СБРОШЕНО!");
			resetAll(l);
			for (ServerPlayer o : all) enter(l, o);
			return;
		}
		notifyAll(l, p.getName().getString() + " УПАЛ В ДОЛГИ · ВЫКУП $500 В БАНКЕ!");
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
		notifyAll(l, "БАНК СОБРАН! ЗОЛОТОЙ СЕЙФ НА ЮГЕ ОТКРЫТ!");
		for (ServerPlayer p : playersInRoom5(l)) {
			p.connection.send(new ClientboundSoundPacket(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(SoundEvents.UI_TOAST_CHALLENGE_COMPLETE),
					SoundSource.MASTER, p.getX(), p.getEyeY(), p.getZ(), 1.0f, 1.0f, l.getRandom().nextLong()));
		}
		l.sendParticles(ParticleTypes.TOTEM_OF_UNDYING, CX + 0.5, FLOOR + 3.0, Z1 - 1.5, 80, 2.0, 2.0, 1.0, 0.3);
	}

	// ======================================================================= ивенты Вадима (Вариант A)

	public static void triggerRandomEvent(ServerLevel l, int forced) {
		CState st = state(l.getServer());
		if (st.won) return;
		Random r = new Random();
		if (forced < 0 && st.bank > 0) {
			int take = Math.min(st.bank, TAX_AMOUNT);
			st.bank -= take;
			st.setDirty();
			updateBankBoard(l.getServer());
		}
		int ev = forced > 0 ? forced : (1 + r.nextInt(4));
		activeEvent = ev;
		clearGoldChip();
		if (ev == EV_GOLD_SLOTS) {
			eventTicks = 800;
			notifyAll(l, "ЗОЛОТАЯ МИНУТА: ВСЕ СЛОТЫ ПЛАТЯТ x2!");
			soundAll(l, SoundEvents.BELL_BLOCK, 1.2f);
		} else if (ev == EV_HOT_DUCKS) {
			eventTicks = 1200;
			notifyAll(l, "ГОРЯЧИЕ УТКИ: ГОНКА ПЛАТИТ x5!");
			soundAll(l, SoundEvents.CHICKEN_AMBIENT, 1.4f);
		} else if (ev == EV_BLACKOUT) {
			eventTicks = 360;
			notifyAll(l, "СБОЙ ПРОВОДКИ КАЗИНО! ОСТОРОЖНО — ИСКРЫ!");
			soundAll(l, ModSounds.ROOM4_LIGHTS_OUT, 1.0f);
		} else if (ev == EV_GOLD_CHIP) {
			eventTicks = 500;
			spawnGoldChip(l);
			notifyAll(l, "В ЗАЛЕ ПОЯВИЛАСЬ ЗОЛОТАЯ ФИШКА (+$600) — ХВАТАЙТЕ!");
			soundAll(l, SoundEvents.AMETHYST_BLOCK_CHIME, 1.3f);
		}
	}

	private static void spawnGoldChip(ServerLevel l) {
		clearGoldChip();
		Random r = new Random();
		double[][] spots = {
				{CX - 14.5, CZ - 10.5}, {CX + 14.5, CZ - 10.5}, {CX - 14.5, CZ + 6.5},
				{CX + 14.5, CZ + 6.5}, {CX - 7.5, CZ - 9.5}, {CX + 7.5, CZ + 8.5}
		};
		double[] s = spots[r.nextInt(spots.length)];
		Display.ItemDisplay d = EntityType.ITEM_DISPLAY.create(l, EntitySpawnReason.TRIGGERED);
		if (d == null) return;
		d.setItemStack(new ItemStack(ModItems.CHIP));
		d.setItemTransform(ItemDisplayContext.NONE);
		d.setBrightnessOverride(Brightness.FULL_BRIGHT);
		d.setGlowingTag(true);
		d.setPos(s[0], FLOOR + 1.9, s[1]);
		d.setTransformation(new Transformation(null, null, new Vector3f(1.5f), null));
		d.addTag(TAG);
		d.addTag(GOLD_CHIP_TAG);
		Interaction in = spawnButton(l, GOLD_CHIP_TAG, s[0], FLOOR + 1.0, s[1], 1.4f, 1.8f);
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
		addMoney(l.getServer(), p.getUUID(), 600);
		l.sendParticles(ParticleTypes.TOTEM_OF_UNDYING, pos.x, pos.y, pos.z, 28, 0.5, 0.5, 0.5, 0.2);
		soundAll(l, SoundEvents.EXPERIENCE_ORB_PICKUP, 1.4f);
		notifyAll(l, p.getName().getString() + " ПОЙМАЛ ЗОЛОТУЮ ФИШКУ (+$600)!");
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
		List<ServerPlayer> here = playersInRoom5(l);
		if (here.isEmpty()) return;
		long now = server.getTickCount();
		CState st = state(server);

		if (bankBoard == null || bankBoard.isRemoved()) setup(l);
		if (st.won != vaultOpened) buildVaultFrame(l, st.won);

		for (ServerPlayer p : here) {
			if (p.isSpectator() && !p.isCreative()) {
				double cx = Math.max(X0 + 1.0, Math.min(X1 - 1.0, p.getX()));
				double cz = Math.max(Z0 + 1.0, Math.min(Z1 - 1.0, p.getZ()));
				double cy = Math.max(FLOOR + 1.0, Math.min(CEIL - 1.5, p.getY()));
				if (cx != p.getX() || cz != p.getZ() || cy != p.getY()) p.teleportTo(l, cx, cy, cz, Set.of(), p.getYRot(), p.getXRot(), false);
			} else if (now % 20 == 0) {
				ensureChipItem(p);
				money(server, p.getUUID());
			}
		}

		if (!st.won) {
			if (eventTicks > 0) {
				eventTicks--;
				if (activeEvent == EV_GOLD_CHIP && goldChipEnt != null && goldChipEnt[0] instanceof Display.ItemDisplay d) {
					d.setTransformation(new Transformation(null, new Quaternionf().rotateY((now * 0.14f) % 6.283f), new Vector3f(1.5f), null));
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

		Room5Games.tick(l, here, now);
		if (now % 10 == 0) updateBankBoard(server);

		if (now % 4 == 0 || !pendingBanner.isEmpty()) {
			int evSec = (eventTicks + 19) / 20;
			int txSec = (taxTimer + 19) / 20;
			for (ServerPlayer p : here) {
				if (!ServerPlayNetworking.canSend(p, HubPayloads.Room5State.TYPE)) continue;
				String bn = pendingBanner.remove(p.getUUID());
				ServerPlayNetworking.send(p, new HubPayloads.Room5State(
						money(server, p.getUUID()), st.bank, GOAL, activeEvent, evSec, txSec, st.won, bn == null ? "" : bn));
			}
		}
	}

	private static void updateBankBoard(MinecraftServer server) {
		if (bankBoard == null || bankBoard.isRemoved()) return;
		CState st = state(server);
		bankBoard.setText(Component.literal("БАНК ВАДИМА\n").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
				.append(Component.literal("$" + st.bank + " / $" + GOAL)
						.withStyle(st.won ? ChatFormatting.GREEN : ChatFormatting.YELLOW, ChatFormatting.BOLD)));
		if (statusBoard != null && !statusBoard.isRemoved()) {
			if (st.won) {
				statusBoard.setText(Component.literal("СЕЙФ НА ЮГЕ ОТКРЫТ!").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD));
			} else if (activeEvent != EV_NONE) {
				String ev = activeEvent == EV_GOLD_SLOTS ? "ЗОЛОТАЯ МИНУТА: СЛОТЫ x2"
						: activeEvent == EV_HOT_DUCKS ? "ГОРЯЧИЕ УТКИ: ГОНКА x5"
						: activeEvent == EV_BLACKOUT ? "СБОЙ ПРОВОДКИ КАЗИНО"
						: "ИЩИТЕ ЗОЛОТУЮ ФИШКУ (+$600)!";
				statusBoard.setText(Component.literal(ev + " (" + ((eventTicks + 19) / 20) + "с)").withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD));
			} else {
				statusBoard.setText(Component.literal("Аренда (-$300) через " + ((taxTimer + 19) / 20) + "с").withStyle(ChatFormatting.GRAY));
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
		st.won = false;
		st.money.clear();
		st.setDirty();
		deadPlayers.clear();
		luckUntil.clear();
		activeEvent = EV_NONE;
		eventTicks = 0;
		taxTimer = TAX_PERIOD;
		clearGoldChip();
		buildVaultFrame(l, false);
		Room5Games.resetAll(l);
		updateBankBoard(l.getServer());
	}

	public static void debugWin(ServerLevel l) { addBank(l, GOAL); }

	public static String debug(MinecraftServer server) {
		CState st = state(server);
		return "Казино Вадима: банк $" + st.bank + "/$" + GOAL + ", победа=" + st.won
				+ ", ивент=" + activeEvent + " (" + eventTicks + "т), аренда через " + (taxTimer / 20) + "с";
	}

	static CState state(MinecraftServer server) {
		return server.overworld().getDataStorage().computeIfAbsent(CState.TYPE);
	}

	static final class CState extends SavedData {
		static final Codec<CState> CODEC = RecordCodecBuilder.create(i -> i.group(
				Codec.INT.fieldOf("bank").forGetter(s -> s.bank),
				Codec.BOOL.fieldOf("won").forGetter(s -> s.won),
				Codec.unboundedMap(Codec.STRING, Codec.INT).fieldOf("money").forGetter(s -> s.money)
		).apply(i, (b, w, m) -> {
			CState s = new CState();
			s.bank = b;
			s.won = w;
			s.money.putAll(m);
			return s;
		}));
		static final SavedDataType<CState> TYPE = new SavedDataType<>("vadim_room5_casino", CState::new, CODEC, null);
		int bank = 0;
		boolean won = false;
		final Map<String, Integer> money = new HashMap<>();
	}
}
