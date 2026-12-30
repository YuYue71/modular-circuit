package tw.yuyue.origo.mixin;

import net.minecraft.client.model.ModelPart;
import net.minecraft.client.render.entity.model.ElytraEntityModel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The elytra wing parts, for FlightWingMixin's wingtip positions. */
@Mixin(ElytraEntityModel.class)
public interface ElytraModelAccessor {
    @Accessor("leftWing") ModelPart origo$leftWing();
    @Accessor("rightWing") ModelPart origo$rightWing();
}
