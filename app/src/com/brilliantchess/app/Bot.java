package com.brilliantchess.app;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

/**
 * Бот «Stockfish уровня 1» с принудительным поддавком.
 *
 * Вместо сильнейшего хода бот всегда ищет ХУДШИЙ для себя ход:
 *  - отдаёт свои фигуры (двухслойный поиск видит лучший ответ игрока);
 *  - не берёт фигуры игрока, не ставит мат и не делает пат;
 *  - специально двигает пешки прикрытия короля (f7/g7/h7/e7), открывая диагонали,
 *    чтобы прошёл даже «детский мат»;
 *  - изредка (малый шанс) выбирает второй/третий по «плохости» ход для разнообразия.
 *
 * Любой ход бота в интерфейсе всегда помечается иконкой Blunder.
 */
public final class Bot {
    private static final int[] VALUE = {0, 100, 320, 330, 500, 900, 0};
    private static final long MATE_FOR_PLAYER = 1_000_000L;
    private static final long BOT_MATES = -100_000_000L;
    private static final long STALEMATE = -50_000_000L;

    private final Random rnd;

    public Bot() {
        this(new Random().nextLong());
    }

    public Bot(long seed) {
        this.rnd = new Random(seed);
    }

    /** Выбирает ход за сторону chess.side. Возвращает закодированный ход или 0. */
    public int chooseMove(Chess c) {
        List<Integer> moves = c.legalMoves();
        if (moves.isEmpty()) return 0;
        if (moves.size() == 1) return moves.get(0);

        int us = c.side;          // бот (чёрные)
        int them = 24 - us;       // игрок (белые)

        List<long[]> scored = new ArrayList<>(moves.size());

        for (int i = 0; i < moves.size(); i++) {
            int m = moves.get(i);
            int piece = c.board[Chess.from(m)];
            int captured = c.board[Chess.to(m)];
            int fl = Chess.flags(m);

            long score;
            boolean givesCheck;

            c.makeMove(m);
            givesCheck = c.inCheck(them);
            List<Integer> replies = c.legalMoves();
            if (replies.isEmpty()) {
                score = c.inCheck(them) ? BOT_MATES : STALEMATE;
            } else {
                long base = evaluate(c, them); // оценка с точки зрения игрока
                long bestReply = -MATE_FOR_PLAYER;
                for (int j = 0; j < replies.size(); j++) {
                    int r = replies.get(j);
                    c.makeMove(r);
                    long v;
                    List<Integer> after = c.legalMoves();
                    if (after.isEmpty()) {
                        if (c.inCheck(c.side)) v = MATE_FOR_PLAYER;          // игрок поставил мат
                        else v = -STALEMATE / 10;                             // пат — не победа игрока
                    } else {
                        v = evaluate(c, them);
                    }
                    c.undoMove();
                    if (v > bestReply) bestReply = v;
                }
                score = (bestReply * 3 + base) / 4;
            }
            c.undoMove();

            // --- Эвристики поддавка: чем больше помогает игроку, тем лучше ---
            if ((fl & Chess.F_CAPTURE) != 0 && captured != 0) {
                // бот не хочет забирать фигуры игрока
                score -= (long) VALUE[Chess.typeOf(captured)] * 2L;
            }
            if (givesCheck) {
                // шахи — это агрессия, боту они не нужны
                score -= 30;
            }
            int t = Chess.typeOf(piece);
            int from = Chess.from(m);
            if (t == Chess.PAWN && us == Chess.BLACK) {
                // ослабление пешечного прикрытия короля — «зевок» на детский мат
                if (from == 53) score += 55;      // f7
                else if (from == 54) score += 55; // g7
                else if (from == 55) score += 40; // h7
                else if (from == 52) score += 35; // e7
                else if (from == 51) score += 12; // d7
            }
            if (t == Chess.KING && c.fullmove <= 15) {
                score += 25; // ранний выход короля
            }
            if (t == Chess.QUEEN && c.fullmove <= 6) {
                score += 15; // ранний выгул ферзя
            }
            // Небольшой шум, чтобы партии не были одинаковыми
            score += rnd.nextInt(41) - 20;

            scored.add(new long[]{m, score});
        }

        Collections.sort(scored, new Comparator<long[]>() {
            @Override
            public int compare(long[] a, long[] b) {
                return Long.compare(b[1], a[1]);
            }
        });

        int n = scored.size();
        int idx = 0;

        if (scored.get(0)[1] >= 700_000L) {
            // Есть мат в 1 в пользу игрока — почти всегда даём его поставить
            double r = rnd.nextDouble();
            if (r < 0.95) idx = 0;
            else if (r < 0.99) idx = Math.min(1, n - 1);
            else idx = Math.min(2, n - 1);
        } else {
            // Обычно берём самый «плохой» ход, иногда второй-третий
            double r = rnd.nextDouble();
            if (r < 0.72) idx = 0;
            else if (r < 0.90) idx = Math.min(1, n - 1);
            else if (r < 0.97) idx = Math.min(2, n - 1);
            else idx = Math.min(3, n - 1);
        }
        return (int) scored.get(idx)[0];
    }

    /** Оценка позиции с точки зрения игрока (player): чем больше, тем лучше игроку. */
    private static long evaluate(Chess c, int player) {
        long s = 0;
        for (int i = 0; i < 64; i++) {
            int p = c.board[i];
            if (p == 0) continue;
            int v = VALUE[p & 7];
            if ((p & 24) == player) s += v;
            else s -= v;
        }
        int bot = 24 - player;
        // Открытые линии к королю бота: нет пешек f/g/h на своих местах
        int base = bot == Chess.BLACK ? 48 : 8;
        for (int f = 5; f <= 7; f++) {
            if (c.board[base + f] != (Chess.PAWN | bot)) s += 30;
        }
        // Открытая линия e
        if (bot == Chess.BLACK) {
            if (c.board[60] == 0 && c.board[52] == 0) s += 20;
        } else {
            if (c.board[4] == 0 && c.board[12] == 0) s += 20;
        }
        return s;
    }
}
