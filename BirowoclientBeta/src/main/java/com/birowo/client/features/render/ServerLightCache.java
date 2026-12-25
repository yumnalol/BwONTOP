package com.birowo.client.features.render;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.client.world.ClientWorld;
import net.minecraft.network.packet.s2c.play.LightData;
import net.minecraft.util.math.BlockPos;

public final class ServerLightCache {
	private static final int MIN_Y = -64;
	private static final int MAX_Y = 63;
	private static final int MIN_SECTION_Y = Math.floorDiv(MIN_Y, 16);
	private static final int MAX_SECTION_Y = Math.floorDiv(MAX_Y, 16);
	private static final int NIBBLE_ARRAY_LENGTH = 2048;
	private static final byte[] EMPTY_LIGHT = new byte[0];
	private static final ServerLightCache INSTANCE = new ServerLightCache();

	private final Map<SectionKey, LightSection> sections = new HashMap<>();
	private ClientWorld world;

	private ServerLightCache() {
	}

	public static ServerLightCache get() {
		return INSTANCE;
	}

	public synchronized void ingestChunk(int chunkX, int chunkZ, LightData data, ClientWorld currentWorld) {
		prepareWorld(currentWorld);
		if (currentWorld == null || data == null) {
			return;
		}
		removeChunkSections(chunkX, chunkZ);
		ingestData(chunkX, chunkZ, data, currentWorld);
	}

	public synchronized void ingest(int chunkX, int chunkZ, LightData data, ClientWorld currentWorld) {
		prepareWorld(currentWorld);
		if (currentWorld == null || data == null) {
			return;
		}
		ingestData(chunkX, chunkZ, data, currentWorld);
	}

	public synchronized int blockLightAt(ClientWorld currentWorld, int x, int y, int z) {
		if (currentWorld == null || currentWorld != world || y < MIN_Y || y > MAX_Y) {
			return -1;
		}
		LightSection section = sections.get(new SectionKey(x >> 4, y >> 4, z >> 4));
		if (section == null || section.touched.contains(BlockPos.asLong(x, y, z))) {
			return -1;
		}
		if (section.nibbles == EMPTY_LIGHT) {
			return 0;
		}
		return lightValue(section.nibbles, x & 15, y & 15, z & 15);
	}

	public synchronized boolean hasBlockLightData(ClientWorld currentWorld, int chunkX, int chunkZ) {
		prepareWorld(currentWorld);
		for (int sectionY = MIN_SECTION_Y; sectionY <= MAX_SECTION_Y; sectionY++) {
			if (sections.containsKey(new SectionKey(chunkX, sectionY, chunkZ))) {
				return true;
			}
		}
		return false;
	}

	public synchronized BlockLightColumn snapshotBlockLight(ClientWorld currentWorld, int chunkX, int chunkZ) {
		prepareWorld(currentWorld);
		LightSection[] column = new LightSection[MAX_SECTION_Y - MIN_SECTION_Y + 1];
		if (currentWorld != null) {
			for (int sectionY = MIN_SECTION_Y; sectionY <= MAX_SECTION_Y; sectionY++) {
				column[sectionY - MIN_SECTION_Y] = sections.get(new SectionKey(chunkX, sectionY, chunkZ));
			}
		}
		return new BlockLightColumn(chunkX, chunkZ, column);
	}

	public synchronized void invalidateBlock(BlockPos pos) {
		if (pos.getY() < MIN_Y || pos.getY() > MAX_Y) {
			return;
		}
		SectionKey key = new SectionKey(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4);
		LightSection section = sections.computeIfAbsent(key, ignored -> new LightSection(EMPTY_LIGHT));
		section.touched.add(pos.asLong());
	}

	public synchronized void removeChunk(int chunkX, int chunkZ) {
		removeChunkSections(chunkX, chunkZ);
	}

	public synchronized List<BlockPos> lightFivePositions(int chunkX, int chunkZ) {
		List<BlockPos> positions = new ArrayList<>();
		for (int sectionY = Math.floorDiv(MIN_Y, 16); sectionY <= Math.floorDiv(MAX_Y, 16); sectionY++) {
			LightSection section = sections.get(new SectionKey(chunkX, sectionY, chunkZ));
			if (section == null || section.nibbles == EMPTY_LIGHT) {
				continue;
			}
			int baseX = chunkX << 4;
			int baseY = sectionY << 4;
			int baseZ = chunkZ << 4;
			for (int index = 0; index < 4096; index++) {
				int light = lightValue(section.nibbles, index & 15, index >>> 8, index >>> 4 & 15);
				if (light == 5) {
					int x = baseX + (index & 15);
					int y = baseY + (index >>> 8);
					int z = baseZ + (index >>> 4 & 15);
					if (!section.touched.contains(BlockPos.asLong(x, y, z)) && y >= MIN_Y && y <= MAX_Y) {
						positions.add(new BlockPos(x, y, z));
					}
				}
			}
		}
		return positions;
	}

	private void prepareWorld(ClientWorld currentWorld) {
		if (world != currentWorld) {
			sections.clear();
			world = currentWorld;
		}
	}

	private void ingestData(int chunkX, int chunkZ, LightData data, ClientWorld currentWorld) {
		int firstSectionY = Math.floorDiv(currentWorld.getBottomY(), 16) - 1;
		BitSet initialized = data.getInitedBlock();
		BitSet empty = data.getUninitedBlock();
		List<byte[]> updates = data.getBlockNibbles();
		int updateIndex = 0;
		for (int bit = initialized.nextSetBit(0); bit >= 0; bit = initialized.nextSetBit(bit + 1)) {
			byte[] nibbles = updateIndex < updates.size() ? updates.get(updateIndex) : null;
			updateIndex++;
			int sectionY = firstSectionY + bit;
			if (nibbles == null || nibbles.length != NIBBLE_ARRAY_LENGTH || !isTrackedSection(sectionY)) {
				continue;
			}
			sections.put(new SectionKey(chunkX, sectionY, chunkZ), new LightSection(nibbles.clone()));
		}
		for (int bit = empty.nextSetBit(0); bit >= 0; bit = empty.nextSetBit(bit + 1)) {
			int sectionY = firstSectionY + bit;
			if (isTrackedSection(sectionY)) {
				sections.put(new SectionKey(chunkX, sectionY, chunkZ), new LightSection(EMPTY_LIGHT));
			}
		}
	}

	private void removeChunkSections(int chunkX, int chunkZ) {
		sections.keySet().removeIf(key -> key.chunkX == chunkX && key.chunkZ == chunkZ);
	}

	private static boolean isTrackedSection(int sectionY) {
		return sectionY >= Math.floorDiv(MIN_Y, 16) && sectionY <= Math.floorDiv(MAX_Y, 16);
	}

	static int lightValue(byte[] nibbles, int x, int y, int z) {
		int index = (y & 15) << 8 | (z & 15) << 4 | x & 15;
		int packed = nibbles[index >> 1] & 0xFF;
		return (index & 1) == 0 ? packed & 15 : packed >>> 4 & 15;
	}

	private static final class LightSection {
		private final byte[] nibbles;
		private final Set<Long> touched = new HashSet<>();

		private LightSection(byte[] nibbles) {
			this.nibbles = nibbles;
		}
	}

	public static final class BlockLightColumn {
		private final int chunkX;
		private final int chunkZ;
		private final LightSection[] sections;

		private BlockLightColumn(int chunkX, int chunkZ, LightSection[] sections) {
			this.chunkX = chunkX;
			this.chunkZ = chunkZ;
			this.sections = sections;
		}

		public int blockLightAt(int x, int y, int z) {
			if ((x >> 4) != chunkX || (z >> 4) != chunkZ || y < MIN_Y || y > MAX_Y) {
				return -1;
			}
			LightSection section = sections[(y >> 4) - MIN_SECTION_Y];
			if (section == null || section.touched.contains(BlockPos.asLong(x, y, z))) {
				return -1;
			}
			if (section.nibbles == EMPTY_LIGHT) {
				return 0;
			}
			return lightValue(section.nibbles, x & 15, y & 15, z & 15);
		}
	}

	private record SectionKey(int chunkX, int sectionY, int chunkZ) {
	}
}
