package pl.heavenxyz.spawnerplus;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;

/** Registers Silk Touch spawner drops without directly linking against Fabric block-break event classes.
 *  This mirrors the safer fallback style used in earlier working mods: inspect runtime classes and
 *  fail closed instead of crashing the game when Fabric/MC 26.x signatures differ.
 */
public final class SpawnerBreakHandler {
    private SpawnerBreakHandler() {
    }

    public static void register() {
        try {
            Class<?> eventsClass = Class.forName("net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents");
            Field afterField = findStaticField(eventsClass, "AFTER");
            if (afterField == null) {
                System.out.println("[Spawner Plus] PlayerBlockBreakEvents.AFTER not found. Silk Touch spawner drop disabled.");
                return;
            }

            Object event = afterField.get(null);
            if (event == null) {
                System.out.println("[Spawner Plus] PlayerBlockBreakEvents.AFTER is null. Silk Touch spawner drop disabled.");
                return;
            }

            Class<?> callbackInterface = findAfterCallbackInterface(eventsClass);
            if (callbackInterface == null) {
                System.out.println("[Spawner Plus] Could not find PlayerBlockBreakEvents.After callback. Silk Touch spawner drop disabled.");
                return;
            }

            Object callback = Proxy.newProxyInstance(
                    callbackInterface.getClassLoader(),
                    new Class<?>[]{callbackInterface},
                    new BreakCallbackHandler()
            );

            Method registerMethod = findRegisterMethod(event.getClass());
            if (registerMethod == null) {
                System.out.println("[Spawner Plus] Could not find Fabric Event#register. Silk Touch spawner drop disabled.");
                return;
            }
            registerMethod.setAccessible(true);
            registerMethod.invoke(event, callback);
            System.out.println("[Spawner Plus] Registered Silk Touch spawner drop handler.");
        } catch (Throwable throwable) {
            System.out.println("[Spawner Plus] Could not register Silk Touch spawner drop handler: " + throwable);
        }
    }

    private static Field findStaticField(Class<?> clazz, String name) {
        try {
            Field field = clazz.getField(name);
            if (Modifier.isStatic(field.getModifiers())) {
                field.setAccessible(true);
                return field;
            }
        } catch (Throwable ignored) {
            // Try declared fields below.
        }

        for (Field field : clazz.getDeclaredFields()) {
            if (!field.getName().equals(name)) {
                continue;
            }
            if (!Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            field.setAccessible(true);
            return field;
        }
        return null;
    }

    private static Class<?> findAfterCallbackInterface(Class<?> eventsClass) {
        for (Class<?> inner : eventsClass.getDeclaredClasses()) {
            String name = inner.getSimpleName().toLowerCase(java.util.Locale.ROOT);
            if (!name.contains("after")) {
                continue;
            }
            if (!inner.isInterface()) {
                continue;
            }
            for (Method method : inner.getMethods()) {
                if (method.isDefault() || Modifier.isStatic(method.getModifiers())) {
                    continue;
                }
                if (method.getParameterCount() >= 4) {
                    return inner;
                }
            }
        }
        return null;
    }

    private static Method findRegisterMethod(Class<?> eventClass) {
        Class<?> current = eventClass;
        while (current != null) {
            for (Method method : current.getDeclaredMethods()) {
                if (!method.getName().equals("register")) {
                    continue;
                }
                if (method.getParameterCount() != 1) {
                    continue;
                }
                return method;
            }
            current = current.getSuperclass();
        }

        for (Method method : eventClass.getMethods()) {
            if (method.getName().equals("register") && method.getParameterCount() == 1) {
                return method;
            }
        }
        return null;
    }

    private static final class BreakCallbackHandler implements InvocationHandler {
        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            if (method.getDeclaringClass() == Object.class) {
                return method.invoke(this, args);
            }

            try {
                handleBreak(args == null ? new Object[0] : args);
            } catch (Throwable throwable) {
                System.out.println("[Spawner Plus] Silk Touch spawner drop handler failed safely: " + throwable);
            }
            return null;
        }
    }

    private static void handleBreak(Object[] args) {
        SpawnerPlusConfig config = SpawnerPlus.config();
        if (!config.enableSilkTouchSpawnerDrop()) {
            return;
        }

        Object level = findArgByClassName(args, ".world.level.Level", ".server.level.ServerLevel");
        Object player = findArgByClassName(args, ".world.entity.player.Player", ".server.level.ServerPlayer");
        Object pos = findArgByClassName(args, ".core.BlockPos");
        Object state = findArgByClassName(args, ".world.level.block.state.BlockState");
        Object blockEntity = findArgByClassName(args, ".world.level.block.entity.BlockEntity", ".world.level.block.entity.SpawnerBlockEntity");

        if (level == null || player == null || pos == null) {
            return;
        }

        if (isClientSide(level) || isCreative(player)) {
            return;
        }

        if (!isSpawnerBlockEntity(blockEntity)) {
            return;
        }

        if (!SilkTouchUtil.hasSilkTouchOnMainHand(player)) {
            return;
        }

        Object stack = createSpawnerItemStack(state);
        if (stack == null) {
            System.out.println("[Spawner Plus] Could not create spawner item stack for Silk Touch drop.");
            return;
        }

        spawnItem(level, pos, stack);
    }

    private static Object findArgByClassName(Object[] args, String... suffixes) {
        for (Object arg : args) {
            if (arg == null) {
                continue;
            }
            String name = arg.getClass().getName();
            for (String suffix : suffixes) {
                if (name.endsWith(suffix) || name.contains(suffix)) {
                    return arg;
                }
            }
        }
        return null;
    }

    private static boolean isSpawnerBlockEntity(Object blockEntity) {
        if (blockEntity == null) {
            return false;
        }
        Class<?> current = blockEntity.getClass();
        while (current != null) {
            String name = current.getName();
            if (name.equals("net.minecraft.world.level.block.entity.SpawnerBlockEntity") || name.endsWith("SpawnerBlockEntity")) {
                return true;
            }
            current = current.getSuperclass();
        }
        return false;
    }

    private static boolean isClientSide(Object level) {
        Boolean method = invokeBooleanNoArg(level, "isClientSide", "isClient", "isClientSide");
        if (method != null) {
            return method;
        }

        try {
            Field field = level.getClass().getField("isClientSide");
            if (field.getType() == boolean.class || field.getType() == Boolean.class) {
                field.setAccessible(true);
                Object value = field.get(level);
                if (value instanceof Boolean bool) {
                    return bool;
                }
            }
        } catch (Throwable ignored) {
            // Server-safe fallback.
        }
        return false;
    }

    private static boolean isCreative(Object player) {
        Boolean result = invokeBooleanNoArg(player, "isCreative", "isCreativeMode", "isCreativeModeEnabled");
        return result != null && result;
    }

    private static Boolean invokeBooleanNoArg(Object target, String... names) {
        if (target == null) {
            return null;
        }
        for (String name : names) {
            try {
                Method method = target.getClass().getMethod(name);
                if (method.getParameterCount() != 0) {
                    continue;
                }
                if (!(method.getReturnType() == boolean.class || method.getReturnType() == Boolean.class)) {
                    continue;
                }
                method.setAccessible(true);
                Object value = method.invoke(target);
                if (value instanceof Boolean bool) {
                    return bool;
                }
            } catch (Throwable ignored) {
                // Try next method.
            }
        }
        return null;
    }

    private static Object createSpawnerItemStack(Object state) {
        Object item = null;

        // Prefer the actual broken block item from the state.
        Object block = invokeNoArg(state, "getBlock");
        if (block != null) {
            item = invokeNoArg(block, "asItem");
        }

        // Fallback to Blocks.SPAWNER.asItem().
        if (item == null) {
            try {
                Class<?> blocks = Class.forName("net.minecraft.world.level.block.Blocks");
                Field spawnerField = blocks.getField("SPAWNER");
                Object spawnerBlock = spawnerField.get(null);
                item = invokeNoArg(spawnerBlock, "asItem");
            } catch (Throwable ignored) {
                // Give up below.
            }
        }

        if (item == null) {
            return null;
        }

        try {
            Class<?> itemStackClass = Class.forName("net.minecraft.world.item.ItemStack");
            for (Constructor<?> constructor : itemStackClass.getConstructors()) {
                Class<?>[] types = constructor.getParameterTypes();
                try {
                    if (types.length == 1 && types[0].isInstance(item)) {
                        constructor.setAccessible(true);
                        return constructor.newInstance(item);
                    }
                    if (types.length == 2 && types[0].isInstance(item) && types[1] == int.class) {
                        constructor.setAccessible(true);
                        return constructor.newInstance(item, 1);
                    }
                } catch (Throwable ignored) {
                    // Try next constructor.
                }
            }
        } catch (Throwable throwable) {
            System.out.println("[Spawner Plus] Could not construct spawner ItemStack: " + throwable);
        }
        return null;
    }

    private static Object invokeNoArg(Object target, String name) {
        if (target == null) {
            return null;
        }
        try {
            Method method = target.getClass().getMethod(name);
            if (method.getParameterCount() != 0) {
                return null;
            }
            method.setAccessible(true);
            return method.invoke(target);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void spawnItem(Object level, Object pos, Object stack) {
        double x = getPosInt(pos, "getX") + 0.5D;
        double y = getPosInt(pos, "getY") + 0.5D;
        double z = getPosInt(pos, "getZ") + 0.5D;

        try {
            Class<?> itemEntityClass = Class.forName("net.minecraft.world.entity.item.ItemEntity");
            Object itemEntity = null;
            for (Constructor<?> constructor : itemEntityClass.getConstructors()) {
                Class<?>[] types = constructor.getParameterTypes();
                if (types.length != 5) {
                    continue;
                }
                if (!types[0].isInstance(level) || !types[4].isInstance(stack)) {
                    continue;
                }
                try {
                    constructor.setAccessible(true);
                    itemEntity = constructor.newInstance(level, x, y, z, stack);
                    break;
                } catch (Throwable ignored) {
                    // Try next constructor.
                }
            }
            if (itemEntity == null) {
                System.out.println("[Spawner Plus] Could not construct ItemEntity for spawner drop.");
                return;
            }

            for (Method method : level.getClass().getMethods()) {
                if (!(method.getName().equals("addFreshEntity") || method.getName().equals("addEntity"))) {
                    continue;
                }
                if (method.getParameterCount() != 1 || !method.getParameterTypes()[0].isInstance(itemEntity)) {
                    continue;
                }
                method.setAccessible(true);
                method.invoke(level, itemEntity);
                return;
            }
            System.out.println("[Spawner Plus] Could not find level.addFreshEntity/addEntity for spawner drop.");
        } catch (Throwable throwable) {
            System.out.println("[Spawner Plus] Could not spawn Silk Touch spawner item: " + throwable);
        }
    }

    private static int getPosInt(Object pos, String methodName) {
        try {
            Method method = pos.getClass().getMethod(methodName);
            method.setAccessible(true);
            Object value = method.invoke(pos);
            if (value instanceof Number number) {
                return number.intValue();
            }
        } catch (Throwable ignored) {
            // Ignore.
        }
        return 0;
    }
}
