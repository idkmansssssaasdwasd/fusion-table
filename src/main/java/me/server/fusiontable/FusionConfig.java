package me.server.fusiontable;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

public class FusionConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public int maxFusionsPerWeapon = 3;
    public int maxTotalLevels = 40;
    public int maxEnchantsOverVanilla = 2;
    public int durabilityLossPercent = 10;
    public int failChancePercent = 0;
    public int cooldownSeconds = 3;
    public int xpLevelsBase = 10;
    public int xpLevelsPerFusion = 5;
    public int xpLevelsPerOverVanilla = 5;
    public String catalyst = "minecraft:netherite_ingot";
    public int catalystAmount = 1;

    /** false = Channeling strikes in any rain; true = only in thunderstorms (vanilla rule). */
    public boolean channelingNeedsThunder = false;
    public int channelingCooldownTicks = 20;

    public List<String> disabledWorlds = new ArrayList<>();
    public Map<String, Integer> fusableEnchants = new LinkedHashMap<>();
    public Map<String, Map<String, Integer>> classCapOverrides = new LinkedHashMap<>();
    public List<String> bannedPairs = new ArrayList<>();

    public FusionConfig() {
        Object[][] caps = {
            {"sharpness", 6}, {"smite", 6}, {"bane_of_arthropods", 6}, {"fire_aspect", 2},
            {"knockback", 3}, {"looting", 3}, {"sweeping_edge", 3}, {"unbreaking", 4},
            {"mending", 1}, {"lunge", 3}, {"density", 6}, {"breach", 4}, {"wind_burst", 3},
            {"power", 6}, {"punch", 2}, {"flame", 1}, {"infinity", 1}, {"quick_charge", 4},
            {"piercing", 4}, {"multishot", 1}, {"impaling", 6}, {"loyalty", 3},
            {"riptide", 3}, {"channeling", 1}
        };
        for (Object[] c : caps) fusableEnchants.put((String) c[0], (Integer) c[1]);

        bannedPairs.addAll(List.of(
            "density:1+breach:1", "sharpness:6+fire_aspect:2", "sharpness:6+looting:3",
            "sharpness:6+mending:1", "smite:6+mending:1", "bane_of_arthropods:6+mending:1",
            "power:6+flame:1", "power:6+mending:1", "density:6+wind_burst:3",
            "density:5+unbreaking:4", "impaling:6+mending:1", "knockback:3+fire_aspect:2",
            "unbreaking:4+mending:1", "quick_charge:4+piercing:4", "lunge:3+breach:3",
            "lunge:3+fire_aspect:2", "lunge:3+knockback:2"
        ));
    }

    public static String norm(String s) {
        s = s.trim().toLowerCase(Locale.ROOT);
        return s.startsWith("minecraft:") ? s.substring("minecraft:".length()) : s;
    }

    /** Max level this enchant may reach on this weapon class, or null if it can't be fused. */
    public Integer capFor(String weaponClass, String enchant) {
        if (classCapOverrides != null) {
            Map<String, Integer> o = classCapOverrides.get(weaponClass);
            if (o != null && o.containsKey(enchant)) return o.get(enchant);
        }
        return fusableEnchants == null ? null : fusableEnchants.get(enchant);
    }

    public static FusionConfig load() {
        FusionConfig cfg = new FusionConfig();
        try {
            Path path = FabricLoader.getInstance().getConfigDir().resolve("fusiontable.json");
            if (Files.exists(path)) {
                FusionConfig read = GSON.fromJson(Files.readString(path), FusionConfig.class);
                if (read != null) cfg = read;
            }
            Files.createDirectories(path.getParent());
            Files.writeString(path, GSON.toJson(cfg));
        } catch (Exception e) {
            FusionTableMod.LOGGER.warn("Could not read fusiontable.json, using defaults", e);
        }
        return cfg;
    }
}
