package com.birowo.client.features.client;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import com.birowo.client.core.gui.GuiTheme;

class ThemeFeatureTest {
	@Test
	void migratesBothLegacyDefaultAccentsToTheNewPalette() {
		for (int oldAccent : new int[] { 0xFF4A91C0, 0xFF45C3A1 }) {
			ThemeFeature theme = new ThemeFeature();
			theme.settingValues().stream()
					.filter(setting -> setting.key().equals("color"))
					.findFirst()
					.orElseThrow()
					.setColor(oldAccent);

			try {
				theme.setEnabled(true);
				assertEquals(0xFF9A82F7, GuiTheme.ACCENT);
			} finally {
				theme.setEnabled(false);
			}
		}
	}

	@Test
	void appliesConfiguredAccentAndRestoresTheBasePaletteWhenDisabled() {
		ThemeFeature theme = new ThemeFeature();
		try {
			theme.setEnabled(true);
			theme.settingValues().stream()
					.filter(setting -> setting.key().equals("color"))
					.findFirst()
					.orElseThrow()
					.setColor(0xFF123456);
			theme.onTick();

			assertEquals(0xFF123456, GuiTheme.ACCENT);

			theme.setEnabled(false);
			assertEquals(0xFF9A82F7, GuiTheme.ACCENT);
			assertEquals(5, GuiTheme.CORNER_RADIUS);
			assertEquals(6, GuiTheme.PANEL_RADIUS);
		} finally {
			theme.setEnabled(false);
		}
	}
}
