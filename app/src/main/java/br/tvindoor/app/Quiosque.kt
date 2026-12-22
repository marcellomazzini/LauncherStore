package br.tvindoor.app

import android.app.Activity
import android.app.ActivityManager
import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import org.json.JSONObject

class Admin : DeviceAdminReceiver()

/**
 * Trava total do modo quiosque (lock task). Só existe quando o app é "device owner", ativado uma vez por ADB:
 * adb shell dpm set-device-owner br.tvindoor.app/.Admin
 * A trava básica (PIN nas telas) fica no tv.html.
 */
object Quiosque {
    private fun dpm(c: Context) = c.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
    private fun adm(c: Context) = ComponentName(c, Admin::class.java)

    fun dono(c: Context): Boolean = try { dpm(c)?.isDeviceOwnerApp(c.packageName) == true } catch (e: Exception) { false }

    fun aplica(a: Activity, cfg: JSONObject) {
        val d = dpm(a) ?: return
        if (!dono(a)) return
        val q = cfg.optJSONObject("quiosque") ?: JSONObject()
        try {
            if (q.optBoolean("on") && q.optString("nivel") == "total") {
                val pk = LinkedHashSet<String>()
                pk.add(a.packageName)
                if (q.optBoolean("apps")) cfg.optJSONArray("apps")?.let { l ->
                    for (i in 0 until l.length()) l.optJSONObject(i)?.optString("pkg")?.takeIf { it.isNotEmpty() }?.let { pk.add(it) }
                }
                if (cfg.optJSONObject("musica")?.optBoolean("on") == true) pk.addAll(Musica.PACOTES)
                d.setLockTaskPackages(adm(a), pk.toTypedArray())
                val f = IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME); addCategory(Intent.CATEGORY_DEFAULT) }
                d.addPersistentPreferredActivity(adm(a), f, ComponentName(a, MainActivity::class.java))
                if (!travado(a)) a.startLockTask()
            } else {
                d.clearPackagePersistentPreferredActivities(adm(a), a.packageName)
                solta(a)
            }
        } catch (e: Exception) { }
    }

    private fun travado(a: Activity) =
        (a.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE

    /** Libera até o app voltar para a frente (depois do PIN, para abrir as configurações). */
    fun solta(a: Activity) { try { if (travado(a)) a.stopLockTask() } catch (e: Exception) { } }

    /** Devolve a TV ao normal: sem isso o app não pode ser desinstalado. */
    @Suppress("DEPRECATION")
    fun remove(a: Activity) {
        try {
            solta(a)
            dpm(a)?.let { it.clearPackagePersistentPreferredActivities(adm(a), a.packageName); it.clearDeviceOwnerApp(a.packageName) }
        } catch (e: Exception) { }
    }
}
