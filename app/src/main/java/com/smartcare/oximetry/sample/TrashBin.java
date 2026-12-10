package com.smartcare.oximetry.sample;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.util.Log;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Thùng rác cho file pending ({@code Download/OximeterData/Trash}). User chỉ có thể khôi phục file
 * về pending; file tự bị xoá vĩnh viễn sau {@link #RETENTION_MS} kể từ lúc vào thùng rác.
 * Mốc thời gian lưu trong SharedPreferences (displayName → epoch ms), không dựa vào mtime của file
 * vì {@link File#renameTo} giữ nguyên mtime cũ và sẽ khiến file bị xoá sớm.
 */
public final class TrashBin {
    private static final String TAG = "TrashBin";
    public static final long RETENTION_MS = TimeUnit.DAYS.toMillis(30);
    private static final String PREFS = "trash_bin";
    private static final String PENDING_REL_PATH = "Download/" + OximeterDataFileIndex.FOLDER_NAME;
    private static final String TRASH_REL_PATH =
            PENDING_REL_PATH + "/" + OximeterDataFileIndex.TRASH_SUBDIR;

    private TrashBin() {
    }

    /** Chuyển một file pending vào thùng rác. Từ chối file đang được ghi (recording hiện tại). */
    public static boolean moveToTrash(Context context, OximeterDataFileIndex.FileEntry entry) {
        String uriStr = entry.uri.toString();
        if (uriStr.equals(OximeterDataWriterFunctions.getCurrentOpenFileUriString())) {
            FileLogger.logWarningEvent("FILES", "TRASH_SKIP_OPEN_FILE", "uri=" + uriStr);
            return false;
        }
        if (!move(context, entry, TRASH_REL_PATH, OximeterDataFileIndex.getTrashDirectory())) {
            FileLogger.logWarningEvent("FILES", "TRASH_MOVE_FAILED", "name=" + entry.displayName);
            return false;
        }
        prefs(context).edit().putLong(entry.displayName, System.currentTimeMillis()).apply();
        AppRecordingRegistry.markUploaded(context, uriStr);
        FileLogger.logEvent("FILES", "TRASH_MOVED", "name=" + entry.displayName);
        return true;
    }

    /** Khôi phục file từ thùng rác về lại thư mục pending. */
    public static boolean restore(Context context, OximeterDataFileIndex.FileEntry entry) {
        if (!move(context, entry, PENDING_REL_PATH, OximeterDataFileIndex.getPendingDirectory())) {
            FileLogger.logWarningEvent("FILES", "TRASH_RESTORE_FAILED", "name=" + entry.displayName);
            return false;
        }
        prefs(context).edit().remove(entry.displayName).apply();
        FileLogger.logEvent("FILES", "TRASH_RESTORED", "name=" + entry.displayName);
        return true;
    }

    /** Thời điểm file sẽ bị xoá vĩnh viễn. */
    public static long expiresAt(Context context, String displayName) {
        return trashedAt(context, displayName) + RETENTION_MS;
    }

    /** Liệt kê thùng rác, xoá vĩnh viễn file đã quá hạn và trả về các file còn lại. Chạy ngoài main thread. */
    public static List<OximeterDataFileIndex.FileEntry> purgeExpired(Context context) {
        long now = System.currentTimeMillis();
        List<OximeterDataFileIndex.FileEntry> kept = new ArrayList<>();
        for (OximeterDataFileIndex.FileEntry e : OximeterDataFileIndex.queryTrashFiles(context)) {
            if (isExpired(trashedAt(context, e.displayName), now)
                    && FileUploader.deleteUri(context, e.uri)) {
                prefs(context).edit().remove(e.displayName).apply();
                FileLogger.logEvent("FILES", "TRASH_PURGED", "name=" + e.displayName);
            } else {
                kept.add(e);
            }
        }
        return kept;
    }

    static boolean isExpired(long trashedAtMs, long nowMs) {
        return nowMs - trashedAtMs >= RETENTION_MS;
    }

    /**
     * Mốc vào thùng rác. File chưa có mốc (vd. app data bị xoá) được tính từ lần đầu thấy nó,
     * để không bao giờ bị xoá sớm hơn 30 ngày.
     */
    private static long trashedAt(Context context, String displayName) {
        SharedPreferences p = prefs(context);
        long t = p.getLong(displayName, 0L);
        if (t <= 0L) {
            t = System.currentTimeMillis();
            p.edit().putLong(displayName, t).apply();
        }
        return t;
    }

    private static boolean move(Context context, OximeterDataFileIndex.FileEntry entry,
                                String relativePath, File dir) {
        Uri uri = entry.uri;
        if ("file".equals(uri.getScheme())) {
            File src = new File(uri.getPath());
            if (!dir.isDirectory() && !dir.mkdirs()) {
                Log.e(TAG, "Cannot create " + dir);
                return false;
            }
            return src.renameTo(new File(dir, src.getName()));
        }
        return FileUploader.moveFileFromUri(context, uri.toString(), relativePath);
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
