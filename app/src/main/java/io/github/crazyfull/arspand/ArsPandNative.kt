package io.github.crazyfull.arspand

/**
 * ArsPandCore's C API (src/main/jni/arspand_jni.cpp). Strings cross the boundary as UTF-8 byte arrays; the `String`
 * functions below are the ones the app uses. The native functions block (network) unless they say otherwise: call them
 * from a background thread, never from the UI thread.
 */
object ArsPandNative {
    // results of a sync (ARSPAND_* of ArsPandCore.h)
    const val OK = 0
    const val INVALID_CREDENTIALS = 1
    const val ACCOUNT_DISABLED = 2
    const val SELLER_REQUIRED = 3
    const val TOO_MANY_ATTEMPTS = 4
    const val BAD_REQUEST = 5
    const val SERVER_ERROR = 6
    const val NETWORK_ERROR = 7

    /** The core inside the app is too old to have the call (sessions, change password). */
    const val UNSUPPORTED = 99

    /** Change password: no answer came and the server could not be asked either; the password may or may not be changed. */
    const val PASSWORD_UNKNOWN = 100

    /** Called on a library thread after every finished sync of the timer. */
    interface AuthListener {
        fun onSync(status: Int, httpStatus: Int, changed: Boolean, cleared: Boolean, message: ByteArray?)
    }

    init {
        System.loadLibrary("arspand")
    }

    @JvmStatic external fun initLibrary()
    @JvmStatic external fun apiVersion(): Int
    @JvmStatic external fun lastError(): ByteArray?
    @JvmStatic external fun logSnapshot(): ByteArray?

    @JvmStatic external fun checkServer(server: ByteArray): Boolean
    @JvmStatic external fun authCreate(server: ByteArray, user: ByteArray, password: ByteArray): Long
    @JvmStatic external fun authDestroy(handle: Long)
    @JvmStatic external fun authSetListener(handle: Long, listener: AuthListener?)
    @JvmStatic external fun authSetCredentials(handle: Long, user: ByteArray, password: ByteArray)
    @JvmStatic external fun authSetSeller(handle: Long, seller: ByteArray)
    @JvmStatic external fun authSetClientInfo(handle: Long, platform: ByteArray, osVersion: ByteArray, appVersion: ByteArray)
    @JvmStatic external fun authSync(handle: Long): Int
    @JvmStatic external fun authStart(handle: Long)
    @JvmStatic external fun authStop(handle: Long)
    @JvmStatic external fun authRequestNow(handle: Long): Boolean
    @JvmStatic external fun authDataJson(handle: Long): ByteArray?
    @JvmStatic external fun authRestoreData(handle: Long, json: ByteArray): Boolean
    @JvmStatic external fun authClearData(handle: Long)
    @JvmStatic external fun authNoticesJson(handle: Long): ByteArray?
    @JvmStatic external fun authMarkNoticesShown(handle: Long, ids: LongArray)

    /** [status] is an IntArray(1) that receives the status; the result is the body of the answer as received (or null). Blocks. */
    @JvmStatic external fun authSessions(handle: Long, limit: Int, before: Long, status: IntArray): ByteArray?
    @JvmStatic external fun authChangePassword(handle: Long, newPassword: ByteArray, status: IntArray): ByteArray?

    @JvmStatic external fun coreCreate(auth: Long, configId: Long, options: ByteArray?): Long
    @JvmStatic external fun coreRun(handle: Long): Int
    @JvmStatic external fun coreStop(handle: Long)
    @JvmStatic external fun coreDestroy(handle: Long)
    @JvmStatic external fun coreConnectedTunnels(handle: Long): Int
    @JvmStatic external fun coreAuthRefused(handle: Long): Int
    /** How many times the server disconnected the user (its session is over then); 0 with a core without the function. */
    @JvmStatic external fun coreServerDisconnects(handle: Long): Int
    @JvmStatic external fun coreSetScreenOff(handle: Long, screenOff: Boolean)
    @JvmStatic external fun coreUploadedBytes(handle: Long): Long
    @JvmStatic external fun coreDownloadedBytes(handle: Long): Long
    /** Milliseconds until the core's next automatic connect try; -1 when none is waiting (or the core has no such function). */
    @JvmStatic external fun coreNextRetryMs(handle: Long): Int
    @JvmStatic external fun coreVersionBytes(): ByteArray?

    // ---- String versions ----
    private fun bytes(text: String): ByteArray = text.toByteArray(Charsets.UTF_8)
    private fun text(data: ByteArray?): String? = data?.toString(Charsets.UTF_8)

    fun error(): String = text(lastError()) ?: ""
    fun log(): String = text(logSnapshot()) ?: ""
    fun isServerAcceptable(server: String): Boolean = checkServer(bytes(server))
    /** Creates the account client. It always tells the server which app and version it is (AppInfo). */
    fun createAuth(server: String, user: String, password: String): Long {
        val handle = authCreate(bytes(server), bytes(user), bytes(password))
        if (handle != 0L)
            authSetClientInfo(handle, bytes(AppInfo.PLATFORM), bytes(AppInfo.osVersion), bytes(AppInfo.versionName))
        return handle
    }
    fun setCredentials(handle: Long, user: String, password: String) = authSetCredentials(handle, bytes(user), bytes(password))
    /** One page of the connection history: the status and the answer (JSON text, or null). Not on the UI thread. */
    fun sessions(handle: Long, limit: Int, before: Long): Pair<Int, String?> {
        val status = IntArray(1)
        val answer = text(authSessions(handle, limit, before, status))
        return status[0] to answer
    }

    /** Changes the password: the status and the answer (JSON text, or null). Not on the UI thread. */
    fun changePassword(handle: Long, newPassword: String): Pair<Int, String?> {
        val status = IntArray(1)
        val answer = text(authChangePassword(handle, bytes(newPassword), status))
        return status[0] to answer
    }
    fun setSeller(handle: Long, seller: String) = authSetSeller(handle, bytes(seller))
    fun dataJson(handle: Long): String? = text(authDataJson(handle))
    fun restoreData(handle: Long, json: String): Boolean = authRestoreData(handle, bytes(json))
    fun noticesJson(handle: Long): String? = text(authNoticesJson(handle))
    /** The version of the ArsPandCore inside this app (empty when the core is too old to tell). */
    fun coreVersion(): String = text(coreVersionBytes()) ?: ""
    fun createCore(auth: Long, configId: Long, optionsJson: String?): Long = coreCreate(auth, configId, optionsJson?.let { bytes(it) })
    fun message(data: ByteArray?): String = text(data) ?: ""
}
