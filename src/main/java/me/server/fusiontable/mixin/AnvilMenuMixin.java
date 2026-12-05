package me.server.fusiontable.mixin;

import me.server.fusiontable.FusionRules;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Stops the anvil from adding any enchantment the item can't naturally hold.
 * Those can only be added through the Fusion Table.
 */
@Mixin(AnvilMenu.class)
public abstract class AnvilMenuMixin {
    @Inject(method = "createResult", at = @At("TAIL"))
    private void fusiontable$blockFusionOnlyEnchants(CallbackInfo ci) {
        AbstractContainerMenu self = (AbstractContainerMenu) (Object) this;
        Slot out = self.getSlot(2);
        ItemStack result = out.getItem();
        if (result.isEmpty()) return;
        if (FusionRules.anvilViolation(self.getSlot(0).getItem(), result)) {
            out.set(ItemStack.EMPTY);
        }
    }
}
