package com.telegramplay.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

private const val API = "https://animeid-api.vercel.app"
private const val UA = "Mozilla/5.0 (Linux; Android 14; SM-A155F) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

data class Judul(
    val provider: String, val providerId: Int, val title: String,
    val poster: String?, val banner: String?, val score: String?,
    val year: String?, val status: String?, val genres: String,
    val eps: Int, val anilistId: Int?
)
data class Detail(val judul: Judul, val desc: String, val episodes: List<Int>)
data class StreamInfo(val url: String, val headers: Map<String, String>, val subUrl: String?, val label: String)
data class Cue(val startMs: Long, val endMs: Long, val text: String)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Color.White, background = Color.Black, surface = Color(0xFF1F1F1F),
                onBackground = Color.White, onSurface = Color.White
            )) { Surface(Modifier.fillMaxSize(), color = Color.Black) { Aplikasi() } }
        }
    }
}

private suspend fun ambilTeks(url: String): String = withContext(Dispatchers.IO) {
    val c = URL(url).openConnection() as HttpURLConnection
    c.connectTimeout = 20000; c.readTimeout = 60000
    c.setRequestProperty("User-Agent", UA)
    c.inputStream.bufferedReader().use { it.readText() }
}

private fun parseJudul(o: JSONObject): Judul {
    val g = o.optJSONArray("genres")
    val genres = if (g == null) "" else (0 until g.length()).joinToString(", ") { g.optString(it) }
    return Judul(
        o.optString("provider", "anikoto"), o.optInt("providerId"),
        o.optString("title", "Tanpa judul"),
        o.optString("posterUrl").ifBlank { null }, o.optString("bannerUrl").ifBlank { null },
        if (o.isNull("score")) null else o.optDouble("score").toString(),
        if (o.isNull("year")) null else o.optInt("year").toString(),
        o.optString("status").ifBlank { null }, genres,
        o.optInt("subEpisodeCount", o.optInt("episodeCount")),
        if (o.isNull("anilistId") || o.optInt("anilistId") == 0) null else o.optInt("anilistId")
    )
}

private data class Halaman(val items: List<Judul>, val total: Int, val hasNext: Boolean)
private suspend fun katalogHalaman(url: String): Halaman {
    val root = JSONObject(ambilTeks(url))
    val arr = root.optJSONArray("items") ?: return Halaman(emptyList(), 0, false)
    return Halaman((0 until arr.length()).map { parseJudul(arr.getJSONObject(it)) },
        root.optInt("total", arr.length()), root.optBoolean("hasNextPage"))
}
private suspend fun katalog(url: String): List<Judul> = katalogHalaman(url).items

private suspend fun detail(j: Judul): Detail {
    val o = JSONObject(ambilTeks("$API/api/anime/${j.provider}/${j.providerId}"))
    val base = parseJudul(o)
    val merged = base.copy(
        poster = base.poster ?: j.poster, banner = base.banner ?: j.banner,
        anilistId = base.anilistId ?: j.anilistId
    )
    val arr = o.optJSONArray("episodes")
    val eps = if (arr != null && arr.length() > 0)
        (0 until arr.length()).map { arr.getJSONObject(it).optInt("number", it + 1) }
    else (1..maxOf(merged.eps, 1)).toList()
    return Detail(merged, o.optString("description"), eps)
}

private suspend fun daftarStream(judul: Judul, ep: Int): List<StreamInfo> {
    // Sumber stream Anime.id sendiri: API zip multi-sumber di Vercel.
    val root = JSONObject(ambilTeks("$API/api/anime/${judul.provider}/${judul.providerId}/episode/$ep/stream"))
    val streams = root.optJSONArray("streams") ?: throw Exception(root.optString("error", "Stream kosong"))
    if (streams.length() == 0) throw Exception("Stream kosong")
    return (0 until streams.length()).map { idx ->
        val s = streams.getJSONObject(idx)
        val h = mutableMapOf<String, String>()
        s.optJSONObject("headers")?.let { ho ->
            ho.keys().forEach { k -> h[k] = ho.optString(k) }
        }
        if (!h.containsKey("User-Agent")) h["User-Agent"] = UA
        var sub: String? = null
        val subs = s.optJSONArray("subtitles")
        if (subs != null) for (i in 0 until subs.length()) {
            val x = subs.getJSONObject(i)
            val label = x.optString("label")
            if (label.contains("Indonesian", true) || label.contains("Indonesia", true)) {
                sub = x.optString("file").ifBlank { null }; break
            }
        }
        StreamInfo(s.optString("url"), h, sub,
            listOf(s.optString("provider"), s.optString("route")).filter { it.isNotBlank() }.joinToString(" "))
    }.filter { it.url.isNotBlank() }.distinctBy { it.url }
}


private suspend fun probeStream(s: StreamInfo): Boolean = withContext(Dispatchers.IO) {
    fun ambil(u: String): String? = try {
        val c = URL(u).openConnection() as HttpURLConnection
        c.connectTimeout = 10000; c.readTimeout = 15000
        c.instanceFollowRedirects = true
        s.headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        if (c.responseCode !in 200..299) { c.disconnect(); null }
        else c.inputStream.bufferedReader().use { it.readText() }
    } catch (e: Exception) { null }
    fun absolut(base: String, ref: String) = URL(URL(base), ref).toString()
    val master = ambil(s.url) ?: return@withContext false
    if (!s.url.contains(".m3u8")) return@withContext true
    var variant = master.lines().map { it.trim() }
        .firstOrNull { it.isNotEmpty() && !it.startsWith("#") } ?: return@withContext false
    var vUrl = absolut(s.url, variant)
    var isi = if (variant.contains(".m3u8")) ambil(vUrl) ?: return@withContext false else master
    if (!variant.contains(".m3u8")) vUrl = s.url
    val seg = isi.lines().map { it.trim() }
        .firstOrNull { it.isNotEmpty() && !it.startsWith("#") } ?: return@withContext false
    try {
        val c = URL(absolut(vUrl, seg)).openConnection() as HttpURLConnection
        c.connectTimeout = 10000; c.readTimeout = 15000
        c.instanceFollowRedirects = true
        s.headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        val ok = c.responseCode in 200..299
        if (ok) c.inputStream.use { it.read() }
        c.disconnect(); ok
    } catch (e: Exception) { false }
}

private fun parseVtt(vtt: String): List<Cue> {
    fun ms(t: String): Long {
        val p = t.trim().replace(',', '.').split(":")
        return try {
            val sec = p.last().toDouble()
            val m = if (p.size >= 2) p[p.size - 2].toLong() else 0
            val h = if (p.size >= 3) p[p.size - 3].toLong() else 0
            ((h * 60 + m) * 60 * 1000 + (sec * 1000).toLong())
        } catch (e: Exception) { 0 }
    }
    val cues = mutableListOf<Cue>()
    for (blok in vtt.replace("\r\n", "\n").split("\n\n")) {
        val lines = blok.lines().filter { it.isNotBlank() }
        val idx = lines.indexOfFirst { it.contains("-->") }
        if (idx < 0) continue
        val parts = lines[idx].split("-->")
        if (parts.size < 2) continue
        val text = lines.drop(idx + 1).joinToString("\n")
            .replace(Regex("<[^>]+>"), "").trim()
        if (text.isNotEmpty()) cues.add(Cue(ms(parts[0]), ms(parts[1].trim().split(" ")[0]), text))
    }
    return cues
}

private val cachePoster = mutableMapOf<String, Bitmap>()

@Composable
private fun Poster(url: String?, modifier: Modifier) {
    var bmp by remember(url) { mutableStateOf(url?.let { cachePoster[it] }) }
    LaunchedEffect(url) {
        if (url != null && bmp == null) {
            bmp = withContext(Dispatchers.IO) {
                try {
                    val c = URL(url).openConnection() as HttpURLConnection
                    c.connectTimeout = 15000; c.readTimeout = 30000
                    c.setRequestProperty("User-Agent", UA)
                    BitmapFactory.decodeStream(c.inputStream)?.also { cachePoster[url] = it }
                } catch (e: Exception) { null }
            }
        }
    }
    Box(modifier.background(Color(0xFF1F1F1F)), contentAlignment = Alignment.Center) {
        val b = bmp
        if (b != null) Image(b.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text("Anime.id", color = Color.Gray, fontSize = 12.sp)
    }
}

private sealed interface Layar {
    data object Beranda : Layar
    data class DetailLayar(val judul: Judul) : Layar
    data class Putar(val judul: Judul, val ep: Int) : Layar
}

@Composable
private fun Aplikasi() {
    var layar by remember { mutableStateOf<Layar>(Layar.Beranda) }
    when (val l = layar) {
        is Layar.Beranda -> Beranda { layar = Layar.DetailLayar(it) }
        is Layar.DetailLayar -> DetailScreen(l.judul,
            kembali = { layar = Layar.Beranda },
            putar = { ep -> layar = Layar.Putar(l.judul, ep) })
        is Layar.Putar -> PutarScreen(l.judul, l.ep) { layar = Layar.DetailLayar(l.judul) }
    }
}

@Composable
private fun Beranda(buka: (Judul) -> Unit) {
    var items by remember { mutableStateOf<List<Judul>>(emptyList()) }
    var status by remember { mutableStateOf("Memuat katalog...") }
    var query by remember { mutableStateOf("") }
    var halaman by remember { mutableStateOf(0) }
    var total by remember { mutableStateOf(0) }
    var adaLagi by remember { mutableStateOf(true) }
    var memuat by remember { mutableStateOf(false) }
    var modeCari by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val gridState = rememberLazyGridState()

    suspend fun muatHalaman(berikutnya: Boolean) {
        if (memuat || (berikutnya && !adaLagi)) return
        memuat = true
        try {
            val page = if (berikutnya) halaman + 1 else 1
            val url = if (modeCari.isEmpty())
                "$API/api/catalog/all?page=$page&perPage=50"
            else "$API/api/catalog/search?q=${URLEncoder.encode(modeCari, "UTF-8")}&page=$page&perPage=50"
            val h = katalogHalaman(url)
            halaman = page; total = h.total; adaLagi = h.hasNext
            items = if (berikutnya) (items + h.items).distinctBy { it.provider + it.providerId } else h.items
            status = if (modeCari.isEmpty())
                "${items.size} dari $total judul" + if (adaLagi) " • gulir untuk semua" else " • semua masuk"
            else "${items.size} dari $total hasil cari"
        } catch (e: Exception) { status = "Gagal memuat: ${e.message}" }
        memuat = false
    }

    LaunchedEffect(Unit) { muatHalaman(false) }
    LaunchedEffect(gridState, items.size, adaLagi, modeCari) {
        snapshotFlow { gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .collect { last ->
                if (items.isNotEmpty() && adaLagi && last >= items.size - 12) muatHalaman(true)
            }
    }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("Anime.id", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Text("Semua judul • stream langsung + sub Indonesia", color = Color.Gray, fontSize = 13.sp)
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(query, { query = it }, Modifier.weight(1f),
                placeholder = { Text("Cari semua judul...") }, singleLine = true)
            Spacer(Modifier.width(8.dp))
            Button(onClick = {
                modeCari = query.trim(); halaman = 0; adaLagi = true; items = emptyList()
                status = if (modeCari.isEmpty()) "Memuat katalog..." else "Mencari $modeCari..."
                scope.launch { muatHalaman(false) }
            }) { Text("Cari") }
        }
        Spacer(Modifier.height(8.dp))
        Text(status + if (memuat && items.isNotEmpty()) " • memuat..." else "",
            color = Color.Gray, fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))
        LazyVerticalGrid(GridCells.Fixed(3), state = gridState,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxSize()) {
            items(items, key = { it.provider + it.providerId }) { j ->
                Column(Modifier.clickable { buka(j) }) {
                    Poster(j.poster, Modifier.fillMaxWidth().aspectRatio(0.7f).clip(RoundedCornerShape(8.dp)))
                    Spacer(Modifier.height(4.dp))
                    Text(j.title, color = Color.White, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(j.year, if (j.eps > 0) "${j.eps} ep" else null).joinToString(" \u2022 "),
                        color = Color.Gray, fontSize = 11.sp)
                }
            }
        }
    }
}

@Composable
private fun DetailScreen(judul: Judul, kembali: () -> Unit, putar: (Int) -> Unit) {
    var detail by remember { mutableStateOf<Detail?>(null) }
    var status by remember { mutableStateOf("Memuat detail...") }
    LaunchedEffect(judul.providerId) {
        try { detail = detail(judul); status = "" }
        catch (e: Exception) { status = "Gagal: ${e.message}" }
    }
    val d = detail
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Box {
                Poster(d?.judul?.banner ?: judul.banner ?: judul.poster,
                    Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                TextButton(onClick = kembali, Modifier.align(Alignment.TopStart)) { Text("< Kembali", color = Color.White) }
            }
            Column(Modifier.padding(16.dp)) {
                Text((d?.judul ?: judul).title, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Text(listOfNotNull((d?.judul ?: judul).year, (d?.judul ?: judul).status,
                    (d?.judul ?: judul).score?.let { "Skor $it" }).joinToString(" • "),
                    color = Color.Gray, fontSize = 13.sp)
                if ((d?.judul ?: judul).genres.isNotBlank())
                    Text((d?.judul ?: judul).genres, color = Color.Gray, fontSize = 13.sp)
                if (status.isNotEmpty()) Text(status, color = Color.Gray)
                if (!d?.desc.isNullOrBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(d!!.desc, color = Color.LightGray, fontSize = 14.sp)
                }
                Spacer(Modifier.height(16.dp))
                Text("Episode", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Spacer(Modifier.height(8.dp))
            }
        }
        if (d != null) {
            val rows = d.episodes.chunked(5)
            items(rows) { row ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (ep in row) {
                        Button(onClick = { putar(ep) },
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 2.dp, vertical = 8.dp)) {
                            Text("$ep", fontSize = 13.sp)
                        }
                    }
                    repeat(5 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun PutarScreen(judul: Judul, ep: Int, kembali: () -> Unit) {
    val ctx = LocalContext.current
    var status by remember { mutableStateOf("Menyiapkan stream langsung...") }
    var daftar by remember { mutableStateOf<List<StreamInfo>>(emptyList()) }
    var indeks by remember { mutableStateOf(0) }
    val info = daftar.getOrNull(indeks)
    var cues by remember { mutableStateOf<List<Cue>>(emptyList()) }
    var subText by remember { mutableStateOf("") }
    var player by remember { mutableStateOf<ExoPlayer?>(null) }

    LaunchedEffect(judul.provider, judul.providerId, ep) {
        try {
            val semua = daftarStream(judul, ep)
            status = "Memeriksa ${semua.size} calon stream..."
            val lolos = mutableListOf<StreamInfo>()
            for (c in semua) if (probeStream(c)) lolos.add(c)
            daftar = if (lolos.isNotEmpty()) lolos else semua
            indeks = 0
            val s = daftar[0]
            status = "HLS langsung ${s.label} • calon 1/${daftar.size}"
            if (s.subUrl != null) {
                try { cues = parseVtt(ambilTeks(s.subUrl)); status += "\nSub Indonesia ${cues.size} baris" }
                catch (e: Exception) { status += "\nSub gagal: ${e.message}" }
            }
        } catch (e: Exception) { status = "Stream gagal: ${e.message}" }
    }

    DisposableEffect(info?.url) {
        val s = info
        if (s == null) return@DisposableEffect onDispose { }
        val factory = DefaultHttpDataSource.Factory()
            .setUserAgent(s.headers["User-Agent"] ?: UA)
            .setDefaultRequestProperties(s.headers.filterKeys { it != "User-Agent" })
            .setAllowCrossProtocolRedirects(true)
        val item = MediaItem.fromUri(s.url)
        val source = if (s.url.contains(".m3u8"))
            HlsMediaSource.Factory(factory).createMediaSource(item)
        else ProgressiveMediaSource.Factory(factory).createMediaSource(item)
        val p = ExoPlayer.Builder(ctx).build()
        p.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                if (indeks + 1 < daftar.size) {
                    status = "Calon ${indeks + 1} gagal (${error.errorCodeName}), coba calon berikutnya..."
                    indeks += 1
                } else status = "Semua calon stream gagal: ${error.errorCodeName} ${error.message ?: ""}"
            }
        })
        p.setMediaSource(source); p.prepare(); p.playWhenReady = true
        player = p
        onDispose { p.release(); if (player == p) player = null }
    }

    LaunchedEffect(player, cues) {
        while (true) {
            val p = player
            if (p != null && cues.isNotEmpty()) {
                val pos = p.currentPosition
                subText = cues.firstOrNull { pos in it.startMs..it.endMs }?.text ?: ""
            }
            delay(200)
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = kembali) { Text("< Kembali", color = Color.White) }
            Text("${judul.title} • Episode $ep", color = Color.White, fontSize = 15.sp,
                fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black)) {
            val p = player
            if (p != null) {
                AndroidView(factory = { c ->
                    PlayerView(c).apply { useController = true; this.player = p }
                }, update = { it.player = p }, modifier = Modifier.fillMaxSize())
            } else {
                Text(status, color = Color.White, modifier = Modifier.align(Alignment.Center).padding(16.dp),
                    textAlign = TextAlign.Center)
            }
            if (subText.isNotEmpty()) {
                Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 42.dp, start = 16.dp, end = 16.dp)
                    .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 10.dp, vertical = 5.dp)) {
                    Text(subText, color = Color.White, fontSize = 17.sp, textAlign = TextAlign.Center)
                }
            }
        }
        Text(status, color = Color.Gray, fontSize = 12.sp, modifier = Modifier.padding(16.dp))
    }
}
