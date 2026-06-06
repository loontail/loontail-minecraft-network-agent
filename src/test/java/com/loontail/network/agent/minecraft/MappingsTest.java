package com.loontail.network.agent.minecraft;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** Identity mappings: a deobfuscated (Mojmap-named) runtime resolves names to themselves. */
class MappingsTest {

    @Test
    void identityResolvesEveryNameToItself() {
        MappingTable identity = MappingTable.identity();

        // Classes resolve to themselves.
        assertEquals("net.minecraft.client.Minecraft",
                identity.obfClass("net.minecraft.client.Minecraft"), "identity class is itself");

        // Methods resolve to their bare Mojmap name (parsed out of the signature).
        assertEquals("getInstance", identity.obfMethod("net.minecraft.client.Minecraft", "getInstance()"),
                "identity method name from no-arg signature");
        assertEquals("fill", identity.obfMethod("net.minecraft.client.gui.GuiGraphics",
                "fill(int,int,int,int,int)"), "identity method name from arg signature");
        assertEquals("setAllowCommandsForAllPlayers",
                identity.obfMethod("net.minecraft.server.players.PlayerList",
                        "setAllowCommandsForAllPlayers(boolean)"), "identity method name");

        // Fields resolve to their own name.
        assertEquals("font", identity.obfField("net.minecraft.client.Minecraft", "font"),
                "identity field is itself");

        // Identity never throws for any input (unlike a real table, which throws on a miss).
        assertEquals("anything", identity.obfClass("anything"), "identity never reports unmapped");
    }
}
