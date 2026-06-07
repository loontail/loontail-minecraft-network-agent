package com.loontail.bridge;

/**
 * The callback surface behind {@link LoontailHooks}, kept as a separate interface so the two of them
 * form a tiny {@code java.base}-only bridge in their own package. Under an isolating mod loader
 * (Fabric/Quilt Knot, Forge/NeoForge), the agent exposes <em>only</em> this package — {@code LoontailHooks}
 * + {@code HookSink} — on the bootstrap classloader (a nested {@code loontail-bridge.jar} excluded from the
 * main jar and appended in premain), so the instrumented game classes can resolve the injected
 * {@code INVOKESTATIC} via bootstrap parent-delegation. The implementation ({@code HookDispatcher}) and the
 * rest of the agent — which use {@code java.net.http} and other platform-loader modules the bootstrap
 * loader cannot host — stay on the app classloader and are reached across the loader boundary through this
 * interface, so its method signatures use only {@code Object}/primitives.
 */
public interface HookSink {

    void onClientTick();

    void onRenderEnter(Object screen, Object guiGraphics, int mouseX, int mouseY);

    void onRenderExit();

    boolean onMouseClick(Object screen, double mouseX, double mouseY, int button);

    boolean onMouseScroll(Object screen, double mouseX, double mouseY, double scrollX, double scrollY);

    boolean onKeyPress(Object screen, int keyCode, int scanCode, int modifiers);

    boolean onCharTyped(Object screen, char codePoint, int modifiers);

    boolean onKeyPressEvent(Object screen, Object keyEvent);

    boolean onMouseClickEvent(Object screen, Object mouseEvent);

    boolean onCharTypedEvent(Object screen, Object charEvent);
}
