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
 * Solo actua sobre el dialogo de Wi-Fi de SystemUI, que se reconoce por su
 * actividad o por el texto con la direccion BSSID. El aviso de depuracion USB
 * (huella RSA de un PC nuevo) usa el mismo casillero y NO se toca: un cable
 * conectado por un extrano no debe quedar autorizado.
 */
class WifiDebugAcceptService : AccessibilityService() {

    private var dialogoWifiVisible = false

    override fun onServiceConnected() {
        Log.i(TAG, "Servicio conectado")
        // Si el aviso salio antes de que el servicio arrancara, se revisa ya.
        revisar(rootInActiveWindow, porTexto = true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.packageName != SYSTEMUI) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            dialogoWifiVisible = event.className?.toString() == WIFI_DEBUGGING_ACTIVITY
        }
        revisar(rootInActiveWindow, porTexto = !dialogoWifiVisible)
    }

    private fun revisar(raiz: AccessibilityNodeInfo?, porTexto: Boolean) {
        if (raiz == null || raiz.packageName != SYSTEMUI) return
        if (porTexto) {
            val mensaje = raiz.findAccessibilityNodeInfosByViewId("android:id/message")
                .firstOrNull()?.text?.toString().orEmpty()
            if (!mensaje.contains("BSSID")) return
        }
        val casilla = raiz.findAccessibilityNodeInfosByViewId("android:id/alwaysUse").firstOrNull()
        val permitir = raiz.findAccessibilityNodeInfosByViewId("android:id/button1").firstOrNull()
            ?: return
        if (casilla != null && casilla.isCheckable && !casilla.isChecked) {
            casilla.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
        if (permitir.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            Log.i(TAG, "Aviso de depuracion inalambrica aceptado")
            dialogoWifiVisible = false
        }
    }

    override fun onInterrupt() = Unit

    private companion object {
        const val TAG = "WifiDebugAccept"
        const val SYSTEMUI = "com.android.systemui"
        const val WIFI_DEBUGGING_ACTIVITY = "com.android.systemui.wifi.WifiDebuggingActivity"
    }
}
