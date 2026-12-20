package id.dx29.gofileuploader;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.OpenableColumns;
import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;
import androidx.work.Data;
import androidx.work.ForegroundInfo;
import androidx.work.Worker;
import androidx.work.WorkerParameters;
import org.json.JSONObject;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.UUID;

public class UploadWorker extends Worker {
    public UploadWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    @NonNull
    @Override
    public Result doWork() {
        HttpURLConnection connection = null;
        try {
            Context context = getApplicationContext();
            if (Build.VERSION.SDK_INT >= 26) {
                android.app.NotificationChannel channel = new android.app.NotificationChannel(
                    "up", "Uploads", android.app.NotificationManager.IMPORTANCE_LOW);
                android.app.NotificationManager manager =
                    (android.app.NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
                manager.createNotificationChannel(channel);
            }

            String provider = getInputData().getString("provider");
            boolean buzzheavier = "Buzzheavier".equals(provider);
            android.app.Notification notification = new NotificationCompat.Builder(context, "up")
                .setSmallIcon(android.R.drawable.stat_sys_upload)
                .setContentTitle(buzzheavier ? "Buzzheavier upload" : "Gofile upload")
                .setContentText("Uploading…")
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build();

            setForegroundAsync(new ForegroundInfo(
                4201,
                notification,
                Build.VERSION.SDK_INT >= 29
                    ? android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC : 0
            )).get();

            String uriValue = getInputData().getString("uri");
            if (uriValue == null || uriValue.isEmpty()) return failure("No file selected");
            Uri uri = Uri.parse(uriValue);

            String filename = "upload.bin";
            long total = -1;
            try (Cursor cursor = context.getContentResolver().query(uri, null, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                    if (nameColumn >= 0) {
                        String candidate = cursor.getString(nameColumn);
                        if (candidate != null && !candidate.trim().isEmpty()) filename = candidate;
                    }
                    int sizeColumn = cursor.getColumnIndex(OpenableColumns.SIZE);
                    if (sizeColumn >= 0) total = cursor.getLong(sizeColumn);
                }
            }

            String tokenKey = buzzheavier ? "buzzheavier_account" : "gofile_token";
            String token = context.getSharedPreferences("cfg", 0).getString(tokenKey, "");
            String boundary = "----Gofile" + UUID.randomUUID().toString().replace("-", "");

            if (buzzheavier) {
                // Buzzheavier accepts a raw PUT body; no multipart wrapper is used.
                String safeName = filename.replace("#", "_").replace(";", "_")
                    .replace("|", "_").replace("\\", "_").replace("/", "_");
                String encodedName = URLEncoder.encode(safeName, "UTF-8").replace("+", "%20");
                String locationId = getInputData().getString("locationId");
                String uploadUrl = "https://w.buzzheavier.com/" + encodedName;
                if (locationId != null && !locationId.isEmpty()) uploadUrl += "?locationId=" + URLEncoder.encode(locationId, "UTF-8");
                connection = (HttpURLConnection) new URL(uploadUrl).openConnection();
                connection.setRequestMethod("PUT");
                connection.setDoOutput(true);
                connection.setConnectTimeout(30000);
                connection.setReadTimeout(180000);
                connection.setRequestProperty("Content-Type", "application/octet-stream");
                connection.setRequestProperty("Accept", "application/json");
                if (!token.isEmpty()) connection.setRequestProperty("Authorization", "Bearer " + token);
                if (total >= 0) connection.setFixedLengthStreamingMode(total);
                else connection.setChunkedStreamingMode(1024 * 1024);
            } else {
                String region = getInputData().getString("region");
                String host = "upload.gofile.io";
                if ("Singapore".equals(region)) host = "upload-ap-sgp.gofile.io";
                else if ("Hong Kong".equals(region)) host = "upload-ap-hkg.gofile.io";
                else if ("Tokyo".equals(region)) host = "upload-ap-tyo.gofile.io";

                connection = (HttpURLConnection) new URL("https://" + host + "/uploadfile").openConnection();
                connection.setRequestMethod("POST");
                connection.setDoOutput(true);
                connection.setConnectTimeout(30000);
                connection.setReadTimeout(180000);
                connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
                connection.setRequestProperty("Accept", "application/json");
                if (!token.isEmpty()) connection.setRequestProperty("Authorization", "Bearer " + token);
                connection.setChunkedStreamingMode(1024 * 1024);
            }

            long startTime = System.currentTimeMillis();
            long sent = 0;
            long lastUpdate = startTime;

            try (InputStream input = context.getContentResolver().openInputStream(uri);
                 OutputStream output = new BufferedOutputStream(connection.getOutputStream(), 1024 * 1024)) {
                if (input == null) throw new IOException("Cannot read selected file");

                if (!buzzheavier) {
                    write(output, "--" + boundary + "\r\n"
                        + "Content-Disposition: form-data; name=\"file\"; filename=\""
                        + filename.replace("\"", "_") + "\"\r\n"
                        + "Content-Type: application/octet-stream\r\n\r\n");
                }

                byte[] buffer = new byte[1024 * 1024];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (isStopped()) throw new IOException("Upload cancelled");
                    output.write(buffer, 0, count);
                    sent += count;

                    long now = System.currentTimeMillis();
                    if (now - lastUpdate >= 1000) {
                        output.flush();
                        long bytesPerSecond = sent * 1000 / Math.max(1, now - startTime);
                        int percent = total > 0
                            ? (int) Math.min(99, sent * 100 / total) : 0;
                        setProgressAsync(new Data.Builder()
                            .putInt("pct", percent)
                            .putLong("bps", bytesPerSecond)
                            .build());
                        lastUpdate = now;
                    }
                }

                if (!buzzheavier) write(output, "\r\n--" + boundary + "--\r\n");
                output.flush();
            }

            int httpCode = connection.getResponseCode();
            InputStream response = (httpCode >= 200 && httpCode < 300)
                ? connection.getInputStream() : connection.getErrorStream();
            StringBuilder responseBody = new StringBuilder();
            if (response != null) {
                try (InputStream stream = response) {
                    byte[] responseBuffer = new byte[8192];
                    int read;
                    while ((read = stream.read(responseBuffer)) != -1) {
                        responseBody.append(new String(responseBuffer, 0, read,
                            java.nio.charset.StandardCharsets.UTF_8));
                    }
                }
            }

            if (httpCode < 200 || httpCode >= 300) {
                String detail = responseBody.toString();
                return failure("HTTP " + httpCode + (detail.isEmpty() ? "" : ": " + detail));
            }

            String downloadUrl;
            if (buzzheavier) {
                JSONObject root = new JSONObject(responseBody.toString());
                JSONObject data = root.optJSONObject("data");
                String fileId = data != null ? data.optString("id", "") : root.optString("id", "");
                if (fileId.isEmpty()) return failure("Buzzheavier response did not contain a file ID: " + responseBody);
                downloadUrl = "https://buzzheavier.com/" + fileId;
            } else {
                JSONObject root = new JSONObject(responseBody.toString());
                if (!"ok".equals(root.optString("status"))) {
                    return failure(root.optString("status", "Unexpected Gofile response"));
                }
                downloadUrl = root.getJSONObject("data").optString("downloadPage", "");
                if (downloadUrl.isEmpty()) return failure("No downloadPage in Gofile API response");
            }

            setProgressAsync(new Data.Builder().putInt("pct", 100).putLong("bps", 0).build());
            return Result.success(new Data.Builder().putString("url", downloadUrl).build());

        } catch (Exception exception) {
            String message = exception.getMessage();
            return failure(message == null ? "Upload error" : message);
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private Result failure(String message) {
        return Result.failure(new Data.Builder().putString("error", message).build());
    }

    private static void write(OutputStream output, String value) throws IOException {
        output.write(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
