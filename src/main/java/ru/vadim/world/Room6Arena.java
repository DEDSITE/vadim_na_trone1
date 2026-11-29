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
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;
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
 * Максимально использует декоративные блоки всех установленных модов:
 * - MineVegas (casinodeco, casinosound, roulettecasino): колонки, чёрный мрамор, бар, полки бутылок, диваны, бра, ТВ, столбики
 * - Macaw's Lights: цветные потолочные софиты, цепи, лава-лампы, люстры, уличные стойки света
 * - Macaw's Windows: тяжёлые сценические занавесы (red/black/purple_curtain), витражи и blackstone_window
 * - Macaw's Furniture: VIP-диваны, столики, барные стулья, стойка диджея
 * - Macaw's Holidays: световые гирлянды под потолком
 * - Macaw's Doors: опускающаяся решётка входа, стальная дверь «ВЫЙДЕТ ТОЛЬКО ОДИН»
 * - Комната 2 «Студия»: ВАДИМ-АМП, пульт ПУ-8, катушечник, Вега, электрогитары, плакаты альбомов, платиновый диск
 * - Новые 3D-модели: Золотой Трон Вадима, Jumbotron LED-экран, микрофонные стойки, неоновые вывески.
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
	public static final Vec3[] PLAYER_SPOTS = {
			new Vec3(CX - 4.0 + 0.5, FLOOR + 1.0, CZ + 2.5),
			new Vec3(CX + 0.5, FLOOR + 1.0, CZ + 4.5),
			new Vec3(CX + 4.0 + 0.5, FLOOR + 1.0, CZ + 2.5)
	};
	public static final Vec3 VADIM_POS = new Vec3(CX + 0.5, FLOOR + 3.0, Z0 + 6.3);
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

		// Палитра андеграунд-клуба (кирпич + тёмный сланец + мрамор MineVegas + неон)
		BlockState black = Blocks.BLACK_CONCRETE.defaultBlockState();
		BlockState deepslate = Blocks.DEEPSLATE_BRICKS.defaultBlockState();
		BlockState polDeep = Blocks.POLISHED_DEEPSLATE.defaultBlockState();
		BlockState deepslateTile = Blocks.DEEPSLATE_TILES.defaultBlockState();
		BlockState blackstone = Blocks.POLISHED_BLACKSTONE.defaultBlockState();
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

		BlockState goldChain = bs(l, "mcwlights:golden_chain[axis=y]", "minecraft:iron_chain");
		BlockState redLight = bs(l, "mcwlights:red_ceiling_light[part=base,lit=true]", "minecraft:redstone_lamp[lit=true]");
		BlockState purpleLight = bs(l, "mcwlights:purple_ceiling_light[part=base,lit=true]", "minecraft:shroomlight");
		BlockState cyanLight = bs(l, "mcwlights:cyan_ceiling_light[part=base,lit=true]", "minecraft:sea_lantern");
		BlockState magentaLight = bs(l, "mcwlights:magenta_ceiling_light[part=base,lit=true]", "minecraft:shroomlight");
		BlockState ironChandelier = bs(l, "mcwlights:iron_chandelier", "minecraft:lantern[hanging=true]");
		BlockState velvetRope = bs(l, "casinodeco:velvet_rope_post", "minecraft:dark_oak_fence");

		// 1. ОБОЛОЧКА ЗАЛА 37×37: тёмный индустриальный пол, кирпично-сланцевые стены, высокий клубный потолок
		for (int x = X0 - 1; x <= X1 + 1; x++) {
			for (int z = Z0 - 1; z <= Z1 + 1; z++) {
				boolean border = x < X0 || x > X1 || z < Z0 || z > Z1;
				set(l, x, FLOOR - 1, z, black);
				set(l, x, CEIL + 1, z, black);
				if (border) {
					for (int y = FLOOR; y <= CEIL; y++) set(l, x, y, z, black);
					continue;
				}
				// Пол: в центре ринга — полированный дипслейт и обсидиановый мрамор, ближе к краям — сланцевая плитка
				int dx = x - CX, dz = z - CZ;
				BlockState fl;
				if (Math.abs(dx) <= 1 && z >= Z0 + 9 && z <= Z1 - 1) {
					fl = obsMarble; // центральная ось к сцене
				} else if (dx * dx + dz * dz <= 72) {
					fl = ((x + z) & 1) == 0 ? polDeep : obsMarble;
				} else {
					fl = (r.nextInt(5) == 0) ? deepslate : deepslateTile;
				}
				set(l, x, FLOOR, z, fl);

				// Потолок с перекрёстными балками
				boolean beam = (Math.abs(dx) % 6 == 0) || (Math.abs(dz) % 6 == 0);
				set(l, x, CEIL, z, beam ? deepslateTile : black);

				// Стены клуба (андеграунд: цоколь из чёрного мрамора, далее красный/тёмный кирпич с фактурой!)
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

		// Красная ковровая дорожка от входа к центру ринга
		for (int z = CZ + 6; z <= Z1 - 1; z++) {
			for (int x = CX - 1; x <= CX + 1; x++) {
				set(l, x, FLOOR + 1, z, Math.abs(x - CX) == 1 ? blackCarpet : darkCarpet);
			}
		}

		// 2. РИТМИЧНЫЕ ПИЛЯСТРЫ, БРА И ВИТРАЖИ ВДОЛЬ СТЕН
		for (int p = -14; p <= 14; p += 7) {
			// Запад и Восток
			for (int side : new int[]{-1, 1}) {
				int wx = side < 0 ? X0 + 1 : X1 - 1;
				String face = side < 0 ? "east" : "west";
				// Не перекрываем финальную дверь на востоке (z = -10..-8)
				if (side > 0 && Math.abs((CZ + p) - DOOR_Z) <= 3) continue;
				for (int y = FLOOR + 1; y <= CEIL - 1; y++) set(l, wx, y, CZ + p, y <= FLOOR + 2 ? blackMarble : darkPillar);
				set(l, wx + (side < 0 ? 1 : -1), FLOOR + 5, CZ + p,
						bs(l, "casinodeco:chandelier_wall_sconce[facing=" + face + "]",
								"mcwlights:iron_wall_candle_holder[facing=" + face + "]"));
				set(l, wx + (side < 0 ? 1 : -1), FLOOR + 6, CZ + p, Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 10));
			}
			// Южная стена
			if (Math.abs(p) > 3) {
				for (int y = FLOOR + 1; y <= CEIL - 1; y++) set(l, CX + p, y, Z1 - 1, darkPillar);
				set(l, CX + p, FLOOR + 5, Z1 - 2,
						bs(l, "casinodeco:chandelier_wall_sconce[facing=north]", "mcwlights:iron_wall_candle_holder[facing=north]"));
			}
		}
		// Клубные окна-витражи (Macaw's Windows) с тёмно-красной/фиолетовой подсветкой в верхнем ярусе стен!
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

		// 3. ГЛАВНАЯ СЦЕНА НА СЕВЕРЕ (z = Z0+1..Z0+8, x = CX-9..CX+9): 2-уровневый подиум, колонки, занавесы, Трон!
		for (int x = CX - 9; x <= CX + 9; x++) {
			for (int z = Z0 + 1; z <= Z0 + 8; z++) {
				boolean edge = Math.abs(x - CX) == 9 || z == Z0 + 8;
				set(l, x, FLOOR + 1, z, edge ? gilded : blackMarble);
				// Верхний ярус подиума под Троном и Вадимом
				if (Math.abs(x - CX) <= 5 && z <= Z0 + 6) {
					boolean topEdge = Math.abs(x - CX) == 5 || z == Z0 + 6;
					set(l, x, FLOOR + 2, z, topEdge ? gilded : obsMarble);
				}
			}
		}
		// Неоновая окантовка подиума и ступени
		for (int x = CX - 8; x <= CX + 8; x++) {
			if (Math.abs(x - CX) <= 5) continue;
			set(l, x, FLOOR + 1, Z0 + 9, Blocks.POLISHED_BLACKSTONE_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.NORTH));
		}
		// Передний бордюр сцены из красной подсветки
		for (int x = CX - 4; x <= CX + 4; x++) {
			set(l, x, FLOOR + 1, Z0 + 8, (x & 1) == 0 ? neonGold : gilded);
		}
		// Фронтальные порталы концертных колонок MineVegas по бокам сцены (1 аккуратный ряд лицом в зал, on=false — играет наш клубный трек!)
		BlockState spkSouth = bs(l, "casinosound:casino_speaker[face=floor,facing=south,on=false]", "minecraft:jukebox");
		BlockState spkSW = bs(l, "casinosound:casino_speaker[face=floor,facing=west,on=false]", "minecraft:jukebox");
		for (int side : new int[]{-1, 1}) {
			// 2 колонки в ширину × 2 в высоту строго в одну линию по Z (z = Z0 + 5), сзади — техническая стена
			for (int dx : new int[]{7, 8}) {
				int sx = CX + side * dx;
				set(l, sx, FLOOR + 2, Z0 + 5, spkSouth);
				set(l, sx, FLOOR + 3, Z0 + 5, spkSouth);
				set(l, sx, FLOOR + 4, Z0 + 5, blackstone);
			}
			// Тяжёлые сценические занавесы Macaw's Windows по краям задника
			BlockState redCurt = bs(l, "mcwwindows:red_curtain[facing=south,tied=none]", "minecraft:red_wool");
			BlockState blkCurt = bs(l, "mcwwindows:black_curtain[facing=south,tied=none]", "minecraft:black_wool");
			for (int dx = 6; dx <= 9; dx++) {
				for (int y = FLOOR + 3; y <= CEIL - 2; y++) {
					set(l, CX + side * dx, y, Z0 + 1, (dx % 2 == 0) ? redCurt : blkCurt);
				}
			}
			// Уличные световые стойки Macaw's на углах сцены!
			set(l, CX + side * 9, FLOOR + 2, Z0 + 8, bs(l, "mcwlights:double_street_lamp[facing=south,part=base,lit=true]", "minecraft:lantern"));
			set(l, CX + side * 9, FLOOR + 3, Z0 + 8, bs(l, "mcwlights:double_street_lamp[facing=south,part=middle,lit=true]", "minecraft:iron_bars"));
			set(l, CX + side * 9, FLOOR + 4, Z0 + 8, bs(l, "mcwlights:double_street_lamp[facing=south,part=top,lit=true]", "minecraft:lantern"));
		}
		// Подсветка за Jumbotron-экраном на северной стене
		for (int x = CX - 5; x <= CX + 5; x++) {
			for (int y = FLOOR + 4; y <= FLOOR + 8; y++) {
				set(l, x, y, Z0 + 1, Blocks.BLACK_CONCRETE.defaultBlockState());
			}
		}
		set(l, CX, FLOOR + 7, Z0 + 3, Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 15));
		set(l, CX - 4, FLOOR + 7, Z0 + 4, Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 13));
		set(l, CX + 4, FLOOR + 7, Z0 + 4, Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 13));

		// 4. МЕТАЛЛИЧЕСКИЕ СВЕТОВЫЕ ФЕРМЫ НАД СЦЕНОЙ И РИНГОМ (Macaw's Lights + Holidays!)
		for (int zBeam : new int[]{Z0 + 6, CZ - 2, CZ + 4}) {
			for (int x = CX - 10; x <= CX + 10; x++) {
				set(l, x, CEIL - 2, zBeam, (x % 3 == 0) ? deepslateTile : Blocks.IRON_BARS.defaultBlockState());
				if (Math.abs(x - CX) == 10 || Math.abs(x - CX) == 4) {
					set(l, x, CEIL - 1, zBeam, goldChain);
				}
			}
			// Цветные софиты на ферме
			BlockState[] spots = {redLight, purpleLight, cyanLight, magentaLight, redLight};
			int[] sx = {CX - 8, CX - 4, CX, CX + 4, CX + 8};
			for (int i = 0; i < sx.length; i++) {
				set(l, sx[i], CEIL - 3, zBeam, spots[i]);
				set(l, sx[i], CEIL - 4, zBeam, Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 14));
			}
		}
		// Клубные гирлянды Macaw's Holidays под потолком вдоль краёв!
		BlockState redStr = bs(l, "mcwholidays:red_string_lights[facing=south,twinkle=true]", "minecraft:iron_chain");
		BlockState purpStr = bs(l, "mcwholidays:purple_string_lights[facing=north,twinkle=true]", "minecraft:iron_chain");
		BlockState cubeStr = bs(l, "mcwholidays:colorful_cube_string_lights[facing=east,twinkle=true]", "minecraft:iron_chain");
		for (int x = X0 + 5; x <= X1 - 5; x += 2) {
			set(l, x, CEIL - 1, Z0 + 10, redStr);
			set(l, x, CEIL - 1, Z1 - 5, purpStr);
		}
		for (int z = Z0 + 11; z <= Z1 - 6; z += 2) {
			set(l, X0 + 6, CEIL - 1, z, cubeStr);
			set(l, X1 - 6, CEIL - 1, z, cubeStr);
		}
		// Массивные индустриальные люстры над баром и диджейкой
		set(l, X0 + 4, CEIL - 1, CZ, goldChain);
		set(l, X0 + 4, CEIL - 2, CZ, ironChandelier);
		set(l, X1 - 4, CEIL - 1, CZ + 6, goldChain);
		set(l, X1 - 4, CEIL - 2, CZ + 6, ironChandelier);

		// 5. ЦЕНТРАЛЬНЫЙ РИНГ: 3 СВЕТЯЩИХСЯ КРУГА ДЛЯ ИГРОКОВ + ОГРАЖДЕНИЕ ТОЛПЫ
		int[][] spots3 = {{CX - 4, CZ + 2}, {CX, CZ + 4}, {CX + 4, CZ + 2}};
		for (int[] sp : spots3) {
			for (int dx = -1; dx <= 1; dx++) {
				for (int dz = -1; dz <= 1; dz++) {
					boolean center = dx == 0 && dz == 0;
					set(l, sp[0] + dx, FLOOR, sp[1] + dz, center ? Blocks.SEA_LANTERN.defaultBlockState() : Blocks.CYAN_STAINED_GLASS.defaultBlockState());
					if (center) set(l, sp[0], FLOOR - 1, sp[1], Blocks.SEA_LANTERN.defaultBlockState());
				}
			}
			set(l, sp[0], FLOOR + 3, sp[1], Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 12));
		}
		// Бархатные столбики ограждения между толпой и рингом
		int[][] ropes = {
				{CX - 8, CZ - 2}, {CX - 8, CZ + 2}, {CX - 8, CZ + 6},
				{CX + 8, CZ - 2}, {CX + 8, CZ + 2}, {CX + 8, CZ + 6},
				{CX - 5, CZ + 8}, {CX + 5, CZ + 8}
		};
		for (int[] rp : ropes) set(l, rp[0], FLOOR + 1, rp[1], velvetRope);

		// 6. ЗАПАДНАЯ СТЕНА (x = X0+1..X0+5): АНДЕГРАУНД-БАР И VIP-ЛОЖИ (MineVegas + Macaw's Furniture + Lights!)
		BlockState barBlk = bs(l, "casinodeco:black_marble_bar", "minecraft:polished_blackstone");
		BlockState shelfE = bs(l, "casinodeco:bottle_display_shelf[facing=east]", "minecraft:bookshelf");
		BlockState shotsE = bs(l, "casinodeco:shot_glasses[count=3,facing=east]", "minecraft:air");
		BlockState lavaLamp = bs(l, "mcwlights:lava_lamp", "minecraft:lantern");
		BlockState stool = bs(l, "mcwfurnitures:dark_oak_stool_chair", "minecraft:dark_oak_stairs");
		// Барная стойка (z = -6..4)
		for (int z = -6; z <= 4; z++) {
			setReal(l, X0 + 4, FLOOR + 1, z, barBlk);
			if (z % 2 == 0) set(l, X0 + 5, FLOOR + 1, z, stool);
		}
		set(l, X0 + 4, FLOOR + 2, -5, lavaLamp);
		set(l, X0 + 4, FLOOR + 2, 3, lavaLamp);
		set(l, X0 + 4, FLOOR + 2, -2, shotsE);
		set(l, X0 + 4, FLOOR + 2, 0, shotsE);
		for (int z = -5; z <= 3; z += 2) {
			set(l, X0 + 1, FLOOR + 2, z, shelfE);
			set(l, X0 + 1, FLOOR + 3, z, shelfE);
		}
		set(l, X0 + 3, FLOOR + 4, -1, Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 12));
		// VIP-ложа на юго-западе (диваны MineVegas + Macaw's Furniture + столик!)
		BlockState sofaE = bs(l, "casinodeco:casino_sofa[facing=east,back=west,joins=0]", "mcwfurnitures:red_couch[facing=east,shape=single]");
		BlockState redCouchN = bs(l, "mcwfurnitures:red_couch[facing=north,shape=single]", "minecraft:red_stairs");
		BlockState blkCouchE = bs(l, "mcwfurnitures:black_couch[facing=east,shape=single]", "minecraft:black_wool");
		BlockState coffee = bs(l, "mcwfurnitures:dark_oak_coffee_table[connection=with_leg]", "minecraft:dark_oak_slab");
		for (int z = 8; z <= 13; z++) set(l, X0 + 2, FLOOR + 1, z, (z % 2 == 0) ? sofaE : blkCouchE);
		for (int x = X0 + 3; x <= X0 + 6; x++) set(l, x, FLOOR + 1, 15, redCouchN);
		set(l, X0 + 4, FLOOR + 1, 11, coffee);
		set(l, X0 + 5, FLOOR + 1, 11, coffee);
		set(l, X0 + 4, FLOOR + 2, 11, lavaLamp);
		set(l, X0 + 4, FLOOR + 4, 11, Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 11));

		// 7. ВОСТОЧНАЯ СТЕНА (южная половина z = 2..14): ДИДЖЕЙКА И УГОЛОК СТУДИИ!
		BlockState counterW = bs(l, "mcwfurnitures:dark_oak_counter[facing=west]", "minecraft:dark_oak_planks");
		for (int z = 3; z <= 9; z++) {
			set(l, X1 - 4, FLOOR + 1, z, counterW);
		}
		set(l, X1 - 4, FLOOR + 1, 2, spkSW);
		set(l, X1 - 4, FLOOR + 2, 2, spkSW);
		set(l, X1 - 4, FLOOR + 1, 10, spkSW);
		set(l, X1 - 4, FLOOR + 2, 10, spkSW);
		set(l, X1 - 3, FLOOR + 4, 6, Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 12));
		// Вторая VIP-ложа на юго-востоке
		BlockState sofaW = bs(l, "casinodeco:casino_sofa[facing=west,back=east,joins=0]", "mcwfurnitures:black_couch[facing=west,shape=single]");
		for (int z = 12; z <= 15; z++) set(l, X1 - 2, FLOOR + 1, z, sofaW);
		set(l, X1 - 4, FLOOR + 1, 13, coffee);
		set(l, X1 - 4, FLOOR + 2, 13, lavaLamp);

		// 8. ЮЖНЫЙ ВХОДНОЙ ТАМБУР (из Сейфа Комнаты 5) + РЕШЁТКА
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
		// Опускающаяся решётка в арке (изначально закрыта позади игроков, чтобы не ушли!)
		BlockState portcullis = bs(l, "mcwdoors:iron_portcullis", "minecraft:iron_bars");
		for (int x = CX - 1; x <= CX + 1; x++) {
			for (int y = FLOOR + 1; y <= FLOOR + 3; y++) {
				set(l, x, y, Z1 + 1, portcullis);
			}
		}

		// 9. ФИНАЛЬНАЯ ДВЕРЬ «ВЫЙДЕТ ТОЛЬКО ОДИН» (x = DOOR_X = 636, z = -10..-8) + КОМНАТА-ПРЕСС («ЗАГЛУШКА» 7×7)!
		// Проём и массивная стальная рама на восточной стене справа от сцены
		for (int z = DOOR_Z - 2; z <= DOOR_Z + 2; z++) {
			for (int y = FLOOR + 1; y <= FLOOR + 5; y++) {
				boolean opening = Math.abs(z - DOOR_Z) <= 1 && y <= FLOOR + 3;
				set(l, DOOR_X, y, z, opening ? air : (Math.abs(z - DOOR_Z) == 2 || y == FLOOR + 4 ? Blocks.RED_NETHER_BRICKS.defaultBlockState() : deepslate));
			}
		}
		// Стальной тамбур (x = 637..638) между залом и прессом
		for (int x = DOOR_X + 1; x <= PRESS_X0 - 1; x++) {
			for (int z = DOOR_Z - 2; z <= DOOR_Z + 2; z++) {
				for (int y = FLOOR; y <= FLOOR + 4; y++) {
					boolean open = Math.abs(z - DOOR_Z) <= 1 && y >= FLOOR + 1 && y <= FLOOR + 3;
					set(l, x, y, z, open ? air : (y == FLOOR ? Blocks.SMOOTH_STONE.defaultBlockState() : Blocks.GRAY_CONCRETE.defaultBlockState()));
				}
			}
		}
		// Красный фонарь над дверью «ВЫЙДЕТ ТОЛЬКО ОДИН»
		set(l, DOOR_X - 1, FLOOR + 5, DOOR_Z, redLight);
		set(l, DOOR_X - 2, FLOOR + 4, DOOR_Z, Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 13));

		// Комната-Пресс («Заглушка» 7×7: x 639..645, z -12..-6, y 64..68) — намеренно серая как прошлые заглушки!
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
		// Одинокая лампа на цепи в центре «заглушки»
		set(l, 642, PRESS_CEIL - 1, DOOR_Z, Blocks.IRON_CHAIN.defaultBlockState());
		set(l, 642, PRESS_CEIL - 2, DOOR_Z, Blocks.LANTERN.defaultBlockState().setValue(LanternBlock.HANGING, true));
		set(l, 642, FLOOR + 3, DOOR_Z, Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 11));

		// Закрываем дверь «ВЫЙДЕТ ТОЛЬКО ОДИН» по умолчанию (бронезаслонка)
		setFinalDoorOpen(l, false);
		setPressBackSeal(l, false);

		VadimNaTrone.LOG.info("[room6] Андеграунд-клуб «ТРОН» и Комната-Пресс построены за {} мс", System.currentTimeMillis() - t0);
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
		Display.ItemDisplay d = EntityType.ITEM_DISPLAY.create(l, EntitySpawnReason.TRIGGERED);
		if (d == null) return null;
		ItemStack st = new ItemStack(Items.PAPER);
		st.set(DataComponents.ITEM_MODEL, VadimNaTrone.id(modelId));
		d.setItemStack(st);
		d.setItemTransform(ItemDisplayContext.NONE);
		d.setBrightnessOverride(Brightness.FULL_BRIGHT);
		d.setViewRange(4.0f);
		d.setPos(x, y, z);
		d.setTransformation(new Transformation(null, new Quaternionf().rotateY((float) Math.toRadians(yawDeg)), new Vector3f(scale), null));
		d.addTag(tag);
		live.add(d);
		l.addFreshEntity(d);
		return d;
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
		Display.BlockDisplay pressWallNorth;
		Display.BlockDisplay pressWallSouth;
	}

	static Spawned spawnAllEntities(ServerLevel l, List<Entity> live, String tag, String doorBtnTag, String startBtnTag) {
		Spawned res = new Spawned();

		// 1. ГЛАВНЫЕ 3D-ЭКСПОНАТЫ СЦЕНЫ (Золотой Трон, Jumbotron LED-экран, Неон «КЛУБ · ТРОН», микрофоны!)
		// Золотой Трон на верхнем ярусе подиума позади Вадима (yaw=0 -> смотрит на юг в зал!)
		spawnModel(l, live, tag, "room6_throne", CX + 0.5, FLOOR + 3.0, Z0 + 4.2, 0f, 1.95f);
		// Гигантский концертный Jumbotron LED-экран позади трона
		spawnModel(l, live, tag, "room6_led_screen", CX + 0.5, FLOOR + 6.9, Z0 + 1.65, 0f, 2.75f);
		// Неоновая вывеска «КЛУБ · ТРОН» под потолком над экраном
		spawnModel(l, live, tag, "room6_neon_club", CX + 0.5, FLOOR + 10.6, Z0 + 1.85, 0f, 2.35f);

		// Микрофонная стойка Вадима на сцене + 3 микрофонные стойки перед кругами игроков
		spawnModel(l, live, tag, "room6_mic_stand", CX + 0.5, FLOOR + 3.0, Z0 + 7.2, 180f, 1.05f);
		for (Vec3 sp : PLAYER_SPOTS) {
			spawnModel(l, live, tag, "room6_mic_stand", sp.x, FLOOR + 1.0, sp.z - 1.15, 0f, 1.05f);
		}

		// 2. ДЕКОР ИЗ КОМНАТЫ 2 «СТУДИЯ» (комбики «ВАДИМ-АМП», плакаты альбомов, платиновый диск, пульт, гитары!)
		spawnModel(l, live, tag, "room2_amp", CX - 5.8, FLOOR + 2.5, Z0 + 7.2, 20f, 1.25f);
		spawnModel(l, live, tag, "room2_amp", CX + 6.8, FLOOR + 2.5, Z0 + 7.2, -20f, 1.25f);
		// Плакаты альбомов Вадима и Платиновый диск вдоль западной стены (за баром и VIP)
		String[] albums = {"room2_album_1", "room2_album_2", "room2_album_3", "room2_album_4", "room2_platinum"};
		double[] az = {-7.5, -3.5, 0.5, 4.5, 11.5};
		for (int i = 0; i < albums.length; i++) {
			spawnModel(l, live, tag, albums[i], X0 + 1.12, FLOOR + 4.3, az[i], -90f, 1.45f);
		}
		// Аппаратура в диджейке на востоке: пульт ПУ-8, катушечник, «Вега», 3 гитары на стене!
		spawnModel(l, live, tag, "room2_console", X1 - 3.7, FLOOR + 2.42, 6.0, 90f, 1.15f);
		spawnModel(l, live, tag, "room2_tape", X1 - 3.7, FLOOR + 2.45, 4.2, 90f, 0.95f);
		spawnModel(l, live, tag, "room2_vega", X1 - 3.7, FLOOR + 2.38, 8.0, 90f, 0.95f);
		spawnModel(l, live, tag, "room2_guitar_red", X1 - 1.2, FLOOR + 3.6, 4.0, 90f, 1.2f);
		spawnModel(l, live, tag, "room2_guitar_bass", X1 - 1.2, FLOOR + 3.6, 6.0, 90f, 1.2f);
		spawnModel(l, live, tag, "room2_guitar_acoustic", X1 - 1.2, FLOOR + 3.6, 8.0, 90f, 1.2f);

		// 3. НЕОНОВАЯ ВЫВЕСКА «ВЫЙДЕТ ТОЛЬКО ОДИН» НАД ФИНАЛЬНОЙ ДВЕРЬЮ + СТАТУС + ХИТБОКС
		spawnModel(l, live, tag, "room6_door_sign", DOOR_X - 0.15, FLOOR + 4.7, DOOR_Z + 0.5, -90f, 1.85f);
		res.doorStatus = spawnText(l, live, tag, DOOR_X - 0.35, FLOOR + 3.85, DOOR_Z + 0.5, 90f, 0.80f,
				Display.BillboardConstraints.FIXED,
				Component.literal("ЗАБЛОКИРОВАНО\n").withStyle(ChatFormatting.RED, ChatFormatting.BOLD)
						.append(Component.literal("Сначала победи Вадима").withStyle(ChatFormatting.GRAY)));
		spawnButton(l, live, tag, doorBtnTag, DOOR_X - 0.6, FLOOR + 1.0, DOOR_Z + 0.5, 2.2f, 3.0f);

		// Табличка-байт «ВЫХОД» на дальней стене Комнаты-Пресса («Заглушки»)
		spawnText(l, live, tag, PRESS_X1 + 0.45, FLOOR + 3.2, DOOR_Z + 0.5, 90f, 1.55f,
				Display.BillboardConstraints.FIXED,
				Component.literal("ВЫХОД\n").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
						.append(Component.literal("Ты справился...").withStyle(ChatFormatting.GRAY)));

		// Интерактивный пульт-микрофон в центре ринга для запуска шоу / теста финала
		res.stageStatus = spawnText(l, live, tag, CX + 0.5, FLOOR + 2.9, CZ + 0.8, 0f, 0.78f,
				Display.BillboardConstraints.VERTICAL,
				Component.literal("КЛУБ «ТРОН» · БОСС-ФАЙТ\n").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
						.append(Component.literal("ПКМ по микрофону: начать шоу / тест финала").withStyle(ChatFormatting.AQUA)));
		spawnButton(l, live, tag, startBtnTag, CX + 0.5, FLOOR + 1.0, CZ + 0.8, 1.8f, 2.2f);

		// 4. ЖИВОЙ 3D-БОСС ВАДИМ НА СЦЕНЕ (скин из stripuhoed!)
		VadimBossEntity vadim = ModEntities.VADIM_BOSS.create(l, EntitySpawnReason.TRIGGERED);
		if (vadim != null) {
			vadim.setPos(VADIM_POS.x, VADIM_POS.y, VADIM_POS.z);
			vadim.setHomeYaw(0f); // смотрит на юг (+Z), прямо в зал на игроков!
			vadim.setBossPose(VadimBossEntity.POSE_RAP);
			vadim.setCustomName(Component.literal("MC ВАДИМ НА ТРОНЕ").withStyle(ChatFormatting.RED, ChatFormatting.BOLD));
			vadim.setCustomNameVisible(true);
			vadim.addTag(tag);
			live.add(vadim);
			l.addFreshEntity(vadim);
			res.vadim = vadim;
		}

		// 5. ЖИВАЯ ТОЛПА ЗРИТЕЛЕЙ (14 человек плотным полукругом вокруг ринга — качаются под 100 BPM!)
		double[][] crowdSpots = {
				// Левый (западный) фланг толпы — смотрят на восток-северо-восток
				{CX - 9.5, CZ - 3.5, -75}, {CX - 10.2, CZ - 1.0, -82}, {CX - 9.8, CZ + 1.5, -90},
				{CX - 10.4, CZ + 4.0, -105}, {CX - 9.2, CZ + 6.5, -120},
				// Правый (восточный) фланг толпы — смотрят на запад-северо-запад
				{CX + 10.5, CZ - 3.5, 75}, {CX + 11.2, CZ - 1.0, 82}, {CX + 10.8, CZ + 1.5, 90},
				{CX + 11.4, CZ + 4.0, 105}, {CX + 10.2, CZ + 6.5, 120},
				// Южный полукруг за игроками — смотрят прямо на сцену (на север = 180)
				{CX - 6.5, CZ + 9.5, -155}, {CX - 3.5, CZ + 10.2, -172},
				{CX + 4.5, CZ + 10.2, 172}, {CX + 7.5, CZ + 9.5, 155}
		};
		for (int i = 0; i < crowdSpots.length; i++) {
			CrowdMemberEntity cm = ModEntities.CROWD_MEMBER.create(l, EntitySpawnReason.TRIGGERED);
			if (cm != null) {
				cm.setPos(crowdSpots[i][0], FLOOR + 1.0, crowdSpots[i][1]);
				cm.setHomeYaw((float) crowdSpots[i][2]);
				cm.setVariant(i % 3);
				cm.setMood(CrowdMemberEntity.MOOD_GROOVE);
				cm.addTag(tag);
				live.add(cm);
				l.addFreshEntity(cm);
				res.crowd.add(cm);
			}
		}

		// 6. ДВЕ ПОДВИЖНЫЕ СТАЛЬНЫЕ СТЕНЫ КОМНАТЫ-ПРЕССА (BlockDisplay 7×5×1 внутри освещённого воздуха + реальные блоки следом!)
		res.pressWallNorth = spawnPressWall(l, live, tag, PRESS_X0, FLOOR + 1, PRESS_Z0, -0.85f);
		res.pressWallSouth = spawnPressWall(l, live, tag, PRESS_X0, FLOOR + 1, PRESS_Z1, 0.85f);

		return res;
	}

	private static Display.BlockDisplay spawnPressWall(ServerLevel l, List<Entity> live, String tag, double x, double y, double z, float initShiftZ) {
		Display.BlockDisplay bd = EntityType.BLOCK_DISPLAY.create(l, EntitySpawnReason.TRIGGERED);
		if (bd == null) return null;
		bd.setBlockState(Blocks.IRON_BLOCK.defaultBlockState());
		bd.setPos(x, y, z);
		bd.setWidth(14.0f);  // огромный culling-box, чтобы стены НИКОГДА не исчезали из кадра!
		bd.setHeight(8.0f);
		bd.setBrightnessOverride(new Brightness(13, 13));
		bd.setTransformationInterpolationDelay(0);
		bd.setTransformationInterpolationDuration(2);
		bd.setTransformation(new Transformation(new Vector3f(0f, 0f, initShiftZ), null, new Vector3f(7.0f, 5.0f, 1.0f), null));
		bd.setViewRange(4.0f);
		bd.addTag(tag);
		live.add(bd);
		l.addFreshEntity(bd);
		return bd;
	}

	/** Очищает реальные блоки внутри камеры Пресса (при сбросе или перед новым запуском). */
	static void resetPressBlocks(ServerLevel l) {
		BlockState air = Blocks.AIR.defaultBlockState();
		for (int x = PRESS_X0; x <= PRESS_X1; x++) {
			for (int z = PRESS_Z0; z <= PRESS_Z1; z++) {
				for (int y = FLOOR + 1; y <= PRESS_CEIL - 1; y++) {
					if (x == 642 && z == DOOR_Z && (y == PRESS_CEIL - 1 || y == PRESS_CEIL - 2)) continue;
					if (x == 642 && z == DOOR_Z && y == FLOOR + 3) continue;
					setReal(l, x, y, z, air);
				}
			}
		}
		setReal(l, 642, PRESS_CEIL - 1, DOOR_Z, Blocks.IRON_CHAIN.defaultBlockState());
		setReal(l, 642, PRESS_CEIL - 2, DOOR_Z, Blocks.LANTERN.defaultBlockState().setValue(LanternBlock.HANGING, true));
		setReal(l, 642, FLOOR + 3, DOOR_Z, Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 11));
	}

	/**
	 * Плавно сдвигает две стальные стены пресса по прогрессу p = 0.0 (у краёв) .. 1.0 (схлопнуты на z = -8.5!)
	 * через Transformation + интерполяцию И одновременно застраивает тыл реальными стальными блоками!
	 */
	static void updatePressWalls(ServerLevel l, Display.BlockDisplay north, Display.BlockDisplay south, float p) {
		float clamped = Math.max(0f, Math.min(1f, p));
		float shiftN = -0.85f + clamped * 3.35f; // передняя грань: -11.85 -> -8.50
		float shiftS = 0.85f - clamped * 3.35f;  // передняя грань: -5.15  -> -8.50
		if (north != null && !north.isRemoved()) {
			north.setTransformationInterpolationDelay(0);
			north.setTransformationInterpolationDuration(2);
			north.setTransformation(new Transformation(new Vector3f(0f, 0f, shiftN), null, new Vector3f(7.0f, 5.0f, 1.0f), null));
		}
		if (south != null && !south.isRemoved()) {
			south.setTransformationInterpolationDelay(0);
			south.setTransformationInterpolationDuration(2);
			south.setTransformation(new Transformation(new Vector3f(0f, 0f, shiftS), null, new Vector3f(7.0f, 5.0f, 1.0f), null));
		}
		// Подкрепляем двигающуюся плиту настоящими железными блоками сзади (1 слой на каждые ~33% сжатия!)
		int solidLayers = (int) Math.floor(clamped * 3.0f);
		BlockState iron = Blocks.IRON_BLOCK.defaultBlockState();
		for (int layer = 0; layer < solidLayers && layer < 3; layer++) {
			int zn = PRESS_Z0 + layer;
			int zs = PRESS_Z1 - layer;
			for (int x = PRESS_X0; x <= PRESS_X1; x++) {
				for (int y = FLOOR + 1; y <= PRESS_CEIL - 1; y++) {
					if (!l.getBlockState(new BlockPos(x, y, zn)).is(Blocks.IRON_BLOCK)) setReal(l, x, y, zn, iron);
					if (!l.getBlockState(new BlockPos(x, y, zs)).is(Blocks.IRON_BLOCK)) setReal(l, x, y, zs, iron);
				}
			}
		}
	}
}
