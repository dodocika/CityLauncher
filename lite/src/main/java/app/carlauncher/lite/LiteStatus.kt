package app.carlauncher.lite

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.Looper

enum class LiteNet { WIFI, MOBILE, NONE }

class LiteStatus(
    private val context: Context,
    private val onChanged: () -> Unit,
) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val bluetoothAdapter = context.getSystemService(BluetoothManager::class.java)?.adapter
    private val mainHandler = Handler(Looper.getMainLooper())

    var net: LiteNet = LiteNet.NONE
        private set
    var bluetooth: Boolean = false
        private set

    private val networks = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, c: NetworkCapabilities) {
            val next = if (c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) LiteNet.MOBILE else LiteNet.WIFI
            mainHandler.post {
                if (net != next) {
                    net = next
                    onChanged()
                }
            }
        }

        override fun onLost(network: Network) {
            mainHandler.post {
                if (net != LiteNet.NONE) {
                    net = LiteNet.NONE
                    onChanged()
                }
            }
        }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val bt = bluetoothAdapter?.isEnabled == true
            if (bluetooth != bt) {
                bluetooth = bt
                onChanged()
            }
        }
    }

    fun start() {
        net = LiteNet.NONE
        runCatching {
            val cm = connectivity ?: return@runCatching
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O -> cm.registerDefaultNetworkCallback(networks, mainHandler)
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.N -> cm.registerDefaultNetworkCallback(networks)
                else -> cm.registerNetworkCallback(
                    NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(),
                    networks,
                )
            }
        }
        bluetooth = bluetoothAdapter?.isEnabled == true
        runCatching { context.registerReceiver(receiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)) }
        onChanged()
    }

    fun stop() {
        runCatching { connectivity?.unregisterNetworkCallback(networks) }
        runCatching { context.unregisterReceiver(receiver) }
    }
}
