package br.tvindoor.app

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import org.json.JSONObject

/** Estado real da rede e do Bluetooth da TV, para os ícones do topo. */
object Status {
    fun needsBtPermission(ctx: Context): Boolean =
        Build.VERSION.SDK_INT >= 31 &&
            ctx.checkSelfPermission("android.permission.BLUETOOTH_CONNECT") != PackageManager.PERMISSION_GRANTED

    fun json(ctx: Context): String = JSONObject()
        .put("rede", rede(ctx)).put("sinal", sinal(ctx)).put("bt", bt(ctx)).put("btNome", btNome(ctx)).put("fire", Musica.fire).toString()

    /** wifi | cabo | nao */
    private fun rede(ctx: Context): String = try {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        when {
            caps == null -> "nao"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "cabo"
            else -> "wifi"
        }
    } catch (e: Exception) { "nao" }

    @Suppress("DEPRECATION")
    private fun sinal(ctx: Context): Int = try {
        val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        WifiManager.calculateSignalLevel(wm.connectionInfo.rssi, 5)
    } catch (e: Exception) { 4 }

    @SuppressLint("MissingPermission")
    private fun btNome(ctx: Context): String {
        try {
            if (needsBtPermission(ctx)) return ""
            val ad = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter ?: return ""
            for (d in ad.bondedDevices) {
                // 0x0400 = áudio e vídeo (caixas, fones, soundbars)
                if (d.bluetoothClass?.majorDeviceClass == 0x0400 && d.javaClass.getMethod("isConnected").invoke(d) == true) return d.name ?: "Caixa Bluetooth"
            }
        } catch (e: Exception) { }
        return ""
    }

    /** sem (TV sem Bluetooth) | desligado | ligado | conectado */
    @SuppressLint("MissingPermission")
    private fun bt(ctx: Context): String {
        try {
            val ad: BluetoothAdapter =
                (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter ?: return "sem"
            if (!ad.isEnabled) return "desligado"
            if (needsBtPermission(ctx)) return "ligado"
            for (p in intArrayOf(BluetoothProfile.A2DP, BluetoothProfile.HEADSET, 4)) {
                try {
                    if (ad.getProfileConnectionState(p) == BluetoothProfile.STATE_CONNECTED) return "conectado"
                } catch (e: Exception) { }
            }
            for (d in ad.bondedDevices) {
                try {
                    if (d.javaClass.getMethod("isConnected").invoke(d) == true) return "conectado"
                } catch (e: Exception) { }
            }
            return "ligado"
        } catch (e: Exception) { return "sem" }
    }
}
