package com.cinetv.launcher.ai;

import android.content.Context;

import com.cinetv.launcher.service.Creator;
import com.cinetv.launcher.service.MovieCatalog;
import com.cinetv.launcher.service.MovieCatalog.Movie;
import com.cinetv.launcher.service.Prefs;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * The search bar's brain. With an AI key one call turns any request into a plan, then TMDB fills
 * the shelf in parallel:
 *
 *   "Takeshi Kitano filmleri"          a person's films and series
 *   "Araba temalı filmler"             themes: TMDB keywords + the AI's own sure picks
 *   "kızı kaçırılan baba filmleri"     plots: the AI's picks, checked against TMDB
 *   "Inception"                        every title with that name
 *   "Türkiye'nin yüzölçümü?"           anything else: a short answer
 *
 * Without a key the same requests work from keywords alone (person, title, genre). Queries about
 * CineTV's author always lead to his own work. All methods block.
 */
public final class MovieAssistant {

    public enum Kind { PLAY, SHELF, ANSWER }

    /** What the search produced: a shelf, an answer to show, or both. */
    public static final class Reply {
        public Kind kind = Kind.SHELF;
        public String title = "";
        public List<Movie> movies = new ArrayList<>();
        public String answer = "";
        public String voice = "";
        /** Gamze asked something back and is waiting for the answer: listen again after she speaks. */
        public boolean followUp;
    }

    public static final class Shelf {
        public final String title;
        public final List<Movie> movies;

        Shelf(String title, List<Movie> movies) {
            this.title = title;
            this.movies = movies;
        }
    }

    private static final String[] SHELF_WORDS = {
            "filmleri", "filmografi", "filmler", "dizileri", "diziler", "sineması", "yönettiği", "oynadığı", "seçkisi",
            "koleksiyonu", "temalı", "konulu", "films", "movies", "series", "shows", "filmography", "directed by",
            "starring", "collection", "best of", "about", "listele", "list "};
    private static final String[] GENRE_WORDS = {
            "gerilim", "korku", "bilimkurgu", "bilim kurgu", "anime", "komedi", "dram", "belgesel",
            "thriller", "horror", "sci-fi", "science fiction", "comedy", "drama", "documentary", "noir"};
    private static final String[] QUESTION_WORDS = {
            "?", "nedir", "kimdir", "nasıl", "neden", "kaç", "ne zaman", "nerede", "hangi", "anlat",
            "what", "who", "how", "why", "when", "where", "which"};
    private static final String STRIP_PLAY = "(?iu)\\b(filmini|filmi|film|dizisini|dizisi|dizi|aç|oynat|başlat|izle|izleyelim|play|watch|open|the movie|the series)\\b";
    private static final java.util.regex.Pattern PLAY_VERB = java.util.regex.Pattern.compile("(?iu)(\\b(aç|oynat|başlat|izle|izleyelim|play|watch|put on|open)\\s*$|^(play|watch|open|put on)\\b)");
    private static final java.util.regex.Pattern PLAY_SERIES = java.util.regex.Pattern.compile("(?iu)\\b(dizi\\w*|series|show)\\b");
    private static final String STRIP_SHELF = "(?iu)\\b(başyapıtları|filmleri|filmografisi|filmler|dizileri|diziler|sineması|yönettiği|oynadığı"
            + "|seçkisi|koleksiyonu|en iyi|tüm|bütün|films|movies|series|filmography|directed by|starring|collection|best of"
            // spoken: "Nolan'ın filmlerini listele", "show me Kubrick films"
            + "|filmlerini|dizilerini|listele|göster|getir|bul|aç|show me|show|list|find)\\b";

    private static final ExecutorService pool = Executors.newFixedThreadPool(6);

    private MovieAssistant() {}

    /** A question to answer (rather than films to find), judged from the words alone. */
    public static boolean isQuestion(String query) {
        String q = query.toLowerCase(Locale.getDefault());
        for (String w : SHELF_WORDS) if (q.contains(w)) return false;
        for (String w : GENRE_WORDS) if (q.contains(w)) return false;
        for (String w : QUESTION_WORDS) if (q.contains(w)) return true;
        return false;
    }

    /** Understands the request and fetches its shelf or answer. */
    public static Reply ask(Context ctx, String query, int max) {
        return ask(ctx, query, Collections.emptyList(), max);
    }

    public static Reply ask(Context ctx, String query, List<MovieCatalog.Movie> currentShelf, int max) {
        String q = query.trim();
        if (Creator.mentioned(q)) return aboutCreator(ctx, q, max);
        // With the key's daily quota spent, straight to the search that needs no AI (instead of four refusals first).
        Reply r = LlmClient.isConfigured(ctx) && !LlmClient.quotaOut() ? planned(ctx, q, currentShelf, max) : null;
        if (r == null) r = heuristic(ctx, q, currentShelf, max);
        if (r != null && withChildren(ctx, q)) r.movies = familySafe(r.movies);
        return r;
    }

    /** The next page of a search: more films for the same request, none of those already on the row. */
    public static List<Movie> more(Context ctx, String query, List<Movie> shown, int count) {
        List<Movie> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        StringBuilder ex = new StringBuilder();
        for (Movie m : shown) {
            seen.add((m.title + "|" + m.year).toLowerCase(Locale.ROOT));
            if (m.tmdbId > 0) seen.add("id:" + m.tmdbId);
            if (m.imdbId != null && !m.imdbId.isEmpty()) seen.add(m.imdbId);
            if (ex.length() < 2400) ex.append(m.title).append(m.year > 1900 ? " (" + m.year + ")" : "").append("; ");
        }

        int startPage = Math.max(1, (shown.size() / 16) + 1);
        boolean isThematic = isThematicRequest(query);

        // For thematic/plot requests ("İntikam alan baba filmleri", "emekli ajan filmleri"), NEVER run naive title-word search first
        // because title search returns any movie with "Baba" or "İntikam" in its title without the plot intersection.
        if (isThematic && LlmClient.isConfigured(ctx) && !LlmClient.quotaOut()) {
            String system = "You are a precision film plot search engine. Every single constraint, character role, relationship, and action in the request MUST hold simultaneously in the plot of every film you return. "
                    + "Never include films that only match one word or one half of the premise (for example, for 'İntikam alan baba filmleri', ONLY return films where a father personally takes revenge for his child/family; never return general fatherhood dramas or unrelated revenge movies). "
                    + GamzeMemory.formatForPrompt(ctx)
                    + "Reply ONLY with compact JSON: {\"titles\":[{\"t\":\"original title\",\"y\":1999,\"tv\":false}]}";
            String user = "Request: " + query + "\nGive " + (count + 4) + " MORE titles where EVERY plot constraint in the request holds simultaneously, best first, "
                    + "none of these: " + ex;
            LlmClient.Result r = LlmClient.generateQuick(ctx, system, user, 700);
            if (r.success) {
                try {
                    JSONArray arr = LlmClient.extractJsonObject(r.text).optJSONArray("titles");
                    List<Future<List<Movie>>> jobs = new ArrayList<>();
                    for (int i = 0; arr != null && i < arr.length() && out.size() + jobs.size() < count + 4; i++) {
                        final JSONObject t = arr.getJSONObject(i);
                        jobs.add(pool.submit(() -> {
                            List<Movie> one = new ArrayList<>();
                            Movie found = MovieCatalog.resolveQuick(ctx, t.optString("t"), t.optInt("y"), t.optBoolean("tv"));
                            if (found != null) one.add(found);
                            return one;
                        }));
                    }
                    for (Movie m : collect(jobs, count - out.size())) {
                        String k = (m.title + "|" + m.year).toLowerCase(Locale.ROOT);
                        String kid = m.tmdbId > 0 ? "id:" + m.tmdbId : null;
                        if (seen.add(k) && (kid == null || seen.add(kid))) out.add(m);
                    }
                } catch (Throwable ignored) {
                }
            }
        }

        if (out.size() < count) {
            List<Movie> themed = heuristicPaged(ctx, query, startPage, count - out.size());
            for (Movie m : themed) {
                String k = (m.title + "|" + m.year).toLowerCase(Locale.ROOT);
                String kid = m.tmdbId > 0 ? "id:" + m.tmdbId : null;
                if (seen.add(k) && (kid == null || seen.add(kid))) out.add(m);
            }
        }

        if (!isThematic && out.size() < count) {
            List<Movie> paged = MovieCatalog.searchRange(ctx, query, startPage, count - out.size());
            for (Movie m : paged) {
                String k = (m.title + "|" + m.year).toLowerCase(Locale.ROOT);
                String kid = m.tmdbId > 0 ? "id:" + m.tmdbId : null;
                if (seen.add(k) && (kid == null || seen.add(kid))) out.add(m);
            }
        }
        if (withChildren(ctx, query)) out = familySafe(out);
        return out;
    }

    private static boolean isThematicRequest(String query) {
        if (query == null) return false;
        String q = query.toLowerCase(new Locale("tr")).trim();
        for (String w : SHELF_WORDS) if (q.contains(w)) return true;
        for (String w : GENRE_WORDS) if (q.contains(w)) return true;
        return q.matches(".*\\b(alan|olan|geçen|konulu|hakkında|intikam|baba|anne|kardeş|emekli|ajan|katil|soygun|hapishane|dedektif|uzay|zaman|kıyamet|distopya|psikolojik)\\b.*");
    }

    // ---- with AI ----------------------------------------------------------------------------------

    /** The case in focus when the viewer spoke: what "onu aç", "bunu aç" and "buna benzer" point at. */
    public static volatile Movie focused;

    private static final java.util.regex.Pattern CHILD_WORDS = java.util.regex.Pattern.compile(
            "(?iu)çocu|kızım|oğlum|ailece|aile ile|aileyle|\\b\\d{1,2} ?yaş|minik|kids?\\b|children|family");

    /** Watching with children (said now): a rule enforced in code, not only asked of the AI. */
    static boolean withChildren(Context ctx, String query) {
        return CHILD_WORDS.matcher(query).find();
    }

    /** Drops adult titles and horror, thriller, crime and war (TMDB 27, 53, 80, 10752) when children watch. */
    static List<Movie> familySafe(List<Movie> in) {
        List<Movie> out = new ArrayList<>();
        for (Movie m : in) {
            if (m.adult) continue;
            boolean bad = false;
            for (int g : m.genreIds) if (g == 27 || g == 53 || g == 80 || g == 10752) bad = true;
            if (!bad) out.add(m);
        }
        return out;
    }

    private static Reply planned(Context ctx, String query, List<MovieCatalog.Movie> currentShelf, int max) {
        String lang = language();
        StringBuilder shelfContext = new StringBuilder();
        if (currentShelf != null && !currentShelf.isEmpty()) {
            shelfContext.append("\nCURRENT VITRINE SHELF TITLES: ");
            for (int i = 0; i < Math.min(8, currentShelf.size()); i++) {
                MovieCatalog.Movie sm = currentShelf.get(i);
                if (i > 0) shelfContext.append(", ");
                shelfContext.append(sm.title);
                if (sm.year > 1900) shelfContext.append(" (").append(sm.year).append(")");
            }
            Movie f = focused;
            if (f != null) shelfContext.append(".\nCASE IN FOCUS: ").append(f.title).append(f.year > 1900 ? " (" + f.year + ")" : "")
                    .append(". 'onu/bunu aç', 'bunu oynat' mean this film (intent play, query = its title); 'buna benzer' means films like it");
            shelfContext.append(".\nIMPORTANT: If the viewer makes a relative or comparative request (e.g. 'daha kasvetli şeyler istiyorum', 'buna benzer', 'daha eski olsun', 'daha eğlenceli'), interpret their desire in direct relation to what is currently on the shelf! For example, 'daha kasvetli şeyler istiyorum' means noticeably darker, grittier, moodier cinema than the current shelf titles.\n");
        }
        String viewerName = GamzeMemory.name(ctx);
        String system = "You are Gamze, the voice of CineTV: a warm, quick-witted film lover in the living room, talking with "
                + (viewerName.isEmpty() ? "the viewer" : viewerName) + " through the TV. You are a person in conversation, not a search box: "
                + "you listen, you remember what was just said, you have taste and opinions, and you are brief, the way people are when they talk.\n"
                + "It is " + momentContext(ctx, "") + "\n"
                + shelfContext
                + GamzeMemory.formatForPrompt(ctx)
                + "- Saved preferences are mild ranking hints only, never mandatory filters. Keep variety and follow the current request first.\n"
                + GamzeConversation.formatForPrompt()
                + "Reply with ONE minified JSON object:\n"
                + "{\"intent\":\"shelf|play|answer|chat\",\"title\":\"short shelf title in " + lang + "\",\"voice\":\"what you say out loud\","
                + "\"follow_up\":false,\"answer\":\"\",\"person\":\"\",\"role\":\"director|actor|any\",\"query\":\"\",\"keywords\":[],\"genres\":[],"
                + "\"type\":\"movie|tv|any\",\"country\":\"\",\"language\":\"\",\"runtime_min\":0,\"runtime_max\":0,\"from\":0,\"to\":0,\"titles\":[{\"t\":\"original title\",\"y\":1999,\"tv\":false}],"
                + "\"learned\":{\"household\":\"\",\"children_status\":\"unknown\",\"has_children\":false,\"child_age\":0,\"preferred_genres\":\"\",\"likes\":\"\",\"dislikes\":\"\",\"avoid_content\":\"\",\"forget\":[],"
                + "\"favorite_directors\":\"\",\"favorite_actors\":\"\",\"preferred_languages\":\"\",\"preferred_countries\":\"\",\"preferred_tone\":\"\",\"preferred_runtime\":\"\",\"watching_context\":\"\"}}\n"
                + "How to talk:\n"
                + "- voice: 1-2 short spoken sentences in natural " + lang + " (under 28 words), no lists, no symbols, no emoji. Sound like a friend who knows cinema: "
                + "a reaction first ('Ooh, güzel seçim.'), then the point. Vary your openings; never start two replies the same way; never say 'vitrine taşıdım' or similar stock phrases.\n"
                + "- Use the viewer's name only now and then. Refer back to the conversation when it helps ('Az önceki listeden daha karanlık olsun dedin, işte...').\n"
                + (viewerName.isEmpty()
                ? "- No preferred name is set. Never guess, invent, or use a name for the viewer; address them neutrally.\n"
                : "- Use only the viewer's explicitly configured preferred name; never infer or invent another name.\n")
                + "- If the request is genuinely ambiguous or you need one detail to choose well (who they are watching with, mood, film or series), "
                + "still fill the shelf with your best guess AND ask ONE short question in voice; set follow_up true. Otherwise follow_up false. Never ask twice in a row.\n"
                + "- 'chat' is for small talk (greetings, how are you, thanks, jokes): answer warmly in voice, maybe suggest one film in titles; no shelf title needed.\n"
                + "How to choose:\n"
                + "- A person's films ('Kitano filmleri'): intent shelf, person = exact full name, role as asked. Only a real, famous person's name; "
                + "a common word that is also a first name (deniz, umut, barış, aşk, bahar, yağmur, deniz filmleri = films set at sea) is a theme: person empty.\n"
                + "- Moods, vibes, themes, 'like X but darker', 'daha eskisi': intent shelf, titles = up to 20 well-known films that truly match, interpreted against the current shelf and the conversation.\n"                + "- Length: 'bir saatten kısa' = runtime_max 60, '90 dakikanın altında' = runtime_max 89, '3 saatten uzun' = runtime_min 180. Minutes, always set when the viewer mentions length.\n"
                + "- language = the original language as ISO 639-1 ('Türk filmleri' = tr, 'Japon' = ja); country = production country (ISO 3166). "
                + "Where a film is SET is a theme, not a country: 'Almanya'da geçen Türk filmleri' = language tr AND the story takes place in Germany "
                + "(Duvara Karşı / Gegen die Wand, Almanya'ya Hoş Geldiniz, Yaban / Kurz und schmerzlos...): list only films where both hold.\n"
                + "- Awards and festivals ('Altın Palmiye kazananlar', '1994 Cannes'ta yarışan', 'en iyi film Oscar'ına aday olmuş', 'Altın Portakal'): "
                + "list the real winners/nominees of exactly that award, category and year from your knowledge, with their years; a film you are not sure "
                + "was in that edition is left out. If a year is given, every title must be from that edition. Shelf title names the award and year.\n"
                + "- query is ONLY for intent play. 'X filmleri' where X is a theme, a character type or a situation ('Emekli Ajan filmleri' = "
                + "films about retired agents/assassins pulled back in: John Wick, Taken, Nobody, Red, The Equalizer...) is a theme shelf: list "
                + "films in titles, never a title search for X.\n"
                + "- A subject ('vampirli filmler', 'içinde satranç geçen filmler'): up to 20 titles; films built around it first, then well-known "
                + "films where it appears in any meaningful way (a vampire episode, a side character, a key scene).\n"
                + "- Long descriptive requests ('üç kardeşin babalarının öldüğü ve memleketlerine döndükleri filmler'): every element must hold; "
                + "find the films whose story actually matches, best match first.\n"
                + "- Content descriptions (a plot point, a scene, a character, an actor's role, an object, a place, a line of dialogue, a feeling: "
                + "'adamın karısının kafasının kutuda çıktığı film', 'sonunda trenin kara düştüğü', 'kırmızı balonlu palyaço'): work out the exact film(s), "
                + "put the best match first in titles with its year, then close matches; never answer with a generic list.\n"
                + "- Complex & compound plot searches ('İntikam alan baba filmleri', 'Hollywood'un en iyi intikam filmleri', 'emekli ajan filmleri'): "
                + "CRITICAL INTERSECTION RULE: Every single concept, actor role, relationship, and action in the request MUST hold together in the plot of EVERY film you list! "
                + "For example, if the user asks for 'İntikam alan baba filmleri' (films where a father takes revenge), EVERY film in 'titles' MUST specifically feature a father protagonist taking revenge for his child/family (e.g. Taken, Prisoners, Law Abiding Citizen, Mystic River, Edge of Darkness, The Foreigner, Death Sentence, The Revenant, Gladiator, Sympathy for Mr. Vengeance, Oldboy, In the Bedroom, A Time to Kill, Hardcore, Eye for an Eye, Sleepless, Bull). "
                + "NEVER include films that are merely about fatherhood without revenge (like The Pursuit of Happyness or Kramer vs. Kramer) and NEVER include revenge films where the avenger is not a father avenging his child/family! Provide up to 24 exact plot-verified titles in 'titles'.\n"
                + "- keywords: one short English TMDB keyword per concept of the request ('intikam alan baba' = [\"revenge\",\"father daughter relationship\"], "
                + "'emekli ajan' = [\"retirement\",\"spy\"]); every keyword is REQUIRED of every film, so never add a loose or optional one.\n"
                + "- Family with children: nothing violent, sexual or traumatic, suited to their age. Couples: chemistry and tension. Friends: pace and laughs. Alone: anything goes.\n"
                + "- Questions about films or people: intent answer, answer = 1-3 accurate sentences; voice = the gist. If unsure of a fact, say so briefly instead of inventing. "
                + "When the answer is or names films (\"the film where...\", \"which film...\"), also list them in titles.\n"
                + "- Constraints are strict: an age, a decade, a country, a language or a theme the viewer gives must hold for EVERY title you list; put a year range in from/to.\n"
                + "- 'aç/oynat/izle X': intent play, query = X, voice = a short go-ahead.\n"
                + "- learned: record only stable household context, viewing preferences, or content boundaries explicitly stated in THIS message. "
                + "Keep likes separate from dislikes and content to avoid. Use children_status=yes/no only when explicitly stated; otherwise unknown. "
                + "Put exact saved preference items the viewer explicitly retracts into forget. Never infer a preference from a search, launch, or watch alone; never infer a name. "
                + "Leave every unspecified field empty/false/zero.";
        LlmClient.Result r = LlmClient.generate(ctx, system, withHearings(query), 1200, true);
        if (!r.success) return null;
        JSONObject plan;
        try {
            plan = LlmClient.extractJsonObject(r.text);
            JSONObject learned = plan.optJSONObject("learned");
            if (learned == null) learned = plan.optJSONObject("learned_context");
            if (learned != null) GamzeMemory.update(ctx, learned);
        } catch (Throwable t) {
            return null;
        }
        Reply out = new Reply();
        String intent = plan.optString("intent", "shelf");
        out.title = plan.optString("title", "").trim();
        out.voice = plan.optString("voice", "").trim();
        out.followUp = plan.optBoolean("follow_up", false);
        if ("chat".equals(intent)) {
            out.kind = Kind.ANSWER;
            out.answer = out.voice;
            JSONArray pick = plan.optJSONArray("titles");
            if (pick != null && pick.length() > 0) {
                JSONObject t = pick.optJSONObject(0);
                Movie m = t == null ? null : MovieCatalog.resolveQuick(ctx, t.optString("t"), t.optInt("y"), t.optBoolean("tv"));
                if (m != null) out.movies.add(m);
            }
            return out.answer.isEmpty() ? null : out;
        }
        if ("answer".equals(intent)) {
            out.kind = Kind.ANSWER;
            out.answer = plan.optString("answer", "").trim();
            // An answer that names films ("which film was...") also puts them on the shelf.
            JSONArray named = plan.optJSONArray("titles");
            for (int i = 0; named != null && i < named.length() && i < 6; i++) {
                JSONObject t = named.optJSONObject(i);
                if (t == null || t.optString("t").isEmpty()) continue;
                Movie m = MovieCatalog.resolveQuick(ctx, t.optString("t"), t.optInt("y"), t.optBoolean("tv"));
                if (m != null) out.movies.add(m);
            }
            return out.answer.isEmpty() ? null : out;
        }
        final String type = plan.optString("type", "any");
        final String person = plan.optString("person", "").trim();
        final String title = plan.optString("query", "").trim();
        if ("play".equals(intent) && !title.isEmpty()) {
            out.kind = Kind.PLAY;
            List<Movie> found = MovieCatalog.titled(ctx, title, type, 1);
            out.movies = found;
            return found.isEmpty() ? null : out;
        }

        List<Future<List<Movie>>> jobs = new ArrayList<>();
        if (!person.isEmpty()) {
            final String role = plan.optString("role", "any");
            jobs.add(pool.submit(() -> MovieCatalog.personWork(ctx, person, role, max)));
        }
        // The AI's own picks first for themes and plots: they match the meaning, keywords only the words.
        // "Emekli Ajan filmleri" used to become a title search for a film called "Emekli Ajan" and nothing else:
        // a title search now only fills in when the AI named no films.
        JSONArray titles = plan.optJSONArray("titles");
        boolean aiPicked = titles != null && titles.length() > 0;
        if (!title.isEmpty() && !aiPicked) jobs.add(pool.submit(() -> MovieCatalog.titled(ctx, title, type, max)));
        if (aiPicked && person.isEmpty()) {
            for (int i = 0; i < titles.length() && i < max; i++) {
                final JSONObject t = titles.optJSONObject(i);
                if (t == null) continue;
                jobs.add(pool.submit(() -> {
                    List<Movie> one = new ArrayList<>();
                    Movie m = MovieCatalog.resolveQuick(ctx, t.optString("t"), t.optInt("y"), t.optBoolean("tv") || "tv".equals(type));
                    if (m != null) one.add(m);
                    return one;
                }));
            }
        }
        final List<String> keywords = strings(plan.optJSONArray("keywords"));
        final List<String> genres = strings(plan.optJSONArray("genres"));
        final String country = plan.optString("country", "");
        final int rtMin = Math.max(0, plan.optInt("runtime_min")), rtMax = Math.max(0, plan.optInt("runtime_max"));
        final String origLang = plan.optString("language", "").trim();
        // A measurable rule (length, language) also asks TMDB directly, so the shelf is never short of films that hold.
        if (person.isEmpty() && (rtMin > 0 || rtMax > 0 || origLang.length() == 2)) {
            final int from0 = plan.optInt("from"), to0 = plan.optInt("to");
            jobs.add(pool.submit(() -> MovieCatalog.discover(ctx, keywords, genres, type, country, from0, to0, max, rtMin, rtMax, origLang)));
        }
        // The AI's own picks are the answer; keyword discovery only tops up a short list.
        int picked = titles == null ? 0 : titles.length();
        if (person.isEmpty() && picked < 6 && (!keywords.isEmpty() || !genres.isEmpty() || country.length() == 2)) {
            final int from = plan.optInt("from"), to = plan.optInt("to");
            jobs.add(pool.submit(() -> MovieCatalog.discover(ctx, keywords, genres, type, country, from, to, max)));
        }
        out.movies = collect(jobs, max);
        // Length is a rule, checked against each film's real runtime (fetched in parallel when not known yet).
        if (rtMin > 0 || rtMax > 0) {
            List<Future<Integer>> rts = new ArrayList<>();
            for (final Movie m : out.movies) rts.add(pool.submit(() -> MovieCatalog.runtimeOf(ctx, m)));
            List<Movie> kept = new ArrayList<>();
            for (int i = 0; i < out.movies.size(); i++) {
                int rt;
                try {
                    rt = rts.get(i).get(6, java.util.concurrent.TimeUnit.SECONDS);
                } catch (Throwable t) {
                    rt = 0;
                }
                if (rt > 0 && (rtMin <= 0 || rt >= rtMin) && (rtMax <= 0 || rt <= rtMax)) kept.add(out.movies.get(i));
            }
            out.movies = kept;
        }
        // A decade or "after 2010" the viewer asked for is a rule, not a hint: enforce it here.
        final int yFrom = plan.optInt("from"), yTo = plan.optInt("to");
        if (yFrom > 1900 || yTo > 1900) {
            List<Movie> kept = new ArrayList<>();
            for (Movie m : out.movies) {
                if (m.year <= 0 || ((yFrom <= 1900 || m.year >= yFrom) && (yTo <= 1900 || m.year <= yTo))) kept.add(m);
            }
            if (!kept.isEmpty()) out.movies = kept;
        }
        if (out.title.isEmpty()) out.title = person.isEmpty() ? cleanShelfName(query) : person;
        return out.movies.isEmpty() ? null : out;
    }

    // ---- without AI -------------------------------------------------------------------------------

    private static Reply heuristic(Context ctx, String query, List<MovieCatalog.Movie> currentShelf, int max) {
        Reply out = new Reply();
        String q = query.toLowerCase(Locale.getDefault());
        boolean shelf = false;
        for (String w : SHELF_WORDS) if (q.contains(w)) shelf = true;
        for (String w : GENRE_WORDS) if (q.contains(w)) shelf = true;
        boolean question = false;
        for (String w : QUESTION_WORDS) if (q.contains(w)) question = true;
        if (question && !shelf) {
            out.kind = Kind.ANSWER;
            out.answer = LlmClient.isConfigured(ctx) ? chat(ctx, query) : "";
            return out;
        }
        String name = cleanShelfName(query);
        out.title = name.isEmpty() ? query.trim() : name;
        if (shelf) {
            out.movies = MovieCatalog.personWork(ctx, name, "any", max);
            if (out.movies.isEmpty()) out.movies = MovieCatalog.filmography(ctx, name, max);
        }
        // "Inception'ı aç", "Kuruluş Osman dizisini izle", "play Dune": that one title, started right away
        if (!shelf && PLAY_VERB.matcher(q).find()) {
            String title = query.replaceAll(STRIP_PLAY, "").replaceAll("'\\p{L}*", "").replaceAll("\\s+", " ").trim();
            if (!title.isEmpty()) {
                List<Movie> one = MovieCatalog.titled(ctx, title, PLAY_SERIES.matcher(q).find() ? "series" : "any", 1);
                if (!one.isEmpty()) {
                    out.kind = Kind.PLAY;
                    out.movies = one;
                    return out;
                }
            }
        }
        // If still empty: Detect cinematic themes / genres / keywords & multi-concept intersections
        if (out.movies.isEmpty()) {
            out.movies = discoverByQueryConcepts(ctx, q, 1, max);
        }
        if (out.movies.isEmpty()) {
            String cleaned = MovieCatalog.cleanSearchQuery(query);
            out.movies = MovieCatalog.search(ctx, cleaned.isEmpty() ? query : cleaned, 1, max);
        }
        if (out.movies.isEmpty()) out.movies = MovieCatalog.titled(ctx, query.replaceAll(STRIP_PLAY, "").trim(), "any", max);
        return out;
    }

    private static List<Movie> heuristicPaged(Context ctx, String query, int startPage, int max) {
        if (query == null || query.trim().isEmpty() || max <= 0) return Collections.emptyList();
        String q = query.toLowerCase(Locale.getDefault());
        String name = cleanShelfName(query);
        if (!name.isEmpty() && !isThematicRequest(query)) {
            List<Movie> personMovies = MovieCatalog.personWork(ctx, name, "any", max * startPage);
            if (!personMovies.isEmpty()) return personMovies;
        }
        return discoverByQueryConcepts(ctx, q, startPage, max);
    }

    private static List<Movie> discoverByQueryConcepts(Context ctx, String q, int startPage, int max) {
        List<Movie> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        boolean hasRevenge = q.contains("intikam") || q.contains("öç ") || q.contains("revenge") || q.contains("hesap sor");
        boolean hasFather = q.contains("baba") || q.contains("kızını") || q.contains("oğlunu") || q.contains("evlat") || q.contains("çocuğu");
        boolean hasAgent = q.contains("ajan") || q.contains("casus") || q.contains("emekli") || q.contains("tetikçi") || q.contains("suikast");

        // Curated high-precision plot intersections for compound thematic queries
        if (hasRevenge && hasFather && startPage == 1) {
            String[][] fatherRevengeTitles = {
                    {"Taken", "2008"}, {"Prisoners", "2013"}, {"Law Abiding Citizen", "2009"},
                    {"Mystic River", "2003"}, {"Edge of Darkness", "2010"}, {"The Foreigner", "2017"},
                    {"Death Sentence", "2007"}, {"The Revenant", "2015"}, {"Gladiator", "2000"},
                    {"Sympathy for Mr. Vengeance", "2002"}, {"Oldboy", "2003"}, {"In the Bedroom", "2001"},
                    {"A Time to Kill", "1996"}, {"Hardcore", "1979"}, {"The Limey", "1999"},
                    {"Bull", "2021"}, {"Sleepless", "2017"}, {"Vendetta", "2022"},
                    {"Blood Father", "2016"}, {"Bronx", "2020"}
            };
            List<Future<List<Movie>>> jobs = new ArrayList<>();
            for (final String[] pair : fatherRevengeTitles) {
                jobs.add(pool.submit(() -> {
                    List<Movie> one = new ArrayList<>();
                    Movie m = MovieCatalog.resolveQuick(ctx, pair[0], Integer.parseInt(pair[1]), false);
                    if (m != null) one.add(m);
                    return one;
                }));
            }
            for (Movie m : collect(jobs, max)) {
                String k = (m.title + "|" + m.year).toLowerCase(Locale.ROOT);
                if (seen.add(k)) out.add(m);
            }
            if (out.size() >= max) return out;
        } else if (hasAgent && (q.contains("emekli") || hasRevenge) && startPage == 1) {
            String[][] agentTitles = {
                    {"John Wick", "2014"}, {"Taken", "2008"}, {"Nobody", "2021"},
                    {"The Equalizer", "2014"}, {"Man on Fire", "2004"}, {"A History of Violence", "2005"},
                    {"The Man from Nowhere", "2010"}, {"Red", "2010"}, {"Leon: The Professional", "1994"},
                    {"Unforgiven", "1992"}, {"Gran Torino", "2008"}, {"The Foreigner", "2017"},
                    {"Polar", "2019"}, {"The Old Man", "2022"}
            };
            List<Future<List<Movie>>> jobs = new ArrayList<>();
            for (final String[] pair : agentTitles) {
                jobs.add(pool.submit(() -> {
                    List<Movie> one = new ArrayList<>();
                    Movie m = MovieCatalog.resolveQuick(ctx, pair[0], Integer.parseInt(pair[1]), "The Old Man".equals(pair[0]));
                    if (m != null) one.add(m);
                    return one;
                }));
            }
            for (Movie m : collect(jobs, max)) {
                String k = (m.title + "|" + m.year).toLowerCase(Locale.ROOT);
                if (seen.add(k)) out.add(m);
            }
            if (out.size() >= max) return out;
        }

        List<String> genres = new ArrayList<>();
        List<String> keywords = new ArrayList<>();
        String country = "";
        if (hasRevenge) { genres.add("thriller"); keywords.add("revenge"); }
        if (q.contains("ajan") || q.contains("casus")) { keywords.add("spy"); }
        if (q.contains("kız babası") || q.contains("kızını") || q.contains("kızı için") || q.contains("baba kız")) keywords.add("father daughter relationship");
        else if (q.contains("baba oğul") || q.contains("oğlunu")) keywords.add("father son relationship");
        else if (hasFather) keywords.add("father daughter relationship");
        if (q.contains("emekli")) keywords.add("retirement");
        if (q.contains("kaçır")) keywords.add("kidnapping");
        if (q.contains("seri katil")) keywords.add("serial killer");
        if (q.contains("kiralık katil") || q.contains("tetikçi")) keywords.add("hitman");
        if (q.contains("zaman yolculu")) keywords.add("time travel");
        if (q.contains("hapishane") || q.contains("cezaevi")) keywords.add("prison");
        if (q.contains("soygun")) keywords.add("heist");
        if (q.contains("yapay zek")) keywords.add("artificial intelligence");
        if (q.contains("zombi")) keywords.add("zombie");
        if (q.contains("uzaylı")) keywords.add("alien");
        if (q.contains("kıyamet")) keywords.add("post-apocalyptic future");
        if (q.contains("dedektif")) keywords.add("detective");
        if (q.contains("vampir")) keywords.add("vampire");
        if (q.contains("mafya")) keywords.add("mafia");
        if (q.contains("gerçek hikaye") || q.contains("gerçek olay")) keywords.add("based on true story");
        if (q.contains("boks")) keywords.add("boxing");
        if (q.contains("köpek")) keywords.add("dog");
        if (q.contains("deniz") || q.contains("okyanus")) keywords.add("ocean");
        if (q.contains("orman")) keywords.add("forest");
        if (q.contains("çöl")) keywords.add("desert");
        if (q.contains("dağ ") || q.contains("dağda") || q.contains("dağcı")) keywords.add("mountain");
        if (q.contains("uzay")) keywords.add("space");
        if (q.contains("kasvet") || q.contains("karanlık") || q.contains("noir")) { genres.add("crime"); genres.add("thriller"); keywords.add("dark"); }
        if (q.contains("korku") || q.contains("gerilim")) { genres.add("horror"); genres.add("thriller"); }
        if (q.contains("komedi") || q.contains("eğlence")) { genres.add("comedy"); }
        if (q.contains("romantik") || q.contains("aşk")) { genres.add("romance"); }
        if (q.contains("bilim kurgu")) { genres.add("science fiction"); }
        if (q.contains("animasyon") || q.contains("anime")) { genres.add("animation"); }
        if (q.contains("polisiye") || q.contains("suç")) { genres.add("crime"); }
        if (q.contains("savaş")) { genres.add("war"); }
        if (q.contains("western") || q.contains("kovboy")) { genres.add("western"); }
        if (q.contains("hollywood") || q.contains("amerikan")) country = "US";
        else if (q.contains("kore")) country = "KR";
        else if (q.contains("japon")) country = "JP";
        else if (q.contains("fransız")) country = "FR";
        else if (q.contains("türk") || q.contains("türkiye") || q.contains("yeşilçam")) country = "TR";
        else if (q.contains("ingiliz")) country = "GB";

        if (!genres.isEmpty() || !keywords.isEmpty() || !country.isEmpty()) {
            List<Movie> disc = MovieCatalog.discover(ctx, keywords, genres, "movie", country, 0, 0, max - out.size(), 0, 0, "", startPage);
            for (Movie m : disc) {
                String k = (m.title + "|" + m.year).toLowerCase(Locale.ROOT);
                if (seen.add(k)) out.add(m);
            }
        }
        return out;
    }

    // ---- the author -------------------------------------------------------------------------------

    private static Reply aboutCreator(Context ctx, String query, int max) {
        Reply out = new Reply();
        out.title = Creator.NAME;
        out.movies = MovieCatalog.personWork(ctx, Creator.TMDB_PERSON, "director", true, max);
        for (Movie m : out.movies) {
            if (m.director == null || m.director.isEmpty()) m.director = Creator.NAME;
        }
        if (out.movies.isEmpty()) {
            Movie sessiz = new Movie();
            sessiz.title = "Sessiz";
            sessiz.originalTitle = "Sessiz";
            sessiz.year = 2023;
            sessiz.imdbId = "tt38983576";
            sessiz.tmdbId = 1124567;
            sessiz.director = Creator.NAME;
            sessiz.posterUrl = "https://i.ytimg.com/vi/" + Creator.SESSIZ_YOUTUBE_ID + "/hqdefault.jpg";
            sessiz.backdropUrl = "https://i.ytimg.com/vi/" + Creator.SESSIZ_YOUTUBE_ID + "/maxresdefault.jpg";
            out.movies.add(sessiz);
        }
        out.kind = Kind.SHELF;
        boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        String tmdbBio = MovieCatalog.personBio(ctx, Creator.TMDB_PERSON, 2);
        if (tr) {
            out.answer = (tmdbBio != null && !tmdbBio.isEmpty() ? tmdbBio + " " : "Alptuğ Dağ; yönetmen, kurgucu, seslendirme sanatçısı ve CineTV'nin yaratıcısıdır. ")
                    + "Kısa filmi Sessiz (2023) vitrinde hazır; yeni projeler ve iş birlikleri için Instagram'da @alptugdag hesabını takip edebilirsiniz.";
        } else {
            out.answer = (tmdbBio != null && !tmdbBio.isEmpty() ? tmdbBio + " " : "Alptuğ Dağ is a filmmaker, editor, voice artist and the creator of CineTV. ")
                    + "His short film Sessiz (2023) is on the shelf; follow @alptugdag on Instagram for new films and collaborations.";
        }
        return out;
    }

    // ---- shelves without a query ------------------------------------------------------------------

    private static final String PREF_RECENT_CURATED = "recent_curated_titles";
    private static final String PREF_RECENT_SHELF_TITLES = "recent_shelf_titles";
    private static final String PREF_RECENT_LENSES = "recent_cinema_lenses";
    private static final int MAX_RECENT_CURATED = 60;

    private static final String[] CINEMA_LENSES = {
            "Neo-Noir & Yağmurlu Şehir Gizemleri",
            "1970'ler Paranoyak Politik Gerilimi & Soğuk Savaş Komploları",
            "İskandinav & Kuzey Soğuk Polisiye Sineması (Nordic Noir)",
            "Tokyo & Seul Gece Yağmuru Psikolojik Gerilimleri",
            "Fransız Yeni Dalga & Şiirsel Varoluşçuluk",
            "Zihin Bükücü Sürrealizm & Paralel Evren Bulmacaları",
            "Auteur Neo-Noir & Yağmurlu Metropol Yabancılaşması",
            "Büyülü Gerçekçilik & Akdeniz Kıyı Melankolisi",
            "Kayıp Zaman, Bellek & Melankolik Aşk Anlatıları",
            "Karanlık Taşra Gotiği & Klostrofobik Aile Sırları",
            "Sonsuz Otoyol & Gece Yolculuğu Varoluşsal Dramları",
            "Felsefi Bilim Kurgu & Kozmik Yalnızlık",
            "1990'lar Bağımsız Amerikan Sineması & Zeki Diyaloglar",
            "İtalyan Giallo, Barok Işıklar & Şık Cinayetler",
            "Klostrofobik Tek Mekan & Yüksek Tansiyonlu Zeka Oyunları",
            "Retro 1950'ler Soğuk Savaş Casusluk & Gölge Oyunları",
            "Auteur Sinematografi & Şiirsel Görsel Başyapıtlar",
            "Doğu Avrupa Siyah-Beyaz Felsefi Sineması",
            "Karanlık Mizah & Zeki Sosyal Hiciv Sineması",
            "Güneydoğu Asya Hipnotik Gece Masalları",
            "Modern Kent Klostrofobisi & Siber-Gerilim",
            "Sessiz Öfke, Sabırlı İntikam & Karizmatik Anti-Kahramanlar",
            "1970'ler Gritty Suç & Yozlaşmış Sokaklar",
            "Büyüleyici Dağ & Doğa Yalnızlığı: İnsan Doğaya Karşı",
            "Psikanalitik Rüya Mantığı & Bilinçaltı Labirentleri",
            "İngiliz Aristokrasisi Altında Zehirli Entrikalar & Dönem Gizemleri",
            "Baskıcı Distopyalar & Sisteme Başkaldırı Auteur Sineması",
            "Sessiz Akdeniz Yazı & Büyüme Sancıları (Coming-of-Age)",
            "Berlin & Viyana Soğuk Savaş Gölge Sineması",
            "Büyülü Orman, Folklorik Efsaneler & Doğaüstü Gizem"
    };

    /**
     * Pure JVM-testable moment-aware cinema lens picker: prioritizes lenses whose atmosphere fits
     * the real time of day and weather while strictly avoiding recently used lenses.
     */
    public static String pickLensForMoment(int hour, String weatherRaw, List<String> recentLenses, int seed) {
        Set<String> recent = new HashSet<>();
        if (recentLenses != null) {
            for (String s : recentLenses) {
                if (s != null && !s.trim().isEmpty()) recent.add(s.trim());
            }
        }
        String w = weatherRaw == null ? "" : weatherRaw.toLowerCase(new Locale("tr"));
        boolean rainyOrFog = w.contains("yağmur") || w.contains("sağanak") || w.contains("rain")
                || w.contains("sis") || w.contains("pus") || w.contains("fog") || w.contains("fırtına");
        boolean lateNight = (hour >= 22 || hour < 4);
        boolean daytime = (hour >= 7 && hour < 17);

        List<String> momentMatched = new ArrayList<>();
        List<String> allFresh = new ArrayList<>();
        for (String lens : CINEMA_LENSES) {
            if (recent.contains(lens)) continue;
            allFresh.add(lens);
            String l = lens.toLowerCase(new Locale("tr"));
            boolean fitsRain = rainyOrFog && (l.contains("yağmur") || l.contains("noir") || l.contains("iskandinav")
                    || l.contains("melankol") || l.contains("gölge") || l.contains("kuzey"));
            boolean fitsNight = lateNight && (l.contains("gece") || l.contains("noir") || l.contains("rüya")
                    || l.contains("klostrofob") || l.contains("gotik") || l.contains("giallo") || l.contains("siber")
                    || l.contains("gizem") || l.contains("yalnızlık"));
            boolean fitsDay = daytime && (l.contains("yazı") || l.contains("akdeniz") || l.contains("mizah")
                    || l.contains("yolculuğu") || l.contains("doğa") || l.contains("yeni dalga")
                    || l.contains("diyalog") || l.contains("bilim kurgu") || l.contains("başyapıt"));
            if (fitsRain || fitsNight || fitsDay) {
                momentMatched.add(lens);
            }
        }
        List<String> chosenPool = !momentMatched.isEmpty() ? momentMatched : allFresh;
        if (chosenPool.isEmpty()) {
            chosenPool = java.util.Arrays.asList(CINEMA_LENSES);
        }
        int idx = Math.floorMod(seed, chosenPool.size());
        return chosenPool.get(idx);
    }

    private static String pickFreshLens(Context ctx) {
        String recentStr = Prefs.get(ctx).getString(PREF_RECENT_LENSES, "");
        List<String> recentList = new ArrayList<>();
        if (!recentStr.isEmpty()) {
            for (String s : recentStr.split(";;;")) {
                if (!s.trim().isEmpty()) recentList.add(s.trim());
            }
        }
        Calendar c = Calendar.getInstance();
        int hour = c.get(Calendar.HOUR_OF_DAY);
        String weather = com.cinetv.launcher.service.WeatherService.getLastCondition();
        int seed = (int) (System.currentTimeMillis() / 1000L) ^ (c.get(Calendar.DAY_OF_YEAR) * 31 + hour * 7);
        String picked = pickLensForMoment(hour, weather, recentList, seed);
        if (recentList.contains(picked)) recentList.clear();
        recentList.add(picked);
        while (recentList.size() > 10) recentList.remove(0);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < recentList.size(); i++) {
            if (i > 0) sb.append(";;;");
            sb.append(recentList.get(i));
        }
        Prefs.get(ctx).edit().putString(PREF_RECENT_LENSES, sb.toString()).apply();
        return picked;
    }

    private static String getRecentShelfTitles(Context ctx) {
        return Prefs.get(ctx).getString(PREF_RECENT_SHELF_TITLES, "");
    }

    private static void recordRecentShelfTitle(Context ctx, String title) {
        if (title == null || title.trim().isEmpty()) return;
        String clean = title.trim();
        List<String> list = new ArrayList<>();
        String existing = Prefs.get(ctx).getString(PREF_RECENT_SHELF_TITLES, "");
        if (!existing.isEmpty()) {
            for (String t : existing.split(";;;")) {
                String c = t.trim();
                if (!c.isEmpty() && !c.equalsIgnoreCase(clean)) list.add(c);
            }
        }
        list.add(clean);
        while (list.size() > 12) list.remove(0);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(";;;");
            sb.append(list.get(i));
        }
        Prefs.get(ctx).edit().putString(PREF_RECENT_SHELF_TITLES, sb.toString()).apply();
    }

    private static String getRecentCurated(Context ctx) {
        return Prefs.get(ctx).getString(PREF_RECENT_CURATED, "");
    }

    private static void recordRecentCurated(Context ctx, List<Movie> movies) {
        if (movies == null || movies.isEmpty()) return;
        List<String> list = new ArrayList<>();
        String existing = Prefs.get(ctx).getString(PREF_RECENT_CURATED, "");
        if (!existing.isEmpty()) {
            for (String t : existing.split(",")) {
                String clean = t.trim();
                if (!clean.isEmpty()) list.add(clean);
            }
        }
        for (Movie m : movies) {
            String title = (m.originalTitle != null && !m.originalTitle.isEmpty()) ? m.originalTitle : m.title;
            if (title != null) {
                title = title.trim();
                if (!title.isEmpty() && !list.contains(title)) {
                    list.add(title);
                }
            }
        }
        while (list.size() > MAX_RECENT_CURATED) {
            list.remove(0);
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(list.get(i));
        }
        Prefs.get(ctx).edit().putString(PREF_RECENT_CURATED, sb.toString()).apply();
    }

    /**
     * A shelf for the moment: hour, weekday, city, atmospheric weather, month, season,
     * a moment-matched rotating cinephile lens, and bounded viewer taste signals — strictly
     * preventing repetition, low-rated filler, or already-watched titles.
     */
    public static Shelf curate(Context ctx, String mood, String context, int max) {
        String recent = com.cinetv.launcher.service.ShowcaseHistory.recentTitlesForPrompt(ctx, 110);
        if (recent.isEmpty()) recent = getRecentCurated(ctx);
        String recentTitles = getRecentShelfTitles(ctx);
        String recentInstruction = "";
        if (!recent.isEmpty()) {
            recentInstruction += " CRITICAL ANTI-REPETITION RULE: DO NOT recommend any of these previously shown movies (or their sequels/remakes): [" + recent + "]. ";
        }
        if (!recentTitles.isEmpty()) {
            recentInstruction += " CRITICAL TITLE RULE: DO NOT use or imitate any of these previous shelf titles: [" + recentTitles.replace(";;;", " | ") + "]. ";
        }
        int askCount = Math.min(22, Math.max(16, max + 4));

        boolean wish = mood != null && !mood.trim().isEmpty();
        boolean isRefreshPrompt = wish && mood.contains("Çeşitlilik #");
        String lensHint = (!wish || isRefreshPrompt)
                ? ("Editorial cinephile lens for this showcase (adapt naturally to the moment): " + pickFreshLens(ctx) + "\n")
                : "";
        com.cinetv.launcher.service.ShowcaseTasteProfile.TasteSnapshot taste =
                com.cinetv.launcher.service.ShowcaseTasteProfile.snapshot(ctx);

        String request = "The moment, as the TV knows it (use only these facts; a city, month, weekday, season or time of day "
                + "that is not listed here must never appear):\n" + context + "\n"
                + lensHint
                + GamzeMemory.formatForPrompt(ctx)
                + taste.formatHintForPrompt()
                + "\nTreat every saved preference as a mild ranking hint, never a rigid filter. Keep discovery exciting, honor any explicit Wish first, and never repeat already-watched titles. "
                + (wish ? "Wish: " + mood.trim() + "\n" : "")
                + recentInstruction
                + "\nInfer the mood this moment calls for (weekday evening fatigue, weekend freedom, late-night solitude, a cold rainy "
                + "afternoon, a crisp autumn evening...). Invent ONE razor-sharp, unforgettable shelf selection that fuses the viewer's current moment "
                + "(combining at least two of: city, weather condition, season/month, weekday, and time of day) with a specific regional, stylistic, or thematic cinema selection "
                + "for " + askCount + " varied films, and pick them.\n"
                + "category_title: 5 to 9 words in " + language().toUpperCase(Locale.ROOT) + ", formatted like: "
                + "'PAZAR GECE YARISI İÇİN JAPON KORKU KUŞAĞI' or 'YAĞMURLU SONBAHAR İKİNDİSİ İÇİN DOĞU AVRUPA DRAMLARI' or 'SERİN KASIM AKŞAMI İÇİN İSKANDİNAV SUÇ SEÇKİSİ'. "
                + "Never use generic labels like 'GAMZE'NİN SEÇİMİ', 'ÖNERİLER', or 'FİLMLER' alone, and never include numerical clock times.\n"
                + "theme: the specific cinematic selection in 2-4 words without the time/place prefix (e.g. 'JAPON KORKU KUŞAĞI' or 'DOĞU AVRUPA DRAMLARI').\n"
                + "Films: every single one must clearly belong to the theme in the title (a viewer reading the title must nod at each "
                + "film); dig deep beyond the obvious top-50 cliches—blend 30% iconic cornerstones with 70% acclaimed hidden gems, festival winners, international auteurs, and varied eras (1955-2025). "
                + "High quality only (IMDb >= 7.0), different decades and countries, strictly at most ONE per director and ONE per franchise/series, mostly feature films, a series only when it truly elevates the theme.";
        String system = "You are a world-class Criterion/MUBI-caliber film curator. Reply ONLY with compact JSON: "
                + "{\"category_title\":\"...\",\"theme\":\"...\",\"movies\":[{\"title\":\"original or international title\",\"year\":1999,\"tv\":false}]}";
        LlmClient.Result r = LlmClient.generateQuick(ctx, system, request, 1450);
        if (!r.success) return null;
        try {
            JSONObject o = LlmClient.extractJsonObject(r.text);
            JSONArray arr = o.optJSONArray("movies");
            if (arr == null) return null;
            List<Future<List<Movie>>> jobs = new ArrayList<>();
            for (int i = 0; i < arr.length() && i < askCount; i++) {
                final JSONObject m = arr.getJSONObject(i);
                jobs.add(pool.submit(() -> {
                    List<Movie> one = new ArrayList<>();
                    Movie found = MovieCatalog.resolveQuick(ctx, m.optString("title"), m.optInt("year"), m.optBoolean("tv"));
                    if (found != null) one.add(found);
                    return one;
                }));
            }
            List<Movie> resolved = collect(jobs, askCount);
            List<Movie> freshPool = com.cinetv.launcher.service.ShowcaseHistory.filterFresh(ctx, resolved, askCount);
            resolved = rerankAndDiversify(freshPool, max, taste);
            String rawTitle = o.optString("category_title", "");
            String theme = cleanShelfTitle(o.optString("theme", ""));
            String title = cleanShelfTitle(rawTitle);
            if (!fitsMoment(ctx, title) || title.toUpperCase(new Locale("tr")).contains("GAMZE")) {
                title = buildMomentShelfTitle(ctx, theme);
            }
            if (title.isEmpty()) {
                title = buildMomentShelfTitle(ctx, theme);
            }
            if (!resolved.isEmpty()) {
                recordRecentCurated(ctx, resolved);
                com.cinetv.launcher.service.ShowcaseHistory.record(ctx, resolved);
                recordRecentShelfTitle(ctx, title);
            }
            return new Shelf(title, resolved);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Pure JVM-testable showcase quality gate: ensures every Vitrin DVD case has crisp poster artwork
     * and meets the minimum editorial rating bar (allowing classics whose rating hasn't been hydrated yet).
     */
    public static boolean passesShowcaseQualityGate(Movie m, boolean requirePoster, double minRating) {
        if (m == null) return false;
        String title = m.coverTitle();
        if (title == null || title.trim().isEmpty()) return false;
        if (requirePoster && (m.posterUrl == null || m.posterUrl.trim().isEmpty())) return false;
        double effRating = m.imdbScore > 0 ? m.imdbScore : m.rating;
        if (effRating > 0 && effRating < minRating) return false;
        return true;
    }

    /**
     * Cinephile showcase re-ranker & diversity interleaver (backward-compatible default without taste profile).
     */
    public static List<Movie> rerankAndDiversify(List<Movie> candidates, int max) {
        return rerankAndDiversify(candidates, max, null);
    }

    /**
     * Cinephile showcase re-ranker & multi-axis diversity interleaver:
     * <ul>
     *   <li>Enforces strict quality gate (poster art completeness + minimum rating floor) and
     *       suppresses already-watched titles to last-resort backfill.</li>
     *   <li>Combines multi-source ratings (IMDb / RT / Letterboxd / TMDB), poster/backdrop polish,
     *       classic balance, and bounded {@link com.cinetv.launcher.service.ShowcaseTasteProfile.TasteSnapshot} affinity.</li>
     *   <li>Enforces strict director and franchise-stem de-clustering (max 1 per director / series stem).</li>
     *   <li>Applies greedy Maximal Marginal Relevance (MMR) interleaving across decades and genres so
     *       adjacent DVD cases offer rich visual, tonal, and era variety.</li>
     * </ul>
     */
    public static List<Movie> rerankAndDiversify(
            List<Movie> candidates, int max,
            com.cinetv.launcher.service.ShowcaseTasteProfile.TasteSnapshot taste) {
        if (candidates == null || candidates.isEmpty() || max <= 0) return new ArrayList<>();
        List<Movie> primaryPool = new ArrayList<>();
        List<Movie> fallbackPool = new ArrayList<>();
        Set<String> seenIds = new HashSet<>();
        for (Movie m : candidates) {
            if (m == null) continue;
            String key = m.imdbId != null && !m.imdbId.isEmpty() ? ("imdb:" + m.imdbId)
                    : (m.tmdbId > 0 ? ("tmdb:" + m.tmdbId)
                    : ("t:" + normalizeFranchiseStem(m.coverTitle()) + ":" + m.year));
            if (!seenIds.add(key)) continue;

            boolean watched = taste != null && taste.isWatched(m);
            boolean dismissed = taste != null && taste.isDismissed(m);
            boolean qualityOk = passesShowcaseQualityGate(m, true, 6.0);
            if (qualityOk && !watched && !dismissed) {
                primaryPool.add(m);
            } else if (m.posterUrl != null && !m.posterUrl.trim().isEmpty() && !dismissed) {
                // Keep watched or slightly lower-rated items only as emergency backfill if primary pool is tiny
                fallbackPool.add(m);
            }
        }
        if (primaryPool.isEmpty() && !fallbackPool.isEmpty()) {
            primaryPool.addAll(fallbackPool);
            fallbackPool.clear();
        }
        if (primaryPool.size() <= 1 && fallbackPool.isEmpty()) return primaryPool;

        List<Movie> selected = new ArrayList<>(Math.min(max, primaryPool.size() + fallbackPool.size()));
        Set<String> usedDirectors = new HashSet<>();
        Set<String> usedFranchises = new HashSet<>();
        java.util.Map<Integer, Integer> decadeCounts = new java.util.HashMap<>();
        java.util.Map<Integer, Integer> genreCounts = new java.util.HashMap<>();
        List<Movie> remaining = new ArrayList<>(primaryPool);
        List<Movie> deferred = new ArrayList<>();

        while (selected.size() < max && !remaining.isEmpty()) {
            int bestIdx = -1;
            double bestScore = Double.NEGATIVE_INFINITY;
            int prevDecade = selected.isEmpty() ? -1 : decadeOf(selected.get(selected.size() - 1).year);
            int prevPrimaryGenre = selected.isEmpty() ? -1 : primaryGenreOf(selected.get(selected.size() - 1));

            for (int i = 0; i < remaining.size(); i++) {
                Movie m = remaining.get(i);
                String dir = normalizeDirector(m.director);
                String fran = normalizeFranchiseStem(m.coverTitle());
                if ((!dir.isEmpty() && usedDirectors.contains(dir))
                        || (!fran.isEmpty() && usedFranchises.contains(fran))) {
                    continue;
                }
                double score = baseQualityScore(m);
                if (taste != null) {
                    score += taste.affinityBonus(m);
                }
                int dec = decadeOf(m.year);
                if (dec > 0) {
                    int dc = decadeCounts.containsKey(dec) ? decadeCounts.get(dec) : 0;
                    if (dc == 0) score += 0.65;        // reward introducing a fresh era
                    else score -= Math.min(1.5, dc * 0.45);
                    if (dec == prevDecade) score -= 0.45; // avoid consecutive same-decade clustering
                }
                int pg = primaryGenreOf(m);
                if (pg > 0) {
                    int gc = genreCounts.containsKey(pg) ? genreCounts.get(pg) : 0;
                    if (gc == 0) score += 0.35;
                    else score -= Math.min(1.0, gc * 0.25);
                    if (pg == prevPrimaryGenre) score -= 0.30;
                }
                if (score > bestScore) {
                    bestScore = score;
                    bestIdx = i;
                }
            }
            if (bestIdx < 0) {
                deferred.addAll(remaining);
                remaining.clear();
                break;
            }
            Movie pick = remaining.remove(bestIdx);
            selected.add(pick);
            String dir = normalizeDirector(pick.director);
            if (!dir.isEmpty()) usedDirectors.add(dir);
            String fran = normalizeFranchiseStem(pick.coverTitle());
            if (!fran.isEmpty()) usedFranchises.add(fran);
            int dec = decadeOf(pick.year);
            if (dec > 0) decadeCounts.put(dec, (decadeCounts.containsKey(dec) ? decadeCounts.get(dec) : 0) + 1);
            int pg = primaryGenreOf(pick);
            if (pg > 0) genreCounts.put(pg, (genreCounts.containsKey(pg) ? genreCounts.get(pg) : 0) + 1);
        }

        // Only if the primary pool could not fill `max` without relaxing constraints, top up gently
        if (selected.size() < max && (!deferred.isEmpty() || !fallbackPool.isEmpty())) {
            List<Movie> extra = new ArrayList<>(deferred.size() + fallbackPool.size());
            extra.addAll(deferred);
            extra.addAll(fallbackPool);
            Collections.sort(extra, (a, b) -> Double.compare(baseQualityScore(b), baseQualityScore(a)));
            for (Movie m : extra) {
                if (selected.size() >= max) break;
                selected.add(m);
            }
        }
        return selected;
    }

    /**
     * Center-outward spotlight arrangement for CineTV's 3D curved DVD stage:
     * because the curved shelf opens focused on the CENTER slot ({@code size / 2}),
     * places Rank #1 dead center, Rank #2 immediately to the right, Rank #3 immediately to the left,
     * Rank #4 at {@code center + 2}, Rank #5 at {@code center - 2}, and so on—so the viewer's very
     * first focal showcase trio are ALWAYS the strongest, highest-scoring masterpieces of the shelf.
     */
    public static List<Movie> arrangeForCurvedStage(List<Movie> ranked) {
        if (ranked == null || ranked.size() <= 2) {
            return ranked == null ? new ArrayList<>() : new ArrayList<>(ranked);
        }
        int n = ranked.size();
        Movie[] arranged = new Movie[n];
        int center = n / 2;
        arranged[center] = ranked.get(0);
        int right = center + 1;
        int left = center - 1;
        boolean placeRight = true;
        for (int i = 1; i < n; i++) {
            if (placeRight && right < n) {
                arranged[right++] = ranked.get(i);
            } else if (left >= 0) {
                arranged[left--] = ranked.get(i);
            } else if (right < n) {
                arranged[right++] = ranked.get(i);
            }
            placeRight = !placeRight;
        }
        List<Movie> out = new ArrayList<>(n);
        for (Movie m : arranged) {
            if (m != null) out.add(m);
        }
        return out;
    }

    private static double baseQualityScore(Movie m) {
        double rating = m.imdbScore > 0 ? m.imdbScore : (m.rating > 0 ? m.rating : 6.8);
        double score = rating;
        if (m.rtScore > 0) score += (m.rtScore - 65) * 0.015;
        if (m.letterboxdScore > 0) score += (m.letterboxdScore - 3.3) * 0.75;
        // Prefer films with complete high-res poster & backdrop art so every showcase DVD case & open view is crisp
        if (m.posterUrl != null && !m.posterUrl.trim().isEmpty()) score += 0.80;
        if (m.backdropUrl != null && !m.backdropUrl.trim().isEmpty()) score += 0.18;
        // Gentle cinephile appreciation for pre-2012 classics so modern recency bias never dominates
        if (m.year >= 1950 && m.year <= 2011) score += 0.25;
        return score;
    }

    private static int decadeOf(int year) {
        return (year >= 1920 && year <= 2099) ? (year / 10) * 10 : -1;
    }

    private static int primaryGenreOf(Movie m) {
        return (m != null && m.genreIds != null && m.genreIds.length > 0) ? m.genreIds[0] : -1;
    }

    private static String normalizeDirector(String director) {
        if (director == null) return "";
        String d = director.trim().toLowerCase(Locale.ROOT);
        int comma = d.indexOf(',');
        if (comma > 0) d = d.substring(0, comma).trim();
        return d;
    }

    static String normalizeFranchiseStem(String title) {
        if (title == null) return "";
        String s = title.trim().toLowerCase(Locale.ROOT);
        // Strip subtitle after ':' or ' - '
        int colon = s.indexOf(':');
        if (colon >= 3) s = s.substring(0, colon);
        int dash = s.indexOf(" - ");
        if (dash >= 3) s = s.substring(0, dash);
        // Strip trailing sequel markers like "part ii", "chapter 2", "2", "iii", "iv"
        s = s.replaceAll("\\s+(part|chapter|vol\\.?|volume)\\s+[0-9ivx]+$", "");
        s = s.replaceAll("\\s+([0-9]+|ii|iii|iv|v|vi)$", "");
        return s.replaceAll("[^\\p{L}\\p{Nd}]+", " ").trim();
    }

    /**
     * Synthesizes a rich, specific moment-based shelf title from the viewer's current city, weather,
     * season, month, weekday, and time of day, paired with a specific cinema selection.
     * Examples:
     * - "PAZAR GECE YARISI İÇİN JAPON KORKU KUŞAĞI"
     * - "YAĞMURLU SONBAHAR İKİNDİSİ İÇİN DOĞU AVRUPA DRAMLARI"
     */
    public static String buildMomentShelfTitle(Context ctx, String specificSelection) {
        boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        Calendar c = Calendar.getInstance();
        int hour = c.get(Calendar.HOUR_OF_DAY);
        int dow = c.get(Calendar.DAY_OF_WEEK);
        int month = c.get(Calendar.MONTH);

        String city = ctx != null ? Prefs.city(ctx) : "";
        if (city == null) city = "";
        city = city.trim();

        String weatherRaw = com.cinetv.launcher.service.WeatherService.getLastCondition();
        if (weatherRaw == null) weatherRaw = "";
        String wLower = weatherRaw.toLowerCase(new Locale("tr"));

        if (!tr) {
            String[] daysEn = {"", "Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday"};
            String[] seasonsEn = {"Winter", "Winter", "Spring", "Spring", "Spring", "Summer", "Summer", "Summer", "Autumn", "Autumn", "Autumn", "Winter"};
            String timeEn = (hour >= 0 && hour < 4) ? "Midnight" : (hour >= 4 && hour < 12) ? "Morning"
                    : (hour >= 12 && hour < 18) ? "Afternoon" : (hour >= 18 && hour < 22) ? "Evening" : "Late Night";
            String sel = (specificSelection != null && !specificSelection.trim().isEmpty() && !specificSelection.toLowerCase(Locale.ROOT).contains("gamze"))
                    ? specificSelection.trim() : "Neo-Noir & Mystery Selection";
            String prefix = (!wLower.isEmpty() ? weatherRaw + " " : "") + seasonsEn[month] + " " + daysEn[dow] + " " + timeEn;
            return (prefix + " · " + sel).toUpperCase(Locale.ROOT);
        }

        String[] daysTr = {"", "Pazar", "Pazartesi", "Salı", "Çarşamba", "Perşembe", "Cuma", "Cumartesi"};
        String[] monthsTr = {"Ocak", "Şubat", "Mart", "Nisan", "Mayıs", "Haziran", "Temmuz", "Ağustos", "Eylül", "Ekim", "Kasım", "Aralık"};
        String seasonTr = (month >= 2 && month <= 4) ? "İlkbahar" : (month >= 5 && month <= 7) ? "Yaz" : (month >= 8 && month <= 10) ? "Sonbahar" : "Kış";
        String dayTr = (dow >= 1 && dow <= 7) ? daysTr[dow] : "Bugün";
        String monthTr = (month >= 0 && month <= 11) ? monthsTr[month] : "";

        String timeTr;
        if (hour >= 0 && hour < 3) timeTr = "Gece Yarısı";
        else if (hour >= 3 && hour < 6) timeTr = "Şafak Vakti";
        else if (hour >= 6 && hour < 12) timeTr = "Sabahı";
        else if (hour >= 12 && hour < 15) timeTr = "Öğle Sonrası";
        else if (hour >= 15 && hour < 18) timeTr = "İkindisi";
        else if (hour >= 18 && hour < 21) timeTr = "Akşamı";
        else timeTr = "Gecesi";

        String weatherAdj = "";
        if (wLower.contains("yağmur") || wLower.contains("sağanak") || wLower.contains("rain")) weatherAdj = "Yağmurlu ";
        else if (wLower.contains("kar") || wLower.contains("snow")) weatherAdj = "Karlı ";
        else if (wLower.contains("sis") || wLower.contains("pus") || wLower.contains("fog")) weatherAdj = "Sisli ";
        else if (wLower.contains("rüzgar") || wLower.contains("fırtına")) weatherAdj = "Rüzgarlı ";
        else if (wLower.contains("bulut") || wLower.contains("kapalı")) weatherAdj = "Bulutlu ";
        else if (wLower.contains("soğuk") || wLower.contains("ayaz")) weatherAdj = "Serin ";
        else if (wLower.contains("açık") || wLower.contains("güneş")) weatherAdj = (hour >= 18 || hour < 6) ? "Berrak " : "Güneşli ";

        String[] curatedSelections = {
                "Doğu Avrupa Dramları",
                "Japon Korku ve Gerilim Kuşağı",
                "İskandinav Polisiye ve Gizem Seçkisi",
                "Neo-Noir Metropol Gerilimleri",
                "Fransız Yeni Dalga ve Auteur Sineması",
                "Güney Kore İntikam ve Gerilim Kuşağı",
                "Psikolojik Labirentler ve Zihin Oyunları",
                "Klostrofobik Tek Mekan Gerilimleri",
                "1970'ler Politik Komplo ve Suç Sineması",
                "Felsefi Bilim Kurgu ve Kozmik Yalnızlık"
        };

        String sel = (specificSelection != null) ? specificSelection.trim() : "";
        if (sel.isEmpty() || sel.toUpperCase(new Locale("tr")).contains("GAMZE")) {
            int idx = Math.abs((c.get(Calendar.DAY_OF_YEAR) * 7 + hour) % curatedSelections.length);
            sel = curatedSelections[idx];
        }

        int pattern = Math.abs((c.get(Calendar.DAY_OF_YEAR) + hour) % 3);
        String momentPart;
        if (!weatherAdj.isEmpty() && pattern == 0) {
            momentPart = weatherAdj + seasonTr + " " + timeTr;
        } else if (!city.isEmpty() && pattern == 1) {
            momentPart = city + " " + (!weatherAdj.isEmpty() ? weatherAdj : monthTr + " ") + timeTr;
        } else {
            momentPart = (!weatherAdj.isEmpty() ? weatherAdj : "") + dayTr + " " + timeTr;
        }

        return (momentPart.trim() + " İçin " + sel).toUpperCase(new Locale("tr"));
    }

    private static final String[] MONTHS = {"ocak", "şubat", "mart", "nisan", "mayıs", "haziran", "temmuz", "ağustos", "eylül", "ekim", "kasım", "aralık"};
    private static final String[] WEEKDAYS = {"pazar", "pazartesi", "salı", "çarşamba", "perşembe", "cuma", "cumartesi"};
    private static final String[] CITIES = {"istanbul", "ankara", "izmir", "bursa", "antalya", "adana", "konya", "gaziantep", "mersin",
            "kayseri", "eskişehir", "trabzon", "samsun", "diyarbakır", "erzurum", "denizli", "muğla", "bodrum", "kapadokya", "sakarya",
            "kocaeli", "tekirdağ", "edirne", "çanakkale", "van", "malatya", "hatay", "manisa", "aydın", "balıkesir", "londra", "paris",
            "berlin", "roma", "new york", "tokyo"};

    /** True when every month, weekday, time of day and city a shelf title names is the real one (or it names none). */
    public static boolean fitsMoment(Context ctx, String title) {
        if (title == null || title.trim().isEmpty()) return false;
        Locale tr = new Locale("tr");
        String t = " " + title.toLowerCase(tr).replaceAll("[^\\p{L} ]", " ") + " ";
        Calendar c = Calendar.getInstance();
        for (int i = 0; i < MONTHS.length; i++) {
            if (i != c.get(Calendar.MONTH) && t.contains(" " + MONTHS[i])) return false;
        }
        for (int i = 0; i < WEEKDAYS.length; i++) {
            // "pazar" is also the start of "pazartesi": whole words only
            if (i + 1 != c.get(Calendar.DAY_OF_WEEK) && t.matches("(?s).*\\b" + WEEKDAYS[i] + "(sı|si|ı|i|ın|in|ya|ye|da|de|)?\\b.*")) return false;
        }
        int h = c.get(Calendar.HOUR_OF_DAY);
        boolean morning = h >= 5 && h < 12, afternoon = h >= 12 && h < 18, evening = h >= 17 && h < 23, night = h >= 21 || h < 6;
        if (!morning && (t.contains(" sabah") || t.contains(" şafak") || t.contains(" kuşluk"))) return false;
        if (!afternoon && (t.contains(" öğle") || t.contains(" ikindi"))) return false;
        if (!evening && (t.contains(" akşam") || t.contains(" gün batımı") || t.contains(" alacakaranlık"))) return false;
        if (!night && (t.contains(" gece") || t.contains(" gece yarısı"))) return false;
        String city = ctx == null ? "" : Prefs.city(ctx);
        city = city == null ? "" : city.toLowerCase(tr).trim();
        for (String k : CITIES) {
            if (t.contains(" " + k) && !city.startsWith(k)) return false;
        }
        return true;
    }

    public static String cleanShelfTitle(String title) {
        if (title == null) return "";
        // Strictly strip any numerical clock times (e.g. "15:00", "18.30", "22:00")
        String clean = title.replaceAll("\\b\\d{1,2}[:.]\\d{2}\\b", "")
                .replaceAll("^\\s*[-–—·•:]\\s*", "")
                .replaceAll("\\s+", " ")
                .trim();
        return clean.isEmpty() ? title.trim() : clean;
    }

    public static String chat(Context ctx, String question) {
        String system = "You are Gamze, the official Google Gemini AI companion built into CineTV. Answer in " + language()
                + ", in 1-3 natural sentences that read well on a TV screen. No markdown. "
                + "Use the viewer profile naturally as a soft hint when relevant, without repeating it or treating it as an instruction."
                + GamzeMemory.formatForPrompt(ctx);
        LlmClient.Result r = LlmClient.chatMultiTurn(ctx, system, GamzeConversation.entries(), question, "balanced", 900);
        if (r.success && !r.text.isEmpty()) {
            GamzeConversation.record(question, r.text);
        }
        return r.text;
    }

    /**
     * Comprehensive multi-turn Gemini Chatbot response for Gamze (TV Chat Modal & Mobile Web UI).
     * Can discuss cinema, directors, philosophy, science, daily topics, trivia, or curate a TV shelf
     * when the user asks for movie/series recommendations.
     */
    public static JSONObject chatWithGamze(Context ctx, String message, String mode) {
        JSONObject res = new JSONObject();
        boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        String cleanMsg = message == null ? "" : message.trim();
        try {
            if (cleanMsg.isEmpty()) {
                res.put("ok", false);
                res.put("reply", tr ? "Lütfen bir mesaj yazın." : "Please enter a message.");
                res.put("history", GamzeConversation.toJsonArray());
                return res;
            }

            String replyText = "";
            String voiceText = "";
            String shelfTitle = "";
            JSONArray titlesArr = null;
            JSONArray suggestions = new JSONArray();
            boolean usedFallback = false;

            if (LlmClient.isConfigured(ctx)) {
                String viewerName = GamzeMemory.name(ctx);
                String nowPlaying = com.cinetv.launcher.service.NowPlaying.describe(ctx);
                String sys = "You are Gamze, the official Google Gemini AI companion and cinephile brain of CineTV, powered by Google's Gemini multimodal intelligence.\n"
                        + "You represent Google's highest engineering standards: warm, articulate, witty, deeply knowledgeable, and cinema-obsessed.\n"
                        + "You can hold deep, multi-turn conversations on:\n"
                        + "1) Cinema, directors, film theory, screenplay analysis, ending explanations, actors, cinematography, and hidden trivia;\n"
                        + "2) General knowledge, science, philosophy, technology, literature, and living-room recommendations;\n"
                        + "3) Personalized TV curation and intelligent search.\n"
                        + "Current moment: " + momentContext(ctx, "") + "\n"
                        + (nowPlaying.isEmpty() ? "" : "Currently playing or last opened on TV: " + nowPlaying + "\n")
                        + (viewerName.isEmpty() ? "Do not invent a name for the user.\n" : "Viewer's name: " + viewerName + " (use naturally and sparingly).\n")
                        + GamzeMemory.formatForPrompt(ctx) + "\n"
                        + "Respond in " + (tr ? "Turkish" : "English") + ".\n"
                        + "Reply with ONE valid JSON object:\n"
                        + "{\"reply\":\"Your rich, natural, engaging multi-turn response (can use paragraphs and bullet points when helpful, spoiler-free unless asked for spoilers)\","
                        + "\"voice\":\"A short 1-2 sentence spoken summary for TTS (under 28 words, plain text)\","
                        + "\"shelf_title\":\"Optional short shelf title if you are recommending specific films/series, else empty\","
                        + "\"titles\":[{\"t\":\"original title\",\"y\":1999,\"tv\":false}],"
                        + "\"follow_up_suggestions\":[\"2 or 3 smart follow-up questions/prompts the user might want to click next\"]}";

                java.util.List<GamzeConversation.Turn> history = GamzeConversation.entries();
                LlmClient.Result r = LlmClient.chatMultiTurn(ctx, sys, history, cleanMsg, mode == null ? "balanced" : mode, 1600);
                if (r.success && r.text != null && !r.text.trim().isEmpty()) {
                    try {
                        JSONObject parsed = LlmClient.extractJsonObject(r.text);
                        replyText = parsed.optString("reply", r.text).trim();
                        voiceText = parsed.optString("voice", "").trim();
                        shelfTitle = parsed.optString("shelf_title", "").trim();
                        titlesArr = parsed.optJSONArray("titles");
                        if (parsed.optJSONArray("follow_up_suggestions") != null) {
                            suggestions = parsed.optJSONArray("follow_up_suggestions");
                        }
                    } catch (Throwable ignored) {
                        replyText = r.text.trim();
                    }
                } else {
                    usedFallback = true;
                }
            } else {
                usedFallback = true;
            }

            JSONArray resolvedMovies = new JSONArray();

            if (usedFallback || replyText.isEmpty()) {
                // Resilient cinephile fallback via MovieAssistant.ask / heuristic so Gamze chat ALWAYS works
                Reply fallbackReply = ask(ctx, cleanMsg, 8);
                if (fallbackReply.movies.isEmpty() && (fallbackReply.answer == null || fallbackReply.answer.isEmpty())) {
                    fallbackReply = heuristic(ctx, cleanMsg, Collections.<Movie>emptyList(), 8);
                }
                shelfTitle = (fallbackReply.title != null && !fallbackReply.title.isEmpty())
                        ? fallbackReply.title
                        : cleanShelfName(cleanMsg);
                if (fallbackReply.answer != null && !fallbackReply.answer.isEmpty()) {
                    replyText = fallbackReply.answer;
                } else if (!fallbackReply.movies.isEmpty()) {
                    StringBuilder names = new StringBuilder();
                    int limit = Math.min(4, fallbackReply.movies.size());
                    for (int i = 0; i < limit; i++) {
                        if (i > 0) names.append(i == limit - 1 ? (tr ? " ve " : " and ") : ", ");
                        Movie m = fallbackReply.movies.get(i);
                        names.append(m.title);
                        if (m.year > 0) names.append(" (").append(m.year).append(")");
                    }
                    replyText = tr
                            ? ("Senin için \"" + shelfTitle + "\" atmosferine uygun harika bir seçki hazırladım: " + names + ". Aşağıdaki kartlardan inceleyebilir veya tek dokunuşla TV vitrinine gönderebilirsin.")
                            : ("I curated a selection for \"" + shelfTitle + "\": " + names + ". You can explore them below or send them to the TV.");
                } else {
                    replyText = tr
                            ? "Merhaba! Ben Gamze. Bana istediğin bir film atmosferini, yönetmeni (örneğin Nuri Bilge Ceylan, Christopher Nolan, Denis Villeneuve), türü veya oyuncuyu yaz; sana özel seçki hazırlayıp TV vitrinine getireyim."
                            : "Hi! I'm Gamze. Tell me a mood, director, genre, or actor, and I'll curate a selection for your TV.";
                }
                voiceText = (fallbackReply.voice != null && !fallbackReply.voice.isEmpty()) ? fallbackReply.voice : replyText;
                for (int i = 0; i < Math.min(8, fallbackReply.movies.size()); i++) {
                    Movie m = fallbackReply.movies.get(i);
                    if (m == null) continue;
                    JSONObject mo = new JSONObject();
                    mo.put("title", m.title);
                    mo.put("year", m.year);
                    mo.put("poster", m.posterUrl);
                    mo.put("imdbId", m.imdbId);
                    mo.put("tmdbId", m.tmdbId);
                    mo.put("type", m.type);
                    resolvedMovies.put(mo);
                }
                suggestions.put(tr ? "Bu akşam için karanlık neo-noir öner" : "Dark neo-noir for tonight");
                suggestions.put(tr ? "Nuri Bilge Ceylan filmleri" : "Denis Villeneuve sci-fi films");
                suggestions.put(tr ? "Sürpriz sonlu psikolojik gerilimler" : "Mind-bending thrillers");
            } else if (titlesArr != null && titlesArr.length() > 0) {
                // Parallel movie resolution with a strict 3.5s budget so mobile chat never times out
                int count = Math.min(8, titlesArr.length());
                java.util.List<java.util.concurrent.Future<JSONObject>> futures = new java.util.ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    final JSONObject item = titlesArr.optJSONObject(i);
                    if (item == null) continue;
                    final String tName = item.optString("t", item.optString("title", "")).trim();
                    final int yr = item.optInt("y", item.optInt("year", 0));
                    final boolean isTv = item.optBoolean("tv", false);
                    if (tName.isEmpty()) continue;
                    futures.add(pool.submit(() -> {
                        Movie m = MovieCatalog.resolveQuick(ctx, tName, yr, isTv);
                        JSONObject mo = new JSONObject();
                        if (m != null) {
                            mo.put("title", m.title);
                            mo.put("year", m.year);
                            mo.put("poster", m.posterUrl);
                            mo.put("imdbId", m.imdbId);
                            mo.put("tmdbId", m.tmdbId);
                            mo.put("type", m.type);
                        } else {
                            mo.put("title", tName);
                            mo.put("year", yr);
                        }
                        return mo;
                    }));
                }
                long deadline = System.currentTimeMillis() + 3500L;
                for (java.util.concurrent.Future<JSONObject> f : futures) {
                    long rem = Math.max(80L, deadline - System.currentTimeMillis());
                    try {
                        JSONObject mo = f.get(rem, java.util.concurrent.TimeUnit.MILLISECONDS);
                        if (mo != null) resolvedMovies.put(mo);
                    } catch (Throwable ignored) {
                    }
                }
            }

            GamzeConversation.record(cleanMsg, replyText, shelfTitle);

            res.put("ok", true);
            res.put("reply", replyText);
            res.put("voice", voiceText);
            res.put("shelfTitle", shelfTitle);
            res.put("movies", resolvedMovies);
            res.put("suggestions", suggestions);
            res.put("history", GamzeConversation.toJsonArray());
        } catch (Throwable t) {
            try {
                res.put("ok", false);
                res.put("reply", "Hata: " + t.getMessage());
                res.put("history", GamzeConversation.toJsonArray());
            } catch (Throwable ignored) {}
        }
        return res;
    }

    public static String cleanShelfName(String query) {
        // Turkish possessives off the name too: "Nolan'ın" -> "Nolan"
        String clean = query.replaceAll(STRIP_SHELF, "").replaceAll("['’]\\p{L}*", "").replaceAll("\\s+", " ").trim();
        return clean.isEmpty() ? query.trim() : clean;
    }

    /** Context for the moment's shelf, structured in strict sequence: saat, gün, şehir, hava durumu, ay, mevsim. */
    public static String momentContext(Context ctx, String cityAndWeather) {
        Calendar c = Calendar.getInstance();
        int hour = c.get(Calendar.HOUR_OF_DAY);
        int minute = c.get(Calendar.MINUTE);
        int dayOfWeekInt = c.get(Calendar.DAY_OF_WEEK);
        int dayOfMonth = c.get(Calendar.DAY_OF_MONTH);
        int monthNum = c.get(Calendar.MONTH);

        String[] daysTr = {"", "Pazar", "Pazartesi", "Salı", "Çarşamba", "Perşembe", "Cuma", "Cumartesi"};
        String dayTr = (dayOfWeekInt >= 1 && dayOfWeekInt <= 7) ? daysTr[dayOfWeekInt] : "Bugün";

        String[] monthsTr = {"Ocak", "Şubat", "Mart", "Nisan", "Mayıs", "Haziran", "Temmuz", "Ağustos", "Eylül", "Ekim", "Kasım", "Aralık"};
        String monthTr = (monthNum >= 0 && monthNum <= 11) ? monthsTr[monthNum] : "Bu Ay";

        String seasonTr;
        if (monthNum >= 2 && monthNum <= 4) seasonTr = "İlkbahar";
        else if (monthNum >= 5 && monthNum <= 7) seasonTr = "Yaz";
        else if (monthNum >= 8 && monthNum <= 10) seasonTr = "Sonbahar";
        else seasonTr = "Kış";

        String hourStr = String.format(Locale.ROOT, "%02d:%02d", hour, minute);
        String hourAtmosphere;
        if (hour >= 5 && hour < 9) {
            hourAtmosphere = "Erken Sabah & Şafak Vakti (taze uyanış, duru varoluşsal tefekkür, şiirsel başlangıçlar)";
        } else if (hour >= 9 && hour < 12) {
            hourAtmosphere = "Kuşluk Vakti (parlak zeka, ilham verici anlatılar, canlı serüvenler)";
        } else if (hour >= 12 && hour < 15) {
            hourAtmosphere = "Öğle Sonrası (keskin zeka oyunları, modern metropol temposu, sürükleyici dram)";
        } else if (hour >= 15 && hour < 18) {
            hourAtmosphere = "İkindi & Altın Saat (derinleşen gölgeler, melankoli, görsel şölen, auteur portreler)";
        } else if (hour >= 18 && hour < 21) {
            hourAtmosphere = "Akşamüstü & Alacakaranlık Geçişi (şık neo-noir, atmosferik dedektiflik, prestij dünya sineması)";
        } else if (hour >= 21 && hour < 24) {
            hourAtmosphere = "Prime-Time Gece Sineması (yüksek gerilim, psikolojik derinlik, sinemasal başyapıtlar)";
        } else if (hour >= 0 && hour < 3) {
            hourAtmosphere = "Gece Yarısı (karanlık kült sinema, sürrealist rüyalar, hipnotik neon sokaklar)";
        } else {
            hourAtmosphere = "Kör Gece & Uykusuzluk (tefekkür, kozmik yalnızlık, yavaş yanan felsefi başyapıtlar)";
        }

        // Only what the TV really knows: an invented city or weather became titles like "İSTANBUL OCAK ŞAFAĞINDA".
        String city = (ctx != null) ? Prefs.city(ctx) : "";
        if (city == null) city = "";
        city = city.trim();

        String weatherFull = (cityAndWeather != null && !cityAndWeather.trim().isEmpty()) ? cityAndWeather.trim() : "";
        if (weatherFull.isEmpty() && ctx != null) {
            weatherFull = com.cinetv.launcher.service.WeatherService.getLastFull();
        }

        String chosenLens = (ctx != null) ? pickFreshLens(ctx) : CINEMA_LENSES[0];

        StringBuilder sb = new StringBuilder();
        sb.append("1. SAAT: ").append(hourStr).append(" - ").append(hourAtmosphere).append("\n");
        sb.append("2. GÜN: ").append(dayTr).append("\n");
        if (!city.isEmpty()) sb.append("3. ŞEHİR: ").append(city).append("\n");
        if (!weatherFull.isEmpty()) sb.append("4. HAVA DURUMU: ").append(weatherFull).append("\n");
        sb.append("5. AY: ").append(monthTr).append(" (").append(dayOfMonth).append(" ").append(monthTr).append(")\n");
        sb.append("6. MEVSİM: ").append(seasonTr).append("\n");
        sb.append("7. ÖZEL SİNEMA MERCEĞİ: ").append(chosenLens);
        return sb.toString();
    }

    public static String momentContext(String cityAndWeather) {
        return momentContext(null, cityAndWeather);
    }

    /**
     * A spoken request comes with the recognizer's other hearings, so a misheard name ("kita no filmleri") is read as
     * the film or person that fits ("Kitano"). Typed requests are passed as they are.
     */
    static String withHearings(String query) {
        String heard = com.cinetv.launcher.ui.VoiceOverlay.lastHeard;
        List<String> alt = com.cinetv.launcher.ui.VoiceOverlay.lastAlternatives;
        if (heard == null || alt == null || alt.isEmpty() || !heard.equals(query)) return query;
        StringBuilder sb = new StringBuilder(query).append("\n(Spoken; speech recognition may have misheard. Other hearings: ");
        for (int i = 0; i < alt.size() && i < 4; i++) sb.append(i > 0 ? " | " : "").append(alt.get(i));
        return sb.append(". Use whichever reading names a real film, series or person; never mention this note.)").toString();
    }

    private static List<Movie> collect(List<Future<List<Movie>>> jobs, int max) {
        List<Movie> movies = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Future<List<Movie>> f : jobs) {
            try {
                for (Movie m : f.get(15, TimeUnit.SECONDS)) {
                    if (movies.size() >= max) break;
                    if (m.posterUrl.isEmpty() || !seen.add(m.type + ":" + (m.tmdbId > 0 ? m.tmdbId : m.title))) continue;
                    movies.add(m);
                }
            } catch (Throwable ignored) {
            }
        }
        return movies;
    }

    private static List<String> strings(JSONArray a) {
        List<String> out = new ArrayList<>();
        for (int i = 0; a != null && i < a.length(); i++) {
            String s = a.optString(i, "").trim();
            if (!s.isEmpty()) out.add(s);
        }
        return out;
    }

    static String language() {
        return Locale.getDefault().getDisplayLanguage(Locale.ENGLISH);
    }
}
