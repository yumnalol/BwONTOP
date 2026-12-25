package com.birowo.client.platform.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.WorldRenderer;
import net.minecraft.client.render.state.WorldRenderState;
import net.minecraft.client.util.math.MatrixStack;

import com.birowo.client.features.render.BlockOverlayFeature;

@Mixin(WorldRenderer.class)
public abstract class BlockOverlayWorldRendererMixin {
	@Inject(method = "renderTargetBlockOutline", at = @At("HEAD"), cancellable = true,
			require = 1, expect = 1)
	private void birowo$hideVanillaBlockOutline(VertexConsumerProvider.Immediate vertexConsumers,
			MatrixStack matrices, boolean renderBlockOutline, WorldRenderState renderState,
			CallbackInfo info) {
		if (BlockOverlayFeature.isActive()) {
			info.cancel();
		}
	}
}
