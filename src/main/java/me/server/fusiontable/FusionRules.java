package me.server.fusiontable;

import it.unimi.dsi.fastutil.objects.Object2IntMap;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;

import java.util.*;

public final class FusionRules {
    private FusionRules() {}

    public static final class Outcome {
        public final String error;
        public final Map<Holder<Enchantment>, Integer> result;
        public final int xp;
        public final int over;
        public final int fusions;

        Outcome(String error, Map<Holder<Enchantment>, Integer> result, int xp, int over, int fusions) {
            this.error = error;
            this.result = result;
            this.xp = xp;
            this.over = over;
            this.fusions = fusions;
        }

        public boolean ok() { return error == null; }
    }

    private static Outcome fail(String msg) { return new Outcome(msg, null, 0, 0, 0); }

    // ---------- helpers ----------

    /** sword / axe / spear / mace / trident / bow / crossbow, or null (armor, tools, anything else). */
    public static String weaponClass(ItemStack s) {
        if (s == null || s.isEmpty()) return null;
        String id = s.getItem().getDescriptionId();
        int dot = id.lastIndexOf('.');
        String n = dot >= 0 ? id.substring(dot + 1) : id;
        if (n.endsWith("_sword")) return "sword";
        if (n.endsWith("_axe")) return "axe";
        if (n.endsWith("_spear")) return "spear";
        return switch (n) {
            case "mace" -> "mace";
            case "trident" -> "trident";
            case "bow" -> "bow";
            case "crossbow" -> "crossbow";
            default -> null;
        };
    }

    public static int fusionsOf(ItemStack s) {
        CustomData cd = s.get(DataComponents.CUSTOM_DATA);
        return cd == null ? 0 : cd.copyTag().getIntOr("fusions", 0);
    }

    public static String nameOf(Holder<Enchantment> h) {
        return FusionConfig.norm(h.getRegisteredName());
    }

    public static String pretty(String name) {
        StringBuilder sb = new StringBuilder();
        for (String part : name.split("_")) {
            if (part.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
        }
        return sb.toString();
    }

    private static boolean conflicts(Holder<Enchantment> a, Holder<Enchantment> b) {
        return a.value().exclusiveSet().contains(b) || b.value().exclusiveSet().contains(a);
    }

    // ---------- the fusion itself ----------

    public static Outcome compute(ItemStack base, ItemStack sac) {
        FusionConfig cfg = FusionTableMod.CONFIG;
        if (base.isEmpty() || sac.isEmpty()) return fail("Put a base weapon and a sacrifice weapon in.");
        String cls = weaponClass(base);
        if (cls == null || weaponClass(sac) == null) return fail("Weapons only (no armor or tools).");
        if (base.getCount() != 1 || sac.getCount() != 1) return fail("One weapon per slot.");

        int fusions = fusionsOf(base);
        if (fusions >= cfg.maxFusionsPerWeapon) return fail("Fully fused already (max " + cfg.maxFusionsPerWeapon + ").");

        Map<Holder<Enchantment>, Integer> res = new LinkedHashMap<>();
        for (Object2IntMap.Entry<Holder<Enchantment>> e : base.getEnchantments().entrySet()) {
            res.put(e.getKey(), e.getIntValue());
        }

        List<String> notes = new ArrayList<>();
        int changed = 0;
        for (Object2IntMap.Entry<Holder<Enchantment>> e : sac.getEnchantments().entrySet()) {
            Holder<Enchantment> h = e.getKey();
            String name = nameOf(h);
            Integer cap = cfg.capFor(cls, name);
            if (cap == null) { notes.add(pretty(name) + " can't be fused"); continue; }

            boolean clash = false;
            for (Holder<Enchantment> other : res.keySet()) {
                if (!other.equals(h) && conflicts(h, other)) {
                    notes.add(pretty(name) + " clashes with " + pretty(nameOf(other)));
                    clash = true;
                    break;
                }
            }
            if (clash) continue;

            int s = e.getIntValue();
            int b = res.getOrDefault(h, 0);
            int nl = (b == 0) ? s : (b == s ? b + 1 : Math.max(b, s));
            nl = Math.min(nl, cap);
            if (nl > b) { res.put(h, nl); changed++; }
        }
        if (changed == 0) {
            return fail("Sacrifice adds nothing" + (notes.isEmpty() ? "" : " (" + String.join(", ", notes) + ")"));
        }

        int total = 0, over = 0;
        Map<String, Integer> byName = new HashMap<>();
        for (Map.Entry<Holder<Enchantment>, Integer> e : res.entrySet()) {
            int lvl = e.getValue();
            total += lvl;
            if (lvl > e.getKey().value().getMaxLevel()) over++;
            byName.put(nameOf(e.getKey()), lvl);
        }
        if (total > cfg.maxTotalLevels) {
            return fail("Too powerful: " + total + " total levels (max " + cfg.maxTotalLevels + ").");
        }
        if (over > cfg.maxEnchantsOverVanilla) {
            return fail("Only " + cfg.maxEnchantsOverVanilla + " enchant(s) may go above vanilla max.");
        }

        for (String pair : cfg.bannedPairs) {
            String[] p = pair.split("\\+");
            if (p.length != 2) continue;
            try {
                String an = nameAndLevel(p[0])[0], bn = nameAndLevel(p[1])[0];
                int al = Integer.parseInt(nameAndLevel(p[0])[1]), bl = Integer.parseInt(nameAndLevel(p[1])[1]);
                if (byName.getOrDefault(an, 0) >= al && byName.getOrDefault(bn, 0) >= bl) {
                    return fail("Banned combo: " + pretty(an) + " " + al + " + " + pretty(bn) + " " + bl);
                }
            } catch (RuntimeException ignored) {
                // malformed entry in config; skip it
            }
        }

        int xp = cfg.xpLevelsBase + cfg.xpLevelsPerFusion * fusions + cfg.xpLevelsPerOverVanilla * over;
        return new Outcome(null, res, xp, over, fusions);
    }

    private static String[] nameAndLevel(String s) {
        s = s.trim();
        int i = s.lastIndexOf(':');
        return new String[]{FusionConfig.norm(s.substring(0, i)), s.substring(i + 1).trim()};
    }

    public static void apply(ItemStack base, Outcome o) {
        ItemEnchantments.Mutable m = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
        for (Map.Entry<Holder<Enchantment>, Integer> e : o.result.entrySet()) m.set(e.getKey(), e.getValue());
        base.set(DataComponents.ENCHANTMENTS, m.toImmutable());
        int n = o.fusions + 1;
        CustomData.update(DataComponents.CUSTOM_DATA, base, tag -> tag.putInt("fusions", n));
    }

    // ---------- anvil guard ----------

    /**
     * True if the anvil result carries an enchantment the item can't naturally hold
     * and that wasn't already on the input item at that level.
     */
    public static boolean anvilViolation(ItemStack base, ItemStack result) {
        if (result.isEmpty() || result.is(Items.ENCHANTED_BOOK)) return false;
        ItemEnchantments baseEnch = base.getEnchantments();
        for (Object2IntMap.Entry<Holder<Enchantment>> e : result.getEnchantments().entrySet()) {
            Holder<Enchantment> h = e.getKey();
            if (h.value().isSupportedItem(result)) continue;
            if (baseEnch.getLevel(h) >= e.getIntValue()) continue;
            return true;
        }
        return false;
    }
}
