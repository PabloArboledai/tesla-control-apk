package mx.inea.teslacontrol

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings

/**
 * DevGate — conmutación REAL y reversible de opciones de desarrollador.
 *
 * Requiere WRITE_SECURE_SETTINGS concedido UNA vez por ADB:
 *   adb shell pm grant mx.inea.teslacontrol android.permission.WRITE_SECURE_SETTINGS
 * Después de eso ADB puede apagarse para siempre: el permiso persiste
 * entre reinicios y no necesita dev options encendidas para usarse.
 *
 * Modo honesto (el único que usa esta app): apaga los tres interruptores
 * antes de abrir Rappi y restaura el estado previo al salir. El control
 * externo NO depende de ADB: lo dan MediaProjection + AccessibilityService.
 * No se oculta el flag dejando ADB vivo por detrás.
 */
object DevGate {
    const val KEY_DEV = "development_settings_enabled" // Settings.Global
    const val KEY_ADB = "adb_enabled"                  // depuración USB
    const val KEY_ADB_WIFI = "adb_wifi_enabled"        // depuración inalámbrica (Android 11+)
    const val RAPPI_PACKAGE = "com.rappi.storekeeper"  // Soy Rappi

    data class State(val dev: Int, val adb: Int, val adbWifi: Int)

    fun hasGrant(ctx: Context): Boolean =
        ctx.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED

    fun read(ctx: Context): State {
        val cr = ctx.contentResolver
        fun g(k: String) = try { Settings.Global.getInt(cr, k, 0) } catch (e: Exception) { 0 }
        return State(g(KEY_DEV), g(KEY_ADB), g(KEY_ADB_WIFI))
    }

    private fun put(ctx: Context, key: String, value: Int): Boolean =
        Settings.Global.putInt(ctx.contentResolver, key, value)

    /** Apaga de verdad: wifi → usb → maestro. Devuelve el estado previo para restaurar. */
    fun turnAllOff(ctx: Context): State {
        check(hasGrant(ctx)) { "Falta WRITE_SECURE_SETTINGS (grant único por ADB)" }
        val prev = read(ctx)
        put(ctx, KEY_ADB_WIFI, 0)
        put(ctx, KEY_ADB, 0)
        put(ctx, KEY_DEV, 0)
        val now = read(ctx)
        check(now == State(0, 0, 0)) { "No se pudo apagar todo: $now (¿OEM snap-back?)" }
        return prev
    }

    /** Restaura el estado previo (maestro primero, luego depuraciones). */
    fun restore(ctx: Context, prev: State) {
        check(hasGrant(ctx)) { "Falta WRITE_SECURE_SETTINGS" }
        put(ctx, KEY_DEV, prev.dev)
        put(ctx, KEY_ADB, prev.adb)
        put(ctx, KEY_ADB_WIFI, prev.adbWifi)
    }

    /** Flujo completo: apagar → abrir Rappi. La restauración la dispara la UI/accesibilidad al salir. */
    fun openRappiClean(ctx: Context): State {
        val prev = turnAllOff(ctx)
        val intent = ctx.packageManager.getLaunchIntentForPackage(RAPPI_PACKAGE)
            ?: error("Soy Rappi ($RAPPI_PACKAGE) no está instalado")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        return prev
    }
}
