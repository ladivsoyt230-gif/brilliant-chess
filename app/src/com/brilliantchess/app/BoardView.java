package com.brilliantchess.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

import java.io.InputStream;
import java.util.HashSet;
import java.util.List;

/**
 * Доска: рисует клетки, фигуры (юникод-глифы), подсветку, точки допустимых ходов
 * и иконки Brilliant / Blunder в левом верхнем углу клетки, куда сходила фигура.
 */
public class BoardView extends View {

    public interface Listener {
        void onSquareTap(int sq);
    }

    private static final int COL_LIGHT = 0xFFEFD9B4;
    private static final int COL_DARK = 0xFFB07D4F;
    private static final int COL_SELECTED = 0x99FFD54F;
    private static final int COL_LAST = 0x55FFEB3B;
    private static final String[] GLYPH = {"", "\u265F", "\u265E", "\u265D", "\u265C", "\u265B", "\u265A"};

    private Chess chess;
    private Listener listener;

    private int selected = -1;
    private final HashSet<Integer> targets = new HashSet<>();
    private int lastFrom = -1, lastTo = -1;
    private int checkSq = -1;

    private int brilliantSq = -1, blunderSq = -1;
    private long brilliantAt = 0L, blunderAt = 0L;
    private Bitmap brilliantBmp, blunderBmp;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glyphFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glyphStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF iconRect = new RectF();

    // --- сценарный слой «Дебют Чингисхана» ---
    private int flashSq = -1, flashColor = 0;
    private int markSq = -1, markColor = 0;
    private String markText = null;
    private int highlightRank = -1, highlightRankColor = 0; // 0..7 снизу (0 = 1-я горизонталь)
    private int recolorSq = -1;
    private float recolorT = 0f;
    private final java.util.List<Slide> slides = new java.util.ArrayList<>();
    private final Paint markFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint markStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    // Плавное появление фигуры на клетке: sq -> прогресс 0..1
    private final android.util.SparseArray<Float> spawns = new android.util.SparseArray<>();

    /** Летящая фигура сценарной анимации: от fromSq к toSq, t = 0..1. */
    public static final class Slide {
        public final int piece, fromSq, toSq;
        public final float t;

        public Slide(int piece, int fromSq, int toSq, float t) {
            this.piece = piece;
            this.fromSq = fromSq;
            this.toSq = toSq;
            this.t = Math.max(0f, Math.min(1f, t));
        }
    }

    public void clearScenarioLayer() {
        flashSq = -1;
        markSq = -1;
        markText = null;
        highlightRank = -1;
        recolorSq = -1;
        recolorT = 0f;
        slides.clear();
        spawns.clear();
        invalidate();
    }

    /** Прогресс появления фигуры на клетке (0..1): масштаб от 0.25 до 1. */
    public void setSpawn(int sq, float t) {
        spawns.put(sq, Math.max(0f, Math.min(1f, t)));
        invalidate();
    }

    public void clearSpawn(int sq) {
        if (spawns.indexOfKey(sq) >= 0) {
            spawns.remove(sq);
            invalidate();
        }
    }

    public void clearSpawns() {
        if (spawns.size() > 0) {
            spawns.clear();
            invalidate();
        }
    }

    public void setFlash(int sq, int color) {
        flashSq = sq;
        flashColor = color;
        invalidate();
    }

    public void clearFlash() {
        flashSq = -1;
        invalidate();
    }

    public void setMark(int sq, String text, int color) {
        markSq = sq;
        markText = text;
        markColor = color;
        invalidate();
    }

    public void clearMark() {
        markSq = -1;
        markText = null;
        invalidate();
    }

    public void setRankHighlight(int rank0to7, int color) {
        highlightRank = rank0to7;
        highlightRankColor = color;
        invalidate();
    }

    public void clearRankHighlight() {
        highlightRank = -1;
        invalidate();
    }

    public void setRecolor(int sq, float t) {
        recolorSq = sq;
        recolorT = Math.max(0f, Math.min(1f, t));
        invalidate();
    }

    public void clearRecolor() {
        recolorSq = -1;
        recolorT = 0f;
        invalidate();
    }

    public void setSlides(java.util.List<Slide> s) {
        slides.clear();
        if (s != null) slides.addAll(s);
        invalidate();
    }

    public void clearSlides() {
        if (!slides.isEmpty()) {
            slides.clear();
            invalidate();
        }
    }

    private boolean isSlideFrom(int sq) {
        for (int i = 0; i < slides.size(); i++) {
            if (slides.get(i).fromSq == sq) return true;
        }
        return false;
    }

    private static int blendColor(int c1, int c2, float t) {
        int a = (int) (((c1 >>> 24) & 0xff) + ((((c2 >>> 24) & 0xff) - ((c1 >>> 24) & 0xff)) * t));
        int r = (int) (((c1 >>> 16) & 0xff) + ((((c2 >>> 16) & 0xff) - ((c1 >>> 16) & 0xff)) * t));
        int g = (int) (((c1 >>> 8) & 0xff) + ((((c2 >>> 8) & 0xff) - ((c1 >>> 8) & 0xff)) * t));
        int b = (int) ((c1 & 0xff) + (((c2 & 0xff) - (c1 & 0xff)) * t));
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    public BoardView(Context ctx) {
        super(ctx);
        glyphFill.setStyle(Paint.Style.FILL);
        glyphFill.setTextAlign(Paint.Align.CENTER);
        glyphStroke.setStyle(Paint.Style.STROKE);
        glyphStroke.setStrokeJoin(Paint.Join.ROUND);
        glyphStroke.setStrokeCap(Paint.Cap.ROUND);
        glyphStroke.setTextAlign(Paint.Align.CENTER);
        Typeface face = Typeface.create("sans-serif", Typeface.NORMAL);
        glyphFill.setTypeface(face);
        glyphStroke.setTypeface(face);
        Typeface bold = Typeface.create(Typeface.DEFAULT, Typeface.BOLD);
        markFill.setStyle(Paint.Style.FILL);
        markFill.setTextAlign(Paint.Align.RIGHT);
        markFill.setTypeface(bold);
        markStroke.setStyle(Paint.Style.STROKE);
        markStroke.setStrokeJoin(Paint.Join.ROUND);
        markStroke.setTextAlign(Paint.Align.RIGHT);
        markStroke.setTypeface(bold);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeCap(Paint.Cap.ROUND);
        try (InputStream in = ctx.getAssets().open("icons/brilliant.png")) {
            brilliantBmp = BitmapFactory.decodeStream(in);
        } catch (Exception ignored) {
        }
        try (InputStream in = ctx.getAssets().open("icons/blunder.png")) {
            blunderBmp = BitmapFactory.decodeStream(in);
        } catch (Exception ignored) {
        }
    }

    public void setListener(Listener l) {
        listener = l;
    }

    public void setGame(Chess c) {
        chess = c;
    }

    public void setSelection(int sq, List<Integer> dests) {
        selected = sq;
        targets.clear();
        if (dests != null) targets.addAll(dests);
        invalidate();
    }

    public void clearSelection() {
        selected = -1;
        targets.clear();
        invalidate();
    }

    public void setLastMove(int from, int to) {
        lastFrom = from;
        lastTo = to;
        invalidate();
    }

    public void setCheck(int sq) {
        checkSq = sq;
        invalidate();
    }

    public void setBrilliant(int sq) {
        brilliantSq = sq;
        brilliantAt = System.currentTimeMillis();
        invalidate();
    }

    public void clearBrilliant() {
        brilliantSq = -1;
        invalidate();
    }

    public void setBlunder(int sq) {
        blunderSq = sq;
        blunderAt = System.currentTimeMillis();
        invalidate();
    }

    public void clearBlunder() {
        blunderSq = -1;
        invalidate();
    }

    public void clearIcons() {
        brilliantSq = -1;
        blunderSq = -1;
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int mode = MeasureSpec.getMode(heightMeasureSpec);
        int h = MeasureSpec.getSize(heightMeasureSpec);
        int size = (mode == MeasureSpec.EXACTLY || mode == MeasureSpec.AT_MOST) ? Math.min(w, h) : w;
        if (size <= 0) size = w;
        setMeasuredDimension(size, size);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (chess == null) return;
        float s = getWidth() / 8f;
        long now = System.currentTimeMillis();

        // 1. Клетки и подсветка
        for (int row = 0; row < 8; row++) {
            for (int col = 0; col < 8; col++) {
                int sq = (7 - row) * 8 + col;
                float x = col * s, y = row * s;
                fill.setShader(null);
                fill.setColor(((row + col) & 1) == 0 ? COL_LIGHT : COL_DARK);
                canvas.drawRect(x, y, x + s, y + s, fill);
                if (sq == lastFrom || sq == lastTo) {
                    fill.setColor(COL_LAST);
                    canvas.drawRect(x, y, x + s, y + s, fill);
                }
                if (sq == selected) {
                    fill.setColor(COL_SELECTED);
                    canvas.drawRect(x, y, x + s, y + s, fill);
                }
                if (sq == checkSq) {
                    fill.setShader(new RadialGradient(x + s / 2f, y + s / 2f, s * 0.72f,
                            0xCCFF2D2D, 0x00FF2D2D, Shader.TileMode.CLAMP));
                    canvas.drawRect(x, y, x + s, y + s, fill);
                    fill.setShader(null);
                }
            }
        }

        // 1b. Сценарные подсветки: горизонталь, клетка
        if (highlightRank >= 0) {
            float y = (7 - highlightRank) * s;
            fill.setShader(null);
            fill.setColor(highlightRankColor);
            canvas.drawRect(0, y, getWidth(), y + s, fill);
        }
        if (flashSq >= 0) {
            int fc = flashSq & 7, fr = 7 - (flashSq >> 3);
            fill.setShader(null);
            fill.setColor(flashColor);
            canvas.drawRect(fc * s, fr * s, (fc + 1) * s, (fr + 1) * s, fill);
        }

        // 2. Точки/кольца допустимых ходов
        for (Integer t : targets) {
            int col = t & 7, row = 7 - (t >> 3);
            float cx = col * s + s / 2f, cy = row * s + s / 2f;
            boolean occupied = chess.board[t] != 0;
            if (occupied) {
                ring.setColor(0x77000000);
                ring.setStrokeWidth(s * 0.075f);
                canvas.drawCircle(cx, cy, s * 0.43f, ring);
            } else {
                fill.setColor(0x55000000);
                canvas.drawCircle(cx, cy, s * 0.15f, fill);
            }
        }

        // 3. Фигуры (фигуры из летящих слайдов рисуются отдельно в интерполяции)
        for (int sq = 0; sq < 64; sq++) {
            if (isSlideFrom(sq)) continue;
            int p = chess.board[sq];
            if (p == 0) continue;
            int col = sq & 7, row = 7 - (sq >> 3);
            float scale = 1f;
            int spIdx = spawns.indexOfKey(sq);
            if (spIdx >= 0) {
                float t = spawns.valueAt(spIdx);
                // Быстрое упругое появление: 0.25 → 1.0 с лёгким перелётом
                scale = 0.25f + 0.75f * t + 0.14f * (float) Math.sin(Math.PI * t);
            }
            drawPiece(canvas, p, col * s, row * s, s, sq, scale);
        }
        for (int i = 0; i < slides.size(); i++) {
            Slide sl = slides.get(i);
            float fx = (sl.fromSq & 7) * s, fy = (7 - (sl.fromSq >> 3)) * s;
            float tx = (sl.toSq & 7) * s, ty = (7 - (sl.toSq >> 3)) * s;
            drawPiece(canvas, sl.piece, fx + (tx - fx) * sl.t, fy + (ty - fy) * sl.t, s, -1, 1f);
        }

        // 4. Иконки Brilliant (игрок) и Blunder (бот) в левом верхнем углу клетки
        drawBadge(canvas, brilliantBmp, brilliantSq, brilliantAt, s, now);
        drawBadge(canvas, blunderBmp, blunderSq, blunderAt, s, now);

        // 5. Сценарные отметки «??» / «!!»
        if (markSq >= 0 && markText != null) {
            int mc = markSq & 7, mr = 7 - (markSq >> 3);
            float tx = mc * s + s * 0.94f;
            float ty = mr * s + s * 0.46f;
            markFill.setTextSize(s * 0.62f);
            markStroke.setTextSize(s * 0.62f);
            markStroke.setStrokeWidth(s * 0.09f);
            markStroke.setColor(0xDD000000);
            markFill.setColor(markColor);
            canvas.drawText(markText, tx, ty, markStroke);
            canvas.drawText(markText, tx, ty, markFill);
        }
    }

    private void drawPiece(Canvas c, int p, float x, float y, float s, int sq, float scale) {
        int color = p & 24, t = p & 7;
        String g = GLYPH[t];
        float size = s * 0.90f * scale;
        glyphFill.setTextSize(size);
        glyphStroke.setTextSize(size);
        Paint.FontMetrics fm = glyphFill.getFontMetrics();
        float cx = x + s / 2f;
        float cy = y + s / 2f - (fm.ascent + fm.descent) / 2f;
        boolean white = color == Chess.WHITE;

        int strokeColor = white ? 0xFF2B2B2B : 0xFFF3E7C9;
        int fillColor = white ? 0xFFFCFCFC : 0xFF1A1A1A;
        if (sq >= 0 && sq == recolorSq) {
            // Плавная перекраска белого короля в чёрного
            fillColor = blendColor(0xFFFCFCFC, 0xFF1A1A1A, recolorT);
            strokeColor = blendColor(0xFF2B2B2B, 0xFFF3E7C9, recolorT);
        }

        glyphStroke.setStrokeWidth(s * scale * (white ? 0.05f : 0.04f));
        glyphStroke.setColor(strokeColor);
        c.drawText(g, cx, cy, glyphStroke);
        glyphFill.setColor(fillColor);
        c.drawText(g, cx, cy, glyphFill);
    }

    private void drawBadge(Canvas c, Bitmap bmp, int sq, long at, float s, long now) {
        if (sq < 0 || bmp == null) return;
        int col = sq & 7, row = 7 - (sq >> 3);
        float fx = col * s, fy = row * s;

        // Анимация «выскакивания» за 320 мс
        float t = Math.min(1f, Math.max(0f, (now - at) / 320f));
        float scale;
        if (now < at) scale = 1f;
        else if (t < 0.6f) scale = 0.35f + (1.25f - 0.35f) * (t / 0.6f);
        else scale = 1.25f - 0.25f * ((t - 0.6f) / 0.4f);

        float full = s * 0.48f;
        float w = full * scale;
        float cx = fx + s * 0.02f + full / 2f;
        float cy = fy + s * 0.02f + full / 2f;
        iconRect.set(cx - w / 2f, cy - w / 2f, cx + w / 2f, cy + w / 2f);
        c.drawBitmap(bmp, null, iconRect, bmpPaint);

        if (t < 1f) postInvalidateDelayed(16);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            float s = getWidth() / 8f;
            if (s > 0) {
                int col = (int) (e.getX() / s);
                int row = (int) (e.getY() / s);
                if (col >= 0 && col < 8 && row >= 0 && row < 8) {
                    int sq = (7 - row) * 8 + col;
                    if (listener != null) listener.onSquareTap(sq);
                }
            }
            return true;
        }
        return super.onTouchEvent(e);
    }
}
