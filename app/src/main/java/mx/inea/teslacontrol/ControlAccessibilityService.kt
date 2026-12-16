package mx.inea.teslacontrol

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent

/**
 * Manos del control externo SIN ADB y SIN dev options.
 * Solo gestos (tap/swipe) que ordena Rubén desde la pantalla del Tesla.
 * No lee el contenido de Rappi, no auto-acepta pedidos, no toca GPS.
 * Superficie mínima a propósito: canPerformGestures, sin canRetrieveWindowContent
 * en la config XML si el OEM lo permite (ver res/xml/accessibility_service_config.xml).
 */
class ControlAccessibilityService : AccessibilityService() {

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Solo nos interesa el paquete en primer plano para saber cuándo
        // Rappi salió y toca restaurar dev options (DevGate.restore).
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            foregroundPackage = event.packageName?.toString()
        }
    }

    override fun onServiceConnected() { instance = this }
    override fun onDestroy() { if (instance === this) instance = null; super.onDestroy() }
    override fun onInterrupt() {}

    fun tap(x: Float, y: Float, durationMs: Long = 60) {
        val path = Path().apply { moveTo(x, y) }
        dispatch(GestureDescription.StrokeDescription(path, 0, durationMs))
    }

    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 250) {
        val path = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
        dispatch(GestureDescription.StrokeDescription(path, 0, durationMs))
    }

    fun back() = performGlobalAction(GLOBAL_ACTION_BACK)
    fun home() = performGlobalAction(GLOBAL_ACTION_HOME)
    fun recents() = performGlobalAction(GLOBAL_ACTION_RECENTS)

    private fun dispatch(stroke: GestureDescription.StrokeDescription) {
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    companion object {
        @Volatile var foregroundPackage: String? = null
        @Volatile var instance: ControlAccessibilityService? = null
    }
}
