# Nex Pass Vault

Pengelola kata sandi Android (package `com.nex.pass`), Android 11 – 16 (minSdk 30, targetSdk 35).
Tema biru modern, mode terang & gelap otomatis. Tanpa izin internet, tanpa library tambahan (APK kecil).

## Fitur
- Brankas AES-256-CBC + HMAC-SHA256, kunci dari sandi master (PBKDF2-HMAC-SHA256, 200.000 iterasi).
- **Format file sama dengan PassVault Portable (Windows)**: impor langsung `.ltpv` (brankas) / `.ltp` (ekspor terenkripsi) / CSV (Chrome, Edge, Firefox, Bitwarden).
- Banyak akun per situs, favorit, pencarian, generator sandi, indikator kekuatan sandi, deteksi sandi sama.
- Salin username/sandi (clipboard ditandai sensitif & dihapus otomatis), kunci otomatis, blokir screenshot.
- Buka dengan biometrik (opsional), ganti sandi master, ekspor terenkripsi / CSV.

## Cara impor data dari PC
1. Di PC, salin `PassVaultData/vault.ltpv` (atau pakai menu Ekspor > `.ltp`) ke HP.
2. Pertama kali buka aplikasi: ketuk **Impor brankas dari PC (.ltpv / .ltp)**, lalu masukkan sandi master/sandi ekspor file itu.
3. Jika brankas sudah dibuat: menu **⋮ > Impor data** (data digabung, duplikat dilewati).

## Build di GitHub
1. Upload seluruh isi folder ini ke repo GitHub (branch `main`).
2. Tab **Actions** > workflow *Build Nex Pass Vault (Release)* jalan otomatis.
3. Unduh APK dari **Artifacts** (`NexPassVault-release.apk`). Tag `v1.0.0` juga membuat GitHub Release.

APK release sudah ditandatangani memakai `nexpass.jks` (ikut di repo, agar update antar-versi bisa menimpa).
Untuk keystore sendiri, isi secret: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`,
lalu hapus `nexpass.jks` dari repo publik.
