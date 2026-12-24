package br.tvindoor.app

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

/**
 * A Fire TV lê o ícone no meio da atualização e às vezes fica sem nenhum.
 * Ligar ou desligar uma peça vazia do app faz o Android avisar "este app mudou", e os launchers leem o ícone de novo.
 */
object Icone {
    fun renova(c: Context) {
        try {
            val p = c.getSharedPreferences("icone", Context.MODE_PRIVATE)
            val v = c.packageManager.getPackageInfo(c.packageName, 0).lastUpdateTime
            if (p.getLong("v", 0) == v) return
            p.edit().putLong("v", v).apply()
            val peca = ComponentName(c, IconeReceiver::class.java)
            val ligada = c.packageManager.getComponentEnabledSetting(peca) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            c.packageManager.setComponentEnabledSetting(peca,
                if (ligada) PackageManager.COMPONENT_ENABLED_STATE_DISABLED else PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
        } catch (e: Exception) { }
    }
}

class AtualizouReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) = Icone.renova(c.applicationContext)
}

class IconeReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) { }
}
