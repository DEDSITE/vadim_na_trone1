package ru.vadim.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;
import ru.vadim.VadimNaTrone;
import ru.vadim.entity.SkinwalkerEntity;

import java.util.UUID;

/**
 * Рендер Скинволкера (Разлучника):
 *  - Базовый слой: человеческое тело с живым скином случайного игрока на сервере.
 *  - Слой 2: 4 паучьи ноги (текстура legs.png из референса, настоящая 2-костная IK по полу).
 *  - Слой 3: чёрная голова (head.png) + светящиеся в темноте белые точки-глаза (eyes.png).
 */
public class SkinwalkerRenderer extends MobRenderer<SkinwalkerEntity, SkinwalkerRenderState, SkinwalkerModel> {
	private static final Identifier FALLBACK_SKIN = Identifier.withDefaultNamespace("textures/entity/player/wide/steve.png");
	private static final Identifier LEGS_TEX = VadimNaTrone.id("textures/entity/skinwalker/legs.png");
	private static final Identifier HEAD_TEX = VadimNaTrone.id("textures/entity/skinwalker/head.png");
	private static final Identifier EYES_TEX = VadimNaTrone.id("textures/entity/skinwalker/eyes.png");

	public SkinwalkerRenderer(EntityRendererProvider.Context ctx) {
		super(ctx, new SkinwalkerModel(ctx.bakeLayer(SkinwalkerModel.LAYER)), 0.55f);
		SkinwalkerSpiderModel legsModel = new SkinwalkerSpiderModel(ctx.bakeLayer(SkinwalkerSpiderModel.LEGS_LAYER), true);
		SkinwalkerSpiderModel headModel = new SkinwalkerSpiderModel(ctx.bakeLayer(SkinwalkerSpiderModel.HEAD_LAYER), false);
		SkinwalkerSpiderModel eyesModel = new SkinwalkerSpiderModel(ctx.bakeLayer(SkinwalkerSpiderModel.EYES_LAYER), false);

		addLayer(new RenderLayer<>(this) {
			@Override
			public void submit(PoseStack pose, SubmitNodeCollector out, int light, SkinwalkerRenderState st, float yRot, float xRot) {
				if (st.phase == SkinwalkerEntity.P_DISGUISE || st.morph <= 0.02f) return;
				int overlay = LivingEntityRenderer.getOverlayCoords(st, 0.0f);
				// ВАЖНО: 7-й аргумент submitModel — это outlineColor (0 = без свечения сквозь стены!)
				out.submitModel(legsModel, st, pose, RenderTypes.entitySolid(LEGS_TEX), light, overlay, 0, null);
				// В фазе погони — чёрная голова + светящиеся белые глаза
				if (st.phase == SkinwalkerEntity.P_CHASE) {
					out.submitModel(headModel, st, pose, RenderTypes.entitySolid(HEAD_TEX), light, overlay, 0, null);
					out.submitModel(eyesModel, st, pose, RenderTypes.eyes(EYES_TEX), LightTexture.FULL_BRIGHT, overlay, 0, null);
				}
			}
		});
	}

	@Override
	public SkinwalkerRenderState createRenderState() {
		return new SkinwalkerRenderState();
	}

	@Override
	public Identifier getTextureLocation(SkinwalkerRenderState s) {
		return s.skinTex != null ? s.skinTex : FALLBACK_SKIN;
	}

	@Override
	public void extractRenderState(SkinwalkerEntity e, SkinwalkerRenderState s, float pt) {
		super.extractRenderState(e, s, pt);
		s.phase = e.phase();
		s.morph = e.morphProgress();
		s.skinTex = resolvePlayerSkin(e.mimicUuid());
	}

	private static Identifier resolvePlayerSkin(UUID id) {
		Minecraft mc = Minecraft.getInstance();
		if (id != null && mc.getConnection() != null) {
			var info = mc.getConnection().getPlayerInfo(id);
			if (info != null) return info.getSkin().body().texturePath();
		}
		if (mc.level != null && id != null) {
			if (mc.level.getPlayerByUUID(id) instanceof AbstractClientPlayer ap) {
				return ap.getSkin().body().texturePath();
			}
		}
		if (mc.player != null) return mc.player.getSkin().body().texturePath();
		return FALLBACK_SKIN;
	}
}
