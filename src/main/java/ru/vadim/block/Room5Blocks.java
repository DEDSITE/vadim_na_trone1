package ru.vadim.block;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.material.MapColor;
import ru.vadim.VadimNaTrone;
import ru.vadim.util.Ids;

/** Комната 5 «Казино Вадима» (этап 8): бордово-золотой ковёр, обои ар-деко, панели красного дерева, неоновые ленты и зелёное сукно. */
public final class Room5Blocks {
	public static final Block CARPET = reg("casino_carpet", MapColor.COLOR_RED, SoundType.WOOL, 0);
	public static final Block CARPET_ALT = reg("casino_carpet_alt", MapColor.COLOR_BLUE, SoundType.WOOL, 0);
	public static final Block WALL = reg("casino_wall", MapColor.COLOR_BROWN, SoundType.WOOD, 0);
	public static final Block WALL_TRIM = reg("casino_wall_trim", MapColor.TERRACOTTA_BROWN, SoundType.WOOD, 0);
	public static final Block NEON_PURPLE = reg("casino_neon_purple", MapColor.COLOR_PURPLE, SoundType.GLASS, 15);
	public static final Block NEON_GOLD = reg("casino_neon_gold", MapColor.GOLD, SoundType.GLASS, 15);
	public static final Block FELT = reg("casino_felt", MapColor.COLOR_GREEN, SoundType.WOOL, 0);

	private Room5Blocks() {}

	private static Block reg(String name, MapColor c, SoundType s, int light) {
		var p = Ids.block(name).mapColor(c).strength(-1f, 3600000f).sound(s);
		if (light > 0) p = p.lightLevel(st -> light);
		return Registry.register(BuiltInRegistries.BLOCK, VadimNaTrone.id(name), new Block(p));
	}

	public static void init() {}
}
