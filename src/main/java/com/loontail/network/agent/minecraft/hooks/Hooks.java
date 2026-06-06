package com.loontail.network.agent.minecraft.hooks;

import com.loontail.network.agent.minecraft.version.loader.LoaderNaming;

import com.loontail.network.agent.AgentLog;
import com.loontail.network.agent.minecraft.MappingTable;
import com.loontail.network.agent.minecraft.version.HookKind;
import com.loontail.network.agent.minecraft.version.HookSpec;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Translates version-independent {@link HookSpec}s into the obfuscated
 * {@code internalClassName → methods} map the {@link ScreenTransformer} matches
 * against. This needs only the {@link MappingTable} (obfuscated class and method names
 * plus descriptors), not a class loader, so it runs in {@code premain} before
 * Minecraft's classes load.
 */
public final class Hooks {

    private Hooks() {
    }

    /**
     * Build the transformer target map for a profile's hooks. A hook whose class or
     * method is not present in the mappings (e.g. a candidate declaring-class that
     * doesn't declare the method on this version) is skipped, not fatal — so a
     * single missing input method disables only that input, never the whole UI.
     */
    public static Map<String, List<ScreenTransformer.Hook>> targets(LoaderNaming mappings,
                                                                    List<HookSpec> specs) {
        Map<String, List<ScreenTransformer.Hook>> targets = new HashMap<>();
        for (HookSpec spec : specs) {
            try {
                String instrumentInternal = mappings.runtimeClass(spec.instrumentClass()).replace('.', '/');
                String methodName = mappings.runtimeMethod(spec.declaringClass(), spec.signature());
                String descriptor = descriptor(mappings, spec.signature(), returnDescriptor(spec.kind()));
                ScreenTransformer.Hook hook =
                        new ScreenTransformer.Hook(methodName, descriptor, spec.kind());
                targets.computeIfAbsent(instrumentInternal, key -> new ArrayList<>()).add(hook);
            } catch (IllegalStateException unmapped) {
                AgentLog.HOOKS.debug("hook skipped (unmapped on this version): "
                        + spec.declaringClass() + "#" + spec.signature());
            }
        }
        return targets;
    }

    /** The obfuscated JVM descriptor for {@code (params)returnDescriptor}. */
    private static String descriptor(LoaderNaming mappings, String signature, String returnDescriptor) {
        int open = signature.indexOf('(');
        int close = signature.indexOf(')');
        String inside = signature.substring(open + 1, close).trim();
        StringBuilder descriptor = new StringBuilder("(");
        if (!inside.isEmpty()) {
            for (String param : inside.split(",")) {
                descriptor.append(typeDescriptor(mappings, param.trim()));
            }
        }
        return descriptor.append(')').append(returnDescriptor).toString();
    }

    /** The injected hooks are {@code void}, except the input guards which return boolean. */
    private static String returnDescriptor(HookKind kind) {
        return switch (kind) {
            case MOUSE_CLICK, MOUSE_SCROLL, KEY_PRESS, CHAR_TYPED -> "Z";
            default -> "V";
        };
    }

    private static String typeDescriptor(LoaderNaming mappings, String mojType) {
        switch (mojType) {
            case "int": return "I";
            case "long": return "J";
            case "float": return "F";
            case "double": return "D";
            case "boolean": return "Z";
            case "byte": return "B";
            case "char": return "C";
            case "short": return "S";
            case "void": return "V";
            default:
                if (mojType.endsWith("[]")) {
                    return "[" + typeDescriptor(mappings, mojType.substring(0, mojType.length() - 2));
                }
                return "L" + internalName(mappings, mojType) + ";";
        }
    }

    private static String internalName(LoaderNaming mappings, String mojType) {
        if (mojType.startsWith("java.") || mojType.startsWith("javax.")) {
            return mojType.replace('.', '/');
        }
        try {
            return mappings.runtimeClass(mojType).replace('.', '/');
        } catch (IllegalStateException unmapped) {
            return mojType.replace('.', '/');
        }
    }
}
