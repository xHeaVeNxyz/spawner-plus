package pl.heavenxyz.spawnerplus;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.SpawnerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class SpawnerPlus implements ModInitializer {
    public static final String MOD_ID = "spawner_plus";

    // Prevent double cycling from main-hand + off-hand callbacks or very fast duplicate use events.
    private static final long DUPLICATE_CLICK_WINDOW_MS = 250L;
    private static final Map<String, Long> LAST_MODE_CLICK = new ConcurrentHashMap<>();

    private static SpawnerPlusConfig config;

    @Override
    public void onInitialize() {
        config = SpawnerPlusConfig.load();
        SpawnerBreakHandler.register();
        registerSpawnerInteractionEvent();
        System.out.println("[Spawner Plus] Loaded config: " + config);
    }

    private static void registerSpawnerInteractionEvent() {
        UseBlockCallback.EVENT.register((player, level, hand, hitResult) -> {
            SpawnerPlusConfig currentConfig = config();

            if (!currentConfig.enableShiftRightClickModeChange()) {
                return InteractionResults.pass();
            }

            if (!(player instanceof ServerPlayer serverPlayer)) {
                return InteractionResults.pass();
            }

            if (!player.isShiftKeyDown()) {
                return InteractionResults.pass();
            }

            // If a spawn egg is held, vanilla should handle changing the mob inside the spawner.
            // Use empty hand for cycling Spawner Plus modes.
            if (ItemReflection.isHoldingSpawnEgg(player, hand)) {
                return InteractionResults.pass();
            }

            BlockPos pos = hitResult.getBlockPos();
            BlockState state = level.getBlockState(pos);
            BlockEntity blockEntity = level.getBlockEntity(pos);
            if (!(blockEntity instanceof SpawnerBlockEntity spawnerBlockEntity)) {
                return InteractionResults.pass();
            }

            // In some Fabric/MC 26.2 combinations UseBlockCallback can run for both hands.
            // Handle only the main hand when we can identify it.
            if (!isMainHand(hand)) {
                return InteractionResults.success();
            }

            // Extra guard: if the same player hits the same spawner again in the same instant,
            // do not cycle twice and do not send a second chat line.
            if (isDuplicateClick(serverPlayer, pos)) {
                return InteractionResults.success();
            }

            SpawnerUtil.cycleMode(level, pos, spawnerBlockEntity, serverPlayer, state);
            return InteractionResults.success();
        });
    }

    private static boolean isMainHand(InteractionHand hand) {
        if (hand == null) {
            return true;
        }

        String text = String.valueOf(hand).toLowerCase(java.util.Locale.ROOT);
        if (text.contains("off")) {
            return false;
        }
        if (text.contains("main")) {
            return true;
        }

        // Unknown runtime representation: allow it, but duplicate guard still protects us.
        return true;
    }

    private static boolean isDuplicateClick(ServerPlayer player, BlockPos pos) {
        long now = System.currentTimeMillis();
        String key = System.identityHashCode(player) + ":" + pos.getX() + "," + pos.getY() + "," + pos.getZ();
        Long previous = LAST_MODE_CLICK.put(key, now);
        return previous != null && now - previous < DUPLICATE_CLICK_WINDOW_MS;
    }

    public static SpawnerPlusConfig config() {
        if (config == null) {
            config = SpawnerPlusConfig.load();
        }
        return config;
    }
}
