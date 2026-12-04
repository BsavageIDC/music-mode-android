package io.github.bsavageidc.musicmode;

import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

/** The music files on the phone (Music, Downloads, anywhere Android has indexed audio). */
final class MusicLibrary {
    private MusicLibrary() { }

    static JSONArray list(Context ctx) {
        JSONArray out = new JSONArray();
        Uri base = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
        String[] cols = {MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.DISPLAY_NAME};
        // skip ringtones, notification sounds and short clips
        String where = MediaStore.Audio.Media.DURATION + " >= 20000 AND " + MediaStore.Audio.Media.IS_RINGTONE + " = 0 AND "
                + MediaStore.Audio.Media.IS_NOTIFICATION + " = 0 AND " + MediaStore.Audio.Media.IS_ALARM + " = 0";
        try (Cursor c = ctx.getContentResolver().query(base, cols, where, null, MediaStore.Audio.Media.TITLE + " COLLATE NOCASE")) {
            if (c == null) return out;
            while (c.moveToNext()) {
                long id = c.getLong(0);
                String title = c.getString(1);
                String artist = c.getString(2);
                if (title == null || title.isEmpty()) title = c.getString(4);
                if (artist == null || "<unknown>".equals(artist)) artist = "";
                JSONObject s = new JSONObject();
                s.put("id", id);
                s.put("uri", ContentUris.withAppendedId(base, id).toString());
                s.put("title", title);
                s.put("artist", artist);
                s.put("length", c.getLong(3) / 1000);
                out.put(s);
            }
        } catch (Exception e) {
            Log.w("MusicMode", "music library", e);
        }
        return out;
    }
}
