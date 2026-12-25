package com.birowo.client.platform.render;

import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderContext;

/**
 * Implemented by features that draw a replacement sky before entities are rendered.
 */
public interface SkyWorldRenderable {
	void onSkyRender(WorldRenderContext context);
}
