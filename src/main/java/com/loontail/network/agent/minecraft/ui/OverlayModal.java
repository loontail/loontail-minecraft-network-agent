package com.loontail.network.agent.minecraft.ui;

/**
 * One centred modal of the overlay (friends/profile, activity, world settings). The
 * {@link ModalShell} draws the shared chrome — scrim, panel, title bar, close button — and
 * the clipped {@code body} region; the modal fills the body with its own content, drawing
 * through the {@link Widgets} kit and reading from the immutable {@link ModalView} (ADR-0018),
 * so it never reaches up into the controller. Modals run only on the render thread, inside the
 * controller's render pass.
 */
interface OverlayModal {

    /** The title shown in the modal's header. */
    String title();

    /** Draw the modal's content inside {@code body} (already clipped + raised). */
    void render(Widgets widgets, Rect body, ModalView view) throws Exception;
}
