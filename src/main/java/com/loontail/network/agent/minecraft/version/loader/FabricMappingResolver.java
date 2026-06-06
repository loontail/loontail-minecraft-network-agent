package com.loontail.network.agent.minecraft.version.loader;

import java.lang.reflect.Method;
import java.util.Collection;

/**
 * The production {@link IntermediaryResolver}: a thin reflective bridge to Fabric's
 * {@code net.fabricmc.loader.api.FabricLoader.getInstance().getMappingResolver()}. The agent never
 * compile-depends on Fabric (it is a loader-agnostic {@code -javaagent}), so the loader API is reached
 * by name; under Quilt the same {@code FabricLoader} class is provided by its Fabric compatibility layer.
 *
 * <p><strong>Readiness.</strong> The loader installs its mapping configuration during the game launch,
 * after {@code premain}. Until then {@code getMappingResolver()} (or its namespace list) throws or omits
 * the {@code "official"} namespace; this class reports that as {@link MappingResolverNotReadyException} so
 * the caller retries. Once the resolver is ready it is bound once and cached — the {@code official}
 * namespace presence is the readiness gate, since its absence means the mappings have not loaded yet.
 */
final class FabricMappingResolver implements IntermediaryResolver {

    private static final String FABRIC_LOADER = "net.fabricmc.loader.api.FabricLoader";
    private static final String OFFICIAL = "official";

    /** The live resolver plus the three remap methods, resolved on the public interface so they can be
     *  invoked regardless of the (possibly package-private) implementation class's visibility. */
    private record Bound(Object resolver, Method mapClass, Method mapMethod, Method mapField) {
    }

    private volatile Bound bound;

    @Override
    public String mapClassName(String namespace, String className) {
        Bound b = bind();
        return invoke(b.mapClass(), b.resolver(), namespace, className);
    }

    @Override
    public String mapMethodName(String namespace, String owner, String name, String descriptor) {
        Bound b = bind();
        return invoke(b.mapMethod(), b.resolver(), namespace, owner, name, descriptor);
    }

    @Override
    public String mapFieldName(String namespace, String owner, String name, String descriptor) {
        Bound b = bind();
        return invoke(b.mapField(), b.resolver(), namespace, owner, name, descriptor);
    }

    private static String invoke(Method method, Object resolver, Object... args) {
        try {
            return (String) method.invoke(resolver, args);
        } catch (ReflectiveOperationException failure) {
            // A resolver that was ready a moment ago should not start failing; treat a late failure
            // as "not ready" so the caller degrades to safe-mode rather than crashing class loading.
            throw new MappingResolverNotReadyException("Fabric mapping resolver call failed", failure);
        }
    }

    private Bound bind() {
        Bound current = bound;
        if (current != null) {
            return current;
        }
        Bound built = resolve();
        bound = built;
        return built;
    }

    private Bound resolve() {
        try {
            Class<?> loaderClass = loaderClass();
            Object instance = loaderClass.getMethod("getInstance").invoke(null);
            Method getResolver = loaderClass.getMethod("getMappingResolver");
            Class<?> resolverApi = getResolver.getReturnType(); // net.fabricmc.loader.api.MappingResolver
            Object resolver = getResolver.invoke(instance);
            Collection<?> namespaces =
                    (Collection<?>) resolverApi.getMethod("getNamespaces").invoke(resolver);
            if (namespaces == null || !namespaces.contains(OFFICIAL)) {
                throw new MappingResolverNotReadyException(
                        "Fabric mappings not ready yet (namespaces=" + namespaces + ")");
            }
            return new Bound(resolver,
                    resolverApi.getMethod("mapClassName", String.class, String.class),
                    resolverApi.getMethod("mapMethodName", String.class, String.class, String.class,
                            String.class),
                    resolverApi.getMethod("mapFieldName", String.class, String.class, String.class,
                            String.class));
        } catch (MappingResolverNotReadyException notReady) {
            throw notReady;
        } catch (ReflectiveOperationException | RuntimeException notReady) {
            throw new MappingResolverNotReadyException("Fabric mapping resolver not available yet", notReady);
        }
    }

    /**
     * Locate {@code FabricLoader} on whichever classloader can see it. The loader API lives on the launch
     * classpath and the {@code FabricLoader} singleton is shared across loaders (the game's child loader
     * delegates the api package up), so any classloader that resolves the class reaches the same instance.
     */
    private static Class<?> loaderClass() throws ClassNotFoundException {
        for (ClassLoader loader : new ClassLoader[] {
                Thread.currentThread().getContextClassLoader(),
                ClassLoader.getSystemClassLoader(),
                FabricMappingResolver.class.getClassLoader()}) {
            if (loader == null) {
                continue;
            }
            try {
                return Class.forName(FABRIC_LOADER, false, loader);
            } catch (ClassNotFoundException notHere) {
                // try the next classloader
            }
        }
        throw new ClassNotFoundException(FABRIC_LOADER);
    }
}
