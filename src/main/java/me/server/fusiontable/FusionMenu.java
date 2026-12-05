package me.server.fusiontable;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.enchantment.Enchantment;

import java.util.*;

public class FusionMenu extends ChestMenu {
    static final int BASE = 10, SAC = 16, CONFIRM = 13;
    private static final Map<UUID, Long> COOLDOWNS = new HashMap<>();

    private final SimpleContainer box;
    private final ServerPlayer player;
    private final ServerLevel level;
    private final BlockPos pos;

    public FusionMenu(int syncId, Inventory inv, SimpleContainer box, ServerPlayer player, ServerLevel level, BlockPos pos) {
        super(MenuType.GENERIC_9x3, syncId, inv, box, 3);
        this.box = box;
        this.player = player;
        this.level = level;
        this.pos = pos;

        ItemStack filler = icon(Items.GRAY_STAINED_GLASS_PANE, " ", ChatFormatting.GRAY);
        for (int i = 0; i < 27; i++) {
            if (i != BASE && i != SAC) box.setItem(i, filler.copy());
        }
        box.setItem(1, icon(Items.IRON_SWORD, "Base weapon", ChatFormatting.AQUA,
                "Keeps its identity.", "Place it in the slot below."));
        box.setItem(7, icon(Items.GOLDEN_SWORD, "Sacrifice weapon", ChatFormatting.RED,
                "Donates enchants, is consumed.", "Any weapon type works."));
        refresh();
    }

    public static void open(ServerPlayer player, ServerLevel level, BlockPos pos) {
        player.openMenu(new SimpleMenuProvider(
                (id, inv, p) -> new FusionMenu(id, inv, new SimpleContainer(27), player, level, pos),
                Component.literal("Fusion Table")));
    }

    // ---------- clicks ----------

    @Override
    public void clicked(int slotId, int button, ClickType type, Player p) {
        if (type == ClickType.QUICK_CRAFT || type == ClickType.PICKUP_ALL || type == ClickType.CLONE) {
            broadcastFullState();
            return;
        }
        if (slotId >= 0 && slotId < 27) {
            if (slotId == CONFIRM) {
                if (type == ClickType.PICKUP) confirm();
                refresh();
                broadcastFullState();
                return;
            }
            if (slotId != BASE && slotId != SAC) {
                broadcastFullState();
                return;
            }
            super.clicked(slotId, button, type, p);
            refresh();
            return;
        }
        if (type == ClickType.QUICK_MOVE && slotId >= 27) {
            Slot s = this.getSlot(slotId);
            ItemStack st = s.getItem();
            if (!st.isEmpty()) {
                int target = box.getItem(BASE).isEmpty() ? BASE : (box.getItem(SAC).isEmpty() ? SAC : -1);
                if (target >= 0) {
                    box.setItem(target, st.copy());
                    s.set(ItemStack.EMPTY);
                }
            }
            refresh();
            return;
        }
        super.clicked(slotId, button, type, p);
        refresh();
    }

    @Override
    public boolean stillValid(Player p) {
        return FusionTableMod.isTable(level, pos)
                && p.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) <= 64.0;
    }

    @Override
    public void removed(Player p) {
        super.removed(p);
        for (int s : new int[]{BASE, SAC}) {
            ItemStack st = box.removeItemNoUpdate(s);
            if (!st.isEmpty() && !p.getInventory().add(st)) p.drop(st, false);
        }
    }

    // ---------- fusing ----------

    private void confirm() {
        FusionConfig cfg = FusionTableMod.CONFIG;
        for (String w : cfg.disabledWorlds) {
            if (level.dimension().toString().contains(w)) {
                msg("Fusion is disabled in this world.", ChatFormatting.RED);
                return;
            }
        }

        long now = System.currentTimeMillis();
        Long until = COOLDOWNS.get(player.getUUID());
        if (until != null && until > now) {
            msg("Cooldown: wait " + ((until - now + 999) / 1000) + "s", ChatFormatting.RED);
            return;
        }

        ItemStack base = box.getItem(BASE);
        ItemStack sac = box.getItem(SAC);
        FusionRules.Outcome o = FusionRules.compute(base, sac);
        if (!o.ok()) {
            msg(o.error, ChatFormatting.RED);
            return;
        }

        boolean free = player.hasInfiniteMaterials();
        if (!free) {
            if (player.experienceLevel < o.xp) {
                msg("You need " + o.xp + " XP levels.", ChatFormatting.RED);
                return;
            }
            int have = count(cfg.catalyst);
            if (have < cfg.catalystAmount) {
                msg("You need " + cfg.catalystAmount + " x " + cfg.catalyst + ".", ChatFormatting.RED);
                return;
            }
            player.giveExperienceLevels(-o.xp);
            take(cfg.catalyst, cfg.catalystAmount);
        }

        COOLDOWNS.put(player.getUUID(), now + cfg.cooldownSeconds * 1000L);

        if (cfg.failChancePercent > 0 && level.getRandom().nextInt(100) < cfg.failChancePercent) {
            box.setItem(SAC, ItemStack.EMPTY);
            level.playSound(null, pos, FusionTableMod.sound(SoundEvents.ITEM_BREAK), SoundSource.BLOCKS, 1.0F, 1.0F);
            msg("The fusion failed. The sacrifice was lost.", ChatFormatting.RED);
            return;
        }

        FusionRules.apply(base, o);
        if (base.isDamageableItem() && cfg.durabilityLossPercent > 0) {
            int loss = base.getMaxDamage() * cfg.durabilityLossPercent / 100;
            base.setDamageValue(Math.min(base.getMaxDamage() - 1, base.getDamageValue() + loss));
        }
        box.setItem(SAC, ItemStack.EMPTY);
        box.setChanged();
        level.playSound(null, pos, SoundEvents.ENCHANTMENT_TABLE_USE, SoundSource.BLOCKS, 1.0F, 1.0F);
        msg("Fusion complete!", ChatFormatting.GREEN);
    }

    private static boolean matches(ItemStack s, String id) {
        return !s.isEmpty() && s.getItem().getDescriptionId().endsWith(id.replace(':', '.'));
    }

    private int count(String id) {
        int n = 0;
        Inventory inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (matches(s, id)) n += s.getCount();
        }
        return n;
    }

    private void take(String id, int amount) {
        Inventory inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize() && amount > 0; i++) {
            ItemStack s = inv.getItem(i);
            if (matches(s, id)) {
                int t = Math.min(amount, s.getCount());
                s.shrink(t);
                amount -= t;
            }
        }
    }

    private void msg(String s, ChatFormatting c) {
        player.sendSystemMessage(Component.literal(s).withStyle(c));
    }

    // ---------- preview button ----------

    private void refresh() {
        FusionConfig cfg = FusionTableMod.CONFIG;
        FusionRules.Outcome o = FusionRules.compute(box.getItem(BASE), box.getItem(SAC));
        ItemStack btn;
        if (!o.ok()) {
            btn = icon(Items.RED_STAINED_GLASS_PANE, "Can't fuse", ChatFormatting.RED, o.error);
        } else {
            List<String> lore = new ArrayList<>();
            lore.add("Result:");
            for (Map.Entry<Holder<Enchantment>, Integer> e : o.result.entrySet()) {
                lore.add(" " + FusionRules.pretty(FusionRules.nameOf(e.getKey())) + " " + e.getValue());
            }
            lore.add("Cost: " + o.xp + " levels + " + cfg.catalystAmount + " x " + cfg.catalyst);
            if (cfg.failChancePercent > 0) lore.add("Fail chance: " + cfg.failChancePercent + "%");
            lore.add("Click to fuse!");
            btn = icon(Items.LIME_STAINED_GLASS_PANE, "FUSE", ChatFormatting.GREEN, lore.toArray(new String[0]));
        }
        box.setItem(CONFIRM, btn);
    }

    static ItemStack icon(Item item, String name, ChatFormatting color, String... lore) {
        ItemStack s = new ItemStack(item);
        s.set(DataComponents.CUSTOM_NAME, Component.literal(name).withStyle(color).withStyle(st -> st.withItalic(false)));
        List<Component> l = new ArrayList<>();
        for (String x : lore) {
            l.add(Component.literal(x).withStyle(ChatFormatting.GRAY).withStyle(st -> st.withItalic(false)));
        }
        if (!l.isEmpty()) s.set(DataComponents.LORE, new ItemLore(l));
        return s;
    }
}
