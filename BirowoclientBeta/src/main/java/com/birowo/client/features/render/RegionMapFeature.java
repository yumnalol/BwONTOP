package com.birowo.client.features.render;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.RenderTickCounter;

import com.birowo.client.core.config.ConfigValue;
import com.birowo.client.core.config.ConfigValues;
import com.birowo.client.core.feature.Feature;
import com.birowo.client.core.feature.FeatureCategory;
import com.birowo.client.core.gui.GuiTheme;
import com.birowo.client.platform.render.HudRenderable;
import com.birowo.client.platform.screen.GuiShapes;

/**
 * Displays DonutSMP's Goliath regions and the player's position within the world map.
 */
public final class RegionMapFeature extends Feature implements HudRenderable {

	private final ConfigValue<Integer> xPosition = setting(ConfigValues.ofInt("x_position", 2, 0, 100));
	private final ConfigValue<Integer> yPosition = setting(ConfigValues.ofInt("y_position", 18, 0, 100));
	private final ConfigValue<Double> scale = setting(ConfigValues.ofDouble("scale", 1.0D, 0.5D, 1.35D, 0.05D));
	private final ConfigValue<Integer> cellSize = setting(ConfigValues.ofInt("cell_size", 5, 2, 12));
	private final ConfigValue<Boolean> showCoordinates = setting(ConfigValues.ofBoolean("show_coordinates", true));
	private final ConfigValue<Boolean> showRegionNumbers = setting(ConfigValues.ofBoolean("region_numbers", true));
	private final ConfigValue<Boolean> showLegend = setting(ConfigValues.ofBoolean("show_legend", true));
	private final ConfigValue<Integer> backgroundOpacity = setting(
			ConfigValues.ofInt("background_opacity", 74, 25, 100));
	private final ConfigValue<Integer> euCentral = setting(ConfigValues.ofColor("eu_central", DonutGoliathMap.COLORS[0]));
	private final ConfigValue<Integer> euWest = setting(ConfigValues.ofColor("eu_west", DonutGoliathMap.COLORS[1]));
	private final ConfigValue<Integer> europe = setting(ConfigValues.ofColor("europe", DonutGoliathMap.COLORS[2]));
	private final ConfigValue<Integer> naWest = setting(ConfigValues.ofColor("na_west", DonutGoliathMap.COLORS[3]));
	private final ConfigValue<Integer> naEast = setting(ConfigValues.ofColor("na_east", DonutGoliathMap.COLORS[4]));
	private final ConfigValue<Integer> asia = setting(ConfigValues.ofColor("asia", DonutGoliathMap.COLORS[5]));
	private final ConfigValue<Integer> oceania = setting(ConfigValues.ofColor("oceania", DonutGoliathMap.COLORS[6]));
	public RegionMapFeature() {
		super("region-map", "Region Map", "Shows DonutSMP regions and your exact position.",
				FeatureCategory.RENDER);
		scale.format(value -> String.format("%.2f", value));
		backgroundOpacity.format(value -> value + "%");
		cellSize.format(value -> value + " px / tile");
	}

	@Override
	public boolean usesFeatureLayoutOffset() {
		return true;
	}

	@Override
	public void onHudRender(DrawContext context, RenderTickCounter tickCounter) {
		MinecraftClient client = MinecraftClient.getInstance();
		if (client.player == null || client.world == null) {
			return;
		}

		int cell = cellSize.value();
		int gridWidth = DonutGoliathMap.GRID * cell;
		int panelWidth = gridWidth + 16;
		int legendHeight = showLegend.value() ? 6 + ((DonutGoliathMap.REGIONS.length + 1) / 2) * 10 : 0;
		int panelHeight = gridWidth + 50 + (showCoordinates.value() ? 11 : 0) + legendHeight;
		float uiScale = scale.value().floatValue();
		int width = context.getScaledWindowWidth();
		int height = context.getScaledWindowHeight();
		int x = Math.round(Math.max(0, width - Math.round(panelWidth * uiScale))
				* xPosition.value() / 100.0F);
		int y = Math.round(Math.max(0, height - Math.round(panelHeight * uiScale))
				* yPosition.value() / 100.0F);

		context.getMatrices().pushMatrix();
		context.getMatrices().translate(x, y);
		context.getMatrices().scale(uiScale, uiScale);
		try {
			drawMap(context, client, cell, gridWidth, panelWidth, panelHeight);
		} finally {
			context.getMatrices().popMatrix();
		}
	}

	private void drawMap(DrawContext context, MinecraftClient client, int cell, int gridWidth,
			int panelWidth, int panelHeight) {
		int panel = 0xFF111722;
		int opacity = Math.round(backgroundOpacity.value() * 2.2F);
		GuiShapes.fillRounded(context, 0, 0, panelWidth, panelHeight, 7, panel);
		GuiShapes.fillRounded(context, 1, 1, panelWidth - 2, panelHeight - 2, 6,
				opacity << 24 | 0x00151C28);
		GuiShapes.fillRounded(context, 4, 20, gridWidth + 8, gridWidth + 8, 4, 0xFF090E16);
		context.fill(7, 18, panelWidth - 7, 19, GuiTheme.ACCENT);
		context.drawTextWithShadow(client.textRenderer, "REGION MAP", 8, 6, 0xFFF0F4FA);

		int current = DonutGoliathMap.squareAt(client.player.getX(), client.player.getZ());
		int region = current < 0 ? -1 : current / 1000;
		int goliath = current < 0 ? -1 : current % 1000;
		String currentRegion = region >= 0 ? (goliath + 1) + " · " + DonutGoliathMap.REGIONS[region] : "OUTSIDE";
		int chipWidth = client.textRenderer.getWidth(currentRegion) + 10;
		GuiShapes.fillRounded(context, panelWidth - chipWidth - 6, 4, chipWidth, 13, 5,
				0x55000000 | GuiTheme.ACCENT & 0x00FFFFFF);
		context.drawTextWithShadow(client.textRenderer, currentRegion,
				panelWidth - chipWidth + 0, 7, GuiTheme.ACCENT_BRIGHT);

		for (int type = 0; type < DonutGoliathMap.CELLS.length; type++) {
			for (int index = 0; index < DonutGoliathMap.CELLS[type].length; index++) {
				int[] bounds = DonutGoliathMap.CELLS[type][index];
				int left = 8 + bounds[0] * cell;
				int top = 22 + bounds[1] * cell;
				int tileWidth = (bounds[2] - bounds[0]) * cell;
				int tileHeight = (bounds[3] - bounds[1]) * cell;
				context.fill(left, top, left + tileWidth, top + tileHeight,
						withAlpha(configuredColor(type), 195));
				if (showRegionNumbers.value()
						&& tileWidth >= client.textRenderer.getWidth(Integer.toString(index + 1)) + 2
						&& tileHeight >= client.textRenderer.fontHeight) {
					String number = Integer.toString(index + 1);
					context.drawText(client.textRenderer, number,
							left + (tileWidth - client.textRenderer.getWidth(number)) / 2,
							top + (tileHeight - client.textRenderer.fontHeight) / 2,
							0xFFE8EDF4, false);
				}
			}
		}

		drawDividers(context, cell);
		double gridX = (client.player.getX() + DonutGoliathMap.HALF_SIZE)
				/ (DonutGoliathMap.GRID * (double) DonutGoliathMap.SQUARE_SIZE);
		double gridZ = (client.player.getZ() + DonutGoliathMap.HALF_SIZE)
				/ (DonutGoliathMap.GRID * (double) DonutGoliathMap.SQUARE_SIZE);
		if (gridX >= 0 && gridX < 1 && gridZ >= 0 && gridZ < 1) {
			float markerX = 8 + (float) (gridX * gridWidth);
			float markerY = 22 + (float) (gridZ * gridWidth);
			double angle = Math.toRadians(-client.player.getYaw() - 90.0);
			int size = Math.max(3, Math.round(cell * 0.8F));
			int tipX = Math.round(markerX + (float) (Math.cos(angle) * size));
			int tipY = Math.round(markerY - (float) (Math.sin(angle) * size));
			int leftX = Math.round(markerX + (float) (Math.cos(angle + Math.toRadians(135)) * size));
			int leftY = Math.round(markerY - (float) (Math.sin(angle + Math.toRadians(135)) * size));
			int rightX = Math.round(markerX + (float) (Math.cos(angle - Math.toRadians(135)) * size));
			int rightY = Math.round(markerY - (float) (Math.sin(angle - Math.toRadians(135)) * size));
			GuiShapes.drawLine(context, tipX, tipY, leftX, leftY, 2, 0xFF111722);
			GuiShapes.drawLine(context, leftX, leftY, rightX, rightY, 2, 0xFF111722);
			GuiShapes.drawLine(context, rightX, rightY, tipX, tipY, 2, 0xFF111722);
			GuiShapes.fillCircle(context, Math.round(markerX), Math.round(markerY), 2, 0xFFFFFFFF);
		}

		int footerY = 24 + gridWidth;
		if (showCoordinates.value()) {
			context.drawTextWithShadow(client.textRenderer,
					"X " + (int) Math.floor(client.player.getX()) + "   Z "
							+ (int) Math.floor(client.player.getZ()),
					8, footerY, 0xFFCFD6E0);
			footerY += 11;
		}
		String label = region >= 0 ? DonutGoliathMap.REGIONS[region] : "OUTSIDE MAP";
		int labelX = (panelWidth - client.textRenderer.getWidth(label)) / 2;
		context.drawTextWithShadow(client.textRenderer, label, labelX, footerY, GuiTheme.ACCENT_BRIGHT);
		if (showLegend.value()) {
			int legendY = footerY + 12;
			for (int index = 0; index < DonutGoliathMap.LEGEND_ORDER.length; index++) {
				int type = DonutGoliathMap.LEGEND_ORDER[index];
				int column = index % 2;
				int row = index / 2;
				int x = 8 + column * (panelWidth / 2);
				int y = legendY + row * 10;
				GuiShapes.fillRounded(context, x, y + 1, 6, 6, 2, configuredColor(type));
				context.drawText(client.textRenderer, DonutGoliathMap.REGIONS[type], x + 9, y,
						0xFFCFD6E0, false);
			}
		}
	}

	private static void drawDividers(DrawContext context, int cell) {
		for (int line = 1; line < DonutGoliathMap.GRID; line++) {
			for (int along = 0; along < DonutGoliathMap.GRID; along++) {
				int left = DonutGoliathMap.square(line - 1, along);
				int right = DonutGoliathMap.square(line, along);
				if ((left < 0) != (right < 0) || left >= 0 && right >= 0 && left / 1000 != right / 1000) {
					context.fill(8 + line * cell - 1, 22 + along * cell,
							8 + line * cell + 1, 22 + (along + 1) * cell, 0xAA111722);
				} else if (left != right) {
					context.fill(8 + line * cell, 22 + along * cell,
							8 + line * cell + 1, 22 + (along + 1) * cell, 0x66111722);
				}

				int top = DonutGoliathMap.square(along, line - 1);
				int bottom = DonutGoliathMap.square(along, line);
				if ((top < 0) != (bottom < 0) || top >= 0 && bottom >= 0 && top / 1000 != bottom / 1000) {
					context.fill(8 + along * cell, 22 + line * cell - 1,
							8 + (along + 1) * cell, 22 + line * cell + 1, 0xAA111722);
				} else if (top != bottom) {
					context.fill(8 + along * cell, 22 + line * cell,
							8 + (along + 1) * cell, 22 + line * cell + 1, 0x66111722);
				}
			}
		}
	}

	private static int withAlpha(int color, int alpha) {
		return Math.min(255, Math.max(0, alpha)) << 24 | color & 0x00FFFFFF;
	}

	static int regionNumberAt(double x, double z) {
		int square = DonutGoliathMap.squareAt(x, z);
		return square < 0 ? -1 : square % 1000 + 1;
	}

	private int configuredColor(int regionType) {
		ConfigValue<Integer> color = switch (regionType) {
			case 0 -> euCentral;
			case 1 -> euWest;
			case 2 -> europe;
			case 3 -> naWest;
			case 4 -> naEast;
			case 5 -> asia;
			default -> oceania;
		};
		return color.value() | 0xFF000000;
	}
}
