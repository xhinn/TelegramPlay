# Aturan R8 untuk Pemutar Telegram (minimal).
# Compose dan Media3 sudah membawa consumer rules sendiri; di sini hanya
# menjaga kelas aplikasi + model data supaya tidak dibuang R8.
-keep class com.telegramplay.app.** { *; }
