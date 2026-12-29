package com.brilliantchess.app;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;

/**
 * Установка bootanimation.zip (без звука) через root и перезагрузка.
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
 * После этого приложение выполняет `su -c reboot`.
 */
public final class BootAnimInstaller {

    private BootAnimInstaller() {
    }

    /** Копирует ассет и запускает установку под root. Возвращает лог. */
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

            File script = new File(ctx.getFilesDir(), "install_bootanim.sh");
            FileWriter fw = new FileWriter(script);
            fw.write(buildScript(zip.getAbsolutePath()));
            fw.close();

            Process p = new ProcessBuilder("su", "-c", "sh " + script.getAbsolutePath())
                    .redirectErrorStream(true)
                    .start();
            OutputStreamWriter w = new OutputStreamWriter(p.getOutputStream());
            w.close();
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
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

    /** Перезагрузка через root. */
    public static void reboot() {
        try {
            new ProcessBuilder("su", "-c", "reboot").start();
        } catch (Exception ignored) {
        }
    }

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
        s.append("  printf 'id=brilliant_bootanim\\nname=Brilliant Chess Boot Animation\\nversion=v1.0\\nversionCode=1\\nauthor=BrilliantChess\\ndescription=Boot animation from the Brilliant Chess game video\\n' > \"$D/module.prop\"\n");
        s.append("  chmod 644 \"$D/module.prop\"\n");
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
        s.append("sync\n");
        s.append("if [ \"$OK\" = \"1\" ]; then echo OK_READY; else echo NOTHING_INSTALLED; fi\n");
        s.append("exit 0\n");
        return s.toString();
    }
}
