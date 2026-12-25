package ru.cy03.test;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** "Запиши в заметки…", "поставь таймер…", "поставь будильник…" — recognised without the AI. */
final class Commands {
    static final int NOTE = 1, TIMER = 2, ALARM = 3;

    static final class Command {
        final int kind;
        /** Text of a note. */
        final String text;
        /** Timer length in seconds; -1 if not understood. */
        final long seconds;
        /** Alarm time; -1 if not understood. */
        final int hour, minute;

        Command(int kind, String text, long seconds, int hour, int minute) {
            this.kind = kind;
            this.text = text;
            this.seconds = seconds;
            this.hour = hour;
            this.minute = minute;
        }
    }

    private static final Pattern NOTE_WORDS = Pattern.compile("(?iu)(?<![а-яё])"
            + "(?:(?:за|до)?пиши(?:те)?|добавь(?:те)?|сохрани(?:те)?|сделай(?:те)?|создай(?:те)?)"
            + "[\\s,]+(?:мне[\\s,]+)?(?:(?:в[\\s]+)?(?:мои[\\s]+)?заметк(?:и|у|ах)|заметку)[\\s,:.\\-—]*");
    private static final String VERB = "(?<![а-я])(?:постав\\p{L}*|заведи(?:те)?|включи(?:те)?|засеки(?:те)?"
            + "|установи(?:те)?|запусти(?:те)?)[ ]+(?:мне )?";
    private static final Pattern TIMER_WORDS = Pattern.compile(VERB + "таймер");
    private static final Pattern ALARM_WORDS = Pattern.compile(VERB + "будильник|(?<![а-я])разбуди(?:те)?(?: меня)?");

    private static final String[] UNITS = {"ноль", "один", "два", "три", "четыре", "пять", "шесть",
            "семь", "восемь", "девять", "десять", "одиннадцать", "двенадцать", "тринадцать",
            "четырнадцать", "пятнадцать", "шестнадцать", "семнадцать", "восемнадцать", "девятнадцать"};
    private static final String[] TENS = {"двадцать", "тридцать", "сорок", "пятьдесят"};

    static Command parse(String said) {
        Matcher note = NOTE_WORDS.matcher(said);
        if (note.find()) return new Command(NOTE, said.substring(note.end()).trim(), -1, -1, -1);
        String t = said.toLowerCase(Locale.ROOT).replace('ё', 'е').replace(",", " ").replaceAll("\\s+", " ").trim();
        Matcher timer = TIMER_WORDS.matcher(t);
        if (timer.find()) {
            return new Command(TIMER, "", duration(digits(t.substring(timer.end()))), -1, -1);
        }
        Matcher alarm = ALARM_WORDS.matcher(t);
        if (alarm.find()) {
            String rest = digits(t.substring(alarm.end()));
            if (rest.contains("через")) return new Command(TIMER, "", duration(rest), -1, -1);
            return clock(rest);
        }
        return null;
    }

    /** Replaces number words with digits: "двадцать пять минут" becomes "25 минут". */
    private static String digits(String t) {
        t = t.replace("полчаса", "30 минут").replace("пол часа", "30 минут")
                .replace("полтора часа", "90 минут").replace("полторы минуты", "90 секунд")
                .replaceAll("(?<![а-я])(одну|одна)(?![а-я])", "1").replaceAll("(?<![а-я])две(?![а-я])", "2");
        for (int i = TENS.length - 1; i >= 0; i--) {
            for (int u = 9; u >= 1; u--) t = word(t, TENS[i] + " " + UNITS[u], (i + 2) * 10 + u);
            t = word(t, TENS[i], (i + 2) * 10);
        }
        for (int i = UNITS.length - 1; i >= 0; i--) t = word(t, UNITS[i], i);
        return t;
    }

    private static String word(String t, String word, int value) {
        return t.replaceAll("(?<![а-я])" + word + "(?![а-я])", String.valueOf(value));
    }

    private static long duration(String t) {
        long total = 0;
        Matcher m = Pattern.compile("(?:(\\d{1,4}) ?)?(?<![а-я])(час|минут|мин|секунд|сек)").matcher(t);
        while (m.find()) {
            long n = m.group(1) == null ? 1 : Long.parseLong(m.group(1));
            String unit = m.group(2);
            total += unit.startsWith("час") ? n * 3600 : unit.startsWith("мин") ? n * 60 : n;
        }
        return total > 0 && total <= 24 * 3600 ? total : -1;
    }

    private static Command clock(String t) {
        Matcher m = Pattern.compile("(?<!\\d)(\\d{1,2})(?:(?: ?[:.\\-] ?| час(?:а|ов)? | )(\\d{1,2}))?(?!\\d)").matcher(t);
        if (!m.find()) return new Command(ALARM, "", -1, -1, -1);
        int hour = Integer.parseInt(m.group(1));
        int minute = m.group(2) == null ? 0 : Integer.parseInt(m.group(2));
        if ((t.contains("вечера") || t.contains(" дня")) && hour < 12) hour += 12;
        if (t.contains("ночи") && hour == 12) hour = 0;
        if (hour == 24) hour = 0;
        if (hour > 23 || minute > 59) return new Command(ALARM, "", -1, -1, -1);
        return new Command(ALARM, "", -1, hour, minute);
    }
}
