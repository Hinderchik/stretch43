package com.steelrubicon.stretch43;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;

/**
 * Read-only провайдер настроек. system_server (хук модуля) не может читать
 * /data/data приложения напрямую, поэтому забирает JSON отсюда.
 *
 * Настройки лежат в device-protected storage: провайдер помечен
 * directBootAware, поэтому читается даже до первой разблокировки телефона.
 */
public class ConfigProvider extends ContentProvider {

    public static final String AUTHORITY = "com.steelrubicon.stretch43.config";
    public static final String PREFS = "stretch43";
    public static final String KEY = "config";

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        String json = "{}";
        Context ctx = getContext();
        if (ctx != null) {
            Context de = ctx.createDeviceProtectedStorageContext();
            SharedPreferences p = (de != null ? de : ctx)
                    .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            json = p.getString(KEY, "{}");
        }
        MatrixCursor cursor = new MatrixCursor(new String[]{"json"});
        cursor.addRow(new Object[]{json});
        return cursor;
    }

    @Override
    public String getType(Uri uri) {
        return "vnd.android.cursor.item/vnd.stretch43.config";
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
