package pl.heavenxyz.spawnerplus;

import net.minecraft.world.level.BaseSpawner;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

/** Runtime reflection for vanilla BaseSpawner integer settings.
 * Avoids accessor mixin field-name mapping issues on 26.x.
 */
public final class SpawnerReflection {
    private static final List<Field> INT_FIELDS = findIntFields();

    private SpawnerReflection() {
    }

    public static SpawnerMode detect(BaseSpawner spawner) {
        try {
            int spawnCount = getInt(spawner, 3, 4);
            int maxNearby = getInt(spawner, 4, 6);
            int minDelay = getInt(spawner, 1, 200);
            int maxDelay = getInt(spawner, 2, 800);
            return SpawnerMode.detect(spawnCount, maxNearby, minDelay, maxDelay);
        } catch (Throwable throwable) {
            System.out.println("[Spawner Plus] Could not detect spawner mode: " + throwable);
            return SpawnerMode.VANILLA;
        }
    }

    public static void apply(BaseSpawner spawner, SpawnerMode mode) {
        try {
            // Expected vanilla int field order in BaseSpawner:
            // 0 spawnDelay, 1 minSpawnDelay, 2 maxSpawnDelay, 3 spawnCount,
            // 4 maxNearbyEntities, 5 requiredPlayerRange, 6 spawnRange.
            setInt(spawner, 1, mode.minSpawnDelay());
            setInt(spawner, 2, mode.maxSpawnDelay());
            setInt(spawner, 3, mode.spawnCount());
            setInt(spawner, 4, mode.maxNearbyEntities());
            setInt(spawner, 5, mode.requiredPlayerRange());
            setInt(spawner, 6, mode.spawnRange());
        } catch (Throwable throwable) {
            System.out.println("[Spawner Plus] Could not apply spawner mode: " + throwable);
        }
    }

    private static List<Field> findIntFields() {
        List<Field> fields = new ArrayList<>();
        try {
            Class<?> current = BaseSpawner.class;
            while (current != null && current != Object.class) {
                for (Field field : current.getDeclaredFields()) {
                    int modifiers = field.getModifiers();
                    if (field.getType() == int.class && !Modifier.isStatic(modifiers)) {
                        field.setAccessible(true);
                        fields.add(field);
                    }
                }
                current = current.getSuperclass();
            }
            System.out.println("[Spawner Plus] BaseSpawner int fields detected: " + fields.size());
        } catch (Throwable throwable) {
            System.out.println("[Spawner Plus] Could not inspect BaseSpawner fields: " + throwable);
        }
        return fields;
    }

    private static int getInt(BaseSpawner spawner, int index, int fallback) throws IllegalAccessException {
        if (index < 0 || index >= INT_FIELDS.size()) {
            return fallback;
        }
        return INT_FIELDS.get(index).getInt(spawner);
    }

    private static void setInt(BaseSpawner spawner, int index, int value) throws IllegalAccessException {
        if (index < 0 || index >= INT_FIELDS.size()) {
            return;
        }
        INT_FIELDS.get(index).setInt(spawner, value);
    }
}
