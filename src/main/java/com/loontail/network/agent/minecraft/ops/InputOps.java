package com.loontail.network.agent.minecraft.ops;

import com.loontail.network.agent.minecraft.MinecraftBindings;
import com.loontail.network.agent.minecraft.version.Capability;
import com.loontail.network.agent.minecraft.version.MemberRef;

/**
 * INPUT capability adapter: reads the click/key/char values out of the 1.21.9+ unified
 * input-event records ({@code KeyEvent}/{@code MouseButtonEvent}/{@code CharacterEvent}).
 * Empty on the pre-1.21.9 primitive-input era (the values arrive as method parameters and
 * the group binds nothing), so {@link #supportsInputEvents()} is the precondition every
 * accessor relies on: the overlay calls it before reading any event, and only invokes the
 * accessors when this group resolved. The accessors therefore read a bound ref directly
 * (mirroring the version's event-shape) and propagate a reflective failure to the caller's
 * per-event try/catch.
 */
public final class InputOps {

    private final MinecraftBindings bindings;

    public InputOps(MinecraftBindings bindings) {
        this.bindings = bindings;
    }

    /** Whether the version's input-event accessors resolved (the 1.21.9+ records). */
    public boolean supportsInputEvents() {
        return bindings.supports(Capability.OVERLAY_INPUT);
    }

    /** Key code out of a {@code KeyEvent}. */
    public int keyEventCode(Object keyEvent) throws Exception {
        return (int) bindings.method(MemberRef.KEY_EVENT_KEY).invoke(keyEvent);
    }

    /** Cursor X out of a {@code MouseButtonEvent}. */
    public double mouseEventX(Object mouseEvent) throws Exception {
        return (double) bindings.field(MemberRef.MOUSE_EVENT_X).get(mouseEvent);
    }

    /** Cursor Y out of a {@code MouseButtonEvent}. */
    public double mouseEventY(Object mouseEvent) throws Exception {
        return (double) bindings.field(MemberRef.MOUSE_EVENT_Y).get(mouseEvent);
    }

    /** Mouse-button index out of a {@code MouseButtonEvent}. */
    public int mouseEventButton(Object mouseEvent) throws Exception {
        return (int) bindings.method(MemberRef.MOUSE_EVENT_BUTTON).invoke(mouseEvent);
    }

    /** Unicode code point out of a {@code CharacterEvent}. */
    public int charEventCodepoint(Object charEvent) throws Exception {
        return (int) bindings.field(MemberRef.CHAR_EVENT_CODEPOINT).get(charEvent);
    }
}
