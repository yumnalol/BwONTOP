package com.birowo.client.features.render;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.Vec3d;

import com.birowo.client.core.config.ConfigValue;
import com.birowo.client.core.config.ConfigValues;
import com.birowo.client.core.feature.Feature;
import com.birowo.client.core.feature.FeatureCategory;
import com.birowo.client.platform.render.ShapeRenderer;
import com.birowo.client.platform.render.WorldLayers;
import com.birowo.client.platform.render.WorldRenderable;

public final class JumpCirclesFeature extends Feature implements WorldRenderable {
	private static final int MAX_RINGS = 24;
	private static final long MAX_DISTANCE_SQUARED = 16_384L;
	private static volatile JumpCirclesFeature active;
	private final ConfigValue<Integer> color = setting(ConfigValues.ofColor("color", 0xFFE3A9FF));
	private final ConfigValue<Double> size = setting(ConfigValues.ofDouble("size", 1.2D, 0.5D, 3.0D, 0.1D));
	private final ConfigValue<Double> duration = setting(ConfigValues.ofDouble("duration", 1.0D, 0.3D, 3.0D, 0.1D));
	private final ConfigValue<Boolean> others = setting(ConfigValues.ofBoolean("others", false));
	private final ArrayDeque<Ring> rings = new ArrayDeque<>();
	private final Map<Integer, PreviousPosition> otherPlayers = new HashMap<>();
	private long lastWorldIdentity;

	public JumpCirclesFeature() {
		super("jump-circles", "Jump Circles", "Draws a fading ring when a player jumps.",
				FeatureCategory.RENDER);
		size.format(value -> String.format(java.util.Locale.ROOT, "%.1f", value));
		duration.format(value -> String.format(java.util.Locale.ROOT, "%.1f s", value));
	}

	@Override
	protected void onEnable() {
		active = this;
		reset();
	}

	@Override
	protected void onDisable() {
		active = null;
		reset();
	}

	public static void onJump(LivingEntity entity) {
		JumpCirclesFeature feature = active;
		MinecraftClient client = MinecraftClient.getInstance();
		if (feature != null && entity == client.player && client.world != null) {
			feature.syncWorld(client.world);
			feature.add(entity.getX(), entity.getY(), entity.getZ());
		}
	}

	@Override
	public void onTick() {
		MinecraftClient client = MinecraftClient.getInstance();
		if (client.world == null || client.player == null) {
			reset();
			lastWorldIdentity = 0L;
			return;
		}

		syncWorld(client.world);
		if (others.value()) {
			trackOtherPlayers(client);
		} else {
			otherPlayers.clear();
		}

		long now = System.nanoTime();
		long lifetime = (long) (duration.value() * 1_000_000_000L);
		while (!rings.isEmpty() && now - rings.peekFirst().bornAt() >= lifetime) {
			rings.removeFirst();
		}
	}

	private void syncWorld(ClientWorld world) {
		long worldIdentity = System.identityHashCode(world);
		if (lastWorldIdentity != worldIdentity) {
			reset();
			lastWorldIdentity = worldIdentity;
		}
	}

	@Override
	public void onWorldRender(WorldRenderContext context) {
		MinecraftClient client = MinecraftClient.getInstance();
		if (client.world == null || client.player == null || rings.isEmpty()) {
			return;
		}

		long now = System.nanoTime();
		long lifetime = (long) (duration.value() * 1_000_000_000L);
		Vec3d camera = client.gameRenderer.getCamera().getCameraPos();
		MatrixStack.Entry matrices = context.matrices().peek();
		VertexConsumer consumer = context.consumers().getBuffer(WorldLayers.linesNoDepth());
		for (Ring ring : rings) {
			double dx = ring.x() - camera.x;
			double dy = ring.y() - camera.y;
			double dz = ring.z() - camera.z;
			if (dx * dx + dy * dy + dz * dz > MAX_DISTANCE_SQUARED) {
				continue;
			}

			float t = Math.min(1.0F, (float) (now - ring.bornAt()) / lifetime);
			float eased = 1.0F - (float) Math.pow(1.0F - t, 3.0D);
			float fade = (1.0F - t) * (1.0F - t);
			int argb = withAlpha(color.value(), Math.round((color.value() >>> 24) * fade));
			double radius = size.value() * (0.18D + 0.82D * eased);
			ShapeRenderer.drawRing(consumer, matrices, dx, dy + 0.015D, dz,
					radius, argb, 2.0F, 64);
		}
	}

	private void add(double x, double y, double z) {
		if (rings.size() == MAX_RINGS) {
			rings.removeFirst();
		}
		rings.addLast(new Ring(x, y, z, System.nanoTime()));
	}

	private void trackOtherPlayers(MinecraftClient client) {
		Set<Integer> present = new HashSet<>();
		for (PlayerEntity player : client.world.getPlayers()) {
			if (player == client.player || !player.isAlive()) {
				continue;
			}

			int id = player.getId();
			present.add(id);
			PreviousPosition previous = otherPlayers.put(id,
					new PreviousPosition(player.isOnGround(), player.getX(), player.getY(), player.getZ()));
			if (previous != null && previous.onGround() && !player.isOnGround()
					&& player.getY() > previous.y() && !player.isTouchingWater() && !player.isClimbing()) {
				add(previous.x(), previous.y(), previous.z());
			}
		}
		otherPlayers.keySet().retainAll(present);
	}

	private void reset() {
		rings.clear();
		otherPlayers.clear();
	}

	private static int withAlpha(int color, int alpha) {
		return color & 0x00FFFFFF | Math.max(0, Math.min(255, alpha)) << 24;
	}

	private record Ring(double x, double y, double z, long bornAt) {
	}

	private record PreviousPosition(boolean onGround, double x, double y, double z) {
	}
}
