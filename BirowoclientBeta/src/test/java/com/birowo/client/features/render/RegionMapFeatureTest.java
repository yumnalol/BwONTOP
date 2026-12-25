package com.birowo.client.features.render;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class RegionMapFeatureTest {
	@Test
	void mapsCoordinatesToGoliathsAndGridBoundary() {
		assertEquals(1, RegionMapFeature.regionNumberAt(-225_000.0D, -225_000.0D));
		assertEquals(1, RegionMapFeature.regionNumberAt(-175_000.0D, -225_000.0D));
		assertEquals(-1, RegionMapFeature.regionNumberAt(225_000.0D, 0.0D));
	}
}
