package com.loontail.network.agent.minecraft.ui;

import com.loontail.network.agent.Lang;
import com.loontail.network.agent.LocalIdentity;
import com.loontail.network.core.api.Dtos;
import com.loontail.network.core.model.Loader;
import com.loontail.network.core.model.NetworkStatus;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the pure row-building of the modals (W7-T04/ADR-0018): {@code buildRows}/{@code members}
 * are exercised over hand-built DTOs and a {@link ModalView} with a null {@code network} + a
 * no-op {@link ModalActions}, with NO Minecraft and NO live services. Only row content — names,
 * second lines, badges, action labels and enabled flags — is asserted (the action {@link Runnable}s
 * are wired but never fired), proving the content is a function of {@code (DTOs + projected facts)}.
 */
final class ModalRowsTest {

    /** A no-op action surface: the row clicks are never fired in these content assertions. */
    private static final ModalActions NO_ACTIONS = new ModalActions() {
        @Override
        public void connect(Dtos.JoinTicketDto ticket, String label) {
        }

        @Override
        public void info(String title, String body) {
        }

        @Override
        public void toastError(Throwable error) {
        }

        @Override
        public void reload() {
        }

        @Override
        public void runAndReload(CompletableFuture<?> future) {
        }

        @Override
        public WorldControls world() {
            return null;
        }

        @Override
        public void focusSearch() {
        }
    };

    private static UUID uuid(String s) {
        return UUID.nameUUIDFromBytes(s.getBytes());
    }

    private static ModalView friendsView(NetworkData data, boolean hosting, UUID inviteWorld,
                                         UUID joinedWorld, Set<String> worldPlayers) {
        return new ModalView(null, data, "Host", true, hosting, false, false, false, false,
                inviteWorld, joinedWorld, worldPlayers, List.of(), null, NO_ACTIONS);
    }

    private static ModalView friendsViewWithIdentity(NetworkData data, LocalIdentity me) {
        return new ModalView(null, data, "Host", true, false, false, false, false, false,
                null, null, Set.of(), List.of(), me, NO_ACTIONS);
    }

    private static Dtos.FriendPresenceDto friend(String name, String status, UUID worldId) {
        return new Dtos.FriendPresenceDto(uuid(name), null, name, null, null, status, worldId,
                null, null);
    }

    private static Dtos.FriendPresenceDto friend(String name, String status, UUID worldId,
                                                 String version, String loader) {
        return new Dtos.FriendPresenceDto(uuid(name), null, name, null, null, status, worldId,
                version, loader);
    }

    // --- FriendsModal -------------------------------------------------------

    @Test
    void joinableFriendGetsAJoinButtonThenRemove() {
        NetworkData data = new NetworkData();
        UUID world = uuid("w");
        data.friends = List.of(friend("Alice", "joinable", world));

        List<RowList.Row> rows = FriendsModal.buildRows(friendsView(data, false, null, null, Set.of()));

        assertEquals(1, rows.size());
        RowList.Row row = rows.get(0);
        assertEquals("Alice", row.name);
        assertEquals(Lang.t("loontail.network.status.joinable"), row.secondLine);
        assertEquals(2, row.actions.size(), "a joinable friend shows Join + the remove ✕");
        assertEquals(Lang.t("loontail.network.action.join"), row.actions.get(0).label);
        assertTrue(row.actions.get(0).primary, "Join is the primary action");
        assertTrue(row.actions.get(0).enabled);
        assertEquals("✕", row.actions.get(1).label);
        assertTrue(row.actions.get(1).icon, "remove is an icon button");
    }

    @Test
    void inWorldFriendAskButtonDisablesWhenAlreadyPending() {
        NetworkData data = new NetworkData();
        UUID world = uuid("w");
        data.friends = List.of(friend("Bob", "inWorld", world));
        data.pendingJoinWorlds.add(world); // already asked

        List<RowList.Row> rows = FriendsModal.buildRows(friendsView(data, false, null, null, Set.of()));

        RowList.Action ask = rows.get(0).actions.get(0);
        assertEquals(Lang.t("loontail.network.action.ask"), ask.label);
        assertFalse(ask.enabled, "the Ask button is disabled while a join request is pending");
    }

    @Test
    void onlineFriendGetsInviteOnlyWhenHostingAnInviteWorld() {
        NetworkData data = new NetworkData();
        data.friends = List.of(friend("Cara", "online", null));

        // No invite world → no invite action (just the remove ✕).
        List<RowList.Row> none = FriendsModal.buildRows(friendsView(data, true, null, null, Set.of()));
        assertEquals(1, none.get(0).actions.size(), "no invite target → only the remove action");

        // An invite world is available → an Invite action appears first.
        UUID inviteWorld = uuid("iw");
        List<RowList.Row> invited =
                FriendsModal.buildRows(friendsView(data, true, inviteWorld, null, Set.of()));
        assertEquals(Lang.t("loontail.network.action.invite"), invited.get(0).actions.get(0).label);
    }

    @Test
    void aFriendPresentInTheHostedWorldShowsInYourWorldWithNoJoinAction() {
        NetworkData data = new NetworkData();
        data.friends = List.of(friend("Dora", "joinable", uuid("w")));

        ModalView view = friendsView(data, true, null, null, Set.of("Dora"));
        RowList.Row row = FriendsModal.buildRows(view).get(0);

        assertEquals(Lang.t("loontail.network.status.in_your_world"), row.secondLine);
        assertEquals(1, row.actions.size(), "a guest already in my world only carries the remove ✕");
        assertEquals("✕", row.actions.get(0).label);
    }

    @Test
    void searchResultsRenderAddAddedAndFriendStates() {
        NetworkData data = new NetworkData();
        data.query = "lo";
        data.searchResults = List.of(
                new Dtos.SearchResultDto(uuid("s1"), null, "Stranger", null, null, false, false, false),
                new Dtos.SearchResultDto(uuid("s2"), null, "Requested", null, null, false, false, true),
                new Dtos.SearchResultDto(uuid("s3"), null, "Mate", null, null, true, false, false));

        List<RowList.Row> rows = FriendsModal.buildRows(friendsView(data, false, null, null, Set.of()));

        assertEquals(3, rows.size(), "a 2-char query renders the search results");
        assertEquals(Lang.t("loontail.network.action.add"), rows.get(0).actions.get(0).label);
        assertTrue(rows.get(0).actions.get(0).enabled, "a stranger can be added");
        assertEquals(Lang.t("loontail.network.action.added"), rows.get(1).actions.get(0).label);
        assertFalse(rows.get(1).actions.get(0).enabled, "an already-requested user is disabled");
        assertEquals(Lang.t("loontail.network.action.friend"), rows.get(2).actions.get(0).label);
        assertFalse(rows.get(2).actions.get(0).enabled, "an existing friend is shown disabled");
    }

    @Test
    void anIncompatibleLoaderFriendShowsTheirSetupAndNoActionButton() {
        NetworkData data = new NetworkData();
        data.friends = List.of(friend("Alice", "joinable", uuid("w"), "1.21.4", "fabric"));
        // Local is Vanilla on the same version → different loader → blocked.
        LocalIdentity me = new LocalIdentity("1.21.4", Loader.VANILLA);

        RowList.Row row = FriendsModal.buildRows(friendsViewWithIdentity(data, me)).get(0);

        assertEquals("Fabric 1.21.4", row.secondLine, "the line spells out the friend's version + loader");
        assertEquals(Theme.ONLINE, row.secondLineColor,
                "the version line is green for an online friend (incompatibility shows via the missing button)");
        assertEquals(1, row.actions.size(), "an incompatible friend carries only the remove ✕");
        assertEquals("✕", row.actions.get(0).label);
    }

    @Test
    void aFriendWithNoReportedLoaderShowsUnknownLoaderWithVersion() {
        NetworkData data = new NetworkData();
        data.friends = List.of(friend("Bob", "joinable", uuid("w"), "1.21.4", null));
        LocalIdentity me = new LocalIdentity("1.21.4", Loader.FABRIC);

        RowList.Row row = FriendsModal.buildRows(friendsViewWithIdentity(data, me)).get(0);

        assertEquals(Lang.t("loontail.network.compat.unknown") + " 1.21.4", row.secondLine);
        assertEquals(1, row.actions.size(), "no join action, only the remove ✕");
        assertEquals("✕", row.actions.get(0).label);
    }

    @Test
    void aDifferentVersionFriendShowsTheirVersion() {
        NetworkData data = new NetworkData();
        data.friends = List.of(friend("Cara", "joinable", uuid("w"), "1.21.5", "fabric"));
        LocalIdentity me = new LocalIdentity("1.21.4", Loader.FABRIC);

        RowList.Row row = FriendsModal.buildRows(friendsViewWithIdentity(data, me)).get(0);

        assertEquals("Fabric 1.21.5", row.secondLine);
        assertEquals(1, row.actions.size(), "a different version blocks the join (only the remove ✕)");
        assertEquals("✕", row.actions.get(0).label);
    }

    @Test
    void aCompatibleFriendShowsTheirSetupAndGetsTheJoinButton() {
        NetworkData data = new NetworkData();
        data.friends = List.of(friend("Dee", "joinable", uuid("w"), "1.21.4", "fabric"));
        LocalIdentity me = new LocalIdentity("1.21.4", Loader.FABRIC);

        RowList.Row row = FriendsModal.buildRows(friendsViewWithIdentity(data, me)).get(0);

        assertEquals("Fabric 1.21.4", row.secondLine, "a compatible friend still shows version + loader");
        assertEquals(Theme.ONLINE, row.secondLineColor, "an online friend's version line is green");
        assertEquals(Lang.t("loontail.network.action.join"), row.actions.get(0).label);
        assertTrue(row.actions.get(0).enabled);
    }

    @Test
    void aFriendThatReportedNoSetupFallsBackToTheStatusWord() {
        NetworkData data = new NetworkData();
        data.friends = List.of(friend("Eve", "joinable", uuid("w"), null, null));
        LocalIdentity me = new LocalIdentity("1.21.4", Loader.FABRIC);

        RowList.Row row = FriendsModal.buildRows(friendsViewWithIdentity(data, me)).get(0);

        assertEquals(Lang.t("loontail.network.status.joinable"), row.secondLine,
                "with no reported version/loader the row shows the plain status");
    }

    @Test
    void buildRowsIsEmptyWhenThereAreNoFriendsAndNoSearch() {
        assertTrue(FriendsModal.buildRows(friendsView(new NetworkData(), false, null, null, Set.of()))
                .isEmpty(), "no friends loaded and no active search → no rows");
    }

    // --- ActivityModal ------------------------------------------------------

    @Test
    void activityInboxRendersEachNotificationKindWithAcceptDecline() {
        NetworkData data = new NetworkData();
        Dtos.UserDto from = new Dtos.UserDto(uuid("u"), null, "Eve", null, null);
        Dtos.UserDto host = new Dtos.UserDto(uuid("h"), null, "Host", null, null);
        data.friendRequests = List.of(new Dtos.FriendRequestDto(uuid("fr"), null, null, from, null));
        data.joinRequests = List.of(
                new Dtos.JoinRequestDto(uuid("jr"), null, uuid("w"), null, null, from, host));
        data.invites = List.of(new Dtos.WorldInviteDto(uuid("inv"), null, uuid("w"), null, null,
                false, from, null, host));
        data.approvals = List.of(new Dtos.WorldInviteDto(uuid("ap"), null, uuid("w"), null, null,
                false, from, from, host));

        ModalView view = new ModalView(null, data, "Host", true, false, false, false, false, false,
                null, null, Set.of(), List.of(), null, NO_ACTIONS);
        List<RowList.Row> rows = ActivityModal.buildRows(view);

        assertEquals(4, rows.size(), "one row per friend-request / join-request / invite / approval");
        assertEquals("Eve", rows.get(0).name);
        assertEquals(Lang.t("loontail.network.action.accept"), rows.get(0).actions.get(0).label);
        assertEquals(Lang.t("loontail.network.action.decline"), rows.get(0).actions.get(1).label);
        // The approval row uses Approve/Decline rather than Accept.
        assertEquals(Lang.t("loontail.network.action.approve"), rows.get(3).actions.get(0).label);
    }

    @Test
    void activityInboxIsEmptyWithoutNotifications() {
        ModalView view = new ModalView(null, new NetworkData(), "Host", true, false, false, false,
                false, false, null, null, Set.of(), List.of(), null, NO_ACTIONS);
        assertTrue(ActivityModal.buildRows(view).isEmpty(), "an empty inbox builds no rows");
    }

    // --- WorldModal ---------------------------------------------------------

    @Test
    void worldMembersExcludeTheHostAndBadgeOperators() {
        List<String[]> players = List.of(
                new String[]{"Host", "uuid-host", "1"},
                new String[]{"Guest", "uuid-guest", "0"},
                new String[]{"Admin", "uuid-admin", "1"});
        ModalView view = new ModalView(null, new NetworkData(), "Host", true, true, true, false,
                false, false, null, null, Set.of(), players, null, NO_ACTIONS);

        List<RowList.Row> rows = WorldModal.members(view);

        assertEquals(2, rows.size(), "the host is not listed as a guest in their own world");
        RowList.Row guest = rows.get(0);
        assertEquals("Guest", guest.name);
        assertNull(guest.badge, "a non-op guest has no OP badge");
        assertEquals(Lang.t("loontail.network.action.op"), guest.actions.get(0).label);
        assertEquals(Lang.t("loontail.network.action.kick"), guest.actions.get(1).label);

        RowList.Row admin = rows.get(1);
        assertEquals(Lang.t("loontail.network.manage.operator"), admin.badge, "an operator is badged");
        assertEquals(Lang.t("loontail.network.action.deop"), admin.actions.get(0).label,
                "an operator's op toggle reads Remove op");
    }
}
