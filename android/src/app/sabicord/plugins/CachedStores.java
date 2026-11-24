package app.sabicord.plugins;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;

import org.json.JSONArray;

import java.io.File;

/** Key-only access to the current account's Phoenix cache. */
final class CachedStores {
    private final File root;

    CachedStores(File root) {
        this.root = root;
    }

    String guildIds(String account) {
        JSONArray ids = new JSONArray();
        if (account == null || !account.matches("[0-9]{15,20}")) return ids.toString();
        File cache = new File(new File(root, account), "cache.sqlite");
        if (!cache.isFile()) return ids.toString();
        try (SQLiteDatabase db = SQLiteDatabase.openDatabase(cache.getPath(), null,
                SQLiteDatabase.OPEN_READONLY | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
             Cursor keys = db.rawQuery("SELECT k FROM guilds WHERE length(k) BETWEEN 15 AND 20 " +
                     "AND k NOT GLOB '*[^0-9]*' ORDER BY k", null)) {
            while (keys.moveToNext()) ids.put(keys.getString(0));
        } catch (SQLiteException error) {
            throw new IllegalStateException("Phoenix guild cache unavailable");
        }
        return ids.toString();
    }
}
