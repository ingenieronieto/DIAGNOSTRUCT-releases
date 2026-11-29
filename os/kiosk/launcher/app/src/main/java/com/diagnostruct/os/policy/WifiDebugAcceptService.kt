package com.diagnostruct.os.policy

import android.accessibilityservice.AccessibilityService
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Acepta solo el aviso «Permitir la depuracion inalambrica en esta red».
 *
 * Android 12 no logra leer su lista de redes de confianza al arrancar
 * (AdbDebuggingManager: «Expected keyStore, but got tag=adbKey») y vuelve a
 * preguntar por la misma red en cada encendido. Sin alguien que toque
 * «Permitir», el adb por red no se abre. Este servicio lo toca.
 *
 * Solo actua sobre el dialogo de Wi-Fi de SystemUI, y exige las dos señales:
 * - la ventana es WifiDebuggingActivity cada vez que el sistema informa cual
 *   es (si informa otra, no se toca nada). Solo cuando el servicio arranca con
 *   el aviso ya abierto no hay ese dato, y ahi vale la segunda señal sola;
 * - el mensaje trae la direccion BSSID.
 * El aviso de depuracion USB (huella RSA de un PC nuevo) usa el mismo casillero
 * y NO se toca: un cable conectado por un extrano no debe quedar autorizado.
 */
class WifiDebugAcceptService : AccessibilityService() {

    /** Ultima ventana de SystemUI que informo el sistema; null si aun no informo ninguna. */
    private var claseVentana: String? = null

    override fun onServiceConnected() {
        Log.i(TAG, "Servicio conectado")
        // Si el aviso salio antes de que el servicio arrancara, se revisa ya.
        revisar(rootInActiveWindow)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.packageName != SYSTEMUI) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            claseVentana = event.className?.toString()
        }
        revisar(rootInActiveWindow)
    }

    private fun revisar(raiz: AccessibilityNodeInfo?) {
        if (raiz == null || raiz.packageName != SYSTEMUI) return
        val clase = claseVentana
        if (clase != null && clase != WIFI_DEBUGGING_ACTIVITY) return
        val mensaje = raiz.findAccessibilityNodeInfosByViewId("android:id/message")
            .firstOrNull()?.text?.toString().orEmpty()
        if (!mensaje.contains("BSSID")) return
        val casilla = raiz.findAccessibilityNodeInfosByViewId("android:id/alwaysUse").firstOrNull()
        val permitir = raiz.findAccessibilityNodeInfosByViewId("android:id/button1").firstOrNull()
            ?: return
        if (casilla != null && casilla.isCheckable && !casilla.isChecked) {
            casilla.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
        if (permitir.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            Log.i(TAG, "Aviso de depuracion inalambrica aceptado (ventana: ${clase ?: "sin informar"})")
        }
    }

    override fun onInterrupt() = Unit

    private companion object {
        const val TAG = "WifiDebugAccept"
        const val SYSTEMUI = "com.android.systemui"
        const val WIFI_DEBUGGING_ACTIVITY = "com.android.systemui.wifi.WifiDebuggingActivity"
    }
}
