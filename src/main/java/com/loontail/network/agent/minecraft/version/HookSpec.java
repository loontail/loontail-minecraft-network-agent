package com.loontail.network.agent.minecraft.version;

/**
 * One method to instrument, described in version-independent Mojmap terms. The
 * agent translates it to the installed version's obfuscated class name, method
 * name and descriptor through the mappings before handing it to the transformer.
 *
 * <p>{@code instrumentClass} and {@code declaringClass} differ only for overrides:
 * to hook {@code TitleScreen.render} (an override that keeps the panorama) the
 * bytecode lives in {@code TitleScreen}, but the obfuscated method name is taken
 * from the base {@code Screen} member table where it is declared.
 *
 * <p>// why: the render hook targets {@code render} — {@code renderBackground} (and
 * {@code setInitialFocus}/{@code onScreenInit}) are PRE-refactor names that survive only in
 * doc prose; there is no such hook in source, so no change should "restore" one.
 *
 * @param instrumentClass Mojmap class whose bytecode is transformed
 * @param declaringClass  Mojmap class whose member table holds the method's
 *                        obfuscated name (equal to {@code instrumentClass} unless
 *                        instrumenting an inherited/overridden method)
 * @param signature       Mojmap method signature {@code "name(type,...)"}
 * @param kind            what to inject and where
 */
public record HookSpec(String instrumentClass, String declaringClass, String signature, HookKind kind) {

    /** A hook whose method is declared on the class being instrumented. */
    public static HookSpec own(String mojClass, String signature, HookKind kind) {
        return new HookSpec(mojClass, mojClass, signature, kind);
    }

    /** A hook on an inherited/overridden method declared by {@code declaringClass}. */
    public static HookSpec inherited(String instrumentClass, String declaringClass, String signature,
                                     HookKind kind) {
        return new HookSpec(instrumentClass, declaringClass, signature, kind);
    }
}
