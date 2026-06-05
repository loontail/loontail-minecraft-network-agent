package com.loontail.network.agent.minecraft.ui;

/**
 * One centred modal of the overlay (friends/profile, activity, world settings). The
 * controller draws the shared chrome — scrim, panel, title bar, close button — and
 * the clipped {@code body} region; the modal fills the body with its own content and
 * registers clickable {@link Rect}s through the {@code host}. Modals run only on the
 * render thread, inside the controller's render pass.
 */
interface OverlayModal {

    /** The title shown in the modal's header. */
    String title(NetworkOverlay host);

    /** Draw the modal's content inside {@code body} (already clipped + raised). */
    void render(NetworkOverlay host, Surface canvas, Rect body) throws Exception;
}
