package com.loontail.network.agent.minecraft.version;

/**
 * The kind of Minecraft member a {@link MemberBinding} resolves to. Determines how
 * {@code MemberResolver} turns the binding's Mojmap signature into a reflective
 * handle.
 */
public enum MemberKind {

    /** A class, looked up by its Mojmap name (signature unused). */
    CLASS,

    /** An instance or static method, signature {@code "name(paramType,...)"}. */
    METHOD,

    /** A field, signature {@code "fieldName"}. */
    FIELD,

    /** A constructor, signature {@code "<init>(paramType,...)"}. */
    CONSTRUCTOR
}
