package pl.heavenxyz.spawnerplus;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Map;

/** Runtime-safe Silk Touch detection.
 *  Avoids direct EnchantmentHelper/Enchantments calls because MC 26.x mappings can differ.
 */
public final class SilkTouchUtil {
    private SilkTouchUtil() {
    }

    public static boolean hasSilkTouchOnMainHand(Object player) {
        Object stack = tryMainHandStack(player);
        return hasSilkTouch(stack);
    }

    public static boolean hasSilkTouch(Object stack) {
        if (!looksLikeItemStack(stack)) {
            return false;
        }

        if (tryEnchantmentHelper(stack)) {
            return true;
        }

        if (tryKnownItemStackEnchantmentMethods(stack)) {
            return true;
        }

        return parseSilkTouchFromText(String.valueOf(stack));
    }

    private static Object tryMainHandStack(Object player) {
        if (player == null) {
            return null;
        }

        Object stack = invokeNoArgByNames(player, "getMainHandItem", "getMainHandStack", "getWeaponItem", "getWeaponStack");
        if (looksLikeItemStack(stack)) {
            return stack;
        }

        for (Method method : player.getClass().getMethods()) {
            String name = method.getName().toLowerCase(Locale.ROOT);
            if (!(name.contains("hand") || name.contains("weapon"))) {
                continue;
            }
            if (method.getParameterCount() != 0) {
                continue;
            }
            try {
                method.setAccessible(true);
                Object value = method.invoke(player);
                if (looksLikeItemStack(value)) {
                    return value;
                }
            } catch (Throwable ignored) {
                // Try next method.
            }
        }

        return null;
    }

    private static boolean tryEnchantmentHelper(Object stack) {
        try {
            Class<?> helperClass = Class.forName("net.minecraft.world.item.enchantment.EnchantmentHelper");
            Object silkKey = findSilkTouchConstant();
            if (silkKey == null) {
                return false;
            }

            for (Method method : helperClass.getMethods()) {
                if (!Modifier.isStatic(method.getModifiers())) {
                    continue;
                }
                if (method.getParameterCount() != 2) {
                    continue;
                }

                Class<?>[] types = method.getParameterTypes();
                Object[] args = new Object[2];
                if (types[0].isInstance(silkKey) && types[1].isInstance(stack)) {
                    args[0] = silkKey;
                    args[1] = stack;
                } else if (types[0].isInstance(stack) && types[1].isInstance(silkKey)) {
                    args[0] = stack;
                    args[1] = silkKey;
                } else {
                    continue;
                }

                try {
                    method.setAccessible(true);
                    Object value = method.invoke(null, args);
                    if (value instanceof Boolean bool && bool) {
                        return true;
                    }
                    if (value instanceof Number number && number.intValue() > 0) {
                        return true;
                    }
                } catch (Throwable ignored) {
                    // Try next method.
                }
            }
        } catch (Throwable ignored) {
            // Fall back to component/tag parsing.
        }
        return false;
    }

    private static Object findSilkTouchConstant() {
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
                    if (!(name.contains("silk") || name.contains("silk_touch") || name.contains("silktouch"))) {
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
                // Try next class.
            }
        }
        return null;
    }

    private static boolean tryKnownItemStackEnchantmentMethods(Object stack) {
        for (String methodName : new String[]{"getEnchantments", "getAllEnchantments", "getEnchantmentTags", "getTag", "getComponents", "getComponentsPatch"}) {
            Object value = invokeNoArgByNames(stack, methodName);
            if (extractSilkTouch(value, 0, new IdentityHashMap<>())) {
                return true;
            }
        }
        return false;
    }

    private static boolean extractSilkTouch(Object object, int depth, Map<Object, Boolean> visited) {
        if (object == null || depth > 5 || visited.containsKey(object)) {
            return false;
        }
        visited.put(object, Boolean.TRUE);

        if (parseSilkTouchFromText(String.valueOf(object))) {
            return true;
        }

        if (object instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (parseSilkTouchFromText(String.valueOf(entry.getKey()))) {
                    Object value = entry.getValue();
                    if (!(value instanceof Number number) || number.intValue() > 0) {
                        return true;
                    }
                }
                if (extractSilkTouch(entry.getKey(), depth + 1, visited) || extractSilkTouch(entry.getValue(), depth + 1, visited)) {
                    return true;
                }
            }
            return false;
        }

        if (object instanceof Iterable<?> iterable) {
            for (Object element : iterable) {
                if (extractSilkTouch(element, depth + 1, visited)) {
                    return true;
                }
            }
            return false;
        }

        for (String name : new String[]{"entrySet", "keySet", "values", "toList", "asMap"}) {
            Object nested = invokeNoArgByNames(object, name);
            if (extractSilkTouch(nested, depth + 1, visited)) {
                return true;
            }
        }

        Object key = invokeNoArgByNames(object, "getKey", "key");
        Object value = invokeNoArgByNames(object, "getValue", "value");
        return extractSilkTouch(key, depth + 1, visited) || extractSilkTouch(value, depth + 1, visited);
    }

    private static boolean parseSilkTouchFromText(String text) {
        if (text == null) {
            return false;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        return lower.contains("silk_touch")
                || lower.contains("silk touch")
                || lower.contains("silktouch")
                || lower.contains("minecraft:silk_touch");
    }

    private static Object invokeNoArgByNames(Object target, String... names) {
        if (target == null) {
            return null;
        }
        for (String name : names) {
            try {
                Method method = target.getClass().getMethod(name);
                if (method.getParameterCount() != 0) {
                    continue;
                }
                method.setAccessible(true);
                return method.invoke(target);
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
