package com.poppinzhang.natsuko;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Non-exported test-APK ContentProvider with `grantUriPermissions="true"`.
 *
 * The app under test has no static permission to read these URIs; reads succeed only when a
 * sender grants `FLAG_GRANT_READ_URI_PERMISSION` and `CropBlackBorderShareActivity` forwards that
 * temporary grant to `CropBlackBorderShareService` before finishing.
 */
public final class CropShareTestProvider extends ContentProvider {
    public static final String AUTHORITY = "com.poppinzhang.natsuko.crop.tests";
    public static final int CONTENT_COLOR = 0xFFB84E62;

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public String getType(Uri uri) {
        String name = uri.getLastPathSegment();
        if (name != null && name.endsWith(".txt")) return "text/plain";
        return "image/png";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        String[] columns = projection == null
                ? new String[] { OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE }
                : projection;
        MatrixCursor cursor = new MatrixCursor(columns);
        Object[] row = new Object[columns.length];
        for (int index = 0; index < columns.length; index++) {
            if (OpenableColumns.DISPLAY_NAME.equals(columns[index])) {
                row[index] = uri.getLastPathSegment();
            }
        }
        cursor.addRow(row);
        return cursor;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException("Read-only test fixture");
        String name = uri.getLastPathSegment();
        if (name == null) throw new FileNotFoundException("Missing fixture name");

        if (name.startsWith("delayed")) {
            try {
                Thread.sleep(250L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        final byte[] payload;
        if (name.endsWith(".txt")) {
            payload = "Not an image".getBytes(StandardCharsets.UTF_8);
        } else if (name.startsWith("corrupt")) {
            payload = "Broken PNG bytes".getBytes(StandardCharsets.UTF_8);
        } else if (name.startsWith("unchanged")) {
            payload = createPng(false);
        } else if (name.startsWith("bordered") || name.startsWith("delayed")) {
            payload = createPng(true);
        } else {
            throw new FileNotFoundException("Unknown fixture: " + name);
        }

        try {
            ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createReliablePipe();
            Thread writer = new Thread(() -> {
                try (OutputStream output = new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])) {
                    output.write(payload);
                    output.flush();
                } catch (IOException ignored) {
                    // Closed by reader on cancellation.
                }
            }, "crop-share-test-pipe");
            writer.start();
            return pipe[0];
        } catch (IOException error) {
            FileNotFoundException wrapped = new FileNotFoundException("Unable to open pipe for " + name);
            wrapped.initCause(error);
            throw wrapped;
        }
    }

    private static byte[] createPng(boolean withBlackBorder) {
        Bitmap bitmap = Bitmap.createBitmap(20, 16, Bitmap.Config.ARGB_8888);
        try {
            if (withBlackBorder) {
                bitmap.eraseColor(Color.BLACK);
                for (int y = 4; y < 12; y++) {
                    for (int x = 4; x < 16; x++) {
                        bitmap.setPixel(x, y, CONTENT_COLOR);
                    }
                }
            } else {
                bitmap.eraseColor(Color.WHITE);
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes)) {
                throw new IllegalStateException("Failed to encode test PNG");
            }
            return bytes.toByteArray();
        } finally {
            bitmap.recycle();
        }
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException();
    }
}
