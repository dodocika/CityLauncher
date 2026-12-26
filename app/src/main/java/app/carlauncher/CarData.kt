package app.carlauncher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Parcel
import android.os.SystemClock

private const val PACKAGE = "com.spd.carinfo"
private const val GET_INT = 9 // the calls that change something in the car have other numbers, and none is ever made here
private const val REVERSE = 140011

/** Asks the car service of SPD head units one thing: is the car in reverse? Then the camera must not be covered. */
class CarData(private val context: Context) {
    @Volatile private var service: IBinder? = null
    @Volatile private var bound = false
    @Volatile private var askedAt = 0L

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) { service = binder }
        override fun onServiceDisconnected(name: ComponentName) { service = null }
    }

    /** The car service exists but has not answered yet, so [reversing] cannot be trusted. During boot it may start after us. */
    val pending get() = bound && service == null && SystemClock.elapsedRealtime() - askedAt < 8_000

    /** Flag 0: joins the service if it runs, and never starts it. */
    fun connect() {
        askedAt = SystemClock.elapsedRealtime()
        if (!bound) bound = runCatching { context.bindService(Intent("$PACKAGE.service").setPackage(PACKAGE), connection, 0) }.getOrDefault(false)
    }

    fun disconnect() {
        if (bound) runCatching { context.unbindService(connection) }
        bound = false
        service = null
    }

    /** False also when the service does not say, or when this is another kind of head unit. */
    fun reversing(): Boolean {
        val binder = service ?: return false
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken("$PACKAGE.ICarInfoAidlInterface")
            data.writeInt(REVERSE)
            data.writeInt(0)
            binder.transact(GET_INT, data, reply, 0) && reply.run { readException(); readInt() != 0 }
        } catch (_: Exception) { // the service went away
            false
        } finally {
            data.recycle()
            reply.recycle()
        }
    }
}
