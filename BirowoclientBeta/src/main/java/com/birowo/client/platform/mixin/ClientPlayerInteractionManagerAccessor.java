package com.birowo.client.platform.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.util.math.BlockPos;

@Mixin(ClientPlayerInteractionManager.class)
public interface ClientPlayerInteractionManagerAccessor {
	@Accessor("currentBreakingPos")
	BlockPos birowo$getCurrentBreakingPos();

	@Accessor("currentBreakingProgress")
	float birowo$getCurrentBreakingProgress();
}
