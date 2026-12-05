package me.server.fusiontable;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.EnchantingTableBlockEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class FusionTableMod implements ModInitializer {
    public static final Logger LOGGER = LoggerFactory.getLogger("fusiontable");
    public static FusionConfig CONFIG = new FusionConfig();

    @Override
    public void onInitialize() {
        CONFIG = FusionConfig.load();

        UseBlockCallback.EVENT.register((player, world, hand, hit) -> {
            if (hand != InteractionHand.MAIN_HAND || world.isClientSide()) return InteractionResult.PASS;
            if (player.isShiftKeyDown() && !player.getMainHandItem().isEmpty()) return InteractionResult.PASS;
            if (!(player instanceof ServerPlayer sp) || !(world instanceof ServerLevel sl)) return InteractionResult.PASS;

            BlockPos pos = hit.getBlockPos();
            if (!isTable(world, pos)) return InteractionResult.PASS;

            FusionMenu.open(sp, sl, pos);
            return InteractionResult.SUCCESS_SERVER;
        });

        WeaponEffects.register();
        LOGGER.info("Fusion Table loaded");
    }

    /** SoundEvents constants are plain events in some versions and Holders in others; accept both. */
    public static SoundEvent sound(Object o) {
        return o instanceof Holder<?> h ? (SoundEvent) h.value() : (SoundEvent) o;
    }

    /**
     * A placed enchanting table is a Fusion Table if it carries the crafted coloured name.
     * (A name typed in an anvil has no colour, so it can't fake this.)
     */
    public static boolean isTable(Level level, BlockPos pos) {
        if (!level.getBlockState(pos).is(Blocks.ENCHANTING_TABLE)) return false;
        if (!(level.getBlockEntity(pos) instanceof EnchantingTableBlockEntity be)) return false;
        Component n = be.getCustomName();
        return n != null && n.getString().equals("Fusion Table") && n.getStyle().getColor() != null;
    }
}
