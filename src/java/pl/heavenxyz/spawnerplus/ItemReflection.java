package pl.heavenxyz.spawnerplus;

import net.minecraft.world.entity.player.Player;

import java.lang.reflect.Method;

public final class ItemReflection {
    private ItemReflection() {
    }

    /**
     * If the player is holding a spawn egg, we should let vanilla handle the click.
     * This keeps setting/changing the mob inside a spawner separate from cycling the mode.
     */
    public static boolean isHoldingSpawnEgg(Player player, Object hand) {
        try {
            Object stack = getItemInHand(player, hand);
            if (stack == null) {
                return false;
            }
            Object item = getItem(stack);
            if (item == null) {
                return false;
            }
            return item.getClass().getName().equals("net.minecraft.world.item.SpawnEggItem")
                    || isSubclassNamed(item.getClass(), "net.minecraft.world.item.SpawnEggItem");
        } catch (Throwable throwable) {
            return false;
        }
    }

    private static Object getItemInHand(Player player, Object hand) {
        for (Method method : player.getClass().getMethods()) {
            if (!method.getName().equals("getItemInHand")) {
                continue;
            }
            if (method.getParameterCount() != 1) {
                continue;
            }
            Class<?> parameter = method.getParameterTypes()[0];
            if (hand != null && !parameter.isInstance(hand)) {
                continue;
            }
            try {
                method.setAccessible(true);
                return method.invoke(player, hand);
            } catch (Throwable ignored) {
                // Try another overload.
            }
        }
        return null;
    }

    private static Object getItem(Object stack) {
        for (Method method : stack.getClass().getMethods()) {
            if (!method.getName().equals("getItem")) {
                continue;
            }
            if (method.getParameterCount() != 0) {
                continue;
            }
            try {
                method.setAccessible(true);
                return method.invoke(stack);
            } catch (Throwable ignored) {
                // Try another overload.
            }
        }
        return null;
    }

    private static boolean isSubclassNamed(Class<?> type, String name) {
        Class<?> current = type;
        while (current != null) {
            if (current.getName().equals(name)) {
                return true;
            }
            current = current.getSuperclass();
        }
        return false;
    }
}
