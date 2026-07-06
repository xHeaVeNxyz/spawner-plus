package pl.heavenxyz.spawnerplus;

public enum SpawnerMode {
    VANILLA("Vanilla", "§7", 4, 6, 200, 800, 16, 4),
    MORE("More mobs", "§a", 8, 32, 200, 800, 16, 4),
    FAST("Fast", "§e", 12, 48, 120, 400, 16, 5),
    EXTREME("Extreme", "§c", 16, 64, 60, 200, 16, 6);

    private final String displayName;
    private final String colorCode;
    private final int spawnCount;
    private final int maxNearbyEntities;
    private final int minSpawnDelay;
    private final int maxSpawnDelay;
    private final int requiredPlayerRange;
    private final int spawnRange;

    SpawnerMode(String displayName, String colorCode, int spawnCount, int maxNearbyEntities, int minSpawnDelay, int maxSpawnDelay, int requiredPlayerRange, int spawnRange) {
        this.displayName = displayName;
        this.colorCode = colorCode;
        this.spawnCount = spawnCount;
        this.maxNearbyEntities = maxNearbyEntities;
        this.minSpawnDelay = minSpawnDelay;
        this.maxSpawnDelay = maxSpawnDelay;
        this.requiredPlayerRange = requiredPlayerRange;
        this.spawnRange = spawnRange;
    }

    public String displayName() {
        return displayName;
    }

    public String colorCode() {
        return colorCode;
    }

    public int spawnCount() {
        return spawnCount;
    }

    public int maxNearbyEntities() {
        return maxNearbyEntities;
    }

    public int minSpawnDelay() {
        return minSpawnDelay;
    }

    public int maxSpawnDelay() {
        return maxSpawnDelay;
    }

    public int requiredPlayerRange() {
        return requiredPlayerRange;
    }

    public int spawnRange() {
        return spawnRange;
    }

    public static SpawnerMode detect(int spawnCount, int maxNearbyEntities, int minSpawnDelay, int maxSpawnDelay) {
        for (SpawnerMode mode : values()) {
            if (mode.spawnCount == spawnCount
                    && mode.maxNearbyEntities == maxNearbyEntities
                    && mode.minSpawnDelay == minSpawnDelay
                    && mode.maxSpawnDelay == maxSpawnDelay) {
                return mode;
            }
        }

        if (spawnCount >= EXTREME.spawnCount || maxNearbyEntities >= EXTREME.maxNearbyEntities) {
            return EXTREME;
        }
        if (spawnCount >= FAST.spawnCount || maxNearbyEntities >= FAST.maxNearbyEntities) {
            return FAST;
        }
        if (spawnCount >= MORE.spawnCount || maxNearbyEntities >= MORE.maxNearbyEntities) {
            return MORE;
        }
        return VANILLA;
    }

    public SpawnerMode next() {
        SpawnerMode[] modes = values();
        return modes[(ordinal() + 1) % modes.length];
    }
}
