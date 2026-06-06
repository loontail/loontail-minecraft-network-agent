package com.loontail.network.agent.minecraft.version.loader;

/**
 * Thrown when a mod loader's mapping resolver is not yet usable. Fabric/Quilt set up their
 * {@code MappingConfiguration} during the game's launch, which runs AFTER the agent's {@code premain}
 * (and after the first few class transforms), so a resolver lookup that early fails until the loader
 * has booted.
 *
 * <p>Deliberately NOT an {@link IllegalStateException}: {@code Hooks.targets} catches that per hook to
 * skip a name unmapped on the running version, and an unready resolver must never be mistaken for an
 * unmapped name (which would memoize an empty hook set and silently disable the overlay). It instead
 * propagates out of target computation so the transformer retries on the next class load — by which
 * point the loader is initialized, since Minecraft's {@code Screen} classes load much later.
 */
public final class MappingResolverNotReadyException extends RuntimeException {

    public MappingResolverNotReadyException(String message) {
        super(message);
    }

    public MappingResolverNotReadyException(String message, Throwable cause) {
        super(message, cause);
    }
}
