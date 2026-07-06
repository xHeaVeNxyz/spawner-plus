package pl.heavenxyz.spawnerplus;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class SpawnerModeStorage {
    private static final Map<String, SpawnerMode> MODES = new ConcurrentHashMap<>();

    private SpawnerModeStorage() {
    }

    public static void remember(Level level, BlockPos pos, SpawnerMode mode) {
        MODES.put(key(level, pos), mode);
    }

    public static SpawnerMode get(Level level, BlockPos pos) {
        return MODES.get(key(level, pos));
    }

    private static String key(Level level, BlockPos pos) {
        return System.identityHashCode(level) + ":" + pos.getX() + "," + pos.getY() + "," + pos.getZ();
    }
}
