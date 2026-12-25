package com.birowo.client.features.render;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.joml.Vector3f;

import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderContext;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.render.Camera;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.sound.SoundEvents;
import net.minecraft.state.property.Properties;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.LightType;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.WorldChunk;

import com.birowo.client.core.feature.Feature;
import com.birowo.client.core.feature.FeatureCategory;
import com.birowo.client.core.gui.GuiTheme;
import com.birowo.client.platform.render.HudRenderable;
import com.birowo.client.platform.render.WorldLayers;
import com.birowo.client.platform.render.LateWorldRenderable;
import com.birowo.client.platform.world.BlockChanges;
import com.birowo.client.platform.world.ChunkScanScheduler;

public final class SusChunkFinderFeature extends Feature implements LateWorldRenderable, HudRenderable {
	private static final Logger LOGGER = LoggerFactory.getLogger("BirowoClient/SusChunkFinder");
	private static final int MAX_RENDERED_CANDIDATE_CHUNKS = 128;
	private static final int MAX_ALERTS_PER_MINUTE = 5;
	private static final int GLOW_CELLS_PER_POINT = 12;
	private static final long RESCAN_INTERVAL_MILLIS = 12_000L;
	private static final long ALERT_COOLDOWN_MILLIS = 300_000L;
	private static final int MAX_CHUNK_RADIUS = 32;
	private static final int ANBS_MIN_Y = -58;
	private static final int ANBS_MAX_Y = 30;
	private static final String DONUT_BRAND = "DonutFolia";
	private static final int OVERLAY_CORNER_SEGMENTS = 4;
	private static final double OVERLAY_CORNER_RADIUS = 2.0D;
	private static final Direction[] DIRECTIONS = Direction.values();
	private static volatile SusChunkFinderFeature active;

	private final MinecraftClient client = MinecraftClient.getInstance();
	private final FeatureToast notificationToast = new FeatureToast();
	private final FeatureSetting<SusChunkScanMode> method;
	private final FeatureSetting<Integer> sensitivity;
	private final FeatureSetting<Integer> simulationDistance;
	private final FeatureSetting<Boolean> growthEnabled;
	private final FeatureSetting<Boolean> clustersEnabled;
	private final FeatureSetting<Boolean> vinesEnabled;
	private final FeatureSetting<Boolean> caveVinesEnabled;
	private final FeatureSetting<Boolean> kelpEnabled;
	private final FeatureSetting<Boolean> bambooEnabled;
	private final FeatureSetting<Boolean> cocoaEnabled;
	private final FeatureSetting<Boolean> beeNestsEnabled;
	private final FeatureSetting<Boolean> overlayEnabled;
	private final FeatureSetting<Boolean> tracersEnabled;
	private final FeatureSetting<Boolean> detectMinedClusters;
	private final FeatureSetting<Integer> minedColor;
	private final FeatureSetting<FinderNotificationMode> notifications;
	private final FeatureSetting<Boolean> soundAlerts;
	private final FeatureSetting<Integer> chunkColor;
	private final FeatureSetting<Integer> alpha;
	private final FeatureSetting<Double> renderHeight;
	private final FeatureSetting<Boolean> debugEnabled;
	private final ChunkScanScheduler chunkScanner = new ChunkScanScheduler();
	private BlockChanges.Subscription blockChangeSubscription;
	private final Map<Long, ChunkFinding> findings = new HashMap<>();
	private final Map<Long, Boolean> chunkHasBlocksInRange = new HashMap<>();
	private final Map<Long, GeodeSlice> geodeSlices = new HashMap<>();
	private final Map<Long, Integer> geodeScanTicks = new HashMap<>();
	private final Map<Long, Long> alertTimesByChunk = new HashMap<>();
	private final ArrayDeque<Long> recentAlertTimes = new ArrayDeque<>();
	private final Set<Long> previousCandidateChunks = new HashSet<>();
	private final Map<Long, Float> overlayProgress = new HashMap<>();
	private final Set<Long> pendingOverlayChunks = new HashSet<>();
	private final Set<Long> groupedOverlayChunks = new HashSet<>();
	private final ArrayDeque<Long> overlayQueue = new ArrayDeque<>();
	private final List<Long> overlayGroup = new ArrayList<>();
	private Set<Long> minedChunks = Set.of();
	private List<GeodeCluster> geodeClusters = List.of();
	private ClientWorld lastWorld;
	private List<Long> candidateChunks = List.of();
	private boolean candidatesDirty = true;
	private int cachedSettingsSignature = Integer.MIN_VALUE;
	private boolean cachedDebugEnabled;
	private boolean cachedDetectMined;
	private SusChunkScanMode cachedScanMode;
	private int tickCounter;
	private int minedAge;
	private boolean minedClustersDirty = true;
	private int lastCandidateChunkX = Integer.MIN_VALUE;
	private int lastCandidateChunkZ = Integer.MIN_VALUE;
	private long lastOverlayFrameNanos;
	private long pendingOverlaySince;
	private long lastOverlayAdded;
	private int darkAmethystVotes;
	private int glowAmethystVotes;

	public SusChunkFinderFeature() {
		super("sus-chunk-finder", "Sus Chunk Finder",
				"Finds suspicious chunks with Classic growth signs or the ANBS+ light scan.",
				FeatureCategory.RENDER);
		method = FeatureSetting.choice(this, "Method", SusChunkScanMode.CLASSIC);
		method.format(value -> value == SusChunkScanMode.CLASSIC ? "Classic" : "ANBS+ Scan");
		sensitivity = FeatureSetting.integer(this, "Sensitivity", 6, 1, 20);
		simulationDistance = FeatureSetting.integer(this, "Sim Distance", 5, 2, 16);
		growthEnabled = FeatureSetting.bool(this, "Growth", true);
		clustersEnabled = FeatureSetting.bool(this, "Clusters", true);
		vinesEnabled = FeatureSetting.bool(this, "Vines", true);
		caveVinesEnabled = FeatureSetting.bool(this, "Cave Vines", true);
		kelpEnabled = FeatureSetting.bool(this, "Kelp", true);
		bambooEnabled = FeatureSetting.bool(this, "Bamboo", true);
		cocoaEnabled = FeatureSetting.bool(this, "Cocoa", true);
		beeNestsEnabled = FeatureSetting.bool(this, "Beehives", true);
		for (FeatureSetting<Boolean> sign : List.of(
				vinesEnabled, caveVinesEnabled, kelpEnabled, bambooEnabled, cocoaEnabled, beeNestsEnabled)) {
			sign.visibleWhen(() -> method.getValue() == SusChunkScanMode.CLASSIC);
		}
		overlayEnabled = FeatureSetting.bool(this, "Overlay", true);
		tracersEnabled = FeatureSetting.bool(this, "Tracers", true);
		detectMinedClusters = FeatureSetting.bool(this, "Detect Mined Clusters", false);
		minedColor = FeatureSetting.color(this, "Mined Color", 0xFFB87945);
		minedColor.visibleWhen(detectMinedClusters::isEnabled);
		notifications = FeatureSetting.choice(this, "Notifications", FinderNotificationMode.Both);
		soundAlerts = FeatureSetting.bool(this, "Sound Alerts", true);
		chunkColor = FeatureSetting.color(this, "Chunk Color", 0xFF4CA6FF);
		alpha = FeatureSetting.integer(this, "Alpha", 96, 10, 255);
		renderHeight = FeatureSetting.decimal(this, "Render Height", 63.0, -64.0, 320.0, 0.1);
		debugEnabled = FeatureSetting.bool(this, "Debug", false);
	}

	@Override
	protected void onEnable() {
		active = this;
		clearState();
		lastWorld = client.world;
		blockChangeSubscription = BlockChanges.listen(this::scheduleChangedChunk);
	}

	@Override
	protected void onDisable() {
		active = null;
		if (blockChangeSubscription != null) {
			blockChangeSubscription.close();
			blockChangeSubscription = null;
		}
		clearState();
		lastWorld = null;
	}

	private void scheduleChangedChunk(BlockPos pos, BlockState state) {
		ServerLightCache.get().invalidateBlock(pos);
		scheduleChunkRescan(pos.getX() >> 4, pos.getZ() >> 4);
	}

	public static void onChunkPacket(int chunkX, int chunkZ) {
		SusChunkFinderFeature feature = active;
		if (feature != null) {
			feature.scheduleChunkRescan(chunkX, chunkZ);
		}
	}

	public static void onLightPacket(int chunkX, int chunkZ) {
		SusChunkFinderFeature feature = active;
		if (feature != null) {
			feature.scheduleChunkRescan(chunkX, chunkZ);
		}
	}

	private void scheduleChunkRescan(int chunkX, int chunkZ) {
		if (!enabled()) {
			return;
		}
		for (int dx = -1; dx <= 1; dx++) {
			for (int dz = -1; dz <= 1; dz++) {
				chunkScanner.shortenRescanDelay(chunkX + dx, chunkZ + dz, 1_500L);
			}
		}
	}

	@Override
	public void onTick() {
		if (lastWorld != client.world) {
			clearState();
			lastWorld = client.world;
		}
		if (client.world == null || client.player == null) {
			return;
		}

		int radius = Math.min(client.options.getViewDistance().getValue() + 1, MAX_CHUNK_RADIUS);
		ChunkPos playerChunk = client.player.getChunkPos();
		if (playerChunk.x != lastCandidateChunkX || playerChunk.z != lastCandidateChunkZ) {
			lastCandidateChunkX = playerChunk.x;
			lastCandidateChunkZ = playerChunk.z;
			candidatesDirty = true;
		}

		int signature = settingsSignature();
		if (signature != cachedSettingsSignature) {
			boolean scanMethodChanged = cachedScanMode != null && cachedScanMode != method.getValue();
			boolean minedSettingChanged = cachedSettingsSignature != Integer.MIN_VALUE
					&& cachedDetectMined != detectMinedClusters.isEnabled();
			cachedSettingsSignature = signature;
			cachedScanMode = method.getValue();
			cachedDetectMined = detectMinedClusters.isEnabled();
			candidatesDirty = true;
			if (scanMethodChanged) {
				findings.clear();
				previousCandidateChunks.clear();
				chunkScanner.clearScannedChunks();
			}
			if (minedSettingChanged) {
				geodeSlices.clear();
				geodeScanTicks.clear();
				minedChunks = Set.of();
				minedAge = 0;
				minedClustersDirty = true;
				chunkScanner.clearScannedChunks();
			}
		}

		chunkScanner.scanChunks(client.world, playerChunk.x, playerChunk.z,
				radius, RESCAN_INTERVAL_MILLIS, ChunkScanScheduler.getFpsScaledBudgetNanos(2_000),
				this::scanChunk);

		if (debugEnabled.isEnabled() != cachedDebugEnabled) {
			cachedDebugEnabled = debugEnabled.isEnabled();
			if (cachedDebugEnabled) {
				findings.values().forEach(this::logFinding);
			}
		}

		if (++tickCounter % 40 == 0) {
			int pruneRadius = radius + simulationDistance.getValue() + 2;
			int oldSize = findings.size();
			findings.keySet().removeIf(key -> Math.max(
					Math.abs(SusChunkFinderAnalysis.chunkX(key) - playerChunk.x),
					Math.abs(SusChunkFinderAnalysis.chunkZ(key) - playerChunk.z)) > pruneRadius);
			chunkHasBlocksInRange.keySet().removeIf(key -> Math.max(
					Math.abs(SusChunkFinderAnalysis.chunkX(key) - playerChunk.x),
					Math.abs(SusChunkFinderAnalysis.chunkZ(key) - playerChunk.z)) > pruneRadius);
			chunkScanner.removeFarChunks(playerChunk.x, playerChunk.z, pruneRadius);
			boolean geodesPruned = geodeSlices.keySet().removeIf(key -> Math.max(
					Math.abs(SusChunkFinderAnalysis.chunkX(key) - playerChunk.x),
					Math.abs(SusChunkFinderAnalysis.chunkZ(key) - playerChunk.z)) > pruneRadius);
			geodeScanTicks.keySet().removeIf(key -> Math.max(
					Math.abs(SusChunkFinderAnalysis.chunkX(key) - playerChunk.x),
					Math.abs(SusChunkFinderAnalysis.chunkZ(key) - playerChunk.z)) > pruneRadius);
			if (geodesPruned) {
				minedClustersDirty = true;
			}
			previousCandidateChunks.removeIf(key -> Math.max(
					Math.abs(SusChunkFinderAnalysis.chunkX(key) - playerChunk.x),
					Math.abs(SusChunkFinderAnalysis.chunkZ(key) - playerChunk.z)) > pruneRadius);
			alertTimesByChunk.keySet().removeIf(key -> Math.max(
					Math.abs(SusChunkFinderAnalysis.chunkX(key) - playerChunk.x),
					Math.abs(SusChunkFinderAnalysis.chunkZ(key) - playerChunk.z)) > pruneRadius);
			if (findings.size() != oldSize) {
				candidatesDirty = true;
			}
		}

		if (candidatesDirty && tickCounter % 10 == 0) {
			rebuildCandidates(playerChunk);
		}
		if (detectMinedClusters.isEnabled() && ++minedAge >= 20) {
			minedChunks = computeMinedChunks();
			minedAge = 0;
		}
	}

	@Override
	public void onWorldRender(WorldRenderContext context) {
		if (client.world == null || client.player == null) {
			return;
		}

		Camera cameraState = client.gameRenderer.getCamera();
		Vec3d camera = cameraState.getCameraPos();
		MatrixStack.Entry matrices = context.matrices().peek();
		double markerY = renderHeight.getValue() - camera.y;
		double pixelPerDepth = 2.0D
				* Math.tan(Math.toRadians(client.options.getFov().getValue()) * 0.5D)
				/ Math.max(1, client.getWindow().getHeight());
		Vector3f forward = cameraState.getRotation().transform(new Vector3f(0.0F, 0.0F, -1.0F));
		int configuredColor = chunkColor.getValue();
		int fill = alpha.getValue() << 24 | configuredColor & 0x00FFFFFF;
		int edge = Math.min(255, alpha.getValue() * 3 / 2) << 24
				| shade(configuredColor & 0x00FFFFFF, 0.77D);
		boolean renderMined = detectMinedClusters.isEnabled() && !minedChunks.isEmpty();
		if (overlayEnabled.isEnabled() || renderMined) {
			BufferBuilder fills = WorldLayers.beginImmediate(WorldLayers.filledBoxNoDepth());
			OverlayLines lines = new OverlayLines(fills, matrices, forward, pixelPerDepth);
			if (overlayEnabled.isEnabled()) {
				renderChunkTiles(matrices, fills, lines, camera, markerY, fill, edge);
				if (tracersEnabled.isEnabled()) {
					renderTracers(lines, camera, markerY, edge);
				}
			}

			if (renderMined) {
				renderMinedChunks(fills, lines, matrices, camera, markerY);
			}
			WorldLayers.drawImmediate(WorldLayers.filledBoxNoDepth(), fills);
		}
	}

	private void renderMinedChunks(VertexConsumer fills, OverlayLines lines, MatrixStack.Entry matrices,
			Vec3d camera, double markerY) {
		int color = minedColor.getValue();
		int fill = alpha.getValue() / 2 << 24 | color & 0x00FFFFFF;
		int edge = Math.min(255, alpha.getValue() * 3 / 2) << 24 | shade(color & 0x00FFFFFF, 0.77D);
		for (long key : minedChunks) {
			int chunkX = SusChunkFinderAnalysis.chunkX(key);
			int chunkZ = SusChunkFinderAnalysis.chunkZ(key);
			double centerX = chunkX * 16.0D + 8.0D - camera.x;
			double centerZ = chunkZ * 16.0D + 8.0D - camera.z;
			double x0 = centerX - 8.0D;
			double x1 = centerX + 8.0D;
			double z0 = centerZ - 8.0D;
			double z1 = centerZ + 8.0D;
			drawRoundedTileFill(fills, matrices, x0, markerY, z0, x1, z1,
					OVERLAY_CORNER_RADIUS, fill);
			drawRoundedTileOutline(lines, x0, markerY, z0, x1, z1,
					OVERLAY_CORNER_RADIUS, true, true, true, true, edge);
			if (tracersEnabled.isEnabled()) {
				lines.line(0.0D, 0.0D, 0.0D, centerX, markerY, centerZ, edge, 1.5F);
			}
		}
	}

	private void renderChunkTiles(MatrixStack.Entry matrices, VertexConsumer fills, OverlayLines lines,
			Vec3d camera, double markerY, int fill, int edge) {
		long now = System.nanoTime();
		float delta = lastOverlayFrameNanos == 0L ? 0.0F
				: (now - lastOverlayFrameNanos) / 1_000_000_000.0F;
		lastOverlayFrameNanos = now;
		if (delta > 0.5F) {
			overlayProgress.clear();
			pendingOverlayChunks.clear();
		}
		delta = Math.min(delta, 0.1F);

		Set<Long> targets = new HashSet<>(candidateChunks);
		for (long key : targets) {
			if (!overlayProgress.containsKey(key) && pendingOverlayChunks.add(key)) {
				if (pendingOverlayChunks.size() == 1) {
					pendingOverlaySince = now;
				}
				lastOverlayAdded = now;
			}
		}
		pendingOverlayChunks.removeIf(key -> !targets.contains(key));
		if (!pendingOverlayChunks.isEmpty()
				&& (now - lastOverlayAdded >= 250_000_000L || now - pendingOverlaySince >= 1_000_000_000L)) {
			for (long key : pendingOverlayChunks) {
				overlayProgress.putIfAbsent(key, 0.0F);
			}
			pendingOverlayChunks.clear();
		}

		var iterator = overlayProgress.entrySet().iterator();
		while (iterator.hasNext()) {
			var entry = iterator.next();
			float progress = entry.getValue();
			if (targets.contains(entry.getKey())) {
				progress = Math.min(1.0F, progress + delta / 0.3F);
			} else {
				progress = Math.max(0.0F, progress - delta / 0.25F);
				if (progress == 0.0F) {
					iterator.remove();
					continue;
				}
			}
			entry.setValue(progress);
		}

		if (overlayProgress.isEmpty()) {
			return;
		}
		groupedOverlayChunks.clear();
		for (long key : overlayProgress.keySet()) {
			if (groupedOverlayChunks.add(key)) {
				drawOverlayGroup(matrices, fills, lines, camera, markerY, targets, key, fill, edge);
			}
		}
	}

	private void drawOverlayGroup(MatrixStack.Entry matrices, VertexConsumer fills, OverlayLines lines,
			Vec3d camera, double markerY, Set<Long> targets, long start, int fill, int edge) {
		float progress = overlayProgress.get(start);
		boolean present = targets.contains(start);
		overlayGroup.clear();
		overlayQueue.addLast(start);
		double sumX = 0.0D;
		double sumZ = 0.0D;
		while (!overlayQueue.isEmpty()) {
			long key = overlayQueue.removeFirst();
			overlayGroup.add(key);
			int chunkX = SusChunkFinderAnalysis.chunkX(key);
			int chunkZ = SusChunkFinderAnalysis.chunkZ(key);
			sumX += chunkX * 16.0D + 8.0D - camera.x;
			sumZ += chunkZ * 16.0D + 8.0D - camera.z;
			visitOverlay(targets, ChunkPos.toLong(chunkX, chunkZ - 1), progress, present);
			visitOverlay(targets, ChunkPos.toLong(chunkX, chunkZ + 1), progress, present);
			visitOverlay(targets, ChunkPos.toLong(chunkX - 1, chunkZ), progress, present);
			visitOverlay(targets, ChunkPos.toLong(chunkX + 1, chunkZ), progress, present);
		}

		float size = easeOut(progress);
		if (size <= 0.001F) {
			return;
		}
		double centerX = sumX / overlayGroup.size();
		double centerZ = sumZ / overlayGroup.size();
		int groupFill = size >= 1.0F ? fill : withAlpha(fill, Math.round((fill >>> 24) * size));
		int groupEdge = size >= 1.0F ? edge : withAlpha(edge, Math.round((edge >>> 24) * size));
		for (long key : overlayGroup) {
			int chunkX = SusChunkFinderAnalysis.chunkX(key);
			int chunkZ = SusChunkFinderAnalysis.chunkZ(key);
			double x0 = centerX + (chunkX * 16.0D - camera.x - centerX) * size;
			double z0 = centerZ + (chunkZ * 16.0D - camera.z - centerZ) * size;
			double x1 = x0 + 16.0D * size;
			double z1 = z0 + 16.0D * size;
			double radius = OVERLAY_CORNER_RADIUS * size;
			boolean north = !joinedOverlay(targets, ChunkPos.toLong(chunkX, chunkZ - 1), progress, present);
			boolean south = !joinedOverlay(targets, ChunkPos.toLong(chunkX, chunkZ + 1), progress, present);
			boolean west = !joinedOverlay(targets, ChunkPos.toLong(chunkX - 1, chunkZ), progress, present);
			boolean east = !joinedOverlay(targets, ChunkPos.toLong(chunkX + 1, chunkZ), progress, present);
			drawRoundedTileFill(fills, matrices, x0, markerY, z0, x1, z1,
					radius, groupFill);
			drawRoundedTileOutline(lines, x0, markerY, z0, x1, z1, radius,
					north, south, west, east, groupEdge);
		}
	}

	private void visitOverlay(Set<Long> targets, long key, float progress, boolean present) {
		if (joinedOverlay(targets, key, progress, present) && groupedOverlayChunks.add(key)) {
			overlayQueue.addLast(key);
		}
	}

	private boolean joinedOverlay(Set<Long> targets, long key, float progress, boolean present) {
		Float shownProgress = overlayProgress.get(key);
		return shownProgress != null && shownProgress == progress && targets.contains(key) == present;
	}

	private void renderTracers(OverlayLines lines, Vec3d camera, double markerY, int edge) {
		for (long key : candidateChunks) {
			double x = SusChunkFinderAnalysis.chunkX(key) * 16.0D + 8.0D - camera.x;
			double z = SusChunkFinderAnalysis.chunkZ(key) * 16.0D + 8.0D - camera.z;
			lines.line(0.0D, 0.0D, 0.0D, x, markerY, z, edge, 1.5F);
		}
	}

	private static void drawRoundedTileFill(VertexConsumer fills, MatrixStack.Entry matrices,
			double x0, double y, double z0, double x1, double z1, double radius, int color) {
		double[][] outline = new double[(OVERLAY_CORNER_SEGMENTS + 1) * 4][2];
		int point = 0;
		double[][] corners = {
				{ x0 + radius, z0 + radius, 180.0D },
				{ x1 - radius, z0 + radius, 270.0D },
				{ x1 - radius, z1 - radius, 0.0D },
				{ x0 + radius, z1 - radius, 90.0D }
		};
		for (double[] corner : corners) {
			for (int segment = 0; segment <= OVERLAY_CORNER_SEGMENTS; segment++) {
				double angle = Math.toRadians(corner[2] + 90.0D * segment / OVERLAY_CORNER_SEGMENTS);
				outline[point][0] = corner[0] + Math.cos(angle) * radius;
				outline[point++][1] = corner[1] + Math.sin(angle) * radius;
			}
		}

		double centerX = (x0 + x1) * 0.5D;
		double centerZ = (z0 + z1) * 0.5D;
		for (int index = 0; index < point; index++) {
			double[] first = outline[index];
			double[] second = outline[(index + 1) % point];
			fills.vertex(matrices, (float) centerX, (float) y, (float) centerZ).color(color);
			fills.vertex(matrices, (float) first[0], (float) y, (float) first[1]).color(color);
			fills.vertex(matrices, (float) second[0], (float) y, (float) second[1]).color(color);
			fills.vertex(matrices, (float) second[0], (float) y, (float) second[1]).color(color);
		}
	}

	private static void drawRoundedTileOutline(OverlayLines lines,
			double x0, double y, double z0, double x1, double z1, double radius,
			boolean north, boolean south, boolean west, boolean east, int color) {
		if (north) {
			lines.line(x0 + radius, y, z0, x1 - radius, y, z0, color, 1.5F);
		}
		if (south) {
			lines.line(x0 + radius, y, z1, x1 - radius, y, z1, color, 1.5F);
		}
		if (west) {
			lines.line(x0, y, z0 + radius, x0, y, z1 - radius, color, 1.5F);
		}
		if (east) {
			lines.line(x1, y, z0 + radius, x1, y, z1 - radius, color, 1.5F);
		}
		if (north && west) {
			drawCorner(lines, x0 + radius, y, z0 + radius, radius, 180.0D, color);
		}
		if (north && east) {
			drawCorner(lines, x1 - radius, y, z0 + radius, radius, 270.0D, color);
		}
		if (south && east) {
			drawCorner(lines, x1 - radius, y, z1 - radius, radius, 0.0D, color);
		}
		if (south && west) {
			drawCorner(lines, x0 + radius, y, z1 - radius, radius, 90.0D, color);
		}
	}

	private static void drawCorner(OverlayLines lines,
			double centerX, double y, double centerZ, double radius, double startAngle, int color) {
		double previousX = centerX + Math.cos(Math.toRadians(startAngle)) * radius;
		double previousZ = centerZ + Math.sin(Math.toRadians(startAngle)) * radius;
		for (int segment = 1; segment <= OVERLAY_CORNER_SEGMENTS; segment++) {
			double angle = Math.toRadians(startAngle + 90.0D * segment / OVERLAY_CORNER_SEGMENTS);
			double nextX = centerX + Math.cos(angle) * radius;
			double nextZ = centerZ + Math.sin(angle) * radius;
			lines.line(previousX, y, previousZ, nextX, y, nextZ, color, 1.5F);
			previousX = nextX;
			previousZ = nextZ;
		}
	}

	private static final class OverlayLines {
		private static final double NEAR_PLANE = 0.05D;

		private final VertexConsumer vertices;
		private final MatrixStack.Entry matrices;
		private final Vector3f forward;
		private final double pixelPerDepth;

		private OverlayLines(VertexConsumer vertices, MatrixStack.Entry matrices,
				Vector3f forward, double pixelPerDepth) {
			this.vertices = vertices;
			this.matrices = matrices;
			this.forward = forward;
			this.pixelPerDepth = pixelPerDepth;
		}

		private void line(double fromX, double fromY, double fromZ,
				double toX, double toY, double toZ, int color, float width) {
			double depthFrom = fromX * forward.x + fromY * forward.y + fromZ * forward.z;
			double depthTo = toX * forward.x + toY * forward.y + toZ * forward.z;
			if (depthFrom < NEAR_PLANE && depthTo < NEAR_PLANE) {
				return;
			}

			if (depthFrom < NEAR_PLANE) {
				double t = (NEAR_PLANE - depthFrom) / (depthTo - depthFrom);
				fromX += (toX - fromX) * t;
				fromY += (toY - fromY) * t;
				fromZ += (toZ - fromZ) * t;
				depthFrom = NEAR_PLANE;
			} else if (depthTo < NEAR_PLANE) {
				double t = (NEAR_PLANE - depthTo) / (depthFrom - depthTo);
				toX += (fromX - toX) * t;
				toY += (fromY - toY) * t;
				toZ += (fromZ - toZ) * t;
				depthTo = NEAR_PLANE;
			}

			double deltaX = toX - fromX;
			double deltaY = toY - fromY;
			double deltaZ = toZ - fromZ;
			double crossX = fromY * deltaZ - fromZ * deltaY;
			double crossY = fromZ * deltaX - fromX * deltaZ;
			double crossZ = fromX * deltaY - fromY * deltaX;
			double length = Math.sqrt(crossX * crossX + crossY * crossY + crossZ * crossZ);
			if (length < 1.0E-9D) {
				return;
			}

			double scale = width * 0.5D * pixelPerDepth / length;
			double fromScale = scale * depthFrom;
			double toScale = scale * depthTo;
			vertex(fromX + crossX * fromScale, fromY + crossY * fromScale,
					fromZ + crossZ * fromScale, color);
			vertex(toX + crossX * toScale, toY + crossY * toScale,
					toZ + crossZ * toScale, color);
			vertex(toX - crossX * toScale, toY - crossY * toScale,
					toZ - crossZ * toScale, color);
			vertex(fromX - crossX * fromScale, fromY - crossY * fromScale,
					fromZ - crossZ * fromScale, color);
		}

		private void vertex(double x, double y, double z, int color) {
			vertices.vertex(matrices, (float) x, (float) y, (float) z).color(color);
		}
	}

	private static float easeOut(float progress) {
		float inverse = 1.0F - progress;
		return 1.0F - inverse * inverse * inverse;
	}

	private static int withAlpha(int color, int alpha) {
		return Math.max(0, Math.min(255, alpha)) << 24 | color & 0x00FFFFFF;
	}

	@Override
	public void onHudRender(DrawContext context, RenderTickCounter tickCounter) {
		notificationToast.render(context, () -> GuiTheme.ACCENT);
	}

	private void scanChunk(WorldChunk chunk, long scannerChunkKey) {
		long chunkKey = SusChunkFinderAnalysis.chunkKey(
				ChunkPos.getPackedX(scannerChunkKey), ChunkPos.getPackedZ(scannerChunkKey));
		ChunkScanResult result = scanChunkData(chunk, client.world, chunkKey, method.getValue());
		ChunkFinding finding = result.finding();
		Boolean previousHasBlocks = chunkHasBlocksInRange.put(chunkKey, finding.hasBlocksInRange());
		if (detectMinedClusters.isEnabled()) {
			geodeScanTicks.put(chunkKey, tickCounter);
			GeodeSlice slice = result.geodeSlice();
			if (slice.lining().isEmpty()) {
				minedClustersDirty |= geodeSlices.remove(chunkKey) != null;
			} else {
				GeodeSlice previousSlice = geodeSlices.put(chunkKey, slice);
				minedClustersDirty |= !slice.equals(previousSlice);
			}
		}
		ChunkFinding previous;
		boolean changed = previousHasBlocks == null || previousHasBlocks != finding.hasBlocksInRange();
		if (finding.hasSignals()) {
			previous = findings.put(chunkKey, finding);
			changed |= !finding.equals(previous);
		} else {
			previous = findings.remove(chunkKey);
			changed |= previous != null;
		}
		if (changed) {
			candidatesDirty = true;
			if (debugEnabled.isEnabled() && finding.hasSignals()) {
				logFinding(finding);
			}
		}
	}

	private ChunkScanResult scanChunkData(WorldChunk chunk, ClientWorld world, long chunkKey,
			SusChunkScanMode method) {
		int[] grown = new int[SusChunkFinderAnalysis.GROWTH_KINDS];
		int ungrownMask = 0;
		int glowCells = 0;
		boolean hasBlocksInRange = false;
		List<BlockPos> geodeLining = new ArrayList<>();
		List<BlockPos> buddingGeodes = new ArrayList<>();
		ChunkSection[] sections = chunk.getSectionArray();
		ChunkPos chunkPos = chunk.getPos();
		BlockPos.Mutable pos = new BlockPos.Mutable();

		for (int sectionIndex = 0; sectionIndex < sections.length; sectionIndex++) {
			ChunkSection section = sections[sectionIndex];
			if (section == null || method == SusChunkScanMode.CLASSIC
					&& (section.isEmpty() || !section.hasAny(SusChunkFinderFeature::isRelevantBlock))) {
				continue;
			}

			int sectionY = chunk.getBottomY() + sectionIndex * 16;
			for (int localY = 0; localY < 16; localY++) {
				int y = sectionY + localY;
				for (int localX = 0; localX < 16; localX++) {
					int x = chunkPos.getStartX() + localX;
					for (int localZ = 0; localZ < 16; localZ++) {
						int z = chunkPos.getStartZ() + localZ;
						BlockState state = section.getBlockState(localX, localY, localZ);
						Block block = state.getBlock();
						if (y >= -16 && y <= 30 && !state.isAir()) {
							hasBlocksInRange = true;
						}
						if (detectMinedClusters.isEnabled() && y <= 47
								&& (block == Blocks.AMETHYST_BLOCK || block == Blocks.BUDDING_AMETHYST)
								&& hasOpenGeodeNeighbour(world, pos.set(x, y, z))) {
							BlockPos geodeBlock = new BlockPos(x, y, z);
							geodeLining.add(geodeBlock);
							if (block == Blocks.BUDDING_AMETHYST) {
								buddingGeodes.add(geodeBlock);
							}
						}
						if (method == SusChunkScanMode.CLASSIC) {
							int kind = growthKind(state);
							if (kind >= 0) {
								int sign = readGrowthSign(world, pos.set(x, y, z), state, kind);
								if (sign > 0) {
									grown[kind]++;
								} else if (sign < 0) {
									ungrownMask |= 1 << kind;
								}
							}
						} else if (y >= ANBS_MIN_Y && y <= ANBS_MAX_Y
								&& (state.isAir() || block == Blocks.AMETHYST_CLUSTER)
								&& ServerLightCache.get().blockLightAt(world, x, y, z) == 0
								&& isAnbsGlowEdge(world, pos, x, y, z)) {
							glowCells++;
						}
					}
				}
			}
		}

		SusChunkFinderAnalysis.GrowthCounts counts;
		if (method == SusChunkScanMode.ANBS_PLUS_SCAN) {
			grown[SusChunkFinderAnalysis.AMETHYST] = glowCells / GLOW_CELLS_PER_POINT;
			counts = growthCounts(grown);
		} else {
			if (clustersEnabled.isEnabled()) {
				HiddenAmethystAnalysis.Reading hidden = HiddenAmethystAnalysis.scan(world, chunk, hiddenSolids());
				darkAmethystVotes += hidden.darkVotes();
				glowAmethystVotes += hidden.glowVotes();
				grown[SusChunkFinderAnalysis.AMETHYST] += hidden.clusters();
				if (hidden.buds() > 0) {
					ungrownMask |= 1 << SusChunkFinderAnalysis.AMETHYST;
				}
			}
			counts = growthCounts(grown);
		}
		ChunkFinding finding = new ChunkFinding(
				chunkKey, counts, ungrownMask, glowCells, hasBlocksInRange);
		return new ChunkScanResult(finding, new GeodeSlice(geodeLining, buddingGeodes));
	}

	private Boolean hiddenSolids() {
		var networkHandler = client.getNetworkHandler();
		String brand = networkHandler == null ? null : networkHandler.getBrand();
		if (brand != null && brand.contains(DONUT_BRAND)) {
			return Boolean.TRUE;
		}
		if (darkAmethystVotes >= 3 && darkAmethystVotes > glowAmethystVotes) {
			return Boolean.TRUE;
		}
		if (glowAmethystVotes >= 3 && glowAmethystVotes > darkAmethystVotes) {
			return Boolean.FALSE;
		}
		return null;
	}

	private static boolean isAnbsGlowEdge(ClientWorld world, BlockPos.Mutable pos, int x, int y, int z) {
		pos.set(x, y, z);
		int brightest = 0;
		boolean litOpening = false;
		for (Direction direction : DIRECTIONS) {
			int nx = x + direction.getOffsetX();
			int ny = y + direction.getOffsetY();
			int nz = z + direction.getOffsetZ();
			int light = ServerLightCache.get().blockLightAt(world, nx, ny, nz);
			if (light < 0) {
				return false;
			}
			if (light > 4) {
				return false;
			}
			brightest = Math.max(brightest, light);
			if (light == 4 && (world.getBlockState(pos).isAir()
					|| world.getBlockState(pos).isOf(Blocks.AMETHYST_CLUSTER))) {
				litOpening = true;
			}
		}
		return brightest == 4 && litOpening;
	}

	private static int readGrowthSign(ClientWorld world, BlockPos.Mutable at, BlockState state, int kind) {
		return switch (kind) {
			case SusChunkFinderAnalysis.AMETHYST -> {
				Block block = state.getBlock();
				if (block == Blocks.AMETHYST_CLUSTER) {
					yield 1;
				}
				Direction facing = state.get(Properties.FACING);
				yield world.getBlockState(at.move(facing.getOpposite())).isOf(Blocks.BUDDING_AMETHYST) ? -1 : 1;
			}
			case SusChunkFinderAnalysis.KELP ->
				state.get(Properties.AGE_25) != 25
						&& world.getBlockState(at.move(Direction.UP)).isOf(Blocks.WATER) ? -1 : 1;
			case SusChunkFinderAnalysis.CAVE_VINES ->
				state.get(Properties.AGE_25) != 25
						&& world.getBlockState(at.move(Direction.DOWN)).isAir() ? -1 : 1;
			case SusChunkFinderAnalysis.VINES -> {
				BlockState below = world.getBlockState(at.move(Direction.DOWN));
				yield below.isOf(Blocks.VINE) ? 0
						: !below.isAir() ? 1 : hangsFromSide(state) ? -1 : 1;
			}
			case SusChunkFinderAnalysis.BAMBOO -> bambooSign(world, at, state);
			case SusChunkFinderAnalysis.COCOA -> state.get(Properties.AGE_2) == 2 ? 1 : -1;
			case SusChunkFinderAnalysis.BEE_NESTS -> state.get(Properties.HONEY_LEVEL) == 5 ? 1 : -1;
			default -> 0;
		};
	}

	private static int bambooSign(ClientWorld world, BlockPos.Mutable at, BlockState state) {
		int x = at.getX();
		int y = at.getY();
		int z = at.getZ();
		BlockState above = world.getBlockState(at.move(Direction.UP));
		if (above.isOf(Blocks.BAMBOO)) {
			return 0;
		}
		if (state.get(Properties.STAGE) == 1) {
			return 1;
		}
		if (above.isAir() && world.getLightLevel(LightType.BLOCK, at) >= 9) {
			int height = 1;
			while (height < 16 && world.getBlockState(at.set(x, y - height, z)).isOf(Blocks.BAMBOO)) {
				height++;
			}
			return height < 16 ? -1 : 0;
		}
		return 0;
	}

	private static boolean hasOpenGeodeNeighbour(ClientWorld world, BlockPos.Mutable pos) {
		int x = pos.getX();
		int y = pos.getY();
		int z = pos.getZ();
		for (Direction direction : DIRECTIONS) {
			BlockState adjacent = world.getBlockState(pos.set(
					x + direction.getOffsetX(), y + direction.getOffsetY(), z + direction.getOffsetZ()));
			if (isOpenGeodeState(adjacent)) {
				return true;
			}
		}
		return false;
	}

	private static boolean isOpenGeodeState(BlockState state) {
		return state.isAir() && !state.isOf(Blocks.VOID_AIR)
				|| state.isOf(Blocks.WATER) || isAmethystBud(state.getBlock())
				|| state.isOf(Blocks.AMETHYST_CLUSTER);
	}

	private Set<Long> computeMinedChunks() {
		boolean unloadedChunks = geodeSlices.keySet().removeIf(key -> !client.world.isChunkLoaded(
				SusChunkFinderAnalysis.chunkX(key), SusChunkFinderAnalysis.chunkZ(key)));
		geodeScanTicks.keySet().removeIf(key -> !client.world.isChunkLoaded(
				SusChunkFinderAnalysis.chunkX(key), SusChunkFinderAnalysis.chunkZ(key)));
		minedClustersDirty |= unloadedChunks;
		if (minedClustersDirty) {
			geodeClusters = clusterGeodes();
			minedClustersDirty = false;
		}

		Set<Long> mined = new HashSet<>();
		for (GeodeCluster cluster : geodeClusters) {
			boolean large = cluster.budding() >= 10 || cluster.budding() == 0 && cluster.lining().size() >= 160;
			if (large && geodeSettled(cluster) && geodeIsUnlit(cluster)) {
				mined.add(cluster.chunkKey());
			}
		}
		return Set.copyOf(mined);
	}

	private List<GeodeCluster> clusterGeodes() {
		Map<GeodeCell, List<BlockPos>> cells = new HashMap<>();
		Set<BlockPos> budding = new HashSet<>();
		for (GeodeSlice slice : geodeSlices.values()) {
			for (BlockPos pos : slice.lining()) {
				GeodeCell cell = new GeodeCell(pos.getX() >> 2, pos.getY() >> 2, pos.getZ() >> 2);
				cells.computeIfAbsent(cell, ignored -> new ArrayList<>()).add(pos);
			}
			budding.addAll(slice.budding());
		}

		List<GeodeCluster> clusters = new ArrayList<>();
		Set<GeodeCell> seen = new HashSet<>();
		ArrayDeque<GeodeCell> frontier = new ArrayDeque<>();
		for (GeodeCell start : cells.keySet()) {
			if (!seen.add(start)) {
				continue;
			}
			List<BlockPos> lining = new ArrayList<>();
			frontier.addLast(start);
			while (!frontier.isEmpty()) {
				GeodeCell cell = frontier.removeFirst();
				lining.addAll(cells.get(cell));
				for (int dx = -1; dx <= 1; dx++) {
					for (int dy = -1; dy <= 1; dy++) {
						for (int dz = -1; dz <= 1; dz++) {
							GeodeCell neighbour = new GeodeCell(cell.x() + dx, cell.y() + dy, cell.z() + dz);
							if (cells.containsKey(neighbour) && seen.add(neighbour)) {
								frontier.addLast(neighbour);
							}
						}
					}
				}
			}
			clusters.add(geodeCluster(lining, budding));
		}
		return List.copyOf(clusters);
	}

	private static GeodeCluster geodeCluster(List<BlockPos> lining, Set<BlockPos> budding) {
		int buddingCount = 0;
		int minX = Integer.MAX_VALUE;
		int minZ = Integer.MAX_VALUE;
		int maxX = Integer.MIN_VALUE;
		int maxZ = Integer.MIN_VALUE;
		long sumX = 0L;
		long sumZ = 0L;
		for (BlockPos pos : lining) {
			if (budding.contains(pos)) {
				buddingCount++;
			}
			minX = Math.min(minX, pos.getX());
			minZ = Math.min(minZ, pos.getZ());
			maxX = Math.max(maxX, pos.getX());
			maxZ = Math.max(maxZ, pos.getZ());
			sumX += pos.getX();
			sumZ += pos.getZ();
		}
		int centerX = (int) Math.floorDiv(sumX, lining.size());
		int centerZ = (int) Math.floorDiv(sumZ, lining.size());
		return new GeodeCluster(List.copyOf(lining), buddingCount, minX, minZ, maxX, maxZ,
				SusChunkFinderAnalysis.chunkKey(centerX >> 4, centerZ >> 4));
	}

	private boolean geodeSettled(GeodeCluster cluster) {
		for (int chunkX = (cluster.minX() - 1) >> 4; chunkX <= (cluster.maxX() + 1) >> 4; chunkX++) {
			for (int chunkZ = (cluster.minZ() - 1) >> 4; chunkZ <= (cluster.maxZ() + 1) >> 4; chunkZ++) {
				long key = SusChunkFinderAnalysis.chunkKey(chunkX, chunkZ);
				Integer scannedAt = geodeScanTicks.get(key);
				if (!client.world.isChunkLoaded(chunkX, chunkZ) || scannedAt == null
						|| tickCounter - scannedAt < 40) {
					return false;
				}
			}
		}
		return true;
	}

	private boolean geodeIsUnlit(GeodeCluster cluster) {
		Map<BlockPos, Integer> lightPeaks = new HashMap<>();
		for (BlockPos pos : cluster.lining()) {
			for (Direction direction : DIRECTIONS) {
				BlockPos adjacent = pos.offset(direction);
				if (isAmethystGrowth(client.world.getBlockState(adjacent))) {
					return false;
				}
				int light = client.world.getLightLevel(LightType.BLOCK, adjacent);
				if (light > 0 && sourceLight(adjacent, light, lightPeaks) != 14) {
					return false;
				}
			}
		}
		return true;
	}

	private int sourceLight(BlockPos start, int light, Map<BlockPos, Integer> peaks) {
		List<BlockPos> path = new ArrayList<>();
		BlockPos at = start;
		int value = light;
		int peak;
		while (true) {
			Integer known = peaks.get(at);
			if (known != null) {
				peak = known;
				break;
			}
			path.add(at);
			Direction uphill = null;
			int brightest = value;
			for (Direction direction : DIRECTIONS) {
				int neighbour = client.world.getLightLevel(LightType.BLOCK, at.offset(direction));
				if (neighbour > brightest) {
					brightest = neighbour;
					uphill = direction;
				}
			}
			if (uphill == null) {
				peak = value;
				break;
			}
			at = at.offset(uphill);
			value = brightest;
		}
		for (BlockPos pos : path) {
			peaks.put(pos, peak);
		}
		return peak;
	}

	private static boolean hangsFromSide(BlockState vine) {
		return vine.get(Properties.NORTH) || vine.get(Properties.EAST)
				|| vine.get(Properties.SOUTH) || vine.get(Properties.WEST);
	}

	private static SusChunkFinderAnalysis.GrowthCounts growthCounts(int[] grown) {
		return new SusChunkFinderAnalysis.GrowthCounts(
				grown[SusChunkFinderAnalysis.AMETHYST],
				grown[SusChunkFinderAnalysis.KELP],
				grown[SusChunkFinderAnalysis.CAVE_VINES],
				grown[SusChunkFinderAnalysis.VINES],
				grown[SusChunkFinderAnalysis.BAMBOO],
				grown[SusChunkFinderAnalysis.COCOA],
				grown[SusChunkFinderAnalysis.BEE_NESTS]);
	}

	private void rebuildCandidates(ChunkPos playerChunk) {
		boolean[] enabledKinds = enabledKinds();
		List<SusChunkFinderAnalysis.ChunkEvidence> evidence = findings.values().stream()
				.map(finding -> new SusChunkFinderAnalysis.ChunkEvidence(
						finding.chunkKey(), finding.growthCounts(), finding.ungrownMask()))
				.toList();
		Map<Long, Integer> scores = SusChunkFinderAnalysis.spreadScores(
				evidence, simulationDistance.getValue(), enabledKinds);
		Map<Long, Integer> amethystScores = SusChunkFinderAnalysis.spreadScoresForKind(
				evidence, simulationDistance.getValue(), enabledKinds, SusChunkFinderAnalysis.AMETHYST);
		Set<Long> eligibleChunks = new HashSet<>();
		for (long key : scores.keySet()) {
			if (client.world.isChunkLoaded(
					SusChunkFinderAnalysis.chunkX(key), SusChunkFinderAnalysis.chunkZ(key))
					&& hasScannedNeighbours(key)) {
				eligibleChunks.add(key);
			}
		}
		Set<Long> peaks = SusChunkFinderAnalysis.peakCandidates(
				scores, sensitivity.getValue(), simulationDistance.getValue(),
				eligibleChunks::contains,
				key -> !chunkHasBlocksInRange.getOrDefault(key, true)
						&& amethystScores.getOrDefault(key, 0) >= 1);
		List<Long> orderedCandidates = peaks.stream()
				.sorted(Comparator.comparingLong(key -> chunkDistanceSquared(key, playerChunk)))
				.toList();

		if (debugEnabled.isEnabled()) {
			LOGGER.info("Scan status: {} scanned chunks, {} evidence chunks, {} eligible chunks, {} flagged chunks",
					chunkScanner.getScannedChunkCount(), findings.size(), eligibleChunks.size(),
					orderedCandidates.size());
		}

		for (long key : orderedCandidates) {
			if (!previousCandidateChunks.contains(key)) {
				announceCandidate(key, scores.getOrDefault(key, 0));
			}
		}
		previousCandidateChunks.clear();
		previousCandidateChunks.addAll(orderedCandidates);
		candidateChunks = orderedCandidates.stream().limit(MAX_RENDERED_CANDIDATE_CHUNKS).toList();
		candidatesDirty = false;
	}

	private boolean[] enabledKinds() {
		boolean classic = method.getValue() == SusChunkScanMode.CLASSIC;
		return new boolean[] {
				clustersEnabled.isEnabled(),
				classic && growthEnabled.isEnabled() && kelpEnabled.isEnabled(),
				classic && growthEnabled.isEnabled() && caveVinesEnabled.isEnabled(),
				classic && growthEnabled.isEnabled() && vinesEnabled.isEnabled(),
				classic && growthEnabled.isEnabled() && bambooEnabled.isEnabled(),
				classic && growthEnabled.isEnabled() && cocoaEnabled.isEnabled(),
				classic && growthEnabled.isEnabled() && beeNestsEnabled.isEnabled()
		};
	}

	private boolean hasScannedNeighbours(long key) {
		int x = SusChunkFinderAnalysis.chunkX(key);
		int z = SusChunkFinderAnalysis.chunkZ(key);
		int neighbours = 0;
		for (int dx = -1; dx <= 1; dx++) {
			for (int dz = -1; dz <= 1; dz++) {
				if ((dx != 0 || dz != 0) && chunkScanner.isChunkScanned(ChunkPos.toLong(x + dx, z + dz))) {
					neighbours++;
				}
			}
		}
		return neighbours >= 3;
	}

	private void announceCandidate(long key, int score) {
		long now = System.currentTimeMillis();
		while (!recentAlertTimes.isEmpty() && now - recentAlertTimes.peekFirst() > 60_000L) {
			recentAlertTimes.removeFirst();
		}
		long lastAlert = alertTimesByChunk.getOrDefault(key, Long.MIN_VALUE);
		if (recentAlertTimes.size() >= MAX_ALERTS_PER_MINUTE
				|| lastAlert != Long.MIN_VALUE && now - lastAlert < ALERT_COOLDOWN_MILLIS) {
			return;
		}

		String mode = notifications.getCurrentOption();
		boolean playSound = soundAlerts.isEnabled();
		if (mode.equals("Off") && !playSound) {
			return;
		}

		int chunkX = SusChunkFinderAnalysis.chunkX(key);
		int chunkZ = SusChunkFinderAnalysis.chunkZ(key);
		String scanName = method.getValue() == SusChunkScanMode.CLASSIC ? "Classic" : "ANBS+";
		String message = String.format("%s Sus Chunk [X %d, Z %d] - score %d",
				scanName, chunkX * 16 + 8, chunkZ * 16 + 8, score);
		if ((mode.equals("Chat") || mode.equals("Both")) && client.player != null) {
			client.player.sendMessage(Text.literal(message), false);
		}
		if ((mode.equals("Toast") || mode.equals("Both")) && client.player != null) {
			notificationToast.show("Sus Chunk Finder", message);
		}
		if (playSound) {
			client.getSoundManager().play(
					net.minecraft.client.sound.PositionedSoundInstance.ui(
							SoundEvents.ENTITY_EXPERIENCE_ORB_PICKUP, 1.5F, 1.0F));
		}
		recentAlertTimes.addLast(now);
		alertTimesByChunk.put(key, now);
	}

	private void logFinding(ChunkFinding finding) {
		LOGGER.info("Scan chunk {}: method={}, score={}, grown={}, glowCells={}, ungrownMask={}",
				chunkCoordinates(finding.chunkKey()), method.getValue(), finding.growthCounts().total(),
				finding.growthCounts(), finding.glowCells(), finding.ungrownMask());
	}

	private int settingsSignature() {
		int flags = (method.getValue() == SusChunkScanMode.CLASSIC ? 1 : 0)
				| (growthEnabled.isEnabled() ? 1 << 1 : 0)
				| (clustersEnabled.isEnabled() ? 1 << 2 : 0)
				| (vinesEnabled.isEnabled() ? 1 << 3 : 0)
				| (caveVinesEnabled.isEnabled() ? 1 << 4 : 0)
				| (kelpEnabled.isEnabled() ? 1 << 5 : 0)
				| (bambooEnabled.isEnabled() ? 1 << 6 : 0)
				| (cocoaEnabled.isEnabled() ? 1 << 7 : 0)
				| (beeNestsEnabled.isEnabled() ? 1 << 8 : 0)
				| (detectMinedClusters.isEnabled() ? 1 << 9 : 0);
		return flags | sensitivity.getValue() << 12 | simulationDistance.getValue() << 18;
	}

	private static boolean isRelevantBlock(BlockState state) {
		return growthKind(state) >= 0 || isAmethystBlock(state.getBlock());
	}

	private static int growthKind(BlockState state) {
		Block block = state.getBlock();
		if (block == Blocks.AMETHYST_CLUSTER || isAmethystBud(block)) {
			return SusChunkFinderAnalysis.AMETHYST;
		}
		if (block == Blocks.KELP) {
			return SusChunkFinderAnalysis.KELP;
		}
		if (block == Blocks.CAVE_VINES) {
			return SusChunkFinderAnalysis.CAVE_VINES;
		}
		if (block == Blocks.VINE) {
			return SusChunkFinderAnalysis.VINES;
		}
		if (block == Blocks.BAMBOO) {
			return SusChunkFinderAnalysis.BAMBOO;
		}
		if (block == Blocks.COCOA) {
			return SusChunkFinderAnalysis.COCOA;
		}
		return block == Blocks.BEE_NEST ? SusChunkFinderAnalysis.BEE_NESTS : -1;
	}

	private static boolean isAmethystBud(Block block) {
		return block == Blocks.SMALL_AMETHYST_BUD
				|| block == Blocks.MEDIUM_AMETHYST_BUD
				|| block == Blocks.LARGE_AMETHYST_BUD;
	}

	private static boolean isAmethystBlock(Block block) {
		return block == Blocks.AMETHYST_BLOCK
				|| block == Blocks.BUDDING_AMETHYST
				|| block == Blocks.AMETHYST_CLUSTER
				|| isAmethystBud(block);
	}

	private static boolean isAmethystGrowth(BlockState state) {
		return state.isOf(Blocks.AMETHYST_CLUSTER) || isAmethystBud(state.getBlock());
	}

	private void clearState() {
		chunkScanner.clearScannedChunks();
		findings.clear();
		chunkHasBlocksInRange.clear();
		geodeSlices.clear();
		geodeScanTicks.clear();
		geodeClusters = List.of();
		minedChunks = Set.of();
		alertTimesByChunk.clear();
		recentAlertTimes.clear();
		previousCandidateChunks.clear();
		overlayProgress.clear();
		pendingOverlayChunks.clear();
		groupedOverlayChunks.clear();
		overlayQueue.clear();
		overlayGroup.clear();
		lastOverlayFrameNanos = 0L;
		pendingOverlaySince = 0L;
		lastOverlayAdded = 0L;
		candidateChunks = List.of();
		candidatesDirty = true;
		cachedSettingsSignature = Integer.MIN_VALUE;
		cachedDebugEnabled = false;
		cachedDetectMined = false;
		cachedScanMode = null;
		tickCounter = 0;
		minedAge = 0;
		minedClustersDirty = true;
		lastCandidateChunkX = Integer.MIN_VALUE;
		lastCandidateChunkZ = Integer.MIN_VALUE;
		darkAmethystVotes = 0;
		glowAmethystVotes = 0;
	}

	private static int shade(int rgb, double scale) {
		int red = (int) Math.round((rgb >>> 16 & 0xFF) * scale);
		int green = (int) Math.round((rgb >>> 8 & 0xFF) * scale);
		int blue = (int) Math.round((rgb & 0xFF) * scale);
		return red << 16 | green << 8 | blue;
	}

	private static String chunkCoordinates(long key) {
		return SusChunkFinderAnalysis.chunkX(key) + "," + SusChunkFinderAnalysis.chunkZ(key);
	}

	private static long chunkDistanceSquared(long key, ChunkPos center) {
		long deltaX = (long) SusChunkFinderAnalysis.chunkX(key) - center.x;
		long deltaZ = (long) SusChunkFinderAnalysis.chunkZ(key) - center.z;
		return deltaX * deltaX + deltaZ * deltaZ;
	}

	private record ChunkFinding(long chunkKey, SusChunkFinderAnalysis.GrowthCounts growthCounts,
			int ungrownMask, int glowCells, boolean hasBlocksInRange) {
		private boolean hasSignals() {
			return growthCounts.total() > 0 || ungrownMask != 0 || glowCells > 0;
		}
	}

	private record ChunkScanResult(ChunkFinding finding, GeodeSlice geodeSlice) {
	}

	private record GeodeSlice(List<BlockPos> lining, List<BlockPos> budding) {
		private GeodeSlice {
			lining = List.copyOf(lining);
			budding = List.copyOf(budding);
		}
	}

	private record GeodeCluster(List<BlockPos> lining, int budding, int minX, int minZ,
			int maxX, int maxZ, long chunkKey) {
	}

	private record GeodeCell(int x, int y, int z) {
	}
}
