package com.loontail.network.agent.minecraft.version.loader;

/**
 * The loader axis: translates a stable Mojmap name to the name the running classes actually carry,
 * which depends on the mod loader, not the Minecraft version. At runtime Minecraft's classes are
 * named:
 * <ul>
 *   <li><b>vanilla</b> — Mojang obfuscated (translate via the official {@code client.txt});</li>
 *   <li><b>Fabric/Quilt</b> — intermediary ({@code net.minecraft.class_310} / {@code method_NNNN});</li>
 *   <li><b>Forge</b> — Mojmap class names but SRG members ({@code m_NNN_}/{@code f_NNN_});</li>
 *   <li><b>NeoForge (1.20.2+) and the 26.x deobfuscated era</b> — full Mojmap (identity).</li>
 * </ul>
 *
 * <p>This is the single seam both name sinks read — the ASM {@code Hooks}/{@code ScreenTransformer}
 * and the reflective {@code MemberResolver} — so the names burned into the transformer and the names
 * reflected on at runtime are always produced by the same object and cannot drift apart.
 *
 * <p><strong>Contract — throw on unmapped (load-bearing):</strong> every method MUST throw
 * {@link IllegalStateException} for a name it cannot map. {@code MemberResolver} and {@code Hooks}
 * rely on that exception to fall back to a real library/JDK name (e.g. authlib {@code GameProfile},
 * which carries the same name on every loader). A namespace that silently returned its input for an
 * unmapped Minecraft name would mis-resolve it; an identity namespace therefore still throws for a
 * class outside the Minecraft namespace it claims.
 */
public interface LoaderNaming {

    /** The runtime binary class name for a Mojmap class, or throw if it cannot be mapped. */
    String runtimeClass(String mojClass);

    /**
     * The runtime method name for a Mojmap method, or throw if it cannot be mapped.
     *
     * @param signature Mojmap signature, e.g. {@code "fill(int,int,int,int,int)"}
     */
    String runtimeMethod(String mojClass, String signature);

    /** The runtime field name for a Mojmap field, or throw if it cannot be mapped. */
    String runtimeField(String mojClass, String fieldName);
}
