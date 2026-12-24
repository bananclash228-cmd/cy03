package ru.cy03.test;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** What the assistant remembers. Stored only on the phone. */
final class Memory {
    static final class Turn {
        final String question, answer;
        Turn(String question, String answer) {
            this.question = question;
            this.answer = answer;
        }
    }

    private final SharedPreferences prefs;
    final List<String> facts = new ArrayList<>();
    final List<Turn> turns = new ArrayList<>();

    Memory(SharedPreferences prefs) {
        this.prefs = prefs;
        try {
            JSONArray f = new JSONArray(prefs.getString("facts", "[]"));
            for (int i = 0; i < f.length(); i++) facts.add(f.getString(i));
            JSONArray t = new JSONArray(prefs.getString("turns", "[]"));
            for (int i = 0; i < t.length(); i++) {
                JSONObject o = t.getJSONObject(i);
                turns.add(new Turn(o.getString("q"), o.getString("a")));
            }
        } catch (JSONException ignored) {
        }
    }

    void addFact(String fact) {
        facts.add(cut(fact, 200));
        while (facts.size() > 30) facts.remove(0);
        save();
    }

    void addTurn(String question, String answer) {
        turns.add(new Turn(question, answer));
        while (turns.size() > 20) turns.remove(0);
        save();
    }

    void save() {
        JSONArray f = new JSONArray();
        for (String s : facts) f.put(s);
        JSONArray t = new JSONArray();
        for (Turn turn : turns) {
            try {
                t.put(new JSONObject().put("q", turn.question).put("a", turn.answer));
            } catch (JSONException ignored) {
            }
        }
        prefs.edit().putString("facts", f.toString()).putString("turns", t.toString()).apply();
    }

    /** Facts and the latest exchanges, small enough for the model's context. */
    String forPrompt() {
        StringBuilder known = new StringBuilder();
        for (int i = facts.size() - 1; i >= 0 && known.length() < 800; i--) {
            known.insert(0, "- " + facts.get(i) + "\n");
        }
        StringBuilder talk = new StringBuilder();
        for (int i = turns.size() - 1; i >= 0 && i >= turns.size() - 6; i--) {
            String one = "Пользователь: " + cut(turns.get(i).question, 200)
                    + "\nТы: " + cut(turns.get(i).answer, 250) + "\n";
            if (talk.length() + one.length() > 1500) break;
            talk.insert(0, one);
        }
        String result = "";
        if (known.length() > 0) result += "\nПользователь просил запомнить:\n" + known;
        if (talk.length() > 0) result += "\nНедавний разговор:\n" + talk;
        return result;
    }

    private static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }
}
