package dev.lored.koelwebview;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Bundle;
import android.support.v4.media.session.MediaSessionCompat;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import androidx.core.app.ActivityCompat;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;
import com.getcapacitor.BridgeActivity;
import com.getcapacitor.WebViewListener;
import org.json.JSONException;
import org.json.JSONObject;

public class MainActivity extends BridgeActivity {

    private static final String CHANNEL_ID = "koel_playback";
    private static final int NOTIFICATION_ID = 1001;
    private static final int NOTIFICATION_PERMISSION_REQUEST = 1002;
    private static final String ACTION_PLAY_PAUSE = "dev.lored.koelwebview.PLAY_PAUSE";
    private static final String ACTION_PREVIOUS = "dev.lored.koelwebview.PREVIOUS";
    private static final String ACTION_NEXT = "dev.lored.koelwebview.NEXT";

    private MediaSession mediaSession;
    private NotificationManagerCompat notificationManager;
    private String currentTitle = "Koel";
    private String currentArtist = "";
    private boolean isPlaying = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        createNotificationChannel();
        notificationManager = NotificationManagerCompat.from(this);
        setupMediaSession();
        requestNotificationPermission();

        if (bridge != null) {
            WebView webView = bridge.getWebView();

            webView.getSettings().setMediaPlaybackRequiresUserGesture(false);
            webView.getSettings().setDomStorageEnabled(true);
            webView.getSettings().setDatabaseEnabled(true);

            webView.addJavascriptInterface(new KoelMediaBridge(), "KoelMediaBridge");
            webView.postDelayed(() -> injectMediaObserver(webView), 1500);
            bridge.addWebViewListener(
                new WebViewListener() {
                    @Override
                    public void onPageLoaded(WebView loadedWebView) {
                        injectMediaObserver(loadedWebView);
                    }
                }
            );
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent == null || intent.getAction() == null) {
            return;
        }

        switch (intent.getAction()) {
            case ACTION_PLAY_PAUSE:
                runKoelCommand("toggle");
                break;
            case ACTION_PREVIOUS:
                runKoelCommand("previous");
                break;
            case ACTION_NEXT:
                runKoelCommand("next");
                break;
            default:
                break;
        }
    }

    @Override
    public void onDestroy() {
        cancelPlaybackNotification();
        if (mediaSession != null) {
            mediaSession.release();
        }
        super.onDestroy();
    }

    private void setupMediaSession() {
        mediaSession = new MediaSession(this, "Koel");
        mediaSession.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        mediaSession.setCallback(
            new MediaSession.Callback() {
                @Override
                public void onPlay() {
                    runKoelCommand("play");
                }

                @Override
                public void onPause() {
                    runKoelCommand("pause");
                }

                @Override
                public void onSkipToPrevious() {
                    runKoelCommand("previous");
                }

                @Override
                public void onSkipToNext() {
                    runKoelCommand("next");
                }
            }
        );
    }

    private void updateMediaSession(String title, String artist, boolean playing, long positionMs, long durationMs) {
        currentTitle = title == null || title.isEmpty() ? "Koel" : title;
        currentArtist = artist == null ? "" : artist;
        isPlaying = playing;

        mediaSession.setMetadata(
            new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, currentTitle)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, currentArtist)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, Math.max(durationMs, -1L))
                .build()
        );

        int playbackState = playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED;
        mediaSession.setPlaybackState(
            new PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY |
                    PlaybackState.ACTION_PAUSE |
                    PlaybackState.ACTION_PLAY_PAUSE |
                    PlaybackState.ACTION_SKIP_TO_PREVIOUS |
                    PlaybackState.ACTION_SKIP_TO_NEXT
                )
                .setState(playbackState, Math.max(positionMs, 0L), playing ? 1.0f : 0.0f)
                .build()
        );
        mediaSession.setActive(playing);

        if (playing) {
            showPlaybackNotification();
        } else {
            cancelPlaybackNotification();
        }
    }

    private void showPlaybackNotification() {
        if (!canPostNotifications()) {
            return;
        }

        PendingIntent contentIntent = PendingIntent.getActivity(
            this,
            0,
            getPackageManager().getLaunchIntentForPackage(getPackageName()),
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
        );

        Notification notification = new NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(currentTitle)
            .setContentText(currentArtist)
            .setContentIntent(contentIntent)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setOngoing(isPlaying)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(android.R.drawable.ic_media_previous, "Previous", mediaAction(ACTION_PREVIOUS, 1))
            .addAction(
                isPlaying ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                isPlaying ? "Pause" : "Play",
                mediaAction(ACTION_PLAY_PAUSE, 2)
            )
            .addAction(android.R.drawable.ic_media_next, "Next", mediaAction(ACTION_NEXT, 3))
            .setStyle(
                new androidx.media.app.NotificationCompat.MediaStyle()
                    .setMediaSession(MediaSessionCompat.Token.fromToken(mediaSession.getSessionToken()))
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .build();

        notificationManager.notify(NOTIFICATION_ID, notification);
    }

    private PendingIntent mediaAction(String action, int requestCode) {
        Intent intent = new Intent(this, MainActivity.class);
        intent.setAction(action);
        intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(this, requestCode, intent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private void cancelPlaybackNotification() {
        if (notificationManager != null) {
            notificationManager.cancel(NOTIFICATION_ID);
        }
    }

    private void runKoelCommand(String command) {
        if (bridge == null) {
            return;
        }
        WebView webView = bridge.getWebView();
        webView.post(() -> webView.evaluateJavascript("window.__koelNativeMedia && window.__koelNativeMedia." + command + "();", null));
    }

    private void injectMediaObserver(WebView webView) {
        webView.evaluateJavascript(
            "(function(){\n" +
            "  if (window.__koelNativeMedia) return;\n" +
            "  const selectors = {\n" +
            "    next: ['[aria-label=\"Next\"]','[title=\"Next\"]','.next','button.next'],\n" +
            "    previous: ['[aria-label=\"Previous\"]','[title=\"Previous\"]','.prev','.previous','button.prev'],\n" +
            "    play: ['[aria-label=\"Play\"]','[title=\"Play\"]','.play','button.play'],\n" +
            "    pause: ['[aria-label=\"Pause\"]','[title=\"Pause\"]','.pause','button.pause']\n" +
            "  };\n" +
            "  const clickFirst = (names) => names.some((name) => { const el = document.querySelector(name); if (el) { el.click(); return true; } return false; });\n" +
            "  const audio = () => document.querySelector('audio');\n" +
            "  const metadata = () => {\n" +
            "    const media = navigator.mediaSession && navigator.mediaSession.metadata;\n" +
            "    return {\n" +
            "      title: (media && media.title) || document.title || 'Koel',\n" +
            "      artist: (media && media.artist) || '',\n" +
            "      album: (media && media.album) || ''\n" +
            "    };\n" +
            "  };\n" +
            "  const report = () => {\n" +
            "    const el = audio();\n" +
            "    if (!el || !window.KoelMediaBridge) return;\n" +
            "    const data = metadata();\n" +
            "    data.playing = !el.paused && !el.ended;\n" +
            "    data.position = Number.isFinite(el.currentTime) ? el.currentTime : 0;\n" +
            "    data.duration = Number.isFinite(el.duration) ? el.duration : -1;\n" +
            "    window.KoelMediaBridge.update(JSON.stringify(data));\n" +
            "  };\n" +
            "  const safePlay = (el) => {\n" +
            "    if (!el) return Promise.resolve();\n" +
            "    return el.play().catch((error) => {\n" +
            "      console.error('[Koel native] audio.play() failed', {\n" +
            "        name: error.name,\n" +
            "        message: error.message,\n" +
            "        src: el.currentSrc || el.src,\n" +
            "        readyState: el.readyState,\n" +
            "        networkState: el.networkState\n" +
            "      });\n" +
            "      throw error;\n" +
            "    });\n" +
            "  };\n" +
            "  window.__koelNativeMedia = {\n" +
            "    play: () => {\n" +
            "        const el = audio();\n"+
            "        if (el) safePlay(el);\n"+
            "        else clickFirst(selectors.play);\n"+
            "        setTimeout(report, 250);\n"+
            "    },\n"+
            "    pause: () => {\n"+
            "        const el = audio();\n"+
            "        if (el) el.pause();\n"+
            "        else clickFirst(selectors.pause);\n"+
            "        setTimeout(report, 250);\n"+
            "    },\n"+
            "    toggle: () => {\n"+
            "        const el = audio();\n"+
            "        if (el && el.paused) safePlay(el);\n"+
            "        else if (el) el.pause();\n"+
            "        else if (!clickFirst(selectors.pause)) clickFirst(selectors.play);\n"+
            "        setTimeout(report, 250);\n"+
            "    },\n"+
            "    previous: () => {\n"+
            "        clickFirst(selectors.previous);\n"+
            "        setTimeout(report, 500);\n"+
            "    },\n"+
            "    next: () => {\n"+
            "        clickFirst(selectors.next);\n"+
            "        setTimeout(report, 500);\n"+
            "    },\n"+
            "    report\n"+
            "  };\n"+
            "  const bind = () => {\n" +
            "    const el = audio();\n" +
            "    if (!el || el.__koelNativeBound) return;\n" +
            "    el.__koelNativeBound = true;\n" +
            "    ['play','pause','ended','timeupdate','durationchange','loadedmetadata'].forEach((event) => el.addEventListener(event, report));\n" +
            "  };\n" +
            "  setInterval(() => { bind(); report(); }, 1000);\n" +
            "  bind(); report();\n" +
            "})();",
            null
        );
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "Koel playback", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("Koel media playback controls");
        channel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        NotificationManager manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        manager.createNotificationChannel(channel);
    }

    private boolean canPostNotifications() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !canPostNotifications()) {
            ActivityCompat.requestPermissions(this, new String[] { Manifest.permission.POST_NOTIFICATIONS }, NOTIFICATION_PERMISSION_REQUEST);
        }
    }

    private final class KoelMediaBridge {
        @JavascriptInterface
        public void update(String payload) {
            try {
                JSONObject state = new JSONObject(payload);
                String title = state.optString("title", "Koel");
                String artist = state.optString("artist", "");
                boolean playing = state.optBoolean("playing", false);
                long positionMs = Math.round(state.optDouble("position", 0) * 1000);
                long durationMs = Math.round(state.optDouble("duration", -1) * 1000);
                runOnUiThread(() -> updateMediaSession(title, artist, playing, positionMs, durationMs));
            } catch (JSONException ignored) {
                runOnUiThread(() -> updateMediaSession("Koel", "", false, 0, -1));
            }
        }
    }
}
