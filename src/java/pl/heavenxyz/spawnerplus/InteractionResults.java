package pl.heavenxyz.spawnerplus;

import net.minecraft.world.InteractionResult;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Runtime-safe access to InteractionResult constants.
 *  MC/Fabric 26.x can expose InteractionResult differently from the compile-time stubs.
 *  Do not cast it to Enum and do not call Enum.name(); on the user's runtime this
 *  caused a VerifyError because InteractionResult is not assignable to java.lang.Enum.
 */
public final class InteractionResults {
    private static final List<Entry> VALUES = collectValues();
    private static final InteractionResult PASS = findPass();
    private static final InteractionResult SUCCESS = findSuccess();

    private InteractionResults() {
    }

    public static InteractionResult pass() {
        return PASS;
    }

    public static InteractionResult success() {
        return SUCCESS;
    }

    private static List<Entry> collectValues() {
        List<Entry> values = new ArrayList<>();

        try {
            Object[] constants = InteractionResult.class.getEnumConstants();
            if (constants != null) {
                for (Object constant : constants) {
                    if (constant instanceof InteractionResult result) {
                        add(values, String.valueOf(constant), result);
                    }
                }
            }
        } catch (Throwable throwable) {
            System.out.println("[Spawner Plus] InteractionResult enum constants unavailable: " + throwable);
        }

        try {
            for (Field field : InteractionResult.class.getDeclaredFields()) {
                int modifiers = field.getModifiers();
                if (!Modifier.isStatic(modifiers)) {
                    continue;
                }
                if (!InteractionResult.class.isAssignableFrom(field.getType())) {
                    continue;
                }
                field.setAccessible(true);
                Object value = field.get(null);
                if (value instanceof InteractionResult result) {
                    add(values, field.getName(), result);
                }
            }
        } catch (Throwable throwable) {
            System.out.println("[Spawner Plus] Could not inspect InteractionResult fields: " + throwable);
        }

        if (values.isEmpty()) {
            System.out.println("[Spawner Plus] Warning: no InteractionResult constants detected.");
        } else {
            System.out.println("[Spawner Plus] InteractionResult constants detected: " + values.size());
        }
        return values;
    }

    private static void add(List<Entry> values, String name, InteractionResult result) {
        for (Entry entry : values) {
            if (entry.result == result) {
                return;
            }
        }
        values.add(new Entry(name == null ? "" : name, result));
    }

    private static InteractionResult findPass() {
        InteractionResult named = findByText("pass", "try_with_empty", "trywithempty", "empty_hand", "emptyhand");
        if (named != null) {
            return named;
        }

        // Newer implementations commonly order values roughly as:
        // SUCCESS, SUCCESS_SERVER, CONSUME, CONSUME_PARTIAL, PASS, TRY_WITH_EMPTY_HAND, FAIL.
        InteractionResult fallback = byIndex(4);
        if (fallback != null) {
            return fallback;
        }

        // Older enum implementations: SUCCESS, PASS, FAIL.
        fallback = byIndex(1);
        if (fallback != null) {
            return fallback;
        }

        return byIndex(0);
    }

    private static InteractionResult findSuccess() {
        InteractionResult named = findByText("success", "sided_success", "success_server", "consume");
        if (named != null) {
            return named;
        }
        return byIndex(0);
    }

    private static InteractionResult byIndex(int index) {
        if (index < 0 || index >= VALUES.size()) {
            return null;
        }
        return VALUES.get(index).result;
    }

    private static InteractionResult findByText(String... needles) {
        for (Entry entry : VALUES) {
            String text = (entry.name + " " + String.valueOf(entry.result)).toLowerCase(Locale.ROOT);
            for (String needle : needles) {
                if (text.contains(needle)) {
                    return entry.result;
                }
            }
        }
        return null;
    }

    private static final class Entry {
        final String name;
        final InteractionResult result;

        Entry(String name, InteractionResult result) {
            this.name = name;
            this.result = result;
        }
    }
}
