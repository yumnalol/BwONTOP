package com.birowo.client.features.render;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderContext;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.math.Box;
import net.minecraft.world.LightType;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.WorldChunk;

import com.birowo.client.core.config.ConfigValue;
import com.birowo.client.core.config.ConfigValues;
import com.birowo.client.core.feature.Feature;
import com.birowo.client.core.feature.FeatureCategory;
import com.birowo.client.platform.render.ShapeRenderer;
import com.birowo.client.platform.render.WorldLayers;
import com.birowo.client.platform.render.WorldRenderable;
import com.birowo.client.platform.world.BlockChanges;

public final class AmethystBypassFeature extends Feature implements WorldRenderable {
	private static final Logger LOGGER = LoggerFactory.getLogger("BirowoClient/AmethystBypass");
	private static final int MAX_GLOW_MARKS = 200;
	private static final int FULL_REFRESH_TICKS = 600;
	private static final long SCAN_BUDGET_NANOS = 2_000_000L;
	private static final int COLOR = 0xFFC8F0FF;
	private static final int FILL_COLOR = 0x5236C8F5;
	private static final Direction[] DIRECTIONS = Direction.values();
	private static volatile AmethystBypassFeature active;

	private final ConfigValue<Method> method = setting(ConfigValues.ofEnum("method", Method.BYPASS));
	private final ConfigValue<Integer> minCells = setting(ConfigValues.ofInt("min_cells", 12, 1, 100));
	private final ConfigValue<Boolean> tracer = setting(ConfigValues.ofBoolean("tracer", false));
	private final MinecraftClient client = MinecraftClient.getInstance();
	private final ArrayDeque<Long> queue = new ArrayDeque<>();
	private final Set<Long> queued = new HashSet<>();
	private final Set<Long> bypassScanned = new HashSet<>();
	private final Map<Long, BlockPos> bypassMarkers = new HashMap<>();
	private final Set<Long> lightScanned = new HashSet<>();
	private final Map<Long, long[]> chunkHits = new HashMap<>();
	private final Set<Long> hitsSet = new HashSet<>();
	private volatile long[] hits = new long[0];
	private ClientWorld lastWorld;
	private BlockChanges.Subscription blockChangeSubscription;
	private Method lastMethod;
	private int tick;
	private int sinceRefresh;

	public AmethystBypassFeature() {
		super("amethyst-bypass", "Amethyst Bypass",
				"Highlights amethyst geodes and light leaks from loaded chunks.", FeatureCategory.RENDER);
		method.format(Method::label);
		minCells.visibleWhen(() -> method.value() == Method.ANBS_PLUS_SCAN);
	}

	public static void onChunkUnloaded(int chunkX, int chunkZ) {
		AmethystBypassFeature feature = active;
		if (feature != null) {
			long key = ChunkPos.toLong(chunkX, chunkZ);
			feature.bypassScanned.remove(key);
			feature.bypassMarkers.remove(key);
			feature.lightScanned.remove(key);
			feature.chunkHits.remove(key);
			feature.queue.remove(key);
			feature.queued.remove(key);
			if (feature.method.value() == Method.BYPASS) {
				feature.hits = feature.bypassMarkers.values().stream().mapToLong(BlockPos::asLong).toArray();
			} else {
				feature.rebuildHits();
			}
		}
	}

	@Override
	protected void onEnable() {
		active = this;
		lastWorld = client.world;
		lastMethod = method.value();
		blockChangeSubscription = BlockChanges.listen(this::onBlockChanged);
		restart();
	}

	@Override
	protected void onDisable() {
		if (active == this) {
			active = null;
		}
		if (blockChangeSubscription != null) {
			blockChangeSubscription.close();
			blockChangeSubscription = null;
		}
		restart();
		lastWorld = null;
	}

	public static void onChunkPacket(int chunkX, int chunkZ) {
		AmethystBypassFeature feature = active;
		if (feature != null) {
			feature.onChunkChanged(chunkX, chunkZ);
		}
	}

	public static void onLightPacket(int chunkX, int chunkZ) {
		AmethystBypassFeature feature = active;
		if (feature != null && feature.method.value() != Method.BYPASS) {
			feature.dirtyAround(chunkX, chunkZ);
		}
	}

	@Override
	public void onTick() {
		ClientWorld world = client.world;
		if (world != lastWorld) {
			restart();
			lastWorld = world;
		}
		if (world == null || client.player == null) {
			return;
		}
		if (method.value() != lastMethod) {
			restart();
			lastMethod = method.value();
		}

		ChunkPos center = client.player.getChunkPos();
		int radius = client.options.getViewDistance().getValue();
		pruneFar(world, center, radius);
		if (++tick >= 20) {
			tick = 0;
			if (method.value() != Method.BYPASS && ++sinceRefresh >= FULL_REFRESH_TICKS) {
				sinceRefresh = 0;
				lightScanned.clear();
			}
			queueLoadedChunks(world, center, radius);
		}

		long started = System.nanoTime();
		long deadline = started + SCAN_BUDGET_NANOS;
		boolean hitsChanged = false;
		while (!queue.isEmpty() && System.nanoTime() < deadline) {
			long key = queue.removeFirst();
			queued.remove(key);
			int chunkX = ChunkPos.getPackedX(key);
			int chunkZ = ChunkPos.getPackedZ(key);
			WorldChunk chunk = world.getChunkManager().getWorldChunk(chunkX, chunkZ);
			if (chunk == null) {
				continue;
			}
			try {
				if (method.value() == Method.BYPASS) {
					BlockPos marker = findPaletteMarker(chunk);
					if (marker != null) {
						bypassMarkers.put(key, marker);
					} else {
						bypassMarkers.remove(key);
					}
					bypassScanned.add(key);
					hitsChanged = true;
				} else {
					if (method.value() == Method.ANBS_PLUS_SCAN
							&& !ServerLightCache.get().hasBlockLightData(world, chunkX, chunkZ)) {
						continue;
					}
					long[] current = scanLight(chunk, world, method.value(), minCells.value());
					long[] previous = chunkHits.get(key);
					if (previous != null && current.length < previous.length) {
						lightScanned.add(key);
						continue;
					}
					if (current.length == 0) {
						hitsChanged |= chunkHits.remove(key) != null;
					} else if (previous == null || !Arrays.equals(previous, current)) {
						chunkHits.put(key, current);
						hitsChanged = true;
					}
					lightScanned.add(key);
				}
			} catch (RuntimeException exception) {
				LOGGER.error("Failed to scan amethyst in chunk {},{}", chunkX, chunkZ, exception);
			}
		}

		if (method.value() == Method.BYPASS) {
			if (queue.isEmpty()) {
				hits = bypassMarkers.values().stream().mapToLong(BlockPos::asLong).toArray();
			}
		} else if (hitsChanged) {
			rebuildHits();
		}
	}

	@Override
	public void onWorldRender(WorldRenderContext context) {
		long[] current = hits;
		if (client.world == null || current.length == 0) {
			return;
		}
		Vec3d camera = client.gameRenderer.getCamera().getCameraPos();
		MatrixStack.Entry matrices = context.matrices().peek();
		VertexConsumer fills = context.consumers().getBuffer(WorldLayers.filledBoxNoDepth());
		VertexConsumer lines = context.consumers().getBuffer(WorldLayers.linesNoDepth());
		for (long packed : current) {
			BlockPos pos = BlockPos.fromLong(packed);
			if (!client.world.isChunkLoaded(pos.getX() >> 4, pos.getZ() >> 4)) {
				continue;
			}
			Box box = new Box(pos);
			ShapeRenderer.drawBoxFill(fills, matrices,
					box.minX - camera.x, box.minY - camera.y, box.minZ - camera.z,
					box.maxX - camera.x, box.maxY - camera.y, box.maxZ - camera.z,
					FILL_COLOR, FILL_COLOR);
			ShapeRenderer.drawBoxEdges(lines, matrices,
					box.minX - camera.x, box.minY - camera.y, box.minZ - camera.z,
					box.maxX - camera.x, box.maxY - camera.y, box.maxZ - camera.z, COLOR, 1.5F);
			if (tracer.value()) {
				ShapeRenderer.drawSegment(lines, matrices,
						0.0D, 0.0D, 0.0D,
						pos.getX() + 0.5D - camera.x, pos.getY() + 0.5D - camera.y,
						pos.getZ() + 0.5D - camera.z, COLOR, 1.0F);
			}
		}
	}

	private void onBlockChanged(BlockPos pos, BlockState state) {
		ServerLightCache.get().invalidateBlock(pos);
		int chunkX = pos.getX() >> 4;
		int chunkZ = pos.getZ() >> 4;
		if (method.value() == Method.BYPASS) {
			dirtyBypassChunk(chunkX, chunkZ);
		} else {
			dirtyAround(chunkX, chunkZ);
		}
	}

	private void onChunkChanged(int chunkX, int chunkZ) {
		if (method.value() == Method.BYPASS) {
			dirtyBypassChunk(chunkX, chunkZ);
		} else {
			dirtyAround(chunkX, chunkZ);
		}
	}

	private void dirtyBypassChunk(int chunkX, int chunkZ) {
		long key = ChunkPos.toLong(chunkX, chunkZ);
		bypassScanned.remove(key);
		bypassMarkers.remove(key);
		enqueueIfLoaded(key);
	}

	private void dirtyAround(int chunkX, int chunkZ) {
		for (int dx = -1; dx <= 1; dx++) {
			for (int dz = -1; dz <= 1; dz++) {
				long key = ChunkPos.toLong(chunkX + dx, chunkZ + dz);
				lightScanned.remove(key);
				enqueueIfLoaded(key);
			}
		}
	}

	private void enqueueIfLoaded(long key) {
		if (client.world != null && client.world.isChunkLoaded(
				ChunkPos.getPackedX(key), ChunkPos.getPackedZ(key)) && queued.add(key)) {
			queue.addLast(key);
		}
	}

	private void queueLoadedChunks(ClientWorld world, ChunkPos center, int radius) {
		for (int chunkX = center.x - radius; chunkX <= center.x + radius; chunkX++) {
			for (int chunkZ = center.z - radius; chunkZ <= center.z + radius; chunkZ++) {
				long key = ChunkPos.toLong(chunkX, chunkZ);
				boolean scanned = method.value() == Method.BYPASS
						? bypassScanned.contains(key)
						: lightScanned.contains(key);
				if (!scanned && world.isChunkLoaded(chunkX, chunkZ) && queued.add(key)) {
					queue.addLast(key);
				}
			}
		}
	}

	private void pruneFar(ClientWorld world, ChunkPos center, int radius) {
		int reach = radius + 2;
		bypassScanned.removeIf(key -> !inRange(key, center, reach)
				|| !world.isChunkLoaded(ChunkPos.getPackedX(key), ChunkPos.getPackedZ(key)));
		bypassMarkers.keySet().removeIf(key -> !bypassScanned.contains(key));
		lightScanned.removeIf(key -> !inRange(key, center, reach));
		chunkHits.keySet().removeIf(key -> !inRange(key, center, reach)
				|| !world.isChunkLoaded(ChunkPos.getPackedX(key), ChunkPos.getPackedZ(key)));
		queue.removeIf(key -> !inRange(key, center, reach)
				|| !world.isChunkLoaded(ChunkPos.getPackedX(key), ChunkPos.getPackedZ(key)));
		queued.removeIf(key -> !inRange(key, center, reach)
				|| !world.isChunkLoaded(ChunkPos.getPackedX(key), ChunkPos.getPackedZ(key)));
	}

	private static boolean inRange(long key, ChunkPos center, int radius) {
		return Math.abs(ChunkPos.getPackedX(key) - center.x) <= radius
				&& Math.abs(ChunkPos.getPackedZ(key) - center.z) <= radius;
	}

	private static BlockPos findPaletteMarker(WorldChunk chunk) {
		ChunkSection[] sections = chunk.getSectionArray();
		ChunkPos chunkPos = chunk.getPos();
		for (int sectionIndex = 0; sectionIndex < sections.length; sectionIndex++) {
			ChunkSection section = sections[sectionIndex];
			if (section == null || !section.hasAny(AmethystBypassFeature::isBud)) {
				continue;
			}
			int baseY = chunk.getBottomY() + sectionIndex * 16;
			BlockPos marker = pickMarker(chunk, section, baseY, chunkPos);
			return marker != null ? marker
					: new BlockPos(chunkPos.getStartX() + 8, baseY + 8, chunkPos.getStartZ() + 8);
		}
		return null;
	}

	private static BlockPos pickMarker(WorldChunk chunk, ChunkSection section, int baseY, ChunkPos chunkPos) {
		BlockPos.Mutable neighbour = new BlockPos.Mutable();
		BlockPos best = null;
		int bestScore = Integer.MAX_VALUE;
		for (int y = 0; y < 16; y++) {
			int worldY = baseY + y;
			for (int z = 0; z < 16; z++) {
				for (int x = 0; x < 16; x++) {
					if (!section.getBlockState(x, y, z).isAir()) {
						continue;
					}
					int worldX = chunkPos.getStartX() + x;
					int worldZ = chunkPos.getStartZ() + z;
					boolean touchesGeode = false;
					for (Direction direction : DIRECTIONS) {
						int nx = worldX + direction.getOffsetX();
						int nz = worldZ + direction.getOffsetZ();
						if ((nx >> 4) == chunkPos.x && (nz >> 4) == chunkPos.z) {
							neighbour.set(nx, worldY + direction.getOffsetY(), nz);
							if (isLining(chunk.getBlockState(neighbour))) {
								touchesGeode = true;
								break;
							}
						}
					}
					if (touchesGeode) {
						int score = scatter(worldX, worldY, worldZ);
						if (score < bestScore) {
							bestScore = score;
							best = new BlockPos(worldX, worldY, worldZ);
						}
					}
				}
			}
		}
		return best;
	}

	private static long[] scanLight(WorldChunk chunk, ClientWorld world, Method method, int minCells) {
		Set<Long> found = new HashSet<>();
		if (method == Method.ANBS_PLUS_SCAN) {
			collectGlow(chunk, world, found, minCells);
		} else {
			collectLightSources(chunk, world, found);
		}
		return found.stream().mapToLong(Long::longValue).sorted().toArray();
	}

	private static void collectGlow(WorldChunk chunk, ClientWorld world, Set<Long> out, int minCells) {
		List<Long> candidates = new ArrayList<>();
		int total = 0;
		ChunkPos chunkPos = chunk.getPos();
		ChunkSection[] sections = chunk.getSectionArray();
		BlockPos.Mutable pos = new BlockPos.Mutable();
		for (int sectionIndex = 0; sectionIndex < sections.length; sectionIndex++) {
			ChunkSection section = sections[sectionIndex];
			if (section == null) {
				continue;
			}
			int sectionY = chunk.getBottomY() + sectionIndex * 16;
			int fromY = Math.max(-58, sectionY);
			int toY = Math.min(30, sectionY + 15);
			if (fromY > toY) {
				continue;
			}
			for (int y = fromY; y <= toY; y++) {
				for (int z = 0; z < 16; z++) {
					for (int x = 0; x < 16; x++) {
						BlockState state = section.getBlockState(x, y & 15, z);
						if (!isOpen(state)) {
							continue;
						}
						int wx = chunkPos.getStartX() + x;
						int wz = chunkPos.getStartZ() + z;
						if (ServerLightCache.get().blockLightAt(world, wx, y, wz) == 0
								&& isGlowEdge(world, pos, wx, y, wz)) {
							total++;
							if (candidates.size() < MAX_GLOW_MARKS) {
								candidates.add(BlockPos.asLong(wx, y, wz));
							}
						}
					}
				}
			}
		}
		if (total >= minCells) {
			out.addAll(candidates);
		}
	}

	private static boolean isGlowEdge(ClientWorld world, BlockPos.Mutable pos, int x, int y, int z) {
		int brightest = 0;
		boolean litOpening = false;
		for (Direction direction : DIRECTIONS) {
			int nx = x + direction.getOffsetX();
			int ny = y + direction.getOffsetY();
			int nz = z + direction.getOffsetZ();
			int light = ServerLightCache.get().blockLightAt(world, nx, ny, nz);
			if (light < 0 || light > 4) {
				return false;
			}
			brightest = Math.max(brightest, light);
			if (light == 4 && isOpen(world.getBlockState(pos.set(nx, ny, nz)))) {
				litOpening = true;
			}
		}
		return brightest == 4 && litOpening;
	}

	private static void collectLightSources(WorldChunk chunk, ClientWorld world, Set<Long> out) {
		ChunkPos chunkPos = chunk.getPos();
		ChunkSection[] sections = chunk.getSectionArray();
		BlockPos.Mutable pos = new BlockPos.Mutable();
		for (int sectionIndex = 0; sectionIndex < sections.length; sectionIndex++) {
			ChunkSection section = sections[sectionIndex];
			if (section == null || section.isEmpty() || !section.hasAny(AmethystBypassFeature::isLining)) {
				continue;
			}
			int baseY = chunk.getBottomY() + sectionIndex * 16;
			for (int y = 0; y < 16; y++) {
				for (int z = 0; z < 16; z++) {
					for (int x = 0; x < 16; x++) {
						BlockState state = section.getBlockState(x, y, z);
						if (state.getLuminance() > 0) {
							continue;
						}
						pos.set(chunkPos.getStartX() + x, baseY + y, chunkPos.getStartZ() + z);
						int light = world.getLightLevel(LightType.BLOCK, pos);
						int brightest = brightestNeighbour(world, pos);
						if (light == 0) {
							if ((brightest == 3 || brightest == 4) && isOpen(state)
									&& touchesLining(world, pos) && litOpening(world, pos, brightest)) {
								out.add(pos.asLong());
							}
						} else if (growthLight(light) && brightest < light
								&& touchesLining(world, pos)
								&& (light != 4 || !besideDarkOpening(world, pos))) {
							out.add(pos.asLong());
						}
					}
				}
			}
		}
	}

	private static int brightestNeighbour(ClientWorld world, BlockPos pos) {
		int brightest = 0;
		for (Direction direction : DIRECTIONS) {
			brightest = Math.max(brightest,
					world.getLightLevel(LightType.BLOCK, pos.offset(direction)));
		}
		return brightest;
	}

	private static boolean litOpening(ClientWorld world, BlockPos pos, int light) {
		for (Direction direction : DIRECTIONS) {
			BlockPos adjacent = pos.offset(direction);
			if (world.getLightLevel(LightType.BLOCK, adjacent) == light && isOpen(world.getBlockState(adjacent))) {
				return true;
			}
		}
		return false;
	}

	private static boolean besideDarkOpening(ClientWorld world, BlockPos pos) {
		for (Direction direction : DIRECTIONS) {
			BlockPos adjacent = pos.offset(direction);
			if (world.getLightLevel(LightType.BLOCK, adjacent) == 0
					&& isOpen(world.getBlockState(adjacent))
					&& !world.getBlockState(adjacent).isOf(Blocks.VOID_AIR)) {
				return true;
			}
		}
		return false;
	}

	private static boolean touchesLining(ClientWorld world, BlockPos pos) {
		for (Direction direction : DIRECTIONS) {
			if (isLining(world.getBlockState(pos.offset(direction)))) {
				return true;
			}
		}
		return false;
	}

	private static boolean isLining(BlockState state) {
		return state.isOf(Blocks.AMETHYST_BLOCK) || state.isOf(Blocks.BUDDING_AMETHYST);
	}

	private static boolean isOpen(BlockState state) {
		return state.isAir() || state.isOf(Blocks.AMETHYST_CLUSTER) || state.isOf(Blocks.WATER);
	}

	private static boolean isBud(BlockState state) {
		Block block = state.getBlock();
		return block == Blocks.SMALL_AMETHYST_BUD
				|| block == Blocks.MEDIUM_AMETHYST_BUD
				|| block == Blocks.LARGE_AMETHYST_BUD;
	}

	private static boolean growthLight(int light) {
		return light == 1 || light == 2 || light == 4 || light == 5;
	}

	private static int scatter(int x, int y, int z) {
		long hash = x * -7046029254386353131L ^ y * -4417276706812531889L ^ z * 1609587929392839161L;
		hash ^= hash >>> 29;
		hash *= -4658895280553007687L;
		hash ^= hash >>> 32;
		return (int) Math.floorMod(hash, 100L);
	}

	private void rebuildHits() {
		hitsSet.clear();
		for (long[] chunkMarks : chunkHits.values()) {
			for (long marker : chunkMarks) {
				hitsSet.add(marker);
			}
		}
		hits = hitsSet.stream().mapToLong(Long::longValue).toArray();
	}

	private void restart() {
		queue.clear();
		queued.clear();
		bypassScanned.clear();
		bypassMarkers.clear();
		lightScanned.clear();
		chunkHits.clear();
		hitsSet.clear();
		hits = new long[0];
		tick = 0;
		sinceRefresh = 0;
	}

	private enum Method {
		BYPASS("Bypass"), LIGHT("Light"), ANBS_PLUS_SCAN("ANBS+ Scan");

		private final String label;

		Method(String label) {
			this.label = label;
		}

		private String label() {
			return label;
		}
	}
}
