package dev.glitchdupes.mixin;

import net.minecraft.world.level.block.entity.HopperBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Lets the Chest Snap dupe see how recently a hopper moved an item (8 = this tick, counts down). */
@Mixin(HopperBlockEntity.class)
public interface HopperBlockEntityAccessor {
	@Accessor("cooldownTime")
	int glitchdupes$getCooldownTime();
}
