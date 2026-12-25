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

final class HandAuraPass {
	private static final Logger LOGGER = LoggerFactory.getLogger("BirowoClient/HandAura");
	private static final RenderPipeline PIPELINE = RenderPipeline.builder()
			.withLocation(Identifier.of("birowo", "hand_aura"))
			.withVertexShader("core/screenquad")
			.withFragmentShader(Identifier.of("birowo", "core/hand_aura"))
			.withSampler("CaptureSampler")
			.withSampler("HaloSampler")
			.withUniform("HandAuraConfig", UniformType.UNIFORM_BUFFER)
			.withBlend(BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA)
			.withColorWrite(true, false)
			.withDepthWrite(false)
			.withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
			.withVertexFormat(VertexFormats.EMPTY, DrawMode.TRIANGLES)
			.build();
	private static final Supplier<String> PASS_LABEL = () -> "Birowo hand aura";
	private static final Supplier<String> CONFIG_LABEL = () -> "Birowo hand aura config";
	private static final int CONFIG_SIZE = 48;
	private static Framebuffer hand;
	private static AuraBlur blur;
	private static com.mojang.blaze3d.buffers.GpuBuffer config;
	private static com.mojang.blaze3d.buffers.GpuBufferSlice configSlice;
	private static ByteBuffer configData;
	private static boolean capturing;
	private static boolean invalidShaderLogged;

	private HandAuraPass() {
	}

	static boolean begin() {
		if (capturing || RenderSystem.outputColorTextureOverride != null
				|| RenderSystem.outputDepthTextureOverride != null) {
			return false;
		}

		MinecraftClient client = MinecraftClient.getInstance();
		Framebuffer main = client.getFramebuffer();
		if (client.world == null || client.gameRenderer.isRenderingPanorama()
				|| main.getColorAttachment() == null || main.textureWidth <= 0 || main.textureHeight <= 0) {
			return false;
		}

		GpuDevice device = RenderSystem.getDevice();
		if (!shaderReady(device)) {
			return false;
		}
		if (hand == null) {
			allocate(main.textureWidth, main.textureHeight);
		} else if (hand.textureWidth != main.textureWidth || hand.textureHeight != main.textureHeight) {
			hand.resize(main.textureWidth, main.textureHeight);
		}

		device.createCommandEncoder().clearColorAndDepthTextures(
				hand.getColorAttachment(), 0, hand.getDepthAttachment(), 1.0D);
		RenderSystem.outputColorTextureOverride = hand.getColorAttachmentView();
		RenderSystem.outputDepthTextureOverride = hand.getDepthAttachmentView();
		capturing = true;
		return true;
	}

	static boolean end() {
		if (!capturing) {
			return false;
		}
		capturing = false;
		RenderSystem.outputColorTextureOverride = null;
		RenderSystem.outputDepthTextureOverride = null;
		return true;
	}

	static void compose(int tintArgb, float aura, float reachPixels, float rim, float rimPixels,
			int sheenArgb, float sheen, float phase) {
		Framebuffer main = MinecraftClient.getInstance().getFramebuffer();
		CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
		var halo = aura > 0.0F
				? blur.spread(encoder, hand.getColorAttachmentView(),
						hand.textureWidth, hand.textureHeight, reachPixels)
				: hand.getColorAttachmentView();
		putColor(0, tintArgb, aura);
		putColor(16, sheenArgb, sheen);
		configData.putFloat(32, rim);
		configData.putFloat(36, rimPixels);
		configData.putFloat(40, phase);
		configData.putFloat(44, 0.0F);
		encoder.writeToBuffer(configSlice, configData);

		try (RenderPass pass = encoder.createRenderPass(PASS_LABEL,
				main.getColorAttachmentView(), OptionalInt.empty())) {
			pass.setPipeline(PIPELINE);
			pass.setUniform("HandAuraConfig", configSlice);
			pass.bindTexture("CaptureSampler", hand.getColorAttachmentView(),
					RenderSystem.getSamplerCache().get(FilterMode.LINEAR));
			pass.bindTexture("HaloSampler", halo,
					RenderSystem.getSamplerCache().get(FilterMode.LINEAR));
			pass.draw(0, 3);
		}
	}

	private static void putColor(int offset, int argb, float weight) {
		configData.putFloat(offset, (argb >> 16 & 0xFF) / 255.0F);
		configData.putFloat(offset + 4, (argb >> 8 & 0xFF) / 255.0F);
		configData.putFloat(offset + 8, (argb & 0xFF) / 255.0F);
		configData.putFloat(offset + 12, weight);
	}

	private static boolean shaderReady(GpuDevice device) {
		if (device.precompilePipeline(PIPELINE).isValid()
				&& AuraBlur.compiled(device)) {
			invalidShaderLogged = false;
			return true;
		}
		if (!invalidShaderLogged) {
			invalidShaderLogged = true;
			LOGGER.warn("Hand Aura shaders did not compile; hands render normally");
		}
		return false;
	}

	private static void allocate(int width, int height) {
		hand = new SimpleFramebuffer("Birowo hand aura", width, height, true);
		blur = new AuraBlur();
		config = RenderSystem.getDevice().createBuffer(CONFIG_LABEL, 136, CONFIG_SIZE);
		configSlice = config.slice();
		configData = BufferUtils.createByteBuffer(CONFIG_SIZE);
	}

	static void release() {
		if (capturing) {
			end();
		}
		if (hand != null) {
			hand.delete();
			hand = null;
		}
		if (blur != null) {
			blur.release();
			blur = null;
		}
		if (config != null) {
			config.close();
			config = null;
		}
		configSlice = null;
		configData = null;
	}
}

final class AuraBlur {
	private static final RenderPipeline PIPELINE = RenderPipeline.builder()
			.withLocation(Identifier.of("birowo", "aura_spread"))
			.withVertexShader("core/screenquad")
			.withFragmentShader(Identifier.of("birowo", "core/aura_spread"))
			.withSampler("InSampler")
			.withUniform("AuraSpread", UniformType.UNIFORM_BUFFER)
			.withoutBlend()
			.withDepthWrite(false)
			.withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
			.withVertexFormat(VertexFormats.EMPTY, DrawMode.TRIANGLES)
			.build();
	private static final int CONFIG_SIZE = 16;
	private final Supplier<String> passLabel = () -> "Birowo hand aura spread";
	private SimpleFramebuffer across;
	private SimpleFramebuffer down;
	private com.mojang.blaze3d.buffers.GpuBuffer acrossConfig;
	private com.mojang.blaze3d.buffers.GpuBuffer downConfig;
	private com.mojang.blaze3d.buffers.GpuBufferSlice acrossSlice;
	private com.mojang.blaze3d.buffers.GpuBufferSlice downSlice;
	private ByteBuffer configData;

	static boolean compiled(GpuDevice device) {
		return device.precompilePipeline(PIPELINE).isValid();
	}

	com.mojang.blaze3d.textures.GpuTextureView spread(CommandEncoder encoder,
			com.mojang.blaze3d.textures.GpuTextureView source,
			int width, int height, float reachPixels) {
		int halfWidth = Math.max(1, (width + 1) / 2);
		int halfHeight = Math.max(1, (height + 1) / 2);
		if (across == null) {
			allocate(halfWidth, halfHeight);
		} else if (across.textureWidth != halfWidth || across.textureHeight != halfHeight) {
			across.resize(halfWidth, halfHeight);
			down.resize(halfWidth, halfHeight);
		}

		float step = Math.max(0.75F, reachPixels / 6.0F);
		run(encoder, source, across, acrossSlice, step / width, 0.0F);
		run(encoder, across.getColorAttachmentView(), down, downSlice, 0.0F, step / height);
		return down.getColorAttachmentView();
	}

	private void run(CommandEncoder encoder, com.mojang.blaze3d.textures.GpuTextureView source,
			Framebuffer target, com.mojang.blaze3d.buffers.GpuBufferSlice slice, float du, float dv) {
		configData.putFloat(0, du);
		configData.putFloat(4, dv);
		encoder.writeToBuffer(slice, configData);
		try (RenderPass pass = encoder.createRenderPass(passLabel,
				target.getColorAttachmentView(), OptionalInt.empty())) {
			pass.setPipeline(PIPELINE);
			pass.setUniform("AuraSpread", slice);
			pass.bindTexture("InSampler", source,
					RenderSystem.getSamplerCache().get(FilterMode.LINEAR));
			pass.draw(0, 3);
		}
	}

	private void allocate(int width, int height) {
		across = new SimpleFramebuffer("Birowo hand aura horizontal", width, height, false);
		down = new SimpleFramebuffer("Birowo hand aura vertical", width, height, false);
		GpuDevice device = RenderSystem.getDevice();
		acrossConfig = device.createBuffer(() -> "Birowo hand aura horizontal config", 136, CONFIG_SIZE);
		downConfig = device.createBuffer(() -> "Birowo hand aura vertical config", 136, CONFIG_SIZE);
		acrossSlice = acrossConfig.slice();
		downSlice = downConfig.slice();
		configData = BufferUtils.createByteBuffer(CONFIG_SIZE);
	}

	void release() {
		if (across != null) {
			across.delete();
			across = null;
		}
		if (down != null) {
			down.delete();
			down = null;
		}
		if (acrossConfig != null) {
			acrossConfig.close();
			acrossConfig = null;
		}
		if (downConfig != null) {
			downConfig.close();
			downConfig = null;
		}
		acrossSlice = null;
		downSlice = null;
		configData = null;
	}
}
