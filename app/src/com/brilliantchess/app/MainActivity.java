package com.brilliantchess.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.AssetFileDescriptor;
import android.graphics.Typeface;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Главный экран: Witty Alien (белые) против Магнуса Карлсена / бота «Stockfish Lv1» (чёрные).
 *
 * Звуки (вырезаны из присланных mp3), проигрываются очередью и никогда не обрывают друг друга:
 *   start.ogg  0:00–0:05 — в начале каждой партии;
 *   move.ogg   первые 2.0 секунды mp3 (0:00–0:02.0) — после каждого хода игрока;
 *   mate.ogg   1:46–1:51 — при мате, который ставит игрок; после него запускается видео.
 *
 * «Дебют Чингисхана»: если переключатель включён и первый ход игрока — пешка e2–e4,
 * запускается 30-секундный сценарий (GenghisScenario): целиком играет sounds/genghis_full.mp3,
 * а доска, субтитры и события синхронизируются по времени аудио (см. GenghisScenario.java).
 *
 * Иконки:
 *   после любого хода игрока над его фигурой — Brilliant_move_icon;
 *   после любого хода бота над его фигурой — Blunder_icon.
 */
public class MainActivity extends Activity implements BoardView.Listener {

    private static final int COL_BG = 0xFF0E1118;
    private static final int COL_PANEL = 0xFF161B25;
    private static final int COL_ACCENT = 0xFFF2C14E;
    private static final int COL_MUTED = 0xFF9AA5B8;
    private static final int COL_TEXT = 0xFFF5F7FA;
    private static final int COL_RED = 0xFFFF6B6B;

    private Chess chess;
    private Bot bot;
    private BoardView board;
    private TextView statusView, movesView, subtitleView;
    private Button newGameBtn;
    private Switch genghisSwitch;
    private GenghisScenario genghisScenario;
    private boolean genghisRunning = false;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean botThinking = false;
    private boolean gameOver = false;
    private boolean mateSequence = false;
    private boolean videoLaunched = false;

    private int selected = -1;
    private List<Integer> selectedMoves = new ArrayList<>();
    private final List<String> sanList = new ArrayList<>();

    private int brilliantSq = -1, blunderSq = -1;
    private int playerMoves = 0;

    /** Очередь звуков: каждый звук доигрывает до конца, следующие ждут и не прерывают его. */
    private static final int MAX_PENDING_SFX = 8;
    private static final String SFX_MATE = "sounds/mate.ogg";
    private MediaPlayer sfxPlayer;
    private final ArrayDeque<String> sfxQueue = new ArrayDeque<>();

    private final Runnable botTask = new Runnable() {
        @Override
        public void run() {
            doBotMove();
        }
    };

    private final Runnable mateFallback = new Runnable() {
        @Override
        public void run() {
            if (mateSequence && !videoLaunched) launchVideo();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window w = getWindow();
        w.setStatusBarColor(COL_BG);
        w.setNavigationBarColor(COL_BG);
        chess = new Chess();
        bot = new Bot(System.currentTimeMillis());
        buildUi();
        genghisScenario = new GenghisScenario(this, chess, board, new GenghisScenario.Listener() {
            @Override
            public void onStatus(String text, int color) {
                statusView.setTextColor(color);
                statusView.setText(text);
            }

            @Override
            public void onSubtitle(String text) {
                subtitleView.setText(text);
                subtitleView.setVisibility(android.view.View.VISIBLE);
            }

            @Override
            public void onFinished() {
                genghisRunning = false;
                gameOver = true;
                botThinking = false;
                // Конец сценария «Дебюта Чингисхана» считаем матом:
                // звук мата (1:46–1:51), затем полноэкранное видео («эдит»), bootanimation и закрытие.
                newGameBtn.setEnabled(false);
                startMateSequence();
            }
        });
        newGame(true);
    }

    private int dp(float v) {
        return (int) (getResources().getDisplayMetrics().density * v + 0.5f);
    }

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(COL_BG);

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        // Минимальные отступы по бокам — доска занимает почти всю ширину экрана
        column.setPadding(dp(4), dp(4), dp(4), dp(6));

        TextView title = new TextView(this);
        title.setText("\u265B BRILLIANT CHESS");
        title.setTextColor(COL_ACCENT);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setLetterSpacing(0.08f);
        title.setGravity(Gravity.CENTER);
        column.addView(title);

        // Соперник — Магнус Карлсен (чёрные, бот)
        TextView oppBar = new TextView(this);
        oppBar.setText("\u265A  Магнус Карлсен  \u2022  Stockfish Lv1 \u2014 Blunder");
        oppBar.setTextColor(COL_TEXT);
        oppBar.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        oppBar.setTypeface(Typeface.DEFAULT_BOLD);
        oppBar.setGravity(Gravity.CENTER);
        oppBar.setPadding(0, dp(2), 0, 0);
        column.addView(oppBar);

        statusView = new TextView(this);
        statusView.setTextColor(COL_TEXT);
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        statusView.setTypeface(Typeface.DEFAULT_BOLD);
        statusView.setGravity(Gravity.CENTER);
        statusView.setPadding(0, dp(4), 0, dp(4));
        column.addView(statusView);

        // Контейнер доски: занимает всё свободное место по высоте,
        // доска в нём максимально большая (квадрат по меньшей стороне) и ровно по центру
        FrameLayout boardWrap = new FrameLayout(this);
        board = new BoardView(this);
        board.setListener(this);
        board.setGame(chess);
        boardWrap.addView(board, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));
        column.addView(boardWrap, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Субтитры сценария «Дебют Чингисхана» (в обычной партии скрыты)
        subtitleView = new TextView(this);
        subtitleView.setTextColor(COL_TEXT);
        subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        subtitleView.setGravity(Gravity.CENTER);
        subtitleView.setPadding(dp(4), dp(2), dp(4), dp(2));
        subtitleView.setVisibility(android.view.View.GONE);
        column.addView(subtitleView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Игрок — Witty Alien (белые)
        TextView playerBar = new TextView(this);
        playerBar.setText("\u2654  Witty Alien  \u2022  вы играете белыми \u2014 Brilliant \u2726");
        playerBar.setTextColor(COL_TEXT);
        playerBar.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        playerBar.setTypeface(Typeface.DEFAULT_BOLD);
        playerBar.setGravity(Gravity.CENTER);
        playerBar.setPadding(0, dp(2), 0, dp(2));
        column.addView(playerBar);

        // Переключатель «Дебют Чингисхана»
        LinearLayout genghisRow = new LinearLayout(this);
        genghisRow.setOrientation(LinearLayout.HORIZONTAL);
        genghisRow.setGravity(Gravity.CENTER_VERTICAL);

        genghisSwitch = new Switch(this);
        genghisSwitch.setText("Дебют Чингисхана");
        genghisSwitch.setTextColor(COL_TEXT);
        genghisSwitch.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        genghisSwitch.setTypeface(Typeface.DEFAULT_BOLD);
        genghisRow.addView(genghisSwitch, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView genghisHint = new TextView(this);
        genghisHint.setText("вкл: ход e4 \u2192 сценарий 30 с");
        genghisHint.setTextColor(COL_MUTED);
        genghisHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        genghisHint.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        genghisRow.addView(genghisHint, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        column.addView(genghisRow);

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setGravity(Gravity.CENTER_VERTICAL);
        bottom.setPadding(0, dp(4), 0, 0);

        newGameBtn = new Button(this);
        newGameBtn.setText("Новая партия");
        newGameBtn.setAllCaps(false);
        newGameBtn.setTextColor(0xFF1A1205);
        newGameBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        newGameBtn.setTypeface(Typeface.DEFAULT_BOLD);
        newGameBtn.setBackgroundColor(COL_ACCENT);
        newGameBtn.setPadding(dp(14), 0, dp(14), 0);
        newGameBtn.setOnClickListener(new android.view.View.OnClickListener() {
            @Override
            public void onClick(android.view.View v) {
                if (!mateSequence) newGame(true);
            }
        });
        bottom.addView(newGameBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(42)));

        movesView = new TextView(this);
        movesView.setText("Ходов пока нет");
        movesView.setTextColor(COL_MUTED);
        movesView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        movesView.setMaxLines(2);
        movesView.setPadding(dp(10), 0, 0, 0);
        bottom.addView(movesView, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        column.addView(bottom);

        root.addView(column, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);
    }

    // ------------------------------------------------------------------ партия

    private void newGame(boolean withSound) {
        if (mateSequence) return;
        if (genghisScenario != null) genghisScenario.stop();
        genghisRunning = false;
        if (subtitleView != null) subtitleView.setVisibility(android.view.View.GONE);
        handler.removeCallbacks(botTask);
        handler.removeCallbacks(mateFallback);
        // Текущий звук не обрываем: он доиграет, а звук новой партии встанет в очередь.
        sfxQueue.clear();

        chess.reset();
        bot = new Bot(System.currentTimeMillis());
        botThinking = false;
        gameOver = false;
        selected = -1;
        selectedMoves.clear();
        sanList.clear();
        brilliantSq = -1;
        blunderSq = -1;
        playerMoves = 0;

        board.clearScenarioLayer();
        board.clearSelection();
        board.setLastMove(-1, -1);
        board.setCheck(-1);
        board.clearIcons();
        board.invalidate();

        movesView.setText("Ходов пока нет");
        statusView.setTextColor(COL_TEXT);
        statusView.setText("Ход Witty Alien \u2014 белые");
        newGameBtn.setEnabled(true);

        if (withSound) {
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (!mateSequence && !gameOver && !genghisRunning) {
                        enqueueSfx("sounds/start.ogg");
                    }
                }
            }, 250);
        }
    }

    private void updateMoves() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < sanList.size(); i++) {
            if (i % 2 == 0) sb.append(i / 2 + 1).append(". ");
            sb.append(sanList.get(i)).append(' ');
        }
        String s = sb.toString().trim();
        movesView.setText(s.length() == 0 ? "Ходов пока нет" : s);
    }

    // ------------------------------------------------------------------ ход игрока

    @Override
    public void onSquareTap(int sq) {
        if (botThinking || gameOver || mateSequence || genghisRunning) return;
        int p = chess.board[sq];

        if (selected < 0) {
            if (p != 0 && Chess.colorOf(p) == Chess.WHITE) selectSquare(sq);
            return;
        }
        if (sq == selected) {
            deselect();
            return;
        }

        boolean isTarget = false;
        for (int i = 0; i < selectedMoves.size(); i++) {
            if (Chess.to(selectedMoves.get(i)) == sq) {
                isTarget = true;
                break;
            }
        }
        if (isTarget) {
            // Есть ли превращение?
            boolean promo = false;
            for (int i = 0; i < selectedMoves.size(); i++) {
                int m = selectedMoves.get(i);
                if (Chess.to(m) == sq && Chess.promo(m) != 0) {
                    promo = true;
                    break;
                }
            }
            if (promo) {
                askPromotion(sq);
            } else {
                for (int i = 0; i < selectedMoves.size(); i++) {
                    int m = selectedMoves.get(i);
                    if (Chess.to(m) == sq) {
                        applyPlayerMove(m);
                        break;
                    }
                }
            }
            return;
        }
        if (p != 0 && Chess.colorOf(p) == Chess.WHITE) {
            selectSquare(sq);
        } else {
            deselect();
        }
    }

    private void selectSquare(int sq) {
        selected = sq;
        selectedMoves = chess.legalMovesFrom(sq);
        List<Integer> dests = new ArrayList<>();
        for (int i = 0; i < selectedMoves.size(); i++) {
            int t = Chess.to(selectedMoves.get(i));
            if (!dests.contains(t)) dests.add(t);
        }
        board.setSelection(sq, dests);
    }

    private void deselect() {
        selected = -1;
        selectedMoves.clear();
        board.clearSelection();
    }

    private void askPromotion(final int to) {
        final String[] names = {"Ферзь \u265B", "Ладья \u265C", "Слон \u265D", "Конь \u265E"};
        final int[] types = {Chess.QUEEN, Chess.ROOK, Chess.BISHOP, Chess.KNIGHT};
        new AlertDialog.Builder(this)
                .setTitle("Превращение пешки")
                .setItems(names, new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int which) {
                        for (int i = 0; i < selectedMoves.size(); i++) {
                            int m = selectedMoves.get(i);
                            if (Chess.to(m) == to && Chess.promo(m) == types[which]) {
                                applyPlayerMove(m);
                                return;
                            }
                        }
                    }
                })
                .show();
    }

    private void applyPlayerMove(int move) {
        int from = Chess.from(move), to = Chess.to(move);
        String san = chess.moveToSan(move);

        chess.makeMove(move);

        // «Дебют Чингисхана»: первый ход пешкой e2-e4 при включённом переключателе
        // запускает полный 30-секундный сценарий (аудио целиком + анимация по таймкодам).
        if (playerMoves == 0 && genghisSwitch != null && genghisSwitch.isChecked()
                && from == 12 && to == 28) {
            selected = -1;
            selectedMoves.clear();
            board.clearSelection();
            playerMoves++;
            startGenghisScenario();
            return;
        }

        List<Integer> oppMoves = chess.legalMoves();
        boolean oppInCheck = chess.inCheck(chess.side);
        boolean playerMate = oppMoves.isEmpty() && oppInCheck;

        selected = -1;
        selectedMoves.clear();
        board.clearSelection();
        board.setLastMove(from, to);
        board.setCheck(-1);

        // Иконка Blunder гаснет, если фигура бота с этой клетки исчезла
        // (взята обычным ходом, на проходе или сама ушла)
        if (blunderSq >= 0 && (chess.board[blunderSq] & 24) != Chess.BLACK) {
            blunderSq = -1;
            board.clearBlunder();
        }
        brilliantSq = to;
        board.setBrilliant(to);

        sanList.add(san);
        updateMoves();
        board.invalidate();

        if (playerMate) {
            gameOver = true;
            botThinking = false;
            statusView.setTextColor(COL_ACCENT);
            statusView.setText("МАТ! Brilliant-\u043f\u043e\u0431\u0435\u0434\u0430 \uD83C\uDFC6");
            newGameBtn.setEnabled(false);
            startMateSequence();
            return;
        }
        if (oppMoves.isEmpty()) {
            gameOver = true;
            statusView.setTextColor(COL_MUTED);
            statusView.setText("Пат \u2014 ничья");
            return;
        }

        // Любой ход игрока — первые 2.0 секунды звука (встаёт в очередь, не прерывая предыдущий)
        enqueueSfx("sounds/move.ogg");

        playerMoves++;
        botThinking = true;
        statusView.setTextColor(COL_MUTED);
        statusView.setText("Магнус Карлсен думает\u2026");
        handler.postDelayed(botTask, 600);
    }

    /** Запуск сценарной постановки «Дебют Чингисхана» после первого хода e2-e4. */
    private void startGenghisScenario() {
        if (genghisScenario == null) return;
        handler.removeCallbacks(botTask);
        handler.removeCallbacks(mateFallback);
        // Голос сценария играет целиком; короткие звуки на время сценария останавливаем,
        // чтобы не смешивались с речью и не сбивали синхронизацию.
        releaseSfx();
        botThinking = false;
        gameOver = false;
        genghisRunning = true;
        brilliantSq = -1;
        blunderSq = -1;
        board.clearIcons();
        subtitleView.setVisibility(android.view.View.VISIBLE);
        movesView.setText("1. e4 \u2014 Дебют Чингисхана");
        newGameBtn.setEnabled(true);
        genghisScenario.start();
    }

    // ------------------------------------------------------------------ ход бота

    private void doBotMove() {
        if (gameOver || !botThinking) return;
        if (chess.side != Chess.BLACK) {
            botThinking = false;
            return;
        }
        int move = bot.chooseMove(chess);
        botThinking = false;
        if (move == 0) return;

        int from = Chess.from(move), to = Chess.to(move);
        String san = chess.moveToSan(move);

        chess.makeMove(move);

        // Иконка Brilliant гаснет, если фигура игрока с этой клетки исчезла
        if (brilliantSq >= 0 && (chess.board[brilliantSq] & 24) != Chess.WHITE) {
            brilliantSq = -1;
            board.clearBrilliant();
        }
        blunderSq = to;
        board.setBlunder(to);

        board.setLastMove(from, to);
        List<Integer> playerMoves = chess.legalMoves();
        boolean playerInCheck = chess.inCheck(Chess.WHITE);
        board.setCheck(playerInCheck ? chess.kingSquare(Chess.WHITE) : -1);

        sanList.add(san);
        updateMoves();
        board.invalidate();

        if (playerMoves.isEmpty()) {
            gameOver = true;
            if (playerInCheck) {
                statusView.setTextColor(COL_RED);
                statusView.setText("Мат. Магнус Карлсен победил \uD83D\uDE08");
            } else {
                statusView.setTextColor(COL_MUTED);
                statusView.setText("Пат \u2014 ничья");
            }
        } else {
            statusView.setTextColor(playerInCheck ? COL_RED : COL_TEXT);
            statusView.setText(playerInCheck ? "Вам шах! Ваш ход" : "Ваш ход");
        }
    }

    // ------------------------------------------------------------------ звук и мат

    private AudioAttributes gameAttrs() {
        return new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();
    }

    /** Добавляет звук в очередь. Текущий звук никогда не обрывается — следующий ждёт своей очереди. */
    private void enqueueSfx(String path) {
        if (!SFX_MATE.equals(path) && sfxQueue.size() >= MAX_PENDING_SFX) {
            return; // защита от бесконечной очереди при очень быстрой игре
        }
        sfxQueue.addLast(path);
        pumpSfx();
    }

    /** Запускает следующий звук из очереди, если сейчас ничего не играет. */
    private void pumpSfx() {
        if (sfxPlayer != null) return;
        final String next = sfxQueue.pollFirst();
        if (next == null) return;

        MediaPlayer mp = null;
        try {
            AssetFileDescriptor afd = getAssets().openFd(next);
            mp = new MediaPlayer();
            mp.setAudioAttributes(gameAttrs());
            mp.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
            mp.setVolume(1f, 1f);
            final MediaPlayer player = mp;
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override
                public void onCompletion(MediaPlayer m) {
                    onSfxFinished(player, next);
                }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer m, int what, int extra) {
                    onSfxFinished(player, next);
                    return true;
                }
            });
            mp.prepare();
            mp.start();
            sfxPlayer = mp;
        } catch (Exception e) {
            if (mp != null) {
                try {
                    mp.release();
                } catch (Exception ignored) {
                }
            }
            onSfxFailed(next);
        }
    }

    private void onSfxFinished(MediaPlayer mp, String path) {
        if (sfxPlayer != mp) return; // уже обработан (error + completion) или сброшен
        sfxPlayer = null;
        try {
            mp.release();
        } catch (Exception ignored) {
        }
        if (SFX_MATE.equals(path)) {
            // Звук мата (1:46–1:51) доиграл до конца — запускаем полноэкранное видео
            launchVideo();
        }
        pumpSfx();
    }

    private void onSfxFailed(String path) {
        if (SFX_MATE.equals(path)) {
            // Звук мата не смог загрузиться — всё равно запускаем видео
            launchVideo();
        }
        pumpSfx();
    }

    private void releaseSfx() {
        sfxQueue.clear();
        if (sfxPlayer != null) {
            try {
                sfxPlayer.stop();
            } catch (Exception ignored) {
            }
            try {
                sfxPlayer.release();
            } catch (Exception ignored) {
            }
            sfxPlayer = null;
        }
    }

    private void startMateSequence() {
        mateSequence = true;
        videoLaunched = false;
        handler.removeCallbacks(botTask);
        // Звук мата 1:46–1:51 встаёт в очередь: если ещё звучит предыдущий ход,
        // он доиграет, затем прозвучит мат, и только потом откроется видео.
        enqueueSfx(SFX_MATE);
        // Страховка: если звук по какой-то причине не дошёл до конца
        handler.postDelayed(mateFallback, 45000);
    }

    private void launchVideo() {
        if (videoLaunched) return;
        videoLaunched = true;
        handler.removeCallbacks(mateFallback);
        handler.removeCallbacks(botTask);
        Intent i = new Intent(this, VideoActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION);
        startActivity(i);
    }

    @Override
    protected void onDestroy() {
        if (genghisScenario != null) genghisScenario.stop();
        handler.removeCallbacksAndMessages(null);
        releaseSfx();
        super.onDestroy();
    }
}
