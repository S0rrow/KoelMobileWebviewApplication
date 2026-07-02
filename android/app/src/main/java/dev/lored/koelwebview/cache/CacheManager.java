package dev.lored.koelwebview.cache;

import android.content.Context;
import android.net.Uri;
import android.webkit.CookieManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import android.util.Log; // for temporal logging
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public class CacheManager {
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private static final Pattern PLAY_PATTERN =
            Pattern.compile("/play/([0-9a-fA-F-]+)(?:/|$)");
    private static final String DEFAULT_MIME_TYPE = "application/octet-stream";

    private final File cacheDirectory;
    private final Set<String> downloading = ConcurrentHashMap.newKeySet();
    private final String userAgent;

    public CacheManager(Context context) {
        Log.d("KoelCache", "CacheManager created");
        cacheDirectory = new File(context.getCacheDir(), "media-v2");
        userAgent = System.getProperty("http.agent", "KoelWebView");

        if (!cacheDirectory.exists() && !cacheDirectory.mkdirs()) {
            throw new IllegalStateException(
                "Cannot create cache directory: " + cacheDirectory
            );
        }
    }

    public String extractUuid(Uri uri) {
        if (uri == null) {
            return null;
        }

        Matcher matcher = PLAY_PATTERN.matcher(uri.getPath());

        if (!matcher.find()) {
            return null;
        }

        return matcher.group(1);
    }

    public boolean isPlayRequest(Uri uri) {
        return extractUuid(uri) != null;
    }

    public File getCacheFile(String cacheKey) {
        return new File(cacheDirectory, cacheKey + ".bin");
    }

    private File getTempFile(String cacheKey) {
        return new File(cacheDirectory, cacheKey + ".tmp");
    }

    private File getMetadataFile(String cacheKey) {
        return new File(cacheDirectory, cacheKey + ".type");
    }

    private File getUrlFile(String cacheKey) {
        return new File(cacheDirectory, cacheKey + ".url");
    }

    public File getCacheFile(Uri uri) {
        String cacheKey = cacheKey(uri);

        if (cacheKey == null) {
            return null;
        }

        return getCacheFile(cacheKey);
    }

    public boolean hasCache(String cacheKey) {
        File file = getCacheFile(cacheKey);
        return file != null && file.exists() && file.length() > 0;
    }

    public boolean hasCache(Uri uri) {
        File file = getCacheFile(uri);
        return file != null && file.exists();
    }

    public File getCacheDirectory() {
        return cacheDirectory;
    }

    public String extractUuid(String url) {
        if (url == null) {
            return null;
        }

        return extractUuid(Uri.parse(url));
    }

    public String cacheKey(String url) {
        if (url == null) {
            return null;
        }

        return cacheKey(Uri.parse(url));
    }

    public String cacheKey(Uri uri) {
        if (!isPlayRequest(uri)) {
            return null;
        }

        Uri normalized = uri.buildUpon().fragment(null).build();
        return sha256(normalized.toString());
    }

    private String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder(hash.length * 2);

            for (byte b : hash) {
                builder.append(String.format(Locale.ROOT, "%02x", b));
            }

            return builder.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    public void delete(String cacheKey) {
        File file = getCacheFile(cacheKey);

        if (file.exists()) {
            file.delete();
        }
    }

    public long getCacheSize() {
        long size = 0;

        File[] files = cacheDirectory.listFiles();

        if (files != null) {
            for (File file : files) {
                size += file.length();
            }
        }

        return size;
    }

    public WebResourceResponse intercept(WebResourceRequest request) {
        if (request == null || request.getUrl() == null || !"GET".equalsIgnoreCase(request.getMethod())) {
            return null;
        }

        Uri uri = request.getUrl();
        String cacheKey = cacheKey(uri);

        if (cacheKey == null) {
            return null;
        }

        if (!hasCache(cacheKey)) {
            prefetch(uri.toString());
            return null;
        }

        try {
            Log.d("KoelCache", "Serving cached media: " + extractUuid(uri) + " key=" + cacheKey);
            return createCachedResponse(cacheKey, request.getRequestHeaders());
        } catch (IOException e) {
            Log.w("KoelCache", "Cannot serve cached media: " + uri, e);
            return null;
        }
    }

    private WebResourceResponse createCachedResponse(String cacheKey, Map<String, String> requestHeaders) throws IOException {
        File file = getCacheFile(cacheKey);
        long fileLength = file.length();
        String mimeType = getMimeType(cacheKey);
        String range = getHeaderIgnoreCase(requestHeaders, "Range");
        Map<String, String> responseHeaders = new HashMap<>();
        responseHeaders.put("Accept-Ranges", "bytes");
        responseHeaders.put("Cache-Control", "public, max-age=31536000");

        if (range == null || !range.startsWith("bytes=")) {
            responseHeaders.put("Content-Length", String.valueOf(fileLength));
            return new WebResourceResponse(mimeType, null, 200, "OK", responseHeaders, new FileInputStream(file));
        }

        long[] parsedRange = parseRange(range, fileLength);
        long start = parsedRange[0];
        long end = parsedRange[1];
        long contentLength = end - start + 1;
        FileInputStream input = new FileInputStream(file);
        long skipped = input.skip(start);

        while (skipped < start) {
            long current = input.skip(start - skipped);
            if (current <= 0) {
                break;
            }
            skipped += current;
        }

        responseHeaders.put("Content-Length", String.valueOf(contentLength));
        responseHeaders.put("Content-Range", "bytes " + start + "-" + end + "/" + fileLength);
        return new WebResourceResponse(mimeType, null, 206, "Partial Content", responseHeaders, new BoundedInputStream(input, contentLength));
    }

    private long[] parseRange(String rangeHeader, long fileLength) {
        String range = rangeHeader.substring("bytes=".length()).trim();
        int dash = range.indexOf('-');

        if (dash < 0) {
            return new long[] { 0, fileLength - 1 };
        }

        String startText = range.substring(0, dash).trim();
        String endText = range.substring(dash + 1).trim();
        long start;
        long end;

        if (startText.isEmpty()) {
            long suffixLength = parseLong(endText, fileLength);
            start = Math.max(0, fileLength - suffixLength);
            end = fileLength - 1;
        } else {
            start = Math.min(parseLong(startText, 0), fileLength - 1);
            end = endText.isEmpty() ? fileLength - 1 : Math.min(parseLong(endText, fileLength - 1), fileLength - 1);
        }

        if (end < start) {
            end = start;
        }

        return new long[] { start, end };
    }

    private long parseLong(String value, long fallback) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private String getHeaderIgnoreCase(Map<String, String> headers, String name) {
        if (headers == null) {
            return null;
        }

        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (name.equalsIgnoreCase(entry.getKey())) {
                return entry.getValue();
            }
        }

        return null;
    }

    private String getMimeType(String cacheKey) {
        File metadata = getMetadataFile(cacheKey);

        if (!metadata.exists()) {
            return DEFAULT_MIME_TYPE;
        }

        try {
            byte[] data = new byte[(int) metadata.length()];
            try (FileInputStream input = new FileInputStream(metadata)) {
                int read = input.read(data);
                if (read <= 0) {
                    return DEFAULT_MIME_TYPE;
                }
            }
            String type = new String(data, StandardCharsets.UTF_8).trim();
            return type.isEmpty() ? DEFAULT_MIME_TYPE : type;
        } catch (IOException e) {
            return DEFAULT_MIME_TYPE;
        }
    }

    private void saveMimeType(String cacheKey, String mimeType) throws IOException {
        String safeMimeType = mimeType == null || mimeType.trim().isEmpty() ? DEFAULT_MIME_TYPE : mimeType.split(";")[0].trim().toLowerCase(Locale.ROOT);
        try (FileOutputStream output = new FileOutputStream(getMetadataFile(cacheKey), false)) {
            output.write(safeMimeType.getBytes(StandardCharsets.UTF_8));
        }
    }

    private void saveSourceUrl(String cacheKey, String url) throws IOException {
        try (FileOutputStream output = new FileOutputStream(getUrlFile(cacheKey), false)) {
            output.write(url.getBytes(StandardCharsets.UTF_8));
        }
    }

    private void download(String url) throws IOException {
        String uuid = extractUuid(url);
        String cacheKey = cacheKey(url);

        if (uuid == null || cacheKey == null) {
            return;
        }

        File target = getCacheFile(cacheKey);
        File temp = getTempFile(cacheKey);
        Log.d("KoelCache", "download(): " + uuid + " key=" + cacheKey + " url=" + url);

        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setInstanceFollowRedirects(true);
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(30000);
        connection.setRequestProperty("User-Agent", userAgent);
        connection.setRequestProperty("Accept-Encoding", "identity");

        String cookies = CookieManager.getInstance().getCookie(url);
        if (cookies != null && !cookies.isEmpty()) {
            connection.setRequestProperty("Cookie", cookies);
        }

        int status = connection.getResponseCode();

        if (status < 200 || status >= 300) {
            throw new IOException("Unexpected HTTP " + status + " for " + url);
        }

        String contentType = connection.getContentType();

        try (InputStream input = connection.getInputStream();
             FileOutputStream output = new FileOutputStream(temp, false)) {
            byte[] buffer = new byte[64 * 1024];
            int read;

            while ((read = input.read(buffer)) != -1) {
                output.write(buffer, 0, read);
            }
        } finally {
            connection.disconnect();
        }

        if (temp.length() == 0) {
            if (!temp.delete()) {
                Log.w("KoelCache", "Cannot delete empty temp file: " + temp);
            }
            throw new IOException("Downloaded file is empty: " + url);
        }

        saveMimeType(cacheKey, contentType);
        saveSourceUrl(cacheKey, url);

        if (target.exists() && !target.delete()) {
            throw new IOException("Cannot replace cache file: " + target);
        }

        if (!temp.renameTo(target)) {
            throw new IOException("Cannot move temp cache file to target: " + target);
        }

        Log.d("KoelCache", "Cached media " + uuid + " key=" + cacheKey + " (" + target.length() + " bytes)");
    }

    public void prefetch(String url) {
        String cacheKey = cacheKey(url);

        if (cacheKey == null) {
            return;
        }

        if (hasCache(cacheKey)) {
            return;
        }

        if (!downloading.add(cacheKey)) {
            return;
        }

        executor.execute(() -> {
            try {
                download(url);
            } catch (IOException e) {
                Log.w("KoelCache", "Prefetch failed: " + url, e);
            } finally {
                downloading.remove(cacheKey);
            }
        });
    }

    public void shutdown() {
        executor.shutdownNow();
    }

    private static final class BoundedInputStream extends InputStream {
        private final InputStream delegate;
        private long remaining;

        private BoundedInputStream(InputStream delegate, long remaining) {
            this.delegate = delegate;
            this.remaining = remaining;
        }

        @Override
        public int read() throws IOException {
            if (remaining <= 0) {
                return -1;
            }

            int value = delegate.read();
            if (value != -1) {
                remaining--;
            }
            return value;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            if (remaining <= 0) {
                return -1;
            }

            int read = delegate.read(buffer, offset, (int) Math.min(length, remaining));
            if (read != -1) {
                remaining -= read;
            }
            return read;
        }

        @Override
        public void close() throws IOException {
            delegate.close();
        }
    }
}
