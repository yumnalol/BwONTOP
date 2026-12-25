package com.birowo.client.features.client;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import com.birowo.client.core.event.EventBus;
import com.birowo.client.core.feature.FeatureRegistry;

class ClientHudFeatureTest {
	@Test
	void moduleListDefaultsAndResetsToTheRightEdge() {
		EventBus eventBus = new EventBus();
		ClientHudFeature feature = new ClientHudFeature(eventBus, new FeatureRegistry(eventBus));
		var xPosition = feature.settingValues().stream()
				.filter(setting -> setting.key().equals("x_position"))
				.findFirst()
				.orElseThrow();

		assertEquals(4096, xPosition.value());
		feature.resetLayout();
		assertEquals(4096, xPosition.value());
	}
}
