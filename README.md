\# SortirMedia



Aplikasi Android ringan berbasis Kotlin untuk menyortir file foto dan video ke dalam subfolder kategori secara cepat menggunakan gestur geser (swipe), tombol kategori, maupun shortcut keyboard\[cite: 7, 9].



\## Fitur Utama



\- \*\*Sortir Cepat (Swipe \& Tap):\*\* Geser kartu media ke kanan untuk kategori pertama, geser ke kiri untuk kategori kedua, atau tap tombol kategori di bagian bawah layar\[cite: 9].

\- \*\*Kategori \& Shortcut Kustom:\*\* Tambah, ubah, atau hapus nama subfolder tujuan beserta tombol pintasan keyboard (1 karakter) sesuai kebutuhan\[cite: 9].

\- \*\*Fitur Skip \& Sisa Media:\*\* Lewati media yang masih ragu menggunakan tombol \*\*Skip\*\* (atau tombol `0` / `S`), lalu lihat ringkasan serta sortir ulang file yang belum tersortir di akhir sesi.

\- \*\*Undo Pemindahan:\*\* Batalkan aksi pemindahan atau skip terakhir secara instan dan kembalikan file ke folder asalnya\[cite: 9].

\- \*\*Ingat Folder Terakhir \& Ganti Folder:\*\* Otomatis menawarkan folder terakhir saat aplikasi dibuka kembali, serta mendukung perpindahan antarfolder di tengah sesi tanpa mencampur hasil sortir.

\- \*\*Preview Foto \& Video Lengkap:\*\* Mendukung cubit layar (pinch-to-zoom) dan slider zoom hingga 5x untuk foto, serta pemutar video bawaan lengkap dengan play/pause, seekbar, dan tombol mute\[cite: 9].

\- \*\*Build \& Rilis Otomatis:\*\* Terintegrasi dengan GitHub Actions untuk kompilasi APK bertanda tangan digital permanen dan publikasi otomatis ke menu \*\*Releases\*\*\[cite: 8].



\## Teknologi



\- \*\*Bahasa:\*\* Kotlin

\- \*\*Target Android:\*\* Min SDK 24 (Android 7.0) – Target SDK 34 (Android 14)\[cite: 7]

\- \*\*Library Utama:\*\* AndroidX Core KTX, AppCompat, ExifInterface\[cite: 7]

\- \*\*CI/CD:\*\* GitHub Actions \& Gradle 8.7\[cite: 8]



\## Cara Update \& Rilis Versi Baru



1\. Lakukan perubahan kode pada branch `main`\[cite: 8].

2\. Tambahkan `\[skip ci]` di pesan commit jika hanya mengubah dokumentasi (`README.md`) agar GitHub Actions tidak menjalankan build APK baru.

3\. Untuk perubahan kode aplikasi, push ke `main` dan tunggu workflow \*\*Build \& Release APK\*\* selesai, lalu unduh `SortirMedia.apk` terbaru di halaman \*\*Releases\*\*\[cite: 8].

