package ru.vadim.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import ru.vadim.VadimNaTrone;
import ru.vadim.entity.VadimBossEntity;

/**
 * Рендер 3D-босса Вадима на сцене Клуба «ТРОН»:
 * точный скин из Стрипухоеда + живая анимация рэп-баттла под единый 100 BPM (рука с микрофоном, кач головой, ярость, поражение).
 */
public class VadimBossRenderer extends HumanoidMobRenderer<VadimBossEntity, VadimBossRenderer.State, VadimBossRenderer.Model> {
	private static final Identifier TEX = VadimNaTrone.id("textures/entity/vadim_boss.png");

	public VadimBossRenderer(EntityRendererProvider.Context ctx) {
		super(ctx, new Model(ctx.bakeLayer(ModelLayers.PLAYER)), 0.55f);
	}

	@Override public Identifier getTextureLocation(State s) { return TEX; }
	@Override public State createRenderState() { return new State(); }

	@Override
	public void extractRenderState(VadimBossEntity e, State s, float pt) {
		super.extractRenderState(e, s, pt);
		s.bossPose = e.getBossPose();
	}

	@Override
	protected void scale(State s, PoseStack ps) {
		// Чуть крупнее обычного игрока — ощущается именно как босс на сцене!
		float sc = 1.12f;
		ps.scale(sc, sc, sc);
		if (s.bossPose == VadimBossEntity.POSE_DEFEATED) {
			ps.translate(0.0f, 0.34f, 0.0f); // опустился на колени
		} else if (s.bossPose == VadimBossEntity.POSE_RAP || s.bossPose == VadimBossEntity.POSE_RAGE) {
			float bpm = (float) ru.vadim.client.room.Room6BeatPlayer.bpm();
			float beat = (s.ageInTicks / 20.0f) * (bpm / 60.0f) * Mth.TWO_PI;
			float bounce = Math.abs(Mth.sin(beat * 0.5f)) * (s.bossPose == VadimBossEntity.POSE_RAGE ? 0.11f : 0.07f);
			ps.translate(0.0f, -bounce, 0.0f);
		}
	}

	public static class State extends HumanoidRenderState {
		public int bossPose = VadimBossEntity.POSE_IDLE;
	}

	public static class Model extends HumanoidModel<State> {
		public Model(ModelPart root) { super(root); }

		@Override
		public void setupAnim(State s) {
			super.setupAnim(s);
			float t = s.ageInTicks / 20.0f;
			float bpm = (float) ru.vadim.client.room.Room6BeatPlayer.bpm();
			float beat = t * (bpm / 60.0f) * Mth.TWO_PI; // точный кач под BPM текущего бита!
			if (s.bossPose == VadimBossEntity.POSE_DEFEATED) {
				// Повержен: голова опущена, руки бессильно висят вперёд
				head.xRot = 0.65f;
				body.xRot = 0.25f;
				rightArm.xRot = -0.35f;
				rightArm.zRot = 0.12f;
				leftArm.xRot = -0.35f;
				leftArm.zRot = -0.12f;
				rightLeg.xRot = -1.25f;
				leftLeg.xRot = -1.25f;
				return;
			}
			float nod = Mth.sin(beat) * (s.bossPose == VadimBossEntity.POSE_RAGE ? 0.16f : 0.09f);
			head.xRot += nod;
			if (s.bossPose == VadimBossEntity.POSE_IDLE) {
				// Пафосная стойка: правая рука держит микрофон у груди, левая свободно покачивается
				rightArm.xRot = -0.95f + Mth.sin(t * 2.1f) * 0.06f;
				rightArm.yRot = -0.22f;
				leftArm.xRot = -0.12f + Mth.sin(beat * 0.5f) * 0.10f;
				leftArm.zRot = -0.14f;
			} else if (s.bossPose == VadimBossEntity.POSE_RAP) {
				// Рэп-подача: правая с микрофоном у рта, левая активно «качает» и тычет в зал на каждую долю
				rightArm.xRot = -1.45f + Mth.sin(beat) * 0.10f;
				rightArm.yRot = -0.32f;
				leftArm.xRot = -1.15f + Mth.sin(beat) * 0.45f;
				leftArm.yRot = 0.18f + Mth.cos(beat * 0.5f) * 0.20f;
				leftArm.zRot = -0.18f;
			} else if (s.bossPose == VadimBossEntity.POSE_RAGE) {
				// Ярость: агрессивная подача обеими руками под бит!
				rightArm.xRot = -1.55f + Mth.sin(beat * 2.0f) * 0.18f;
				rightArm.yRot = -0.28f;
				leftArm.xRot = -1.85f + Mth.cos(beat * 2.0f) * 0.45f;
				leftArm.zRot = -0.28f;
			}
		}
	}
}
