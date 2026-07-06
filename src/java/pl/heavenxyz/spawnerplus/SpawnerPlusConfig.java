package pl.heavenxyz.spawnerplus;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;

public record SpawnerPlusConfig(
        double spawnEggDropChance,
        double spawnEggDropChancePerLootingLevel,
        int maxLootingBonusLevel,
        boolean requirePlayerKill,
        boolean dropEggsFromSpawnerMobs,
        boolean enableSilkTouchSpawnerDrop,
        boolean enableShiftRightClickModeChange,
        boolean sendModeChatMessage
) {
    // Do not call FabricLoader here. Some 26.x launchers expose FabricLoader as an interface,
    // and compiling against a class-shaped stub can crash at startup with IncompatibleClassChangeError.
    // Minecraft runs with .minecraft as the working directory, so this resolves to .minecraft/config/.
    private static final Path CONFIG_PATH = Path.of("config", "spawner-plus.properties");

    public static SpawnerPlusConfig load() {
        Properties properties = new Properties();

        try {
            if (Files.notExists(CONFIG_PATH)) {
                writeEnglishConfig(defaultConfig());
            }

            try (Reader reader = Files.newBufferedReader(CONFIG_PATH)) {
                properties.load(reader);
            }
        } catch (IOException exception) {
            System.out.println("[Spawner Plus] Could not read config, using defaults: " + exception.getMessage());
        }

        SpawnerPlusConfig config = new SpawnerPlusConfig(
                readDouble(properties, "spawnEggDropChance", 0.025D, 0.0D, 1.0D),
                readDouble(properties, "spawnEggDropChancePerLootingLevel", 0.015D, 0.0D, 1.0D),
                readInt(properties, "maxLootingBonusLevel", 3, 0, 100),
                readBool(properties, "requirePlayerKill", true),
                readBool(properties, "dropEggsFromSpawnerMobs", true),
                readBool(properties, "enableSilkTouchSpawnerDrop", true),
                readBool(properties, "enableShiftRightClickModeChange", true),
                readBool(properties, "sendModeChatMessage", readBool(properties, "sendActionbarMessage", true))
        );

        try {
            writeEnglishConfig(config);
        } catch (IOException exception) {
            System.out.println("[Spawner Plus] Could not update config file: " + exception.getMessage());
        }

        // Register a reflection-based Fabric death event fallback here so it runs even if
        // one of the death mixin signatures changes in Minecraft 26.x.
        SpawnEggDropHandler.registerDeathEventFallback();

        return config;
    }

    private static SpawnerPlusConfig defaultConfig() {
        return new SpawnerPlusConfig(
                0.025D,
                0.015D,
                3,
                true,
                true,
                true,
                true,
                true
        );
    }

    private static void writeEnglishConfig(SpawnerPlusConfig config) throws IOException {
        Files.createDirectories(CONFIG_PATH.getParent());

        try (Writer writer = Files.newBufferedWriter(CONFIG_PATH)) {
            writer.write("# Spawner Plus config\n");
            writer.write("# spawnEggDropChance: base spawn egg drop chance. 0.025 = 2.5%.\n");
            writer.write("# spawnEggDropChancePerLootingLevel: bonus per Looting level. 0.015 = +1.5 percentage points.\n");
            writer.write("# maxLootingBonusLevel: maximum Looting level counted for the bonus. Default 3 = up to Looting III.\n");
            writer.write("# Default chances: Looting 0 = 2.5%, I = 4.0%, II = 5.5%, III = 7.0%.\n");
            writer.write("# requirePlayerKill=true means spawn eggs can only drop when the mob is killed by a player.\n");
            writer.write("# dropEggsFromSpawnerMobs=true means mobs spawned by spawners can also drop spawn eggs.\n");
            writer.write("# enableSilkTouchSpawnerDrop=true means spawners drop as items when broken with Silk Touch.\n");
            writer.write("# enableShiftRightClickModeChange=true enables Shift + right click mode cycling on spawners.\n");
            writer.write("# sendModeChatMessage=true sends the selected mode to chat after Shift + right click.\n");
            writer.write("# Note: to test Looting, set spawnEggDropChance=0 and spawnEggDropChancePerLootingLevel=1.0.\n\n");
            writer.write("spawnEggDropChance=" + config.spawnEggDropChance() + "\n");
            writer.write("spawnEggDropChancePerLootingLevel=" + config.spawnEggDropChancePerLootingLevel() + "\n");
            writer.write("maxLootingBonusLevel=" + config.maxLootingBonusLevel() + "\n");
            writer.write("requirePlayerKill=" + config.requirePlayerKill() + "\n");
            writer.write("dropEggsFromSpawnerMobs=" + config.dropEggsFromSpawnerMobs() + "\n");
            writer.write("enableSilkTouchSpawnerDrop=" + config.enableSilkTouchSpawnerDrop() + "\n");
            writer.write("enableShiftRightClickModeChange=" + config.enableShiftRightClickModeChange() + "\n");
            writer.write("sendModeChatMessage=" + config.sendModeChatMessage() + "\n");
        }
    }

    private static double readDouble(Properties properties, String key, double fallback, double min, double max) {
        String value = properties.getProperty(key);
        if (value == null || value.isBlank()) {
            return fallback;
        }

        try {
            double parsed = Double.parseDouble(value.trim().replace(',', '.'));
            if (!Double.isFinite(parsed)) {
                return fallback;
            }
            return Math.max(min, Math.min(max, parsed));
        } catch (NumberFormatException exception) {
            System.out.println("[Spawner Plus] Invalid config value for " + key + "='" + value + "', using " + fallback);
            return fallback;
        }
    }


    private static int readInt(Properties properties, String key, int fallback, int min, int max) {
        String value = properties.getProperty(key);
        if (value == null || value.isBlank()) {
            return fallback;
        }

        try {
            int parsed = Integer.parseInt(value.trim());
            return Math.max(min, Math.min(max, parsed));
        } catch (NumberFormatException exception) {
            System.out.println("[Spawner Plus] Invalid config value for " + key + "='" + value + "', using " + fallback);
            return fallback;
        }
    }

    private static boolean readBool(Properties properties, String key, boolean fallback) {
        String value = properties.getProperty(key);
        if (value == null || value.isBlank()) {
            return fallback;
        }

        return switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "true", "1", "yes", "y", "tak" -> true;
            case "false", "0", "no", "n", "nie" -> false;
            default -> fallback;
        };
    }
}
