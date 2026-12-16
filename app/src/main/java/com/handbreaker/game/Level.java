package com.handbreaker.game;

/** One level exactly as on its PDF page. Cell values: 0 empty, 1-4 hits left, STEEL unbreakable. */
public final class Level {
    public static final int ROWS = 11, COLS = 7, STEEL = 9;
    public final int number, yOffset;
    public final int[][] cells = new int[ROWS][COLS];
    public final boolean[][] capsule = new boolean[ROWS][COLS];
    public int capsuleCount;

    public Level(int number, int yOffset, String[] grid, int[][] capsules) {
        this.number = number;
        this.yOffset = yOffset;
        for (int r = 0; r < ROWS; r++)
            for (int c = 0; c < COLS; c++) {
                char ch = grid[r].charAt(c);
                cells[r][c] = ch == '.' ? 0 : ch == 'S' ? STEEL : ch - '0';
            }
        for (int[] rc : capsules) capsule[rc[0]][rc[1]] = true;
        capsuleCount = capsules.length;
    }
}
