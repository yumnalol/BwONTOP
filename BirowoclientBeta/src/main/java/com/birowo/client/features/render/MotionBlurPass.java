package com.birowo.client.features.render;

import java.nio.ByteBuffer;
import java.util.OptionalInt;
import java.util.function.Supplier;

import org.lwjgl.BufferUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.vertex.VertexFormat.DrawMode;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.gl.SimpleFramebuffer;
import net.minecraft.client.gl.UniformType;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.util.Identifier;

final class MotionBlurPass {
	private static final Logger LOGGER = LoggerFactory.getLogger("BirowoClient/MotionBlur");
	private static final Identifier SHADER = Identifier.of("birowo", "core/motion_blur");
	private static final RenderPipeline PIPELINE = RenderPipeline.builder()
			.withLocation(Identifier.of("birowo", "motion_blur"))
			.withVertexShader("core/screenquad")
			.withFragmentShader(SHADER)
			.withSampler("InSampler")
			.withUniform("MotionBlurConfig", UniformType.UNIFORM_BUFFER)
			.withBlend(BlendFunction.TRANSLUCENT)
			.withColorWrite(true, false)
			.withDepthWrite(false)
			.withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
			.withVertexFormat(VertexFormats.EMPTY, DrawMode.TRIANGLES)
			.build();
	private static final Supplier<String> PASS_LABEL = () -> "Birowo motion blur";
	private static final Supplier<String> CONFIG_LABEL = () -> "Birowo motion blur config";
	private static final long STALE_NANOS = 1_000_000_000L;
	private static final float MIN_RETENTION = 1.0F / 255.0F;

	private static SimpleFramebuffer history;
	private static com.mojang.blaze3d.buffers.GpuBuffer config;
	private static com.mojang.blaze3d.buffers.GpuBufferSlice configSlice;
	private static ByteBuffer configData;
	private static boolean primed;
	private static boolean invalidShaderLogged;
	private static long lastFrameNanos;
	private static int worldIdentity;

	private MotionBlurPass() {
	}

	static void apply(boolean renderedWorld, float retentionAtSixtyFps) {
		MinecraftClient client = MinecraftClient.getInstance();
		Framebuffer main = client.getFramebuffer();
		if (!renderedWorld || client.world == null || !client.isFinishedLoading()
				|| client.gameRenderer.isRenderingPanorama() || main.getColorAttachment() == null
				|| main.textureWidth <= 0 || main.textureHeight <= 0) {
			primed = false;
			return;
		}

		long now = System.nanoTime();
		long elapsed = now - lastFrameNanos;
		lastFrameNanos = now;
		int currentWorld = System.identityHashCode(client.world);
		if (currentWorld != worldIdentity) {
			worldIdentity = currentWorld;
			primed = false;
		}

		if (history == null) {
			allocate(main.textureWidth, main.textureHeight);
			primed = false;
		} else if (history.textureWidth != main.textureWidth
				|| history.textureHeight != main.textureHeight) {
			history.resize(main.textureWidth, main.textureHeight);
			primed = false;
		}

		GpuDevice device = RenderSystem.getDevice();
		CommandEncoder encoder = device.createCommandEncoder();
		if (primed && elapsed > 0L && elapsed < STALE_NANOS) {
			float retention = (float) Math.pow(retentionAtSixtyFps, elapsed * 6.0E-8D);
			if (retention >= MIN_RETENTION && shaderReady(device)) {
				blend(encoder, main, retention);
			}
		}

		encoder.copyTextureToTexture(main.getColorAttachment(), history.getColorAttachment(),
				0, 0, 0, 0, 0, main.textureWidth, main.textureHeight);
		primed = true;
	}

	private static void blend(CommandEncoder encoder, Framebuffer main, float retention) {
		configData.putFloat(0, retention);
		configData.putFloat(4, 0.0F);
		encoder.writeToBuffer(configSlice, configData);

		try (RenderPass pass = encoder.createRenderPass(PASS_LABEL,
				main.getColorAttachmentView(), OptionalInt.empty())) {
			pass.setPipeline(PIPELINE);
			pass.setUniform("MotionBlurConfig", configSlice);
			pass.bindTexture("InSampler", history.getColorAttachmentView(),
					RenderSystem.getSamplerCache().get(FilterMode.NEAREST));
			pass.draw(0, 3);
		}
	}

	private static boolean shaderReady(GpuDevice device) {
		if (device.precompilePipeline(PIPELINE).isValid()) {
			invalidShaderLogged = false;
			return true;
		}
		if (!invalidShaderLogged) {
			invalidShaderLogged = true;
			LOGGER.warn("Motion Blur shader did not compile; frames are passed through unblurred");
		}
		return false;
	}

	private static void allocate(int width, int height) {
		history = new SimpleFramebuffer("Birowo motion blur history", width, height, false);
		config = RenderSystem.getDevice().createBuffer(CONFIG_LABEL, 136, 16L);
		configSlice = config.slice();
		configData = BufferUtils.createByteBuffer(16);
	}

	static void release() {
		if (history != null) {
			history.delete();
			history = null;
		}
		if (config != null) {
			config.close();
			config = null;
		}
		configSlice = null;
		configData = null;
		primed = false;
		lastFrameNanos = 0L;
		worldIdentity = 0;
	}
}
