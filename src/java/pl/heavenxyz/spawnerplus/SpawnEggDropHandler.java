package pl.heavenxyz.spawnerplus;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class SpawnEggDropHandler {
    private static final long DROP_ONCE_WINDOW_MS = 5000L;
    private static final Map<Integer, Long> DROPPED_RECENTLY = new ConcurrentHashMap<>();
    private static final Map<String, Object> SPAWN_EGG_CACHE = new ConcurrentHashMap<>();
    private static final Set<String> FAILED_SPAWN_EGG_LOOKUPS = ConcurrentHashMap.newKeySet();
    private static final Map<Class<?>, Method> SERVER_EXECUTE_METHOD_CACHE = new ConcurrentHashMap<>();
    private static final ScheduledExecutorService DEFERRED_DROP_EXECUTOR = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "Spawner Plus Deferred Drops");
        thread.setDaemon(true);
        return thread;
    });
    private static volatile boolean deathEventRegistered = false;
    private static final Pattern ENTITY_ID_PATTERN = Pattern.compile("(?:entity\\.minecraft\\.|minecraft:)([a-z0-9_./-]+)");

    private SpawnEggDropHandler() {
    }

    public static void registerDeathEventFallback() {
        if (deathEventRegistered) {
            return;
        }
        deathEventRegistered = true;

        boolean registered = registerFabricEvent(
                "net.fabricmc.fabric.api.entity.event.v1.ServerEntityCombatEvents",
                "AFTER_KILLED_OTHER_ENTITY",
                "net.fabricmc.fabric.api.entity.event.v1.ServerEntityCombatEvents$AfterKilledOtherEntity",
                "fabric_after_killed_other_entity"
        );

        if (!registered) {
            System.out.println("[Spawner Plus] Could not register Fabric post-kill event. Spawn egg drops will not run until this is fixed.");
        }
    }

    private static boolean registerFabricEvent(String eventsClassName, String fieldName, String preferredListenerClassName, String source) {
        try {
            Class<?> eventsClass = Class.forName(eventsClassName);
            Field field = eventsClass.getField(fieldName);
            field.setAccessible(true);
            Object event = field.get(null);
            if (event == null) {
                return false;
            }

            Class<?> listenerType = resolveListenerType(preferredListenerClassName, field, event);
            if (listenerType == null || !listenerType.isInterface()) {
                return false;
            }

            Method registerMethod = findRegisterMethod(event, listenerType);
            if (registerMethod == null) {
                return false;
            }

            InvocationHandler handler = (proxy, method, args) -> {
                if (method.getDeclaringClass() == Object.class) {
                    return switch (method.getName()) {
                        case "toString" -> "SpawnerPlusPostKillListener(" + source + ")";
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == (args == null || args.length == 0 ? null : args[0]);
                        default -> null;
                    };
                }

                handlePostKillEventArgs(args, source);

                Class<?> returnType = method.getReturnType();
                if (returnType == boolean.class || returnType == Boolean.class) {
                    return true;
                }
                if (returnType == int.class || returnType == Integer.class) {
                    return 0;
                }
                return null;
            };

            Object listener = java.lang.reflect.Proxy.newProxyInstance(listenerType.getClassLoader(), new Class<?>[]{listenerType}, handler);
            registerMethod.setAccessible(true);
            registerMethod.invoke(event, listener);
            System.out.println("[Spawner Plus] Registered Fabric post-kill event: " + eventsClassName + "." + fieldName);
            return true;
        } catch (Throwable throwable) {
            System.out.println("[Spawner Plus] Could not register Fabric post-kill event " + eventsClassName + "." + fieldName + ": " + throwable);
            return false;
        }
    }

    private static Method findRegisterMethod(Object event, Class<?> listenerType) {
        Method fallback = null;
        for (Method method : event.getClass().getMethods()) {
            if (!method.getName().equals("register") || method.getParameterCount() != 1) {
                continue;
            }
            Class<?> parameter = method.getParameterTypes()[0];
            if (parameter.isAssignableFrom(listenerType) || parameter == Object.class) {
                return method;
            }
            fallback = method;
        }
        return fallback;
    }

    private static Class<?> resolveListenerType(String preferredListenerClassName, Field field, Object event) {
        try {
            Class<?> preferred = Class.forName(preferredListenerClassName);
            if (preferred.isInterface()) {
                return preferred;
            }
        } catch (Throwable ignored) {
        }

        try {
            java.lang.reflect.Type genericType = field.getGenericType();
            if (genericType instanceof java.lang.reflect.ParameterizedType parameterizedType) {
                java.lang.reflect.Type[] args = parameterizedType.getActualTypeArguments();
                if (args.length == 1) {
                    Class<?> fromGeneric = typeToClass(args[0]);
                    if (fromGeneric != null && fromGeneric.isInterface()) {
                        return fromGeneric;
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        try {
            Method invokerMethod = event.getClass().getMethod("invoker");
            Object invoker = invokerMethod.invoke(event);
            if (invoker != null) {
                for (Class<?> iface : invoker.getClass().getInterfaces()) {
                    if (!iface.getName().startsWith("java.")) {
                        return iface;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Class<?> typeToClass(java.lang.reflect.Type type) {
        if (type instanceof Class<?> clazz) {
            return clazz;
        }
        if (type instanceof java.lang.reflect.ParameterizedType parameterizedType && parameterizedType.getRawType() instanceof Class<?> clazz) {
            return clazz;
        }
        return null;
    }

    private static void handlePostKillEventArgs(Object[] args, String source) {
        if (args == null || args.length == 0) {
            return;
        }

        ServerLevel level = null;
        DamageSource damageSource = null;
        LivingEntity killed = null;
        Entity killer = null;

        for (Object arg : args) {
            if (arg instanceof ServerLevel serverLevel) {
                level = serverLevel;
            } else if (arg instanceof DamageSource ds) {
                damageSource = ds;
            }
        }

        for (Object arg : args) {
            if (arg instanceof LivingEntity living && !(living instanceof Player)) {
                killed = living;
                break;
            }
        }
        if (killed == null) {
            return;
        }

        for (Object arg : args) {
            if (arg instanceof Entity entity && entity != killed) {
                killer = entity;
                if (entity instanceof Player || entity instanceof ServerPlayer) {
                    break;
                }
            }
        }

        enqueuePostKillProcessing(killed, level, damageSource, killer, source);
    }

    private static void enqueuePostKillProcessing(LivingEntity killed, ServerLevel explicitLevel, DamageSource damageSource, Entity explicitKiller, String source) {
        ServerLevel level = explicitLevel != null ? explicitLevel : getServerLevel(killed);
        if (level == null) {
            return;
        }

        Object server = invokeNoArg(level, "getServer", "server");
        if (server == null) {
            return;
        }

        DEFERRED_DROP_EXECUTOR.schedule(() -> executeOnServer(server, () -> tryDropSpawnEgg(killed, level, damageSource, explicitKiller, source)), 25L, TimeUnit.MILLISECONDS);
    }

    private static void executeOnServer(Object server, Runnable task) {
        Method method = SERVER_EXECUTE_METHOD_CACHE.computeIfAbsent(server.getClass(), SpawnEggDropHandler::findServerExecuteMethod);
        if (method == null) {
            return;
        }
        try {
            method.invoke(server, task);
        } catch (Throwable throwable) {
            System.out.println("[Spawner Plus] Could not queue deferred spawn egg drop on server thread: " + throwable);
        }
    }

    private static Method findServerExecuteMethod(Class<?> serverClass) {
        for (Method method : allMethods(serverClass)) {
            if (!method.getName().equals("execute") || method.getParameterCount() != 1 || method.getParameterTypes()[0] != Runnable.class) {
                continue;
            }
            try {
                method.setAccessible(true);
                return method;
            } catch (Throwable ignored) {
                // Try next.
            }
        }
        return null;
    }

    private static void tryDropSpawnEgg(LivingEntity killed, ServerLevel explicitLevel, DamageSource damageSource, Entity explicitKiller, String source) {
        try {
            SpawnerPlusConfig config = SpawnerPlus.config();

            if (killed instanceof Player) {
                return;
            }
            if (!(killed instanceof Mob)) {
                return;
            }

            ServerLevel level = explicitLevel != null ? explicitLevel : getServerLevel(killed);
            if (level == null) {
                return;
            }

            Entity killer = explicitKiller != null ? explicitKiller : findPlayerKiller(killed, damageSource);
            boolean playerKill = killer instanceof ServerPlayer || killer instanceof Player;
            boolean forcedTest = config.spawnEggDropChance() >= 1.0D || config.spawnEggDropChancePerLootingLevel() >= 1.0D;
            if (config.requirePlayerKill() && !playerKill && !forcedTest) {
                return;
            }

            if (!config.dropEggsFromSpawnerMobs() && isPersistenceRequired(killed)) {
                return;
            }

            if (alreadyDroppedFor(killed)) {
                return;
            }

            double baseChance = Math.max(0.0D, Math.min(1.0D, config.spawnEggDropChance()));
            double bonusPerLootingLevel = Math.max(0.0D, config.spawnEggDropChancePerLootingLevel());
            int maxBonusLevel = Math.max(0, config.maxLootingBonusLevel());
            double maxChance = Math.max(0.0D, Math.min(1.0D, baseChance + (maxBonusLevel * bonusPerLootingLevel)));
            double roll = Math.random();
            if (maxChance <= 0.0D || roll >= maxChance) {
                return;
            }
            if (roll >= baseChance) {
                int lootingLevel = LootingUtil.getLootingLevel(killer, damageSource);
                int countedLootingLevel = Math.min(Math.max(0, lootingLevel), maxBonusLevel);
                double finalChance = Math.max(0.0D, Math.min(1.0D, baseChance + (countedLootingLevel * bonusPerLootingLevel)));
                if (roll >= finalChance) {
                    return;
                }
            }

            String spawnEggPath = entityToSpawnEggPath(killed);
            if (spawnEggPath == null) {
                System.out.println("[Spawner Plus] Spawn egg drop skipped: no entity id for " + killed.getClass().getName());
                return;
            }

            double x = safeDouble(killed, 0.0D, "getX", "x");
            double y = safeDouble(killed, 0.0D, "getY", "y") + 0.25D;
            double z = safeDouble(killed, 0.0D, "getZ", "z");

            markDropped(killed);
            enqueueDrop(level, spawnEggPath, x, y, z, source);
        } catch (Throwable throwable) {
            System.out.println("[Spawner Plus] Spawn egg drop failed safely: " + throwable);
        }
    }

    private static void enqueueDrop(ServerLevel level, String spawnEggPath, double x, double y, double z, String source) {
        Runnable task = () -> dropNow(level, spawnEggPath, x, y, z, source);

        Object server = invokeNoArg(level, "getServer", "server");
        if (server != null) {
            for (Method method : allMethods(server.getClass())) {
                if (!method.getName().equals("execute") || method.getParameterCount() != 1 || method.getParameterTypes()[0] != Runnable.class) {
                    continue;
                }
                try {
                    method.setAccessible(true);
                    method.invoke(server, task);
                    return;
                } catch (Throwable ignored) {
                    // Fallback below.
                }
            }
        }

        task.run();
    }

    private static void dropNow(ServerLevel level, String spawnEggPath, double x, double y, double z, String source) {
        try {
            Object egg = findSpawnEggItem(spawnEggPath);
            if (egg == null) {
                System.out.println("[Spawner Plus] No spawn egg item found for: minecraft:" + spawnEggPath + " source=" + source);
                return;
            }

            Object stack = createItemStack(egg);
            if (stack == null) {
                System.out.println("[Spawner Plus] Could not create ItemStack for spawn egg: " + egg + " class=" + egg.getClass().getName());
                return;
            }

            Object itemEntity = createItemEntity(level, x, y, z, stack);
            if (itemEntity == null) {
                System.out.println("[Spawner Plus] Could not create ItemEntity for spawn egg: " + egg);
                return;
            }

            if (!addFreshEntity(level, itemEntity)) {
                System.out.println("[Spawner Plus] Could not add spawn egg ItemEntity to level: " + egg);
            }
        } catch (Throwable throwable) {
            System.out.println("[Spawner Plus] Queued spawn egg drop failed safely: " + throwable);
        }
    }

    private static ServerLevel getServerLevel(LivingEntity killed) {
        Object rawLevel = invokeNoArg(killed, "level", "getLevel", "getCommandSenderWorld");
        if (rawLevel instanceof ServerLevel serverLevel) {
            return serverLevel;
        }
        return null;
    }

    private static String entityToSpawnEggPath(LivingEntity killed) {
        Object entityType = invokeNoArg(killed, "getType", "type");
        if (entityType == null) {
            return null;
        }
        return entityTypeToSpawnEggPath(entityType);
    }

    private static String entityTypeToSpawnEggPath(Object entityType) {
        String text = String.valueOf(entityType).toLowerCase(Locale.ROOT);
        String path = null;

        Matcher matcher = ENTITY_ID_PATTERN.matcher(text);
        while (matcher.find()) {
            path = matcher.group(1);
        }

        if (path == null || path.isBlank()) {
            path = text;
            int slashIndex = path.lastIndexOf('/');
            if (slashIndex >= 0 && slashIndex + 1 < path.length()) {
                path = path.substring(slashIndex + 1);
            }
            int dotIndex = path.lastIndexOf('.');
            if (dotIndex >= 0 && dotIndex + 1 < path.length()) {
                path = path.substring(dotIndex + 1);
            }
            int colonIndex = path.lastIndexOf(':');
            if (colonIndex >= 0 && colonIndex + 1 < path.length()) {
                path = path.substring(colonIndex + 1);
            }
        }

        path = path.replaceAll("[^a-z0-9_./-]", "");
        if (path.contains("/")) {
            path = path.substring(path.lastIndexOf('/') + 1);
        }
        if (path.isBlank()) {
            return null;
        }
        return path.endsWith("_spawn_egg") ? path : path + "_spawn_egg";
    }

    private static boolean isPersistenceRequired(LivingEntity killed) {
        Object value = invokeNoArg(killed, "isPersistenceRequired", "requiresCustomPersistence", "isPersistent");
        return value instanceof Boolean bool && bool;
    }

    private static Object findSpawnEggItem(String spawnEggPath) {
        if (spawnEggPath == null || spawnEggPath.isBlank()) {
            return null;
        }
        String key = spawnEggPath.toLowerCase(Locale.ROOT);
        Object cached = SPAWN_EGG_CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        if (FAILED_SPAWN_EGG_LOOKUPS.contains(key)) {
            return null;
        }

        Object found = findSpawnEggItemByFieldName(key);
        if (found == null) {
            found = findSpawnEggItemByRegistryId(key);
        }
        if (found == null) {
            found = findSpawnEggItemByScanningItems(key);
        }

        if (found != null) {
            SPAWN_EGG_CACHE.put(key, found);
        } else {
            FAILED_SPAWN_EGG_LOOKUPS.add(key);
        }
        return found;
    }

    private static Object findSpawnEggItemByFieldName(String spawnEggPath) {
        try {
            Class<?> itemsClass = Class.forName("net.minecraft.world.item.Items");
            String fieldName = spawnEggPath.toUpperCase(Locale.ROOT);
            try {
                Field exact = itemsClass.getField(fieldName);
                exact.setAccessible(true);
                Object item = exact.get(null);
                if (item != null) {
                    return item;
                }
            } catch (Throwable ignored) {
                // Scan below.
            }

            for (Field field : itemsClass.getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                String name = field.getName().toLowerCase(Locale.ROOT);
                if (!name.equals(spawnEggPath) && !name.endsWith(spawnEggPath) && !name.contains(spawnEggPath)) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                    Object item = field.get(null);
                    if (item != null) {
                        return item;
                    }
                } catch (Throwable ignored) {
                    // Try next field.
                }
            }
        } catch (Throwable ignored) {
            // No Items class/path.
        }
        return null;
    }

    private static Object findSpawnEggItemByRegistryId(String spawnEggPath) {
        Object resourceLocation = createResourceLocation("minecraft", spawnEggPath);
        if (resourceLocation == null) {
            return null;
        }
        Object itemRegistry = findItemRegistry();
        if (itemRegistry == null) {
            return null;
        }
        for (Method method : allMethods(itemRegistry.getClass())) {
            if (method.getParameterCount() != 1 || !method.getParameterTypes()[0].isInstance(resourceLocation)) {
                continue;
            }
            String name = method.getName().toLowerCase(Locale.ROOT);
            if (!(name.equals("get") || name.equals("getvalue") || name.equals("getoptional") || name.equals("getholder") || name.contains("get"))) {
                continue;
            }
            try {
                method.setAccessible(true);
                Object value = unwrapOptionalOrHolder(method.invoke(itemRegistry, resourceLocation));
                if (value != null && itemDebugText(value).toLowerCase(Locale.ROOT).contains(spawnEggPath)) {
                    return value;
                }
            } catch (Throwable ignored) {
                // Try next.
            }
        }
        return null;
    }

    private static Object findSpawnEggItemByScanningItems(String spawnEggPath) {
        try {
            Class<?> itemsClass = Class.forName("net.minecraft.world.item.Items");
            for (Field field : itemsClass.getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                    Object item = field.get(null);
                    if (item != null && itemDebugText(item).toLowerCase(Locale.ROOT).contains(spawnEggPath)) {
                        return item;
                    }
                } catch (Throwable ignored) {
                    // Try next.
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Object findItemRegistry() {
        try {
            Class<?> registriesClass = Class.forName("net.minecraft.core.registries.BuiltInRegistries");
            for (String fieldName : new String[]{"ITEM", "ITEMS"}) {
                try {
                    Field field = registriesClass.getField(fieldName);
                    field.setAccessible(true);
                    Object value = field.get(null);
                    if (value != null) {
                        return value;
                    }
                } catch (Throwable ignored) {
                }
            }
            for (Field field : registriesClass.getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                    Object value = field.get(null);
                    if (value != null) {
                        String text = (field.getName() + " " + value.getClass().getName() + " " + value).toLowerCase(Locale.ROOT);
                        if (text.contains("item") && text.contains("registr")) {
                            return value;
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Object createResourceLocation(String namespace, String path) {
        try {
            Class<?> rlClass = Class.forName("net.minecraft.resources.ResourceLocation");
            for (String methodName : new String[]{"fromNamespaceAndPath", "of", "parse", "tryParse"}) {
                for (Method method : allMethods(rlClass)) {
                    if (!Modifier.isStatic(method.getModifiers()) || !method.getName().equals(methodName)) {
                        continue;
                    }
                    Class<?>[] types = method.getParameterTypes();
                    try {
                        method.setAccessible(true);
                        if (types.length == 2 && types[0] == String.class && types[1] == String.class) {
                            return method.invoke(null, namespace, path);
                        }
                        if (types.length == 1 && types[0] == String.class) {
                            return method.invoke(null, namespace + ":" + path);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }
            for (Constructor<?> constructor : rlClass.getDeclaredConstructors()) {
                Class<?>[] types = constructor.getParameterTypes();
                try {
                    constructor.setAccessible(true);
                    if (types.length == 2 && types[0] == String.class && types[1] == String.class) {
                        return constructor.newInstance(namespace, path);
                    }
                    if (types.length == 1 && types[0] == String.class) {
                        return constructor.newInstance(namespace + ":" + path);
                    }
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Object unwrapOptionalOrHolder(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof java.util.Optional<?> optional) {
            return optional.orElse(null);
        }
        for (String methodName : new String[]{"value", "get", "getValue"}) {
            Object unwrapped = invokeNoArg(value, methodName);
            if (unwrapped != null && unwrapped != value) {
                return unwrapped;
            }
        }
        return value;
    }

    private static String itemDebugText(Object item) {
        StringBuilder builder = new StringBuilder();
        builder.append(item);
        builder.append(' ').append(item.getClass().getName());
        for (String methodName : new String[]{"getDescriptionId", "getName", "getDefaultDescription", "getHoverName", "builtInRegistryHolder"}) {
            Object value = invokeNoArg(item, methodName);
            if (value != null) {
                builder.append(' ').append(value);
            }
        }
        return builder.toString();
    }

    private static Object createItemStack(Object item) {
        try {
            Class<?> stackClass = Class.forName("net.minecraft.world.item.ItemStack");
            for (Constructor<?> constructor : stackClass.getConstructors()) {
                Class<?>[] types = constructor.getParameterTypes();
                try {
                    if (types.length == 1 && types[0].isInstance(item)) {
                        constructor.setAccessible(true);
                        return constructor.newInstance(item);
                    }
                    if (types.length == 2 && types[0].isInstance(item) && isIntType(types[1])) {
                        constructor.setAccessible(true);
                        return constructor.newInstance(item, 1);
                    }
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Object createItemEntity(ServerLevel level, double x, double y, double z, Object stack) {
        try {
            Class<?> itemEntityClass = Class.forName("net.minecraft.world.entity.item.ItemEntity");
            for (Constructor<?> constructor : itemEntityClass.getConstructors()) {
                Class<?>[] types = constructor.getParameterTypes();
                if (types.length < 5) {
                    continue;
                }
                if (!types[0].isInstance(level) || !isDoubleType(types[1]) || !isDoubleType(types[2]) || !isDoubleType(types[3]) || !types[4].isInstance(stack)) {
                    continue;
                }
                try {
                    constructor.setAccessible(true);
                    return constructor.newInstance(level, x, y, z, stack);
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static boolean addFreshEntity(ServerLevel level, Object itemEntity) {
        for (Method method : allMethods(level.getClass())) {
            if (!method.getName().equals("addFreshEntity") || method.getParameterCount() != 1) {
                continue;
            }
            if (!method.getParameterTypes()[0].isInstance(itemEntity)) {
                continue;
            }
            try {
                method.setAccessible(true);
                Object value = method.invoke(level, itemEntity);
                return !(value instanceof Boolean bool) || bool;
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    private static Entity findPlayerKiller(LivingEntity killed, DamageSource damageSource) {
        Entity fromSource = invokeEntityGetter(damageSource, "getEntity", "getDirectEntity", "getCausingEntity", "getAttacker");
        if (fromSource instanceof ServerPlayer || fromSource instanceof Player) {
            return fromSource;
        }
        Entity killCredit = invokeEntityGetter(killed, "getKillCredit", "getLastHurtByMob", "getLastAttacker", "getLastHurtByPlayer");
        if (killCredit instanceof ServerPlayer || killCredit instanceof Player) {
            return killCredit;
        }
        return fromSource != null ? fromSource : killCredit;
    }

    private static Entity invokeEntityGetter(Object target, String... names) {
        Object value = invokeNoArg(target, names);
        if (value instanceof Entity entity) {
            return entity;
        }
        return null;
    }

    private static Object invokeNoArg(Object target, String... names) {
        if (target == null) {
            return null;
        }
        for (String name : names) {
            Class<?> current = target.getClass();
            while (current != null) {
                try {
                    Method method = current.getDeclaredMethod(name);
                    if (method.getParameterCount() == 0) {
                        method.setAccessible(true);
                        return method.invoke(target);
                    }
                } catch (Throwable ignored) {
                }
                current = current.getSuperclass();
            }
            try {
                Method method = target.getClass().getMethod(name);
                if (method.getParameterCount() == 0) {
                    method.setAccessible(true);
                    return method.invoke(target);
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static double safeDouble(Object target, double fallback, String... names) {
        Object value = invokeNoArg(target, names);
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        return fallback;
    }

    private static boolean alreadyDroppedFor(LivingEntity entity) {
        int id = safeEntityId(entity);
        long now = System.currentTimeMillis();
        Long previous = DROPPED_RECENTLY.get(id);
        return previous != null && now - previous < DROP_ONCE_WINDOW_MS;
    }

    private static void markDropped(LivingEntity entity) {
        long now = System.currentTimeMillis();
        DROPPED_RECENTLY.put(safeEntityId(entity), now);
        DROPPED_RECENTLY.entrySet().removeIf(entry -> now - entry.getValue() > DROP_ONCE_WINDOW_MS);
    }

    private static int safeEntityId(LivingEntity entity) {
        Object value = invokeNoArg(entity, "getId", "id");
        if (value instanceof Number number) {
            return number.intValue();
        }
        return System.identityHashCode(entity);
    }

    private static boolean isDoubleType(Class<?> type) {
        return type == double.class || type == Double.class;
    }

    private static boolean isIntType(Class<?> type) {
        return type == int.class || type == Integer.class;
    }

    private static Method[] allMethods(Class<?> clazz) {
        java.util.LinkedHashMap<String, Method> methods = new java.util.LinkedHashMap<>();
        Class<?> current = clazz;
        while (current != null) {
            for (Method method : current.getDeclaredMethods()) {
                methods.putIfAbsent(method.getName() + java.util.Arrays.toString(method.getParameterTypes()), method);
            }
            current = current.getSuperclass();
        }
        for (Method method : clazz.getMethods()) {
            methods.putIfAbsent(method.getName() + java.util.Arrays.toString(method.getParameterTypes()), method);
        }
        return methods.values().toArray(new Method[0]);
    }
}
