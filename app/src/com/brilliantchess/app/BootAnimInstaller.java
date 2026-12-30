package com.brilliantchess.app;

import android.content.Context;
import android.media.AudioManager;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.Enumeration;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Установка bootanimation.zip (со звуком) через root, без перезагрузки и без лога на экране.
 *
 * Звук: в bootanimation.zip лежит part0/audio.wav (штатный звук AOSP bootanimation,
 * OpenSL ES, поток SYSTEM). Перед установкой громкость WAV подстраивается под
 * текущую громкость медиа на телефоне (getStreamVolume(STREAM_MUSIC) / max): если
 * на телефоне стоит, например, 6 из 15 делений — звук будет примерно в 6/15 от
 * полной громкости. В Magisk-модуль добавляется system.prop с
 * persist.sys.bootanim.play_sound=1, чтобы система не глушила звук заставки.
 *
 * Что делает скрипт (запускается от root через `su -c`):
 *  1) Если есть /data/adb/modules (Magisk / KernelSU / APatch) — создаёт модуль
 *     brilliant_bootanim с файлом system/media/bootanimation.zip (и копиями для
 *     /product/media, /system_ext/media, если эти папки есть). Это переживает
 *     динамические разделы и работает на Android 12+.
 *  2) Напрямую копирует в /system/media/bootanimation.zip, /product/media/... и т.д.,
 *     предварительно пытаясь перемонтировать раздел в rw (для других видов root).
 *  3) Копирует в /data/local/bootanimation.zip (старый путь).
 *  4) Оригинальные bootanimation.zip сохраняются в /data/local/brilliant_bootanim_backup.
 *
 * Перезагрузки нет: после установки приложение просто закрывается (см. VideoActivity).
 * Лог нигде не показывается — метод возвращает его только для отладки.
 */
public final class BootAnimInstaller {

    private BootAnimInstaller() {
    }

    /** Копирует ассет, подгоняет громкость звука и запускает установку под root. Возвращает лог. */
    public static String install(Context ctx) {
        StringBuilder sb = new StringBuilder();
        try {
            File zip = new File(ctx.getFilesDir(), "bootanimation.zip");
            InputStream in = ctx.getAssets().open("bootanimation.zip");
            FileOutputStream fos = new FileOutputStream(zip);
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) fos.write(buf, 0, n);
            fos.close();
            in.close();
            sb.append("asset: ").append(zip.length()).append(" bytes\n");

            // Текущая громкость телефона (медиа) -> множитель для audio.wav
            float gain = 1f;
            int curVol = -1, maxVol = -1;
            try {
                AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
                if (am != null) {
                    curVol = am.getStreamVolume(AudioManager.STREAM_MUSIC);
                    maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                    if (maxVol > 0) {
                        gain = Math.max(0f, Math.min(1f, curVol / (float) maxVol));
                    }
                }
            } catch (Exception e) {
                sb.append("volume read failed: ").append(e).append('\n');
            }
            sb.append("volume: ").append(curVol).append('/').append(maxVol)
                    .append(" gain=").append(gain).append('\n');
            try {
                applyAudioGain(zip, gain);
                sb.append("audio gain applied: ").append(zip.length()).append(" bytes\n");
            } catch (Exception e) {
                sb.append("audio gain failed: ").append(e).append('\n');
            }

            File script = new File(ctx.getFilesDir(), "install_bootanim.sh");
            FileWriter fw = new FileWriter(script);
            fw.write(buildScript(zip.getAbsolutePath()));
            fw.close();

            Process p = new ProcessBuilder("su", "-c", "sh " + script.getAbsolutePath())
                    .redirectErrorStream(true)
                    .start();
            OutputStreamWriter w = new OutputStreamWriter(p.getOutputStream());
            w.close();
            java.io.BufferedReader r = new java.io.BufferedReader(new InputStreamReader(p.getInputStream()));
            String line;
            while ((line = r.readLine()) != null) {
                sb.append(line).append('\n');
            }
            int exit = p.waitFor();
            sb.append("exit=").append(exit).append('\n');
            if (exit == 0 && sb.indexOf("OK_READY") >= 0) {
                sb.append("RESULT_OK\n");
            } else {
                sb.append("RESULT_FAIL\n");
            }
        } catch (Exception e) {
            sb.append("ERROR: ").append(e).append('\n');
            sb.append("RESULT_FAIL\n");
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ звук

    /**
     * Перезаписывает bootanimation.zip (все файлы STORED, без сжатия — требование
     * bootanimation), масштабируя PCM-сэмплы в part0/audio.wav на gain (0..1).
     */
    private static void applyAudioGain(File zipFile, float gain) throws Exception {
        File tmp = new File(zipFile.getParentFile(), "bootanimation_scaled.zip");
        if (tmp.exists()) tmp.delete();
        boolean foundAudio = false;

        ZipFile zf = new ZipFile(zipFile);
        try {
            ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(tmp)));
            try {
                byte[] ioBuf = new byte[65536];
                Enumeration<? extends ZipEntry> en = zf.entries();
                while (en.hasMoreElements()) {
                    ZipEntry src = en.nextElement();
                    if (src.isDirectory()) continue;
                    byte[] data = readAll(zf.getInputStream(src), ioBuf);
                    if (src.getName().endsWith("audio.wav")) {
                        foundAudio = true;
                        scaleWav16(data, gain);
                    }
                    ZipEntry dst = new ZipEntry(src.getName());
                    dst.setMethod(ZipEntry.STORED);
                    dst.setSize(data.length);
                    dst.setCompressedSize(data.length);
                    CRC32 crc = new CRC32();
                    crc.update(data);
                    dst.setCrc(crc.getValue());
                    zos.putNextEntry(dst);
                    zos.write(data);
                    zos.closeEntry();
                }
            } finally {
                zos.close();
            }
        } finally {
            zf.close();
        }

        if (!foundAudio) {
            tmp.delete();
            return;
        }
        if (zipFile.delete() && tmp.renameTo(zipFile)) {
            return;
        }
        // Резервный вариант, если rename не сработал
        InputStream in = new java.io.FileInputStream(tmp);
        FileOutputStream out = new FileOutputStream(zipFile);
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        out.close();
        in.close();
        tmp.delete();
    }

    private static byte[] readAll(InputStream in, byte[] buf) throws Exception {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        } finally {
            in.close();
        }
    }

    /** Масштабирует PCM 16 бит внутри WAV (RIFF/WAVE) на gain (0..1). */
    private static void scaleWav16(byte[] wav, float gain) {
        if (gain >= 0.9999f) return;
        if (wav.length < 44) return;
        if (wav[0] != 'R' || wav[1] != 'I' || wav[2] != 'F' || wav[3] != 'F'
                || wav[8] != 'W' || wav[9] != 'A' || wav[10] != 'V' || wav[11] != 'E') {
            return;
        }
        int pos = 12;
        int fmt = 0, bits = 0, dataOff = -1, dataLen = 0;
        while (pos + 8 <= wav.length) {
            String id = new String(new char[]{
                    (char) (wav[pos] & 0xff), (char) (wav[pos + 1] & 0xff),
                    (char) (wav[pos + 2] & 0xff), (char) (wav[pos + 3] & 0xff)});
            int size = le32(wav, pos + 4);
            int body = pos + 8;
            if ("fmt ".equals(id) && size >= 16 && body + 16 <= wav.length) {
                fmt = le16(wav, body);
                bits = le16(wav, body + 14);
            } else if ("data".equals(id)) {
                dataOff = body;
                dataLen = Math.min(size, wav.length - body);
                break;
            }
            pos = body + size + (size & 1);
        }
        if (dataOff < 0 || fmt != 1 || bits != 16) return;

        int end = dataOff + (dataLen & ~1);
        for (int i = dataOff; i + 1 < end; i += 2) {
            int s = (short) ((wav[i] & 0xff) | ((wav[i + 1] & 0xff) << 8));
            int v = (int) Math.round(s * gain);
            if (v > 32767) v = 32767;
            else if (v < -32768) v = -32768;
            wav[i] = (byte) (v & 0xff);
            wav[i + 1] = (byte) ((v >> 8) & 0xff);
        }
    }

    private static int le16(byte[] b, int o) {
        return (b[o] & 0xff) | ((b[o + 1] & 0xff) << 8);
    }

    private static int le32(byte[] b, int o) {
        return (b[o] & 0xff) | ((b[o + 1] & 0xff) << 8)
                | ((b[o + 2] & 0xff) << 16) | ((b[o + 3] & 0xff) << 24);
    }

    // ------------------------------------------------------------------ скрипт установки

    private static String buildScript(String srcPath) {
        StringBuilder s = new StringBuilder();
        s.append("SRC=\"").append(srcPath).append("\"\n");
        s.append("OK=0\n");
        s.append("echo \"root=$(id -u) android=$(getprop ro.build.version.release 2>/dev/null)\"\n");
        s.append("echo \"device=$(getprop ro.product.model 2>/dev/null)\"\n");
        s.append("if [ ! -f \"$SRC\" ]; then echo \"NO_SRC\"; exit 1; fi\n");
        // 1) Модуль для Magisk / KernelSU / APatch
        s.append("if [ -d /data/adb/modules ]; then\n");
        s.append("  D=/data/adb/modules/brilliant_bootanim\n");
        s.append("  rm -rf \"$D\"\n");
        s.append("  mkdir -p \"$D/system/media\"\n");
        s.append("  cp -f \"$SRC\" \"$D/system/media/bootanimation.zip\" || echo \"module copy failed\"\n");
        s.append("  chmod 755 \"$D\" \"$D/system\" \"$D/system/media\" 2>/dev/null\n");
        s.append("  chmod 644 \"$D/system/media/bootanimation.zip\" 2>/dev/null\n");
        s.append("  if [ -d /product/media ]; then mkdir -p \"$D/system/product/media\"; cp -f \"$SRC\" \"$D/system/product/media/bootanimation.zip\"; chmod 755 \"$D/system/product\" \"$D/system/product/media\"; chmod 644 \"$D/system/product/media/bootanimation.zip\"; fi\n");
        s.append("  if [ -d /system_ext/media ]; then mkdir -p \"$D/system/system_ext/media\"; cp -f \"$SRC\" \"$D/system/system_ext/media/bootanimation.zip\"; chmod 755 \"$D/system/system_ext\" \"$D/system/system_ext/media\"; chmod 644 \"$D/system/system_ext/media/bootanimation.zip\"; fi\n");
        s.append("  printf 'id=brilliant_bootanim\\nname=Brilliant Chess Boot Animation\\nversion=v1.1\\nversionCode=2\\nauthor=BrilliantChess\\ndescription=Boot animation with sound from the Brilliant Chess game video\\n' > \"$D/module.prop\"\n");
        s.append("  chmod 644 \"$D/module.prop\"\n");
        // Разрешаем звук заставки (AOSP: persist.sys.bootanim.play_sound, по умолчанию 1)
        s.append("  printf 'persist.sys.bootanim.play_sound=1\\n' > \"$D/system.prop\"\n");
        s.append("  chmod 644 \"$D/system.prop\"\n");
        s.append("  echo \"module: $D\"\n");
        s.append("  [ -f \"$D/system/media/bootanimation.zip\" ] && OK=1\n");
        s.append("fi\n");
        // 2) Бэкап оригиналов и прямая замена
        s.append("BK=/data/local/brilliant_bootanim_backup\n");
        s.append("mkdir -p \"$BK\" 2>/dev/null\n");
        s.append("for F in /system/media/bootanimation.zip /product/media/bootanimation.zip /system_ext/media/bootanimation.zip /vendor/media/bootanimation.zip /odm/media/bootanimation.zip; do\n");
        s.append("  if [ -f \"$F\" ]; then\n");
        s.append("    B=\"$BK/$(echo \"$F\" | tr '/' '_')\"\n");
        s.append("    [ -f \"$B\" ] || cp -f \"$F\" \"$B\" 2>/dev/null\n");
        s.append("    mount -o rw,remount / 2>/dev/null\n");
        s.append("    mount -o rw,remount \"$(dirname \"$F\")\" 2>/dev/null\n");
        s.append("    if cp -f \"$SRC\" \"$F\" 2>/dev/null; then chmod 644 \"$F\"; echo \"copied: $F\"; OK=1; else echo \"ro, skipped: $F\"; fi\n");
        s.append("  fi\n");
        s.append("done\n");
        // 3) Старый путь
        s.append("if cp -f \"$SRC\" /data/local/bootanimation.zip 2>/dev/null; then chmod 644 /data/local/bootanimation.zip; echo \"copied: /data/local/bootanimation.zip\"; OK=1; fi\n");
        // 4) Включаем звук заставки (на случай, если не сработал system.prop модуля)
        s.append("setprop persist.sys.bootanim.play_sound 1 2>/dev/null || true\n");
        s.append("sync\n");
        s.append("if [ \"$OK\" = \"1\" ]; then echo OK_READY; else echo NOTHING_INSTALLED; fi\n");
        s.append("exit 0\n");
        return s.toString();
    }
}
