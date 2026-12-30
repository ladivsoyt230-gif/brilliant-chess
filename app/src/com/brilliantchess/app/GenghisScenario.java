package com.brilliantchess.app;

import android.app.Activity;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * «Дебют Чингисхана» — сценарная шахматная постановка (~30 секунд).
 *
 * Аудио: целиком sounds/genghis_full.mp3 (без изменений).
 * Все события и анимации запускаются по позиции воспроизведения аудио
 * (MediaPlayer.getCurrentPosition()), а не по завершению предыдущих анимаций.
 *
 * Порядок действий:
 *   - ход белой пешкой e2-e4, иконка Blunder (blunder.png) на e4;
 *   - сразу после вопроса «Что делать, если… дебютом Чингисхана?» чёрные пешки
 *     по очереди слева направо (a7 → h7) превращаются в ладьи;
 *   - белый король e1 перекрашивается в чёрного, иконка Brilliant (brilliant.png);
 *   - ладьи слева направо съедают всех белых (фигуры и пешки), кроме пешки e4,
 *     и остаются рядом с чёрным королём на 1-й горизонтали (a1–d1, f1–h1);
 *   - вокруг белой пешки e4 по очереди (по кругу) появляются чёрные ферзи и остаются
 *     держать её в плену до конца;
 *   - ладьи слева направо летят наверх, съедают свои фигуры на 8-й горизонтали
 *     и встают в ряд a8–h8 в самом верху доски;
 *   - верхняя горизонталь подсвечивается зелёным, объявляется победа.
 */
public final class GenghisScenario {

    public interface Listener {
        void onStatus(String text, int color);
        void onSubtitle(String text);
        void onFinished();
    }

    private static final int COL_ACCENT = 0xFFF2C14E;
    private static final int COL_RED = 0xFFFF6B6B;
    private static final int FLASH_YELLOW = 0x66FFD54F;
    private static final int FLASH_CYAN = 0x664FC3F7;
    private static final int RANK_GOLD = 0x55F2C14E;
    private static final int RANK_GREEN = 0x5533DD55;

    private static final int DURATION_MS = 30300;
    private static final int VICTORY_MS = 30000;

    private static final int[] SUBTITLE_STARTS = {0, 7000, 13000, 16000, 21000, 25000};
    private static final String[] SUBTITLES = {
            "«Что делать, если при вашем ходе, а именно белой пешкой на E4, соперник отвечает дебютом Чингисхана?»",
            "«В таком случае, наилучшим решением будет перекрасить своего белого короля в чёрный цвет».",
            "«Тогда защитники вашего соперника перейдут на вашу сторону».",
            "«На центре поля останется одна белая пешка, для которой необходимо сделать плен».",
            "«После того, как ваши подданные уничтожают фигуры противника…»",
            "«…оказывается, что ладьи стоят ровно в ряд, а значит партия автоматически выиграна»."
    };

    // Таймкоды событий (мс). Промежуточные анимации (перекраска короля, превращения,
    // появление ферзей, съедание фигур) ведутся в updateContinuous по этим же часам.
    private static final int EV_PAWN_SLIDE = 2000;
    private static final int EV_PAWN_E4 = 4000;
    private static final int EV_BLUNDER = 5000;
    private static final int EV_CONVERT_START = 6800;
    private static final int EV_KING_HIGHLIGHT = 7800;
    private static final int EV_RECOLOR_START = 8000;
    private static final int EV_KING_CHANGED = 10000;
    private static final int EV_BRILLIANT = 12000;
    private static final int EV_SWEEP_START = 13000;
    private static final int EV_QUEENS_START = 17000;
    private static final int EV_TOP_SWEEP_START = 21000;
    private static final int EV_TOP_SWEEP_END = 25000;
    private static final int EV_CHECK_FORMATION = 26000;
    private static final int EV_FINAL_POSITION = 28000;
    private static final int EV_GREEN_RANK = 29000;
    private static final int EV_VICTORY = 30000;

    // Превращение пешек в ладьи слева направо: 8 пешек по 110 мс (6.8–7.57 с)
    private static final int CONVERT_STEP = 110;
    private static final int CONVERT_ANIM = 170;
    // Ладьи едят белых слева направо: файлы a,b,c,d,f,g,h (e пропускаем — там пешка e4)
    private static final int[] SWEEP_FILES = {0, 1, 2, 3, 5, 6, 7};
    private static final int SWEEP_SLOT = 300;
    private static final int SWEEP_END = EV_SWEEP_START + SWEEP_FILES.length * SWEEP_SLOT; // 15100
    // Ферзи появляются по кругу вокруг e4, по одному каждые 140 мс
    private static final int[] QUEEN_SQS = {35, 36, 37, 29, 21, 20, 19, 27};
    private static final int QUEEN_STEP = 140;
    private static final int QUEEN_ANIM = 220;
    // Ладьи едят свои фигуры на 8-й горизонтали слева направо: 8 ладей по 500 мс (21–25 с)
    private static final int TOP_SLOT = 500;
    private static final int TOP_SLIDE = 420;

    private static final int[] EVENT_TIMES = {
            0,                    // 0 старт: исходная позиция
            EV_PAWN_SLIDE,        // 1 выделение e2 и ход пешки на e4
            EV_PAWN_E4,           // 2 пешка на e4
            EV_BLUNDER,           // 3 иконка Blunder на e4
            EV_CONVERT_START,     // 4 снять Blunder, пешки → ладьи слева направо
            EV_KING_HIGHLIGHT,    // 5 выделить короля e1
            EV_KING_CHANGED,      // 6 король e1 стал чёрным
            EV_BRILLIANT,         // 7 иконка Brilliant на e1
            EV_SWEEP_START,       // 8 снять Brilliant, ладьи едят белых слева направо
            SWEEP_END,            // 9 белые (кроме e4) съедены, ладьи вернулись на 7-ю горизонталь
            16000,                // 10 подсветить последнюю пешку e4 (начало «плена»)
            EV_QUEENS_START,      // 11 ферзи по очереди окружают e4
            EV_TOP_SWEEP_START,   // 12 ладьи едят свои фигуры сверху слева направо
            EV_TOP_SWEEP_END,     // 13 ладьи встали в ряд на 8-й горизонтали
            EV_CHECK_FORMATION,   // 14 проверка расположения фигур
            EV_FINAL_POSITION,    // 15 финальная позиция
            EV_GREEN_RANK,        // 16 верхняя горизонталь зелёная
            EV_VICTORY            // 17 победа
    };

    private final Activity activity;
    private final Chess chess;
    private final BoardView board;
    private final Listener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private boolean running = false;
    private boolean victoryShown = false;
    private int lastPos = 0;
    private int nextEvent = 0;
    private int lastSubtitle = -1;
    private int lastSec = -1;

    private MediaPlayer player;
    private boolean audioFailed = false;
    private long fallbackStartUptime = 0L;

    // «Перелёт» одиночной пешки e2→e4
    private int pawnFrom = -1, pawnTo = -1, pawnSlideStart = 0, pawnSlideEnd = 0;

    // По очереди превращённые пешки и появившиеся ферзи (для анимации появления)
    private final boolean[] rooksConverted = new boolean[8];
    private final boolean[] queensPlaced = new boolean[8];

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            int pos = currentPositionMs();
            if (pos > lastPos) lastPos = pos;
            applyEvents(lastPos);
            updateContinuous(lastPos);
            updateText(lastPos);
            if (lastPos >= VICTORY_MS) showVictory();
            if (!running) return;
            if (lastPos >= DURATION_MS) {
                finishInternal();
                return;
            }
            handler.postDelayed(this, 20);
        }
    };

    public GenghisScenario(Activity activity, Chess chess, BoardView board, Listener listener) {
        this.activity = activity;
        this.chess = chess;
        this.board = board;
        this.listener = listener;
    }

    public boolean isRunning() {
        return running;
    }

    /** Запуск сценария: доска возвращается в начальную позицию, играет весь mp3. */
    public void start() {
        if (running) stop();
        running = true;
        victoryShown = false;
        lastPos = 0;
        nextEvent = 0;
        lastSubtitle = -1;
        lastSec = -1;
        pawnFrom = -1;
        pawnTo = -1;
        pawnSlideEnd = 0;
        audioFailed = false;
        for (int i = 0; i < 8; i++) {
            rooksConverted[i] = false;
            queensPlaced[i] = false;
        }

        chess.reset();
        board.clearSelection();
        board.clearIcons();
        board.setLastMove(-1, -1);
        board.setCheck(-1);
        board.clearScenarioLayer();
        board.invalidate();

        startAudio();
        handler.post(ticker);
    }

    /** Принудительная остановка (новая партия / закрытие экрана). */
    public void stop() {
        running = false;
        handler.removeCallbacks(ticker);
        releasePlayer();
        pawnFrom = -1;
        pawnTo = -1;
        pawnSlideEnd = 0;
        board.clearSlides();
        board.clearRecolor();
        board.clearFlash();
        board.clearMark();
        board.clearRankHighlight();
        board.clearSpawns();
        board.clearIcons();
        board.invalidate();
    }

    // ------------------------------------------------------------------ аудио

    private void startAudio() {
        try {
            AssetFileDescriptor afd = activity.getAssets().openFd("sounds/genghis_full.mp3");
            MediaPlayer mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
            mp.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
            mp.setVolume(1f, 1f);
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override
                public void onCompletion(MediaPlayer m) {
                    onAudioComplete();
                }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer m, int what, int extra) {
                    switchToFallbackClock();
                    return true;
                }
            });
            mp.prepare();
            mp.start();
            player = mp;
        } catch (Exception e) {
            audioFailed = true;
            fallbackStartUptime = SystemClock.uptimeMillis();
        }
    }

    private void switchToFallbackClock() {
        if (audioFailed) return;
        audioFailed = true;
        fallbackStartUptime = SystemClock.uptimeMillis() - lastPos;
        releasePlayer();
    }

    private int currentPositionMs() {
        if (audioFailed) {
            long elapsed = SystemClock.uptimeMillis() - fallbackStartUptime;
            return (int) Math.max(0, Math.min(DURATION_MS, elapsed));
        }
        if (player != null) {
            try {
                return player.getCurrentPosition();
            } catch (Exception ignored) {
            }
        }
        return lastPos;
    }

    private void onAudioComplete() {
        if (!running) return;
        lastPos = DURATION_MS;
        applyEvents(VICTORY_MS);
        updateContinuous(VICTORY_MS);
        showVictory();
        finishInternal();
    }

    private void finishInternal() {
        running = false;
        handler.removeCallbacks(ticker);
        releasePlayer();
        listener.onFinished();
    }

    private void releasePlayer() {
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
    }

    // ------------------------------------------------------------------ события

    private void applyEvents(int pos) {
        while (nextEvent < EVENT_TIMES.length && pos >= EVENT_TIMES[nextEvent]) {
            applyEvent(nextEvent);
            nextEvent++;
        }
    }

    private void applyEvent(int index) {
        switch (index) {
            case 0:
                // исходная позиция; субтитр и таймкод ставит updateText
                break;
            case 1:
                board.setFlash(12, FLASH_YELLOW); // e2
                pawnFrom = 12;
                pawnTo = 28;
                pawnSlideStart = EV_PAWN_SLIDE;
                pawnSlideEnd = EV_PAWN_E4;
                break;
            case 2:
                chess.board[12] = 0;
                chess.board[28] = Chess.PAWN | Chess.WHITE; // e4
                pawnFrom = -1;
                pawnTo = -1;
                pawnSlideEnd = 0;
                board.clearSlides();
                board.clearFlash();
                board.setLastMove(12, 28);
                break;
            case 3:
                board.clearFlash();
                board.setBlunder(28); // иконка Blunder вместо «??» на e4
                break;
            case 4:
                board.clearBlunder();
                // дальше пешки a7..h7 превращаются в ладьи слева направо в updateContinuous
                break;
            case 5:
                board.setFlash(4, FLASH_YELLOW); // король e1
                break;
            case 6:
                chess.board[4] = Chess.KING | Chess.BLACK; // чёрный король на e1
                board.clearRecolor();
                board.clearFlash();
                break;
            case 7:
                board.setBrilliant(4); // иконка Brilliant вместо «!!» на e1
                break;
            case 8:
                board.clearBrilliant();
                // дальше ладьи слева направо едят белых в updateContinuous
                break;
            case 9:
                // финализация: белые (кроме пешки e4) съедены, ладьи остались рядом с королём e1
                for (int f : SWEEP_FILES) {
                    chess.board[8 + f] = 0;
                    chess.board[48 + f] = 0;
                    chess.board[f] = Chess.ROOK | Chess.BLACK;
                }
                board.clearSlides();
                break;
            case 10:
                board.setFlash(28, FLASH_CYAN); // последняя белая пешка e4
                break;
            case 11:
                // ферзи начинают появляться по очереди в updateContinuous (и остаются в плену)
                break;
            case 12:
                board.clearFlash();
                // дальше ладьи слева направо летят наверх и едят свои фигуры на 8-й горизонтали
                break;
            case 13:
                for (int f = 0; f < 8; f++) {
                    if (f == 4) {
                        chess.board[52] = 0; // ладья e7 -> e8
                    } else {
                        chess.board[f] = 0;  // ладья с 1-й горизонтали -> 8-я
                    }
                    chess.board[48 + f] = 0;
                    chess.board[56 + f] = Chess.ROOK | Chess.BLACK;
                }
                board.clearSlides();
                break;
            case 14:
                board.setRankHighlight(7, RANK_GOLD); // 8-я горизонталь — ряд ладей
                break;
            case 15:
                board.clearRankHighlight();
                break;
            case 16:
                board.setRankHighlight(7, RANK_GREEN); // верхняя горизонталь зелёная
                break;
            case 17:
                showVictory();
                break;
        }
        board.invalidate();
    }

    // ------------------------------------------------------------------ непрерывные анимации

    private void updateContinuous(int pos) {
        // 1. Пешка e2 → e4 (плавный перелёт 2–4 с)
        if (pawnFrom >= 0 && pawnSlideEnd > pawnSlideStart && pos >= pawnSlideStart) {
            float t = Math.min(1f, (pos - pawnSlideStart) / (float) (pawnSlideEnd - pawnSlideStart));
            List<BoardView.Slide> one = new ArrayList<>(1);
            one.add(new BoardView.Slide(Chess.PAWN | Chess.WHITE, pawnFrom, pawnTo, t));
            board.setSlides(one);
        }

        // 2. Пешки чёрных превращаются в ладьи слева направо (a7 → h7), по очереди и плавно
        if (pos >= EV_CONVERT_START && pos < EV_SWEEP_START) {
            for (int i = 0; i < 8; i++) {
                int start = EV_CONVERT_START + i * CONVERT_STEP;
                if (pos < start) continue;
                int sq = 48 + i;
                if (!rooksConverted[i]) {
                    rooksConverted[i] = true;
                    if (chess.board[sq] == (Chess.PAWN | Chess.BLACK)) {
                        chess.board[sq] = Chess.ROOK | Chess.BLACK;
                        board.setFlash(sq, FLASH_YELLOW);
                    }
                }
                if (pos < start + CONVERT_ANIM) {
                    board.setSpawn(sq, (pos - start) / (float) CONVERT_ANIM);
                } else {
                    board.clearSpawn(sq);
                }
            }
        }

        // 3. Перекраска белого короля e1 в чёрного (8–10 с)
        if (pos >= EV_RECOLOR_START && pos < EV_KING_CHANGED) {
            board.setRecolor(4, (pos - EV_RECOLOR_START) / 2000f);
        }

        // 4. Ладьи слева направо съедают всех белых, кроме пешки e4, и остаются рядом с королём e1
        if (pos >= EV_SWEEP_START && pos < SWEEP_END) {
            List<BoardView.Slide> slides = new ArrayList<>(1);
            for (int idx = 0; idx < SWEEP_FILES.length; idx++) {
                int f = SWEEP_FILES[idx];
                int s0 = EV_SWEEP_START + idx * SWEEP_SLOT;
                int u = pos - s0;
                if (u < 0) continue;
                int sq7 = 48 + f, sq2 = 8 + f, sq1 = f;
                chess.board[sq7] = 0;
                if (u < 100) {
                    // спускается с 7-й горизонтали к пешке на f2
                    slides.add(new BoardView.Slide(Chess.ROOK | Chess.BLACK,
                            sq7, sq2, u / 100f));
                } else {
                    chess.board[sq2] = 0; // пешка на f2 съедена
                    if (u < 180) {
                        // съедает фигуру на f1
                        slides.add(new BoardView.Slide(Chess.ROOK | Chess.BLACK,
                                sq2, sq1, (u - 100) / 80f));
                    } else {
                        // остаётся на 1-й горизонтали рядом с чёрным королём e1
                        chess.board[sq1] = Chess.ROOK | Chess.BLACK;
                    }
                }
            }
            board.setSlides(slides);
        }

        // 5. Ферзи по очереди по кругу плавно появляются вокруг белой пешки e4 и остаются в плену
        if (pos >= EV_QUEENS_START) {
            for (int i = 0; i < QUEEN_SQS.length; i++) {
                int start = EV_QUEENS_START + i * QUEEN_STEP;
                if (pos < start) continue;
                int sq = QUEEN_SQS[i];
                if (!queensPlaced[i]) {
                    queensPlaced[i] = true;
                    chess.board[sq] = Chess.QUEEN | Chess.BLACK;
                }
                if (pos < start + QUEEN_ANIM) {
                    board.setSpawn(sq, (pos - start) / (float) QUEEN_ANIM);
                } else {
                    board.clearSpawn(sq);
                }
            }
        }

        // 6. Ладьи слева направо летят наверх, съедают свои фигуры на 8-й горизонтали и встают в ряд
        if (pos >= EV_TOP_SWEEP_START && pos < EV_TOP_SWEEP_END) {
            List<BoardView.Slide> slides = new ArrayList<>(1);
            for (int f = 0; f < 8; f++) {
                int s0 = EV_TOP_SWEEP_START + f * TOP_SLOT;
                int u = pos - s0;
                if (u < 0) continue;
                // ладьи a1–d1, f1–h1 летят с 1-й горизонтали; ладья e7 — на e8
                int sqFrom = (f == 4) ? 52 : f;
                int sq8 = 56 + f;
                chess.board[sqFrom] = 0;
                if (u < TOP_SLIDE) {
                    slides.add(new BoardView.Slide(Chess.ROOK | Chess.BLACK,
                            sqFrom, sq8, u / (float) TOP_SLIDE));
                } else {
                    chess.board[sq8] = Chess.ROOK | Chess.BLACK; // своя фигура сверху съедена
                }
            }
            board.setSlides(slides);
        }
    }

    private void updateText(int pos) {
        int idx = 0;
        for (int i = SUBTITLE_STARTS.length - 1; i >= 0; i--) {
            if (pos >= SUBTITLE_STARTS[i]) {
                idx = i;
                break;
            }
        }
        if (idx != lastSubtitle) {
            lastSubtitle = idx;
            listener.onSubtitle(SUBTITLES[idx]);
        }
        int sec = Math.min(30, pos / 1000);
        if (sec != lastSec && !victoryShown) {
            lastSec = sec;
            listener.onStatus(String.format(Locale.US,
                    "Дебют Чингисхана • 00:%02d / 00:30", sec), COL_ACCENT);
        }
    }

    private void showVictory() {
        if (victoryShown) return;
        victoryShown = true;
        board.clearFlash();
        board.clearMark();
        board.setRankHighlight(7, RANK_GREEN);
        board.invalidate();
        listener.onSubtitle(SUBTITLES[5]);
        listener.onStatus("ПОБЕДА! «Дебют Чингисхана» — партия автоматически выиграна \uD83C\uDFC6",
                COL_ACCENT);
    }
}
