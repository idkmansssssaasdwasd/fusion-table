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

/**
 * The Fusion Table screen: a 6-row chest GUI (works for vanilla clients) with a live result
 * preview, cost panels and a built-in multi-page guide. No commands anywhere.
 */
public class FusionMenu extends ChestMenu {
    // layout
    static final int BASE = 20, PLUS = 21, SAC = 22, ARROW = 23, RESULT = 24;
    static final int FUSE_L = 39, FUSE_C = 40, FUSE_R = 41;
    static final int GUIDE_BTN = 45, CLOSE_BTN = 49, PREV_BTN = 48, NEXT_BTN = 50;
    static final int INFO_XP = 28, INFO_CAT = 30, INFO_RISK = 32, INFO_LIMIT = 34;
    static final int PAGES = 5;

    private static final Map<UUID, Long> COOLDOWNS = new HashMap<>();

    private final SimpleContainer box;
    private final ServerPlayer player;
    private final ServerLevel level;
    private final BlockPos pos;

    private boolean guide = false;
    private int page = 0;
    private ItemStack stashBase = ItemStack.EMPTY;
    private ItemStack stashSac = ItemStack.EMPTY;

    public FusionMenu(int syncId, Inventory inv, SimpleContainer box, ServerPlayer player, ServerLevel level, BlockPos pos) {
        super(MenuType.GENERIC_9x6, syncId, inv, box, 6);
        this.box = box;
        this.player = player;
        this.level = level;
        this.pos = pos;
        layout();
    }

    public static void open(ServerPlayer player, ServerLevel level, BlockPos pos) {
        player.openMenu(new SimpleMenuProvider(
                (id, inv, p) -> new FusionMenu(id, inv, new SimpleContainer(54), player, level, pos),
                Component.literal("\u2726 Fusion Table \u2726").withStyle(ChatFormatting.DARK_PURPLE, ChatFormatting.BOLD)));
    }

    // =====================================================================
    //  Item / text helpers
    // =====================================================================

    static Component t(String s, ChatFormatting c) {
        return Component.literal(s).withStyle(c).withStyle(st -> st.withItalic(false));
    }

    static ItemStack icon(Item item, Component name, Component... lore) {
        ItemStack s = new ItemStack(item);
        s.set(DataComponents.CUSTOM_NAME, name);
        if (lore.length > 0) s.set(DataComponents.LORE, new ItemLore(new ArrayList<>(Arrays.asList(lore))));
        return s;
    }

    static ItemStack icon(Item item, String name, ChatFormatting color, String... lore) {
        Component[] l = new Component[lore.length];
        for (int i = 0; i < lore.length; i++) l[i] = t(lore[i], ChatFormatting.GRAY);
        return icon(item, t(name, color), l);
    }

    static ItemStack glint(ItemStack s) {
        s.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        return s;
    }

    private ItemStack pane(Item item) {
        return icon(item, " ", ChatFormatting.GRAY);
    }

    private void put(int slot, ItemStack s) { box.setItem(slot, s); }

    private void sfx(Object sound, float pitch) {
        level.playSound(null, pos, FusionTableMod.sound(sound), SoundSource.BLOCKS, 0.7F, pitch);
    }

    private void msg(String s, ChatFormatting c) {
        player.sendSystemMessage(Component.literal(s).withStyle(c));
    }

    // =====================================================================
    //  Table screen
    // =====================================================================

    /** Draws every non-input slot of the table screen. */
    private void layout() {
        for (int i = 0; i < 54; i++) {
            if (i == BASE || i == SAC) continue;
            int row = i / 9, col = i % 9;
            boolean border = row == 0 || row == 5 || col == 0 || col == 8;
            put(i, pane(border ? Items.PURPLE_STAINED_GLASS_PANE : Items.BLACK_STAINED_GLASS_PANE));
        }
        put(4, glint(icon(Items.ENCHANTED_BOOK, t("\u2726 FUSION TABLE \u2726", ChatFormatting.LIGHT_PURPLE),
                t("Merge the enchantments of two weapons.", ChatFormatting.GRAY),
                t("New to this? Press the Guide book!", ChatFormatting.DARK_GRAY))));

        put(11, icon(Items.IRON_INGOT, t("BASE WEAPON \u25BC", ChatFormatting.AQUA),
                t("This weapon is kept and upgraded.", ChatFormatting.GRAY)));
        put(13, icon(Items.GOLD_INGOT, t("SACRIFICE WEAPON \u25BC", ChatFormatting.RED),
                t("Gives its enchants, then is consumed.", ChatFormatting.GRAY),
                t("Any weapon type works.", ChatFormatting.GRAY)));
        put(15, icon(Items.AMETHYST_SHARD, t("RESULT \u25BC", ChatFormatting.LIGHT_PURPLE),
                t("A live preview of your fused weapon.", ChatFormatting.GRAY)));

        put(PLUS, icon(Items.NETHER_STAR, t("+", ChatFormatting.WHITE)));
        put(ARROW, icon(Items.ARROW, t("fuses into", ChatFormatting.WHITE)));

        put(GUIDE_BTN, glint(icon(Items.KNOWLEDGE_BOOK, t("\uD83D\uDCD6 Guide", ChatFormatting.GOLD),
                t("Recipe, enchant limits, rules", ChatFormatting.GRAY),
                t("and special abilities.", ChatFormatting.GRAY),
                t("Click to open!", ChatFormatting.YELLOW))));
        put(CLOSE_BTN, icon(Items.BARRIER, t("Close", ChatFormatting.RED),
                t("Your weapons are given back.", ChatFormatting.GRAY)));
        put(53, icon(Items.END_CRYSTAL, t("Tip", ChatFormatting.YELLOW),
                t("Put the weapon you want to keep on the left.", ChatFormatting.GRAY),
                t("Shift-click a weapon to place it quickly.", ChatFormatting.GRAY)));
        refresh();
    }

    /** Recomputes the preview, cost panels and the FUSE button. */
    private void refresh() {
        if (guide) return;
        FusionConfig cfg = FusionTableMod.CONFIG;
        ItemStack base = box.getItem(BASE);
        ItemStack sac = box.getItem(SAC);
        FusionRules.Outcome o = FusionRules.compute(base, sac);

        boolean free = player.hasInfiniteMaterials();
        int xpHave = player.experienceLevel;
        int catHave = count(cfg.catalyst);
        boolean xpOk = free || !o.ok() || xpHave >= o.xp;
        boolean catOk = free || catHave >= cfg.catalystAmount;

        // ----- result preview -----
        if (o.ok()) {
            ItemStack prev = base.copy();
            FusionRules.apply(prev, o);
            List<Component> lore = new ArrayList<>(prev.getOrDefault(DataComponents.LORE, ItemLore.EMPTY).lines());
            lore.add(t("\u25C6 PREVIEW \u25C6", ChatFormatting.LIGHT_PURPLE));
            for (Map.Entry<Holder<Enchantment>, Integer> e : o.result.entrySet()) {
                lore.add(t(" " + FusionRules.pretty(FusionRules.nameOf(e.getKey())) + " " + e.getValue(), ChatFormatting.AQUA));
            }
            lore.add(t("Fusion " + (o.fusions + 1) + " of " + cfg.maxFusionsPerWeapon, ChatFormatting.DARK_GRAY));
            prev.set(DataComponents.LORE, new ItemLore(lore));
            put(RESULT, glint(prev));
        } else if (base.isEmpty() && sac.isEmpty()) {
            put(RESULT, icon(Items.GRAY_DYE, "Nothing yet", ChatFormatting.DARK_GRAY, "Place two weapons to see the result."));
        } else {
            put(RESULT, icon(Items.BARRIER, "Can't fuse yet", ChatFormatting.RED, o.error));
        }

        // ----- XP panel -----
        List<Component> xpLore = new ArrayList<>();
        xpLore.add(t("Base: " + cfg.xpLevelsBase + " levels", ChatFormatting.GRAY));
        xpLore.add(t("+" + cfg.xpLevelsPerFusion + " per earlier fusion", ChatFormatting.GRAY));
        xpLore.add(t("+" + cfg.xpLevelsPerOverVanilla + " per enchant over vanilla max", ChatFormatting.GRAY));
        if (o.ok()) xpLore.add(t("This fusion: " + o.xp + " levels", xpOk ? ChatFormatting.GREEN : ChatFormatting.RED));
        xpLore.add(t("You have: " + xpHave + " levels" + (free ? " (creative: free)" : ""), ChatFormatting.YELLOW));
        put(INFO_XP, icon(Items.EXPERIENCE_BOTTLE, t("XP cost", ChatFormatting.GREEN), xpLore.toArray(new Component[0])));

        // ----- catalyst panel -----
        Item catIcon = cfg.catalyst.equals("minecraft:netherite_ingot") ? Items.NETHERITE_INGOT : Items.CHEST;
        put(INFO_CAT, icon(catIcon, t("Catalyst", ChatFormatting.GOLD),
                t("Needs: " + cfg.catalystAmount + " x " + cfg.catalyst, ChatFormatting.GRAY),
                t("You have: " + catHave, catOk ? ChatFormatting.GREEN : ChatFormatting.RED)));

        // ----- risk panel -----
        put(INFO_RISK, icon(Items.CLOCK, t("Timing & risk", ChatFormatting.YELLOW),
                t("Cooldown: " + cfg.cooldownSeconds + "s", ChatFormatting.GRAY),
                t("Fail chance: " + cfg.failChancePercent + "%", cfg.failChancePercent > 0 ? ChatFormatting.RED : ChatFormatting.GREEN),
                t("Durability loss: " + cfg.durabilityLossPercent + "%", ChatFormatting.GRAY)));

        // ----- limits panel -----
        int used = base.isEmpty() ? 0 : FusionRules.fusionsOf(base);
        put(INFO_LIMIT, icon(Items.ANVIL, t("Limits", ChatFormatting.AQUA),
                t("Fusions on base: " + used + " / " + cfg.maxFusionsPerWeapon, ChatFormatting.GRAY),
                t("Total levels max: " + cfg.maxTotalLevels, ChatFormatting.GRAY),
                t("Over-vanilla enchants max: " + cfg.maxEnchantsOverVanilla, ChatFormatting.GRAY)));

        // ----- FUSE button -----
        ItemStack btn;
        if (!o.ok()) {
            btn = icon(Items.RED_STAINED_GLASS_PANE, t("Can't fuse", ChatFormatting.RED), t(o.error, ChatFormatting.GRAY));
        } else if (!xpOk || !catOk) {
            List<Component> l = new ArrayList<>();
            if (!xpOk) l.add(t("Need " + o.xp + " XP levels (you have " + xpHave + ")", ChatFormatting.RED));
            if (!catOk) l.add(t("Need " + cfg.catalystAmount + " x " + cfg.catalyst, ChatFormatting.RED));
            btn = icon(Items.ORANGE_STAINED_GLASS_PANE, t("Missing requirements", ChatFormatting.GOLD), l.toArray(new Component[0]));
        } else {
            btn = glint(icon(Items.LIME_STAINED_GLASS_PANE, t("\u2726 FUSE \u2726", ChatFormatting.GREEN),
                    t("Click to fuse these weapons!", ChatFormatting.GRAY),
                    t("Cost: " + o.xp + " levels + " + cfg.catalystAmount + " x " + cfg.catalyst, ChatFormatting.YELLOW)));
        }
        put(FUSE_L, btn.copy());
        put(FUSE_C, btn.copy());
        put(FUSE_R, btn.copy());
    }

    // =====================================================================
    //  Clicks
    // =====================================================================

    @Override
    public void clicked(int slotId, int button, ClickType type, Player p) {
        if (type == ClickType.QUICK_CRAFT || type == ClickType.PICKUP_ALL || type == ClickType.CLONE) {
            broadcastFullState();
            return;
        }
        boolean inBox = slotId >= 0 && slotId < 54;

        if (guide) {
            if (inBox) {
                guideClick(slotId);
            } else if (type != ClickType.QUICK_MOVE) {
                super.clicked(slotId, button, type, p);
                return;
            }
            broadcastFullState();
            return;
        }

        if (inBox) {
            if (slotId == BASE || slotId == SAC) {
                super.clicked(slotId, button, type, p);
                refresh();
                return;
            }
            if (slotId == FUSE_L || slotId == FUSE_C || slotId == FUSE_R) {
                if (type == ClickType.PICKUP) confirm();
            } else if (slotId == GUIDE_BTN) {
                sfx(SoundEvents.BOOK_PAGE_TURN, 1.0F);
                openGuide(0);
            } else if (slotId == CLOSE_BTN) {
                player.closeContainer();
                return;
            }
            refresh();
            broadcastFullState();
            return;
        }

        if (type == ClickType.QUICK_MOVE && slotId >= 54) {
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
        if (guide) {
            give(p, stashBase);
            give(p, stashSac);
        } else {
            give(p, box.removeItemNoUpdate(BASE));
            give(p, box.removeItemNoUpdate(SAC));
        }
    }

    private static void give(Player p, ItemStack st) {
        if (!st.isEmpty() && !p.getInventory().add(st)) p.drop(st, false);
    }

    // =====================================================================
    //  Fusing
    // =====================================================================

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
            sfx(SoundEvents.ANVIL_LAND, 0.6F);
            return;
        }

        boolean free = player.hasInfiniteMaterials();
        if (!free) {
            if (player.experienceLevel < o.xp) {
                msg("You need " + o.xp + " XP levels.", ChatFormatting.RED);
                return;
            }
            if (count(cfg.catalyst) < cfg.catalystAmount) {
                msg("You need " + cfg.catalystAmount + " x " + cfg.catalyst + ".", ChatFormatting.RED);
                return;
            }
            player.giveExperienceLevels(-o.xp);
            take(cfg.catalyst, cfg.catalystAmount);
        }

        COOLDOWNS.put(player.getUUID(), now + cfg.cooldownSeconds * 1000L);

        if (cfg.failChancePercent > 0 && level.getRandom().nextInt(100) < cfg.failChancePercent) {
            box.setItem(SAC, ItemStack.EMPTY);
            sfx(SoundEvents.ITEM_BREAK, 1.0F);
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
        sfx(SoundEvents.ENCHANTMENT_TABLE_USE, 1.0F);
        sfx(SoundEvents.PLAYER_LEVELUP, 1.2F);
        msg("\u2726 Fusion complete! \u2726", ChatFormatting.LIGHT_PURPLE);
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

    // =====================================================================
    //  Guide (same window, pages swap in and out; your weapons are kept safe)
    // =====================================================================

    private void openGuide(int pg) {
        if (!guide) {
            stashBase = box.removeItemNoUpdate(BASE);
            stashSac = box.removeItemNoUpdate(SAC);
            guide = true;
        }
        page = pg;
        renderGuide();
    }

    private void closeGuide() {
        guide = false;
        box.setItem(BASE, stashBase);
        box.setItem(SAC, stashSac);
        stashBase = ItemStack.EMPTY;
        stashSac = ItemStack.EMPTY;
        layout();
    }

    private void guideClick(int slot) {
        if (slot == PREV_BTN && page > 0) {
            sfx(SoundEvents.BOOK_PAGE_TURN, 1.0F);
            page--;
            renderGuide();
        } else if (slot == NEXT_BTN && page < PAGES - 1) {
            sfx(SoundEvents.BOOK_PAGE_TURN, 1.0F);
            page++;
            renderGuide();
        } else if (slot == CLOSE_BTN) {
            sfx(SoundEvents.BOOK_PAGE_TURN, 0.8F);
            closeGuide();
        }
    }

    private static final String[] PAGE_TITLES = {"How it works", "Crafting recipe", "Enchantments", "Rules & limits", "Special abilities"};

    private void renderGuide() {
        FusionConfig cfg = FusionTableMod.CONFIG;
        for (int i = 0; i < 54; i++) {
            int row = i / 9, col = i % 9;
            boolean border = row == 0 || row == 5 || col == 0 || col == 8;
            put(i, pane(border ? Items.PURPLE_STAINED_GLASS_PANE : Items.BLACK_STAINED_GLASS_PANE));
        }
        put(4, glint(icon(Items.KNOWLEDGE_BOOK, t("Guide \u2014 " + PAGE_TITLES[page], ChatFormatting.GOLD),
                t("Page " + (page + 1) + " of " + PAGES, ChatFormatting.GRAY))));
        put(PREV_BTN, page > 0
                ? icon(Items.ARROW, t("\u25C0 Previous page", ChatFormatting.YELLOW))
                : pane(Items.GRAY_STAINED_GLASS_PANE));
        put(NEXT_BTN, page < PAGES - 1
                ? icon(Items.ARROW, t("Next page \u25B6", ChatFormatting.YELLOW))
                : pane(Items.GRAY_STAINED_GLASS_PANE));
        put(CLOSE_BTN, icon(Items.OAK_DOOR, t("Back to the table", ChatFormatting.GREEN),
                t("Your weapons are waiting for you.", ChatFormatting.GRAY)));

        switch (page) {
            case 0 -> {
                put(13, icon(Items.BOOK, t("What is the Fusion Table?", ChatFormatting.LIGHT_PURPLE),
                        t("It merges the enchantments of two weapons", ChatFormatting.GRAY),
                        t("into one. Any weapon, any enchantment.", ChatFormatting.GRAY),
                        t("Armor and tools are not allowed.", ChatFormatting.GRAY)));
                put(20, icon(Items.IRON_INGOT, "1. Base weapon", ChatFormatting.AQUA,
                        "Put the weapon you want to keep", "in the left slot."));
                put(22, icon(Items.GOLD_INGOT, "2. Sacrifice weapon", ChatFormatting.RED,
                        "Put the donor weapon in the", "right slot. It is consumed."));
                put(24, icon(Items.LIME_DYE, "3. Press FUSE", ChatFormatting.GREEN,
                        "Check the preview first,", "then click the green button."));
                put(29, icon(Items.EXPERIENCE_BOTTLE, "It costs", ChatFormatting.GREEN,
                        "XP levels plus a catalyst item.", "See the info panels."));
                put(31, icon(Items.SHIELD, "Weapons only", ChatFormatting.YELLOW,
                        "Swords, axes, spears, maces,", "tridents, bows and crossbows."));
                put(33, icon(Items.CHEST, "Nothing gets lost", ChatFormatting.AQUA,
                        "Close the menu and your weapons", "come back to your inventory."));
            }
            case 1 -> {
                put(10, new ItemStack(Items.NETHERITE_INGOT));
                put(11, new ItemStack(Items.NETHER_STAR));
                put(12, new ItemStack(Items.NETHERITE_INGOT));
                put(19, new ItemStack(Items.DIAMOND_BLOCK));
                put(20, new ItemStack(Items.ENCHANTING_TABLE));
                put(21, new ItemStack(Items.DIAMOND_BLOCK));
                put(28, new ItemStack(Items.CRYING_OBSIDIAN));
                put(29, new ItemStack(Items.CRYING_OBSIDIAN));
                put(30, new ItemStack(Items.CRYING_OBSIDIAN));
                put(22, icon(Items.ARROW, t("crafts", ChatFormatting.WHITE)));
                put(24, glint(icon(Items.ENCHANTING_TABLE, t("Fusion Table", ChatFormatting.LIGHT_PURPLE),
                        t("Place it, then right-click.", ChatFormatting.GRAY))));
                put(40, icon(Items.PAPER, "Shaped recipe", ChatFormatting.YELLOW,
                        "Place the items exactly as shown", "in a crafting table."));
            }
            case 2 -> {
                int[] slots = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25, 28, 29, 30, 31, 32, 33, 34, 37, 38, 39};
                int i = 0;
                for (Map.Entry<String, Integer> e : cfg.fusableEnchants.entrySet()) {
                    if (i >= slots.length) break;
                    put(slots[i++], icon(Items.ENCHANTED_BOOK,
                            t(FusionRules.pretty(e.getKey()), ChatFormatting.AQUA),
                            t("Max level from fusing: " + e.getValue(), ChatFormatting.GRAY)));
                }
                put(43, icon(Items.PAPER, "Fusable enchants", ChatFormatting.YELLOW,
                        "These can be merged. Others on a", "sacrifice are simply ignored."));
            }
            case 3 -> {
                put(11, icon(Items.SMITHING_TABLE, "Fusions per weapon", ChatFormatting.AQUA,
                        "A weapon can be fused at most", cfg.maxFusionsPerWeapon + " times."));
                put(13, icon(Items.EXPERIENCE_BOTTLE, "XP cost", ChatFormatting.GREEN,
                        cfg.xpLevelsBase + " base + " + cfg.xpLevelsPerFusion + " per earlier fusion",
                        "+" + cfg.xpLevelsPerOverVanilla + " per enchant over vanilla max"));
                put(15, icon(Items.CHEST, "Catalyst", ChatFormatting.GOLD,
                        cfg.catalystAmount + " x " + cfg.catalyst, "is used up on every fusion."));
                put(20, icon(Items.ENCHANTED_BOOK, "Power cap", ChatFormatting.LIGHT_PURPLE,
                        "All enchant levels together may", "not exceed " + cfg.maxTotalLevels + "."));
                put(22, icon(Items.DIAMOND, "Over vanilla max", ChatFormatting.AQUA,
                        "Only " + cfg.maxEnchantsOverVanilla + " enchant(s) may go above", "their normal maximum level."));
                put(24, icon(Items.CLOCK, "Cooldown & risk", ChatFormatting.YELLOW,
                        "Cooldown: " + cfg.cooldownSeconds + " seconds",
                        "Fail chance: " + cfg.failChancePercent + "%",
                        "Durability loss: " + cfg.durabilityLossPercent + "%"));
                List<Component> banned = new ArrayList<>();
                int shown = 0;
                for (String pair : cfg.bannedPairs) {
                    if (shown++ >= 7) break;
                    banned.add(t(prettyPair(pair), ChatFormatting.GRAY));
                }
                if (cfg.bannedPairs.size() > 7) banned.add(t("...and " + (cfg.bannedPairs.size() - 7) + " more", ChatFormatting.DARK_GRAY));
                if (banned.isEmpty()) banned.add(t("None", ChatFormatting.GRAY));
                put(29, icon(Items.BARRIER, t("Banned combos", ChatFormatting.RED), banned.toArray(new Component[0])));
                put(31, icon(Items.ANVIL, "Anvil lock", ChatFormatting.GOLD,
                        "Enchants a weapon can't normally", "have can ONLY come from this table."));
            }
            case 4 -> {
                put(20, icon(Items.PRISMARINE_SHARD, t("Riptide", ChatFormatting.AQUA),
                        t("On a MACE or SWORD only.", ChatFormatting.GRAY),
                        t("Right-click while it rains or", ChatFormatting.GRAY),
                        t("you are in water to launch!", ChatFormatting.GRAY)));
                put(22, icon(Items.LIGHTNING_ROD, t("Channeling", ChatFormatting.YELLOW),
                        t("Hit a mob with a weapon or arrow", ChatFormatting.GRAY),
                        t(cfg.channelingNeedsThunder ? "during a thunderstorm" : "while it rains", ChatFormatting.GRAY),
                        t("to call down lightning.", ChatFormatting.GRAY),
                        t("The mob must be under open sky.", ChatFormatting.DARK_GRAY)));
                put(24, icon(Items.BOW, t("Loyalty", ChatFormatting.GREEN),
                        t("On a BOW or CROSSBOW.", ChatFormatting.GRAY),
                        t("Arrows fly back to you after", ChatFormatting.GRAY),
                        t("they land.", ChatFormatting.GRAY)));
                put(31, icon(Items.ANVIL, "Fusion only", ChatFormatting.GOLD,
                        "None of these can be added", "with an anvil."));
            }
            default -> { }
        }
    }

    private static String prettyPair(String pair) {
        try {
            String[] p = pair.split("\\+");
            StringBuilder sb = new StringBuilder();
            for (int k = 0; k < p.length; k++) {
                String x = p[k].trim();
                int i = x.lastIndexOf(':');
                if (k > 0) sb.append(" + ");
                sb.append(FusionRules.pretty(FusionConfig.norm(x.substring(0, i)))).append(' ').append(x.substring(i + 1));
            }
            return sb.toString();
        } catch (RuntimeException e) {
            return pair;
        }
    }
}
