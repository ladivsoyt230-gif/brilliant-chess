package com.brilliantchess.app;

import java.util.ArrayList;
import java.util.List;

/**
 * Полный движок правил шахмат без внешних зависимостей.
 * Квадраты: 0 = a1, 7 = h1, 56 = a8, 63 = h8.
 * Фигура = тип (1..6) | цвет (WHITE=8, BLACK=16).
 */
public final class Chess {
    public static final int WHITE = 8, BLACK = 16;
    public static final int PAWN = 1, KNIGHT = 2, BISHOP = 3, ROOK = 4, QUEEN = 5, KING = 6;

    public static final int F_CAPTURE = 1, F_EP = 2, F_CASTLE_K = 4, F_CASTLE_Q = 8, F_DOUBLE = 16;

    public final int[] board = new int[64];
    public int side = WHITE;
    public int castling = 15; // 1: K белые, 2: Q белые, 4: K чёрные, 8: Q чёрные
    public int ep = -1;       // поле для взятия на проходе
    public int halfmove = 0, fullmove = 1;

    private static final class Undo {
        int move, captured, castling, ep, halfmove, fullmove;
    }

    private final ArrayList<Undo> history = new ArrayList<>();

    public Chess() {
        reset();
    }

    public void reset() {
        java.util.Arrays.fill(board, 0);
        int[] back = {ROOK, KNIGHT, BISHOP, QUEEN, KING, BISHOP, KNIGHT, ROOK};
        for (int f = 0; f < 8; f++) {
            board[f] = back[f] | WHITE;
            board[8 + f] = PAWN | WHITE;
            board[48 + f] = PAWN | BLACK;
            board[56 + f] = back[f] | BLACK;
        }
        side = WHITE;
        castling = 15;
        ep = -1;
        halfmove = 0;
        fullmove = 1;
        history.clear();
    }

    public static int typeOf(int p) {
        return p & 7;
    }

    public static int colorOf(int p) {
        return p & 24;
    }

    public static int opponent(int color) {
        return 24 - color;
    }

    public static int encode(int from, int to, int promo, int flags) {
        return from | (to << 6) | (promo << 12) | (flags << 15);
    }

    public static int from(int m) {
        return m & 63;
    }

    public static int to(int m) {
        return (m >>> 6) & 63;
    }

    public static int promo(int m) {
        return (m >>> 12) & 7;
    }

    public static int flags(int m) {
        return (m >>> 15) & 31;
    }

    public static String squareName(int sq) {
        return "" + (char) ('a' + (sq & 7)) + (char) ('1' + (sq >> 3));
    }

    public int kingSquare(int color) {
        for (int i = 0; i < 64; i++) {
            if (board[i] == (KING | color)) return i;
        }
        return -1;
    }

    public boolean inCheck(int color) {
        int k = kingSquare(color);
        return k >= 0 && isSquareAttacked(k, opponent(color));
    }

    /** Атаковано ли поле sq стороной by. */
    public boolean isSquareAttacked(int sq, int by) {
        int f = sq & 7, r = sq >> 3;

        // Пешки
        if (by == WHITE) {
            if (r > 0) {
                if (f > 0 && board[sq - 9] == (PAWN | WHITE)) return true;
                if (f < 7 && board[sq - 7] == (PAWN | WHITE)) return true;
            }
        } else {
            if (r < 7) {
                if (f > 0 && board[sq + 7] == (PAWN | BLACK)) return true;
                if (f < 7 && board[sq + 9] == (PAWN | BLACK)) return true;
            }
        }

        // Кони
        final int[] kdf = {1, 2, 2, 1, 2, -1, 1, -2, -1, -2, -2, -1, -2, 1, -1, 2};
        for (int i = 0; i < 16; i += 2) {
            int nf = f + kdf[i], nr = r + kdf[i + 1];
            if (nf >= 0 && nf < 8 && nr >= 0 && nr < 8 && board[nr * 8 + nf] == (KNIGHT | by)) return true;
        }

        // Король
        final int[] kf = {1, 1, 0, -1, -1, -1, 0, 1};
        final int[] kr = {0, 1, 1, 1, 0, -1, -1, -1};
        for (int i = 0; i < 8; i++) {
            int nf = f + kf[i], nr = r + kr[i];
            if (nf >= 0 && nf < 8 && nr >= 0 && nr < 8 && board[nr * 8 + nf] == (KING | by)) return true;
        }

        // Слоны, ладьи, ферзи
        final int[] df = {1, -1, 1, -1, 1, -1, 0, 0};
        final int[] dr = {1, 1, -1, -1, 0, 0, 1, -1};
        for (int i = 0; i < 8; i++) {
            int nf = f + df[i], nr = r + dr[i];
            while (nf >= 0 && nf < 8 && nr >= 0 && nr < 8) {
                int q = board[nr * 8 + nf];
                if (q != 0) {
                    if ((q & 24) == by) {
                        int t = q & 7;
                        if (t == QUEEN || (i < 4 && t == BISHOP) || (i >= 4 && t == ROOK)) return true;
                    }
                    break;
                }
                nf += df[i];
                nr += dr[i];
            }
        }
        return false;
    }

    private static void addPromotions(List<Integer> out, int from, int to, int flags) {
        out.add(encode(from, to, QUEEN, flags));
        out.add(encode(from, to, ROOK, flags));
        out.add(encode(from, to, BISHOP, flags));
        out.add(encode(from, to, KNIGHT, flags));
    }

    private void generatePseudo(List<Integer> out) {
        int us = side, them = 24 - side;
        for (int sq = 0; sq < 64; sq++) {
            int p = board[sq];
            if ((p & 24) != us) continue;
            int t = p & 7;
            int f = sq & 7, r = sq >> 3;

            switch (t) {
                case PAWN: {
                    int dir = us == WHITE ? 8 : -8;
                    int startRank = us == WHITE ? 1 : 6;
                    int promoRank = us == WHITE ? 7 : 0;
                    int one = sq + dir;
                    if (one >= 0 && one < 64 && board[one] == 0) {
                        if ((one >> 3) == promoRank) {
                            addPromotions(out, sq, one, 0);
                        } else {
                            out.add(encode(sq, one, 0, 0));
                            if (r == startRank) {
                                int two = sq + 2 * dir;
                                if (board[two] == 0) out.add(encode(sq, two, 0, F_DOUBLE));
                            }
                        }
                    }
                    for (int dc = -1; dc <= 1; dc += 2) {
                        int nf = f + dc;
                        if (nf < 0 || nf > 7) continue;
                        int nr = r + (us == WHITE ? 1 : -1);
                        if (nr < 0 || nr > 7) continue;
                        int to = nr * 8 + nf;
                        int q = board[to];
                        if (q != 0 && (q & 24) == them) {
                            if (nr == promoRank) addPromotions(out, sq, to, F_CAPTURE);
                            else out.add(encode(sq, to, 0, F_CAPTURE));
                        } else if (q == 0 && to == ep && ep >= 0) {
                            out.add(encode(sq, to, 0, F_CAPTURE | F_EP));
                        }
                    }
                    break;
                }
                case KNIGHT: {
                    final int[] kdf = {1, 2, 2, 1, 2, -1, 1, -2, -1, -2, -2, -1, -2, 1, -1, 2};
                    for (int i = 0; i < 16; i += 2) {
                        int nf = f + kdf[i], nr = r + kdf[i + 1];
                        if (nf < 0 || nf > 7 || nr < 0 || nr > 7) continue;
                        int to = nr * 8 + nf;
                        int q = board[to];
                        if (q == 0) out.add(encode(sq, to, 0, 0));
                        else if ((q & 24) == them) out.add(encode(sq, to, 0, F_CAPTURE));
                    }
                    break;
                }
                case BISHOP:
                case ROOK:
                case QUEEN: {
                    final int[] df = {1, -1, 1, -1, 1, -1, 0, 0};
                    final int[] dr = {1, 1, -1, -1, 0, 0, 1, -1};
                    int start = t == BISHOP ? 0 : t == ROOK ? 4 : 0;
                    int end = t == BISHOP ? 4 : 8;
                    for (int i = start; i < end; i++) {
                        int nf = f + df[i], nr = r + dr[i];
                        while (nf >= 0 && nf < 8 && nr >= 0 && nr < 8) {
                            int to = nr * 8 + nf;
                            int q = board[to];
                            if (q == 0) {
                                out.add(encode(sq, to, 0, 0));
                            } else {
                                if ((q & 24) == them) out.add(encode(sq, to, 0, F_CAPTURE));
                                break;
                            }
                            nf += df[i];
                            nr += dr[i];
                        }
                    }
                    break;
                }
                case KING: {
                    for (int df = -1; df <= 1; df++) {
                        for (int dr = -1; dr <= 1; dr++) {
                            if (df == 0 && dr == 0) continue;
                            int nf = f + df, nr = r + dr;
                            if (nf < 0 || nf > 7 || nr < 0 || nr > 7) continue;
                            int to = nr * 8 + nf;
                            int q = board[to];
                            if (q == 0) out.add(encode(sq, to, 0, 0));
                            else if ((q & 24) == them) out.add(encode(sq, to, 0, F_CAPTURE));
                        }
                    }
                    if (us == WHITE && sq == 4) {
                        if ((castling & 1) != 0 && board[5] == 0 && board[6] == 0
                                && !isSquareAttacked(4, BLACK) && !isSquareAttacked(5, BLACK) && !isSquareAttacked(6, BLACK)) {
                            out.add(encode(4, 6, 0, F_CASTLE_K));
                        }
                        if ((castling & 2) != 0 && board[1] == 0 && board[2] == 0 && board[3] == 0
                                && !isSquareAttacked(4, BLACK) && !isSquareAttacked(3, BLACK) && !isSquareAttacked(2, BLACK)) {
                            out.add(encode(4, 2, 0, F_CASTLE_Q));
                        }
                    } else if (us == BLACK && sq == 60) {
                        if ((castling & 4) != 0 && board[61] == 0 && board[62] == 0
                                && !isSquareAttacked(60, WHITE) && !isSquareAttacked(61, WHITE) && !isSquareAttacked(62, WHITE)) {
                            out.add(encode(60, 62, 0, F_CASTLE_K));
                        }
                        if ((castling & 8) != 0 && board[57] == 0 && board[58] == 0 && board[59] == 0
                                && !isSquareAttacked(60, WHITE) && !isSquareAttacked(59, WHITE) && !isSquareAttacked(58, WHITE)) {
                            out.add(encode(60, 58, 0, F_CASTLE_Q));
                        }
                    }
                    break;
                }
                default:
                    break;
            }
        }
    }

    /** Все легальные ходы стороны side. */
    public List<Integer> legalMoves() {
        List<Integer> pseudo = new ArrayList<>(48);
        generatePseudo(pseudo);
        List<Integer> legal = new ArrayList<>(pseudo.size());
        for (int i = 0; i < pseudo.size(); i++) {
            int m = pseudo.get(i);
            makeMove(m);
            int us = 24 - side;
            int k = kingSquare(us);
            boolean ok = k >= 0 && !isSquareAttacked(k, side);
            undoMove();
            if (ok) legal.add(m);
        }
        return legal;
    }

    public List<Integer> legalMovesFrom(int sq) {
        List<Integer> all = legalMoves();
        List<Integer> res = new ArrayList<>();
        for (int i = 0; i < all.size(); i++) {
            int m = all.get(i);
            if (from(m) == sq) res.add(m);
        }
        return res;
    }

    public void makeMove(int m) {
        Undo u = new Undo();
        u.move = m;
        u.castling = castling;
        u.ep = ep;
        u.halfmove = halfmove;
        u.fullmove = fullmove;

        int from = from(m), to = to(m), pr = promo(m), fl = flags(m);
        int p = board[from];
        int us = colorOf(p);
        u.captured = board[to];

        board[from] = 0;
        board[to] = p;

        if ((fl & F_EP) != 0) {
            int capSq = to + (us == WHITE ? -8 : 8);
            u.captured = board[capSq];
            board[capSq] = 0;
        }
        if ((fl & F_CASTLE_K) != 0) {
            int rf = us == WHITE ? 7 : 63;
            int rt = us == WHITE ? 5 : 61;
            board[rt] = board[rf];
            board[rf] = 0;
        }
        if ((fl & F_CASTLE_Q) != 0) {
            int rf = us == WHITE ? 0 : 56;
            int rt = us == WHITE ? 3 : 59;
            board[rt] = board[rf];
            board[rf] = 0;
        }
        if (pr != 0) board[to] = pr | us;

        // Права на рокировку
        if (p == (KING | WHITE)) castling &= ~3;
        else if (p == (KING | BLACK)) castling &= ~12;
        if (from == 7 || to == 7) castling &= ~1;
        if (from == 0 || to == 0) castling &= ~2;
        if (from == 63 || to == 63) castling &= ~4;
        if (from == 56 || to == 56) castling &= ~8;

        ep = (fl & F_DOUBLE) != 0 ? from + (us == WHITE ? 8 : -8) : -1;

        if ((p & 7) == PAWN || (fl & F_CAPTURE) != 0) halfmove = 0;
        else halfmove++;
        if (us == BLACK) fullmove++;

        side = 24 - us;
        history.add(u);
    }

    public void undoMove() {
        if (history.isEmpty()) return;
        Undo u = history.remove(history.size() - 1);
        int m = u.move;
        int from = from(m), to = to(m), pr = promo(m), fl = flags(m);
        int us = 24 - side;

        side = us;
        castling = u.castling;
        ep = u.ep;
        halfmove = u.halfmove;
        fullmove = u.fullmove;

        int p = board[to];
        if (pr != 0) p = PAWN | us;
        board[from] = p;
        if ((fl & F_EP) != 0) {
            board[to] = 0;
            board[to + (us == WHITE ? -8 : 8)] = u.captured;
        } else {
            board[to] = u.captured;
        }
        if ((fl & F_CASTLE_K) != 0) {
            int rf = us == WHITE ? 7 : 63;
            int rt = us == WHITE ? 5 : 61;
            board[rf] = board[rt];
            board[rt] = 0;
        }
        if ((fl & F_CASTLE_Q) != 0) {
            int rf = us == WHITE ? 0 : 56;
            int rt = us == WHITE ? 3 : 59;
            board[rf] = board[rt];
            board[rt] = 0;
        }
    }

    /** Шахматная нотация хода (SAN) для текущей позиции (ход ещё не сделан). */
    public String moveToSan(int move) {
        int from = from(move), to = to(move), pr = promo(move), fl = flags(move);
        int p = board[from];
        int t = p & 7;
        boolean capture = (fl & F_CAPTURE) != 0;
        StringBuilder sb = new StringBuilder();

        if ((fl & F_CASTLE_K) != 0) {
            sb.append("O-O");
        } else if ((fl & F_CASTLE_Q) != 0) {
            sb.append("O-O-O");
        } else if (t != PAWN) {
            sb.append("NBRQK".charAt(t - 2));
            boolean sameFile = false, sameRank = false, ambiguous = false;
            List<Integer> all = legalMoves();
            for (int i = 0; i < all.size(); i++) {
                int m = all.get(i);
                if (m == move || to(m) != to) continue;
                int f2 = from(m);
                int q = board[f2];
                if ((q & 7) != t || (q & 24) != (p & 24)) continue;
                ambiguous = true;
                if ((f2 & 7) == (from & 7)) sameFile = true;
                if ((f2 >> 3) == (from >> 3)) sameRank = true;
            }
            if (ambiguous) {
                if (!sameFile) sb.append((char) ('a' + (from & 7)));
                else if (!sameRank) sb.append((char) ('1' + (from >> 3)));
                else sb.append(squareName(from));
            }
            if (capture) sb.append('x');
            sb.append(squareName(to));
        } else {
            if (capture) sb.append((char) ('a' + (from & 7))).append('x');
            sb.append(squareName(to));
            if (pr != 0) sb.append('=').append("NBRQK".charAt(pr - 2));
        }

        makeMove(move);
        int opp = side;
        List<Integer> replies = legalMoves();
        if (inCheck(opp)) sb.append(replies.isEmpty() ? '#' : '+');
        undoMove();
        return sb.toString();
    }
}
