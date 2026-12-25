package com.birowo.client.features.client;

import com.birowo.client.core.config.ConfigValue;
import com.birowo.client.core.config.ConfigValues;
import com.birowo.client.core.feature.Feature;
import com.birowo.client.core.feature.FeatureCategory;
import com.birowo.client.core.gui.GuiTheme;

/**
 * Sets the client interface accent palette and corner roundness.
 */
public final class ThemeFeature extends Feature {
	private static final int DEFAULT_ACCENT = 0xFF9A82F7;
	private static final int LEGACY_JADE_ACCENT = 0xFF45C3A1;
	private static final int LEGACY_BLUE_ACCENT = 0xFF4A91C0;

	private final ConfigValue<Integer> color = setting(ConfigValues.ofColor("color", DEFAULT_ACCENT));
	private final ConfigValue<Boolean> rainbow = setting(ConfigValues.ofBoolean("rainbow", false));
	private final ConfigValue<Integer> roundness = setting(ConfigValues.ofInt("roundness", 5, 0, 20));

	public ThemeFeature() {
		super("theme", "Theme", "Changes the client interface accent color and roundness.",
				FeatureCategory.CLIENT);
	}

	@Override
	protected void onEnable() {
		applyTheme();
	}

	@Override
	protected void onDisable() {
		GuiTheme.PANEL_BORDER_ACTIVE = 0xFFB19BFF;
		GuiTheme.ACCENT = DEFAULT_ACCENT;
		GuiTheme.ACCENT_DEEP = 0xFF5847AE;
		GuiTheme.ACCENT_BRIGHT = 0xFFE1D9FF;
		GuiTheme.ACCENT_GLOW = 0x249A82F7;
		GuiTheme.TOGGLE_ON_TRACK = 0xFF463A7C;
		GuiTheme.ROW_HOVER = 0x1A9A82F7;
		GuiTheme.MODULE_ACTIVE_FILL = 0x2A9A82F7;
		GuiTheme.FOCUS_BORDER = DEFAULT_ACCENT;
		GuiTheme.CORNER_RADIUS = 5;
		GuiTheme.PANEL_RADIUS = 6;
	}

	@Override
	public void onTick() {
		applyTheme();
	}

	private void applyTheme() {
		if (color.value() == LEGACY_JADE_ACCENT || color.value() == LEGACY_BLUE_ACCENT) {
			color.setColor(DEFAULT_ACCENT);
		}
		int selected = rainbow.value() ? rainbowColor(System.nanoTime() / 4_000_000_000.0D)
				: color.value() | 0xFF000000;
		applyTheme(selected, roundness.value());
	}

	private void applyTheme(int selected, int cornerRadius) {
		int rgb = selected & 0x00FFFFFF;
		GuiTheme.ACCENT = selected;
		GuiTheme.ACCENT_DEEP = blend(0xFF5847AE, selected, 0.45D);
		GuiTheme.ACCENT_BRIGHT = blend(selected, 0xFFFFFFFF, 0.35D);
		GuiTheme.ACCENT_GLOW = 0x24000000 | rgb;
		GuiTheme.PANEL_BORDER_ACTIVE = blend(0xFF5847AE, selected, 0.6D);
		GuiTheme.TOGGLE_ON_TRACK = blend(0xFF302856, selected, 0.55D);
		GuiTheme.ROW_HOVER = 0x1A000000 | rgb;
		GuiTheme.MODULE_ACTIVE_FILL = 0x2A000000 | rgb;
		GuiTheme.FOCUS_BORDER = selected;
		GuiTheme.CORNER_RADIUS = cornerRadius;
		GuiTheme.PANEL_RADIUS = cornerRadius + 1;
	}

	private static int rainbowColor(double phase) {
		double wave = Math.sin(phase * Math.PI * 2.0D) * 0.5D + 0.5D;
		int red = (int) Math.round(117.0D + (211.0D - 117.0D) * wave);
		int green = (int) Math.round(98.0D + (122.0D - 98.0D) * wave);
		int blue = (int) Math.round(255.0D + (247.0D - 255.0D) * wave);
		return 0xFF000000 | red << 16 | green << 8 | blue;
	}

	private static int blend(int first, int second, double amount) {
		double fraction = Math.max(0.0D, Math.min(1.0D, amount));
		int red = (int) Math.round((first >> 16 & 0xFF) * (1.0D - fraction)
				+ (second >> 16 & 0xFF) * fraction);
		int green = (int) Math.round((first >> 8 & 0xFF) * (1.0D - fraction)
				+ (second >> 8 & 0xFF) * fraction);
		int blue = (int) Math.round((first & 0xFF) * (1.0D - fraction)
				+ (second & 0xFF) * fraction);
		return 0xFF000000 | red << 16 | green << 8 | blue;
	}
}
