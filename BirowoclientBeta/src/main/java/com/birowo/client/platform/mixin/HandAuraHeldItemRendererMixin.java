package com.birowo.client.platform.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.command.RenderDispatcher;
import net.minecraft.client.render.item.HeldItemRenderer;

import com.birowo.client.features.render.HandAuraFeature;

@Mixin(HeldItemRenderer.class)
public abstract class HandAuraHeldItemRendererMixin {
	@WrapOperation(method = "renderItem(FLnet/minecraft/client/util/math/MatrixStack;"
			+ "Lnet/minecraft/client/render/command/OrderedRenderCommandQueue;"
			+ "Lnet/minecraft/client/network/ClientPlayerEntity;I)V",
			at = @At(value = "INVOKE",
					target = "Lnet/minecraft/client/render/command/RenderDispatcher;render()V"),
			require = 1, expect = 1)
	private void birowo$captureHands(RenderDispatcher dispatcher, Operation<Void> original) {
		if (!HandAuraFeature.beginCapture()) {
			original.call(dispatcher);
			return;
		}

		boolean rendered = false;
		try {
			original.call(dispatcher);
			MinecraftClient.getInstance().getBufferBuilders().getEntityVertexConsumers().draw();
			rendered = true;
		} finally {
			HandAuraFeature.endCapture(rendered);
		}
	}
}
