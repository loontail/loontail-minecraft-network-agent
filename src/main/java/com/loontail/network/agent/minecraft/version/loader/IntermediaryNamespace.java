package com.loontail.network.agent.minecraft.version.loader;

import com.loontail.network.agent.minecraft.MappingTable;

/**
 * The loader namespace for Fabric and Quilt, whose runtime classes carry <em>intermediary</em> names
 * ({@code net.minecraft.class_310} / {@code method_NNNN} / {@code field_NNNN}). It composes two legs:
 *
 * <ol>
 *   <li><b>Mojmap &rarr; official</b> — the obfuscated name the agent already parses from Mojang's
 *       {@code client.txt} (a {@link MappingTable}); identical to the vanilla namespace;</li>
 *   <li><b>official &rarr; intermediary</b> — Fabric's {@code MappingResolver}, reached reflectively
 *       (an {@link IntermediaryResolver}). The resolver's {@code "official"} namespace uses the same
 *       obfuscated names as {@code client.txt} (both are Mojang's obfuscation for the version), so the
 *       output of leg 1 is exactly its input.</li>
 * </ol>
 *
 * <p><strong>Method descriptors.</strong> Fabric keys a method by its full descriptor and, given a null
 * descriptor, returns the first same-named overload — so a method is remapped only after reconstructing
 * the complete <em>official</em> descriptor: every Mojmap parameter and the return type translated to
 * its official internal name (the return type comes from {@link MappingTable#mojReturnType}). Fields are
 * unique by name within a class, so a null field descriptor (name-only match) is sufficient and avoids
 * reconstructing field types.
 *
 * <p><strong>Throw-on-unmapped ({@link LoaderNaming}).</strong> Leg 1 throws {@link IllegalStateException}
 * for a non-Minecraft name (so the caller falls back to a real library/JDK name). Leg 2 returns its input
 * unchanged on a miss. For methods and fields the intermediary always renames, so an unchanged result
 * signals unmapped and this class throws. For classes an unchanged result is ambiguous — Fabric leaves
 * some {@code net.minecraft.*} classes unobfuscated (identity-mapped), so a Minecraft class equal to its
 * own official name is accepted as a valid identity mapping rather than rejected. A resolver that is not
 * ready yet (premain timing) surfaces as {@link MappingResolverNotReadyException}.
 */
public final class IntermediaryNamespace implements LoaderNaming {

    private static final String OFFICIAL = "official";

    private final MappingTable official;
    private final IntermediaryResolver resolver;

    IntermediaryNamespace(MappingTable official, IntermediaryResolver resolver) {
        this.official = official;
        this.resolver = resolver;
    }

    /** Production wiring: the official {@code client.txt} table plus the live FabricLoader resolver. */
    public static IntermediaryNamespace forFabric(MappingTable official) {
        return new IntermediaryNamespace(official, new FabricMappingResolver());
    }

    @Override
    public String runtimeClass(String mojClass) {
        // Leg 1 throws for a non-Minecraft type, so anything reaching the resolver is a Minecraft class.
        // Fabric leaves some net.minecraft.* classes unobfuscated (e.g. MinecraftServer, whose
        // intermediary name IS net/minecraft/server/MinecraftServer); the resolver returns those
        // unchanged. That identity is a VALID mapping, not a miss — unlike methods/fields, which the
        // intermediary always renames, so an unchanged member there still signals unmapped.
        String obf = official.runtimeClass(mojClass);
        return resolver.mapClassName(OFFICIAL, obf);
    }

    @Override
    public String runtimeMethod(String mojClass, String signature) {
        String owner = official.runtimeClass(mojClass);
        String name = official.runtimeMethod(mojClass, signature);
        String descriptor = officialMethodDescriptor(mojClass, signature);
        String intermediary = resolver.mapMethodName(OFFICIAL, owner, name, descriptor);
        if (intermediary.equals(name)) {
            throw new IllegalStateException("unmapped intermediary method: " + mojClass + "#" + signature
                    + " (official " + owner + "#" + name + descriptor + ")");
        }
        return intermediary;
    }

    @Override
    public String runtimeField(String mojClass, String fieldName) {
        String owner = official.runtimeClass(mojClass);
        String name = official.runtimeField(mojClass, fieldName);
        // Fields are unique by name within a class, so a null descriptor (name-only match) is enough.
        String intermediary = resolver.mapFieldName(OFFICIAL, owner, name, null);
        if (intermediary.equals(name)) {
            throw new IllegalStateException("unmapped intermediary field: " + mojClass + "#" + fieldName
                    + " (official " + owner + "#" + name + ")");
        }
        return intermediary;
    }

    /** The complete official method descriptor {@code (params)return}, each type in official internal form. */
    private String officialMethodDescriptor(String mojClass, String signature) {
        int open = signature.indexOf('(');
        int close = signature.indexOf(')');
        String params = signature.substring(open + 1, close).trim();
        StringBuilder descriptor = new StringBuilder("(");
        if (!params.isEmpty()) {
            for (String param : params.split(",")) {
                descriptor.append(typeDescriptor(param.trim()));
            }
        }
        descriptor.append(')');
        descriptor.append(typeDescriptor(official.mojReturnType(mojClass, signature)));
        return descriptor.toString();
    }

    /** A Mojmap type as a JVM descriptor whose object types are official (obfuscated) internal names. */
    private String typeDescriptor(String mojType) {
        return switch (mojType) {
            case "int" -> "I";
            case "long" -> "J";
            case "float" -> "F";
            case "double" -> "D";
            case "boolean" -> "Z";
            case "byte" -> "B";
            case "char" -> "C";
            case "short" -> "S";
            case "void" -> "V";
            default -> mojType.endsWith("[]")
                    ? "[" + typeDescriptor(mojType.substring(0, mojType.length() - 2))
                    : "L" + officialInternal(mojType) + ";";
        };
    }

    /** Mojmap class &rarr; official internal (slash) name; a non-Minecraft type keeps its own name. */
    private String officialInternal(String mojType) {
        if (mojType.startsWith("java.") || mojType.startsWith("javax.")) {
            return mojType.replace('.', '/');
        }
        try {
            return official.runtimeClass(mojType).replace('.', '/');
        } catch (IllegalStateException notMinecraft) {
            return mojType.replace('.', '/');
        }
    }
}
