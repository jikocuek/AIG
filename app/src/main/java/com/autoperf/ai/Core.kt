package com.autoperf.ai
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object Root {
  fun run(cmd: String): String = try {
    val p = ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
    val out = p.inputStream.bufferedReader().readText().trim()
    p.waitFor(); out
  } catch (e: Exception) { "" }
  fun available() = run("id").contains("uid=0")
}

data class Stats(val temp: Float, val ramUsed: Int, val battery: Int, val mhz: Int, val gov: String)

object Tuner {
  private const val P = "/sys/devices/system/cpu/cpufreq/policy*"
  fun stats(): Stats {
    val o = Root.run("cat /sys/class/power_supply/battery/temp; cat /sys/class/power_supply/battery/capacity; " +
      "awk '/MemTotal/{t=\$2}/MemAvailable/{a=\$2}END{print int((t-a)*100/t)}' /proc/meminfo; " +
      "cat /sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq; cat /sys/devices/system/cpu/cpu0/cpufreq/scaling_governor").lines()
    fun n(i: Int) = o.getOrNull(i)?.toIntOrNull() ?: 0
    return Stats(n(0) / 10f, n(2), n(1), n(3) / 1000, o.getOrNull(4) ?: "?")
  }
  private fun backup(c: Context) {
    val s = c.getSharedPreferences("s", 0)
    // boot_id: cadangan hanya berlaku untuk boot ini
    val boot = Root.run("cat /proc/sys/kernel/random/boot_id")
    if (s.getString("boot", "") == boot) return
    val cmd = Root.run("for p in $P; do echo \"echo \$(cat \$p/scaling_governor) > \$p/scaling_governor; echo \$(cat \$p/scaling_max_freq) > \$p/scaling_max_freq;\"; done")
    if (cmd.isNotBlank()) s.edit().putString("boot", boot).putString("orig", cmd).apply()
  }
  // AI hanya boleh memilih nama profil; perintah root ditulis tetap di sini.
  fun apply(c: Context, profile: String) {
    backup(c)
    val (gov, pct) = when (profile) { "performance" -> "performance" to 100; "battery" -> "schedutil" to 70; else -> "schedutil" to 100 }
    Root.run("for p in $P; do echo $gov > \$p/scaling_governor; m=\$(cat \$p/cpuinfo_max_freq); echo \$((m*$pct/100)) > \$p/scaling_max_freq; done")
  }
  fun restore(c: Context) { c.getSharedPreferences("s", 0).getString("orig", null)?.let { Root.run(it) } }
  fun cleanRam() { Root.run("am kill-all; sync; echo 3 > /proc/sys/vm/drop_caches") }
}

object Ai {
  fun decide(c: Context, s: Stats): Pair<String, String> {
    if (s.temp >= 43f) return "battery" to "Suhu ${s.temp}°C, diturunkan demi keamanan"
    val pref = c.getSharedPreferences("s", 0)
    val key = pref.getString("key", "").orEmpty()
    val fallback = if (s.battery < 25) "battery" else "balanced"
    if (key.isBlank()) return fallback to "Mode offline (API key kosong)"
    return try {
      val prompt = "Android: suhu ${s.temp}C, RAM ${s.ramUsed}%, baterai ${s.battery}%, CPU ${s.mhz}MHz. " +
        "Balas hanya JSON {\"profile\":\"performance|balanced|battery\",\"reason\":\"alasan singkat bahasa Indonesia\"}"
      val body = JSONObject().put("model", pref.getString("model", "openrouter/auto"))
        .put("max_tokens", 300)
        .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
      val h = URL("https://openrouter.ai/api/v1/chat/completions").openConnection() as HttpURLConnection
      h.requestMethod = "POST"; h.doOutput = true; h.connectTimeout = 15000; h.readTimeout = 30000
      h.setRequestProperty("Authorization", "Bearer $key")
      h.setRequestProperty("Content-Type", "application/json")
      h.outputStream.use { it.write(body.toString().toByteArray()) }
      if (h.responseCode != 200) return fallback to "OpenRouter error ${h.responseCode}"
      val txt = JSONObject(h.inputStream.bufferedReader().readText()).getJSONArray("choices")
        .getJSONObject(0).getJSONObject("message").getString("content")
      val j = JSONObject(txt.substring(txt.indexOf('{'), txt.lastIndexOf('}') + 1))
      val p = j.getString("profile").takeIf { it in listOf("performance", "balanced", "battery") } ?: fallback
      p to j.optString("reason")
    } catch (e: Exception) { fallback to "AI gagal dihubungi" }
  }
}
