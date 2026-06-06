package com.loontail.network.agent.minecraft.version.loader;

/**
 * The slice of Fabric's {@code net.fabricmc.loader.api.MappingResolver} the {@link IntermediaryNamespace}
 * needs. Inputs are in the {@code "official"} (Mojang-obfuscated) namespace; results come back in the
 * loader's current runtime namespace — {@code "intermediary"} under a production Fabric/Quilt launch.
 *
 * <p>Two contracts mirror the real resolver and are load-bearing:
 * <ul>
 *   <li>a lookup miss returns the input name <em>unchanged</em> (the caller detects equality and
 *       reports the name as unmapped, per the {@link LoaderNaming} throw-on-unmapped contract);</li>
 *   <li>while the loader's mappings are not yet available, every call throws
 *       {@link MappingResolverNotReadyException} rather than returning a wrong/empty result.</li>
 * </ul>
 *
 * <p>Production is {@link FabricMappingResolver} (reflection on FabricLoader); tests inject a fake.
 */
interface IntermediaryResolver {

    String mapClassName(String namespace, String className);

    String mapMethodName(String namespace, String owner, String name, String descriptor);

    String mapFieldName(String namespace, String owner, String name, String descriptor);
}
