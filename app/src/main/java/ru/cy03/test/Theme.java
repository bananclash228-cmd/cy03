package ru.cy03.test;

/** The main colour chosen in the settings and the shades made from it. */
final class Theme {
    static final String[] NAMES = {"Бирюзовый", "Белый", "Голубой", "Бордовый", "Жёлтый", "Оранжевый", "Зелёный"};
    static final int[] COLORS = {0xFF05FFEC, 0xFFFFFFFF, 0xFF5AC8FA, 0xFFA8234A, 0xFFFFD60A, 0xFFFF9500, 0xFF34C759};

    static int accent = COLORS[0];

    /** Text and icons drawn on top of the main colour. */
    static int onAccent() {
        int light = ((accent >> 16 & 255) * 299 + (accent >> 8 & 255) * 587 + (accent & 255) * 114) / 1000;
        return light > 120 ? 0xFF061211 : 0xFFFFFFFF;
    }

    static int alpha(int alpha) {
        return accent & 0x00FFFFFF | alpha << 24;
    }

    /** The colour mixed into another one: 0 gives the base, 1 the main colour. */
    static int mix(int base, float part) {
        int r = 0xFF000000;
        for (int shift = 0; shift < 24; shift += 8) {
            int a = base >> shift & 255, b = accent >> shift & 255;
            r |= (int) (a + (b - a) * part) << shift;
        }
        return r;
    }
}
