package ru.vadim.world;

import com.mojang.math.Transformation;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Brightness;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Interaction;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.LightBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import ru.vadim.VadimNaTrone;
import ru.vadim.block.Room5Blocks;
import ru.vadim.entity.CrowdMemberEntity;
import ru.vadim.entity.ModEntities;
import ru.vadim.entity.VadimBossEntity;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Постройка Комнаты 6: Андеграунд-клуб «ТРОН» (37×37, x 600..636, z -18..18, y 63..75)
 * + Финальная дверь «ВЫЙДЕТ ТОЛЬКО ОДИН» + Комната-Пресс («Заглушка» 7×7, x 639..645, z -12..-6).
 *
 * Концертная сцена и интерьер v26:
 * - StageFX: настоящие потолочные фермы (stagefx:truss) + 8 подвижных DMX-прожекторов (moving_head_spotlight)
 * - Живой зацикленный концертный LED-экран 11×5.5 блоков (Room6LedScreen) позади Золотого Трона
 * - StageCraft 3D-оборудование: двойные 18" сабвуферы, подвесные линейные массивы (J-array), сценические
 *   мониторы-клинья, 4 спаркуляра холодных искр, 2 CO2-пушки, блайндеры на ферме, зеркальный диско-шар,
 *   силовое концертное ограждение фан-зоны, ТВ-камера, диджейская стойка, DMX-пульт, рэк-кейсы, барные стулья и VIP-диваны
 * - MineVegas + Macaw's: чёрный мрамор, бар с бутылками, лава-лампы, тяжёлые занавесы, витражи, люстры, решётка входа
 * - Комната 2 «Студия»: комбо «ВАДИМ-АМП», плакаты альбомов, платиновый диск, гитары.
 */
public final class Room6Arena {
	public static final int X0 = 600, X1 = 636, Z0 = -18, Z1 = 18;
	public static final int CX = 618, CZ = 0;
	public static final int FLOOR = 63, CEIL = 75;

	// Финальная дверь «ВЫЙДЕТ ТОЛЬКО ОДИН» на восточной стене и Комната-Пресс («Заглушка»)
	public static final int DOOR_X = X1; // x = 636, проём z = -10..-8, y = 64..67
	public static final int DOOR_Z = -9;
	public static final int PRESS_X0 = 639, PRESS_X1 = 645;
	public static final int PRESS_Z0 = -12, PRESS_Z1 = -6;
	public static final int PRESS_CEIL = 69;

	public static final Vec3 SPAWN = new Vec3(CX + 0.5, FLOOR + 1.0, Z1 - 2.5);
	/** Блоковые координаты 3 твёрдых стоек микрофонов игроков (на северном краю каждого светящегося круга). */
	public static final int[][] MIC_BLOCKS = {
			{CX - 4, CZ + 1},
			{CX, CZ + 3},
			{CX + 4, CZ + 1}
	};
	/** Точки стояния игроков — ровно по центру светящегося круга, в 1.05 блока ПОЗАДИ стойки (без клиппинга!). */
	public static final Vec3[] PLAYER_SPOTS = {
			new Vec3(CX - 4.0 + 0.5, FLOOR + 1.0, CZ + 2.55),
			new Vec3(CX + 0.5, FLOOR + 1.0, CZ + 4.55),
			new Vec3(CX + 4.0 + 0.5, FLOOR + 1.0, CZ + 2.55)
	};
	public static final Vec3 VADIM_POS = new Vec3(CX + 0.5, FLOOR + 3.0, Z0 + 5.55);
	public static final Vec3 PRESS_CENTER = new Vec3(642.5, FLOOR + 1.0, -8.5);

	private Room6Arena() {}

	private static BlockState bs(ServerLevel l, String spec, String fallback) {
		return Room5.bs(l, spec, fallback);
	}

	private static void set(ServerLevel l, int x, int y, int z, BlockState st) {
		l.setBlock(new BlockPos(x, y, z), st, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
	}

	private static void setReal(ServerLevel l, int x, int y, int z, BlockState st) {
		l.setBlock(new BlockPos(x, y, z), st, Block.UPDATE_ALL);
	}

	public static void build(ServerLevel l) {
		long t0 = System.currentTimeMillis();
		Random r = new Random(60606);
		BlockState air = Blocks.AIR.defaultBlockState();

		// 0. Очистка всей области (клуб + входной тамбур + пресс-комната)
		for (int x = X0 - 2; x <= PRESS_X1 + 2; x++) {
			for (int z = Z0 - 2; z <= Z1 + 6; z++) {
				for (int y = FLOOR - 1; y <= CEIL + 3; y++) {
					set(l, x, y, z, air);
				}
			}
		}

		// Палитра андеграунд-клуба (тёмный акустический бетон + сланец + мрамор MineVegas + фермы StageFX)
		BlockState black = Blocks.BLACK_CONCRETE.defaultBlockState();
		BlockState deepslate = Blocks.DEEPSLATE_BRICKS.defaultBlockState();
		BlockState polDeep = Blocks.POLISHED_DEEPSLATE.defaultBlockState();
		BlockState deepslateTile = Blocks.DEEPSLATE_TILES.defaultBlockState();
		BlockState gilded = Blocks.GILDED_BLACKSTONE.defaultBlockState();
		BlockState redNether = Blocks.RED_NETHER_BRICKS.defaultBlockState();
		BlockState netherBrick = Blocks.NETHER_BRICKS.defaultBlockState();
		BlockState darkCarpet = Blocks.RED_CARPET.defaultBlockState();
		BlockState blackCarpet = Blocks.BLACK_CARPET.defaultBlockState();

		BlockState blackMarble = bs(l, "casinodeco:gold_veined_black_marble", "minecraft:polished_blackstone");
		BlockState obsMarble = bs(l, "casinodeco:obsidian_marble", "minecraft:polished_blackstone_bricks");
		BlockState darkPillar = bs(l, "casinodeco:dark_oak_pilaster", "minecraft:polished_blackstone");
		BlockState neonPurple = Room5Blocks.NEON_PURPLE.defaultBlockState();
		BlockState neonGold = Room5Blocks.NEON_GOLD.defaultBlockState();
		BlockState truss = bs(l, "stagefx:truss", "minecraft:iron_bars");

		BlockState goldChain = bs(l, "mcwlights:golden_chain[axis=y]", "minecraft:iron_chain");
		BlockState ironChain = Blocks.IRON_CHAIN.defaultBlockState();
		BlockState redLight = bs(l, "mcwlights:red_ceiling_light[part=base,lit=true]", "minecraft:redstone_lamp[lit=true]");
		BlockState ironChandelier = bs(l, "mcwlights:iron_chandelier", "minecraft:lantern[hanging=true]");

		// 1. ОБОЛОЧКА ЗАЛА 37×37: полированный танцпол, андеграундный кирпич, матовый тёмный концертный потолок
		for (int x = X0 - 1; x <= X1 + 1; x++) {
			for (int z = Z0 - 1; z <= Z1 + 1; z++) {
				boolean border = x < X0 || x > X1 || z < Z0 || z > Z1;
				set(l, x, FLOOR - 1, z, black);
				set(l, x, CEIL + 1, z, black);
				if (border) {
					for (int y = FLOOR; y <= CEIL; y++) set(l, x, y, z, black);
					continue;
				}
				int dx = x - CX, dz = z - CZ;
				BlockState fl;
				if (Math.abs(dx) <= 1 && z >= Z0 + 9 && z <= Z1 - 1) {
					fl = obsMarble;
				} else if (dx * dx + dz * dz <= 72) {
					fl = ((x + z) & 1) == 0 ? polDeep : obsMarble;
				} else {
					fl = (r.nextInt(5) == 0) ? deepslate : deepslateTile;
				}
				set(l, x, FLOOR, z, fl);

				// Матовый концертный потолок (чтобы лучи StageFX светились максимально контрастно!)
				boolean rib = (Math.abs(dx) % 8 == 0) || (Math.abs(dz) % 8 == 0);
				set(l, x, CEIL, z, rib ? deepslateTile : black);

				// Андеграундные стены: мраморный цоколь + фактурный тёмный/красный кирпич
				if (x == X0 || x == X1 || z == Z0 || z == Z1) {
					for (int y = FLOOR + 1; y <= CEIL - 1; y++) {
						BlockState w;
						if (y == FLOOR + 1) w = blackMarble;
						else if (y == FLOOR + 2) w = obsMarble;
						else if (y == CEIL - 1) w = deepslateTile;
						else w = (r.nextInt(4) == 0) ? redNether : (r.nextInt(3) == 0 ? deepslate : netherBrick);
						set(l, x, y, z, w);
					}
				}
			}
		}

		// Красная ковровая дорожка от входа к центру баттл-ринга
		for (int z = CZ + 7; z <= Z1 - 1; z++) {
			for (int x = CX - 1; x <= CX + 1; x++) {
				set(l, x, FLOOR + 1, z, Math.abs(x - CX) == 1 ? blackCarpet : darkCarpet);
			}
		}

		// 2. РИТМИЧНЫЕ ПИЛЯСТРЫ, НАСТЕННЫЕ БРА И ПОДСВЕЧЕННЫЕ ВИТРАЖИ
		for (int p = -14; p <= 14; p += 7) {
			for (int side : new int[]{-1, 1}) {
				int wx = side < 0 ? X0 + 1 : X1 - 1;
				String face = side < 0 ? "east" : "west";
				if (side > 0 && Math.abs((CZ + p) - DOOR_Z) <= 3) continue;
				for (int y = FLOOR + 1; y <= CEIL - 1; y++) set(l, wx, y, CZ + p, y <= FLOOR + 2 ? blackMarble : darkPillar);
				set(l, wx + (side < 0 ? 1 : -1), FLOOR + 5, CZ + p,
						bs(l, "casinodeco:chandelier_wall_sconce[facing=" + face + "]",
								"mcwlights:iron_wall_candle_holder[facing=" + face + "]"));
				set(l, wx + (side < 0 ? 1 : -1), FLOOR + 6, CZ + p, Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 9));
			}
			if (Math.abs(p) > 3) {
				for (int y = FLOOR + 1; y <= CEIL - 1; y++) set(l, CX + p, y, Z1 - 1, darkPillar);
				set(l, CX + p, FLOOR + 5, Z1 - 2,
						bs(l, "casinodeco:chandelier_wall_sconce[facing=north]", "mcwlights:iron_wall_candle_holder[facing=north]"));
			}
		}
		BlockState redMosaic = bs(l, "mcwwindows:red_mosaic_glass[part=base]", "minecraft:red_stained_glass");
		BlockState purpleMosaic = bs(l, "mcwwindows:purple_mosaic_glass[part=base]", "minecraft:purple_stained_glass");
		for (int zOff : new int[]{-11, -4, 3, 10}) {
			for (int dy = 0; dy < 3; dy++) {
				set(l, X0, FLOOR + 6 + dy, CZ + zOff, dy == 1 ? purpleMosaic : redMosaic);
				set(l, X0 - 1, FLOOR + 6 + dy, CZ + zOff, neonPurple);
				if (Math.abs((CZ + zOff) - DOOR_Z) > 3) {
					set(l, X1, FLOOR + 6 + dy, CZ + zOff, dy == 1 ? redMosaic : purpleMosaic);
					set(l, X1 + 1, FLOOR + 6 + dy, CZ + zOff, neonPurple);
				}
			}
		}

		// 3. ГЛАВНАЯ КОНЦЕРТНАЯ СЦЕНА (z = Z0+1..Z0+8, x = CX-9..CX+9): 2-уровневый подиум, портал LED-экрана, занавесы!
		for (int x = CX - 9; x <= CX + 9; x++) {
			for (int z = Z0 + 1; z <= Z0 + 8; z++) {
				boolean edge = Math.abs(x - CX) == 9 || z == Z0 + 8;
				set(l, x, FLOOR + 1, z, edge ? gilded : blackMarble);
				if (Math.abs(x - CX) <= 5 && z <= Z0 + 6) {
					boolean topEdge = Math.abs(x - CX) == 5 || z == Z0 + 6;
					set(l, x, FLOOR + 2, z, topEdge ? gilded : obsMarble);
				}
			}
		}
		// Лестницы подъёма на сцену по бокам + золотая неоновая кромка спереди
		for (int x = CX - 8; x <= CX + 8; x++) {
			if (Math.abs(x - CX) <= 5) continue;
			set(l, x, FLOOR + 1, Z0 + 9, Blocks.POLISHED_BLACKSTONE_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.NORTH));
		}
		for (int x = CX - 4; x <= CX + 4; x++) {
			set(l, x, FLOOR + 1, Z0 + 8, (x & 1) == 0 ? neonGold : gilded);
		}
		// Матовый чёрный задник за живым LED-экраном Room6LedScreen (x = CX-5..CX+5, y = FLOOR+3..CEIL-2, z = Z0+1)
		for (int x = CX - 5; x <= CX + 5; x++) {
			for (int y = FLOOR + 3; y <= CEIL - 2; y++) {
				set(l, x, y, Z0 + 1, black);
			}
		}
		// Фермовый портал StageFX ровно по краям живого LED-экрана (z = Z0+2, чтобы экран Z0+2.08 был чисто в раме!)
		for (int y = FLOOR + 3; y <= CEIL - 1; y++) {
			set(l, CX - 6, y, Z0 + 1, truss);
			set(l, CX + 6, y, Z0 + 1, truss);
			set(l, CX - 6, y, Z0 + 2, truss);
			set(l, CX + 6, y, Z0 + 2, truss);
		}
		for (int x = CX - 6; x <= CX + 6; x++) {
			set(l, x, CEIL - 1, Z0 + 1, truss);
			set(l, x, CEIL - 1, Z0 + 2, truss);
		}
		// Тяжёлые бархатные занавесы Macaw's Windows по внешним кулисам сцены
		BlockState redCurt = bs(l, "mcwwindows:red_curtain[facing=south,tied=none]", "minecraft:red_wool");
		BlockState blkCurt = bs(l, "mcwwindows:black_curtain[facing=south,tied=none]", "minecraft:black_wool");
		for (int side : new int[]{-1, 1}) {
			for (int dx = 7; dx <= 9; dx++) {
				for (int y = FLOOR + 2; y <= CEIL - 2; y++) {
					set(l, CX + side * dx, y, Z0 + 1, (dx % 2 == 1) ? redCurt : blkCurt);
				}
			}
		}
		// Деликатная заполняющая подсветка трона и сцены (основной шоу-свет дают прожектора StageFX!)
		set(l, CX, FLOOR + 6, Z0 + 4, Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 12));
		set(l, CX - 5, FLOOR + 5, Z0 + 6, Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 10));
		set(l, CX + 5, FLOOR + 5, Z0 + 6, Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 10));

		// 4. ПРОФЕССИОНАЛЬНАЯ ПОТОЛОЧНАЯ ФЕРМОВАЯ СИСТЕМА STAGEFX + 8 DMX-ПРОЖЕКТОРОВ!
		// Две несущие вертикальные башни ферм на передних углах сцены (CX-9 и CX+9, z = Z0+7)
		for (int sx : new int[]{CX - 9, CX + 9}) {
			for (int y = FLOOR + 2; y <= CEIL - 2; y++) {
				set(l, sx, y, Z0 + 7, truss);
			}
		}
		// 2 горизонтальных пролётных моста ферм (над авансценой z = Z0+7 и над баттл-рингом z = CZ+2) на y = CEIL - 2
		for (int zBeam : new int[]{Z0 + 7, CZ + 2}) {
			for (int x = CX - 9; x <= CX + 9; x++) {
				set(l, x, CEIL - 2, zBeam, truss);
			}
			// Стальные подвесы к потолку
			for (int hx : new int[]{CX - 9, CX - 4, CX + 4, CX + 9}) {
				set(l, hx, CEIL - 1, zBeam, ironChain);
			}
		}
		// Продольные боковые фермы, соединяющие оба моста в единый концертный квадрат под потолком!
		for (int z = Z0 + 7; z <= CZ + 2; z++) {
			set(l, CX - 9, CEIL - 2, z, truss);
			set(l, CX + 9, CEIL - 2, z, truss);
		}
		// Устанавливаем 8 настоящих потолочных прожекторов StageFX (foot=UP прямо под фермами y = CEIL - 3)!
		Room6Lights.placeSpotlights(l);

		// Аккуратные боковые клубные гирлянды вдоль проходов (не перекрывают лучи прожекторов!)
		BlockState redStr = bs(l, "mcwholidays:red_string_lights[facing=south,twinkle=true]", "minecraft:iron_chain");
		BlockState purpStr = bs(l, "mcwholidays:purple_string_lights[facing=north,twinkle=true]", "minecraft:iron_chain");
		for (int x = X0 + 5; x <= X1 - 5; x += 2) {
			set(l, x, CEIL - 1, Z1 - 3, purpStr);
		}
		for (int z = Z0 + 10; z <= Z1 - 5; z += 2) {
			set(l, X0 + 4, CEIL - 1, z, redStr);
			set(l, X1 - 4, CEIL - 1, z, redStr);
		}
		// Индустриальные люстры над баром (запад) и FOH/диджейкой (восток)
		set(l, X0 + 4, CEIL - 1, CZ - 1, goldChain);
		set(l, X0 + 4, CEIL - 2, CZ - 1, ironChandelier);
		set(l, X1 - 4, CEIL - 1, CZ + 6, goldChain);
		set(l, X1 - 4, CEIL - 2, CZ + 6, ironChandelier);

		// 5. ЦЕНТРАЛЬНЫЙ БАТТЛ-РИНГ: 3 СВЕТЯЩИХСЯ КРУГА, ТВЁРДЫЕ БЛОКИ МИКРОФОНОВ И СИЛОВОЙ ЗАБОР ФАН-ЗОНЫ!
		int[][] spots3 = {{CX - 4, CZ + 2}, {CX, CZ + 4}, {CX + 4, CZ + 2}};
		for (int i = 0; i < spots3.length; i++) {
			int[] sp = spots3[i];
			for (int dx = -1; dx <= 1; dx++) {
				for (int dz = -1; dz <= 1; dz++) {
					boolean center = dx == 0 && dz == 0;
					set(l, sp[0] + dx, FLOOR, sp[1] + dz, center ? Blocks.SEA_LANTERN.defaultBlockState() : Blocks.CYAN_STAINED_GLASS.defaultBlockState());
					if (center) set(l, sp[0], FLOOR - 1, sp[1], Blocks.SEA_LANTERN.defaultBlockState());
				}
			}
			set(l, sp[0], FLOOR + 3, sp[1], Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 10));
		}
		// Ставим все 4 твёрдые 2-блочные стойки микрофонов (3 игрока + Вадим)
		ensureMicStands(l);

		// Настоящий твёрдый забор фан-зоны (ModBlocks.CROWD_BARRIER, 1.5 блока коллизии — сквозь него к толпе не пройти!)
		BlockState barWest = ru.vadim.block.ModBlocks.CROWD_BARRIER.defaultBlockState()
				.setValue(ru.vadim.block.ModBlocks.Facing.FACING, Direction.EAST);
		BlockState barEast = ru.vadim.block.ModBlocks.CROWD_BARRIER.defaultBlockState()
				.setValue(ru.vadim.block.ModBlocks.Facing.FACING, Direction.WEST);
		BlockState barSouth = ru.vadim.block.ModBlocks.CROWD_BARRIER.defaultBlockState()
				.setValue(ru.vadim.block.ModBlocks.Facing.FACING, Direction.NORTH);
		for (int z = CZ - 6; z <= CZ + 7; z++) {
			setReal(l, CX - 8, FLOOR + 1, z, barWest);
			setReal(l, CX + 9, FLOOR + 1, z, barEast);
		}
		for (int x = CX - 8; x <= CX - 3; x++) {
			setReal(l, x, FLOOR + 1, CZ + 8, barSouth);
		}
		for (int x = CX + 4; x <= CX + 9; x++) {
			setReal(l, x, FLOOR + 1, CZ + 8, barSouth);
		}

		// 6. ЗАПАДНАЯ СТЕНА (x = X0+1..X0+5): АНДЕГРАУНД-БАР И BACKSTAGE VIP-ЛОЖА
		BlockState barBlk = bs(l, "casinodeco:black_marble_bar", "minecraft:polished_blackstone");
		BlockState shelfE = bs(l, "casinodeco:bottle_display_shelf[facing=east]", "minecraft:bookshelf");
		BlockState shotsE = bs(l, "casinodeco:shot_glasses[count=3,facing=east]", "minecraft:air");
		BlockState lavaLamp = bs(l, "mcwlights:lava_lamp", "minecraft:lantern");
		BlockState coffee = bs(l, "mcwfurnitures:dark_oak_coffee_table[connection=with_leg]", "minecraft:dark_oak_slab");
		for (int z = -6; z <= 4; z++) {
			setReal(l, X0 + 4, FLOOR + 1, z, barBlk);
		}
		set(l, X0 + 4, FLOOR + 2, -5, lavaLamp);
		set(l, X0 + 4, FLOOR + 2, 3, lavaLamp);
		set(l, X0 + 4, FLOOR + 2, -2, shotsE);
		set(l, X0 + 4, FLOOR + 2, 0, shotsE);
		for (int z = -5; z <= 3; z += 2) {
			set(l, X0 + 1, FLOOR + 2, z, shelfE);
			set(l, X0 + 1, FLOOR + 3, z, shelfE);
		}
		set(l, X0 + 3, FLOOR + 4, -1, Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 11));
		// Столики в юго-западной VIP-ложе (окружены 3D-диванами green_room_sofa)
		set(l, X0 + 4, FLOOR + 1, 11, coffee);
		set(l, X0 + 5, FLOOR + 1, 11, coffee);
		set(l, X0 + 4, FLOOR + 2, 11, lavaLamp);
		set(l, X0 + 4, FLOOR + 4, 11, Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 10));

		// 7. ВОСТОЧНАЯ СТЕНА (z = 2..15): ПОДИУМ FOH / ДИДЖЕЙКИ + ЮГО-ВОСТОЧНЫЙ VIP
		for (int x = X1 - 5; x <= X1 - 2; x++) {
			for (int z = 2; z <= 10; z++) {
				set(l, x, FLOOR, z, blackMarble);
			}
		}
		set(l, X1 - 3, FLOOR + 4, 6, Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 11));
		set(l, X1 - 4, FLOOR + 1, 13, coffee);
		set(l, X1 - 4, FLOOR + 2, 13, lavaLamp);
		set(l, X1 - 4, FLOOR + 4, 13, Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 10));

		// 8. ЮЖНЫЙ ВХОДНОЙ ТАМБУР (из Сейфа Комнаты 5) + ОПУСКАЮЩАЯСЯ РЕШЁТКА
		for (int x = CX - 2; x <= CX + 2; x++) {
			for (int y = FLOOR + 1; y <= FLOOR + 4; y++) {
				boolean frame = Math.abs(x - CX) == 2 || y == FLOOR + 4;
				set(l, x, y, Z1, frame ? gilded : air);
			}
		}
		for (int z = Z1 + 1; z <= Z1 + 4; z++) {
			for (int x = CX - 2; x <= CX + 2; x++) {
				for (int y = FLOOR; y <= FLOOR + 4; y++) {
					boolean shell = Math.abs(x - CX) == 2 || y == FLOOR || y == FLOOR + 4 || z == Z1 + 4;
					set(l, x, y, z, shell ? (y == FLOOR ? obsMarble : deepslate) : air);
				}
			}
		}
		set(l, CX, FLOOR + 3, Z1 + 2, Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 12));
		BlockState portcullis = bs(l, "mcwdoors:iron_portcullis", "minecraft:iron_bars");
		for (int x = CX - 1; x <= CX + 1; x++) {
			for (int y = FLOOR + 1; y <= FLOOR + 3; y++) {
				set(l, x, y, Z1 + 1, portcullis);
			}
		}

		// 9. ФИНАЛЬНАЯ ДВЕРЬ «ВЫЙДЕТ ТОЛЬКО ОДИН» (x = DOOR_X = 636, z = -10..-8) + КОМНАТА-ПРЕСС («ЗАГЛУШКА» 7×7)!
		for (int z = DOOR_Z - 2; z <= DOOR_Z + 2; z++) {
			for (int y = FLOOR + 1; y <= FLOOR + 5; y++) {
				boolean opening = Math.abs(z - DOOR_Z) <= 1 && y <= FLOOR + 3;
				set(l, DOOR_X, y, z, opening ? air : (Math.abs(z - DOOR_Z) == 2 || y == FLOOR + 4 ? Blocks.RED_NETHER_BRICKS.defaultBlockState() : deepslate));
			}
		}
		for (int x = DOOR_X + 1; x <= PRESS_X0 - 1; x++) {
			for (int z = DOOR_Z - 2; z <= DOOR_Z + 2; z++) {
				for (int y = FLOOR; y <= FLOOR + 4; y++) {
					boolean open = Math.abs(z - DOOR_Z) <= 1 && y >= FLOOR + 1 && y <= FLOOR + 3;
					set(l, x, y, z, open ? air : (y == FLOOR ? Blocks.SMOOTH_STONE.defaultBlockState() : Blocks.GRAY_CONCRETE.defaultBlockState()));
				}
			}
		}
		// Красный фонарь высоко над кровавой надписью (чтобы НИЧЕГО не перекрывало «ВЫЙДЕТ ТОЛЬКО ОДИН»!)
		set(l, DOOR_X - 1, FLOOR + 7, DOOR_Z, redLight);
		set(l, DOOR_X - 2, FLOOR + 5, DOOR_Z, Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 14));

		// Комната-Пресс («Заглушка» 7×7: x 639..645, z -12..-6, y 64..68)
		BlockState gray = Blocks.GRAY_CONCRETE.defaultBlockState();
		BlockState smooth = Blocks.SMOOTH_STONE.defaultBlockState();
		for (int x = PRESS_X0 - 1; x <= PRESS_X1 + 1; x++) {
			for (int z = PRESS_Z0 - 1; z <= PRESS_Z1 + 1; z++) {
				for (int y = FLOOR; y <= PRESS_CEIL + 1; y++) {
					boolean inside = x >= PRESS_X0 && x <= PRESS_X1 && z >= PRESS_Z0 && z <= PRESS_Z1 && y >= FLOOR + 1 && y <= PRESS_CEIL - 1;
					boolean entrance = x == PRESS_X0 - 1 && Math.abs(z - DOOR_Z) <= 1 && y >= FLOOR + 1 && y <= FLOOR + 3;
					if (inside || entrance) {
						set(l, x, y, z, air);
					} else if (y == FLOOR) {
						set(l, x, y, z, smooth);
					} else {
						set(l, x, y, z, gray);
					}
				}
			}
		}
		set(l, 642, PRESS_CEIL - 1, DOOR_Z, Blocks.IRON_CHAIN.defaultBlockState());
		set(l, 642, PRESS_CEIL - 2, DOOR_Z, Blocks.LANTERN.defaultBlockState().setValue(LanternBlock.HANGING, true));
		set(l, 642, FLOOR + 3, DOOR_Z, Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 11));

		setFinalDoorOpen(l, false);
		setPressBackSeal(l, false);

		VadimNaTrone.LOG.info("[room6] Концертный клуб «ТРОН» v26 (StageFX + StageCraft) построен за {} мс", System.currentTimeMillis() - t0);
	}

	/** Гарантирует, что все 3 стойки микрофонов игроков и стойка Вадима (2 блока каждая) стоят на местах и кликабельны! */
	public static void ensureMicStands(ServerLevel l) {
		for (int i = 0; i < MIC_BLOCKS.length; i++) {
			BlockState micBase = ru.vadim.block.ModBlocks.MIC_STAND.defaultBlockState()
					.setValue(ru.vadim.block.ModBlocks.Facing.FACING, Direction.SOUTH)
					.setValue(ru.vadim.block.ModBlocks.MIC_SLOT, i);
			setReal(l, MIC_BLOCKS[i][0], FLOOR + 1, MIC_BLOCKS[i][1], micBase.setValue(ru.vadim.block.ModBlocks.MIC_UPPER, false));
			setReal(l, MIC_BLOCKS[i][0], FLOOR + 2, MIC_BLOCKS[i][1], micBase.setValue(ru.vadim.block.ModBlocks.MIC_UPPER, true));
		}
		BlockState vadimMic = ru.vadim.block.ModBlocks.MIC_STAND.defaultBlockState()
				.setValue(ru.vadim.block.ModBlocks.Facing.FACING, Direction.NORTH)
				.setValue(ru.vadim.block.ModBlocks.MIC_SLOT, 3);
		setReal(l, CX, FLOOR + 3, Z0 + 6, vadimMic.setValue(ru.vadim.block.ModBlocks.MIC_UPPER, false));
		setReal(l, CX, FLOOR + 4, Z0 + 6, vadimMic.setValue(ru.vadim.block.ModBlocks.MIC_UPPER, true));
	}

	/** Открывает или запирает финальную дверь «ВЫЙДЕТ ТОЛЬКО ОДИН» (x = DOOR_X, z = -10..-8, y = 64..66). */
	public static void setFinalDoorOpen(ServerLevel l, boolean open) {
		BlockState st = open ? Blocks.AIR.defaultBlockState()
				: bs(l, "mcwdoors:garage_black_door", "minecraft:iron_block");
		for (int z = DOOR_Z - 1; z <= DOOR_Z + 1; z++) {
			for (int y = FLOOR + 1; y <= FLOOR + 3; y++) {
				setReal(l, DOOR_X, y, z, st);
			}
		}
	}

	/** Захлопывает бронезаслонку позади предателя внутри тамбура Комнаты-Пресса (x = PRESS_X0 - 1 = 638). */
	public static void setPressBackSeal(ServerLevel l, boolean sealed) {
		BlockState st = sealed ? Blocks.IRON_BLOCK.defaultBlockState() : Blocks.AIR.defaultBlockState();
		for (int z = DOOR_Z - 1; z <= DOOR_Z + 1; z++) {
			for (int y = FLOOR + 1; y <= FLOOR + 3; y++) {
				setReal(l, PRESS_X0 - 1, y, z, st);
			}
		}
	}

	// ======================================================================= спавн 3D-декора, Вадима, толпы и плит пресса

	static Display.ItemDisplay spawnModel(ServerLevel l, List<Entity> live, String tag, String modelId,
			double x, double y, double z, float yawDeg, float scale) {
		return spawnModelRot(l, live, tag, modelId, x, y, z, yawDeg, 0f, scale);
	}

	static Display.ItemDisplay spawnModelRot(ServerLevel l, List<Entity> live, String tag, String modelId,
			double x, double y, double z, float yawDeg, float pitchDeg, float scale) {
		Display.ItemDisplay d = EntityType.ITEM_DISPLAY.create(l, EntitySpawnReason.TRIGGERED);
		if (d == null) return null;
		ItemStack st = new ItemStack(Items.PAPER);
		st.set(DataComponents.ITEM_MODEL, VadimNaTrone.id(modelId));
		d.setItemStack(st);
		d.setItemTransform(ItemDisplayContext.NONE);
		d.setBrightnessOverride(Brightness.FULL_BRIGHT);
		d.setViewRange(4.0f);
		d.setPos(x, y, z);
		Quaternionf q = new Quaternionf().rotateY((float) Math.toRadians(yawDeg));
		if (pitchDeg != 0f) q.rotateX((float) Math.toRadians(pitchDeg));
		d.setTransformation(new Transformation(null, q, new Vector3f(scale), null));
		d.addTag(tag);
		live.add(d);
		l.addFreshEntity(d);
		return d;
	}

	/** Удобный хелпер: ставит 3D-модель с Y_min = 0 ровно дном на поверхность floorTop. */
	private static Display.ItemDisplay spawnFloorModel(ServerLevel l, List<Entity> live, String tag, String modelId,
			double x, double floorTop, double z, float yawDeg, float scale) {
		return spawnModel(l, live, tag, modelId, x, floorTop + 0.5 * scale, z, yawDeg, scale);
	}

	static Display.TextDisplay spawnText(ServerLevel l, List<Entity> live, String tag,
			double x, double y, double z, float yawDeg, float scale, Display.BillboardConstraints bb, Component text) {
		Display.TextDisplay t = EntityType.TEXT_DISPLAY.create(l, EntitySpawnReason.TRIGGERED);
		if (t == null) return null;
		t.setPos(x, y, z);
		t.setYRot(yawDeg);
		t.setBillboardConstraints(bb);
		t.setBrightnessOverride(Brightness.FULL_BRIGHT);
		t.setBackgroundColor(0xAA12080E);
		t.setViewRange(3.5f);
		t.setTransformation(new Transformation(null, null, new Vector3f(scale), null));
		t.setText(text);
		t.addTag(tag);
		live.add(t);
		l.addFreshEntity(t);
		return t;
	}

	static Interaction spawnButton(ServerLevel l, List<Entity> live, String tag, String roleTag,
			double x, double y, double z, float w, float h) {
		Interaction in = EntityType.INTERACTION.create(l, EntitySpawnReason.TRIGGERED);
		if (in == null) return null;
		in.setPos(x, y, z);
		in.setWidth(w);
		in.setHeight(h);
		in.setResponse(true);
		in.addTag(tag);
		in.addTag(roleTag);
		live.add(in);
		l.addFreshEntity(in);
		return in;
	}

	static class Spawned {
		VadimBossEntity vadim;
		final List<CrowdMemberEntity> crowd = new ArrayList<>();
		Display.TextDisplay doorStatus;
		Display.TextDisplay stageStatus;
		final Display.TextDisplay[] micLabels = new Display.TextDisplay[3];
		Display.ItemDisplay pressWallNorth;
		Display.ItemDisplay pressWallSouth;
	}

	static Spawned spawnAllEntities(ServerLevel l, List<Entity> live, String tag, String doorBtnTag, String micBtnPrefix) {
		Spawned res = new Spawned();
		double stageLow = FLOOR + 2.0;  // верх нижнего подиума сцены (блоки y = FLOOR+1)
		double stageTop = FLOOR + 3.0;  // верх трона (блоки y = FLOOR+2)
		double hallFloor = FLOOR + 1.0; // основной пол зала (блоки y = FLOOR)

		// 1. ЦЕНТР СЦЕНЫ: Золотой Трон + неоновая вывеска «КЛУБ · ТРОН» ПЕРЕД стеной + подписи над твёрдыми блоками микрофонов!
		spawnModel(l, live, tag, "room6_throne", CX + 0.5, stageTop, Z0 + 4.15, 0f, 1.95f);
		spawnModel(l, live, tag, "room6_neon_club", CX + 0.5, FLOOR + 10.65, Z0 + 2.18, 0f, 2.15f);

		for (int i = 0; i < MIC_BLOCKS.length; i++) {
			double mx = MIC_BLOCKS[i][0] + 0.5, mz = MIC_BLOCKS[i][1] + 0.5;
			res.micLabels[i] = spawnText(l, live, tag, mx, hallFloor + 1.85, mz, 0f, 0.62f,
					Display.BillboardConstraints.VERTICAL,
					Component.literal("МИКРОФОН #" + (i + 1) + "\n").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
							.append(Component.literal("[ПКМ по стойке] Играть").withStyle(ChatFormatting.AQUA)));
		}

		// 2. КОНЦЕРТНЫЙ ЗВУК, ПИРОТЕХНИКА И СВЕТОВОЙ РИГ STAGECRAFT НА СЦЕНЕ!
		// Двойные 18" концертные сабвуферы (по 2 в линию слева и справа от сцены — лицом в зал, ZERO нагромождения!)
		spawnFloorModel(l, live, tag, "room6_sc_sub_double_18", CX - 7.8, stageLow, Z0 + 6.0, 0f, 1.35f);
		spawnFloorModel(l, live, tag, "room6_sc_sub_double_18", CX - 6.3, stageLow, Z0 + 6.0, 0f, 1.35f);
		spawnFloorModel(l, live, tag, "room6_sc_sub_double_18", CX + 7.3, stageLow, Z0 + 6.0, 0f, 1.35f);
		spawnFloorModel(l, live, tag, "room6_sc_sub_double_18", CX + 8.8, stageLow, Z0 + 6.0, 0f, 1.35f);

		// Подвесные изогнутые линейные массивы (J-array из 3 секций слева и справа под фермой!)
		for (double lx : new double[]{CX - 8.3, CX + 9.3}) {
			spawnModelRot(l, live, tag, "room6_sc_line_top_large", lx, FLOOR + 8.45, Z0 + 7.05, 0f, 2f, 1.25f);
			spawnModelRot(l, live, tag, "room6_sc_line_top_large", lx, FLOOR + 7.50, Z0 + 7.12, 0f, 8f, 1.25f);
			spawnModelRot(l, live, tag, "room6_sc_line_top_large", lx, FLOOR + 6.55, Z0 + 7.26, 0f, 16f, 1.25f);
		}

		// 4 сценических клин-монитора на кромке сцены (развёрнуты к Вадиму, yaw = 180)
		for (double mx : new double[]{CX - 3.25, CX - 0.75, CX + 1.75, CX + 4.25}) {
			spawnFloorModel(l, live, tag, "room6_sc_wedge_monitor", mx, stageLow, Z0 + 8.35, 180f, 1.0f);
		}

		// 4 спаркуляра холодных искр (cold_spark_machine) + 2 CO2-пушки (dmx_co2_jet) — совпадают с Room6Lights!
		for (double[] sp : Room6Lights.SPARK_POS) {
			spawnFloorModel(l, live, tag, "room6_sc_cold_spark_machine", sp[0], stageLow, sp[2], 0f, 1.05f);
		}
		for (double[] cp : Room6Lights.CO2_POS) {
			spawnFloorModel(l, live, tag, "room6_sc_dmx_co2_jet", cp[0], stageLow, cp[2], 0f, 1.15f);
		}

		// 4 мощных концертных блайндера на передней ферме (наклонены на 115° — светят сверху в зал!)
		for (double bx : new double[]{CX - 4.5, CX - 0.5, CX + 1.5, CX + 5.5}) {
			spawnModelRot(l, live, tag, "room6_sc_blinder", bx, CEIL - 2.15, Z0 + 7.55, 0f, 115f, 1.15f);
		}
		// Огромный клубный зеркальный диско-шар под центром потолка между фермами!
		spawnModel(l, live, tag, "room6_sc_mirror_ball", CX + 0.5, CEIL - 1.0, CZ - 3.5, 0f, 2.0f);

		// Туровые кейсы и усилительные рэки в кулисах + винтажные «ВАДИМ-АМП» на верхнем ярусе
		spawnFloorModel(l, live, tag, "room6_sc_amp_rack_case", CX - 8.2, stageLow, Z0 + 3.2, 15f, 1.15f);
		spawnFloorModel(l, live, tag, "room6_sc_case_stack", CX + 9.2, stageLow, Z0 + 3.2, -15f, 1.15f);
		spawnFloorModel(l, live, tag, "room6_sc_flight_case", CX - 6.7, stageLow, Z0 + 3.0, 0f, 1.05f);
		spawnModel(l, live, tag, "room2_amp", CX - 4.6, stageTop + 0.5, Z0 + 4.8, 22f, 1.15f);
		spawnModel(l, live, tag, "room2_amp", CX + 5.6, stageTop + 0.5, Z0 + 4.8, -22f, 1.15f);

		// 3. ТВ-КАМЕРА НА ШТАТИВЕ (ограждение фан-зоны теперь настоящие твёрдые блоки ModBlocks.CROWD_BARRIER!)
		spawnFloorModel(l, live, tag, "room6_sc_broadcast_camera", CX + 7.4, hallFloor, CZ + 6.4, -145f, 1.25f);

		// 4. ВОСТОК: ПРОФЕССИОНАЛЬНАЯ ДИДЖЕЙКА (dj_booth) + СВЕТОВОЙ DMX-ПУЛЬТ (pro_lighting_console) + КЕЙСЫ + ГИТАРЫ!
		spawnFloorModel(l, live, tag, "room6_sc_dj_booth", X1 - 3.8, hallFloor, 5.5 + 0.5 * 1.15, -90f, 1.15f);
		spawnFloorModel(l, live, tag, "room6_sc_pro_lighting_console", X1 - 3.8, hallFloor, 8.3, -90f, 1.15f);
		spawnFloorModel(l, live, tag, "room6_sc_amp_rack_case", X1 - 2.1, hallFloor, 3.0, -90f, 1.10f);
		spawnFloorModel(l, live, tag, "room6_sc_case_stack", X1 - 2.1, hallFloor, 9.4, -90f, 1.10f);
		spawnFloorModel(l, live, tag, "room6_sc_flight_case", X1 - 3.8, hallFloor, 2.8, -90f, 1.00f);
		spawnModel(l, live, tag, "room2_guitar_red", X1 - 1.18, FLOOR + 3.8, 4.0, 90f, 1.2f);
		spawnModel(l, live, tag, "room2_guitar_bass", X1 - 1.18, FLOOR + 3.8, 6.0, 90f, 1.2f);
		spawnModel(l, live, tag, "room2_guitar_acoustic", X1 - 1.18, FLOOR + 3.8, 8.0, 90f, 1.2f);
		// Юго-восточный VIP (диваны green_room_sofa)
		for (double sz : new double[]{12.1, 13.3, 14.5}) {
			spawnFloorModel(l, live, tag, "room6_sc_green_room_sofa", X1 - 2.1, hallFloor, sz, -90f, 1.15f);
		}

		// 5. ЗАПАД: БАРНЫЕ СТУЛЬЯ + BACKSTAGE VIP-ДИВАНЫ + ПЛАКАТЫ АЛЬБОМОВ ВАДИМА!
		for (double bz : new double[]{-5.0, -3.0, -1.0, 1.0, 3.0}) {
			spawnFloorModel(l, live, tag, "room6_sc_bar_stool", X0 + 5.5, hallFloor, bz, 90f, 1.15f);
		}
		for (double sz : new double[]{9.5, 10.7, 11.9, 13.1}) {
			spawnFloorModel(l, live, tag, "room6_sc_green_room_sofa", X0 + 2.5, hallFloor, sz, 90f, 1.15f);
		}
		for (double sx : new double[]{X0 + 3.8, X0 + 5.0, X0 + 6.2}) {
			spawnFloorModel(l, live, tag, "room6_sc_green_room_sofa", sx, hallFloor, 14.6, 180f, 1.15f);
		}
		String[] albums = {"room2_album_1", "room2_album_2", "room2_album_3", "room2_album_4", "room2_platinum"};
		double[] az = {-7.5, -3.5, 0.5, 4.5, 11.5};
		for (int i = 0; i < albums.length; i++) {
			spawnModel(l, live, tag, albums[i], X0 + 1.12, FLOOR + 4.3, az[i], -90f, 1.45f);
		}

		// 6. ГИГАНТСКАЯ КРОВАВАЯ НАДПИСЬ «ВЫЙДЕТ ТОЛЬКО ОДИН» (4.35 × 2.18 блока чисто ПЕРЕД стеной!) + EXIT + ХИТБОКС
		spawnModel(l, live, tag, "room6_door_sign", DOOR_X - 0.12, FLOOR + 5.15, DOOR_Z + 0.5, -90f, 1.48f);
		spawnModel(l, live, tag, "room6_sc_exit_sign", PRESS_X0 - 0.2, FLOOR + 3.85, DOOR_Z + 0.5, -90f, 1.15f);
		res.doorStatus = spawnText(l, live, tag, DOOR_X - 0.35, FLOOR + 3.35, DOOR_Z + 0.5, 90f, 0.78f,
				Display.BillboardConstraints.FIXED,
				Component.literal("ЗАБЛОКИРОВАНО\n").withStyle(ChatFormatting.RED, ChatFormatting.BOLD)
						.append(Component.literal("Сначала победи Вадима").withStyle(ChatFormatting.GRAY)));
		spawnButton(l, live, tag, doorBtnTag, DOOR_X - 0.6, FLOOR + 1.0, DOOR_Z + 0.5, 2.2f, 3.0f);

		// Табличка-байт «ВЫХОД» на дальней стене Комнаты-Пресса («Заглушки»)
		spawnText(l, live, tag, PRESS_X1 + 0.45, FLOOR + 3.2, DOOR_Z + 0.5, 90f, 1.55f,
				Display.BillboardConstraints.FIXED,
				Component.literal("ВЫХОД\n").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
						.append(Component.literal("Ты справился...").withStyle(ChatFormatting.GRAY)));

		// Информационная голограмма над центром баттл-ринга (показывает готовность микрофонов 0/2 или 0/3!)
		res.stageStatus = spawnText(l, live, tag, CX + 0.5, FLOOR + 4.35, CZ + 2.2, 0f, 0.88f,
				Display.BillboardConstraints.VERTICAL,
				Component.literal("КЛУБ «ТРОН» · РЭП-БАТТЛ ПРОТИВ ВАДИМА\n").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
						.append(Component.literal("Подойдите к микрофонам и нажмите ПКМ!").withStyle(ChatFormatting.AQUA)));

		// 7. ЖИВОЙ 3D-БОСС ВАДИМ НА СЦЕНЕ
		VadimBossEntity vadim = ModEntities.VADIM_BOSS.create(l, EntitySpawnReason.TRIGGERED);
		if (vadim != null) {
			vadim.setPos(VADIM_POS.x, VADIM_POS.y, VADIM_POS.z);
			vadim.setHomeYaw(0f);
			vadim.setBossPose(VadimBossEntity.POSE_RAP);
			vadim.setCustomName(Component.literal("MC ВАДИМ НА ТРОНЕ").withStyle(ChatFormatting.RED, ChatFormatting.BOLD));
			vadim.setCustomNameVisible(true);
			vadim.addTag(tag);
			live.add(vadim);
			l.addFreshEntity(vadim);
			res.vadim = vadim;
		}

		// 8. ЖИВАЯ ТОЛПА ЗРИТЕЛЕЙ ЗА ОГРАЖДЕНИЕМ (14 человек — качаются под 100 BPM!)
		double[][] crowdSpots = {
				{CX - 9.6, CZ - 3.5, -75}, {CX - 10.3, CZ - 1.0, -82}, {CX - 9.9, CZ + 1.5, -90},
				{CX - 10.4, CZ + 4.0, -105}, {CX - 9.5, CZ + 6.5, -120},
				{CX + 10.6, CZ - 3.5, 75}, {CX + 11.2, CZ - 1.0, 82}, {CX + 10.9, CZ + 1.5, 90},
				{CX + 11.4, CZ + 4.0, 105}, {CX + 10.5, CZ + 6.5, 120},
				{CX - 6.5, CZ + 9.6, -155}, {CX - 3.5, CZ + 10.2, -172},
				{CX + 4.5, CZ + 10.2, 172}, {CX + 7.5, CZ + 9.6, 155}
		};
		for (int i = 0; i < crowdSpots.length; i++) {
			CrowdMemberEntity cm = ModEntities.CROWD_MEMBER.create(l, EntitySpawnReason.TRIGGERED);
			if (cm != null) {
				cm.setPos(crowdSpots[i][0], hallFloor, crowdSpots[i][1]);
				cm.setHomeYaw((float) crowdSpots[i][2]);
				cm.setVariant(i % 3);
				cm.setMood(CrowdMemberEntity.MOOD_GROOVE);
				cm.addTag(tag);
				live.add(cm);
				l.addFreshEntity(cm);
				res.crowd.add(cm);
			}
		}

		// 9. ДВЕ ГИДРАВЛИЧЕСКИЕ 3D-ПЛИТЫ ПРЕССА (клёпаная броня + полосы опасности + 4 поршня, БЕЗ кубиков IRON_BLOCK!)
		res.pressWallNorth = spawnPressWall(l, live, tag, 0f, -4.45f);
		res.pressWallSouth = spawnPressWall(l, live, tag, 180f, 4.45f);

		return res;
	}

	private static Display.ItemDisplay spawnPressWall(ServerLevel l, List<Entity> live, String tag, float yawDeg, float initShiftZ) {
		Display.ItemDisplay d = EntityType.ITEM_DISPLAY.create(l, EntitySpawnReason.TRIGGERED);
		if (d == null) return null;
		ItemStack st = new ItemStack(Items.PAPER);
		st.set(DataComponents.ITEM_MODEL, VadimNaTrone.id("room6_press_wall"));
		d.setItemStack(st);
		d.setItemTransform(ItemDisplayContext.NONE);
		// Якорь строго в центре освещённой комнаты Пресса (642.5, 66.5, -8.5), чтобы плита НИКОГДА не чернела в стенах!
		d.setPos(PRESS_X0 + 3.5, FLOOR + 3.5, DOOR_Z + 0.5);
		d.setWidth(18.0f);
		d.setHeight(10.0f);
		d.setBrightnessOverride(new Brightness(14, 14));
		d.setTransformationInterpolationDelay(0);
		d.setTransformationInterpolationDuration(1);
		Quaternionf rot = new Quaternionf().rotateY((float) Math.toRadians(yawDeg));
		d.setTransformation(new Transformation(new Vector3f(0f, 0f, initShiftZ), rot, new Vector3f(7.0f, 5.0f, 2.2f), null));
		d.setViewRange(4.0f);
		d.addTag(tag);
		live.add(d);
		l.addFreshEntity(d);
		return d;
	}

	/** Очищает камеру Пресса (восстанавливает одинокую лампу по центру). */
	static void resetPressBlocks(ServerLevel l) {
		BlockState air = Blocks.AIR.defaultBlockState();
		for (int x = PRESS_X0; x <= PRESS_X1; x++) {
			for (int z = PRESS_Z0; z <= PRESS_Z1; z++) {
				for (int y = FLOOR + 1; y <= PRESS_CEIL - 1; y++) {
					if (x == 642 && z == DOOR_Z && (y == PRESS_CEIL - 1 || y == PRESS_CEIL - 2 || y == FLOOR + 3)) continue;
					setReal(l, x, y, z, air);
				}
			}
		}
		setReal(l, 642, PRESS_CEIL - 1, DOOR_Z, Blocks.IRON_CHAIN.defaultBlockState());
		setReal(l, 642, PRESS_CEIL - 2, DOOR_Z, Blocks.LANTERN.defaultBlockState().setValue(LanternBlock.HANGING, true));
		setReal(l, 642, FLOOR + 3, DOOR_Z, Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 12));
	}

	/**
	 * Плавно сдвигает две 3D-плиты гидравлического пресса каждый тик (interpolationDuration = 1,
	 * без вылезающих кубиков железа — физическую коллизию держит серверный clamp по minZ..maxZ!).
	 */
	static void updatePressWalls(ServerLevel l, Display.ItemDisplay north, Display.ItemDisplay south, float p) {
		float clamped = Math.max(0f, Math.min(1f, p));
		float shiftN = -4.45f + clamped * 3.33f; // передняя броня: -11.85 -> -8.52
		float shiftS = 4.45f - clamped * 3.33f;  // передняя броня: -5.15  -> -8.48
		if (north != null && !north.isRemoved()) {
			north.setTransformationInterpolationDelay(0);
			north.setTransformationInterpolationDuration(1);
			north.setTransformation(new Transformation(new Vector3f(0f, 0f, shiftN),
					new Quaternionf().rotateY(0f), new Vector3f(7.0f, 5.0f, 2.2f), null));
		}
		if (south != null && !south.isRemoved()) {
			south.setTransformationInterpolationDelay(0);
			south.setTransformationInterpolationDuration(1);
			south.setTransformation(new Transformation(new Vector3f(0f, 0f, shiftS),
					new Quaternionf().rotateY((float) Math.PI), new Vector3f(7.0f, 5.0f, 2.2f), null));
		}
	}
}
