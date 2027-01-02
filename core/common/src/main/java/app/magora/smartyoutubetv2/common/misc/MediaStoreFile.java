package app.magora.smartyoutubetv2.common.misc;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteConstraintException;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Pure-Java wrapper around MediaStore API providing a File-like interface on Android 10+ scoped storage.
 */
@RequiresApi(29)
final class MediaStoreFile {
    private static final int COPY_BUF_BYTES = 16 * 1024;
    private final Context context;
    private final String path;
    private final String rootDir;
    private final String publicDirType;
    private final String mimeType;
    @Nullable private Uri cachedUri;

    MediaStoreFile(Context context, String path) {
        this(context, path, context.getPackageName(), Environment.DIRECTORY_DOCUMENTS, "application/octet-stream");
    }

    MediaStoreFile(Context context, String path, String rootDir) {
        this(context, path, rootDir, Environment.DIRECTORY_DOCUMENTS, "application/octet-stream");
    }

    MediaStoreFile(Context context, String path, String rootDir, String publicDirType) {
        this(context, path, rootDir, publicDirType, "application/octet-stream");
    }

    MediaStoreFile(Context context, String path, String rootDir, String publicDirType, String mimeType) {
        this.context = context;
        this.path = path;
        this.rootDir = rootDir;
        this.publicDirType = publicDirType;
        this.mimeType = mimeType;
    }

    private ContentResolver resolver() {
        return context.getContentResolver();
    }

    private String name() {
        int idx = path.lastIndexOf('/');
        return idx >= 0 ? path.substring(idx + 1) : path;
    }

    private String parent() {
        int idx = path.lastIndexOf('/');
        return idx >= 0 ? path.substring(0, idx) : "";
    }

    private String relativePath() {
        String p = parent();
        return p.isEmpty() ? (publicDirType + "/" + rootDir) : (publicDirType + "/" + rootDir + "/" + p);
    }

    private String fullRelativeDir() {
        return publicDirType + "/" + rootDir + "/" + path;
    }

    @Nullable
    private Uri findUri() {
        if (cachedUri != null) {
            return cachedUri;
        }
        String[] projection = {MediaStore.MediaColumns._ID};
        String selection = MediaStore.MediaColumns.DISPLAY_NAME + "=? AND "
                + MediaStore.MediaColumns.RELATIVE_PATH + "=?";
        String[] args = {name(), relativePath() + "/"};
        try (Cursor cursor = resolver().query(collectionUri(), projection, selection, args, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                long id = cursor.getLong(0);
                cachedUri = Uri.withAppendedPath(collectionUri(), Long.toString(id));
                return cachedUri;
            }
        }
        return null;
    }

    boolean exists() {
        return findUri() != null;
    }

    boolean createNewFile() {
        if (exists()) {
            return false;
        }
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, name());
        values.put(MediaStore.MediaColumns.MIME_TYPE, mimeType);
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath());
        try {
            cachedUri = resolver().insert(collectionUri(), values);
            return cachedUri != null;
        } catch (SQLiteConstraintException e) {
            return false;
        }
    }

    boolean delete() {
        Uri uri = findUri();
        if (uri == null) {
            return false;
        }
        boolean deleted = resolver().delete(uri, null, null) > 0;
        if (deleted) {
            cachedUri = null;
        }
        return deleted;
    }

    void copyFrom(File src) {
        Uri uri = findUri();
        if (uri == null) {
            createNewFile();
            uri = findUri();
        }
        if (uri == null) {
            return;
        }
        try (OutputStream out = resolver().openOutputStream(uri);
             InputStream in = new FileInputStream(src)) {
            if (out == null) {
                return;
            }
            byte[] buf = new byte[COPY_BUF_BYTES];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
        } catch (IOException ignored) {
        }
    }

    @Nullable
    String getStoredName() {
        Uri uri = findUri();
        if (uri == null) {
            return null;
        }
        String[] projection = {MediaStore.MediaColumns.DISPLAY_NAME};
        try (Cursor cursor = resolver().query(uri, projection, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                return cursor.getString(0);
            }
        }
        return null;
    }

    boolean isWritable() {
        Uri uri = findUri();
        if (uri == null) {
            createNewFile();
            uri = findUri();
        }
        if (uri == null) {
            return false;
        }
        try (OutputStream out = resolver().openOutputStream(uri)) {
            if (out != null) {
                out.write(new byte[0]);
            }
            String storedName = getStoredName();
            if (storedName != null && !storedName.equals(name())) {
                delete();
                return false;
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    List<MediaStoreFile> listFiles() {
        List<MediaStoreFile> list = new ArrayList<>();
        String[] projection = {MediaStore.MediaColumns.DISPLAY_NAME};
        String selection = MediaStore.MediaColumns.RELATIVE_PATH + "=?";
        String[] args = {fullRelativeDir() + "/"};
        try (Cursor cursor = resolver().query(collectionUri(), projection, selection, args, null)) {
            if (cursor != null) {
                while (cursor.moveToNext()) {
                    String fileName = cursor.getString(0);
                    if (!".dir".equals(fileName)) {
                        list.add(new MediaStoreFile(context, path + "/" + fileName, rootDir, publicDirType));
                    }
                }
            }
        }
        return list;
    }

    private Uri collectionUri() {
        if (Environment.DIRECTORY_MUSIC.equals(publicDirType)) {
            return MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
        } else if (Environment.DIRECTORY_MOVIES.equals(publicDirType)) {
            return MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
        } else if (Environment.DIRECTORY_PICTURES.equals(publicDirType)) {
            return MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
        }
        return MediaStore.Files.getContentUri("external");
    }
}
