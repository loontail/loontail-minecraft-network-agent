package com.loontail.network.agent.minecraft.hooks;

/**
 * The callback surface behind {@link LoontailHooks}, kept as a separate interface so the two of them
 * form a tiny {@code java.base}-only bridge. Under an isolating mod loader (Fabric/Quilt, Forge) the
 * agent exposes <em>only</em> {@code LoontailHooks} + {@code HookSink} on the bootstrap classloader so
 * the instrumented game classes can resolve them; the implementation ({@code HookDispatcher}) and the
 * rest of the agent — which use {@code java.net.http} and other platform-loader modules the bootstrap
 * loader cannot see — stay on the app classloader. The implementation is published into
 * {@code LoontailHooks} via {@link LoontailHooks#setSink} and reached across that loader boundary
 * through this interface, so its method signatures use only {@code Object}/primitives.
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
