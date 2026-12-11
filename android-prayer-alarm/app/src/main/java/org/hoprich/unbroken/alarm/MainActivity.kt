package org.hoprich.unbroken.alarm

import android.Manifest
import android.app.*
import android.content.*
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.view.Gravity
import android.widget.*

class MainActivity : Activity() {
    private lateinit var message: TextView
    private lateinit var login: Button
    private val observer: (String,String) -> Unit = { state, note ->
        if (state == "ready") showDashboard() else {
            showLogin()
            message.text = note
            login.isEnabled = state == "login"
            if (state == "retry") {
                (login.parent as LinearLayout).addView(Button(this).apply { text = "Retry session"; setOnClickListener { AuthSessionManager.restore() } })
                (login.parent as LinearLayout).addView(Button(this).apply { text = "Sign out"; setOnClickListener { signOut() } })
            }
        }
    }
    private fun showLogin() {
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32,32,32,32) }
        layout.addView(TextView(this).apply { text = "The Unbroken Fellowship — Member sign-in"; textSize = 23f })
        val email = EditText(this).apply { hint = "Email"; inputType = 33; isSaveEnabled = false }
        val password = EditText(this).apply { hint = "Password"; inputType = 129; isSaveEnabled = false }
        login = Button(this).apply { text = "Sign in" }
        message = TextView(this)
        layout.addView(email); layout.addView(password); layout.addView(login); layout.addView(message)
        setContentView(ScrollView(this).apply { addView(layout) })
        login.setOnClickListener {
            val e = email.text.toString().trim(); val p = password.text.toString(); password.text.clear()
            if (e.isBlank() || p.isBlank()) { message.text = "Enter email and password."; return@setOnClickListener }
            AuthSessionManager.login(e,p)
        }
    }
    private fun signOut() {
        val manager = getSystemService(ALARM_SERVICE) as AlarmManager
        PendingIntent.getBroadcast(this,101,Intent(this,PrayerAlarmReceiver::class.java),PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)?.let { manager.cancel(it); it.cancel() }
        stopService(Intent(this,PrayerAlarmService::class.java))
        AuthSessionManager.signOut()
    }
    override fun onStart() { super.onStart(); AuthSessionManager.attach(this,observer) }
    override fun onStop() { AuthSessionManager.detach(observer); super.onStop() }
    private fun showDashboard() {
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(32,32,32,32) }
        val title = TextView(this).apply { text = "The Unbroken Fellowship\nPrayer Alarm Prototype"; textSize = 23f; gravity = Gravity.CENTER }
        val schedule = Button(this).apply { text = "Schedule test alarm (2 minutes)" }
        val status = TextView(this).apply { text = "Test only. Not connected to prayer appointments."; gravity = Gravity.CENTER }
        layout.addView(title); layout.addView(schedule); layout.addView(status); layout.addView(Button(this).apply { text = "Sign out"; setOnClickListener { signOut() } }); setContentView(layout)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            layout.addView(Button(this).apply { text = "Enable notifications"; setOnClickListener { requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 10) } })
        }
        schedule.setOnClickListener {
            val manager = getSystemService(ALARM_SERVICE) as AlarmManager
            if (Build.VERSION.SDK_INT >= 31 && !manager.canScheduleExactAlarms()) {
                startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
                status.text = "Enable exact alarms, then tap Schedule again."
                return@setOnClickListener
            }
            val intent = Intent(this, PrayerAlarmReceiver::class.java)
            val pi = PendingIntent.getBroadcast(this, 101, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 120000L, pi)
            status.text = "Test alarm scheduled for 2 minutes from now. You may lock the screen."
        }
    }
}
