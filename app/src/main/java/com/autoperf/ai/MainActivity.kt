package com.autoperf.ai
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*

val Ink = Color(0xFF10151F); val Bone = Color(0xFFE9E4D8); val Signal = Color(0xFFFF5A36); val Mute = Color(0xFF8B93A3)

class MainActivity : ComponentActivity() {
  private val pref by lazy { getSharedPreferences("s", 0) }
  override fun onCreate(b: Bundle?) {
    super.onCreate(b)
    if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)
    setContent {
      MaterialTheme(colorScheme = darkColorScheme(primary = Signal, onPrimary = Ink, background = Ink, surface = Ink, onSurface = Bone)) {
        Surface(Modifier.fillMaxSize()) { App() }
      }
    }
  }
  private suspend fun <T> io(f: () -> T) = withContext(Dispatchers.IO) { f() }

  @Composable fun Head(t: String) {
    HorizontalDivider(color = Bone.copy(alpha = .25f))
    Text(t, fontFamily = FontFamily.Serif, fontSize = 22.sp)
  }
  @Composable fun Pick(label: String, on: Boolean, click: () -> Unit) =
    TextButton(click) { Text(label, color = if (on) Signal else Mute) }

  @Composable fun App() {
    var root by remember { mutableStateOf<Boolean?>(null) }
    var tab by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { root = io { Root.available() } }
    if (root != true) {
      Box(Modifier.fillMaxSize().padding(32.dp), Alignment.Center) {
        Text(if (root == null) "Memeriksa akses root…" else "Izinkan akses root, lalu buka ulang app.")
      }
      return
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
      Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        when (tab) { 0 -> Home(); 1 -> Games(); 2 -> Tune(); else -> Chat() }
      }
      Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
        listOf("Beranda", "Game", "Tuning", "Chat").forEachIndexed { i, n -> Pick(n, tab == i) { tab = i } }
      }
    }
  }

  @Composable fun Home() {
    val scope = rememberCoroutineScope()
    var s by remember { mutableStateOf(Stats(0f, 0, 0, 0, "-")) }
    var gpu by remember { mutableStateOf("-") }
    var zones by remember { mutableStateOf(listOf<Pair<String, Float>>()) }
    var msg by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { while (true) { s = io { Tuner.stats() }; gpu = io { Tuner.gpuInfo() }; zones = io { Tuner.thermals() }; delay(2000) } }
    Text("Performa", fontFamily = FontFamily.Serif, fontSize = 40.sp)
    Text("${s.temp}°", fontFamily = FontFamily.Serif, fontSize = 96.sp, color = if (s.temp >= 40) Signal else Bone)
    Text("Suhu baterai", color = Mute)
    listOf("CPU" to "${s.mhz} MHz, ${s.gov}", "GPU" to gpu, "RAM" to "${s.ramUsed}%", "Baterai" to "${s.battery}%").forEach {
      Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Text(it.first, color = Mute); Text(it.second) }
    }
    Button({ msg = "Menganalisis…"; scope.launch { msg = io { val (p, why) = Ai.decide(this@MainActivity, Tuner.stats()); Tuner.apply(this@MainActivity, p); "$p: $why" } } },
      Modifier.fillMaxWidth()) { Text("Optimalkan dengan AI") }
    if (msg.isNotEmpty()) Text(msg)
    Head("Thermal")
    zones.forEach { Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Text(it.first, color = Mute); Text("%.1f°".format(it.second)) } }
  }

  @Composable fun Games() {
    var all by remember { mutableStateOf(false) }
    var rev by remember { mutableStateOf(0) }
    var apps by remember { mutableStateOf(listOf<Pair<String, String>>()) }
    LaunchedEffect(all, rev) {
      apps = io { packageManager.getInstalledApplications(0)
        .filter { packageManager.getLaunchIntentForPackage(it.packageName) != null && (all || isGame(this@MainActivity, it.packageName)) }
        .map { it.packageName to packageManager.getApplicationLabel(it).toString() }.sortedBy { it.second.lowercase() } }
    }
    Text("Game", fontFamily = FontFamily.Serif, fontSize = 40.sp)
    Row {
      Button({ startForegroundService(Intent(this@MainActivity, AutoService::class.java)) }) { Text("Nyalakan deteksi") }
      TextButton({ stopService(Intent(this@MainActivity, AutoService::class.java)) }) { Text("Matikan") }
    }
    var clean by remember { mutableStateOf(pref.getBoolean("clean", true)) }
    Row(verticalAlignment = Alignment.CenterVertically) {
      Switch(clean, { clean = it; pref.edit().putBoolean("clean", it).apply() }); Text("  Bersihkan RAM saat game dibuka")
    }
    Pick(if (all) "Tampilkan game saja" else "Tambah dari semua app", false) { all = !all }
    if (apps.isEmpty()) Text("Belum ada game terdeteksi. Tambahkan dari semua app.", color = Mute)
    apps.forEach { (pkg, name) ->
      val cur = remember(rev, pkg) { pref.getString("p:$pkg", null) }
      Head(name)
      Row(Modifier.horizontalScroll(rememberScrollState())) {
        listOf("Ngebut" to "performance", "Seimbang" to "balanced", "Hemat" to "battery").forEach { (l, p) ->
          Pick(l, cur == p) { pref.edit().putString("p:$pkg", p).apply(); rev++ } }
        Pick("Reset", false) { pref.edit().remove("p:$pkg").apply(); rev++ }
        Pick("Main", false) { packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it) } }
      }
    }
  }

  @Composable fun Tune() {
    val scope = rememberCoroutineScope()
    var cpu by remember { mutableStateOf(100f) }
    var limit by remember { mutableStateOf(pref.getInt("limit", 43).toFloat()) }
    var cores by remember { mutableStateOf(listOf<Boolean>()) }
    var key by remember { mutableStateOf(pref.getString("key", "")!!) }
    var model by remember { mutableStateOf(pref.getString("model", "openrouter/auto")!!) }
    LaunchedEffect(Unit) { cores = io { Tuner.cores() } }
    fun run(f: () -> Unit) { scope.launch { io(f); cores = io { Tuner.cores() } } }
    Text("Tuning", fontFamily = FontFamily.Serif, fontSize = 40.sp)
    Head("Batas CPU ${cpu.toInt()}%")
    Slider(cpu, { cpu = it }, valueRange = 40f..100f, onValueChangeFinished = { run { Tuner.cpuLimit(this@MainActivity, cpu.toInt()) } })
    Head("GPU")
    Row { listOf("Maksimal" to "performance", "Normal" to "balanced", "Hemat" to "battery").forEach { (l, p) ->
      Pick(l, false) { run { Tuner.gpu(this@MainActivity, p) } } } }
    Head("Core CPU")
    Row(Modifier.horizontalScroll(rememberScrollState())) {
      cores.forEachIndexed { i, on -> Pick("$i ${if (on) "on" else "off"}", on) { run { Tuner.core(i, !on) } } }
    }
    Head("Batas panas ${limit.toInt()}°")
    Slider(limit, { limit = it }, valueRange = 38f..45f, onValueChangeFinished = { pref.edit().putInt("limit", limit.toInt()).apply() })
    Button({ stopService(Intent(this@MainActivity, AutoService::class.java))
      run { Tuner.restore(this@MainActivity); for (i in cores.indices) Tuner.core(i, true) } }) { Text("Pulihkan semua") }
    Head("OpenRouter")
    OutlinedTextField(key, { key = it; pref.edit().putString("key", it.trim()).apply() }, Modifier.fillMaxWidth(),
      label = { Text("API key") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
    OutlinedTextField(model, { model = it; pref.edit().putString("model", it.trim()).apply() }, Modifier.fillMaxWidth(),
      label = { Text("Model") }, singleLine = true)
  }

  private val history = mutableStateListOf<Pair<String, String>>()
  private var sending by mutableStateOf(false)
  @Composable fun Chat() {
    var input by remember { mutableStateOf("") }
    Text("Chat AI", fontFamily = FontFamily.Serif, fontSize = 40.sp)
    history.forEach { (who, text) ->
      Head(if (who == "user") "Kamu" else "AI")
      Text(text.ifEmpty { "Mengetik…" })
    }
    OutlinedTextField(input, { input = it }, Modifier.fillMaxWidth(), label = { Text("Tanya soal performa HP") })
    Button({
      history.add("user" to input.trim()); input = ""; sending = true
      val sent = history.toList()
      history.add("assistant" to "")
      val at = history.lastIndex
      CoroutineScope(Dispatchers.IO).launch {
        Ai.chat(applicationContext, sent) { history[at] = "assistant" to history[at].second + it }
        sending = false
      }
    }, enabled = input.isNotBlank() && !sending) { Text("Kirim") }
  }
}
