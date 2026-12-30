package app.carlauncher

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class Net { WIFI, MOBILE, NONE }

/** What the hidden system bar would have shown: the internet connection in use, and whether Bluetooth is on. */
class Status(private val context: Context) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val bluetoothAdapter = context.getSystemService(BluetoothManager::class.java)?.adapter
    private val mainHandler = Handler(Looper.getMainLooper())

    var net by mutableStateOf(Net.NONE)
        private set
    var bluetooth by mutableStateOf(false)
        private set

    private val networks = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, c: NetworkCapabilities) {
            val next = if (c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) Net.MOBILE else Net.WIFI
            mainHandler.post { net = next }
        }
        override fun onLost(network: Network) {
            mainHandler.post { net = Net.NONE }
        }
    }
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { bluetooth = bluetoothAdapter?.isEnabled == true }
    }

    fun start() {
        net = Net.NONE // the callback reports the current network right away, and nothing when there is none
        runCatching {
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O ->
                    connectivity.registerDefaultNetworkCallback(networks, mainHandler)
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.N ->
                    connectivity.registerDefaultNetworkCallback(networks)
                else ->
                    connectivity.registerNetworkCallback(
                        NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(),
                        networks,
                    )
            }
        }
        bluetooth = bluetoothAdapter?.isEnabled == true
        context.registerReceiver(receiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
    }

    fun stop() {
        runCatching { connectivity.unregisterNetworkCallback(networks) }
        runCatching { context.unregisterReceiver(receiver) }
    }
}
