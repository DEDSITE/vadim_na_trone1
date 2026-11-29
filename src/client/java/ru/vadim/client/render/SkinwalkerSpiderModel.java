package ru.vadim.client.render;

import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.util.Mth;
import ru.vadim.VadimNaTrone;
import ru.vadim.entity.SkinwalkerEntity;

/**
 * Паучья составляющая Скинволкера: 4 длинные сочленённые чёрные ноги (с 2-костной обратной кинематикой,
 * чтобы каждая лапа реально шагала по полу y=24 и отталкивалась от земли без левитации!)
 * и отдельная модель чёрной головы со светящимися белыми точками-глазами.
 */
public class SkinwalkerSpiderModel extends EntityModel<SkinwalkerRenderState> {
	public static final ModelLayerLocation LEGS_LAYER = new ModelLayerLocation(VadimNaTrone.id("skinwalker_legs"), "main");
	public static final ModelLayerLocation HEAD_LAYER = new ModelLayerLocation(VadimNaTrone.id("skinwalker_head"), "main");
	public static final ModelLayerLocation EYES_LAYER = new ModelLayerLocation(VadimNaTrone.id("skinwalker_eyes"), "main");

	/** Длины двух основных сегментов каждой паучьей ноги (в пикселях модели, 16 px = 1 блок). */
	private static final float L1 = 16.5f;
	private static final float L2 = 22.5f;
	private static final float GROUND_Y = 24.0f;

	private final boolean legsMode;
	private final ModelPart[] hip = new ModelPart[4];
	private final ModelPart[] upper = new ModelPart[4];
	private final ModelPart[] lower = new ModelPart[4];
	private final ModelPart darkHead;

	public SkinwalkerSpiderModel(ModelPart root, boolean legsMode) {
		super(root);
		this.legsMode = legsMode;
		if (legsMode) {
			for (int i = 0; i < 4; i++) {
				hip[i] = root.getChild("hip_" + i);
				upper[i] = hip[i].getChild("upper_" + i);
				lower[i] = upper[i].getChild("lower_" + i);
			}
			darkHead = null;
		} else {
			darkHead = root.getChild("dark_head");
		}
	}

	/** 4 длинные паучьи ноги, растущие из спины (иерархия hip -> upper -> lower -> claw). Текстура 64×64 (legs.png). */
	public static LayerDefinition createLegsLayer() {
		MeshDefinition mesh = new MeshDefinition();
		PartDefinition r = mesh.getRoot();
		// Точки крепления на спине (верхние и нижние пары, слева и справа)
		float[][] roots = {
				{-2.5f, -10.5f, 1.5f},  // 0: правая передняя
				{ 2.5f, -10.5f, 1.5f},  // 1: левая передняя
				{-2.5f,  -6.5f, 2.5f},  // 2: правая задняя
				{ 2.5f,  -6.5f, 2.5f}   // 3: левая задняя
		};
		for (int i = 0; i < 4; i++) {
			PartDefinition h = r.addOrReplaceChild("hip_" + i, CubeListBuilder.create(),
					PartPose.offset(roots[i][0], roots[i][1], roots[i][2]));
			// Верхний сегмент направлен вдоль +Z длиной L1 (16.5 px), чуть сужается к колену
			PartDefinition u = h.addOrReplaceChild("upper_" + i,
					CubeListBuilder.create()
							.texOffs(0, 42).addBox(-1.2f, -1.2f, 0f, 2.4f, 2.4f, 8.5f)
							.texOffs(24, 42).addBox(-1.0f, -1.0f, 8.0f, 2.0f, 2.0f, 9.0f),
					PartPose.ZERO);
			// Нижний сегмент от колена (z = L1) длиной L2 (22.5 px) до острия лапы на полу
			u.addOrReplaceChild("lower_" + i,
					CubeListBuilder.create()
							.texOffs(10, 8).addBox(-0.9f, -0.9f, 0f, 1.8f, 1.8f, 12.5f)
							.texOffs(3, 33).addBox(-0.65f, -0.65f, 12.0f, 1.3f, 1.3f, 10.5f),
					PartPose.offset(0f, 0f, L1));
		}
		return LayerDefinition.create(mesh, 64, 64);
	}

	/** Чёрная голова (сплошной чёрный head.png). */
	public static LayerDefinition createHeadLayer() {
		MeshDefinition mesh = new MeshDefinition();
		PartDefinition r = mesh.getRoot();
		r.addOrReplaceChild("dark_head",
				CubeListBuilder.create().texOffs(0, 0).addBox(-4.1f, -8.1f, -4.1f, 8.2f, 8.2f, 8.2f),
				PartPose.offset(0f, -14.0f, 0f));
		return LayerDefinition.create(mesh, 64, 64);
	}

	/** Оверлей светящихся белых точек-глаз чуть-чуть впереди чёрной головы (без z-fighting). */
	public static LayerDefinition createEyesLayer() {
		MeshDefinition mesh = new MeshDefinition();
		PartDefinition r = mesh.getRoot();
		r.addOrReplaceChild("dark_head",
				CubeListBuilder.create().texOffs(0, 0).addBox(-4.1f, -8.1f, -4.1f, 8.2f, 8.2f, 8.2f, new CubeDeformation(0.18f)),
				PartPose.offset(0f, -14.0f, 0f));
		return LayerDefinition.create(mesh, 64, 64);
	}

	@Override
	public void setupAnim(SkinwalkerRenderState s) {
		super.setupAnim(s);
		float m = s.morph;
		float smooth = m * m * (3f - 2f * m);
		float bounce = s.phase == SkinwalkerEntity.P_CHASE
				? Mth.abs(Mth.sin(s.walkAnimationPos * 0.9f)) * 2.2f * Math.min(1f, s.walkAnimationSpeed + 0.25f)
				: 0f;

		if (!legsMode) {
			darkHead.visible = (s.phase == SkinwalkerEntity.P_CHASE);
			darkHead.y = -14.0f - bounce;
			darkHead.z = -1.2f;
			darkHead.yRot = s.yRot * Mth.DEG_TO_RAD;
			darkHead.xRot = s.xRot * Mth.DEG_TO_RAD + 0.12f;
			darkHead.zRot = Mth.sin(s.ageInTicks * 0.35f) * 0.10f;
			return;
		}

		// Ноги видны только при превращении и погоне
		boolean show = s.phase != SkinwalkerEntity.P_DISGUISE && smooth > 0.02f;
		float[][] baseHip = {
				{-2.5f, -10.5f, 1.5f},
				{ 2.5f, -10.5f, 1.5f},
				{-2.5f,  -6.5f, 2.5f},
				{ 2.5f,  -6.5f, 2.5f}
		};
		// Точки опоры 4 лап на полу (y = 24): компактная ширина (±13 px), чтобы влезать в узкие дверные проёмы без клиппинга в стены
		float[][] restFoot = {
				{-13.0f, GROUND_Y, -10.5f},  // 0: правая передняя
				{ 13.0f, GROUND_Y, -10.5f},  // 1: левая передняя
				{-14.0f, GROUND_Y,  11.5f},  // 2: правая задняя
				{ 14.0f, GROUND_Y,  11.5f}   // 3: левая задняя
		};
		// Диагональные пары: (0 + 3) в противофазе с (1 + 2) — настоящая устойчивая походка!
		float[] phaseOff = {0f, Mth.PI, Mth.PI, 0f};

		float moveSpeed = Mth.clamp(s.walkAnimationSpeed * 1.35f, 0f, 1.15f);
		float stride = 11.5f * moveSpeed;
		float stepHeight = 8.5f * moveSpeed;
		float walkCycle = s.walkAnimationPos * 0.9f;

		for (int i = 0; i < 4; i++) {
			hip[i].visible = show;
			if (!show) continue;

			// Корень ноги привязан к поднимающейся спине тела
			float hx = baseHip[i][0];
			float hy = (baseHip[i][1] + 14.0f) - 14.0f * smooth - bounce;
			float hz = baseHip[i][2];
			hip[i].x = hx;
			hip[i].y = hy;
			hip[i].z = hz;

			// Плавный рост ног при превращении
			float sc = 0.08f + 0.92f * smooth;
			hip[i].xScale = sc;
			hip[i].yScale = sc;
			hip[i].zScale = sc;

			// Вычисляем целевую точку ступни (в локальном масштабе после sc)
			float cyc = walkCycle + phaseOff[i];
			float sinC = Mth.sin(cyc);
			float cosC = Mth.cos(cyc);

			// Когда sinC > 0 — нога переносится по дуге в воздухе; когда sinC <= 0 — жёстко стоит на полу и толкает тело!
			float lift = (sinC > 0f && s.phase == SkinwalkerEntity.P_CHASE) ? sinC * stepHeight : 0f;
			float zShift = (s.phase == SkinwalkerEntity.P_CHASE) ? (-cosC * stride) : 0f;
			float xWiggle = (s.phase == SkinwalkerEntity.P_CHASE) ? (sinC * 1.5f * moveSpeed * (i % 2 == 0 ? -1f : 1f)) : 0f;

			// Во время превращения лапы плавно выезжают от тела к своим опорным точкам на полу
			float fx = Mth.lerp(smooth, hx * 2.2f, restFoot[i][0] + xWiggle);
			float fy = Mth.lerp(smooth, hy + 10.0f, restFoot[i][1] - lift);
			float fz = Mth.lerp(smooth, hz + 4.0f, restFoot[i][2] + zShift);

			solveTwoBoneIK(i, (fx - hx) / sc, (fy - hy) / sc, (fz - hz) / sc);
		}
	}

	/**
	 * Аналитическая 2-костная IK: направляет hip (по Y), upper (бедро вверх-наружу) и lower (колено вниз к полу),
	 * чтобы кончик нижней кости (длина L1 + L2) точно попадал в целевую точку (dx, dy, dz) в координатах модели (+Y вниз).
	 */
	private void solveTwoBoneIK(int i, float dx, float dy, float dz) {
		// Горизонтальный поворот ноги в сторону цели (в ModelPart yRot поворачивает +Z к +X при -yRot или +X при +yRot; проверим: rotY(a) переводит (0,0,1) -> (sin a, 0, cos a))
		float yaw = (float) Math.atan2(dx, dz);
		float horiz = Mth.sqrt(dx * dx + dz * dz);
		float dist = Mth.sqrt(horiz * horiz + dy * dy);
		float maxReach = (L1 + L2) * 0.995f;
		float minReach = Math.abs(L2 - L1) + 0.5f;
		float d = Mth.clamp(dist, minReach, maxReach);

		// В плоскости (horiz вперед по +Z, -dy вверх по -Y):
		// Угол прямой до цели от горизонта (+Z вверх = положительный pitch)
		float targetElev = (float) Math.atan2(-dy, horiz);

		// Теорема косинусов: угол при бедре (поднимаем колено ВВЕРХ!) и угол сгиба колена вниз
		float cosA = Mth.clamp((L1 * L1 + d * d - L2 * L2) / (2f * L1 * d), -1f, 1f);
		float angleA = (float) Math.acos(cosA);

		float cosB = Mth.clamp((L1 * L1 + L2 * L2 - d * d) / (2f * L1 * L2), -1f, 1f);
		float angleB = (float) Math.acos(cosB);

		// В ModelPart вращение xRot > 0 поворачивает +Z вверх (-Y) (т.к. y' = y cos - z sin -> для (0,0,1): y' = -sin(xRot) = вверх!)
		float upperElev = targetElev + angleA;
		float kneeBend = -(Mth.PI - angleB); // сгибаем вниз к полу

		hip[i].yRot = yaw;
		hip[i].xRot = 0f;
		hip[i].zRot = 0f;

		upper[i].xRot = upperElev;
		upper[i].yRot = 0f;
		upper[i].zRot = 0f;

		lower[i].xRot = kneeBend;
		lower[i].yRot = 0f;
		lower[i].zRot = 0f;
	}
}
