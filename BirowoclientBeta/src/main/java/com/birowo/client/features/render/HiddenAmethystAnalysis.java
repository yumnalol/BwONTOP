package com.birowo.client.features.render;

import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.WorldChunk;

final class HiddenAmethystAnalysis {
	private static final int TOP_SECTION = 2;
	private static final int UNKNOWN_BLOCKER = 15;
	private static final Direction[] DIRECTIONS = Direction.values();

	private HiddenAmethystAnalysis() {
	}

	static Reading scan(ClientWorld world, WorldChunk chunk, Boolean hiddenSolids) {
		int minSection = chunk.getBottomY() >> 4;
		int topSection = Math.min(TOP_SECTION, (world.getBottomY() + world.getHeight() - 1) >> 4);
		if (topSection < minSection) {
			return Reading.NONE;
		}

		boolean[] own = geodeSections(chunk, minSection, topSection);
		boolean found = false;
		for (boolean section : own) {
			found |= section;
		}
		if (!found) {
			return Reading.NONE;
		}

		return new Scan(world, chunk, hiddenSolids).run(own, minSection, topSection);
	}

	private static boolean[] geodeSections(WorldChunk chunk, int minSection, int topSection) {
		boolean[] sections = new boolean[topSection - minSection + 1];
		if (chunk == null) {
			return sections;
		}

		ChunkSection[] chunkSections = chunk.getSectionArray();
		for (int sectionY = minSection; sectionY <= topSection; sectionY++) {
			int index = sectionY - (chunk.getBottomY() >> 4);
			if (index >= 0 && index < chunkSections.length) {
				ChunkSection section = chunkSections[index];
				sections[sectionY - minSection] = section != null
						&& !section.isEmpty() && section.hasAny(HiddenAmethystAnalysis::isAmethyst);
			}
		}
		return sections;
	}

	private static boolean isLining(BlockState state) {
		return state.isOf(Blocks.AMETHYST_BLOCK) || state.isOf(Blocks.BUDDING_AMETHYST);
	}

	private static boolean isCrystal(BlockState state) {
		return state.isOf(Blocks.SMALL_AMETHYST_BUD)
				|| state.isOf(Blocks.MEDIUM_AMETHYST_BUD)
				|| state.isOf(Blocks.LARGE_AMETHYST_BUD)
				|| state.isOf(Blocks.AMETHYST_CLUSTER);
	}

	private static boolean isAmethyst(BlockState state) {
		return isLining(state) || isCrystal(state);
	}

	private static boolean isOpen(BlockState state) {
		return state.isAir() && !state.isOf(Blocks.VOID_AIR) || state.isOf(Blocks.WATER);
	}

	private static boolean isGrowthLight(int light) {
		return light == 1 || light == 2 || light == 4 || light == 5;
	}

	record Reading(int buds, int clusters, int darkVotes, int glowVotes) {
		private static final Reading NONE = new Reading(0, 0, 0, 0);
	}

	private static final class Scan {
		private final WorldChunk[] chunks = new WorldChunk[9];
		private final ServerLightCache.BlockLightColumn[] lightColumns = new ServerLightCache.BlockLightColumn[9];
		private final int chunkX;
		private final int chunkZ;
		private final ClientWorld world;
		private final boolean solidsPass;
		private final boolean solidRing;
		private final java.util.Map<Long, Boolean> darkClusters = new java.util.HashMap<>();

		private Scan(ClientWorld world, WorldChunk chunk, Boolean hiddenSolids) {
			this.world = world;
			chunkX = chunk.getPos().x;
			chunkZ = chunk.getPos().z;
			solidsPass = Boolean.TRUE.equals(hiddenSolids);
			solidRing = !Boolean.FALSE.equals(hiddenSolids);

			for (int dx = -1; dx <= 1; dx++) {
				for (int dz = -1; dz <= 1; dz++) {
					int slot = slot(dx, dz);
					chunks[slot] = dx == 0 && dz == 0 ? chunk
							: world.getChunkManager().getWorldChunk(chunkX + dx, chunkZ + dz);
					lightColumns[slot] = ServerLightCache.get().snapshotBlockLight(
							world, chunkX + dx, chunkZ + dz);
				}
			}
		}

		private Reading run(boolean[] own, int minSection, int topSection) {
			boolean[][] sides = {
					geodeSections(chunks[slot(1, 0)], minSection, topSection),
					geodeSections(chunks[slot(-1, 0)], minSection, topSection),
					geodeSections(chunks[slot(0, 1)], minSection, topSection),
					geodeSections(chunks[slot(0, -1)], minSection, topSection)
			};
			int buds = 0;
			int clusters = 0;
			int darkVotes = 0;
			int glowVotes = 0;
			int minX = chunkX << 4;
			int minZ = chunkZ << 4;

			for (int sectionY = minSection; sectionY <= topSection; sectionY++) {
				int sectionIndex = sectionY - minSection;
				boolean near = own[sectionIndex]
						|| sectionIndex > 0 && own[sectionIndex - 1]
						|| sectionIndex + 1 < own.length && own[sectionIndex + 1];
				for (boolean[] side : sides) {
					near |= side[sectionIndex];
				}
				if (!near) {
					continue;
				}

				int baseY = sectionY << 4;
				for (int y = baseY; y < baseY + 16; y++) {
					for (int z = minZ; z < minZ + 16; z++) {
						for (int x = minX; x < minX + 16; x++) {
							BlockState state = state(x, y, z);
							if (isCrystal(state)) {
								continue;
							}
							int value = light(x, y, z);
							if (value == 0) {
								if (brightestStored(x, y, z) >= 2 && darkCandidate(x, y, z, state)) {
									if (darkNextToGlow(x, y, z, state)) {
										darkVotes++;
									}
									if (darkCluster(x, y, z)) {
										clusters++;
									}
								}
							} else if (value >= 0 && passesLight(x, y, z, state, value)
									&& touchesLining(x, y, z) && value >= brightestAround(x, y, z)
									&& (value != 4 || !besideDarkCluster(x, y, z)
											&& (!solidRing || !besideDarkSolid(x, y, z)))
									&& isGrowthLight(value) && fadesEvenly(x, y, z, value)) {
								if (value == 5) {
									glowVotes++;
									clusters++;
								} else {
									buds++;
								}
							}
						}
					}
				}
			}
			return new Reading(buds, clusters, darkVotes, glowVotes);
		}

		private BlockState state(int x, int y, int z) {
			if (y < world.getBottomY() || y >= world.getBottomY() + world.getHeight()) {
				return Blocks.VOID_AIR.getDefaultState();
			}
			int dx = (x >> 4) - chunkX;
			int dz = (z >> 4) - chunkZ;
			if (dx < -1 || dx > 1 || dz < -1 || dz > 1) {
				return world.getBlockState(new BlockPos(x, y, z));
			}
			WorldChunk column = chunks[slot(dx, dz)];
			if (column == null) {
				return Blocks.VOID_AIR.getDefaultState();
			}
			int sectionIndex = (y >> 4) - (column.getBottomY() >> 4);
			ChunkSection[] sections = column.getSectionArray();
			if (sectionIndex < 0 || sectionIndex >= sections.length || sections[sectionIndex] == null) {
				return Blocks.VOID_AIR.getDefaultState();
			}
			return sections[sectionIndex].getBlockState(x & 15, y & 15, z & 15);
		}

		private int light(int x, int y, int z) {
			int dx = (x >> 4) - chunkX;
			int dz = (z >> 4) - chunkZ;
			if (dx < -1 || dx > 1 || dz < -1 || dz > 1) {
				return -1;
			}
			ServerLightCache.BlockLightColumn column = lightColumns[slot(dx, dz)];
			return column == null ? -1 : column.blockLightAt(x, y, z);
		}

		private boolean touchesLining(int x, int y, int z) {
			for (Direction direction : DIRECTIONS) {
				if (isLining(state(x + direction.getOffsetX(), y + direction.getOffsetY(),
						z + direction.getOffsetZ()))) {
					return true;
				}
			}
			return false;
		}

		private boolean hiddenSolid(int x, int y, int z, BlockState state) {
			return !state.isOf(Blocks.VOID_AIR) && !isOpen(state) && !isAmethyst(state)
					&& state.getLuminance() == 0 && touchesLining(x, y, z);
		}

		private boolean solidPasses(int x, int y, int z, BlockState state) {
			return solidsPass && hiddenSolid(x, y, z, state);
		}

		private boolean passesLight(int x, int y, int z, BlockState state, int value) {
			return isOpen(state) || value > 0 && solidPasses(x, y, z, state);
		}

		private boolean passesLight(int x, int y, int z) {
			BlockState state = state(x, y, z);
			return isOpen(state) || solidPasses(x, y, z, state) && light(x, y, z) > 0;
		}

		private boolean darkCandidate(int x, int y, int z, BlockState state) {
			return (isOpen(state) || solidPasses(x, y, z, state)) && touchesLining(x, y, z);
		}

		private boolean darkNextToGlow(int x, int y, int z, BlockState state) {
			if (!isOpen(state) || light(x, y, z) != 0) {
				return false;
			}
			for (Direction direction : DIRECTIONS) {
				int nx = x + direction.getOffsetX();
				int ny = y + direction.getOffsetY();
				int nz = z + direction.getOffsetZ();
				if (passesLight(nx, ny, nz) && light(nx, ny, nz) >= 2) {
					return true;
				}
			}
			return false;
		}

		private boolean countsAsNeighbour(int x, int y, int z) {
			BlockState state = state(x, y, z);
			return passesLight(x, y, z) && !darkNextToGlow(x, y, z, state);
		}

		private boolean darkCluster(int x, int y, int z) {
			long key = BlockPos.asLong(x, y, z);
			Boolean cached = darkClusters.get(key);
			if (cached != null) {
				return cached;
			}
			BlockState state = state(x, y, z);
			boolean cluster = false;
			if (light(x, y, z) == 0 && darkCandidate(x, y, z, state)) {
				int strong = 0;
				boolean weak = false;
				for (Direction direction : DIRECTIONS) {
					int nx = x + direction.getOffsetX();
					int ny = y + direction.getOffsetY();
					int nz = z + direction.getOffsetZ();
					if (countsAsNeighbour(nx, ny, nz)) {
						int value = light(nx, ny, nz);
						if (value >= 0) {
							if (value >= 4) {
								strong++;
							} else {
								weak = true;
							}
						}
					}
				}
				cluster = !weak && strong >= (isOpen(state) ? 1 : 2);
			}
			darkClusters.put(key, cluster);
			return cluster;
		}

		private boolean besideDarkCluster(int x, int y, int z) {
			for (Direction direction : DIRECTIONS) {
				if (darkCluster(x + direction.getOffsetX(), y + direction.getOffsetY(),
						z + direction.getOffsetZ())) {
					return true;
				}
			}
			return false;
		}

		private boolean besideDarkSolid(int x, int y, int z) {
			for (Direction direction : DIRECTIONS) {
				int nx = x + direction.getOffsetX();
				int ny = y + direction.getOffsetY();
				int nz = z + direction.getOffsetZ();
				if (light(nx, ny, nz) == 0 && hiddenSolid(nx, ny, nz, state(nx, ny, nz))) {
					return true;
				}
			}
			return false;
		}

		private int seenLight(int x, int y, int z) {
			int value = light(x, y, z);
			if (value >= 0) {
				return value;
			}
			BlockState state = state(x, y, z);
			boolean blocks = !state.isOf(Blocks.VOID_AIR) && !isOpen(state)
					&& !solidPasses(x, y, z, state) && state.getLuminance() == 0;
			return blocks ? 0 : UNKNOWN_BLOCKER;
		}

		private int brightestStored(int x, int y, int z) {
			int best = -1;
			for (Direction direction : DIRECTIONS) {
				best = Math.max(best, light(x + direction.getOffsetX(), y + direction.getOffsetY(),
						z + direction.getOffsetZ()));
			}
			return best;
		}

		private int brightestAround(int x, int y, int z) {
			int best = 0;
			for (Direction direction : DIRECTIONS) {
				best = Math.max(best, seenLight(x + direction.getOffsetX(), y + direction.getOffsetY(),
						z + direction.getOffsetZ()));
			}
			return best;
		}

		private boolean fadesEvenly(int x, int y, int z, int value) {
			for (Direction direction : DIRECTIONS) {
				int nx = x + direction.getOffsetX();
				int ny = y + direction.getOffsetY();
				int nz = z + direction.getOffsetZ();
				if (countsAsNeighbour(nx, ny, nz)) {
					int adjacent = light(nx, ny, nz);
					if (adjacent >= 0 && adjacent < value - 1) {
						return false;
					}
				}
			}
			return true;
		}

		private static int slot(int dx, int dz) {
			return (dx + 1) * 3 + dz + 1;
		}
	}
}
