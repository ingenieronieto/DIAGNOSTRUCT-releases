package com.diagnostruct.os.policy

import android.content.Context
import android.util.Log
import com.diagnostruct.os.KioskConfig
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Aplica la politica del kiosco fuera del hilo principal.
 *
 * Repasar todos los paquetes instalados para ocultarlos tarda lo suficiente
 * como para bloquear el arranque si se hace en `Application.onCreate` o dentro
 * de un receptor. No lleva ninguna restriccion de red a proposito: el blindaje
 * del equipo tiene que quedar puesto tambien en una obra sin cobertura.
 */
class PolicyWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.Default) {
        val policy = KioskPolicy(applicationContext)

        // Sin propiedad del dispositivo no hay nada que aplicar, y reintentar no
        // lo arreglaria: eso se resuelve volviendo a dar de alta el equipo.
        if (!policy.isDeviceOwner) {
            Log.w(TAG, "Sin Device Owner: no hay politica que aplicar")
            return@withContext Result.success()
        }

        // En mantenimiento el tecnico esta trabajando sobre el equipo: instalar
        // una aplicacion dispara PACKAGE_ADDED, y reaplicar aqui volvia a
        // bloquearlo todo y a ocultar lo recien instalado a mitad de la tarea.
        // La politica se repone al pulsar "Volver al kiosco". En su lugar se
        // vuelven a mostrar todas las aplicaciones: asi cualquier disparo
        // (arranque, PACKAGE_ADDED, "Reaplicar") deja todo a la vista en
        // mantenimiento, aunque una pasada anterior las hubiera ocultado.
        if (!KioskConfig.kioskEnabled(applicationContext)) {
            Log.i(TAG, "Kiosco en mantenimiento: se muestran todas las aplicaciones")
            runCatching { policy.showAllApps() }
            return@withContext Result.success()
        }

        if (policy.applyAll()) {
            Result.success()
        } else {
            Log.w(TAG, "Algun paso de la politica fallo; se reintentara")
            Result.retry()
        }
    }

    private companion object {
        const val TAG = "PolicyWorker"
    }
}

object PolicyScheduler {

    private const val WORK_NAME = "diagnostruct_politica"

    /**
     * Encola la aplicacion de la politica. Las llamadas seguidas se colapsan en
     * una sola ejecucion, que es lo deseable cuando el arranque dispara varias
     * a la vez.
     */
    fun applyNow(context: Context) {
        val request = OneTimeWorkRequestBuilder<PolicyWorker>().build()
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    /**
     * Al entrar en mantenimiento: cancela la pasada que pudiera estar en
     * curso (la del arranque o la de "Volver al kiosco") y encola otra, que
     * en mantenimiento solo muestra las aplicaciones. Sin esto, una pasada
     * que ya habia empezado terminaba de ocultarlas despues del boton.
     */
    fun showAllForMaintenance(context: Context) {
        val wm = WorkManager.getInstance(context.applicationContext)
        wm.cancelUniqueWork(WORK_NAME)
        val request = OneTimeWorkRequestBuilder<PolicyWorker>()
            .setInitialDelay(3, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        wm.enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, request)
    }
}
