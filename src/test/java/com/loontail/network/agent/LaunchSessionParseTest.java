package com.loontail.network.agent;

import com.loontail.network.agent.test.Assert;

/**
 * Parsing of the safe launch args: an undashed 32-hex {@code --uuid} normalizes to the dashed
 * canonical form, an already-dashed uuid is unchanged, and a {@code --gameDir} containing
 * spaces (the common Windows {@code C:\Users\John Doe\.minecraft}) is rejoined in full rather
 * than truncated at the first space.
 */
public final class LaunchSessionParseTest {

    public static void run() {
        String saved = System.getProperty("sun.java.command");
        try {
            LaunchSession.Result undashed = read(
                    "Main --uuid 069a79f444e94726a5befca90e38aaf5 --version 1.21.4");
            Assert.equals("069a79f4-44e9-4726-a5be-fca90e38aaf5", undashed.session().minecraftUuid(),
                    "undashed 32-hex uuid -> dashed canonical");

            LaunchSession.Result dashed = read(
                    "Main --uuid 069a79f4-44e9-4726-a5be-fca90e38aaf5 --version 1.21.4");
            Assert.equals("069a79f4-44e9-4726-a5be-fca90e38aaf5", dashed.session().minecraftUuid(),
                    "already-dashed uuid is unchanged");

            LaunchSession.Result spaced = read(
                    "Main --gameDir C:\\Users\\John Doe\\.minecraft --width 925 --height 530");
            Assert.equals("C:\\Users\\John Doe\\.minecraft", spaced.gameDir(),
                    "gameDir with spaces is rejoined, not truncated");
        } finally {
            if (saved == null) {
                System.clearProperty("sun.java.command");
            } else {
                System.setProperty("sun.java.command", saved);
            }
        }
    }

    private static LaunchSession.Result read(String command) {
        System.setProperty("sun.java.command", command);
        return LaunchSession.read();
    }
}
