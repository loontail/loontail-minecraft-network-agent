package com.loontail.network.agent.minecraft.ui;

import com.loontail.network.core.api.Dtos;

import java.util.concurrent.CompletableFuture;

/**
 * The narrow controller surface a modal needs to wire its row clicks (ADR-0018): open a guest
 * tunnel, raise a toast, reload the data, and reach the hosted-world controls. Carried on the
 * {@link ModalView} so the modals depend on this interface rather than reaching up into the
 * concrete {@link NetworkOverlay}; the side-effecting calls run only on click, so the pure
 * row-building stays testable with a no-op implementation.
 */
interface ModalActions {

    /** Open a guest tunnel for a ready ticket; {@code label} is the world/friend name, or null. */
    void connect(Dtos.JoinTicketDto ticket, String label);

    /** Show a transient notification (used for "request sent" / "invite sent"). */
    void info(String title, String body);

    /** Show an error toast derived from a failed async call. */
    void toastError(Throwable error);

    /** Reload the data lists and repaint on the next frame. */
    void reload();

    /** Run an async action and reload once it completes (accept/decline/remove flows). */
    void runAndReload(CompletableFuture<?> future);

    /** The hosted-world controls (op/kick/cheats) for the {@link WorldModal}. */
    WorldControls world();

    /** Focus the friends search field (a click on the field box). */
    void focusSearch();

    /**
     * Create a ticket then connect once it resolves (the create-ticket-then-connect block shared
     * by {@link FriendsModal} direct-join and {@link ActivityModal} invite-accept; audit
     * mc-ui-modals#56). Connects on success with {@code label}, toasts on failure.
     */
    default void connectFromTicket(CompletableFuture<Dtos.JoinTicketDto> future, String label) {
        future.whenComplete((ticket, error) -> {
            if (error == null && ticket != null) {
                connect(ticket, label);
            } else {
                toastError(error);
            }
        });
    }
}
