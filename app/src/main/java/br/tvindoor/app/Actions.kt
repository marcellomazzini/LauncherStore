package br.tvindoor.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast

object Actions {
    private fun first(ctx: Context, vararg list: Intent): Boolean {
        for (i in list) {
            try {
                // Aberta pela nossa tela, a configuração fica por cima do launcher e o botão Voltar retorna para ele.
                if (ctx !is android.app.Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                Vigia.abrimos(); ctx.startActivity(i)
                return true
            } catch (e: Exception) { }
        }
        return false
    }

    private fun tv(cls: String) = Intent().setComponent(ComponentName("com.android.tv.settings", cls))
    private fun amz(cls: String) = Intent().setComponent(ComponentName("com.amazon.tv.launcher", cls))
    private fun amzSettings(cls: String) = Intent().setComponent(ComponentName("com.amazon.tv.settings.v2", cls))
    private fun amzOld(cls: String) = Intent().setComponent(ComponentName("com.amazon.tv.settings", cls))

    /** Abre a escolha da tela inicial do Android (Apps padrão). */
    fun homeSettings(ctx: Context) {
        val ok = first(
            ctx,
            Intent(Settings.ACTION_HOME_SETTINGS),
            Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS),
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        )
        if (!ok) toast(ctx, "Abra Configurações, Apps, Apps padrão e Tela inicial")
    }

    /** Pede ao Android para tornar este launcher o padrão. */
    fun setDefault(ctx: Context) {
        if (Musica.fire) { toast(ctx, "A Fire TV não permite trocar o launcher. No painel, veja Ajustes, Atualização"); return }
        val a = MainActivity.inst
        if (a != null) a.runOnUiThread { a.requestHome() } else homeSettings(ctx)
    }

    /** Volta ao launcher de fábrica: libera a escolha e abre a tela de seleção do Android. */
    @Suppress("DEPRECATION")
    fun factory(ctx: Context) {
        try { ctx.packageManager.clearPackagePreferredActivities(ctx.packageName) } catch (e: Exception) { }
        homeSettings(MainActivity.inst ?: ctx)
        toast(ctx, "Escolha o launcher original da TV na lista. Se não abrir: Configurações, Apps, Apps padrão e Tela inicial")
    }

    fun toast(ctx: Context, msg: String) {
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            Toast.makeText(ctx.applicationContext, msg, Toast.LENGTH_LONG).show()
        }
    }

    /** O YouTube da Fire TV é outro aplicativo, feito para a Amazon. */
    fun equivale(pkg: String): String = if (Musica.fire && pkg.startsWith("com.google.android.youtube")) "com.amazon.firetv.youtube" else pkg

    /** O app do ícone não está instalado: abre o equivalente do Android ou a loja. */
    fun semApp(ctx: Context, pkg: String) {
        fun ver(u: String) = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(u))
        val ok = if (Musica.fire && pkg != "@tv") first(ctx, ver(if (pkg == "@arquivos") "amzn://apps/android?s=file%20manager" else "amzn://apps/android?p=" + equivale(pkg)))
        else when (pkg) {
            "@tv" -> first(ctx, Intent(Intent.ACTION_VIEW, android.media.tv.TvContract.Channels.CONTENT_URI))
            "@arquivos" -> first(ctx, Intent(Intent.ACTION_VIEW).setDataAndType(android.net.Uri.parse("content://com.android.externalstorage.documents/root/primary"), "vnd.android.document/root"),
                ver("market://search?q=gerenciador%20de%20arquivos&c=apps"))
            else -> first(ctx, ver("market://details?id=$pkg"), ver("https://play.google.com/store/apps/details?id=$pkg"))
        }
        toast(ctx, when {
            pkg == "@tv" && !ok -> "Esta TV não tem app de TV ao vivo. Use o botão de entrada do controle"
            ok && pkg.startsWith("@") -> return
            ok -> "App não instalado. Instale pela loja"
            else -> "App não instalado nesta TV. Troque no painel, em Ajustes, Tela inicial"
        })
    }

    fun wifi(ctx: Context) {
        if (Musica.fire && first(ctx, amzSettings("com.amazon.tv.settings.v2.tv.network.NetworkActivity"), amzOld("com.amazon.tv.settings.tv.network.NetworkActivity"))) return
        if (!first(ctx, Intent(Settings.ACTION_WIFI_SETTINGS),
                tv("com.android.tv.settings.connectivity.NetworkActivity"),
                amzSettings("com.amazon.tv.settings.v2.tv.network.NetworkActivity"),
                amzOld("com.amazon.tv.settings.tv.network.NetworkActivity"),
                Intent(Settings.ACTION_SETTINGS)))
            toast(ctx, "Não foi possível abrir o Wi-Fi")
    }

    fun bluetooth(ctx: Context) {
        // Na Fire TV, o atalho comum do Android existe mas não abre nada: ela tem os dela.
        if (Musica.fire) {
            val tela = "tv.controllers_bluetooth_devices.ControllersAndBluetoothActivity"
            if (first(ctx, Intent("com.amazon.device.settings.action.INPUT_DEVICES"), amzSettings("com.amazon.tv.settings.v2.$tela"),
                    Intent("com.amazon.device.settings.action.HURLEY"), amzOld("com.amazon.tv.settings.$tela"))) return
            first(ctx, Intent(Settings.ACTION_SETTINGS))
            toast(ctx, "Abra Configurações, Controles e dispositivos Bluetooth, Outros dispositivos Bluetooth")
            return
        }
        if (!first(ctx, Intent(Settings.ACTION_BLUETOOTH_SETTINGS),
                tv("com.android.tv.settings.accessories.AddAccessoryActivity"),
                tv("com.android.tv.settings.accessories.BluetoothAccessoryActivity"),
                Intent(Settings.ACTION_SETTINGS)))
            toast(ctx, "Não foi possível abrir o Bluetooth")
    }

    fun android(ctx: Context) {
        if (!first(ctx, Intent(Settings.ACTION_SETTINGS), tv("com.android.tv.settings.MainSettings"),
                amzSettings("com.amazon.tv.settings.v2.tv.MainSettingsActivity"),
                amzOld("com.amazon.tv.settings.tv.TvSettingsActivity"),
                Intent("android.settings.SETTINGS")))
            toast(ctx, "Esta TV não deixa abrir as configurações por aqui. Use o botão de configurações do controle")
    }
}
