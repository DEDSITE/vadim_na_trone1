package ru.vadim.world;

import net.lenna.stagefx.block.ModBlocks;
import net.lenna.stagefx.block.MovingHeadSpotlightBlock;
import net.lenna.stagefx.blockentity.MovingHeadSpotlightBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.Objects;
import java.util.UUID;

/**
 * Серверный DMX-контроллер для 8 потолочных прожекторов StageFX (moving_head_spotlight)
 * + пиротехника сцены (4 фонтана холодных искр cold_spark_machine и 2 CO2-пушки dmx_co2_jet).
 *
 * Прожектора висят на двух концертных фермах (stagefx:truss) на высоте CEIL - 3 (y = 72)
 * креплением вверх (foot = UP) и динамически меняют цвета, размах, прицел и авто-трекинг
 * под фазы клуба, 99.89 BPM, ходы Вадима, каждого MC и драматичную дверь «ВЫЙДЕТ ТОЛЬКО ОДИН»!
 */
public final class Room6Lights {
	private static final int Y_SPOT = Room6Arena.CEIL - 3; // y = 72, прямо под фермой y = 73!

	// 4 прожектора на передней сценической ферме (индексы 0..3) и 4 на центральной ринг-ферме (4..7)
	public static final BlockPos[] SPOTS = {
			new BlockPos(Room6Arena.CX - 7, Y_SPOT, Room6Arena.Z0 + 7),
			new BlockPos(Room6Arena.CX - 2, Y_SPOT, Room6Arena.Z0 + 7),
			new BlockPos(Room6Arena.CX + 3, Y_SPOT, Room6Arena.Z0 + 7),
			new BlockPos(Room6Arena.CX + 8, Y_SPOT, Room6Arena.Z0 + 7),
			new BlockPos(Room6Arena.CX - 7, Y_SPOT, Room6Arena.CZ + 2),
			new BlockPos(Room6Arena.CX - 2, Y_SPOT, Room6Arena.CZ + 2),
			new BlockPos(Room6Arena.CX + 3, Y_SPOT, Room6Arena.CZ + 2),
			new BlockPos(Room6Arena.CX + 8, Y_SPOT, Room6Arena.CZ + 2)
	};

	// Позиции 4 спаркуляров (cold_spark_machine) на кромке сцены
	public static final double[][] SPARK_POS = {
			{Room6Arena.CX - 4.5, Room6Arena.FLOOR + 2.38, Room6Arena.Z0 + 8.38},
			{Room6Arena.CX - 2.0, Room6Arena.FLOOR + 2.38, Room6Arena.Z0 + 8.38},
			{Room6Arena.CX + 3.0, Room6Arena.FLOOR + 2.38, Room6Arena.Z0 + 8.38},
			{Room6Arena.CX + 5.5, Room6Arena.FLOOR + 2.38, Room6Arena.Z0 + 8.38}
	};

	// Позиции 2 CO2-пушек (dmx_co2_jet) по углам сцены
	public static final double[][] CO2_POS = {
			{Room6Arena.CX - 8.5, Room6Arena.FLOOR + 2.55, Room6Arena.Z0 + 8.20},
			{Room6Arena.CX + 9.5, Room6Arena.FLOOR + 2.55, Room6Arena.Z0 + 8.20}
	};

	private static final Vec3 DOOR_TARGET = new Vec3(Room6Arena.DOOR_X - 0.35, Room6Arena.FLOOR + 2.6, Room6Arena.DOOR_Z + 0.5);
	private static final Vec3 RING_CENTER = new Vec3(Room6Arena.CX + 0.5, Room6Arena.FLOOR + 1.4, Room6Arena.CZ + 2.8);
	private static final Vec3 MIRROR_BALL = new Vec3(Room6Arena.CX + 0.5, Room6Arena.CEIL - 1.5, Room6Arena.CZ - 3.5);

	private static int sparkTicks = 0;
	private static int co2Ticks = 0;

	private Room6Lights() {}

	/** Ставит 8 потолочных прожекторов StageFX на фермы и задаёт начальные параметры лучей. */
	public static void placeSpotlights(ServerLevel l) {
		BlockState spotUp = ModBlocks.MOVING_HEAD_SPOTLIGHT.defaultBlockState()
				.setValue(MovingHeadSpotlightBlock.FOOT, Direction.UP);
		for (int i = 0; i < SPOTS.length; i++) {
			BlockPos pos = SPOTS[i];
			l.setBlock(pos, spotUp, Block.UPDATE_ALL);
			if (l.getBlockEntity(pos) instanceof MovingHeadSpotlightBlockEntity be) {
				be.setActive(true);
				be.setShowCore(true);
				be.setBeamLength(19.0f);
				be.setBeamWidth(0.75f);
				be.setBrightness(0.85f);
				be.setTransitionTicks(6);
				be.setTrackingTarget(null);
				if (i < 4) {
					if ((i & 1) == 0) be.setColor(0.96f, 0.14f, 0.36f);
					else be.setColor(1.00f, 0.72f, 0.16f);
				} else {
					if ((i & 1) == 0) be.setColor(0.68f, 0.18f, 1.00f);
					else be.setColor(0.14f, 0.86f, 1.00f);
				}
				be.aimAt(RING_CENTER, true);
				be.syncToClients();
			}
		}
	}

	/** Если прожекторов на фермах ещё нет — аккуратно доустанавливает их. */
	public static void ensureSpotlights(ServerLevel l) {
		for (BlockPos pos : SPOTS) {
			if (!l.getBlockState(pos).is(ModBlocks.MOVING_HEAD_SPOTLIGHT)) {
				placeSpotlights(l);
				return;
			}
		}
	}

	/** Запускает эффектный выброс холодных искр и/или CO2-дыма на сцене! */
	public static void burstStageFx(ServerLevel l, int sparksDuration, int co2Duration) {
		sparkTicks = Math.max(sparkTicks, sparksDuration);
		co2Ticks = Math.max(co2Ticks, co2Duration);
		if (co2Duration > 0) {
			l.playSound(null, Room6Arena.CX + 0.5, Room6Arena.FLOOR + 3.0, Room6Arena.Z0 + 8.0,
					SoundEvents.FIRE_EXTINGUISH, SoundSource.AMBIENT, 0.85f, 1.35f);
		}
		if (sparksDuration > 0) {
			l.playSound(null, Room6Arena.CX + 0.5, Room6Arena.FLOOR + 3.0, Room6Arena.Z0 + 8.0,
					SoundEvents.FIREWORK_ROCKET_LAUNCH, SoundSource.AMBIENT, 0.75f, 1.25f);
		}
	}

	/** Обновление светового шоу (вызывается из Room6.tick, пока в клубе есть игроки). */
	public static void tick(ServerLevel l, int phase, int subPhase, int verdictWinner,
			boolean finalDoorOpen, UUID activeMcId, UUID vadimId, long tick) {
		tickPyro(l);
		if ((tick & 3L) != 0L) return; // 5 Гц + плавная интерполяция StageFX (transitionTicks = 6)

		float t = tick / 20.0f;
		// Импульс под 99.89 BPM (1 доля ≈ 0.6006 сек)
		float beat = (t * 99.89f / 60.0f);
		float kick = (float) Math.pow(1.0 - (beat % 1.0), 2.6);

		for (int i = 0; i < SPOTS.length; i++) {
			if (!(l.getBlockEntity(SPOTS[i]) instanceof MovingHeadSpotlightBlockEntity be)) continue;
			boolean stageRow = i < 4;
			boolean inner = (i == 1 || i == 2 || i == 5 || i == 6);
			boolean rightSide = (i == 2 || i == 3 || i == 6 || i == 7);

			if (phase >= Room6.PHASE_MORAL) {
				if (be.isActive()) {
					be.setActive(false);
					be.syncFast();
				}
				continue;
			}

			be.setActive(true);
			be.setShowCore(true);
			be.setTransitionTicks(6);

			if (phase == Room6.PHASE_BETRAYAL || phase == Room6.PHASE_PRESS) {
				// Мрачный финал: левые лучи гаснут, правые 4 прожектора бьют прямо в дверь «ВЫЙДЕТ ТОЛЬКО ОДИН»!
				setTrack(be, null);
				if (rightSide) {
					float pulse = 0.75f + 0.25f * Mth.sin(t * 5.0f + i);
					if (finalDoorOpen) {
						be.setColor(0.14f, 1.0f, 0.38f);
					} else {
						be.setColor(1.0f, 0.06f, 0.10f);
					}
					be.setBrightness(pulse);
					be.setBeamLength(22.0f);
					be.setBeamWidth(0.95f);
					be.aimAt(DOOR_TARGET, false);
				} else {
					be.setColor(0.42f, 0.04f, 0.08f);
					be.setBrightness(0.20f);
					be.setBeamLength(13.0f);
					be.setBeamWidth(0.55f);
					be.aimAt(new Vec3(Room6Arena.CX - 4.0 + i * 2.5, Room6Arena.FLOOR + 1.0, Room6Arena.Z0 + 6.5), false);
				}
				be.syncFast();
				continue;
			}

			if (phase == Room6.PHASE_BATTLE && subPhase != Room6Battle.SUB_NONE) {
				switch (subPhase) {
					case Room6Battle.SUB_COUNTIN -> {
						setTrack(be, null);
						boolean flash = ((tick / 6) & 1L) == 0L;
						be.setColor(1.0f, flash ? 0.88f : 0.45f, flash ? 0.65f : 0.15f);
						be.setBrightness(0.55f + 0.45f * kick);
						be.setBeamLength(19.0f);
						be.setBeamWidth(0.85f);
						be.aimAt(RING_CENTER, false);
					}
					case Room6Battle.SUB_VADIM -> {
						if (inner && vadimId != null) {
							// 4 центральных прожектора ведут Вадима в малиново-золотом свете!
							setTrack(be, vadimId);
							be.setTrackOffset(0f, 1.25f, 0f);
							if ((i & 1) == 0) be.setColor(1.0f, 0.12f, 0.24f);
							else be.setColor(1.0f, 0.72f, 0.14f);
							be.setBrightness(0.85f + 0.15f * kick);
							be.setBeamLength(18.0f);
							be.setBeamWidth(0.90f);
						} else {
							// 4 боковых делают агрессивный веер под бит
							setTrack(be, null);
							float ang = t * 1.9f + i * 1.4f;
							be.setColor(0.95f, 0.10f, 0.45f);
							be.setBrightness(0.65f + 0.35f * kick);
							be.setBeamLength(19.0f);
							be.setBeamWidth(0.70f);
							be.aimAt(new Vec3(
									Room6Arena.CX + 0.5 + Mth.sin(ang) * 9.5,
									Room6Arena.FLOOR + 1.2,
									Room6Arena.CZ - 1.5 + Mth.cos(ang * 0.8f) * 7.5), false);
						}
					}
					case Room6Battle.SUB_PLAYER_TURN -> {
						if ((!stageRow || inner) && activeMcId != null) {
							// 6 прожекторов наводятся и ведут активного MC в ярком цианово-белом луче!
							setTrack(be, activeMcId);
							be.setTrackOffset(0f, 1.0f, 0f);
							if (stageRow) be.setColor(0.92f, 0.98f, 1.0f);
							else if ((i & 1) == 0) be.setColor(0.14f, 0.88f, 1.0f);
							else be.setColor(0.45f, 0.68f, 1.0f);
							be.setBrightness(0.82f + 0.18f * kick);
							be.setBeamLength(20.0f);
							be.setBeamWidth(0.85f);
						} else {
							// 2 крайних сценических мягко держат фиолетовый контровик на сцене
							setTrack(be, null);
							be.setColor(0.62f, 0.16f, 0.96f);
							be.setBrightness(0.50f);
							be.setBeamLength(16.0f);
							be.setBeamWidth(0.65f);
							be.aimAt(new Vec3(Room6Arena.CX + 0.5, Room6Arena.FLOOR + 3.0, Room6Arena.Z0 + 6.0), false);
						}
					}
					case Room6Battle.SUB_JUDGING -> {
						// Барабанная дробь: быстрый поиск лучами по залу в бело-золотом свете!
						setTrack(be, null);
						float ang = t * 3.1f + i * 0.9f;
						be.setColor(1.0f, 0.92f, 0.72f);
						be.setBrightness(0.90f);
						be.setBeamLength(20.0f);
						be.setBeamWidth(0.75f);
						be.aimAt(new Vec3(
								Room6Arena.CX + 0.5 + Mth.sin(ang) * 8.5,
								Room6Arena.FLOOR + 1.5,
								Room6Arena.CZ + 1.0 + Mth.cos(ang * 1.2f) * 6.5), false);
					}
					case Room6Battle.SUB_VERDICT -> {
						if (verdictWinner == 1) {
							// Победа команды в раунде: праздничный золотой/изумрудный/циановый салют лучей!
							setTrack(be, null);
							float ang = t * 2.2f + i * 0.85f;
							if (i % 3 == 0) be.setColor(0.18f, 1.0f, 0.48f);
							else if (i % 3 == 1) be.setColor(1.0f, 0.82f, 0.18f);
							else be.setColor(0.16f, 0.90f, 1.0f);
							be.setBrightness(1.0f);
							be.setBeamLength(21.0f);
							be.setBeamWidth(0.95f);
							be.aimAt(new Vec3(
									Room6Arena.CX + 0.5 + Mth.sin(ang) * 7.5,
									Room6Arena.FLOOR + 2.5 + Mth.cos(ang) * 2.0,
									Room6Arena.CZ + 2.0 + Mth.cos(ang) * 5.0), false);
						} else {
							// Вадим забрал раунд: стробящий красный свет на боссе!
							setTrack(be, vadimId);
							be.setTrackOffset(0f, 1.3f, 0f);
							boolean strobe = ((tick / 4) & 1L) == 0L;
							be.setColor(1.0f, 0.08f, 0.14f);
							be.setBrightness(strobe ? 1.0f : 0.35f);
							be.setBeamLength(19.0f);
							be.setBeamWidth(0.95f);
						}
					}
					default -> {
						// Поражение в матче
						setTrack(be, null);
						be.setColor(0.85f, 0.06f, 0.12f);
						be.setBrightness(0.45f);
						be.setBeamLength(16.0f);
						be.setBeamWidth(0.70f);
						be.aimAt(Room6Arena.VADIM_POS, false);
					}
				}
				be.syncFast();
				continue;
			}

			// PHASE_IDLE: атмосферное плавное концертное световое шоу по клубу!
			setTrack(be, null);
			be.setBeamLength(19.0f);
			be.setBeamWidth(0.75f);
			be.setBrightness(0.74f + 0.20f * kick);
			if (stageRow) {
				// 4 прожектора сцены: плавные перекрёстные малиново-золотые лучи по танцполу
				float phaseShift = i * 1.15f;
				float dir = (i < 2) ? 1f : -1f;
				float tx = Room6Arena.CX + 0.5f + Mth.sin(t * 0.72f * dir + phaseShift) * 8.5f;
				float tz = Room6Arena.CZ - 2.0f + Mth.cos(t * 0.52f + phaseShift) * 6.5f;
				if ((i & 1) == 0) be.setColor(0.96f, 0.14f, 0.42f);
				else be.setColor(1.00f, 0.72f, 0.18f);
				be.aimAt(new Vec3(tx, Room6Arena.FLOOR + 1.4, tz), false);
			} else if (inner) {
				// Если игрок уже встал к микрофону до начала баттла — подсвечиваем его ярким циановым лучом!
				if (activeMcId != null) {
					setTrack(be, activeMcId);
					be.setTrackOffset(0f, 1.0f, 0f);
					be.setColor(0.24f, 0.94f, 0.65f);
					be.setBrightness(0.92f);
				} else {
					// 2 центральных ринговых периодически бьют в диско-шар или качаются по центру!
					float cycle = Mth.sin(t * 0.35f);
					be.setColor(0.72f, 0.20f, 1.00f);
					if (cycle > 0.35f) {
						be.aimAt(MIRROR_BALL, false);
					} else {
						float dir = (i == 5) ? 1f : -1f;
						be.aimAt(new Vec3(
								Room6Arena.CX + 0.5 + Mth.sin(t * 0.85f * dir) * 6.0,
								Room6Arena.FLOOR + 1.2,
								Room6Arena.CZ + 2.5 + Mth.cos(t * 0.65f) * 4.5), false);
					}
				}
			} else {
				// 2 крайних ринговых: неоновый циан, плавно скользят вдоль сцены и трибун
				float dir = (i == 4) ? 1f : -1f;
				be.setColor(0.14f, 0.84f, 1.00f);
				be.aimAt(new Vec3(
						Room6Arena.CX + 0.5 + Mth.cos(t * 0.62f * dir + i) * 9.0,
						Room6Arena.FLOOR + 1.6,
						Room6Arena.Z0 + 8.5 + Mth.sin(t * 0.55f + i) * 6.0), false);
			}
			be.syncFast();
		}
	}

	private static void setTrack(MovingHeadSpotlightBlockEntity be, UUID target) {
		if (!Objects.equals(be.getTrackingTarget(), target)) {
			be.setTrackingTarget(target);
		}
	}

	private static void tickPyro(ServerLevel l) {
		if (sparkTicks > 0) {
			sparkTicks--;
			for (double[] p : SPARK_POS) {
				l.sendParticles(ParticleTypes.END_ROD, p[0], p[1], p[2], 3, 0.08, 0.05, 0.08, 0.16);
				l.sendParticles(ParticleTypes.FLAME, p[0], p[1] + 0.25, p[2], 2, 0.06, 0.35, 0.06, 0.04);
				l.sendParticles(ParticleTypes.WAX_ON, p[0], p[1] + 1.1, p[2], 2, 0.14, 0.55, 0.14, 0.03);
			}
		}
		if (co2Ticks > 0) {
			co2Ticks--;
			for (double[] p : CO2_POS) {
				for (int k = 0; k < 4; k++) {
					double vy = 0.28 + k * 0.12;
					l.sendParticles(ParticleTypes.CLOUD, p[0], p[1] + k * 0.65, p[2], 2, 0.12, 0.15, 0.12, vy * 0.15);
				}
			}
		}
	}
}
