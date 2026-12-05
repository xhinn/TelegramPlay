# Pemutar Telegram

Aplikasi Android minimal khusus memutar video anime yang diunggah ke Telegram.

- Daftar episode dibaca dari `hls/telegram/daftar.json` di repo `xhinn/data-aplikasi`.
- Judul diambil dari Jikan (MyAnimeList).
- Video diputar lewat HLS Telegram: playlist master dari
  `https://animekit-api.pages.dev/api/putar?sumber=telegram&mal=<id>&ep=<no>`.
- Subtitle Indonesia dipasang sebagai trek luar (`.vtt` dari `hls/telegram/`),
  bukan di dalam playlist — supaya pemutar tidak jatuh.

## Build

GitHub Actions: tiap push ke `main` menjalankan build dan mengunggah APK debug
sebagai artifact. Keystore debug tetap ada di `app/debug.keystore`
(kredensial standar `android`/`android` — bukan rahasia) supaya semua APK
debug memakai tanda tangan yang sama dan bisa diperbarui tanpa hapus aplikasi.
