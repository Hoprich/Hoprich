package org.hoprich.unbroken.alarm

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.util.concurrent.Executors

// All public methods are called on the main thread; storage and network are serialised.
internal object AuthSessionManager {
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private lateinit var store: SecureSessionStore
    private var listener: ((String, String) -> Unit)? = null
    private var state = "initial"
    private var message = ""
    private var session: JSONObject? = null // worker only
    @Volatile private var generation = 0L // main only
    private val persistenceLock = Any()
    private val tick = Runnable { restore() }
    private fun publish(s: String, m: String) {
        state = s; message = m; listener?.invoke(s,m)
    }
    fun attach(context: Context, callback: (String,String) -> Unit) {
        if (!::store.isInitialized) store = SecureSessionStore(context.applicationContext)
        listener = callback
        if (state == "initial" || state == "ready") restore() else callback(state,message)
    }
    fun detach(callback: (String,String) -> Unit) {
        if (listener === callback) { listener = null; main.removeCallbacks(tick) }
    }
    private fun authenticate(login: (() -> JSONObject)? = null) {
        if (state == "busy" || state == "blocked") return
        main.removeCallbacks(tick)
        val g = ++generation
        publish("busy", "Checking session…")
        worker.execute {
            var result = "login"; var note = "Sign in to continue."; var delay = 0L
            try {
                val old = if (login == null) session ?: store.load() else null
                if (login != null) synchronized(persistenceLock) { check(g == generation); store.beginLogin() }
                val candidate = if (login != null) login() else old?.let {
                    if (session == null || it.optLong("elapsed_expiry") <= android.os.SystemClock.elapsedRealtime()+60000L) AuthClient.refresh(it) else it
                }
                if (candidate != null) {
                    // Retain rotated credentials in memory for retry, never expose them to UI.
                    session = candidate
                    synchronized(persistenceLock) {
                        check(g == generation)
                        store.save(JSONObject(candidate.toString()).put("verified",false))
                    }
                    val id = AuthClient.verify(candidate)
                    require(id.isNotBlank() && id == candidate.getString("member_id"))
                    require(old == null || old.optString("member_id",id) == id)
                    synchronized(persistenceLock) { check(g == generation); store.save(candidate.put("verified",true)) }
                    result = "ready"; note = "Authenticated"
                    delay = (candidate.getLong("elapsed_expiry") - android.os.SystemClock.elapsedRealtime() - 60000L).coerceAtLeast(1000L)
                }
            } catch (e: Exception) {
                if (e is AuthFailure && e.code in setOf("invalid_credentials","refresh_token_not_found","refresh_token_already_used","session_not_found","user_not_found")) {
                    session = null
                    val cleared = runCatching { synchronized(persistenceLock) { check(g == generation); store.clear() } }.isSuccess
                    result = if (cleared) "login" else "blocked"
                    note = if (cleared) "Session rejected. Sign in again." else "Session clearance failed. Clear app data."
                } else {
                    result = "retry"; note = "Session not verified. Check connection and retry, or sign out."
                }
            }
            main.post {
                if (g == generation) {
                    publish(result,note)
                    if (result == "ready" && listener != null) main.postDelayed(tick,delay)
                }
            }
        }
    }
    fun restore() = authenticate()
    fun login(email: String,password: String) { if (state == "login") authenticate { AuthClient.login(email,password) } }
    fun signOut() {
        main.removeCallbacks(tick)
        val g: Long
        val stored: JSONObject?
        val durable: Boolean
        synchronized(persistenceLock) {
            g = ++generation
            // Capture before invalidation, including cold/retry sessions.
            stored = runCatching { store.load() }.getOrNull()
            durable = runCatching { store.clear() }.isSuccess
        }
        publish("busy","Signing out…")
        worker.execute {
            val old = session ?: stored
            session = null
            val cleared = durable || runCatching { synchronized(persistenceLock) { store.clear() } }.isSuccess
            val revoked = old != null && runCatching {
                // Always renew for revocation: persisted elapsed time may predate reboot.
                val s = AuthClient.refresh(old)
                AuthClient.logout(s)
            }.isSuccess
            main.post { if (g == generation) publish(if (cleared) "login" else "blocked", if (!cleared) "Local clearance failed. Clear app data before reopening." else if (revoked) "Signed out." else "Local session cleared; remote revocation not confirmed.") }
        }
    }
}
