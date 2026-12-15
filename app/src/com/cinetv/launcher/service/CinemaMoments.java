package com.cinetv.launcher.service;

import android.content.Context;

import com.cinetv.launcher.R;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * The screensaver's film moments: a still from the film, one of its lines and its tagline.
 * Features 105+ curated world-cinema masterworks plus multi-page dynamic TMDB rotation so
 * the Aerial screensaver stays endlessly varied without falling into repetition.
 */
public final class CinemaMoments {

    public interface DynamicCallback {
        void onMoments(List<Moment> moments);
    }

    public static final class Moment {
        public final String film;
        public final int year;
        public final String imdbId;
        public final String fallbackTagline;
        public final String quote;

        public Moment(String film, int year, String imdbId, String fallbackTagline, String quote) {
            this.film = film != null ? film : "";
            this.year = year;
            this.imdbId = imdbId != null ? imdbId.trim() : "";
            this.fallbackTagline = fallbackTagline != null ? fallbackTagline : "";
            this.quote = quote != null ? quote : "";
        }

        Moment(String[] film, String quote) {
            this(film[0], Integer.parseInt(film[1]), film[2], film[3], quote);
        }

        /** Canonical identity key used to deduplicate moments and track screensaver history. */
        public String canonicalKey() {
            if (imdbId != null && !imdbId.isEmpty()) {
                return imdbId.toLowerCase(Locale.ROOT);
            }
            return film.toLowerCase(Locale.ROOT).trim() + "|" + year;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Moment)) return false;
            return canonicalKey().equals(((Moment) o).canonicalKey());
        }

        @Override
        public int hashCode() {
            return canonicalKey().hashCode();
        }
    }

    /** Core timeless cinema moments with localized quotes. */
    static final String[][] FILMS = {
            {"Blade Runner", "1982", "tt0083658", "Man has made his match... now it's his problem."},
            {"Interstellar", "2014", "tt0816692", "Mankind was born on Earth. It was never meant to die here."},
            {"Inception", "2010", "tt1375666", "Your mind is the scene of the crime."},
            {"The Matrix", "1999", "tt0133093", "Welcome to the Real World."},
            {"Dune", "2021", "tt1160419", "Beyond fear, destiny awaits."},
            {"The Dark Knight", "2008", "tt0468569", "Welcome to a world without rules."},
            {"2001: A Space Odyssey", "1968", "tt0062622", "An epic drama of adventure and exploration."},
            {"Casablanca", "1942", "tt0034583", "They had a date with fate in Casablanca!"},
            {"The Godfather", "1972", "tt0068646", "An offer you can't refuse."},
            {"Forrest Gump", "1994", "tt0109830", "The world will never be the same once you've seen it through the eyes of Forrest Gump."},
            {"The Shawshank Redemption", "1994", "tt0111161", "Fear can hold you prisoner. Hope can set you free."},
            {"Fight Club", "1999", "tt0137523", "Mischief. Mayhem. Soap."},
            {"Gladiator", "2000", "tt0172495", "A hero will rise."},
            {"Star Wars", "1977", "tt0076759", "A long time ago in a galaxy far, far away..."},
            {"The Lord of the Rings: The Fellowship of the Ring", "2001", "tt0120737", "One ring to rule them all."},
            {"Dead Poets Society", "1989", "tt0097165", "He was their inspiration. He made their lives extraordinary."},
            {"Back to the Future", "1985", "tt0088763", "He's the only kid ever to get into trouble before he was born."},
            {"Spirited Away", "2001", "tt0245429", "The tunnel led to a mysterious world."},
            {"Good Will Hunting", "1997", "tt0119217", "Some people can never believe in themselves, until someone believes in them."},
            {"The Lion King", "1994", "tt0110357", "Life's greatest adventure is finding your place in the Circle of Life."},
            {"Toy Story", "1995", "tt0114709", "Hang on for the comedy that goes to infinity and beyond!"},
            {"Jaws", "1975", "tt0073195", "Don't go in the water."},
            {"The Terminator", "1984", "tt0088247", "Your future is in his hands."},
            {"Cinema Paradiso", "1988", "tt0095765", "A celebration of youth, friendship, and the everlasting magic of the movies."},
            {"Ratatouille", "2007", "tt0382932", "He's dying to become a chef."}
    };

    /** Extended curated cinematic masterworks (80+ films) spanning every era, country, and visual language. */
    static final String[][] EXTENDED_FILMS = {
            {"Pulp Fiction", "1994", "tt0110912", "You won't know the facts until you've seen the fiction.", "Zed öldü bebeğim. Zed öldü."},
            {"The Silence of the Lambs", "1991", "tt0102926", "To enter the mind of a killer she must challenge the mind of a madman.", "Kuzuların çığlığı dindi mi Clarice?"},
            {"Apocalypse Now", "1979", "tt0078788", "This is the end.", "Sabahları napalm kokusunu severim."},
            {"Taxi Driver", "1976", "tt0075314", "On every street in every city, there's a nobody who dreams of being a somebody.", "Bana mı dedin?"},
            {"The Shining", "1980", "tt0081505", "A masterpiece of modern horror.", "İşte Johnny!"},
            {"Alien", "1979", "tt0078749", "In space no one can hear you scream.", "Uzayda kimse çığlığınızı duyamaz."},
            {"Léon: The Professional", "1994", "tt0110413", "You can't stop what you can't see.", "Hayat her zaman mı böyle zordur yoksa sadece çocukken mi?"},
            {"Seven", "1995", "tt0114369", "Seven deadly sins. Seven ways to die.", "Kutunun içinde ne var?"},
            {"Parasite", "2019", "tt6751668", "Act like you own the place.", "Asla başarısız olmayan tek plan, hiç yapılmamış olandır."},
            {"Whiplash", "2014", "tt2582802", "The road to greatness can take you to the edge.", "İngiliz dilindeki en tehlikeli iki kelime 'aferin'dir."},
            {"Amélie", "2001", "tt0211915", "She'll change your life.", "Parmak gökyüzünü gösterirken sadece aptallar parmağa bakar."},
            {"La La Land", "2016", "tt3783958", "Here's to the fools who dream.", "Hayalperest delilere selam olsun."},
            {"The Truman Show", "1998", "tt0120382", "On the air. Unaware.", "Ve eğer sizi göremezsem; iyi günler, iyi akşamlar ve iyi geceler."},
            {"Memento", "2000", "tt0209144", "Some memories are best forgotten.", "Kendimize kim olduğumuzu hatırlatmak için hepimizin aynalara ihtiyacı var."},
            {"Oldboy", "2003", "tt0364569", "15 years of imprisonment, 5 days of vengeance.", "Gülersen bütün dünya seninle güler; ağlarsan tek başına ağlarsın."},
            {"City of God", "2002", "tt0317248", "If you run, the beast catches you.", "Kaçarsan yakalanırsın, kalırsan vurulursun."},
            {"The Departed", "2006", "tt0407887", "Lies. Betrayal. Sacrifice.", "Çevremin benim bir ürünüm olmasını istiyorum."},
            {"The Prestige", "2006", "tt0482571", "Are you watching closely?", "Dikkatle izliyor musunuz?"},
            {"Django Unchained", "2012", "tt1853728", "Life, liberty and the pursuit of vengeance.", "D harfi okunmuyor."},
            {"Inglourious Basterds", "2009", "tt0361748", "Once upon a time in Nazi occupied France...", "Sanırım bu benim başyapıtım olabilir."},
            {"No Country for Old Men", "2007", "tt0477348", "There are no clean getaways.", "Bir madeni para atışı kadar rastlantısal bir dünya."},
            {"The Grand Budapest Hotel", "2014", "tt2278388", "A lavish European hotel in an era of elegance.", "Bu vahşi mezbahada hala bir tutam zarafet kalmış."},
            {"Blade Runner 2049", "2017", "tt1856101", "There's still a page left.", "Bazen birini sevmek için ondan uzak durmak gerekir."},
            {"Drive", "2011", "tt0780504", "There are no clean getaways.", "Sana beş dakika veriyorum. O beş dakika içinde ne olursa olsun yanındayım."},
            {"Her", "2013", "tt1798709", "A Spike Jonze love story.", "Geçmiş, kendimize anlattığımız bir hikayeden ibarettir."},
            {"Arrival", "2016", "tt2543164", "Why are they here?", "Yolculuğu ve sonunu bilmeme rağmen, her anını kucaklıyorum."},
            {"Eternal Sunshine of the Spotless Mind", "2004", "tt0338013", "You can erase someone from your mind.", "Beni bu hatırada bırak."},
            {"12 Angry Men", "1957", "tt0050083", "Life is in their hands.", "Bir insanın hayatı söz konusu olduğunda şüphe duymak bir haktır."},
            {"Seven Samurai", "1954", "tt0047478", "The mighty spectacle of 7 men who dared to fight!", "Zafer bizim değil, çiftçilerindi."},
            {"Rear Window", "1954", "tt0047396", "It only takes one witness to spoil the perfect crime.", "Karşı pencere her zaman bir sırdır."},
            {"Vertigo", "1958", "tt0052357", "Alfred Hitchcock engulfs you in a dizzying web of mystery.", "Geçmişin hayaletleri peşimizi bırakmaz."},
            {"Psycho", "1960", "tt0054215", "The master of suspense moves into the realm of the abnormal.", "Bazen hepimiz biraz deliririz."},
            {"Sunset Boulevard", "1950", "tt0043014", "A Hollywood story.", "Ben hala büyüğüm, küçülen filmler oldu."},
            {"Once Upon a Time in America", "1984", "tt0087843", "As boys, they said they would die for each other. As men, they did.", "Tüm bu yıllar boyunca ne yaptın? Erken yattım."},
            {"Once Upon a Time in the West", "1968", "tt0064116", "There were three men in her life.", "Zamanı geldiğinde herkes kendi melodisini duyar."},
            {"The Good, the Bad and the Ugly", "1966", "tt0060196", "For three men the Civil War wasn't hell. It was practice.", "Dünyada iki tür insan vardır: Silahı dolu olanlar ve kazanlar."},
            {"Gran Torino", "2008", "tt1205489", "Ever notice how you come across somebody once in a while you shouldn't have messed with?", "Çimlerimden uzak dur."},
            {"Children of Men", "2006", "tt0206634", "The last one to die please turn out the light.", "Umut etmek cesaret ister."},
            {"Pan's Labyrinth", "2006", "tt0457430", "Innocence has a power evil cannot imagine.", "Yıllar önce, kimsenin hatırlamadığı bir krallıkta..."},
            {"The Pianist", "2002", "tt0253474", "Music was his passion. Survival was his masterpiece.", "Müzik onun kurtuluşuydu."},
            {"Oppenheimer", "2023", "tt15398776", "The world forever changes.", "Şimdi ben ölüm oldum, dünyaların yok edicisi."},
            {"Dune: Part Two", "2024", "tt15239678", "Long live the fighters.", "Korku aklın katilidir."},
            {"In the Mood for Love", "2000", "tt0118694", "Feel the heat, keep the feeling burning, let the sensation explode.", "O günleri hatırlasa bile, artık tozlu bir pencerenin ardından bakar."},
            {"Mad Max: Fury Road", "2015", "tt1392190", "What a lovely day.", "Ne harika bir gün!"},
            {"1917", "2019", "tt8579674", "Time is the enemy.", "Zaman düşmandır."},
            {"The Revenant", "2015", "tt1663202", "Blood lost. Life found.", "Nefes aldığın sürece savaşmaya devam edersin."},
            {"Gravity", "2013", "tt1454468", "Don't let go.", "Sessizliğin ortasında hayata tutunmak."},
            {"Ex Machina", "2014", "tt0470752", "There is nothing more human than the will to survive.", "Bir gün yapay zekâlar bize tıpkı fosillere baktığımız gibi bakacak."},
            {"Prisoners", "2013", "tt1392214", "Every moment matters.", "En iyisini umut et, en kötüsüne hazırlan."},
            {"Sicario", "2015", "tt3397884", "The border is just another line to cross.", "Burası kurtların diyarı."},
            {"There Will Be Blood", "2007", "tt0469494", "There will be greed. There will be vengeance.", "İçimde başkalarının başarısını görmeye dayanamayan bir yarış var."},
            {"The Social Network", "2010", "tt1285016", "You don't get to 500 million friends without making a few enemies.", "Bir milyon dolar havalı değil. Ne havalı biliyor musun? Bir milyar dolar."},
            {"Shutter Island", "2010", "tt1130884", "Some places never let you go.", "Canavar olarak yaşamak mı daha kötü, yoksa iyi bir adam olarak ölmek mi?"},
            {"Goodfellas", "1990", "tt0099685", "Three decades of life in the mafia.", "Kendimi bildim bileli hep gangster olmak istemişimdir."},
            {"Schindler's List", "1993", "tt0108052", "Whoever saves one life, saves the world entire.", "Bir hayatı kurtaran, tüm dünyayı kurtarmış gibidir."},
            {"Jurassic Park", "1993", "tt0107290", "An adventure 65 million years in the making.", "Hayat bir yolunu bulur."},
            {"Heat", "1995", "tt0113277", "A Los Angeles crime saga.", "Otuz saniyede geride bırakamayacağın hiçbir şeye bağlanma."},
            {"The Godfather Part II", "1974", "tt0071562", "All the power on earth can't change destiny.", "Dostlarını yakın tut, düşmanlarını daha da yakın."},
            {"Lawrence of Arabia", "1962", "tt0056172", "A mighty motion picture of action and adventure!", "Çöl bir okyanustur, hiçbir insan ona hükmedemez."},
            {"Stalker", "1979", "tt0079944", "A journey into the Zone.", "İnsan zayıflığı büyük bir şeydir, güç ise hiçbir şey."},
            {"Solaris", "1972", "tt0069293", "We don't want other worlds. We want mirrors.", "Başka dünyalar değil, aynalar arıyoruz."},
            {"Paris, Texas", "1984", "tt0087884", "A place for dreams. A place for heartbreak.", "Seni her zaman bekledim."},
            {"Before Sunrise", "1995", "tt0112471", "Can the greatest romance of your life last only one night?", "Dünyada bir tür sihir varsa, birbirimizi anlama çabasındadır."},
            {"Portrait of a Lady on Fire", "2019", "tt8613070", "Don't regret. Remember.", "Pişman olma. Hatırla."},
            {"Everything Everywhere All at Once", "2022", "tt6710474", "The universe is so much bigger than you realize.", "Başka bir hayatta seninle sadece çamaşır yıkayıp vergi ödemek isterdim."},
            {"Past Lives", "2023", "tt13238346", "Love and destiny across lifetimes.", "İki yabancının sokakta omuzları değerse, bu sekiz bin katmanlık bir bağdır."},
            {"Spider-Man: Into the Spider-Verse", "2018", "tt4633694", "More than one wears the mask.", "Bu sadece bir inanç sıçraması."},
            {"Princess Mononoke", "1997", "tt0119698", "The fate of the world rests on the courage of one warrior.", "Nefretin gölgelemediği gözlerle görmek."},
            {"Your Name.", "2016", "tt5311514", "I am always searching for someone.", "Kim olduğunu unutmuş olsam bile, seni hep arıyorum."},
            {"Akira", "1988", "tt0094625", "Neo-Tokyo is about to explode.", "Gelecek düz bir çizgi değildir."},
            {"WALL-E", "2008", "tt0910970", "After 700 years of doing what he was built for, he'll discover what he was meant for.", "Sadece hayatta kalmak istemiyorum, yaşamak istiyorum."},
            {"Up", "2009", "tt1049413", "Fly up to Venezuela.", "Macera dışarıda bizi bekliyor!"},
            {"Coco", "2017", "tt2380307", "The celebration of a lifetime.", "Beni hatırla."},
            {"Life Is Beautiful", "1997", "tt0118799", "An unforgettable fable that proves love, family and imagination conquer all.", "Günaydın prenses!"},
            {"The Intouchables", "2011", "tt1675434", "Sometimes you have to reach into someone else's world to find out what's missing in your own.", "Gerçek dostluk sınır tanımaz."},
            {"The Lives of Others", "2006", "tt0405094", "Before the fall of the Berlin Wall, East Germany's Secret Police listened to your secrets.", "Bu kitap benim için."},
            {"Winter Sleep", "2014", "tt2758880", "Kış Uykusu.", "Anadolu'nun ortasında kar altında sessiz bir yüzleşme."},
            {"Once Upon a Time in Anatolia", "2011", "tt1827487", "Bir Zamanlar Anadolu'da.", "Bozkır gecesinde gerçeği arayan uzun bir yolculuk."},
            {"Memories of Murder", "2003", "tt0353969", "Based on a true story.", "Sıradan bir yüz."},
            {"The Handmaiden", "2016", "tt4016934", "Never did they expect into getting into a controversial relationship.", "Her hikâyenin iki yüzü vardır."},
            {"Roma", "2018", "tt6155172", "There are periods in history that scar societies.", "Hatıralar su gibi akar."},
            {"Poor Things", "2023", "tt14230458", "She's like nothing you've ever seen.", "Dünyayı keşfetmek için özgür bir zihin."}
    };

    private static final Random PAGE_RNG = new Random();

    private CinemaMoments() {}

    /** All built-in moments in the current language, ordered freshest-first without mutating history. */
    public static List<Moment> load(Context ctx) {
        String[] quotes = ctx.getResources().getStringArray(R.array.cinema_quotes);
        Map<String, Moment> dedup = new LinkedHashMap<>();
        for (int i = 0; i < FILMS.length && i < quotes.length; i++) {
            Moment m = new Moment(FILMS[i], quotes[i]);
            dedup.put(m.canonicalKey(), m);
        }
        for (String[] ext : EXTENDED_FILMS) {
            Moment m = new Moment(ext[0], Integer.parseInt(ext[1]), ext[2], ext[3], ext[4]);
            dedup.put(m.canonicalKey(), m);
        }
        return ShowcaseHistory.orderFreshMoments(ctx, new ArrayList<>(dedup.values()));
    }

    /**
     * Asynchronously fetches diverse multi-page catalog films & acclaimed series from randomized TMDB
     * pages (1..12) so the screensaver continually discovers new cinematography across sessions.
     */
    public static void fetchDynamicMoments(Context ctx, DynamicCallback cb) {
        if (ctx == null || cb == null) return;
        final Context app = ctx.getApplicationContext();
        new Thread(() -> {
            try {
                int seed = PAGE_RNG.nextInt(99991) + 1;
                int pageA = 1 + PAGE_RNG.nextInt(6);
                int pageB = 4 + PAGE_RNG.nextInt(9);
                int pageTv = 1 + PAGE_RNG.nextInt(5);

                List<MovieCatalog.Movie> combined = new ArrayList<>();
                combined.addAll(MovieCatalog.trending(app, "movie", pageA, true, seed, 24));
                combined.addAll(MovieCatalog.trending(app, "movie", pageB, true, seed + 17, 24));
                combined.addAll(MovieCatalog.trending(app, "tv", pageTv, true, seed + 31, 16));

                Map<String, Moment> unique = new LinkedHashMap<>();
                for (MovieCatalog.Movie m : combined) {
                    if (m == null || m.title == null || m.title.isEmpty()) continue;
                    String imdb = m.imdbId;
                    if ((imdb == null || !imdb.startsWith("tt")) && m.tmdbId > 0) {
                        imdb = MovieCatalog.imdbFor(app, m.tmdbId, m.type != null ? m.type : "movie");
                    }
                    if (imdb == null || !imdb.startsWith("tt")) continue;
                    String tagline = m.tmdbId > 0 ? MovieCatalog.taglineFor(app, m.tmdbId) : "";
                    String quote = (tagline != null && !tagline.isEmpty()) ? tagline : "";
                    Moment moment = new Moment(m.title, m.year, imdb, tagline != null ? tagline : "", quote);
                    unique.put(moment.canonicalKey(), moment);
                    if (unique.size() >= 36) break;
                }
                if (!unique.isEmpty()) {
                    List<Moment> fresh = ShowcaseHistory.orderFreshMoments(app, new ArrayList<>(unique.values()));
                    cb.onMoments(fresh);
                }
            } catch (Throwable ignored) {
            }
        }, "cinetv-dyn-moments").start();
    }
}
