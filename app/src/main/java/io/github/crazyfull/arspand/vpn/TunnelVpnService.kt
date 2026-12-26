package io.github.crazyfull.arspand.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.VpnService
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import hev.htproxy.TProxyService
import io.github.crazyfull.arspand.ArsPandNative
import io.github.crazyfull.arspand.MainActivity
import io.github.crazyfull.arspand.R
import io.github.crazyfull.arspand.data.Repository
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Locale

/**
 * Foreground VPN service: runs ArsPandCore (a SOCKS5 listener on loopback, tunnels to the server the user picked) and the
 * hev-socks5-tunnel engine that turns the phone's IP traffic into SOCKS5 connections.
 *
 *   apps -> TUN -> hev-socks5-tunnel -> SOCKS5 127.0.0.1:port -> ArsPandCore -> server
 *
 * The core starts first; the TUN interface and the engine are started when the first tunnel is connected, so the phone
 * keeps its normal network while the app is still connecting. After that they stay until the user disconnects.
 *
 * The app itself is excluded from the VPN, so the tunnel connections do not loop back into the TUN.
 */
class TunnelVpnService : VpnService() {
    companion object {
        const val ACTION_START = "io.github.crazyfull.arspand.START"
        const val ACTION_STOP = "io.github.crazyfull.arspand.STOP"

        private const val TAG = "ArsPand"
        private const val CHANNEL_ID = "vpn"
        private const val NOTIFICATION_ID = 1
        private const val HEV_CONFIG_FILE = "hev-socks5-tunnel.yml"
        private const val POLL_MS = 500L

        // after an outage this long the server has given up the old tunnels, so the next connection is a new session
        private const val SESSION_LOST_MS = 60_000L

        // the addresses of the TUN interface and of the engine's mapped DNS
        private const val SOCKS_ADDRESS = "127.0.0.1"
        private const val SOCKS_FALLBACK_PORT = 1080
        private const val TUN_IPV4 = "198.18.0.1"
        private const val TUN_IPV6 = "fc00::1"
        private const val DNS_ADDRESS = "198.18.0.2"
        private const val MAPPED_NETWORK = "100.64.0.0"
        private const val MAPPED_NETMASK = "255.192.0.0"
        private const val MTU = 1500

        @Volatile
        private var instance: TunnelVpnService? = null

        fun requestStart(context: Context) {
            val intent = Intent(context, TunnelVpnService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= 26)
                context.startForegroundService(intent)
            else
                context.startService(intent)
        }

        /** Stops the tunnel when it runs (nothing to do otherwise). */
        fun requestStop(context: Context) {
            if (instance == null)
                return
            try {
                context.startService(Intent(context, TunnelVpnService::class.java).setAction(ACTION_STOP))
            } catch (e: RuntimeException) {
                Log.w(TAG, "cannot ask the service to stop", e)
            }
        }
    }

    private val lock = Any()
    private val handler = Handler(Looper.getMainLooper())
    private var tun: ParcelFileDescriptor? = null
    private var core = 0L
    private var coreThread: Thread? = null
    private var hevStarted = false
    @Volatile
    private var stopping = false
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var screenReceiverRegistered = false
    private var lastRefused = 0
    private var socksPort = SOCKS_FALLBACK_PORT

    // The "connection" of the screen follows the session of the server. The core counts since it started: base = its counters
    // when the session began, lost = its counters, the time and the server's disconnects when the last tunnel dropped.
    private var sessionStartedAt = 0L
    private var baseUploaded = 0L
    private var baseDownloaded = 0L
    private var lostAt = 0L
    private var lostUploaded = 0L
    private var lostDownloaded = 0L
    private var lostDisconnects = 0
    private var seenDisconnects = 0

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (core != 0L)
                ArsPandNative.coreSetScreenOff(core, Intent.ACTION_SCREEN_OFF == intent.action)
        }
    }

    private val poller = object : Runnable {
        override fun run() {
            if (!poll())
                return
            handler.postDelayed(this, POLL_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopTunnel(VpnState.Disconnected)
            stopSelf()
            return START_NOT_STICKY
        }

        // must be called within seconds of startForegroundService()
        showForeground(VpnState.Connecting)
        startTunnel()
        return START_NOT_STICKY
    }

    override fun onRevoke() {
        // the user turned the VPN off in the system dialog, or another VPN app took over
        stopTunnel(VpnState.Disconnected)
        stopSelf()
    }

    override fun onDestroy() {
        stopTunnel(VpnStatus.state.value.let { if (it is VpnState.Failed) it else VpnState.Disconnected })
        instance = null
        super.onDestroy()
    }

    // ---------------------------------------------------------------------------------------- start / stop

    private fun startTunnel() {
        synchronized(lock) {
            val current = VpnStatus.state.value
            if ((current is VpnState.Connecting || current is VpnState.Connected) && core != 0L)
                return

            VpnStatus.set(VpnState.Connecting)
            stopping = false
            lastRefused = 0
            sessionStartedAt = 0L
            baseUploaded = 0L
            baseDownloaded = 0L
            lostAt = 0L
            lostDisconnects = 0
            seenDisconnects = 0
            lostUploaded = 0L
            lostDownloaded = 0L
            VpnStatus.setTraffic(TrafficStats())

            val auth = Repository.authHandle
            val configId = Repository.selectedServerId.value
            if (auth == 0L || configId == 0L) {
                failLocked(FailReason.NoServer)
                return
            }
            // a disabled account or one without a usable plan does not get to the server (and to RADIUS) at all
            if (Repository.snapshot.value.account?.canConnect == false) {
                failLocked(FailReason.Account)
                return
            }
            // the seller may have changed the account since the last sync: a disabled one stops this connection
            Repository.refresh()

            acquireLocks()
            socksPort = findFreePort()
            val options = JSONObject().put("listenAddress", SOCKS_ADDRESS).put("listenPort", socksPort).toString()

            // 1. ArsPandCore: the SOCKS5 listener on loopback and the tunnels to the server
            val handle = ArsPandNative.createCore(auth, configId, options)
            if (handle == 0L) {
                Log.e(TAG, "cannot create the core: " + ArsPandNative.error())
                failLocked(FailReason.Core)
                return
            }
            core = handle
            coreThread = Thread({
                val code = ArsPandNative.coreRun(handle)
                onCoreExited(handle, code)
            }, "arspand-core").also { it.start() }
            registerScreenReceiver()

            // the TUN interface and the engine come later (startTunLocked), when a tunnel is up: until then the phone's
            // traffic is not touched
            handler.removeCallbacks(poller)
            handler.postDelayed(poller, POLL_MS)
        }
    }

    /**
     * The TUN interface and the engine that moves packets between it and the SOCKS5 port. Called once, when the first
     * tunnel is connected. False: it failed and the service is stopping.
     */
    private fun startTunLocked(): Boolean {
        tun = try {
            buildVpn()
        } catch (e: Exception) {
            Log.e(TAG, "cannot establish the VPN", e)
            null
        }
        val fd = tun?.fd
        if (fd == null) {
            failLocked(FailReason.Permission)
            return false
        }

        hevStarted = try {
            val config = File(filesDir, HEV_CONFIG_FILE)
            config.writeText(buildHevConfig(socksPort))
            TProxyService.TProxyStartService(config.absolutePath, fd)
        } catch (e: Throwable) {
            Log.e(TAG, "cannot start the tun2socks engine", e)
            false
        }
        if (!hevStarted) {
            failLocked(FailReason.Engine)
            return false
        }
        return true
    }

    private fun stopTunnel(finalState: VpnState) {
        synchronized(lock) { stopLocked(finalState) }
    }

    private fun stopLocked(finalState: VpnState) {
        stopping = true
        handler.removeCallbacks(poller)
        unregisterScreenReceiver()

        if (hevStarted) {
            try {
                TProxyService.TProxyStopService()
            } catch (t: Throwable) {
                Log.w(TAG, "stopping the engine failed", t)
            }
            hevStarted = false
        }

        tun?.let {
            try {
                it.close()
            } catch (ignored: IOException) {
            }
        }
        tun = null

        val handle = core
        if (handle != 0L) {
            ArsPandNative.coreStop(handle)
            coreThread?.let {
                try {
                    it.join(3000)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
            // after run() has returned the core can go; when the thread is still busy it is left (a leak, not a crash)
            if (coreThread?.isAlive != true)
                ArsPandNative.coreDestroy(handle)
        }
        core = 0L
        coreThread = null

        releaseLocks()
        VpnStatus.setNextRetry(-1)
        VpnStatus.setTraffic(TrafficStats())
        VpnStatus.set(finalState)
        try {
            stopForeground(true)
        } catch (e: RuntimeException) {
            Log.w(TAG, "stopForeground failed", e)
        }
    }

    private fun failLocked(reason: FailReason) {
        stopLocked(VpnState.Failed(reason))
        handler.post { stopSelf() }
    }

    /** Called on the core thread when coreRun() returns. */
    private fun onCoreExited(handle: Long, code: Int) {
        // no lock here: stopLocked() holds it while it joins this thread
        if (stopping || handle != core)
            return
        Log.e(TAG, "the core ended by itself with code $code")
        handler.post {
            synchronized(lock) {
                if (stopping || handle != core)
                    return@post
                stopLocked(VpnState.Failed(FailReason.Core))
            }
            stopSelf()
        }
    }

    // ---------------------------------------------------------------------------------------- polling

    /**
     * Twice a second: connected tunnels decide Connecting / Connected; a refused login or a lost connection asks for a sync.
     * A short drop continues the session of the server (it still holds the old tunnels), so time and traffic go on. After a
     * disconnect by the server or a long outage the session is a new one and both start from zero.
     */
    private fun poll(): Boolean {
        synchronized(lock) {
            val handle = core
            if (stopping || handle == 0L)
                return false

            val connected = ArsPandNative.coreConnectedTunnels(handle)
            if (connected > 0)
                seenDisconnects = ArsPandNative.coreServerDisconnects(handle)
            val uploaded = ArsPandNative.coreUploadedBytes(handle)
            val downloaded = ArsPandNative.coreDownloadedBytes(handle)
            val state = VpnStatus.state.value
            if (connected > 0) {
                if (state !is VpnState.Connected) {
                    if (tun == null && !startTunLocked())
                        return false
                    val newSession = sessionStartedAt == 0L || seenDisconnects != lostDisconnects ||
                        SystemClock.elapsedRealtime() - lostAt >= SESSION_LOST_MS
                    if (newSession) {
                        sessionStartedAt = System.currentTimeMillis()
                        baseUploaded = lostUploaded
                        baseDownloaded = lostDownloaded
                    }
                    VpnStatus.set(VpnState.Connected(sessionStartedAt))
                    showForeground(VpnState.Connected(0))
                }
                VpnStatus.setTraffic(TrafficStats(uploaded - baseUploaded, downloaded - baseDownloaded))
            } else {
                if (state is VpnState.Connected) {
                    lostAt = SystemClock.elapsedRealtime()
                    lostUploaded = uploaded
                    lostDownloaded = downloaded
                    // the count before this drop: a GoAway that caused it is already in the number
                    lostDisconnects = seenDisconnects
                    VpnStatus.set(VpnState.Connecting)
                    VpnStatus.setTraffic(TrafficStats())
                    showForeground(VpnState.Connecting)
                    // the seller may have disconnected or disabled the user: look at the account
                    Repository.refresh()
                }
            }

            VpnStatus.setNextRetry(if (connected > 0) -1 else ArsPandNative.coreNextRetryMs(handle))

            val refused = ArsPandNative.coreAuthRefused(handle)
            if (refused > lastRefused) {
                lastRefused = refused
                // the password may have changed: sign in again (the library throttles it); a 401 ends the VPN
                Repository.refresh()
            }
        }
        return true
    }

    // ---------------------------------------------------------------------------------------- VPN + engine config

    private fun buildVpn(): ParcelFileDescriptor? {
        val builder = Builder()
        builder.setSession(getString(R.string.app_name))
        builder.setMtu(MTU)
        builder.addAddress(TUN_IPV4, 32)
        builder.addRoute("0.0.0.0", 0)
        builder.addDnsServer(DNS_ADDRESS)

        try {
            builder.addAddress(TUN_IPV6, 128)
            builder.addRoute("::", 0)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "IPv6 is not available on this device", e)
        }

        try {
            // the tunnel connections to the server must not go into the VPN again
            builder.addDisallowedApplication(packageName)
        } catch (e: Exception) {
            Log.w(TAG, "cannot exclude the app from the VPN", e)
        }

        if (Build.VERSION.SDK_INT >= 29)
            builder.setMetered(false)

        return builder.establish()
    }

    private fun buildHevConfig(socksPort: Int): String = String.format(
        Locale.US,
        "tunnel:\n" +
            "  mtu: %d\n" +
            "  ipv4: %s\n" +
            "  ipv6: '%s'\n" +
            "socks5:\n" +
            "  port: %d\n" +
            "  address: %s\n" +
            "  udp: 'tcp'\n" +          // UDP in the tunnel; the core carries it or refuses it as the server entry says
            "mapdns:\n" +
            "  address: %s\n" +
            "  port: 53\n" +
            "  network: %s\n" +
            "  netmask: %s\n" +
            "  cache-size: 10000\n" +
            "misc:\n" +
            "  task-stack-size: 81920\n" +
            "  tcp-buffer-size: 65536\n" +
            "  connect-timeout: 10000\n" +
            "  tcp-read-write-timeout: 300000\n" +
            "  log-level: warn\n",
        MTU, TUN_IPV4, TUN_IPV6, socksPort, SOCKS_ADDRESS, DNS_ADDRESS, MAPPED_NETWORK, MAPPED_NETMASK
    )

    /** A free loopback port for the local SOCKS5 listener. */
    private fun findFreePort(): Int {
        return try {
            ServerSocket(0, 1, InetAddress.getByName(SOCKS_ADDRESS)).use { it.localPort }
        } catch (e: IOException) {
            SOCKS_FALLBACK_PORT
        }
    }

    // ---------------------------------------------------------------------------------------- screen and locks

    private fun registerScreenReceiver() {
        try {
            val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
            filter.addAction(Intent.ACTION_SCREEN_ON)
            registerReceiver(screenReceiver, filter)
            screenReceiverRegistered = true
            val power = getSystemService(Context.POWER_SERVICE) as? PowerManager
            if (power != null && core != 0L)
                ArsPandNative.coreSetScreenOff(core, !power.isInteractive)
        } catch (e: RuntimeException) {
            Log.w(TAG, "screen monitor not available", e)
        }
    }

    private fun unregisterScreenReceiver() {
        if (!screenReceiverRegistered)
            return
        try {
            unregisterReceiver(screenReceiver)
        } catch (ignored: RuntimeException) {
        }
        screenReceiverRegistered = false
    }

    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        try {
            val power = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "arspand:core").also {
                it.setReferenceCounted(false)
                it.acquire()
            }
            val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            if (wifi != null) {
                wifiLock = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "arspand:wifi").also {
                    it.setReferenceCounted(false)
                    it.acquire()
                }
            }
        } catch (e: RuntimeException) {
            Log.w(TAG, "cannot acquire the wake locks", e)
        }
    }

    private fun releaseLocks() {
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
            wifiLock?.let { if (it.isHeld) it.release() }
        } catch (e: RuntimeException) {
            Log.w(TAG, "cannot release the wake locks", e)
        }
        wakeLock = null
        wifiLock = null
    }

    // ---------------------------------------------------------------------------------------- notification

    private fun showForeground(state: VpnState) {
        try {
            startForeground(NOTIFICATION_ID, buildNotification(state))
        } catch (e: RuntimeException) {
            // e.g. Android 12+ refuses a foreground start from the background
            Log.w(TAG, "cannot start in the foreground", e)
        }
    }

    private fun pendingFlags(): Int = if (Build.VERSION.SDK_INT >= 23)
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    else
        PendingIntent.FLAG_UPDATE_CURRENT

    private fun buildNotification(state: VpnState): Notification {
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(CHANNEL_ID, getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW)
            manager.createNotificationChannel(channel)
        }

        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), pendingFlags())
        val stop = PendingIntent.getService(
            this, 1, Intent(this, TunnelVpnService::class.java).setAction(ACTION_STOP), pendingFlags()
        )
        val text = if (state is VpnState.Connected) getString(R.string.notification_connected) else getString(R.string.notification_connecting)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(R.drawable.ic_notification, getString(R.string.action_disconnect), stop)
            .build()
    }
}
