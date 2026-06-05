package com.loontail.network.agent.minecraft;

import com.loontail.network.agent.test.Assert;

/** Identity mappings: a deobfuscated (Mojmap-named) runtime resolves names to themselves. */
public final class MappingsTest {

    public static void run() {
        MappingTable identity = MappingTable.identity();

        // Classes resolve to themselves.
        Assert.equals("net.minecraft.client.Minecraft",
                identity.obfClass("net.minecraft.client.Minecraft"), "identity class is itself");

        // Methods resolve to their bare Mojmap name (parsed out of the signature).
        Assert.equals("getInstance", identity.obfMethod("net.minecraft.client.Minecraft", "getInstance()"),
                "identity method name from no-arg signature");
        Assert.equals("fill", identity.obfMethod("net.minecraft.client.gui.GuiGraphics",
                "fill(int,int,int,int,int)"), "identity method name from arg signature");
        Assert.equals("setAllowCommandsForAllPlayers",
                identity.obfMethod("net.minecraft.server.players.PlayerList",
                        "setAllowCommandsForAllPlayers(boolean)"), "identity method name");

        // Fields resolve to their own name.
        Assert.equals("font", identity.obfField("net.minecraft.client.Minecraft", "font"),
                "identity field is itself");

        // Identity never throws for any input (unlike a real table, which throws on a miss).
        Assert.equals("anything", identity.obfClass("anything"), "identity never reports unmapped");
    }
}
