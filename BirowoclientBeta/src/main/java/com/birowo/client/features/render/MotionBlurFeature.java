package com.birowo.client.features.render;

import net.minecraft.client.MinecraftClient;
import com.mojang.blaze3d.systems.RenderSystem;

import com.birowo.client.core.config.ConfigValue;
import com.birowo.client.core.config.ConfigValues;
import com.birowo.client.core.feature.Feature;
import com.birowo.client.core.feature.FeatureCategory;

public final class MotionBlurFeature extends Feature {
	private static volatile MotionBlurFeature active;
	private final ConfigValue<Integer> strength = setting(
			ConfigValues.ofInt("strength", 50, 10, 90, 5));

	public MotionBlurFeature() {
		super("motion-blur", "Motion Blur", "Adds a subtle motion trail when the world moves.",
				FeatureCategory.RENDER);
		strength.format(value -> value + "%");
	}

	@Override
	protected void onEnable() {
		active = this;
	}

	@Override
	protected void onDisable() {
		active = null;
		if (RenderSystem.isOnRenderThread()) {
			MotionBlurPass.release();
		} else {
			MinecraftClient.getInstance().execute(MotionBlurFeature::releaseIfDisabled);
		}
	}

	private static void releaseIfDisabled() {
		if (active == null) {
			MotionBlurPass.release();
		}
	}

	public static void afterWorld(boolean renderedWorld) {
		MotionBlurFeature feature = active;
		if (feature != null) {
			MotionBlurPass.apply(renderedWorld, feature.strength.value() / 100.0F);
		}
	}
}
