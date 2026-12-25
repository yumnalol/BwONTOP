package com.birowo.client.features.render;

import com.mojang.blaze3d.systems.RenderSystem;

import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.MathHelper;

import com.birowo.client.core.config.ConfigValue;
import com.birowo.client.core.config.ConfigValues;
import com.birowo.client.core.feature.Feature;
import com.birowo.client.core.feature.FeatureCategory;
import com.birowo.client.core.gui.GuiTheme;

public final class HandAuraFeature extends Feature {
	private static final long BREATH_NANOS = 3_200_000_000L;
	private static final long SHEEN_NANOS = 4_400_000_000L;
	private static volatile HandAuraFeature active;

	private final ConfigValue<ColorMode> colorMode = setting(
			ConfigValues.ofEnum("color_mode", ColorMode.THEME));
	private final ConfigValue<Integer> glowColor = setting(
			ConfigValues.ofColor("glow_color", 0xFF34C9E8));
	private final ConfigValue<Integer> aura = setting(ConfigValues.ofInt("aura", 65, 0, 100, 5));
	private final ConfigValue<Integer> reach = setting(ConfigValues.ofInt("reach", 8, 2, 20));
	private final ConfigValue<Integer> rim = setting(ConfigValues.ofInt("rim", 40, 0, 100, 5));
	private final ConfigValue<Integer> sheen = setting(ConfigValues.ofInt("sheen", 25, 0, 100, 5));
	private final ConfigValue<Integer> sheenColor = setting(
			ConfigValues.ofColor("sheen_color", 0xFFD0F5FF));
	private final ConfigValue<Boolean> breathe = setting(ConfigValues.ofBoolean("breathe", true));

	public HandAuraFeature() {
		super("hand-aura", "Hand Aura", "Adds a glowing outline to your hands and held items.",
				FeatureCategory.RENDER);
		glowColor.visibleWhen(() -> colorMode.value() == ColorMode.MANUAL);
		reach.visibleWhen(() -> aura.value() > 0);
		sheenColor.visibleWhen(() -> sheen.value() > 0 && colorMode.value() == ColorMode.MANUAL);
		colorMode.format(value -> value == ColorMode.THEME ? "Theme" : "Manual");
		aura.format(value -> value + "%");
		rim.format(value -> value + "%");
		sheen.format(value -> value + "%");
	}

	@Override
	protected void onEnable() {
		active = this;
	}

	@Override
	protected void onDisable() {
		active = null;
		if (RenderSystem.isOnRenderThread()) {
			HandAuraPass.release();
		} else {
			MinecraftClient.getInstance().execute(HandAuraFeature::releaseIfDisabled);
		}
	}

	private static void releaseIfDisabled() {
		if (active == null) {
			HandAuraPass.release();
		}
	}

	public static boolean beginCapture() {
		HandAuraFeature feature = active;
		return feature != null && feature.hasVisibleEffect() && HandAuraPass.begin();
	}

	public static void endCapture(boolean rendered) {
		if (!HandAuraPass.end() || !rendered) {
			return;
		}
		HandAuraFeature feature = active;
		if (feature == null) {
			HandAuraPass.compose(0xFFFFFFFF, 0.0F, 2.0F, 0.0F, 2.0F,
					0xFFFFFFFF, 0.0F, 0.0F);
			return;
		}

		long now = System.nanoTime();
		float phase = (float) (now % SHEEN_NANOS) / SHEEN_NANOS;
		float scale = Math.max(1.0F, MinecraftClient.getInstance().getFramebuffer().textureHeight / 1080.0F);
		int glow = feature.glowArgb();
		HandAuraPass.compose(glow, feature.auraStrength(now),
				feature.reach.value() * scale, feature.rim.value() / 100.0F,
				2.0F * scale, feature.sheenArgb(glow),
				feature.sheen.value() / 100.0F, phase);
	}

	private boolean hasVisibleEffect() {
		return aura.value() > 0 || rim.value() > 0;
	}

	private int glowArgb() {
		return colorMode.value() == ColorMode.MANUAL ? glowColor.value() : GuiTheme.ACCENT;
	}

	private int sheenArgb(int glow) {
		if (colorMode.value() == ColorMode.MANUAL) {
			return sheenColor.value();
		}
		return blendColor(glow, 0xFFFFFFFF, 0.55F);
	}

	private float auraStrength(long now) {
		float strength = aura.value() / 100.0F;
		if (!breathe.value()) {
			return strength;
		}
		double cycle = (double) (now % BREATH_NANOS) / BREATH_NANOS;
		float swell = (float) Math.sin(cycle * Math.PI);
		return strength * (0.6F + 0.4F * swell * swell);
	}

	private static int blendColor(int first, int second, float amount) {
		float weight = MathHelper.clamp(amount, 0.0F, 1.0F);
		int red = Math.round(((first >> 16 & 0xFF) * (1.0F - weight)
				+ (second >> 16 & 0xFF) * weight));
		int green = Math.round(((first >> 8 & 0xFF) * (1.0F - weight)
				+ (second >> 8 & 0xFF) * weight));
		int blue = Math.round(((first & 0xFF) * (1.0F - weight)
				+ (second & 0xFF) * weight));
		return 0xFF000000 | red << 16 | green << 8 | blue;
	}

	private enum ColorMode {
		THEME, MANUAL
	}
}
