# Aturan R8 untuk Pemutar Telegram (minimal).
# Compose dan Media3 sudah membawa consumer rules sendiri; di sini hanya
# menjaga kelas aplikasi + model data supaya tidak dibuang R8.
-keep class com.telegramplay.app.** { *; }

# WAJIB: DefaultMediaSourceFactory memuat pabrik sumber HLS/DASH/RTSP
# lewat reflection (Class.forName), jadi R8 tidak melihat pemakaiannya
# dan membuang kelasnya. Tanpa ini, putar HLS crash:
# ClassNotFoundException: HlsMediaSource$Factory (terbukti di HP,
# catatan bug 2026-12-05 20:24).
-keep class androidx.media3.exoplayer.hls.** { *; }
-keep class androidx.media3.exoplayer.dash.** { *; }
-keep class androidx.media3.exoplayer.rtsp.** { *; }
-keep class androidx.media3.exoplayer.smoothstreaming.** { *; }
