package ru.cy03.test;

import java.util.Locale;
import java.util.regex.Pattern;

/** Decides from the words of a question whether the camera is needed. */
final class PhotoIntent {
    private static final Pattern NO = Pattern.compile(
            "(?<![а-я])(не (надо )?(фотографируй|снимай|смотри)|без фото)");
    private static final Pattern YES = Pattern.compile("(?<![а-я])("
            + "посмотри(те)?|взгляни(те)?|глянь(те)?"
            + "|с?фотографируй(те)?|сфоткай"
            + "|(сделай|сними)(те)? (мне )?(фото|снимок|фотку|фотографию)"
            + "|что (у меня )?(на столе|передо? мной|в руке|в руках)"
            + "|что (сейчас )?(я )?(вижу|видишь)|что ты видишь"
            + "|прочитай(те)? (это|что (тут|здесь) написано)|что (тут|здесь) написано"
            + ")(?![а-я])|^что это( такое)?[?.! ]*$");

    static boolean wants(String text) {
        String t = text.toLowerCase(Locale.ROOT).replace('ё', 'е').replace(",", "").trim();
        return !NO.matcher(t).find() && YES.matcher(t).find();
    }
}
