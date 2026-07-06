package pl.heavenxyz.spawnerplus;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Runtime-safe Looting detection.
 *
 * Minecraft 26.x mappings/APIs changed a lot between builds, so this class avoids
 * direct calls to EnchantmentHelper / Enchantments / ItemStack enchantment methods.
 * It tries multiple reflection paths and falls back to 0 if nothing is available.
 */
public final class LootingUtil {
    private static final Pattern LOOTING_NUMBER_AFTER = Pattern.compile("looting[^0-9]{0,80}(\\d+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern NUMBER_BEFORE_LOOTING = Pattern.compile("(\\d+)[^a-zA-Z0-9]{0,80}looting", Pattern.CASE_INSENSITIVE);

    private LootingUtil() {
    }

    public static int getLootingLevel(Entity killer, DamageSource damageSource) {
        int best = 0;

        best = Math.max(best, tryDirectLootingMethod(killer));
        best = Math.max(best, tryDirectLootingMethod(damageSource));

        Object weapon = tryDamageSourceWeapon(damageSource);
        best = Math.max(best, getLootingLevelFromStack(weapon));

        Object mainHand = tryMainHandStack(killer);
        best = Math.max(best, getLootingLevelFromStack(mainHand));

        return Math.max(0, best);
    }

    private static int tryDirectLootingMethod(Object object) {
        if (object == null) {
            return 0;
        }

        for (Method method : object.getClass().getMethods()) {
            String name = method.getName().toLowerCase(Locale.ROOT);
            if (!name.contains("looting")) {
                continue;
            }
            if (method.getParameterCount() != 0) {
                continue;
            }
            if (!(method.getReturnType() == int.class || method.getReturnType() == Integer.class)) {
                continue;
            }
            try {
                method.setAccessible(true);
                Object value = method.invoke(object);
                if (value instanceof Number number) {
                    return Math.max(0, number.intValue());
                }
            } catch (Throwable ignored) {
                // Try next method.
            }
        }
        return 0;
    }

    private static Object tryDamageSourceWeapon(DamageSource damageSource) {
        if (damageSource == null) {
            return null;
        }
        return invokeNoArgByNames(damageSource, "getWeaponItem", "getWeaponStack", "getItemStack");
    }

    private static Object tryMainHandStack(Entity killer) {
        if (killer == null) {
            return null;
        }

        Object stack = invokeNoArgByNames(killer, "getMainHandItem", "getMainHandStack", "getWeaponItem", "getWeaponStack");
        if (stack != null) {
            return stack;
        }

        // Fallback: find any no-arg method returning an ItemStack-like class with "hand" or "weapon" in the name.
        for (Method method : killer.getClass().getMethods()) {
            String name = method.getName().toLowerCase(Locale.ROOT);
            if (!(name.contains("hand") || name.contains("weapon"))) {
                continue;
            }
            if (method.getParameterCount() != 0) {
                continue;
            }
            try {
                method.setAccessible(true);
                Object value = method.invoke(killer);
                if (looksLikeItemStack(value)) {
                    return value;
                }
            } catch (Throwable ignored) {
                // Try next method.
            }
        }

        return null;
    }

    public static int getLootingLevelFromStack(Object stack) {
        if (!looksLikeItemStack(stack)) {
            return 0;
        }

        int best = 0;
        best = Math.max(best, tryEnchantmentHelper(stack));
        best = Math.max(best, tryKnownItemStackEnchantmentMethods(stack));
        best = Math.max(best, parseLootingFromInterestingObjects(stack));
        return Math.max(0, best);
    }

    private static int tryEnchantmentHelper(Object stack) {
        try {
            Class<?> helperClass = Class.forName("net.minecraft.world.item.enchantment.EnchantmentHelper");
            Object lootingKey = findLootingConstant();
            if (lootingKey == null) {
                return 0;
            }

            int best = 0;
            for (Method method : helperClass.getMethods()) {
                if (!Modifier.isStatic(method.getModifiers())) {
                    continue;
                }
                if (!(method.getReturnType() == int.class || method.getReturnType() == Integer.class)) {
                    continue;
                }
                if (method.getParameterCount() != 2) {
                    continue;
                }

                Class<?>[] types = method.getParameterTypes();
                Object[] args = new Object[2];

                if (types[0].isInstance(lootingKey) && types[1].isInstance(stack)) {
                    args[0] = lootingKey;
                    args[1] = stack;
                } else if (types[0].isInstance(stack) && types[1].isInstance(lootingKey)) {
                    args[0] = stack;
                    args[1] = lootingKey;
                } else {
                    continue;
                }

                try {
                    method.setAccessible(true);
                    Object value = method.invoke(null, args);
                    if (value instanceof Number number) {
                        best = Math.max(best, number.intValue());
                    }
                } catch (Throwable ignored) {
                    // Try next method.
                }
            }
            return Math.max(0, best);
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static Object findLootingConstant() {
        String[] classNames = {
                "net.minecraft.world.item.enchantment.Enchantments",
                "net.minecraft.world.item.enchantment.Enchantment"
        };

        for (String className : classNames) {
            try {
                Class<?> clazz = Class.forName(className);
                for (Field field : clazz.getFields()) {
                    if (!Modifier.isStatic(field.getModifiers())) {
                        continue;
                    }
                    String name = field.getName().toLowerCase(Locale.ROOT);
                    if (!(name.contains("looting") || name.contains("mob_loot"))) {
                        continue;
                    }
                    try {
                        field.setAccessible(true);
                        Object value = field.get(null);
                        if (value != null) {
                            return value;
                        }
                    } catch (Throwable ignored) {
                        // Try next field.
                    }
                }
            } catch (Throwable ignored) {
                // Try next class name.
            }
        }
        return null;
    }

    private static int tryKnownItemStackEnchantmentMethods(Object stack) {
        int best = 0;

        for (String methodName : new String[]{"getEnchantments", "getAllEnchantments", "getEnchantmentTags", "getTag", "getComponents"}) {
            Object value = invokeNoArgByNames(stack, methodName);
            best = Math.max(best, extractLootingLevel(value, 0, new IdentityHashMap<>()));
        }

        return Math.max(0, best);
    }

    private static int parseLootingFromInterestingObjects(Object stack) {
        int best = 0;
        try {
            best = Math.max(best, parseLootingText(String.valueOf(stack)));
        } catch (Throwable ignored) {
            // Ignore.
        }
        return best;
    }

    private static int extractLootingLevel(Object object, int depth, Map<Object, Boolean> visited) {
        if (object == null || depth > 4 || visited.containsKey(object)) {
            return 0;
        }
        visited.put(object, Boolean.TRUE);

        int best = parseLootingText(String.valueOf(object));

        if (object instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                int keyLevel = parseLootingText(String.valueOf(entry.getKey()));
                int valueLevel = parseLootingText(String.valueOf(entry.getValue()));
                if (keyLevel > 0 && entry.getValue() instanceof Number number) {
                    best = Math.max(best, number.intValue());
                } else {
                    best = Math.max(best, Math.max(keyLevel, valueLevel));
                }
            }
            return Math.max(0, best);
        }

        if (object instanceof Iterable<?> iterable) {
            for (Object element : iterable) {
                best = Math.max(best, extractLootingLevel(element, depth + 1, visited));
            }
            return Math.max(0, best);
        }

        // Common collection-like methods, including entrySet() on enchantment maps/components.
        for (String name : new String[]{"entrySet", "keySet", "values", "toList"}) {
            Object nested = invokeNoArgByNames(object, name);
            best = Math.max(best, extractLootingLevel(nested, depth + 1, visited));
        }

        // Some entries expose getKey()/getValue(). If key is looting and value is a number, use it.
        Object key = invokeNoArgByNames(object, "getKey", "key");
        Object value = invokeNoArgByNames(object, "getValue", "value");
        if (key != null || value != null) {
            int keyTextLevel = parseLootingText(String.valueOf(key));
            if (keyTextLevel > 0 && value instanceof Number number) {
                best = Math.max(best, number.intValue());
            } else {
                best = Math.max(best, keyTextLevel);
                best = Math.max(best, parseLootingText(String.valueOf(value)));
            }
        }

        // Last fallback: inspect private fields. This helps with ItemEnchantments and
        // modded component wrappers where the public API does not expose entrySet().
        Class<?> current = object.getClass();
        while (current != null && current != Object.class) {
            for (Field field : current.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                    Object fieldValue = field.get(object);
                    String fieldName = field.getName();
                    int fieldNameLevel = parseLootingText(fieldName);
                    if (fieldNameLevel > 0 && fieldValue instanceof Number number) {
                        best = Math.max(best, number.intValue());
                    } else {
                        best = Math.max(best, fieldNameLevel);
                        best = Math.max(best, extractLootingLevel(fieldValue, depth + 1, visited));
                    }
                } catch (Throwable ignored) {
                    // Try next field.
                }
            }
            current = current.getSuperclass();
        }

        return Math.max(0, best);
    }

    private static int parseLootingText(String text) {
        if (text == null) {
            return 0;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        if (!lower.contains("looting") && !lower.contains("mob_loot")) {
            return 0;
        }

        int best = 1;
        best = Math.max(best, maxMatch(LOOTING_NUMBER_AFTER, lower));
        best = Math.max(best, maxMatch(NUMBER_BEFORE_LOOTING, lower));
        return best;
    }

    private static int maxMatch(Pattern pattern, String text) {
        int best = 0;
        Matcher matcher = pattern.matcher(text);
        while (matcher.find()) {
            try {
                best = Math.max(best, Integer.parseInt(matcher.group(1)));
            } catch (Throwable ignored) {
                // Ignore this match.
            }
        }
        return best;
    }

    private static Object invokeNoArgByNames(Object target, String... names) {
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
                    // Try next class/name.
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
                // Try next method.
            }
        }
        return null;
    }

    private static boolean looksLikeItemStack(Object object) {
        return object != null && object.getClass().getName().equals("net.minecraft.world.item.ItemStack");
    }
}
