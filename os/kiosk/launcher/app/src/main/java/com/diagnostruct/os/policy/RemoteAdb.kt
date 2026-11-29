package com.diagnostruct.os.policy

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.provider.Settings
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.diagnostruct.os.KioskConfig
import java.util.concurrent.TimeUnit

/**
 * Acceso remoto por adb sin cable.
 *
 * Android apaga la depuracion inalambrica en cada reinicio y cada vez que se
 * cae el Wi-Fi. Con WRITE_SECURE_SETTINGS (se concede una sola vez por USB:
 * `adb shell pm grant com.diagnostruct.os android.permission.WRITE_SECURE_SETTINGS`)
 * el kiosco la vuelve a encender al arrancar y al recuperar el Wi-Fi. El puerto
 * cambia en cada encendido; el PC lo busca por Tailscale (HERRAMIENTAS\conectar-tablet.ps1).
 *
 * Solo sirve en Wi-Fi, y en una red nueva Android pide confirmarla en pantalla:
 * ese aviso no puede abrirse con el kiosco anclado, asi que una red nueva se
 * acepta una vez desde el modo mantenimiento.
 */
object RemoteAdb {

    private const val TAG = "RemoteAdb"
    private const val ADB_WIFI_ENABLED = "adb_wifi_enabled"
    private const val PERIODIC_WORK = "diagnostruct_adb_inalambrico"

    @Volatile
    private var callbackRegistrado = false

    fun tienePermiso(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED

    private fun enWifi(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        return cm.allNetworks.any { red ->
            cm.getNetworkCapabilities(red)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
    }

    /** Enciende la depuracion inalambrica si hay Wi-Fi y esta apagada. */
    fun asegurar(context: Context) {
        if (!tienePermiso(context)) {
            Log.w(TAG, "Sin WRITE_SECURE_SETTINGS: el adb inalambrico no se reactiva solo")
            return
        }
        if (!enWifi(context)) return
        val cr = context.contentResolver
        if (Settings.Global.getInt(cr, Settings.Global.ADB_ENABLED, 0) != 1) return
        if (Settings.Global.getInt(cr, ADB_WIFI_ENABLED, 0) == 1) return
        runCatching { Settings.Global.putInt(cr, ADB_WIFI_ENABLED, 1) }
            .onSuccess { Log.i(TAG, "Depuracion inalambrica encendida") }
            .onFailure { Log.e(TAG, "No se pudo encender la depuracion inalambrica", it) }
    }

    /**
     * Deja el kiosco vigilando el Wi-Fi mientras viva el proceso, y un repaso
     * cada 15 minutos por si el proceso se reinicio entre medias.
     */
    /**
     * Enciende WifiDebugAcceptService, que acepta el aviso de red que Android 12
     * repite en cada arranque. Queda guardado en los ajustes, asi que en los
     * arranques siguientes el sistema lo levanta antes de que salga el aviso.
     */
    private fun activarAceptador(context: Context) {
        val cr = context.contentResolver
        val propio = ComponentName(context, WifiDebugAcceptService::class.java)
        val actuales = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            .orEmpty().split(':').filter { it.isNotBlank() }
        val yaEsta = actuales.any { ComponentName.unflattenFromString(it) == propio }
        runCatching {
            if (!yaEsta) {
                Settings.Secure.putString(
                    cr,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                    (actuales + propio.flattenToString()).joinToString(":"),
                )
                Log.i(TAG, "Aceptador del aviso de red encendido")
            }
            if (Settings.Secure.getInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 0) != 1) {
                Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            }
        }.onFailure { Log.e(TAG, "No se pudo encender el aceptador del aviso de red", it) }
    }

    fun vigilar(context: Context) {
        val app = context.applicationContext
        if (!tienePermiso(app)) {
            Log.w(TAG, "Sin WRITE_SECURE_SETTINGS: el adb inalambrico no se reactiva solo")
            return
        }
        activarAceptador(app)
        asegurar(app)

        if (!callbackRegistrado) {
            val cm = app.getSystemService(ConnectivityManager::class.java)
            if (cm != null) {
                val pedido = NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .build()
                runCatching {
                    cm.registerNetworkCallback(pedido, object : ConnectivityManager.NetworkCallback() {
                        override fun onAvailable(network: Network) = asegurar(app)
                    })
                    callbackRegistrado = true
                }.onFailure { Log.e(TAG, "No se pudo vigilar el Wi-Fi", it) }
            }
        }

        val periodico = PeriodicWorkRequestBuilder<RemoteAdbWorker>(15, TimeUnit.MINUTES).build()
        runCatching {
            WorkManager.getInstance(app).enqueueUniquePeriodicWork(
                PERIODIC_WORK,
                ExistingPeriodicWorkPolicy.KEEP,
                periodico,
            )
        }
    }
}

class RemoteAdbWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        // En mantenimiento no se insiste: en una red sin aceptar, cada intento
        // abre el aviso de Android, y cada 15 minutos estorbaria al tecnico.
        // Ahi basta el aviso que sale al conectarse al Wi-Fi.
        if (KioskConfig.kioskEnabled(applicationContext)) {
            RemoteAdb.asegurar(applicationContext)
        }
        return Result.success()
    }
}
