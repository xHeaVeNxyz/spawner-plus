package pl.heavenxyz.spawnerplus;

import net.minecraft.server.level.ServerPlayer;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/** Chat helper that avoids linking directly to Component.literal(String).
 *  On the user's MC 26.2 runtime that static method is absent, so direct calls crash.
 */
public final class ChatUtil {
    private ChatUtil() {
    }

    public static void sendModeMessage(ServerPlayer player, SpawnerMode mode) {
        String message = mode.colorCode()
                + "Spawner: " + mode.displayName()
                + " | Count " + mode.spawnCount()
                + " | Limit " + mode.maxNearbyEntities()
                + " | Delay " + mode.minSpawnDelay() + "-" + mode.maxSpawnDelay()
                + "§r";
        sendChat(player, message);
    }

    public static void sendChat(ServerPlayer player, String message) {
        try {
            Object component = makeComponent(message);
            if (component == null) {
                System.out.println("[Spawner Plus] Could not create chat component. Message: " + message);
                return;
            }

            // Prefer Player#displayClientMessage(Component, boolean)
            if (invokeMessageMethod(player, "displayClientMessage", component, false)) {
                return;
            }

            // Fallback for some versions: sendSystemMessage(Component)
            if (invokeMessageMethod(player, "sendSystemMessage", component)) {
                return;
            }

            System.out.println("[Spawner Plus] Could not find a player chat method. Message: " + message);
        } catch (Throwable throwable) {
            System.out.println("[Spawner Plus] Could not send chat message: " + throwable + " | Message: " + message);
        }
    }

    private static Object makeComponent(String text) {
        try {
            Class<?> componentClass = Class.forName("net.minecraft.network.chat.Component");

            // Try known method names first. Some runtimes have literal, some have nullToEmpty,
            // translatable usually falls back to showing the key text if no translation exists.
            String[] names = {"literal", "nullToEmpty", "translatable"};
            for (String name : names) {
                Object component = invokeStaticStringComponentFactory(componentClass, name, text);
                if (component != null) {
                    return component;
                }
            }

            // Last resort: any static method returning Component and taking one String.
            for (Method method : componentClass.getMethods()) {
                int modifiers = method.getModifiers();
                if (!Modifier.isStatic(modifiers)) {
                    continue;
                }
                if (method.getParameterCount() != 1 || method.getParameterTypes()[0] != String.class) {
                    continue;
                }
                if (!componentClass.isAssignableFrom(method.getReturnType())) {
                    continue;
                }
                try {
                    method.setAccessible(true);
                    Object component = method.invoke(null, text);
                    if (component != null) {
                        System.out.println("[Spawner Plus] Using Component factory: " + method.getName());
                        return component;
                    }
                } catch (Throwable ignored) {
                    // Try next method.
                }
            }
        } catch (Throwable throwable) {
            System.out.println("[Spawner Plus] Could not inspect Component factories: " + throwable);
        }
        return null;
    }

    private static Object invokeStaticStringComponentFactory(Class<?> componentClass, String name, String text) {
        try {
            Method method = componentClass.getMethod(name, String.class);
            if (!componentClass.isAssignableFrom(method.getReturnType())) {
                return null;
            }
            method.setAccessible(true);
            return method.invoke(null, text);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean invokeMessageMethod(ServerPlayer player, String name, Object... args) {
        Class<?> playerClass = player.getClass();
        for (Method method : playerClass.getMethods()) {
            if (!method.getName().equals(name)) {
                continue;
            }
            if (method.getParameterCount() != args.length) {
                continue;
            }
            Class<?>[] types = method.getParameterTypes();
            boolean matches = true;
            for (int i = 0; i < args.length; i++) {
                Object arg = args[i];
                Class<?> type = types[i];
                if (arg instanceof Boolean && (type == boolean.class || type == Boolean.class)) {
                    continue;
                }
                if (arg != null && !type.isInstance(arg)) {
                    matches = false;
                    break;
                }
            }
            if (!matches) {
                continue;
            }
            try {
                method.setAccessible(true);
                method.invoke(player, args);
                return true;
            } catch (Throwable ignored) {
                // Try another overload.
            }
        }
        return false;
    }
}
