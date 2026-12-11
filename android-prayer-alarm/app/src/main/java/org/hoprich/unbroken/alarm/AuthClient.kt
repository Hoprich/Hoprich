package org.hoprich.unbroken.alarm

import org.json.JSONObject
import java.net.URL
import javax.net.ssl.HttpsURLConnection

internal class AuthFailure(val status: Int, val code: String): Exception()
internal object AuthClient {
    private const val base = "https://mknqsryjnveoyfjzrtcg.supabase.co/auth/v1/"
    private const val key = "sb_publishable_2TwrR0If0edpu2hd-0CohA_yFTlNd4J"
    private fun request(path: String, body: JSONObject? = null, token: String? = null, method: String = "POST"): JSONObject {
        val c = URL(base + path).openConnection() as HttpsURLConnection
        try {
            c.instanceFollowRedirects = false
            c.connectTimeout = 15000; c.readTimeout = 15000
            c.requestMethod = method
            c.setRequestProperty("apikey", key)
            c.setRequestProperty("Accept", "application/json")
            if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                c.doOutput = true; c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val status = c.responseCode
            if (status !in 200..299) {
                val code = runCatching { JSONObject(c.errorStream?.bufferedReader()?.use { it.readText() } ?: "{}").optString("error_code") }.getOrDefault("")
                throw AuthFailure(status, code)
            }
            val raw = c.inputStream.bufferedReader().use { it.readText() }
            return if (raw.isBlank()) JSONObject() else JSONObject(raw)
        } finally { c.disconnect() }
    }
    fun login(email: String, password: String) = session(request("token?grant_type=password", JSONObject().put("email",email).put("password",password)))
    fun refresh(s: JSONObject) = session(request("token?grant_type=refresh_token", JSONObject().put("refresh_token",s.getString("refresh_token"))))
    private fun session(s: JSONObject): JSONObject {
        require(s.getString("access_token").isNotBlank() && s.getString("refresh_token").isNotBlank())
        val ttl = s.getLong("expires_in")
        require(ttl > 0 && ttl <= 604800)
        return JSONObject().put("access_token",s.getString("access_token")).put("refresh_token",s.getString("refresh_token")).put("expires_at",System.currentTimeMillis() + ttl * 1000L).put("elapsed_expiry",android.os.SystemClock.elapsedRealtime() + ttl * 1000L).put("member_id",s.getJSONObject("user").getString("id"))
    }
    fun verify(s: JSONObject): String = request("user",token=s.getString("access_token"),method="GET").getString("id")
    fun logout(s: JSONObject) { request("logout?scope=local",token=s.getString("access_token")) }
}
