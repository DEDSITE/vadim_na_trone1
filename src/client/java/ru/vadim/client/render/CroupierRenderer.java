package ru.vadim.client.render;

import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.resources.Identifier;
import ru.vadim.VadimNaTrone;
import ru.vadim.entity.CroupierEntity;

/** Рендер живого NPC-крупье / кассира казино: человеческая модель игрока в смокинге, красной бабочке и цилиндре. */
public class CroupierRenderer extends HumanoidMobRenderer<CroupierEntity, HumanoidRenderState, HumanoidModel<HumanoidRenderState>> {
	private static final Identifier TEX = VadimNaTrone.id("textures/entity/croupier.png");

	public CroupierRenderer(EntityRendererProvider.Context ctx) {
		super(ctx, new HumanoidModel<>(ctx.bakeLayer(ModelLayers.PLAYER)), 0.5f);
	}

	@Override public Identifier getTextureLocation(HumanoidRenderState s) { return TEX; }
	@Override public HumanoidRenderState createRenderState() { return new HumanoidRenderState(); }
}
