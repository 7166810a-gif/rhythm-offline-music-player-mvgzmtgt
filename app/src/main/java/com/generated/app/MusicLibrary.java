package com.generated.app;

import android.content.ContentUris;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class MusicLibrary {
    private static final String PREFS = "rhythm_listening";
    private static MusicLibrary instance;
    private final List<Song> allSongs = new ArrayList<>();
    private final List<Song> uniqueSongs = new ArrayList<>();
    private boolean isScanned = false;

    private MusicLibrary() {}

    public static synchronized MusicLibrary getInstance() {
        if (instance == null) instance = new MusicLibrary();
        return instance;
    }

    public synchronized void scanDeviceMusic(Context context) {
        if (isScanned) return;
        allSongs.clear();
        uniqueSongs.clear();

        Uri collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
        String[] projection = {
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.ALBUM,
                MediaStore.Audio.Media.DATA,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.DATE_ADDED
        };
        String selection = MediaStore.Audio.Media.IS_MUSIC + "!=0 AND "
                + MediaStore.Audio.Media.DURATION + ">0";
        String sortOrder = MediaStore.Audio.Media.TITLE + " COLLATE NOCASE ASC";

        try (Cursor cursor = context.getContentResolver().query(
                collection, projection, selection, null, sortOrder)) {
            if (cursor != null) {
                int idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID);
                int titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE);
                int artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST);
                int albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM);
                int dataCol = cursor.getColumnIndex(MediaStore.Audio.Media.DATA);
                int durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION);
                int dateCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED);

                while (cursor.moveToNext()) {
                    long id = cursor.getLong(idCol);
                    String title = cursor.getString(titleCol);
                    String artist = cursor.getString(artistCol);
                    String album = cursor.getString(albumCol);
                    long duration = cursor.getLong(durationCol);
                    long dateAdded = cursor.getLong(dateCol);

                    Uri songUri = ContentUris.withAppendedId(collection, id);
                    Song song = new Song(id, title, artist, album, songUri.toString(), duration, dateAdded);
                    if (dataCol >= 0) {
                        String path = cursor.getString(dataCol);
                        if (path != null) {
                            File file = new File(path);
                            song.folderPath = file.getParent() == null ? "" : file.getParent();
                        }
                    }
                    allSongs.add(song);
                }
            }
        } catch (SecurityException ignored) {
            // Permission was revoked while scanning; the library remains empty.
        } catch (Exception ignored) {
            // Keep the app usable even if a media provider returns incomplete metadata.
        }

        Set<String> seen = new HashSet<>();
        for (Song song : allSongs) {
            String signature = (song.title + "|" + song.artist).toLowerCase().replaceAll("\\s+", "");
            if (seen.add(signature)) uniqueSongs.add(song);
        }
        isScanned = true;
    }

    public List<Song> getAllSongs() {
        return new ArrayList<>(uniqueSongs);
    }

    /**
     * A small, transparent recommendation score calculated entirely on this device.
     * Likes and repeated listening increase a score; skips and "less like this"
     * reduce it. No account, server or network access is involved.
     */
    public List<Song> getRecommendedSongs(Context context) {
        List<Song> result = getAllSongs();
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        Collections.sort(result, new Comparator<Song>() {
            @Override
            public int compare(Song left, Song right) {
                return Double.compare(score(right, prefs), score(left, prefs));
            }
        });
        return result;
    }

    private double score(Song song, SharedPreferences prefs) {
        String id = String.valueOf(song.id);
        double value = prefs.getInt("plays_" + id, 0) * 6.0;
        value -= prefs.getInt("skips_" + id, 0) * 12.0;
        if (prefs.getBoolean("liked_" + id, false)) value += 80.0;
        if (prefs.getBoolean("avoid_" + id, false)) value -= 10000.0;

        long lastPlayed = prefs.getLong("lastPlayed_" + id, 0L);
        if (lastPlayed > 0L) {
            long daysAgo = Math.max(0L, (System.currentTimeMillis() - lastPlayed) / 86400000L);
            value += Math.max(0.0, 18.0 - daysAgo);
        }
        return value;
    }

    public List<Song> getFavoriteSongs(Context context) {
        List<Song> result = new ArrayList<>();
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        for (Song song : getAllSongs()) {
            if (prefs.getBoolean("liked_" + song.id, false)) result.add(song);
        }
        return result;
    }

    public List<Song> getLiveAndRemixSongs() {
        List<Song> result = new ArrayList<>();
        for (Song song : getAllSongs()) {
            if (song.isLive || song.isRemixOrCover) result.add(song);
        }
        return result;
    }

    public List<Song> getTopArtistSongs() {
        List<Song> songs = getAllSongs();
        if (songs.isEmpty()) return songs;

        String topArtist = "";
        int bestCount = 0;
        for (Song candidate : songs) {
            int count = 0;
            for (Song song : songs) {
                if (candidate.artist.equals(song.artist)) count++;
            }
            if (count > bestCount) {
                bestCount = count;
                topArtist = candidate.artist;
            }
        }

        List<Song> result = new ArrayList<>();
        for (Song song : songs) {
            if (song.artist.equals(topArtist)) result.add(song);
        }
        return result;
    }

    public List<Song> searchSongs(String query) {
        List<Song> result = new ArrayList<>();
        if (query == null || query.trim().isEmpty()) return getAllSongs();
        String q = query.toLowerCase();
        for (Song song : getAllSongs()) {
            if (song.title.toLowerCase().contains(q)
                    || song.artist.toLowerCase().contains(q)
                    || song.album.toLowerCase().contains(q)
                    || song.scaleDetected.toLowerCase().contains(q)
                    || song.customLyrics.toLowerCase().contains(q)) {
                result.add(song);
            }
        }
        return result;
    }
}