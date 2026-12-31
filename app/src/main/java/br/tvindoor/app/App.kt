package br.tvindoor.app

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        try { Vigia.nasceu(this) } catch (e: Throwable) { }
        try {
            Server(this).start(30_000, false)
        } catch (e: Exception) {
            e.printStackTrace()
        }
        try { Ligou.vigia(this) } catch (e: Exception) { }
        try { Casa.cuida(this) } catch (e: Throwable) { }
        android.os.Handler(mainLooper).postDelayed({ Icone.renova(this) }, 15_000)
    }
    override fun onTrimMemory(level: Int) { super.onTrimMemory(level); Vigia.aperto(level) }
    override fun onLowMemory() { super.onLowMemory(); Vigia.aperto(80) }
}
