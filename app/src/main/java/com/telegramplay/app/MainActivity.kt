package com.telegramplay.app

import android.graphics.Color
import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val DAFTAR_URL =
    "https://raw.githubusercontent.com/xhinn/data-aplikasi/main/hls/telegram/daftar.json"
private const val API_PUTAR = "https://animekit-api.pages.dev/api/putar"

private data class EpisodeTelegram(val mal: Int, val ep: Int, val judul: String)

private fun ambilTeks(url: String): String? {
    val koneksi = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15000
        readTimeout = 20000
        setRequestProperty("User-Agent", "TelegramPlay/1.0")
    }
    return try {
        if (koneksi.responseCode !in 200..299) return null
        koneksi.inputStream.bufferedReader(Charsets.UTF_8).readText()
    } catch (_: Exception) {
        null
    } finally {
        koneksi.disconnect()
    }
}

private fun judulDariJikan(mal: Int): String {
    val teks = ambilTeks("https://api.jikan.moe/v4/anime/$mal") ?: return "MAL $mal"
    return try {
        val data = JSONObject(teks).optJSONObject("data") ?: return "MAL $mal"
        val judul = data.optString("title_english").ifBlank { data.optString("title") }
        judul.ifBlank { "MAL $mal" }
    } catch (_: Exception) {
        "MAL $mal"
    }
}

private fun ambilDaftar(): List<EpisodeTelegram> {
    // Daftar saja dulu (cepat). Judul dari Jikan diambil belakangan
    // supaya daftar langsung tampil dan bisa diketuk, tidak menunggu
    // Jikan yang bisa lambat.
    val teks = ambilTeks(DAFTAR_URL) ?: return emptyList()
    val hasil = mutableListOf<EpisodeTelegram>()
    return try {
        val obj = JSONObject(teks)
        val kunci = obj.keys()
        while (kunci.hasNext()) {
            val mal = kunci.next().toIntOrNull() ?: continue
            val arr = obj.optJSONArray(mal.toString()) ?: continue
            for (i in 0 until arr.length()) {
                val ep = arr.optInt(i, -1)
                if (ep > 0) hasil.add(EpisodeTelegram(mal, ep, "MAL $mal"))
            }
        }
        hasil.sortedWith(compareBy({ it.mal }, { it.ep }))
    } catch (_: Exception) {
        hasil
    }
}

// ---- Deteksi bug (crash + galat putar) ----
// Tiap galat/crash ditulis ke berkas bug-terakhir.txt di penyimpanan
// aplikasi. Saat aplikasi dibuka lagi, isi berkas itu tampil di layar
// daftar supaya bisa difoto dan dikirim — jadi penyebab aplikasi
// keluar sendiri bisa dibaca tanpa ADB.
private const val BERKAS_BUG = "bug-terakhir.txt"

private fun capWaktu(): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())

private fun simpanBug(konteks: Context, judul: String, isi: String) {
    try {
        val berkas = File(konteks.filesDir, BERKAS_BUG)
        val lama = if (berkas.exists()) berkas.readText() else ""
        // Simpan yang terbaru di atas, potong supaya tidak membesar.
        val baru = "=== $judul — ${capWaktu()} ===\n$isi\n\n"
        berkas.writeText((baru + lama).take(8000))
    } catch (_: Exception) {
    }
}

private fun bacaBug(konteks: Context): String? {
    return try {
        val berkas = File(konteks.filesDir, BERKAS_BUG)
        if (berkas.exists()) berkas.readText().ifBlank { null } else null
    } catch (_: Exception) {
        null
    }
}

private fun hapusBug(konteks: Context) {
    try {
        File(konteks.filesDir, BERKAS_BUG).delete()
    } catch (_: Exception) {
    }
}

private fun pasangDeteksiBug(konteks: Context) {
    val lama = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, error ->
        try {
            val jejak = error.stackTraceToString().take(4000)
            simpanBug(
                konteks,
                "CRASH di thread ${thread.name}",
                "${error.javaClass.name}: ${error.message}\n$jejak",
            )
        } catch (_: Exception) {
        }
        lama?.uncaughtException(thread, error)
    }
}

@UnstableApi
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pasangDeteksiBug(applicationContext)
        setContent {
            MaterialTheme {
                var daftar by remember { mutableStateOf<List<EpisodeTelegram>?>(null) }
                var galatDaftar by remember { mutableStateOf<String?>(null) }
                var putar by remember { mutableStateOf<EpisodeTelegram?>(null) }
                var muatUlang by remember { mutableStateOf(0) }
                var logBug by remember { mutableStateOf<String?>(null) }

                LaunchedEffect(Unit) {
                    logBug = withContext(Dispatchers.IO) { bacaBug(applicationContext) }
                }

                LaunchedEffect(muatUlang) {
                    // Daftar tampil dulu (cepat), judul menyusul.
                    val isi = withContext(Dispatchers.IO) { ambilDaftar() }
                    if (isi.isEmpty()) galatDaftar = "Belum ada episode di Telegram, atau tidak bisa memuat daftar."
                    daftar = isi
                    // Judul dari Jikan di latar, satu-satu; bila gagal,
                    // judul cadangan "MAL <id>" tetap tampil.
                    if (isi.isNotEmpty()) {
                        withContext(Dispatchers.IO) {
                            val perMal = isi.map { it.mal }.distinct()
                            val judulBaru = perMal.associateWith { judulDariJikan(it) }
                            daftar = isi.map { ep ->
                                ep.copy(judul = judulBaru[ep.mal] ?: ep.judul)
                            }.sortedWith(compareBy({ it.judul }, { it.ep }))
                        }
                    }
                }

                val target = putar
                if (target == null) {
                    LayarDaftar(daftar, galatDaftar, logBug, onPilih = { putar = it }, onCobaLagi = {
                        // Coba lagi: muat ulang daftar.
                        galatDaftar = null
                        daftar = null
                        muatUlang++
                    }, onHapusBug = {
                        hapusBug(applicationContext)
                        logBug = null
                    })
                } else {
                    LayarPutar(target) { putar = null }
                }
            }
        }
    }
}

@Composable
private fun LayarDaftar(
    daftar: List<EpisodeTelegram>?,
    galat: String?,
    logBug: String?,
    onPilih: (EpisodeTelegram) -> Unit,
    onCobaLagi: () -> Unit,
    onHapusBug: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Pemutar Telegram", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Video yang sudah diunggah ke Telegram. Ketuk episode untuk memutar.",
            style = MaterialTheme.typography.bodyMedium,
        )
        if (logBug != null) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Catatan bug terakhir (foto lalu kirim):", style = MaterialTheme.typography.titleSmall)
                    Text(logBug, style = MaterialTheme.typography.bodySmall)
                    Button(onClick = onHapusBug) { Text("Hapus catatan bug") }
                }
            }
        }
        when {
            daftar == null -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator()
                        Text("Memuat daftar…", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            daftar.isEmpty() -> {
                Text(galat ?: "Belum ada episode.")
                Button(onClick = onCobaLagi) { Text("Coba lagi") }
            }
            else -> {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(daftar, key = { "${it.mal}-${it.ep}" }) { ep ->
                        Card(
                            modifier = Modifier.fillMaxWidth().clickable { onPilih(ep) },
                        ) {
                            Column(Modifier.padding(16.dp)) {
                                Text(ep.judul, style = MaterialTheme.typography.titleMedium)
                                Text("Episode ${ep.ep} • Telegram 1080p")
                            }
                        }
                    }
                }
            }
        }
    }
}

@UnstableApi
@Composable
private fun LayarPutar(ep: EpisodeTelegram, onKembali: () -> Unit) {
    // Tombol kembali sistem di layar putar -> kembali ke daftar dulu
    // (bukan langsung menutup aplikasi). Di daftar, tombol kembali
    // sistem menutup aplikasi seperti biasa.
    BackHandler { onKembali() }
    val konteks = LocalContext.current
    var galat by remember { mutableStateOf<String?>(null) }

    val player = remember {
        // Buffer lebih besar supaya tidak sering macet di 4G: simpan
        // sampai 100 detik ke depan, dan tunggu 10 detik terisi
        // sebelum mulai / lanjut sesudah macet.
        val kontrolMuat = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                50_000, // minBufferMs
                100_000, // maxBufferMs
                2_500, // bufferForPlaybackMs — mulai lebih cepat (dulu 10_000)
                5_000, // bufferForPlaybackAfterRebufferMs — lanjut lebih cepat sesudah macet (dulu 10_000)
            )
            .build()
        ExoPlayer.Builder(konteks)
            .setLoadControl(kontrolMuat)
            .build().apply {
            addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    val pesan = "Gagal memutar (kode ${error.errorCode}): ${error.message ?: "-"}"
                    galat = pesan
                    // Catat juga ke berkas bug supaya terbaca di layar daftar.
                    val sebab = error.cause?.let { "\nPenyebab: ${it.javaClass.name}: ${it.message}" } ?: ""
                    simpanBug(konteks, "GALAT PUTAR", "$pesan$sebab")
                }
            })
        }
    }

    DisposableEffect(player) {
        onDispose { player.release() }
    }

    LaunchedEffect(player, ep) {
        val urlPutar = "$API_PUTAR?sumber=telegram&mal=${ep.mal}&ep=${ep.ep}"
        // Sub dikembalikan: penyebab crash ternyata BUKAN sub, melainkan
        // R8 yang membuang HlsMediaSource$Factory (catatan bug 20:24) —
        // sudah dijaga di proguard-rules.pro.
        val urlSub =
            "https://raw.githubusercontent.com/xhinn/data-aplikasi/main/hls/telegram/${ep.mal}-e${ep.ep}-sub-id.vtt"
        val sub = MediaItem.SubtitleConfiguration.Builder(Uri.parse(urlSub))
            .setMimeType(MimeTypes.TEXT_VTT)
            .setLanguage("id")
            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
            .build()
        val item = MediaItem.Builder()
            .setUri(urlPutar)
            .setMimeType(MimeTypes.APPLICATION_M3U8)
            .setSubtitleConfigurations(listOf(sub))
            .build()
        player.setMediaItem(item)
        player.prepare()
        player.playWhenReady = true
    }

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().weight(1f)) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        this.player = player
                        useController = true
                        // Gaya sub fansub: teks putih, garis tepi hitam,
                        // tanpa kotak hitam di belakang teks.
                        subtitleView?.setStyle(
                            CaptionStyleCompat(
                                Color.WHITE, // warna teks
                                Color.TRANSPARENT, // latar teks (tanpa kotak hitam)
                                Color.TRANSPARENT, // latar jendela
                                CaptionStyleCompat.EDGE_TYPE_OUTLINE, // tepi garis luar
                                Color.BLACK, // warna garis tepi
                                null, // jenis huruf bawaan
                            ),
                        )
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${ep.judul} — Episode ${ep.ep}", style = MaterialTheme.typography.titleMedium)
            Text("Sub Indonesia (bila tersedia di Telegram).", style = MaterialTheme.typography.bodySmall)
            if (galat != null) {
                Text(galat!!, style = MaterialTheme.typography.bodyMedium)
            }
            Button(onClick = onKembali) { Text("Kembali ke daftar") }
        }
    }
}
