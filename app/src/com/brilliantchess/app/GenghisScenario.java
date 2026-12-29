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
 * «Дебют Чингисхана» — сценарная шахматная постановка (~30 секунд) по мотивам
 * debyut_chingiskhana_scenario.txt.
 *
 * Слои независимы:
 *  1) аудио: целиком файл sounds/genghis_full.mp3 без изменений;
 *  2) анимация доски: BoardView (подсветки, «??»/«!!», перекраска короля,
 *     превращение пешек в ладьи, перелёты фигур, появление ферзей, зелёная горизонталь);
 *  3) субтитры и события: текущая фраза, таймкод и события запускаются строго
 *     по позиции воспроизведения аудио (MediaPlayer.getCurrentPosition()).
 *
 * Если аудио не удалось запустить, сценарий всё равно проигрывается по системным часам.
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
    private static final int FLASH_BLUE = 0xFF4FC3F7;
    private static final int RANK_YELLOW = 0x55FFD54F;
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

    // Таймкоды событий из раздела 3 сценария + промежуточные кадры анимации
    private static final int[] EVENT_TIMES = {
            0,      // 0  начало: исходная позиция
            2000,   // 1  выделяется белая пешка e2, начинается ход на e4
            4000,   // 2  PAWN_E4: пешка на e4
            5000,   // 3  BAD_MOVE: красная отметка «??»
            7000,   // 4  выделяется белый король e1
            8000,   // 5  KING_RECOLOR: начало перекраски
            10000,  // 6  KING_CHANGED: чёрный король на e1
            12000,  // 7  голубая отметка «!!»
            13000,  // 8  выделяются чёрные пешки (7-я горизонталь)
            14000,  // 9  ARMY_CONVERT: пешки → ладьи
            15000,  // 10 ARMY_SWITCH: ладьи летят к новому королю, белые фигуры исчезают
            16000,  // 11 армия заняла новую позицию (ладьи на 2-й горизонтали)
            17000,  // 12 LAST_PAWN: остаётся одна белая пешка e4
            18000,  // 13 QUEENS_SPAWN: первые ферзи
            18700,  // 14 ещё ферзи
            19400,  // 15 ещё ферзи
            20100,  // 16 последние ферзи окружения
            21000,  // 17 ATTACK_START: ферзи начинают движение
            22000,  // 18 ферзи занимают новые клетки (7-я горизонталь)
            23000,  // 19 ладьи перестраиваются
            23800,  // 20 ладьи перестроились (3-я горизонталь)
            24000,  // 21 оставшиеся фигуры противника исчезают (8-я горизонталь)
            25000,  // 22 фокус на ладьях, движение к финальному ряду
            26000,  // 23 ROOK_FORMATION: ладьи выстроены в ряд (6-я горизонталь)
            27000,  // 24 проверка расположения фигур
            28000,  // 25 финальная позиция
            29000,  // 26 VICTORY: верхняя горизонталь подсвечена зелёным
            30000   // 27 победа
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

    // Активный «перелёт» группы фигур
    private int[] slideFrom = null, slideTo = null;
    private int slidePiece = 0;
    private int slideStart = 0, slideEnd = 0;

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
                // Конец сценария (в т.ч. если аудио не запустилось и идём по системным часам)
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
        slideFrom = null;
        slideTo = null;
        slideEnd = 0;
        audioFailed = false;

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
        slideFrom = null;
        slideTo = null;
        slideEnd = 0;
        board.clearSlides();
        board.clearRecolor();
        board.clearFlash();
        board.clearMark();
        board.clearRankHighlight();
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

    private static int[] range(int from, int toExclusive) {
        int[] a = new int[toExclusive - from];
        for (int i = 0; i < a.length; i++) a[i] = from + i;
        return a;
    }

    private void startSlide(int[] from, int[] to, int piece, int startMs, int endMs) {
        slideFrom = from;
        slideTo = to;
        slidePiece = piece;
        slideStart = startMs;
        slideEnd = endMs;
    }

    private void endSlide() {
        slideFrom = null;
        slideTo = null;
        slideEnd = 0;
        board.clearSlides();
    }

    private void applyEvent(int index) {
        switch (index) {
            case 0:
                // исходная позиция; субтитр и таймкод ставит updateText
                break;
            case 1:
                board.setFlash(12, FLASH_YELLOW); // e2
                startSlide(new int[]{12}, new int[]{28}, Chess.PAWN | Chess.WHITE, 2000, 4000);
                break;
            case 2:
                chess.board[12] = 0;
                chess.board[28] = Chess.PAWN | Chess.WHITE; // e4
                endSlide();
                board.clearFlash();
                board.setLastMove(12, 28);
                break;
            case 3:
                board.clearFlash();
                board.setMark(28, "??", COL_RED);
                break;
            case 4:
                board.clearMark();
                board.setFlash(4, FLASH_YELLOW); // e1
                break;
            case 5:
                // плавная перекраска идёт в updateContinuous (8000..10000)
                break;
            case 6:
                chess.board[4] = Chess.KING | Chess.BLACK; // чёрный король на e1
                board.clearRecolor();
                board.clearFlash();
                break;
            case 7:
                board.setMark(4, "!!", FLASH_BLUE);
                break;
            case 8:
                board.clearMark();
                board.setRankHighlight(6, RANK_YELLOW); // 7-я горизонталь: чёрные пешки
                break;
            case 9:
                for (int i = 48; i < 56; i++) {
                    if (chess.board[i] == (Chess.PAWN | Chess.BLACK)) {
                        chess.board[i] = Chess.ROOK | Chess.BLACK;
                    }
                }
                break;
            case 10:
                // Остальные белые фигуры исчезают, ладьи летят к новому королю (на 2-ю горизонталь)
                for (int i = 0; i < 64; i++) {
                    int p = chess.board[i];
                    if (p != 0 && Chess.colorOf(p) == Chess.WHITE
                            && !(i == 28 && Chess.typeOf(p) == Chess.PAWN)) {
                        chess.board[i] = 0;
                    }
                }
                board.clearRankHighlight();
                startSlide(range(48, 56), range(8, 16), Chess.ROOK | Chess.BLACK, 15000, 16000);
                break;
            case 11:
                for (int i = 48; i < 56; i++) chess.board[i] = 0;
                for (int i = 8; i < 16; i++) chess.board[i] = Chess.ROOK | Chess.BLACK;
                endSlide();
                break;
            case 12:
                board.setFlash(28, FLASH_CYAN); // последняя белая пешка e4
                break;
            case 13:
                chess.board[27] = Chess.QUEEN | Chess.BLACK; // d4
                chess.board[29] = Chess.QUEEN | Chess.BLACK; // f4
                break;
            case 14:
                chess.board[19] = Chess.QUEEN | Chess.BLACK; // d3
                chess.board[21] = Chess.QUEEN | Chess.BLACK; // f3
                break;
            case 15:
                chess.board[35] = Chess.QUEEN | Chess.BLACK; // d5
                chess.board[37] = Chess.QUEEN | Chess.BLACK; // f5
                break;
            case 16:
                chess.board[20] = Chess.QUEEN | Chess.BLACK; // e3
                chess.board[36] = Chess.QUEEN | Chess.BLACK; // e5
                break;
            case 17:
                board.clearFlash();
                int[] qFrom = {27, 29, 19, 21, 35, 37, 20, 36};
                startSlide(qFrom, range(48, 56), Chess.QUEEN | Chess.BLACK, 21000, 22000);
                break;
            case 18:
                int[] qFrom2 = {27, 29, 19, 21, 35, 37, 20, 36};
                for (int i = 0; i < qFrom2.length; i++) chess.board[qFrom2[i]] = 0;
                for (int i = 48; i < 56; i++) chess.board[i] = Chess.QUEEN | Chess.BLACK;
                endSlide();
                break;
            case 19:
                startSlide(range(8, 16), range(16, 24), Chess.ROOK | Chess.BLACK, 23000, 23800);
                break;
            case 20:
                for (int i = 8; i < 16; i++) chess.board[i] = 0;
                for (int i = 16; i < 24; i++) chess.board[i] = Chess.ROOK | Chess.BLACK;
                endSlide();
                break;
            case 21:
                for (int i = 56; i < 64; i++) chess.board[i] = 0; // оставшиеся фигуры противника
                break;
            case 22:
                board.clearRankHighlight();
                startSlide(range(16, 24), range(40, 48), Chess.ROOK | Chess.BLACK, 25000, 26000);
                break;
            case 23:
                for (int i = 16; i < 24; i++) chess.board[i] = 0;
                for (int i = 40; i < 48; i++) chess.board[i] = Chess.ROOK | Chess.BLACK;
                endSlide();
                break;
            case 24:
                board.setRankHighlight(5, RANK_GOLD); // 6-я горизонталь — ряд ладей
                break;
            case 25:
                board.clearRankHighlight();
                break;
            case 26:
                board.setRankHighlight(7, RANK_GREEN); // верхняя горизонталь зелёная
                break;
            case 27:
                showVictory();
                break;
        }
        board.invalidate();
    }

    private void updateContinuous(int pos) {
        if (slideFrom != null && slideEnd > slideStart && pos >= slideStart && pos <= slideEnd) {
            float t = (pos - slideStart) / (float) (slideEnd - slideStart);
            List<BoardView.Slide> list = new ArrayList<>(slideFrom.length);
            for (int i = 0; i < slideFrom.length; i++) {
                list.add(new BoardView.Slide(slidePiece, slideFrom[i], slideTo[i], t));
            }
            board.setSlides(list);
        }
        if (pos >= 8000 && pos < 10000) {
            board.setRecolor(4, (pos - 8000) / 2000f);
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
