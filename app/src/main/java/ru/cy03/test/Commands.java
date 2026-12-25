package ru.cy03.test;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** "Запиши в заметки…", "поставь таймер…", "поставь будильник…" — recognised without the AI. */
final class Commands {
    static final int NOTE = 1, TIMER = 2, ALARM = 3, ASK_TIMER = 4, ASK_ALARM = 5,
            COUNT_NOTES = 6, READ_NOTE = 7, READ_NOTES = 8;
    /** "Последняя заметка". */
    static final int LAST = -2;

    static final class Command {
        final int kind;
        /** Text of a note. */
        final String text;
        /** Timer length in seconds; -1 if not understood. */
        final long seconds;
        /** Alarm time; -1 if not understood. */
        final int hour, minute;
        /** Which note to read, from 1; LAST for the newest. */
        int number;

        Command(int kind, String text, long seconds, int hour, int minute) {
            this.kind = kind;
            this.text = text;
            this.seconds = seconds;
            this.hour = hour;
            this.minute = minute;
        }
    }

    private static final String WRITE = "(?:(?:за|на|до)?пиши(?:те)?|(?:за|на)писать|добав(?:ь|ьте|ить)"
            + "|сохрани(?:те|ть)?|(?:с)?делай(?:те)?|создай(?:те)?|занеси(?:те)?|внеси(?:те)?|закинь(?:те)?"
            + "|черкани(?:те)?|зафиксируй(?:те)?|запомни(?:те)?)";
    private static final String NOTES = "(?:(?:(?:в|во)\\s+)?(?:мои\\s+|мой\\s+)?(?:заметк(?:и|у|ах)|блокнот(?:е)?)"
            + "|(?:новую\\s+)?заметку)";
    private static final Pattern NOTE_WORDS = Pattern.compile("(?iu)(?<![а-яё])(?:"
            + WRITE + "[\\s,]+(?:(?:мне|себе|пожалуйста)[\\s,]+)?" + NOTES
            + "|(?:в\\s+(?:мои\\s+)?(?:заметки|блокнот))[\\s,]+" + WRITE
            + "|^\\W*(?:новая\\s+)?заметка(?=\\s*[:\\-—,]))(?![а-яё])[\\s,:.\\-—]*");
    private static final String VERB = "(?<![а-я])(?:постав\\p{L}*|заведи(?:те)?|завести|включи(?:те)?|засеки(?:те)?"
            + "|установи\\p{L}*|запусти(?:те)?|сделай(?:те)?|создай(?:те)?|добавь(?:те)?|нужен) (?:(?:мне|пожалуйста) )?";
    private static final Pattern TIMER_WORDS = Pattern.compile(VERB + "таймер|^таймер(?= на )"
            + "|(?<![а-я])(?:засеки(?:те)?|отсчитай(?:те)?|напомни(?:те)?(?: мне)?(?= через ))");
    private static final Pattern ALARM_WORDS = Pattern.compile(VERB + "будильник|^будильник(?= на )"
            + "|(?<![а-я])(?:разбуди(?:те)?|подними(?:те)?)(?: меня)?");

    private static final String[] UNITS = {"ноль", "один", "два", "три", "четыре", "пять", "шесть",
            "семь", "восемь", "девять", "десять", "одиннадцать", "двенадцать", "тринадцать",
            "четырнадцать", "пятнадцать", "шестнадцать", "семнадцать", "восемнадцать", "девятнадцать"};
    private static final String[] TENS = {"двадцать", "тридцать", "сорок", "пятьдесят"};

    static Command parse(String said) {
        Matcher note = NOTE_WORDS.matcher(said);
        if (note.find()) return new Command(NOTE, said.substring(note.end()).trim(), -1, -1, -1);
        String t = said.toLowerCase(Locale.ROOT).replace('ё', 'е').replace(",", " ").replaceAll("\\s+", " ").trim();
        t = t.replaceAll("[?!]|\\.$", "").trim();
        // The microphone of the glasses often turns "таймер" into "тамир" or "таймаер".
        t = t.replaceAll("(?<![а-я])та[йи]?ма?[еэи]р(?=(?:а|у|ом|е|ы)?(?![а-я]))", "таймер");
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
        return question(digits(t));
    }

    private static boolean has(String t, String regex) {
        return Pattern.compile("(?<![а-я])(?:" + regex + ")").matcher(t).find();
    }

    private static Command simple(int kind, int number) {
        Command c = new Command(kind, "", -1, -1, -1);
        c.number = number;
        return c;
    }

    private static final String[] ORDINALS = {"перв", "втор", "трет", "четверт", "пят", "шест", "седьм",
            "восьм", "девят", "десят"};

    /** Questions about what is already set or written down. */
    private static Command question(String t) {
        if (has(t, "на столе|передо? мной|в рук")) return null; // about a real object: the camera
        String ask = "сколько|когда|во сколько|на сколько|какой|какое|какая|какие|что|есть ли|покажи|проверь|напомни|скажи|стоит|осталось|посмотри|глянь|статус";
        if (has(t, "таймер") && has(t, ask)
                || t.matches("(а )?сколько( еще| там)?( времени)?( еще)? осталось( времени)?")) {
            return simple(ASK_TIMER, 0);
        }
        if (has(t, "будильник|разбудишь") && has(t, ask)) return simple(ASK_ALARM, 0);
        if (!has(t, "замет(?:ка|ки|ку|ке|ок|ках)(?![а-я])")) return null;
        if (has(t, "сколько|количество")) return simple(COUNT_NOTES, 0);
        boolean read = has(t, "какая|какую|прочитай|прочти|зачитай|озвучь|покажи|напомни|скажи|что|открой|назови");
        if (has(t, "последн(?:яя|юю|ей) замет")) return simple(READ_NOTE, LAST);
        for (int i = 0; i < ORDINALS.length; i++) {
            if (has(t, ORDINALS[i] + "(?:ая|ую|ья|ью|ой|ей) замет")) return simple(READ_NOTE, i + 1);
        }
        Matcher n = Pattern.compile("замет\\p{L}* (?:номер |под номером )?(\\d{1,3})|(\\d{1,3})(?:-?[яю]я?)? замет").matcher(t);
        if (n.find() && (read || t.startsWith("замет"))) {
            return simple(READ_NOTE, Integer.parseInt(n.group(1) != null ? n.group(1) : n.group(2)));
        }
        if (has(t, "(?:какие|прочитай|прочти|зачитай|озвучь|покажи|перечисли|открой|назови)(?: мне)?(?: все)?(?: мои| у меня)?(?: все)? замет")
                || has(t, "(?:что|чего)(?: там| у меня)* в(?: моих)? заметках|мои заметки$")) {
            return simple(READ_NOTES, 0);
        }
        return null;
    }

    /** Replaces number words with digits: "двадцать пять минут" becomes "25 минут". */
    private static String digits(String t) {
        String[] hours = {"первого", "второго", "третьего", "четвертого", "пятого", "шестого", "седьмого",
                "восьмого", "девятого", "десятого", "одиннадцатого", "двенадцатого"};
        for (int i = 0; i < hours.length; i++) {
            t = t.replaceAll("(?<![а-я])(?:пол ?|половин[а-я] )" + hours[i], (i == 0 ? 12 : i) + ":30");
        }
        t = t.replace("полдень", "12:00").replace("полночь", "0:00");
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
