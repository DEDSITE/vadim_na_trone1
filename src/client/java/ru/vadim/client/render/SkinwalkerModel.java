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
 * Тело Скинволкера со скином игрока (64×64):
 *  - Фаза 0: обычный человек (идёт, машет руками/ногами, смотрит на игрока).
 *  - Фаза 1: замирает, голова с хрустом сворачивается набок и дёргается, тело приподнимается.
 *  - Фаза 2: тело поднято паучьими ногами, наклонено вперёд, человеческие руки и ноги безвольно свисают,
 *    а голова скрывается (её заменяет чёрная голова со светящимися белыми глазами в SkinwalkerSpiderModel).
 */
public class SkinwalkerModel extends EntityModel<SkinwalkerRenderState> {
	public static final ModelLayerLocation LAYER = new ModelLayerLocation(VadimNaTrone.id("skinwalker_human"), "main");

	private final ModelPart torso, head, rightArm, leftArm, rightLeg, leftLeg;

	public SkinwalkerModel(ModelPart root) {
		super(root);
		torso = root.getChild("torso");
		head = torso.getChild("head");
		rightArm = torso.getChild("right_arm");
		leftArm = torso.getChild("left_arm");
		rightLeg = torso.getChild("right_leg");
		leftLeg = torso.getChild("left_leg");
	}

	public static LayerDefinition createBodyLayer() {
		MeshDefinition mesh = new MeshDefinition();
		PartDefinition r = mesh.getRoot();
		// Торс как родитель всех человеческих частей, чтобы плавно поднимать и наклонять всё тело целиком
		PartDefinition torso = r.addOrReplaceChild("torso",
				CubeListBuilder.create().texOffs(16, 16).addBox(-4f, 0f, -2f, 8f, 12f, 4f),
				PartPose.offset(0f, 0f, 0f));
		torso.addOrReplaceChild("jacket",
				CubeListBuilder.create().texOffs(16, 32).addBox(-4f, 0f, -2f, 8f, 12f, 4f, new CubeDeformation(0.25f)),
				PartPose.ZERO);

		PartDefinition head = torso.addOrReplaceChild("head",
				CubeListBuilder.create().texOffs(0, 0).addBox(-4f, -8f, -4f, 8f, 8f, 8f),
				PartPose.offset(0f, 0f, 0f));
		head.addOrReplaceChild("hat",
				CubeListBuilder.create().texOffs(32, 0).addBox(-4f, -8f, -4f, 8f, 8f, 8f, new CubeDeformation(0.5f)),
				PartPose.ZERO);

		PartDefinition rArm = torso.addOrReplaceChild("right_arm",
				CubeListBuilder.create().texOffs(40, 16).addBox(-3f, -2f, -2f, 4f, 12f, 4f),
				PartPose.offset(-5f, 2f, 0f));
		rArm.addOrReplaceChild("right_sleeve",
				CubeListBuilder.create().texOffs(40, 32).addBox(-3f, -2f, -2f, 4f, 12f, 4f, new CubeDeformation(0.25f)),
				PartPose.ZERO);

		PartDefinition lArm = torso.addOrReplaceChild("left_arm",
				CubeListBuilder.create().texOffs(32, 48).addBox(-1f, -2f, -2f, 4f, 12f, 4f),
				PartPose.offset(5f, 2f, 0f));
		lArm.addOrReplaceChild("left_sleeve",
				CubeListBuilder.create().texOffs(48, 48).addBox(-1f, -2f, -2f, 4f, 12f, 4f, new CubeDeformation(0.25f)),
				PartPose.ZERO);

		PartDefinition rLeg = torso.addOrReplaceChild("right_leg",
				CubeListBuilder.create().texOffs(0, 16).addBox(-2f, 0f, -2f, 4f, 12f, 4f),
				PartPose.offset(-1.9f, 12f, 0f));
		rLeg.addOrReplaceChild("right_pants",
				CubeListBuilder.create().texOffs(0, 32).addBox(-2f, 0f, -2f, 4f, 12f, 4f, new CubeDeformation(0.25f)),
				PartPose.ZERO);

		PartDefinition lLeg = torso.addOrReplaceChild("left_leg",
				CubeListBuilder.create().texOffs(16, 48).addBox(-2f, 0f, -2f, 4f, 12f, 4f),
				PartPose.offset(1.9f, 12f, 0f));
		lLeg.addOrReplaceChild("left_pants",
				CubeListBuilder.create().texOffs(0, 48).addBox(-2f, 0f, -2f, 4f, 12f, 4f, new CubeDeformation(0.25f)),
				PartPose.ZERO);

		return LayerDefinition.create(mesh, 64, 64);
	}

	@Override
	public void setupAnim(SkinwalkerRenderState s) {
		super.setupAnim(s);
		float m = s.morph;
		float smooth = m * m * (3f - 2f * m);

		// В паучьей форме прячем человеческую голову (поверх рисуется чёрная голова со светящимися глазами)
		head.visible = (s.phase != SkinwalkerEntity.P_CHASE);

		// Подъём и наклон тела на паучьих ногах + лёгкое покачивание в такт шагу
		float bounce = s.phase == SkinwalkerEntity.P_CHASE
				? Mth.abs(Mth.sin(s.walkAnimationPos * 0.9f)) * 2.2f * Math.min(1f, s.walkAnimationSpeed + 0.25f)
				: 0f;
		torso.y = -14.0f * smooth - bounce;
		torso.xRot = 0.62f * smooth;
		torso.zRot = s.phase == SkinwalkerEntity.P_CHASE
				? Mth.sin(s.walkAnimationPos * 0.9f) * 0.08f * Math.min(1f, s.walkAnimationSpeed + 0.2f)
				: 0f;

		if (s.phase == SkinwalkerEntity.P_DISGUISE) {
			// Обычная человеческая походка
			head.yRot = s.yRot * Mth.DEG_TO_RAD;
			head.xRot = s.xRot * Mth.DEG_TO_RAD;
			head.zRot = 0f;
			float limb = Mth.cos(s.walkAnimationPos * 0.6662f) * 1.4f * s.walkAnimationSpeed;
			rightLeg.xRot = limb;
			leftLeg.xRot = -limb;
			rightArm.xRot = -limb * 0.6f;
			leftArm.xRot = limb * 0.6f;
			rightArm.zRot = Mth.cos(s.ageInTicks * 0.09f) * 0.05f + 0.05f;
			leftArm.zRot = -rightArm.zRot;
		} else if (s.phase == SkinwalkerEntity.P_TRANSFORM) {
			// Хруст шеи: голова резко сворачивается набок и дёргается
			float jitter = m > 0.35f ? Mth.sin(s.ageInTicks * 2.7f) * 0.18f : 0f;
			head.yRot = s.yRot * Mth.DEG_TO_RAD + 0.45f * smooth + jitter;
			head.xRot = -0.35f * smooth + jitter * 0.5f;
			head.zRot = 0.95f * smooth + jitter;
			// Руки и ноги обмякают и свисают вертикально вниз при подъёме
			rightArm.xRot = -torso.xRot + Mth.sin(s.ageInTicks * 1.3f) * 0.12f * smooth;
			leftArm.xRot = -torso.xRot - Mth.sin(s.ageInTicks * 1.3f) * 0.12f * smooth;
			rightArm.zRot = 0.2f * smooth;
			leftArm.zRot = -0.2f * smooth;
			rightLeg.xRot = -torso.xRot * 0.85f;
			leftLeg.xRot = -torso.xRot * 0.85f;
		} else {
			// Погоня: человеческие руки и ноги безвольно болтаются под наклонённым телом
			float sway = Mth.sin(s.walkAnimationPos * 0.9f) * 0.28f * Math.min(1f, s.walkAnimationSpeed + 0.3f);
			rightArm.xRot = -torso.xRot + sway;
			leftArm.xRot = -torso.xRot - sway;
			rightArm.zRot = 0.22f + Mth.cos(s.ageInTicks * 0.3f) * 0.08f;
			leftArm.zRot = -0.22f - Mth.cos(s.ageInTicks * 0.3f) * 0.08f;
			rightLeg.xRot = -torso.xRot * 0.75f - sway * 0.8f;
			leftLeg.xRot = -torso.xRot * 0.75f + sway * 0.8f;
			rightLeg.zRot = 0.08f;
			leftLeg.zRot = -0.08f;
		}
	}
}
