package com.autoperf.ai
import android.app.*
import android.content.Intent
import android.os.IBinder
import kotlin.concurrent.thread

class AutoService : Service() {
  private var worker: Thread? = null
  override fun onBind(i: Intent?): IBinder? = null
  private fun note(text: String): Notification = Notification.Builder(this, "auto")
    .setSmallIcon(android.R.drawable.ic_menu_compass).setContentTitle("Deteksi game aktif").setContentText(text).build()
  override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
    val nm = getSystemService(NotificationManager::class.java)
    nm.createNotificationChannel(NotificationChannel("auto", "Deteksi game", NotificationManager.IMPORTANCE_LOW))
    startForeground(1, note("Membaca kondisi HP"))
    if (worker == null) worker = thread {
      try {
        var last = ""
        while (!Thread.currentThread().isInterrupted) {
          val pref = getSharedPreferences("s", 0)
          val app = Tuner.foreground()
          val st = Tuner.stats()
          val game = isGame(this, app)
          val state = when {
            st.temp >= pref.getInt("limit", 43) -> "hot"
            game -> "game:$app"
            else -> "normal"
          }
          if (state != last) {
            when {
              state == "hot" -> Tuner.apply(this, "battery")
              game -> { val p = pref.getString("p:$app", "performance")!!; Tuner.apply(this, p)
                if (pref.getBoolean("clean", true)) Tuner.cleanRam() }
              else -> Tuner.restore(this)
            }
            last = state
            nm.notify(1, note(if (state == "hot") "Panas, mode hemat" else if (game) "Mode gaming: $app" else "Menunggu game"))
          }
          Thread.sleep(4000)
        }
      } catch (e: InterruptedException) {}
    }
    return START_STICKY
  }
  override fun onDestroy() {
    val w = worker
    w?.interrupt()
    thread { w?.join(); Tuner.restore(applicationContext) }
  }
}

fun isGame(c: android.content.Context, pkg: String): Boolean {
  if (pkg.isBlank()) return false
  if (c.getSharedPreferences("s", 0).contains("p:$pkg")) return true
  return try { c.packageManager.getApplicationInfo(pkg, 0).category == android.content.pm.ApplicationInfo.CATEGORY_GAME } catch (e: Exception) { false }
}
