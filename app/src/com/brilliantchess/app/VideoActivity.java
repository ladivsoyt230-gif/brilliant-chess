package com.brilliantchess.app;

import android.app.Activity;
import android.content.res.AssetFileDescriptor;
import android.graphics.Color;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;

/**
 * Полноэкранное видео после звука мата.
 *
 * Когда видео заканчивается — без логов на экране и без перезагрузки:
 *  1) тихо устанавливается bootanimation.zip (то же видео, без звука) через root;
 *  2) приложение просто закрывается.
 */
public class VideoActivity extends Activity implements SurfaceHolder.Callback {

    private SurfaceView surfaceView;
    private MediaPlayer player;
    private boolean sequenceStarted = false;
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

        setContentView(root);
        surfaceView.getHolder().addCallback(this);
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
        if (hasFocus && !sequenceStarted) applyImmersive();
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        startPlayback(holder);
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        if (!prepared && !sequenceStarted) startPlayback(holder);
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        // видео короткое, активность не сворачивается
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
                    // без логов: даже если видео не проигралось — молча ставим bootanimation и закрываемся
                    onVideoFinished();
                    return true;
                }
            });
            player.prepareAsync();
        } catch (Exception e) {
            onVideoFinished();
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

    private void onVideoFinished() {
        if (sequenceStarted) return;
        sequenceStarted = true;
        final android.content.Context app = getApplicationContext();
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                // тихая установка bootanimation.zip через root; результат нигде не показываем
                try {
                    BootAnimInstaller.install(app);
                } catch (Exception ignored) {
                }
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        // закрываем приложение целиком, без перезагрузки
                        finishAffinity();
                        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                android.os.Process.killProcess(android.os.Process.myPid());
                            }
                        }, 250);
                    }
                });
            }
        }, "bootanim-install");
        t.start();
    }

    @Override
    public void onBackPressed() {
        // во время видео назад нельзя; после его окончания — можно
        if (sequenceStarted) super.onBackPressed();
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
