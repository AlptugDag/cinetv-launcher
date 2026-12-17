package com.cinetv.launcher.ai;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Pure, testable conversational phrasing engine for Gamze (CineTV's voice companion).
 * Gives the TTS engine rich, natural, non-repetitive Turkish and English dialogue across
 * time-of-day greetings, DVD case openings, room theme switches, shelf browsing, screensaver
 * wake-ups, and thinking fillers — guarded by per-category anti-repeat buffers and cooldowns.
 */
public final class VoiceCompanion {

    private static final int RING_SIZE = 6;
    private static final Map<String, Deque<Integer>> RECENT = new HashMap<>();
    private static final Map<String, Long> LAST_SPOKEN_MS = new HashMap<>();
    private static int saltCounter = 1;

    private VoiceCompanion() {}

    /** Resets anti-repeat memory and cooldowns (primarily for deterministic unit tests). */
    public static synchronized void resetState() {
        RECENT.clear();
        LAST_SPOKEN_MS.clear();
        saltCounter = 1;
    }

    /** Returns true if enough time has passed since the last utterance in {@code category}. */
    public static synchronized boolean canSpeak(String category, long nowMs, long cooldownMs) {
        if (category == null) return true;
        Long prev = LAST_SPOKEN_MS.get(category);
        if (prev != null && (nowMs - prev) < cooldownMs) return false;
        LAST_SPOKEN_MS.put(category, nowMs);
        return true;
    }

    /** Picks a non-repeating index from {@code 0..length-1}, remembering the last {@value #RING_SIZE} picks. */
    public static synchronized int pickNonRepeating(String category, int length, long seed) {
        if (length <= 1) return 0;
        Deque<Integer> hist = RECENT.get(category);
        if (hist == null) {
            hist = new ArrayDeque<>();
            RECENT.put(category, hist);
        }
        int cap = Math.min(RING_SIZE, length - 1);
        int base = (int) Math.abs((seed + (saltCounter++ * 31L)) % length);
        for (int off = 0; off < length; off++) {
            int cand = (base + off) % length;
            if (!hist.contains(cand)) {
                hist.addLast(cand);
                while (hist.size() > cap) hist.removeFirst();
                return cand;
            }
        }
        hist.clear();
        hist.addLast(base);
        return base;
    }

    public static String greeting(int hour, String userName, boolean turkish) {
        String name = userName == null ? "" : userName.trim();
        long seed = System.nanoTime() ^ (hour * 131L);
        if (turkish) {
            String salute;
            String[] pool;
            if (hour >= 5 && hour < 12) {
                salute = "Günaydın";
                pool = new String[]{
                        "Güne hafif bir film ya da belgeselle başlamak ister misin?",
                        "Taze vitrin hazır, kahven yanındaysa birlikte seçelim.",
                        "Bugün için rafları parlattım, aklında bir tür varsa söylemen yeter.",
                        "Harika bir sabah! İzlemek istediğin bir şey olursa bana seslen.",
                        "Yeni gün, yeni hikâyeler. Vitrin seni bekliyor."
                };
            } else if (hour >= 12 && hour < 18) {
                salute = "İyi günler";
                pool = new String[]{
                        "Öğleden sonra molası için harika filmler dizdim.",
                        "Vitrin taptaze, ne izlemek istersen hemen bulabilirim.",
                        "Kısa bir mola mı yoksa uzun bir sinema keyfi mi? Söylemen yeterli.",
                        "Bugünün seçkisi hazır, kutulara göz atmak ister misin?",
                        "Aklında bir oyuncu ya da yönetmen varsa hemen rafları tarayayım."
                };
            } else if (hour >= 18 && hour < 23) {
                salute = "İyi akşamlar";
                pool = new String[]{
                        "Bu akşam sinema havası var, vitrini senin için hazırladım.",
                        "Işıkları biraz kısalım mı? Akşamın filmi rafta seni bekliyor.",
                        "Günün yorgunluğunu atacak harika seçimlerim var, ne dersin?",
                        "Akşam keyfi başlasın! Aklındaki filmi söyle, hemen çıkarayım.",
                        "Bu gece hangi dünyaya yolculuk yapıyoruz? Söylemen yeter."
                };
            } else {
                salute = "İyi geceler";
                pool = new String[]{
                        "Gece yarısı sineması için tam vakit, vitrin hazır.",
                        "Sessiz bir gece ve unutulmaz bir film... Sana özel seçkiler dizdim.",
                        "Uykun yoksa sürükleyici bir hikâye bulabilirim.",
                        "Gece kuşları için en iyi klasikleri öne çıkardım.",
                        "Bu saatte iyi bir film gibisi yok, hangisini açalım?"
                };
            }
            if (!name.isEmpty()) salute = salute + " " + name;
            return salute + ". " + pool[pickNonRepeating("greet_tr_" + (hour / 6), pool.length, seed)];
        }
        String salute = hour >= 5 && hour < 12 ? "Good morning"
                : hour >= 12 && hour < 18 ? "Good afternoon"
                : hour >= 18 && hour < 23 ? "Good evening" : "Late night cinema";
        String[] pool = {
                "The shelf is gleaming and ready whenever you want a recommendation.",
                "Just tell me the mood you are in and I will pull the right case.",
                "Fresh titles are lined up on the shelf. What shall we watch?",
                "Pick any case on the shelf, or ask me for something unexpected.",
                "Ready for movie night? Say a genre, director, or feeling."
        };
        String head = name.isEmpty() ? salute : salute + " " + name;
        return head + ". " + pool[pickNonRepeating("greet_en", pool.length, seed)];
    }

    /** Converts an ALL-CAPS display showcase title into natural sentence-cased text so TTS reads it smoothly. */
    public static String formatTitleForSpeech(String rawTitle, boolean turkish) {
        if (rawTitle == null) return "";
        String t = rawTitle
                .replace("·", ", ")
                .replace("•", ", ")
                .replace("…", "")
                .replaceAll("\\s+", " ")
                .trim();
        if (t.isEmpty()) return "";
        // Strip transient loading titles so TTS never reads "hazırlanıyor" as a real showcase name
        String lowerCheck = t.toLowerCase(turkish ? new Locale("tr") : Locale.ROOT);
        if (lowerCheck.contains("hazırlanıyor") || lowerCheck.contains("derleniyor")
                || lowerCheck.contains("is coming") || lowerCheck.contains("collecting")
                || lowerCheck.contains("curating")) {
            return "";
        }
        Locale loc = turkish ? new Locale("tr") : Locale.ROOT;
        boolean mostlyUpper = t.equals(t.toUpperCase(loc)) && t.length() > 3;
        if (mostlyUpper) {
            String lower = t.toLowerCase(loc);
            t = lower.substring(0, 1).toUpperCase(loc) + lower.substring(1);
        }
        return t;
    }

    /** Startup greeting that also introduces the active curated showcase title aloud. */
    public static String greetingWithShelf(int hour, String userName, String shelfTitle, boolean turkish) {
        String cleanShelf = formatTitleForSpeech(shelfTitle, turkish);
        if (cleanShelf.isEmpty()) {
            return greeting(hour, userName, turkish);
        }
        String name = userName == null ? "" : userName.trim();
        long seed = System.nanoTime() ^ (hour * 131L) ^ cleanShelf.hashCode();
        if (turkish) {
            String salute = (hour >= 5 && hour < 12) ? "Günaydın"
                    : (hour >= 12 && hour < 18) ? "İyi günler"
                    : (hour >= 18 && hour < 23) ? "İyi akşamlar" : "İyi geceler";
            if (!name.isEmpty()) salute = salute + " " + name;
            String[] tails = {
                    cleanShelf + " vitrinde seni bekliyor.",
                    "Senin için hazırladığım vitrin: " + cleanShelf + ".",
                    "Bugünün vitrini hazır: " + cleanShelf + ".",
                    "Vitrin hazır: " + cleanShelf + ". Keyifli seyirler."
            };
            return salute + ". " + tails[pickNonRepeating("greet_shelf_tr", tails.length, seed)];
        }
        String salute = (hour >= 5 && hour < 12) ? "Good morning"
                : (hour >= 12 && hour < 18) ? "Good afternoon"
                : (hour >= 18 && hour < 23) ? "Good evening" : "Late night cinema";
        String head = name.isEmpty() ? salute : salute + " " + name;
        String[] tails = {
                "Your showcase is ready: " + cleanShelf + ".",
                "On the shelf now: " + cleanShelf + ".",
                "Freshly curated for you: " + cleanShelf + "."
        };
        return head + ". " + tails[pickNonRepeating("greet_shelf_en", tails.length, seed)];
    }

    /** Short, natural spoken announcement when a new curated, refreshed, or genre showcase loads. */
    public static String shelfAnnouncement(String shelfTitle, boolean turkish) {
        String cleanShelf = formatTitleForSpeech(shelfTitle, turkish);
        if (cleanShelf.isEmpty()) return "";
        long seed = System.nanoTime() ^ cleanShelf.hashCode();
        if (turkish) {
            String[] pool = {
                    cleanShelf + " vitrinde hazır.",
                    "Yeni vitrin: " + cleanShelf + ".",
                    "Şimdi vitrinde: " + cleanShelf + ".",
                    cleanShelf + " seni bekliyor."
            };
            return pool[pickNonRepeating("shelf_tr", pool.length, seed)];
        }
        String[] pool = {
                "Now on the shelf: " + cleanShelf + ".",
                "New showcase ready: " + cleanShelf + ".",
                cleanShelf + " is lined up on the shelf."
        };
        return pool[pickNonRepeating("shelf_en", pool.length, seed)];
    }

    public static String dvdOpened(String title, String year, double rating, boolean turkish) {
        String cleanTitle = title == null ? "" : title.trim();
        int yr = 0;
        if (year != null && year.length() >= 4) {
            try { yr = Integer.parseInt(year.substring(0, 4)); } catch (Throwable ignored) {}
        }
        long seed = System.nanoTime() ^ cleanTitle.hashCode();
        if (turkish) {
            if (rating >= 8.2) {
                String[] pool = {
                        cleanTitle + ", gerçek bir başyapıt! İzlemeye hazır mısın?",
                        "Harika gözün var, " + cleanTitle + " izleyicilerden tam not almış bir film.",
                        cleanTitle + " kutusu açıldı. Bu puanla asla pişman etmez.",
                        "Efsane bir seçim: " + cleanTitle + ". Başlatmak için tamam tuşuna basman yeter."
                };
                return pool[pickNonRepeating("dvd_hi_tr", pool.length, seed)];
            }
            if (yr > 1920 && yr <= 1992) {
                String[] pool = {
                        yr + " yapımı unutulmaz bir klasik: " + cleanTitle + ".",
                        "Eski toprak sinema gibisi yok, " + cleanTitle + " hâlâ çok güçlü.",
                        cleanTitle + " ile nostaljik bir akşam! Hazırsan başlatalım."
                };
                return pool[pickNonRepeating("dvd_cls_tr", pool.length, seed)];
            }
            String[] pool = {
                    cleanTitle + " kutusunu açtım. İstersen hemen oynatalım.",
                    "Bakalım " + cleanTitle + " bu akşama nasıl yakışacak.",
                    cleanTitle + ", güzel bir tercih. Detaylara göz at, hazırsan başlatalım.",
                    "Kutu elimizde: " + cleanTitle + ". Keyifli seyirler şimdiden!",
                    cleanTitle + " ilgini çekti demek, hemen başlatmaya hazır."
            };
            return pool[pickNonRepeating("dvd_gen_tr", pool.length, seed)];
        }
        if (rating >= 8.2) {
            String[] pool = {
                    cleanTitle + " is an acclaimed classic. Ready to press play?",
                    "Superb pick! " + cleanTitle + " is rated among the very best.",
                    "Opening " + cleanTitle + ". You cannot go wrong with this one."
            };
            return pool[pickNonRepeating("dvd_hi_en", pool.length, seed)];
        }
        String[] pool = {
                "Opened " + cleanTitle + ". Press OK whenever you are ready to watch.",
                cleanTitle + " looks tempting tonight. Shall we start it?",
                "Good eye on " + cleanTitle + ". Enjoy the show!"
        };
        return pool[pickNonRepeating("dvd_gen_en", pool.length, seed)];
    }

    public static String themeChanged(String themeId, boolean turkish) {
        String id = themeId == null ? "glass" : themeId.toLowerCase(Locale.ROOT);
        long seed = System.nanoTime() ^ id.hashCode();
        if (turkish) {
            String[] pool;
            switch (id) {
                case "closet":
                    pool = new String[]{
                            "Kirli beyaz galeri raflarına geçtik, koleksiyon şimdi çok daha ferah.",
                            "Film Dolabı hazır, aydınlık müze atmosferi harika durdu.",
                            "Tertemiz kirli beyaz raflar! Arşivin gerçekten göz alıcı görünüyor."
                    };
                    break;
                case "cinema":
                    pool = new String[]{
                            "Sinema salonuna hoş geldin, kadife perdeler açıldı.",
                            "Gerçek salon havası! Mısırın hazırsa gösterim başlasın.",
                            "Sıcak sahne ışıkları ve kadife atmosferi devrede."
                    };
                    break;
                case "neon":
                    pool = new String[]{
                            "Neon gece moduna geçtik, şehir ışıkları ekranı sardı.",
                            "Tokyo gecesi atmosferi hazır, renkler capcanlı parlıyor.",
                            "Neon parıltılar açıldı, bu gece tarzımız çok keskin."
                    };
                    break;
                case "metal":
                    pool = new String[]{
                            "Fırçalanmış titanyum salona geçtik, sade ve çok şık.",
                            "Metalik stüdyo hazır, her detay keskin ve parlak."
                    };
                    break;
                case "redcarpet":
                    pool = new String[]{
                            "Kırmızı halı serildi, gala gecesine hazırız!",
                            "Prömiyer atmosferi açıldı, altın ışıklar harika görünüyor."
                    };
                    break;
                default:
                    pool = new String[]{
                            "Sıvı cam atmosferine geçtik, her şey kristal gibi parlıyor.",
                            "Optik cam salonu hazır, ışık yansımaları harika duruyor."
                    };
                    break;
            }
            return pool[pickNonRepeating("theme_tr_" + id, pool.length, seed)];
        }
        switch (id) {
            case "closet": return "Welcome to the off-white Film Closet gallery. Everything looks crisp and bright.";
            case "cinema": return "Stepping into the grand Cinema Hall. Velvet curtains are up.";
            case "neon": return "Neon Night is glowing. Enjoy the electric atmosphere.";
            case "metal": return "Brushed titanium studio mode active. Sleek and razor sharp.";
            case "redcarpet": return "Red Carpet gala lights are on. Premiere night awaits.";
            default: return "Liquid Glass atrium is live, shimmering with crystal depth.";
        }
    }

    public static String screensaverWoke(boolean turkish) {
        long seed = System.nanoTime();
        if (turkish) {
            String[] pool = {
                    "Tekrar hoş geldin! Nerede kalmıştık?",
                    "Ben buradayım, izlemek istediğin bir şey var mı?",
                    "Hoş geldin, vitrin hâlâ taptaze seni bekliyor.",
                    "Sinema molası bitti mi? Hemen yeni bir film seçebiliriz."
            };
            return pool[pickNonRepeating("wake_tr", pool.length, seed)];
        }
        String[] pool = {
                "Welcome back! Ready to pick up where we left off?",
                "Good to see you again. What are we watching?",
                "The shelf is awake and ready whenever you are."
        };
        return pool[pickNonRepeating("wake_en", pool.length, seed)];
    }

    public static String thinkingFiller(String query, boolean turkish) {
        String q = query == null ? "" : query.toLowerCase(new Locale("tr"));
        long seed = System.nanoTime() ^ q.hashCode();
        if (turkish) {
            if (q.matches(".*\\b(aç|oynat|başlat|izle)\\b.*")) {
                String[] launchPool = {"Tamam, hemen açıyorum.", "Başlatıyorum, bir saniye.", "Anlaşıldı, hemen getiriyorum."};
                return launchPool[pickNonRepeating("fill_launch_tr", launchPool.length, seed)];
            }
            String[] pool = {
                    "Hemen bakıyorum.", "Bir saniye, rafları tarıyorum.", "Hmm, güzel soru, hemen bakayım.",
                    "Şuna bir göz atayım.", "Harika fikir, hemen buluyorum.", "Tamamdır, senin için araştırıyorum.",
                    "Merak ettim ben de, bir saniye."
            };
            return pool[pickNonRepeating("fill_tr", pool.length, seed)];
        }
        String[] pool = {"On it, one moment.", "Let me check the vault.", "Great question, looking now.", "Just a second."};
        return pool[pickNonRepeating("fill_en", pool.length, seed)];
    }

    /** Spontaneous friendly movie remark when the viewer rests on a focused shelf DVD case. */
    public static String proactiveShelfRemark(String movieTitle, String shelfTitle, double rating, boolean turkish) {
        String title = movieTitle == null ? "" : movieTitle.trim();
        if (title.isEmpty()) return "";
        long seed = System.nanoTime() ^ title.hashCode();
        if (turkish) {
            if (rating >= 8.2) {
                String[] pool = {
                        title + " gerçekten güçlü bir seçim, gözün onda kalmış gibi görünüyor.",
                        title + " yüksek puanıyla vitrinin yıldızlarından biri, açmamı ister misin?",
                        title + ", izleyenlerin çok sevdiği bir başyapıt. Hazırsan kutuyu açalım."
                };
                return pool[pickNonRepeating("dwell_hi_tr", pool.length, seed)];
            }
            String[] pool = {
                    title + " ilgini çektiyse kutuyu açıp fragmanına bakabiliriz.",
                    "Bakıyorum " + title + " üzerinde durdun, bu akşama çok yakışabilir.",
                    title + " güzel bir tercih gibi duruyor, detaylarına göz atalım mı?",
                    "İstersen " + title + " filmini açabilir ya da buna benzer yenilerini bulabilirim."
            };
            return pool[pickNonRepeating("dwell_gen_tr", pool.length, seed)];
        }
        if (rating >= 8.2) {
            String[] pool = {
                    title + " is a standout favorite on this shelf. Shall we open the case?",
                    "Great eye — " + title + " is one of the highest-rated picks here."
            };
            return pool[pickNonRepeating("dwell_hi_en", pool.length, seed)];
        }
        String[] pool = {
                title + " looks tempting — press OK if you want to peek inside the case.",
                "Considering " + title + "? We can open it or find similar titles anytime."
        };
        return pool[pickNonRepeating("dwell_gen_en", pool.length, seed)];
    }
}
