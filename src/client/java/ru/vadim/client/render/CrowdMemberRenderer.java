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
import ru.vadim.entity.CrowdMemberEntity;

/**
 * Рендер живой толпы зрителей вокруг ринга андеграунд-клуба «ТРОН»:
 * 3 андеграунд-скина + качание головой/руками в такт 100 BPM (или замирание после поражения Вадима).
 */
public class CrowdMemberRenderer extends HumanoidMobRenderer<CrowdMemberEntity, CrowdMemberRenderer.State, CrowdMemberRenderer.Model> {
	private static final Identifier[] TEX = {
			VadimNaTrone.id("textures/entity/crowd_0.png"),
			VadimNaTrone.id("textures/entity/crowd_1.png"),
			VadimNaTrone.id("textures/entity/crowd_2.png")
	};

	public CrowdMemberRenderer(EntityRendererProvider.Context ctx) {
		super(ctx, new Model(ctx.bakeLayer(ModelLayers.PLAYER)), 0.45f);
	}

	@Override public Identifier getTextureLocation(State s) { return TEX[Math.floorMod(s.variant, TEX.length)]; }
	@Override public State createRenderState() { return new State(); }

	@Override
	public void extractRenderState(CrowdMemberEntity e, State s, float pt) {
		super.extractRenderState(e, s, pt);
		s.variant = e.getVariant();
		s.mood = e.getMood();
		s.phaseOffset = (e.getId() * 0.73f) % Mth.TWO_PI;
	}

	@Override
	protected void scale(State s, PoseStack ps) {
		if (s.mood == CrowdMemberEntity.MOOD_STILL) return;
		float beat = (s.ageInTicks / 20.0f) * (100.0f / 60.0f) * Mth.TWO_PI + s.phaseOffset * 0.25f;
		float amp = s.mood == CrowdMemberEntity.MOOD_HYPE ? 0.14f : 0.05f;
		float bounce = Math.abs(Mth.sin(beat * 0.5f)) * amp;
		ps.translate(0.0f, -bounce, 0.0f);
	}

	public static class State extends HumanoidRenderState {
		public int variant = 0;
		public int mood = CrowdMemberEntity.MOOD_GROOVE;
		public float phaseOffset = 0f;
	}

	public static class Model extends HumanoidModel<State> {
		public Model(ModelPart root) { super(root); }

		@Override
		public void setupAnim(State s) {
			super.setupAnim(s);
			if (s.mood == CrowdMemberEntity.MOOD_STILL) {
				rightArm.xRot = 0f;
				leftArm.xRot = 0f;
				return;
			}
			float beat = (s.ageInTicks / 20.0f) * (100.0f / 60.0f) * Mth.TWO_PI + s.phaseOffset * 0.25f;
			head.xRot += Mth.sin(beat) * (s.mood == CrowdMemberEntity.MOOD_HYPE ? 0.20f : 0.12f);
			if (s.mood == CrowdMemberEntity.MOOD_HYPE) {
				// Обе руки вверх в ритм!
				rightArm.xRot = -2.45f + Mth.sin(beat) * 0.32f;
				leftArm.xRot = -2.45f + Mth.sin(beat + 0.3f) * 0.32f;
				rightArm.zRot = 0.22f;
				leftArm.zRot = -0.22f;
			} else {
				// Одна рука качает бит, вторая в кармане/сбоку
				rightArm.xRot = -1.25f + Mth.sin(beat) * 0.35f;
				rightArm.zRot = 0.12f;
				leftArm.xRot = -0.20f + Mth.cos(beat * 0.5f) * 0.10f;
				leftArm.zRot = -0.10f;
			}
		}
	}
}
