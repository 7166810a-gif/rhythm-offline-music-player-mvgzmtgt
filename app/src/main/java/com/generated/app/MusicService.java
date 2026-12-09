package com.generated.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Binder;
import android.os.Build;
import android.os.IBinder;

import java.util.ArrayList;
import java.util.List;

public class MusicService extends Service {
    private static final int NOTIFICATION_ID = 4101;
    private static final String CHANNEL_ID = "rhythm_playback";
    private static final String PREFS = "rhythm_listening";

    private final IBinder binder = new LocalBinder();
    private MediaPlayer mediaPlayer;
    private List<Song> currentQueue = new ArrayList<>();
    private int currentIndex = 0;
    private int failureCount = 0;
    private boolean isPlaying = false;
    private boolean isPrepared = false;
    private boolean foregroundStarted = false;
    private OnPlayerStateChangedListener stateListener;
    private static MusicService instance;

    public interface OnPlayerStateChangedListener {
        void onStateChanged(boolean isPlaying, Song currentSong);
    }

    public class LocalBinder extends Binder {
        public MusicService getService() {
            return MusicService.this;
        }
    }

    public static MusicService getInstance() {
        return instance;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        createNotificationChannel();

        mediaPlayer = new MediaPlayer();
        mediaPlayer.setOnCompletionListener(mp -> playNextInternal(false));
        mediaPlayer.setOnErrorListener((mp, what, extra) -> {
            isPrepared = false;
            isPlaying = false;
            advanceAfterPlaybackError();
            return true;
        });
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startAsForeground();
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "Rhythm playback", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("Controls and status for local music playback");
            NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (manager != null) manager.createNotificationChannel(channel);
        }
    }

    private Notification buildNotification() {
        Song song = getCurrentSong();
        String title = song == null ? "Rhythm" : song.title;
        String detail = song == null ? "הנגן מוכן" : song.artist + (isPlaying ? " • מתנגן" : " • מושהה");

        Intent openApp = new Intent(this, MainActivity.class);
        openApp.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pending = PendingIntent.getActivity(this, 0, openApp, flags);

        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);

        return builder.setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(title)
                .setContentText(detail)
                .setContentIntent(pending)
                .setOngoing(true)
                .setShowWhen(false)
                .build();
    }

    private void startAsForeground() {
        if (foregroundStarted) return;
        Notification notification = buildNotification();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
        foregroundStarted = true;
    }

    private void refreshNotification() {
        if (!foregroundStarted) return;
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null) manager.notify(NOTIFICATION_ID, buildNotification());
    }

    private void publishState() {
        Song current = getCurrentSong();
        if (stateListener != null) stateListener.onStateChanged(isPlaying, current);
        refreshNotification();
    }

    public void setQueue(List<Song> queue, int startIndex) {
        if (queue == null || queue.isEmpty()) return;
        currentQueue = new ArrayList<>(queue);
        currentIndex = Math.max(0, Math.min(startIndex, queue.size() - 1));
        failureCount = 0;
        playCurrentSong();
    }

    public void playCurrentSong() {
        if (mediaPlayer == null || currentQueue.isEmpty()) return;

        Song song = currentQueue.get(currentIndex);
        try {
            mediaPlayer.reset();
            isPrepared = false;
            isPlaying = false;

            Uri uri = Uri.parse(song.dataPath == null ? "" : song.dataPath);
            if ("content".equals(uri.getScheme())) {
                mediaPlayer.setDataSource(getApplicationContext(), uri);
            } else if (song.dataPath != null && !song.dataPath.trim().isEmpty()) {
                mediaPlayer.setDataSource(song.dataPath);
            } else {
                throw new IllegalArgumentException("Missing audio URI");
            }

            mediaPlayer.prepare();
            isPrepared = true;
            mediaPlayer.start();
            isPlaying = true;
            failureCount = 0;
            recordListen(song);
            publishState();
        } catch (Exception e) {
            isPrepared = false;
            isPlaying = false;
            failureCount++;
            if (failureCount < currentQueue.size()) {
                playNextInternal(false);
            } else {
                publishState();
            }
        }
    }

    private void recordListen(Song song) {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putInt("plays_" + song.id,
                        getSharedPreferences(PREFS, MODE_PRIVATE).getInt("plays_" + song.id, 0) + 1)
                .putLong("lastPlayed_" + song.id, System.currentTimeMillis())
                .apply();
        song.playCount++;
    }

    private void advanceAfterPlaybackError() {
        if (currentQueue.size() <= 1) {
            publishState();
            return;
        }
        failureCount++;
        if (failureCount < currentQueue.size()) {
            playNextInternal(false);
        } else {
            publishState();
        }
    }

    public void togglePlayPause() {
        if (mediaPlayer == null || !isPrepared) return;
        try {
            if (mediaPlayer.isPlaying()) {
                mediaPlayer.pause();
                isPlaying = false;
            } else {
                mediaPlayer.start();
                isPlaying = true;
            }
            publishState();
        } catch (IllegalStateException ignored) {
            isPlaying = false;
            isPrepared = false;
            publishState();
        }
    }

    public void playNext() {
        playNextInternal(true);
    }

    private void playNextInternal(boolean countAsSkip) {
        if (currentQueue.isEmpty()) return;
        Song current = getCurrentSong();
        if (countAsSkip && current != null && isPrepared) {
            int duration = getDuration();
            int position = getCurrentPosition();
            if (duration > 0 && position < duration - 2000) {
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                        .putInt("skips_" + current.id,
                                getSharedPreferences(PREFS, MODE_PRIVATE).getInt("skips_" + current.id, 0) + 1)
                        .apply();
            }
        }
        currentIndex = (currentIndex + 1) % currentQueue.size();
        playCurrentSong();
    }

    public void playPrev() {
        if (currentQueue.isEmpty()) return;
        currentIndex = (currentIndex - 1 + currentQueue.size()) % currentQueue.size();
        playCurrentSong();
    }

    public boolean isPlaying() {
        return isPlaying;
    }

    public Song getCurrentSong() {
        if (currentQueue.isEmpty() || currentIndex < 0 || currentIndex >= currentQueue.size()) return null;
        return currentQueue.get(currentIndex);
    }

    public List<Song> getCurrentQueue() {
        return new ArrayList<>(currentQueue);
    }

    public void setListener(OnPlayerStateChangedListener listener) {
        stateListener = listener;
        if (listener != null && getCurrentSong() != null) listener.onStateChanged(isPlaying, getCurrentSong());
    }

    public void seekTo(int progressMs) {
        if (mediaPlayer == null || !isPrepared) return;
        try {
            mediaPlayer.seekTo(Math.max(0, Math.min(progressMs, mediaPlayer.getDuration())));
        } catch (IllegalStateException ignored) {
        }
    }

    public int getCurrentPosition() {
        try {
            return mediaPlayer != null && isPrepared ? mediaPlayer.getCurrentPosition() : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    public int getDuration() {
        try {
            return mediaPlayer != null && isPrepared ? mediaPlayer.getDuration() : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    @Override
    public void onDestroy() {
        if (mediaPlayer != null) {
            mediaPlayer.release();
            mediaPlayer = null;
        }
        isPrepared = false;
        isPlaying = false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } else {
            stopForeground(true);
        }
        foregroundStarted = false;
        instance = null;
        super.onDestroy();
    }
}