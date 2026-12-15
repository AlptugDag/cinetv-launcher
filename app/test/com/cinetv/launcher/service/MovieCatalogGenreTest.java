package com.cinetv.launcher.service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import org.junit.Test;

public class MovieCatalogGenreTest {

    @Test
    public void homeRailUsesAllNineteenMovieGenresWithDistinctTmdbFilters() {
        MovieCatalog.Category[] genres = MovieCatalog.movieGenres();
        Set<String> filters = new HashSet<>();
        Set<String> ids = new HashSet<>();

        assertEquals(19, genres.length);
        for (MovieCatalog.Category genre : genres) {
            assertTrue(genre.tmdbPath.contains("with_genres="));
            assertTrue(filters.add(genre.tmdbPath));
            int start = genre.tmdbPath.indexOf("with_genres=") + "with_genres=".length();
            int end = genre.tmdbPath.indexOf('&', start);
            ids.add(genre.tmdbPath.substring(start, end));
        }
        assertEquals(new HashSet<>(Arrays.asList("28", "12", "16", "35", "80", "99", "18", "10751", "14",
                "36", "27", "10402", "9648", "10749", "878", "10770", "53", "10752", "37")), ids);
    }
}
