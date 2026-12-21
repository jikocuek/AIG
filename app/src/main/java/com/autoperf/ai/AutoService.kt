package com.autoperf.ai
import android.app.*
import android.content.Intent
import android.os.IBinder
import kotlin.concurrent.thread

class AutoService : Service() {
  private var worker: Thread? = null
  override fun onBind(i: Intent?): IBinder? = null
  private fun note(text: String): Notification = Notification.Builder(this, "auto")
    .setSmallIcon(android.R.drawable.ic_menu_compass).setContentTitle("Auto AI aktif").setContentText(text).build()
  override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
    val nm = getSystemService(NotificationManager::class.java)
    nm.createNotificationChannel(NotificationChannel("auto", "Auto AI", NotificationManager.IMPORTANCE_LOW))
    startForeground(1, note("Membaca kondisi HP"))
    if (worker == null) worker = thread {
      try {
        while (!Thread.currentThread().isInterrupted) {
          val (p, why) = Ai.decide(this, Tuner.stats())
          if (Thread.currentThread().isInterrupted) break
          Tuner.apply(this, p)
          nm.notify(1, note("$p: $why"))
          Thread.sleep(120_000)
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
