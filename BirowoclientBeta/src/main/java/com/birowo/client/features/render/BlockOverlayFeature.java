package com.birowo.client.features.render;

import java.awt.Color;
import java.util.ArrayList;
import java.util.List;

import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderContext;
import net.minecraft.block.BedBlock;
import net.minecraft.block.BlockState;
import net.minecraft.block.ChestBlock;
import net.minecraft.block.enums.BedPart;
import net.minecraft.block.enums.ChestType;
import net.minecraft.block.enums.DoubleBlockHalf;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.block.ShapeContext;
import net.minecraft.state.property.Properties;

import com.birowo.client.core.config.ConfigValue;
import com.birowo.client.core.config.ConfigValues;
import com.birowo.client.core.feature.Feature;
import com.birowo.client.core.feature.FeatureCategory;
import com.birowo.client.core.gui.GuiTheme;
import com.birowo.client.platform.mixin.ClientPlayerInteractionManagerAccessor;
import com.birowo.client.platform.render.ShapeRenderer;
import com.birowo.client.platform.render.WorldLayers;
import com.birowo.client.platform.render.WorldRenderable;

public final class BlockOverlayFeature extends Feature implements WorldRenderable {
	private static volatile BlockOverlayFeature active;

	private final ConfigValue<Style> style = setting(ConfigValues.ofEnum("style", Style.BOTH));
	private final ConfigValue<ColorMode> colorMode = setting(ConfigValues.ofEnum("color_mode", ColorMode.THEME));
	private final ConfigValue<Integer> color = setting(ConfigValues.ofColor("color", 0xFF60D6FF));
	private final ConfigValue<Integer> secondColor = setting(ConfigValues.ofColor("second_color", 0xFFFF6F91));
	private final ConfigValue<Boolean> flow = setting(ConfigValues.ofBoolean("flow", true));
	private final ConfigValue<Integer> fillOpacity = setting(ConfigValues.ofInt("fill_opacity", 20, 0, 60));
	private final ConfigValue<Double> lineWidth = setting(ConfigValues.ofDouble("line_width", 2.0D, 1.0D, 5.0D, 0.5D));
	private final ConfigValue<Boolean> glow = setting(ConfigValues.ofBoolean("glow", true));
	private final ConfigValue<Boolean> smooth = setting(ConfigValues.ofBoolean("smooth", true));
	private final ConfigValue<Double> smoothSpeed = setting(ConfigValues.ofDouble("smooth_speed", 16.0D, 4.0D, 40.0D, 1.0D));
	private final ConfigValue<Boolean> miningProgress = setting(ConfigValues.ofBoolean("mining_progress", true));
	private final ConfigValue<Boolean> faceOnly = setting(ConfigValues.ofBoolean("face_only", false));
	private final ConfigValue<Boolean> seeThrough = setting(ConfigValues.ofBoolean("see_through", false));

	private BlockPos anchor;
	private BlockPos partner;
	private BlockState anchorState;
	private BlockState partnerState;
	private List<Box> localShapeBoxes = List.of();
	private List<Edge> localEdges = List.of();
	private Box localBounds;
	private Box localFaceBounds;
	private Box goalBounds;
	private Box displayedBounds;
	private Direction face = Direction.UP;
	private float presence;
	private float progress;
	private long lastFrameNanos;
	private double animationTime;

	public BlockOverlayFeature() {
		super("block-overlay", "Block Overlay", "A smooth animated outline and fill on the targeted block.",
				FeatureCategory.RENDER);
		style.format(Style::label);
		colorMode.format(ColorMode::label);
		color.visibleWhen(() -> colorMode.value() != ColorMode.THEME);
		secondColor.visibleWhen(() -> colorMode.value() == ColorMode.GRADIENT);
		flow.visibleWhen(() -> colorMode.value() != ColorMode.SOLID);
		fillOpacity.visibleWhen(() -> style.value() != Style.OUTLINE);
		lineWidth.visibleWhen(() -> style.value() != Style.FILL);
		glow.visibleWhen(() -> style.value() != Style.FILL);
		smoothSpeed.visibleWhen(smooth::value);
	}

	@Override
	protected void onEnable() {
		active = this;
	}

	@Override
	protected void onDisable() {
		if (active == this) {
			active = null;
		}
		reset();
	}

	public static boolean isActive() {
		BlockOverlayFeature feature = active;
		return feature != null && feature.enabled();
	}

	@Override
	public void onWorldRender(WorldRenderContext context) {
		MinecraftClient client = MinecraftClient.getInstance();
		if (client.world == null || client.player == null) {
			reset();
			return;
		}

		long now = System.nanoTime();
		float delta = lastFrameNanos == 0L ? 0.0F
				: Math.min(0.1F, (now - lastFrameNanos) / 1_000_000_000.0F);
		lastFrameNanos = now;
		BlockHitResult hit = currentTarget(client);
		boolean targeted = hit != null && adopt(client, hit);

		if (targeted) {
			if (displayedBounds == null || !smooth.value()
					|| displayedBounds.getCenter().distanceTo(goalBounds.getCenter()) > 6.0D) {
				displayedBounds = goalBounds;
			} else {
				displayedBounds = lerp(displayedBounds, goalBounds,
						1.0D - Math.exp(-smoothSpeed.value() * delta));
			}
			presence = Math.min(1.0F, presence + delta / 0.12F);
		} else {
			presence = Math.max(0.0F, presence - delta / 0.2F);
			if (presence == 0.0F) {
				reset();
				return;
			}
		}

		updateProgress(client, delta, targeted);
		animationTime = now % 3_600_000_000_000L / 1_000_000_000.0D;
		draw(context, client.gameRenderer.getCamera().getCameraPos());
	}

	private static BlockHitResult currentTarget(MinecraftClient client) {
		if (!(client.crosshairTarget instanceof BlockHitResult hit)
				|| hit.getType() != HitResult.Type.BLOCK || client.world.getBlockState(hit.getBlockPos()).isAir()) {
			return null;
		}
		return hit;
	}

	private boolean adopt(MinecraftClient client, BlockHitResult hit) {
		face = hit.getSide();
		BlockPos clicked = hit.getBlockPos();
		BlockState clickedState = client.world.getBlockState(clicked);
		BlockPos other = partner(client, clicked, clickedState);
		BlockPos ref = other != null && other.compareTo(clicked) < 0 ? other : clicked;
		BlockPos second = other == null ? null : (ref.equals(clicked) ? other : clicked);
		BlockState refState = client.world.getBlockState(ref);
		BlockState secondState = second == null ? null : client.world.getBlockState(second);

		if (!ref.equals(anchor) || refState != anchorState || secondState != partnerState) {
			ShapeContext shapeContext = ShapeContext.of(client.player);
			List<Box> boxes = new ArrayList<>();
			List<Edge> edges = new ArrayList<>();
			addShapeGeometry(boxes, edges,
					client.world.getBlockState(ref).getOutlineShape(client.world, ref, shapeContext), ref, ref);
			if (second != null) {
				addShapeGeometry(boxes, edges, secondState.getOutlineShape(client.world, second, shapeContext),
						second, ref);
			}
			if (boxes.isEmpty()) {
				return false;
			}

			anchor = ref.toImmutable();
			partner = second == null ? null : second.toImmutable();
			anchorState = refState;
			partnerState = secondState;
			localShapeBoxes = List.copyOf(boxes);
			localEdges = List.copyOf(edges);
			localBounds = boundsOf(localShapeBoxes);
			goalBounds = localBounds.offset(ref.getX(), ref.getY(), ref.getZ());
			if (displayedBounds == null) {
				displayedBounds = goalBounds;
			}
			progress = 0.0F;
		}

		localFaceBounds = findFaceBounds(hit, anchor);
		return true;
	}

	private static void addShapeGeometry(List<Box> boxes, List<Edge> edges, VoxelShape shape,
			BlockPos pos, BlockPos origin) {
		int offsetX = pos.getX() - origin.getX();
		int offsetY = pos.getY() - origin.getY();
		int offsetZ = pos.getZ() - origin.getZ();
		for (Box box : shape.getBoundingBoxes()) {
			boxes.add(box.offset(offsetX, offsetY, offsetZ));
		}
		shape.forEachEdge((x0, y0, z0, x1, y1, z1) -> edges.add(new Edge(
				x0 + offsetX, y0 + offsetY, z0 + offsetZ,
				x1 + offsetX, y1 + offsetY, z1 + offsetZ)));
	}

	private Box findFaceBounds(BlockHitResult hit, BlockPos origin) {
		Vec3d point = hit.getPos().subtract(origin.getX(), origin.getY(), origin.getZ());
		for (Box box : localShapeBoxes) {
			double plane = switch (face) {
				case EAST -> box.maxX;
				case WEST -> box.minX;
				case UP -> box.maxY;
				case DOWN -> box.minY;
				case SOUTH -> box.maxZ;
				case NORTH -> box.minZ;
			};
			double hitPlane = switch (face.getAxis()) {
				case X -> point.x;
				case Y -> point.y;
				case Z -> point.z;
			};
			if (Math.abs(plane - hitPlane) <= 0.025D
					&& point.x >= box.minX - 0.02D && point.x <= box.maxX + 0.02D
					&& point.y >= box.minY - 0.02D && point.y <= box.maxY + 0.02D
					&& point.z >= box.minZ - 0.02D && point.z <= box.maxZ + 0.02D) {
				return box;
			}
		}
		return localBounds;
	}

	private static BlockPos partner(MinecraftClient client, BlockPos pos, BlockState state) {
		BlockPos other = null;
		if (state.contains(Properties.DOUBLE_BLOCK_HALF)) {
			other = state.get(Properties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.LOWER ? pos.up() : pos.down();
		} else if (state.getBlock() instanceof BedBlock && state.contains(Properties.BED_PART)
				&& state.contains(Properties.HORIZONTAL_FACING)) {
			Direction facing = state.get(Properties.HORIZONTAL_FACING);
			other = pos.offset(state.get(Properties.BED_PART) == BedPart.HEAD ? facing.getOpposite() : facing);
		} else if (state.getBlock() instanceof ChestBlock && state.contains(Properties.CHEST_TYPE)
				&& state.get(Properties.CHEST_TYPE) != ChestType.SINGLE
				&& state.contains(Properties.HORIZONTAL_FACING)) {
			ChestType type = state.get(Properties.CHEST_TYPE);
			Direction facing = state.get(Properties.HORIZONTAL_FACING);
			for (Direction side : List.of(facing.rotateYClockwise(), facing.rotateYCounterclockwise())) {
				BlockPos candidate = pos.offset(side);
				BlockState adjacent = client.world.getBlockState(candidate);
				if (adjacent.getBlock() == state.getBlock() && adjacent.contains(Properties.CHEST_TYPE)
						&& adjacent.contains(Properties.HORIZONTAL_FACING)
						&& adjacent.get(Properties.CHEST_TYPE) != ChestType.SINGLE
						&& adjacent.get(Properties.CHEST_TYPE) != type
						&& adjacent.get(Properties.HORIZONTAL_FACING) == facing) {
					other = candidate;
					break;
				}
			}
		}
		return other != null && client.world.getBlockState(other).getBlock() == state.getBlock() ? other : null;
	}

	private void updateProgress(MinecraftClient client, float delta, boolean targeted) {
		float wanted = 0.0F;
		if (targeted && miningProgress.value() && client.interactionManager != null
				&& client.interactionManager.isBreakingBlock()) {
			ClientPlayerInteractionManagerAccessor manager =
					(ClientPlayerInteractionManagerAccessor) client.interactionManager;
			BlockPos breaking = manager.birowo$getCurrentBreakingPos();
			if (breaking != null && (breaking.equals(anchor) || breaking.equals(partner))) {
				wanted = Math.max(0.0F, Math.min(1.0F, manager.birowo$getCurrentBreakingProgress()));
			}
		}
		progress += (wanted - progress) * (1.0F - (float) Math.exp(-18.0F * delta));
	}

	private void draw(WorldRenderContext context, Vec3d camera) {
		if (goalBounds == null || displayedBounds == null || localBounds == null) {
			return;
		}
		float easedPresence = presence * presence * (3.0F - 2.0F * presence);
		boolean drawLines = style.value() != Style.FILL;
		boolean drawFill = style.value() != Style.OUTLINE;
		VertexConsumer fills = context.consumers().getBuffer(
				seeThrough.value() ? WorldLayers.filledBoxNoDepth() : WorldLayers.filledBox());
		VertexConsumer lines = context.consumers().getBuffer(
				seeThrough.value() ? WorldLayers.linesNoDepth() : WorldLayers.linesWithDepth());
		MatrixStack.Entry matrices = context.matrices().peek();
		float fillAmount = fillOpacity.value() / 100.0F * easedPresence;

		List<Box> renderBoxes = faceOnly.value() && localFaceBounds != null
				? List.of(localFaceBounds)
				: localShapeBoxes;
		for (Box localBox : renderBoxes) {
			Box box = animatedBox(localBox);
			if (faceOnly.value()) {
				box = faceSlice(box, face, 0.002D);
			}
			int outlineColor = withAlpha(colorAt((box.minX + box.maxX) * 0.5D,
					(box.minY + box.maxY) * 0.5D, (box.minZ + box.maxZ) * 0.5D),
					Math.round(easedPresence * 255.0F));
			if (drawFill && fillAmount > 0.0F) {
				drawBoxFill(fills, matrices, box, camera,
						withAlpha(outlineColor, Math.round(fillAmount * 255.0F)));
			}
			if (progress > 0.01F && style.value() != Style.OUTLINE) {
				double top = box.minY + (box.maxY - box.minY) * progress;
				if (top > box.minY) {
					Box mined = new Box(box.minX, box.minY, box.minZ, box.maxX, Math.min(box.maxY, top), box.maxZ);
					drawBoxFill(fills, matrices, mined, camera,
							withAlpha(outlineColor, Math.round(Math.min(0.45F, fillAmount * 1.4F + 0.16F) * 255.0F)));
				}
			}
		}
		if (drawLines) {
			drawOutline(lines, matrices, camera, easedPresence);
		}
	}

	private void drawOutline(VertexConsumer lines, MatrixStack.Entry matrices, Vec3d camera, float fade) {
		List<Edge> edges = localEdges;
		if (faceOnly.value() && localFaceBounds != null) {
			edges = faceEdges(localFaceBounds, face);
		}
		boolean varies = colorMode.value() != ColorMode.SOLID;
		for (Edge edge : edges) {
			Vec3d from = animatedPoint(edge.x0, edge.y0, edge.z0);
			Vec3d to = animatedPoint(edge.x1, edge.y1, edge.z1);
			double dx = to.x - from.x;
			double dy = to.y - from.y;
			double dz = to.z - from.z;
			int segments = varies ? Math.max(1, Math.min(16, (int) Math.ceil(Math.sqrt(dx * dx + dy * dy + dz * dz) / 0.125D))) : 1;
			for (int i = 0; i < segments; i++) {
				double start = (double) i / segments;
				double end = (double) (i + 1) / segments;
				double middle = (start + end) * 0.5D;
				int edgeColor = withAlpha(colorAt(from.x + dx * middle, from.y + dy * middle,
						from.z + dz * middle), Math.round(fade * 255.0F));
				if (glow.value()) {
					ShapeRenderer.drawSegment(lines, matrices,
							from.x + dx * start - camera.x, from.y + dy * start - camera.y,
							from.z + dz * start - camera.z, from.x + dx * end - camera.x,
							from.y + dy * end - camera.y, from.z + dz * end - camera.z,
							withAlpha(edgeColor, Math.round(0.34F * fade * 255.0F)),
							lineWidth.value().floatValue() + 3.0F);
				}
				ShapeRenderer.drawSegment(lines, matrices,
						from.x + dx * start - camera.x, from.y + dy * start - camera.y,
						from.z + dz * start - camera.z, from.x + dx * end - camera.x,
						from.y + dy * end - camera.y, from.z + dz * end - camera.z,
						edgeColor, lineWidth.value().floatValue());
			}
		}
	}

	private Box animatedBox(Box localBox) {
		double scaleX = scale(displayedBounds.maxX - displayedBounds.minX, goalBounds.maxX - goalBounds.minX);
		double scaleY = scale(displayedBounds.maxY - displayedBounds.minY, goalBounds.maxY - goalBounds.minY);
		double scaleZ = scale(displayedBounds.maxZ - displayedBounds.minZ, goalBounds.maxZ - goalBounds.minZ);
		Box absolute = localBox.offset(anchor.getX(), anchor.getY(), anchor.getZ());
		return new Box(
				displayedBounds.minX + (absolute.minX - goalBounds.minX) * scaleX,
				displayedBounds.minY + (absolute.minY - goalBounds.minY) * scaleY,
				displayedBounds.minZ + (absolute.minZ - goalBounds.minZ) * scaleZ,
				displayedBounds.minX + (absolute.maxX - goalBounds.minX) * scaleX,
				displayedBounds.minY + (absolute.maxY - goalBounds.minY) * scaleY,
				displayedBounds.minZ + (absolute.maxZ - goalBounds.minZ) * scaleZ);
	}

	private Vec3d animatedPoint(double x, double y, double z) {
		double scaleX = scale(displayedBounds.maxX - displayedBounds.minX, goalBounds.maxX - goalBounds.minX);
		double scaleY = scale(displayedBounds.maxY - displayedBounds.minY, goalBounds.maxY - goalBounds.minY);
		double scaleZ = scale(displayedBounds.maxZ - displayedBounds.minZ, goalBounds.maxZ - goalBounds.minZ);
		return new Vec3d(
				displayedBounds.minX + (anchor.getX() + x - goalBounds.minX) * scaleX,
				displayedBounds.minY + (anchor.getY() + y - goalBounds.minY) * scaleY,
				displayedBounds.minZ + (anchor.getZ() + z - goalBounds.minZ) * scaleZ);
	}

	private int colorAt(double x, double y, double z) {
		ColorMode mode = colorMode.value();
		int base = mode == ColorMode.THEME ? GuiTheme.ACCENT : color.value();
		if (mode == ColorMode.SOLID || mode == ColorMode.THEME && !flow.value()) {
			return base | 0xFF000000;
		}
		double normalized = (
				scale(x - goalBounds.minX, goalBounds.maxX - goalBounds.minX)
						+ scale(y - goalBounds.minY, goalBounds.maxY - goalBounds.minY)
						+ scale(z - goalBounds.minZ, goalBounds.maxZ - goalBounds.minZ)) / 3.0D;
		double shift = flow.value() ? animationTime * 0.35D : 0.0D;
		if (mode == ColorMode.RAINBOW) {
			float hue = (float) (normalized * 0.5D - shift);
			hue -= (float) Math.floor(hue);
			return 0xFF000000 | Color.HSBtoRGB(hue, 0.65F, 1.0F) & 0x00FFFFFF;
		}
		int second = mode == ColorMode.THEME ? GuiTheme.ACCENT_BRIGHT : secondColor.value();
		double mix = flow.value() ? 0.5D - 0.5D * Math.cos(Math.PI * 2.0D * (normalized - shift)) : normalized;
		return lerpColor(base, second, mix) | 0xFF000000;
	}

	private static void drawBoxFill(VertexConsumer fills, MatrixStack.Entry matrices, Box box,
			Vec3d camera, int color) {
		ShapeRenderer.drawBoxFill(fills, matrices,
				box.minX - camera.x, box.minY - camera.y, box.minZ - camera.z,
				box.maxX - camera.x, box.maxY - camera.y, box.maxZ - camera.z, color, color);
	}

	private static Box faceSlice(Box box, Direction face, double thickness) {
		return switch (face) {
			case EAST -> new Box(box.maxX - thickness, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ);
			case WEST -> new Box(box.minX, box.minY, box.minZ, box.minX + thickness, box.maxY, box.maxZ);
			case UP -> new Box(box.minX, box.maxY - thickness, box.minZ, box.maxX, box.maxY, box.maxZ);
			case DOWN -> new Box(box.minX, box.minY, box.minZ, box.maxX, box.minY + thickness, box.maxZ);
			case SOUTH -> new Box(box.minX, box.minY, box.maxZ - thickness, box.maxX, box.maxY, box.maxZ);
			case NORTH -> new Box(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.minZ + thickness);
		};
	}

	private static List<Edge> faceEdges(Box box, Direction face) {
		double[][] corners = switch (face.getAxis()) {
			case X -> {
				double x = face == Direction.EAST ? box.maxX : box.minX;
				yield new double[][] {
						{x, box.minY, box.minZ}, {x, box.maxY, box.minZ},
						{x, box.maxY, box.maxZ}, {x, box.minY, box.maxZ}
				};
			}
			case Y -> {
				double y = face == Direction.UP ? box.maxY : box.minY;
				yield new double[][] {
						{box.minX, y, box.minZ}, {box.maxX, y, box.minZ},
						{box.maxX, y, box.maxZ}, {box.minX, y, box.maxZ}
				};
			}
			case Z -> {
				double z = face == Direction.SOUTH ? box.maxZ : box.minZ;
				yield new double[][] {
						{box.minX, box.minY, z}, {box.maxX, box.minY, z},
						{box.maxX, box.maxY, z}, {box.minX, box.maxY, z}
				};
			}
		};
		List<Edge> edges = new ArrayList<>(4);
		for (int i = 0; i < corners.length; i++) {
			double[] from = corners[i];
			double[] to = corners[(i + 1) % corners.length];
			edges.add(new Edge(from[0], from[1], from[2], to[0], to[1], to[2]));
		}
		return edges;
	}

	private void reset() {
		anchor = null;
		partner = null;
		anchorState = null;
		partnerState = null;
		localShapeBoxes = List.of();
		localEdges = List.of();
		localBounds = null;
		localFaceBounds = null;
		goalBounds = null;
		displayedBounds = null;
		presence = 0.0F;
		progress = 0.0F;
		lastFrameNanos = 0L;
	}

	private static Box boundsOf(List<Box> boxes) {
		double minX = Double.POSITIVE_INFINITY;
		double minY = Double.POSITIVE_INFINITY;
		double minZ = Double.POSITIVE_INFINITY;
		double maxX = Double.NEGATIVE_INFINITY;
		double maxY = Double.NEGATIVE_INFINITY;
		double maxZ = Double.NEGATIVE_INFINITY;
		for (Box box : boxes) {
			minX = Math.min(minX, box.minX);
			minY = Math.min(minY, box.minY);
			minZ = Math.min(minZ, box.minZ);
			maxX = Math.max(maxX, box.maxX);
			maxY = Math.max(maxY, box.maxY);
			maxZ = Math.max(maxZ, box.maxZ);
		}
		return new Box(minX, minY, minZ, maxX, maxY, maxZ);
	}

	private static Box lerp(Box from, Box to, double amount) {
		return new Box(
				lerp(from.minX, to.minX, amount), lerp(from.minY, to.minY, amount),
				lerp(from.minZ, to.minZ, amount), lerp(from.maxX, to.maxX, amount),
				lerp(from.maxY, to.maxY, amount), lerp(from.maxZ, to.maxZ, amount));
	}

	private static double scale(double numerator, double denominator) {
		return Math.abs(denominator) < 1.0E-6D ? 1.0D : numerator / denominator;
	}

	private static double lerp(double from, double to, double amount) {
		return from + (to - from) * amount;
	}

	private static int lerpColor(int from, int to, double amount) {
		double t = Math.max(0.0D, Math.min(1.0D, amount));
		int red = (int) Math.round((from >>> 16 & 0xFF) + ((to >>> 16 & 0xFF) - (from >>> 16 & 0xFF)) * t);
		int green = (int) Math.round((from >>> 8 & 0xFF) + ((to >>> 8 & 0xFF) - (from >>> 8 & 0xFF)) * t);
		int blue = (int) Math.round((from & 0xFF) + ((to & 0xFF) - (from & 0xFF)) * t);
		return red << 16 | green << 8 | blue;
	}

	private static int withAlpha(int color, int alpha) {
		return Math.max(0, Math.min(255, alpha)) << 24 | color & 0x00FFFFFF;
	}

	private enum Style {
		BOTH("Both"), OUTLINE("Outline"), FILL("Fill");

		private final String label;

		Style(String label) {
			this.label = label;
		}

		private String label() {
			return label;
		}
	}

	private enum ColorMode {
		THEME("Theme"), GRADIENT("Gradient"), SOLID("Solid"), RAINBOW("Rainbow");

		private final String label;

		ColorMode(String label) {
			this.label = label;
		}

		private String label() {
			return label;
		}
	}

	private record Edge(double x0, double y0, double z0, double x1, double y1, double z1) {
	}
}
