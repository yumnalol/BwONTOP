package com.birowo.client.platform.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.RenderTickCounter;

import com.birowo.client.features.render.MotionBlurFeature;

@Mixin(GameRenderer.class)
public abstract class MotionBlurGameRendererMixin {
	@Inject(method = "renderWorld",
			at = @At("TAIL"),
			require = 1, expect = 1)
	private void birowo$motionBlur(RenderTickCounter tickCounter,
			CallbackInfo info) {
		MotionBlurFeature.afterWorld(true);
	}
}
