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
  private const val G = "/sys/class/devfreq/*mali* /sys/class/devfreq/*gpu* /sys/class/kgsl/kgsl-3d0/devfreq"
  @Synchronized private fun backup(c: Context) {
    val s = c.getSharedPreferences("s", 0)
    val boot = Root.run("cat /proc/sys/kernel/random/boot_id")
    if (s.getString("boot", "") == boot) return
    val cmd = Root.run("for p in $P; do for f in scaling_governor scaling_max_freq scaling_min_freq scaling_max_freq; do echo \"echo \$(cat \$p/\$f) > \$p/\$f;\"; done; done; " +
      "for g in $G; do [ -f \$g/max_freq ] && for f in max_freq min_freq max_freq; do echo \"echo \$(cat \$g/\$f) > \$g/\$f;\"; done; done")
    if (cmd.isNotBlank()) s.edit().putString("boot", boot).putString("orig", cmd).apply()
  }
  // Semua nilai dibatasi ke rentang bawaan kernel.
  fun apply(c: Context, profile: String) {
    backup(c)
    val gov = if (profile == "performance") "performance" else "schedutil"
    cpuLimit(c, if (profile == "battery") 70 else 100)
    Root.run("for p in $P; do echo $gov > \$p/scaling_governor; done")
    gpu(c, profile)
  }
  fun cpuLimit(c: Context, pct: Int) {
    backup(c)
    Root.run("for p in $P; do cat \$p/cpuinfo_min_freq > \$p/scaling_min_freq; m=\$(cat \$p/cpuinfo_max_freq); echo \$((m*${pct.coerceIn(40, 100)}/100)) > \$p/scaling_max_freq; done")
  }
  fun gpu(c: Context, profile: String) {
    backup(c)
    Root.run("for g in $G; do [ -f \$g/available_frequencies ] || continue; l=\$(tr ' ' '\\n' < \$g/available_frequencies | grep . | sort -n); " +
      "lo=\$(echo \"\$l\" | head -1); hi=\$(echo \"\$l\" | tail -1); mid=\$(echo \"\$l\" | awk '{a[NR]=\$1}END{print a[int((NR+1)/2)]}'); " +
      when (profile) { "performance" -> "n=\$mid; x=\$hi"; "battery" -> "n=\$lo; x=\$mid"; else -> "n=\$lo; x=\$hi" } +
      "; echo \$lo > \$g/min_freq; echo \$x > \$g/max_freq; echo \$n > \$g/min_freq; done")
  }
  fun gpuInfo() = Root.run("for g in $G; do [ -f \$g/cur_freq ] && echo \$((\$(cat \$g/cur_freq)/1000000)) MHz && break; done").ifBlank { "tidak didukung" }
  fun cores() = Root.run("for c in /sys/devices/system/cpu/cpu[0-9]*; do cat \$c/online 2>/dev/null || echo 1; done").lines().map { it == "1" }
  // cpu0 tidak boleh dimatikan
  fun core(i: Int, on: Boolean) { if (i > 0) Root.run("echo ${if (on) 1 else 0} > /sys/devices/system/cpu/cpu$i/online") }
  fun thermals() = Root.run("for z in /sys/class/thermal/thermal_zone*; do echo \"\$(cat \$z/type) \$(cat \$z/temp)\"; done 2>/dev/null")
    .lines().mapNotNull { val v = it.substringAfterLast(' ').toFloatOrNull() ?: return@mapNotNull null
      val t = if (v > 1000) v / 1000 else v
      if (t in 1f..150f) it.substringBeforeLast(' ') to t else null }.sortedByDescending { it.second }.take(8)
  fun foreground() = Root.run("dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity'")
    .let { Regex(" ([\\w.]+)/").find(it)?.groupValues?.get(1) ?: "" }
  fun restore(c: Context) { c.getSharedPreferences("s", 0).getString("orig", null)?.let { Root.run(it) } }
  fun cleanRam() { Root.run("am kill-all; sync; echo 3 > /proc/sys/vm/drop_caches") }
}

object Ai {
  fun decide(c: Context, s: Stats): Pair<String, String> {
    if (s.temp >= c.getSharedPreferences("s", 0).getInt("limit", 43)) return "battery" to "Suhu ${s.temp}°C, diturunkan demi keamanan"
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

  fun chat(c: Context, history: List<Pair<String, String>>, onToken: (String) -> Unit) {
    val pref = c.getSharedPreferences("s", 0)
    val key = pref.getString("key", "").orEmpty()
    if (key.isBlank()) return onToken("Isi dulu API key OpenRouter di tab Tuning.")
    try {
      val st = Tuner.stats()
      val msgs = JSONArray().put(JSONObject().put("role", "system").put("content",
        "Kamu asisten performa Android, jawab singkat dalam bahasa Indonesia. Kondisi: suhu ${st.temp}C, RAM ${st.ramUsed}%, baterai ${st.battery}%."))
      history.takeLast(10).forEach { msgs.put(JSONObject().put("role", it.first).put("content", it.second)) }
      val h = URL("https://openrouter.ai/api/v1/chat/completions").openConnection() as HttpURLConnection
      h.requestMethod = "POST"; h.doOutput = true; h.connectTimeout = 15000; h.readTimeout = 60000
      h.setRequestProperty("Authorization", "Bearer $key"); h.setRequestProperty("Content-Type", "application/json")
      val body = JSONObject().put("model", pref.getString("model", "openrouter/auto")).put("stream", true).put("max_tokens", 800).put("messages", msgs)
      h.outputStream.use { it.write(body.toString().toByteArray()) }
      if (h.responseCode != 200) return onToken("OpenRouter error ${h.responseCode}")
      h.inputStream.bufferedReader().forEachLine { line ->
        if (line.startsWith("data: {")) {
          val d = JSONObject(line.substring(6)).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta")
          if (d != null && !d.isNull("content")) onToken(d.optString("content"))
        }
      }
    } catch (e: Exception) { onToken("\nKoneksi terputus.") }
  }
}
