package pl.heavenxyz.spawnerplus;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.BaseSpawner;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.SpawnerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;

public final class SpawnerUtil {
    private SpawnerUtil() {
    }

    public static SpawnerMode cycleMode(Level level, BlockPos pos, SpawnerBlockEntity blockEntity, ServerPlayer player, BlockState state) {
        BaseSpawner spawner = blockEntity.getSpawner();

        SpawnerMode current = SpawnerReflection.detect(spawner);
        SpawnerMode next = current.next();
        applyMode(spawner, next);
        SpawnerModeStorage.remember(level, pos, next);

        blockEntity.setChanged();
        level.sendBlockUpdated(pos, state, state, 3);

        if (SpawnerPlus.config().sendModeChatMessage()) {
            ChatUtil.sendModeMessage(player, next);
        }

        return next;
    }

    public static void applyMode(BaseSpawner spawner, SpawnerMode mode) {
        SpawnerReflection.apply(spawner, mode);
    }
}
