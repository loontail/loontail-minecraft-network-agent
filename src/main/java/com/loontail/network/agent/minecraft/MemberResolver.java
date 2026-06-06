package com.loontail.network.agent.minecraft;

import com.loontail.network.agent.minecraft.version.loader.LoaderNaming;

import com.loontail.network.agent.AgentLog;
import com.loontail.network.agent.minecraft.version.FeatureGroup;
import com.loontail.network.agent.minecraft.version.MemberBinding;
import com.loontail.network.agent.minecraft.version.MemberRef;
import com.loontail.network.agent.minecraft.version.VersionProfile;

import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns a {@link VersionProfile}'s declarative {@link MemberBinding} table into a
 * {@link MinecraftBindings} of live reflective handles, using the {@link MappingTable}
 * to translate Mojmap names to the obfuscated runtime names and Minecraft's own
 * class loader to load the classes.
 *
 * <p>Resolution is grouped by {@link FeatureGroup}: {@link FeatureGroup#CORE} is
 * mandatory (a failure throws, disabling the in-game UI), while every other group
 * is best-effort — if it cannot bind on the running version only that feature is
 * dropped, with a logged warning, and the rest of the UI runs normally.
 */
final class MemberResolver {

    private final LoaderNaming mappings;
    private final ClassLoader loader;
    private final Map<String, Class<?>> classCache = new HashMap<>();

    private MemberResolver(LoaderNaming mappings, ClassLoader loader) {
        this.mappings = mappings;
        this.loader = loader;
    }

    /**
     * Resolve every binding the profile declares. Throws if any
     * {@link FeatureGroup#CORE} member cannot be bound.
     */
    static MinecraftBindings resolve(VersionProfile profile, LoaderNaming mappings, ClassLoader loader)
            throws ReflectiveOperationException {
        MemberResolver resolver = new MemberResolver(mappings, loader);
        return resolver.resolveAll(profile);
    }

    private MinecraftBindings resolveAll(VersionProfile profile) throws ReflectiveOperationException {
        Map<FeatureGroup, List<MemberBinding>> byGroup = new EnumMap<>(FeatureGroup.class);
        for (MemberBinding binding : profile.bindings()) {
            byGroup.computeIfAbsent(binding.group(), key -> new ArrayList<>()).add(binding);
        }

        Map<MemberRef, Object> members = new EnumMap<>(MemberRef.class);
        EnumSet<FeatureGroup> ready = EnumSet.noneOf(FeatureGroup.class);

        // CORE is mandatory: let any failure propagate and disable the UI.
        for (MemberBinding binding : byGroup.getOrDefault(FeatureGroup.CORE, List.of())) {
            members.put(binding.ref(), resolveOne(binding));
        }
        ready.add(FeatureGroup.CORE);

        // Every other group degrades independently.
        for (FeatureGroup group : FeatureGroup.values()) {
            if (group == FeatureGroup.CORE) {
                continue;
            }
            List<MemberBinding> groupBindings = byGroup.getOrDefault(group, List.of());
            if (groupBindings.isEmpty()) {
                continue;
            }
            Map<MemberRef, Object> resolved = new EnumMap<>(MemberRef.class);
            try {
                for (MemberBinding binding : groupBindings) {
                    resolved.put(binding.ref(), resolveOne(binding));
                }
                members.putAll(resolved);
                ready.add(group);
            } catch (ReflectiveOperationException | RuntimeException failure) {
                AgentLog.VERSION.warn("Minecraft feature group " + group + " disabled (not resolvable on this "
                        + "version)", failure);
            }
        }
        return new MinecraftBindings(members, ready);
    }

    private Object resolveOne(MemberBinding binding) throws ReflectiveOperationException {
        return switch (binding.kind()) {
            case CLASS -> resolveClass(binding.ownerMojClass());
            case METHOD -> resolveMethod(binding);
            case FIELD -> resolveField(binding);
            case CONSTRUCTOR -> resolveConstructor(binding);
        };
    }

    private Method resolveMethod(MemberBinding binding) throws ReflectiveOperationException {
        Class<?> owner = resolveClass(binding.ownerMojClass());
        String memberName = memberName(binding.signature());
        String runtimeName = binding.mapped()
                ? mappings.runtimeMethod(binding.ownerMojClass(), binding.signature())
                : memberName;
        Class<?>[] parameters = parameterTypes(binding.signature());
        for (Class<?> type = owner; type != null; type = type.getSuperclass()) {
            try {
                Method method = type.getDeclaredMethod(runtimeName, parameters);
                method.setAccessible(true);
                return method;
            } catch (NoSuchMethodException walkUp) {
                // method may be declared on a superclass
            }
        }
        throw new NoSuchMethodException(binding.ownerMojClass() + "#" + binding.signature()
                + " (runtime " + runtimeName + ")");
    }

    private Field resolveField(MemberBinding binding) throws ReflectiveOperationException {
        Class<?> owner = resolveClass(binding.ownerMojClass());
        String runtimeName = binding.mapped()
                ? mappings.runtimeField(binding.ownerMojClass(), binding.signature())
                : memberName(binding.signature());
        for (Class<?> type = owner; type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(runtimeName);
                field.setAccessible(true);
                return field;
            } catch (NoSuchFieldException walkUp) {
                // field may be declared on a superclass
            }
        }
        throw new NoSuchFieldException(binding.ownerMojClass() + "#" + binding.signature()
                + " (runtime " + runtimeName + ")");
    }

    private Constructor<?> resolveConstructor(MemberBinding binding) throws ReflectiveOperationException {
        Class<?> owner = resolveClass(binding.ownerMojClass());
        Constructor<?> constructor = owner.getDeclaredConstructor(parameterTypes(binding.signature()));
        constructor.setAccessible(true);
        return constructor;
    }

    /**
     * Resolve a Mojmap class name to its runtime {@link Class}. Minecraft classes go
     * through the mappings to their obfuscated name; JDK and unmapped library types
     * (e.g. authlib's {@code GameProfile}) keep their real name. Classes are loaded
     * without running static initialisers.
     */
    private Class<?> resolveClass(String mojClass) throws ClassNotFoundException {
        Class<?> cached = classCache.get(mojClass);
        if (cached != null) {
            return cached;
        }
        Class<?> resolved = loadClass(mojClass);
        classCache.put(mojClass, resolved);
        return resolved;
    }

    private Class<?> loadClass(String mojClass) throws ClassNotFoundException {
        if (mojClass.startsWith("java.") || mojClass.startsWith("javax.")) {
            return Class.forName(mojClass, false, loader);
        }
        try {
            return Class.forName(mappings.runtimeClass(mojClass), false, loader);
        } catch (IllegalStateException unmapped) {
            // Not a Minecraft class (e.g. an authlib library type): load by real name.
            return Class.forName(mojClass, false, loader);
        }
    }

    /** Parse a signature's parameter list into runtime parameter classes. */
    private Class<?>[] parameterTypes(String signature) throws ClassNotFoundException {
        int open = signature.indexOf('(');
        int close = signature.indexOf(')');
        String inside = signature.substring(open + 1, close).trim();
        if (inside.isEmpty()) {
            return new Class<?>[0];
        }
        String[] parts = inside.split(",");
        Class<?>[] types = new Class<?>[parts.length];
        for (int index = 0; index < parts.length; index++) {
            types[index] = parameterType(parts[index].trim());
        }
        return types;
    }

    private Class<?> parameterType(String mojType) throws ClassNotFoundException {
        return switch (mojType) {
            case "int" -> int.class;
            case "long" -> long.class;
            case "float" -> float.class;
            case "double" -> double.class;
            case "boolean" -> boolean.class;
            case "byte" -> byte.class;
            case "char" -> char.class;
            case "short" -> short.class;
            case "void" -> void.class;
            default -> {
                if (mojType.endsWith("[]")) {
                    Class<?> component = parameterType(mojType.substring(0, mojType.length() - 2));
                    yield Array.newInstance(component, 0).getClass();
                }
                yield resolveClass(mojType);
            }
        };
    }

    /** The bare member name from a {@code "name(...)"} signature. */
    private static String memberName(String signature) {
        int paren = signature.indexOf('(');
        return paren < 0 ? signature : signature.substring(0, paren);
    }
}
