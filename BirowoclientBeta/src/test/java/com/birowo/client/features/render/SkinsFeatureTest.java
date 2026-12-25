package com.birowo.client.features.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class SkinsFeatureTest {
	@Test
	void loadsTheAnubisKnifeModels() {
		assertEquals("Butterfly", KnifeSkin.of("Butterfly").name);
		assertEquals("Karambit", KnifeSkin.of("Karambit").name);
		assertEquals("Katana", KnifeSkin.of("Katana").name);
		assertNull(KnifeSkin.of("None"));
	}

	@Test
	void inspectAnimationReturnsTheWeaponToItsRestPosition() {
		float[] state = new float[16];
		InspectAnimation.clip(InspectAnimation.CLASSIC).sample(1.0F, state);

		assertEquals(0.0F, state[InspectAnimation.X]);
		assertEquals(0.0F, state[InspectAnimation.Y]);
		assertEquals(0.0F, state[InspectAnimation.Z]);
	}

	@Test
	void registersTheSkinsFeature() {
		assertNotNull(new SkinsFeature(() -> false));
	}
}
