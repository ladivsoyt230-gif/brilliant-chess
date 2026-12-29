package com.brilliantchess.app;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Локальный самотест движка и бота (не входит в APK). */
public final class SelfTest {
    static long perft(Chess c, int d) {
        List<Integer> ms = c.legalMoves();
        if (d <= 1) return ms.size();
        long n = 0;
        for (int m : ms) {
            c.makeMove(m);
            n += perft(c, d - 1);
            c.undoMove();
        }
        return n;
    }

    static final int[] VAL = {0, 100, 320, 330, 500, 900, 0};

    static long evalWhite(Chess c) {
        long s = 0;
        for (int i = 0; i < 64; i++) {
            int p = c.board[i];
            if (p == 0) continue;
            if ((p & 24) == Chess.WHITE) s += VAL[p & 7];
            else s -= VAL[p & 7];
        }
        return s;
    }

    public static void main(String[] args) {
        Chess c = new Chess();
        System.out.println("perft(1)=" + perft(c, 1) + " (exp 20)");
        System.out.println("perft(2)=" + perft(c, 2) + " (exp 400)");
        System.out.println("perft(3)=" + perft(c, 3) + " (exp 8902)");
        System.out.println("perft(4)=" + perft(c, 4) + " (exp 197281)");

        // проверка нотации
        int e4 = 0;
        for (int m : c.legalMoves()) if (Chess.from(m) == 12 && Chess.to(m) == 28) e4 = m;
        System.out.println("SAN e4: " + c.moveToSan(e4));

        int games = 60;
        int whiteWins = 0, botWins = 0, draws = 0, notFinished = 0;
        long totalPlies = 0; int minMate = 999;
        Random rnd = new Random(1);
        for (int g = 0; g < games; g++) {
            Chess game = new Chess();
            Bot bot = new Bot(1000 + g);
            String result = "?";
            int ply = 0;
            for (; ply < 120; ply++) {
                if (game.side == Chess.WHITE) {
                    List<Integer> ms = game.legalMoves();
                    if (ms.isEmpty()) { result = game.inCheck(Chess.WHITE) ? "bot-mate" : "draw"; break; }
                    // Игрок: мат в 1, иначе макс. оценка + бонус за шах
                    int best = 0; long bestVal = Long.MIN_VALUE;
                    List<Integer> bestList = new ArrayList<>();
                    for (int m : ms) {
                        game.makeMove(m);
                        List<Integer> rep = game.legalMoves();
                        long v;
                        if (rep.isEmpty() && game.inCheck(Chess.BLACK)) v = 10_000_000L;
                        else v = evalWhite(game) + (game.inCheck(Chess.BLACK) ? 15 : 0) + rnd.nextInt(30);
                        game.undoMove();
                        if (v > bestVal) { bestVal = v; bestList.clear(); bestList.add(m); }
                        else if (v == bestVal) bestList.add(m);
                    }
                    best = bestList.get(rnd.nextInt(bestList.size()));
                    game.makeMove(best);
                } else {
                    List<Integer> ms = game.legalMoves();
                    if (ms.isEmpty()) { result = game.inCheck(Chess.BLACK) ? "white-mate" : "draw"; break; }
                    int m = bot.chooseMove(game);
                    if (m == 0) { result = "bot-nomove"; break; }
                    game.makeMove(m);
                }
            }
            totalPlies += ply;
            if (result.equals("white-mate")) { whiteWins++; if (ply < minMate) minMate = ply; }
            else if (result.equals("bot-mate")) botWins++;
            else if (result.equals("draw")) draws++;
            else notFinished++;
            if (g < 8) System.out.println("game " + g + ": " + result + " in " + ply + " plies");
        }
        System.out.println("GAMES=" + games + " whiteMate=" + whiteWins + " botMate=" + botWins + " draw=" + draws
                + " unfinished=" + notFinished + " avgPlies=" + (totalPlies / games) + " shortestMate=" + minMate);

        // сквозной сценарий: игрок изображает «детский мат» по возможности
        System.out.println("\nSample game (player: e4, d4, Qh5...; bot answers):");
        Chess s = new Chess(); Bot b = new Bot(42);
        String[] script = {"e2e4", "d2d4", "Qh5", "Bc4", "Qxf7"};
        for (int i = 0; i < 24 && !s.legalMoves().isEmpty(); i++) {
            if (s.side == Chess.WHITE) {
                int chosen = 0; List<Integer> ms = s.legalMoves();
                // мат в 1 — сразу
                for (int m : ms) {
                    s.makeMove(m);
                    boolean mate = s.legalMoves().isEmpty() && s.inCheck(Chess.BLACK);
                    s.undoMove();
                    if (mate) { chosen = m; break; }
                }
                if (chosen == 0) {
                    for (String sc : script) {
                        for (int m : ms) {
                            if (sc.length() == 4) {
                                int f = (sc.charAt(0) - 'a') + (sc.charAt(1) - '1') * 8;
                                int t = (sc.charAt(2) - 'a') + (sc.charAt(3) - '1') * 8;
                                if (Chess.from(m) == f && Chess.to(m) == t) { chosen = m; break; }
                            } else {
                                int p = s.board[Chess.from(m)];
                                int t = sc.equals("Qh5") ? 39 : 34; // h5 / f7
                                if ((p & 7) == Chess.QUEEN && Chess.to(m) == t) { chosen = m; break; }
                                if ((p & 7) == Chess.BISHOP && sc.equals("Bc4") && Chess.to(m) == 26) { chosen = m; break; }
                            }
                        }
                        if (chosen != 0) break;
                    }
                }
                if (chosen == 0) chosen = ms.get(0);
                System.out.print(s.moveToSan(chosen) + " ");
                s.makeMove(chosen);
            } else {
                int m = b.chooseMove(s);
                System.out.print(s.moveToSan(m) + " ");
                s.makeMove(m);
            }
        }
        System.out.println("\nfinal: mate=" + (s.legalMoves().isEmpty() && s.inCheck(s.side)) + " sideToMove=" + s.side + " inCheck=" + s.inCheck(s.side));
    }
}
