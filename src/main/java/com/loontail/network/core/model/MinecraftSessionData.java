package com.loontail.network.core.model;

/**
 * The safe subset of Minecraft session data the mod sends to the network
 * service. Deliberately does <strong>not</strong> include the access token —
 * that value must never leave the client.
 *
 * @param minecraftUuid  the player's Minecraft UUID (primary identity on MVP)
 * @param username       the player's username
 * @param accountType    optional account type label (e.g. "msa", "legacy")
 */
public record MinecraftSessionData(
        String minecraftUuid,
        String username,
        String accountType
) {
}
