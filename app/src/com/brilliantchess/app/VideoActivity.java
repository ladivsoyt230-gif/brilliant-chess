package com.brilliantchess.app;

import android.app.Activity;
import android.content.res.AssetFileDescriptor;
import android.graphics.Color;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

/**
 * Полноэкранное видео после звука мата. Когда видео заканчивается:
 *  1) через root устанавливается bootanimation.zip (без звука, из этого же видео);
 *  2) телефон перезагружается.
 */
public class VideoActivity extends Activity implements SurfaceHolder.Callback {

    private SurfaceView surfaceView;
    private TextView infoView;
    private MediaPlayer player;
    private boolean sequenceDone = false;
    private boolean backAllowed = false;
    private boolean prepared = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_FULLSCREEN);
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(lp);
        }
        applyImmersive();

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        surfaceView = new SurfaceView(this);
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, 600, Gravity.CENTER);
        root.addView(surfaceView, slp);

        infoView = new TextView(this);
        infoView.setTextColor(0xFFE8ECF4);
        infoView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        infoView.setGravity(Gravity.CENTER);
        infoView.setPadding(dp(24), dp(16), dp(24), dp(48));
        infoView.setShadowLayer(6f, 0f, 2f, Color.BLACK);
        infoView.setText("");
        FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        root.addView(infoView, ilp);

        setContentView(root);
        surfaceView.getHolder().addCallback(this);
    }

    private int dp(float v) {
        return (int) (getResources().getDisplayMetrics().density * v + 0.5f);
    }

    private void applyImmersive() {
        View decor = getWindow().getDecorView();
        decor.setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && !backAllowed) applyImmersive();
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        startPlayback(holder);
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        // Если поверхность пересоздалась до старта воспроизведения
        if (!prepared && !sequenceDone) startPlayback(holder);
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        // ничего: видео короткое, активность не сворачивается
    }

    private void startPlayback(SurfaceHolder holder) {
        if (prepared) return;
        prepared = true;
        try {
            AssetFileDescriptor afd = getAssets().openFd("video.mp4");
            player = new MediaPlayer();
            player.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build());
            player.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
            player.setDisplay(holder);
            player.setLooping(false);
            player.setOnVideoSizeChangedListener(new MediaPlayer.OnVideoSizeChangedListener() {
                @Override
                public void onVideoSizeChanged(MediaPlayer mp, int width, int height) {
                    fitSurface(width, height);
                }
            });
            player.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override
                public void onPrepared(MediaPlayer mp) {
                    fitSurface(mp.getVideoWidth(), mp.getVideoHeight());
                    mp.start();
                }
            });
            player.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override
                public void onCompletion(MediaPlayer mp) {
                    onVideoFinished();
                }
            });
            player.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer mp, int what, int extra) {
                    showError("Ошибка воспроизведения видео (" + what + "/" + extra + ")");
                    return true;
                }
            });
            player.prepareAsync();
        } catch (Exception e) {
            showError("Не удалось открыть видео: " + e);
        }
    }

    private void fitSurface(int vw, int vh) {
        if (vw <= 0 || vh <= 0) return;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int sw = dm.widthPixels, sh = dm.heightPixels;
        float scale = Math.min((float) sw / vw, (float) sh / vh);
        int w = Math.max(1, (int) (vw * scale));
        int h = Math.max(1, (int) (vh * scale));
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) surfaceView.getLayoutParams();
        lp.width = w;
        lp.height = h;
        lp.gravity = Gravity.CENTER;
        surfaceView.setLayoutParams(lp);
    }

    private void showError(final String message) {
        backAllowed = true;
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                infoView.setText(message + "\nНажмите «Назад», чтобы вернуться");
            }
        });
    }

    private void onVideoFinished() {
        if (sequenceDone) return;
        sequenceDone = true;
        infoView.setText("Видео завершено.\nУстанавливаю bootanimation.zip через root\u2026");
        final android.content.Context app = getApplicationContext();
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                final String log = BootAnimInstaller.install(app);
                final boolean ok = log.contains("RESULT_OK");
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (ok) {
                            infoView.setText("bootanimation.zip установлен.\nПерезагрузка\u2026");
                            infoView.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    BootAnimInstaller.reboot();
                                }
                            }, 1500);
                        } else {
                            backAllowed = true;
                            infoView.setText("Не удалось установить bootanimation.zip.\n"
                                    + "Нужны root-права (su).\n\n" + tail(log, 900));
                        }
                    }
                });
            }
        }, "bootanim-install");
        t.start();
    }

    private static String tail(String s, int max) {
        if (s == null) return "";
        s = s.trim();
        return s.length() <= max ? s : s.substring(s.length() - max);
    }

    @Override
    public void onBackPressed() {
        if (backAllowed) {
            super.onBackPressed();
        }
        // во время видео и установки назад нельзя
    }

    @Override
    protected void onDestroy() {
        if (player != null) {
            try {
                player.stop();
            } catch (Exception ignored) {
            }
            try {
                player.release();
            } catch (Exception ignored) {
            }
            player = null;
        }
        super.onDestroy();
    }
}
