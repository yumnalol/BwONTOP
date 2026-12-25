package com.birowo.client.features.render;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class ServerLightCacheTest {
	@Test
	void readsBothNibblesFromTheYarnLightLayerIndexOrder() {
		byte[] data = new byte[2048];
		int lowerIndex = 2 << 8 | 1 << 4 | 2;
		data[lowerIndex >> 1] = (byte) (0xA0 | 0x06);

		assertEquals(6, ServerLightCache.lightValue(data, 2, 2, 1));
		assertEquals(10, ServerLightCache.lightValue(data, 3, 2, 1));
		assertEquals(0, ServerLightCache.lightValue(data, 15, 15, 15));
	}
}
