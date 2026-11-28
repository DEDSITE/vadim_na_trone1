package ru.vadim.client.render;

import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.resources.Identifier;

public class SkinwalkerRenderState extends LivingEntityRenderState {
	/** 0 = маскировка, 1 = превращение, 2 = паучья погоня. */
	public int phase;
	/** 0..1 — прогресс превращения (плавный рост паучьих ног и подъём тела). */
	public float morph;
	/** Текстура скина игрока, которого копирует Скинволкер. */
	public Identifier skinTex;
}
