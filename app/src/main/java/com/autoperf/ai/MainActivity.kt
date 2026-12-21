package com.autoperf.ai
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*

class MainActivity : ComponentActivity() {
  override fun onCreate(b: Bundle?) {
    super.onCreate(b)
    if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)
    setContent {
      MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF5B8CFF), background = Color(0xFF0A1030))) {
        Surface(Modifier.fillMaxSize()) { App() }
      }
    }
  }

  @Composable fun App() {
    val scope = rememberCoroutineScope()
    val pref = remember { getSharedPreferences("s", 0) }
    var root by remember { mutableStateOf<Boolean?>(null) }
    var s by remember { mutableStateOf(Stats(0f, 0, 0, 0, "-")) }
    var msg by remember { mutableStateOf("Pilih profil atau minta AI menganalisis") }
    var key by remember { mutableStateOf(pref.getString("key", "")!!) }
    var model by remember { mutableStateOf(pref.getString("model", "openrouter/auto")!!) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
      root = withContext(Dispatchers.IO) { Root.available() }
      while (root == true) { s = withContext(Dispatchers.IO) { Tuner.stats() }; delay(3000) }
    }
    fun act(done: String? = null, job: () -> String) {
      busy = true
      scope.launch { val r = withContext(Dispatchers.IO) { job() }; msg = done ?: r; busy = false }
    }
    if (root != true) {
      Box(Modifier.fillMaxSize().padding(32.dp), Alignment.Center) {
        Text(if (root == null) "Memeriksa akses root…" else "Akses root tidak ada. Izinkan di Magisk/KernelSU, lalu buka ulang.")
      }
      return
    }
    Column(Modifier.verticalScroll(rememberScrollState()).statusBarsPadding().padding(20.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Text("Auto Performance AI", fontSize = 26.sp, fontWeight = FontWeight.Black)
      // gauge suhu
      Box(Modifier.fillMaxWidth().height(220.dp), Alignment.Center) {
        val hot = if (s.temp >= 40) Color(0xFFFF6B4A) else Color(0xFF3DE0FF)
        Canvas(Modifier.size(200.dp)) {
          val st = Stroke(18.dp.toPx(), cap = StrokeCap.Round)
          drawArc(Color(0xFF1C2755), 135f, 270f, false, style = st)
          drawArc(Brush.sweepGradient(listOf(hot, hot)), 135f, 270f * (s.temp / 60f).coerceIn(0f, 1f), false, style = st)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
          Text("${s.temp}°", fontSize = 52.sp, fontWeight = FontWeight.Light)
          Text("Suhu baterai", color = Color.Gray)
        }
      }
      Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        Text("RAM ${s.ramUsed}%"); Text("CPU ${s.mhz} MHz"); Text("Baterai ${s.battery}%")
      }
      Text("Governor: ${s.gov}", color = Color.Gray)
      Text(msg, Modifier.fillMaxWidth().background(Color(0xFF162052), RoundedCornerShape(16.dp)).padding(16.dp))
      Button({ act { val (p, why) = Ai.decide(this@MainActivity, Tuner.stats()); Tuner.apply(this@MainActivity, p); "$p: $why" } },
        Modifier.fillMaxWidth().height(56.dp), enabled = !busy) { Text(if (busy) "Memproses…" else "Optimalkan dengan AI") }
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("Ngebut" to "performance", "Seimbang" to "balanced", "Hemat" to "battery").forEach { (label, p) ->
          OutlinedButton({ act("Profil $label diterapkan") { Tuner.apply(this@MainActivity, p); "" } },
            Modifier.weight(1f), enabled = !busy) { Text(label, maxLines = 1) }
        }
      }
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton({ act("RAM dibersihkan") { Tuner.cleanRam(); "" } }, Modifier.weight(1f)) { Text("Bersihkan RAM") }
        FilledTonalButton({ act("Pengaturan asli dipulihkan") { stopService(Intent(this@MainActivity, AutoService::class.java)); Tuner.restore(this@MainActivity); "" } },
          Modifier.weight(1f)) { Text("Pulihkan") }
      }
      Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        FilledTonalButton({ startForegroundService(Intent(this@MainActivity, AutoService::class.java)); msg = "Auto AI jalan, cek tiap 2 menit" }) { Text("Nyalakan Auto AI") }
        TextButton({ stopService(Intent(this@MainActivity, AutoService::class.java)); msg = "Auto AI dimatikan" }) { Text("Matikan") }
      }
      OutlinedTextField(key, { key = it; pref.edit().putString("key", it.trim()).apply() }, Modifier.fillMaxWidth(),
        label = { Text("API key OpenRouter") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
      OutlinedTextField(model, { model = it; pref.edit().putString("model", it.trim()).apply() }, Modifier.fillMaxWidth(),
        label = { Text("Model") }, singleLine = true)
    }
  }
}
