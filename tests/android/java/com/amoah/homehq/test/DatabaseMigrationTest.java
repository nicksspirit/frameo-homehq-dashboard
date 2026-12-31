package com.amoah.homehq.test;

import android.app.Instrumentation;
import android.content.ContentValues;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;
import android.util.Log;

import com.amoah.homehq.photos.PhotoPolicy;
import com.amoah.homehq.db.HomeHQDatabase;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.HashSet;
import java.util.Set;

public final class DatabaseMigrationTest extends Instrumentation {
  private static final String V2_DATABASE = "homehq-migration-v2-test.db";
  private static final String FRESH_DATABASE = "homehq-migration-fresh-test.db";
  private static final String V2_PREFERENCES = "homehq-migration-v2-test";
  private static final String FRESH_PREFERENCES = "homehq-migration-fresh-test";
  private static final String MIGRATED_ID =
      "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
  private static final String INVALID_ID = "../invalid-photo-id";

  @Override public void onStart() {
    Bundle result = new Bundle();
    try {
      Log.i("HomeHQMigrationTest", "runner started");
      runMigrationChecks(getTargetContext(), getContext());
      Log.i("HomeHQMigrationTest", "migration assertions passed");
      result.putString("stream", "PASS: isolated Android database migration checks\n");
      finish(0, result);
    } catch (Throwable failure) {
      result.putString("stream", "FAIL: " + failure + "\n");
      finish(1, result);
    }
  }

  private static void runMigrationChecks(Context context, Context testContext) throws Exception {
    Context v2 = new IsolatedContext(context, V2_DATABASE, V2_PREFERENCES);
    Context fresh = new IsolatedContext(context, FRESH_DATABASE, FRESH_PREFERENCES);
    v2.deleteDatabase(V2_DATABASE);
    fresh.deleteDatabase(FRESH_DATABASE);
    clearPreferences(v2, V2_PREFERENCES);
    clearPreferences(fresh, FRESH_PREFERENCES);
    File marker = new File(testContext.getFilesDir(), "migration-test-preserved-photo.bin");
    try {
      seedV2Database(v2, marker);
      SharedPreferences preferences = v2.getSharedPreferences(V2_PREFERENCES, Context.MODE_PRIVATE);
      Set<String> ids = new HashSet<>();
      ids.add(MIGRATED_ID);
      ids.add(INVALID_ID);
      require(preferences.edit().putStringSet("deleted_photo_ids", ids).commit(),
          "legacy preferences seed must commit");

      expectInterruptedUpgrade(v2, preferences);
      retryUpgrade(v2, preferences, marker);
      freshInstallImportsLegacyDeletion(fresh);
    } finally {
      v2.deleteDatabase(V2_DATABASE);
      fresh.deleteDatabase(FRESH_DATABASE);
      clearPreferences(v2, V2_PREFERENCES);
      clearPreferences(fresh, FRESH_PREFERENCES);
      marker.delete();
    }
  }

  private static void seedV2Database(Context context, File marker) throws Exception {
    File parent = marker.getParentFile();
    if (!parent.isDirectory() && !parent.mkdirs()) throw new AssertionError("test file directory unavailable");
    try (FileOutputStream output = new FileOutputStream(marker)) {
      output.write(new byte[] {11, 22, 33, 44});
      output.getFD().sync();
    }
    SQLiteDatabase db = context.openOrCreateDatabase(V2_DATABASE, Context.MODE_PRIVATE, null);
    try {
      db.execSQL("CREATE TABLE photos (id TEXT PRIMARY KEY, filename TEXT NOT NULL, "
          + "file_uri TEXT NOT NULL, mime_type TEXT NOT NULL, size_bytes INTEGER NOT NULL, "
          + "width INTEGER NOT NULL, height INTEGER NOT NULL, captured_date TEXT, "
          + "imported_at INTEGER NOT NULL, favourite INTEGER NOT NULL DEFAULT 0, "
          + "location TEXT, caption TEXT)");
      db.execSQL("CREATE TABLE weather_preferences (id INTEGER PRIMARY KEY CHECK (id = 1), "
          + "temperature_unit TEXT NOT NULL, last_success_at INTEGER NOT NULL, "
          + "last_attempt_at INTEGER NOT NULL, failure_category TEXT, failure_detail TEXT, "
          + "failure_at INTEGER NOT NULL)");
      db.execSQL("CREATE TABLE frame_location (id INTEGER PRIMARY KEY CHECK (id = 1), "
          + "source TEXT NOT NULL, label TEXT NOT NULL, latitude REAL NOT NULL, "
          + "longitude REAL NOT NULL, timezone TEXT NOT NULL, updated_at INTEGER NOT NULL)");
      ContentValues photo = new ContentValues();
      photo.put("id", MIGRATED_ID);
      photo.put("filename", "preserved.bin");
      photo.put("file_uri", marker.getAbsolutePath());
      photo.put("mime_type", "application/octet-stream");
      photo.put("size_bytes", 4);
      photo.put("width", 1);
      photo.put("height", 1);
      photo.put("imported_at", 101L);
      photo.put("favourite", 1);
      photo.put("location", "Kitchen");
      photo.put("caption", "Keep this photo");
      require(db.insertOrThrow("photos", null, photo) > 0, "v2 photo seed failed");
      db.execSQL("INSERT INTO weather_preferences VALUES (1, 'celsius', 201, 202, 'weather_unavailable', 'saved', 203)");
      db.execSQL("INSERT INTO frame_location VALUES (1, 'manual', 'Seattle', 47.6, -122.3, 'America/Los_Angeles', 204)");
      db.execSQL("CREATE TABLE photo_deletions (wrong_column TEXT)");
      db.setVersion(2);
    } finally {
      db.close();
    }
  }

  private static void expectInterruptedUpgrade(Context context, SharedPreferences preferences) {
    HomeHQDatabase database = new HomeHQDatabase(context);
    boolean interrupted = false;
    try {
      database.getWritableDatabase();
    } catch (RuntimeException expected) {
      interrupted = true;
    } finally {
      database.close();
    }
    require(interrupted, "broken deletion table must interrupt migration");
    SQLiteDatabase rolledBack = context.openOrCreateDatabase(V2_DATABASE, Context.MODE_PRIVATE, null);
    try {
      require(rolledBack.getVersion() == 2, "failed migration must roll back database version");
    } finally {
      rolledBack.close();
    }
    require(preferences.contains("deleted_photo_ids"), "failed migration must retain legacy preferences");
  }

  private static void retryUpgrade(Context context, SharedPreferences preferences, File marker) {
    SQLiteDatabase repair = context.openOrCreateDatabase(V2_DATABASE, Context.MODE_PRIVATE, null);
    repair.execSQL("DROP TABLE photo_deletions");
    repair.close();
    HomeHQDatabase database = new HomeHQDatabase(context);
    SQLiteDatabase upgraded = database.getWritableDatabase();
    try {
      require(upgraded.getVersion() == HomeHQDatabase.VERSION, "retry must finish schema version 3");
      require(hasDeletion(upgraded, MIGRATED_ID), "valid legacy deletion must migrate");
      require(!hasDeletion(upgraded, INVALID_ID), "invalid legacy deletion must be ignored");
      require(!PhotoPolicy.shouldImport(hasDeletion(upgraded, MIGRATED_ID)),
          "reseed must not import a deleted photo");
      require(photoCount(upgraded, MIGRATED_ID) == 1, "existing photo row must be preserved");
      require(favourite(upgraded, MIGRATED_ID), "photo favourite must be preserved");
      require("celsius".equals(scalarText(upgraded,
          "SELECT temperature_unit FROM weather_preferences WHERE id=1")),
          "weather temperature unit must be preserved");
      require(scalarLong(upgraded,
          "SELECT last_success_at FROM weather_preferences WHERE id=1") == 201,
          "weather snapshot metadata must be preserved");
      require(scalarLong(upgraded,
          "SELECT last_attempt_at FROM weather_preferences WHERE id=1") == 202,
          "weather attempt metadata must be preserved");
      require("weather_unavailable".equals(scalarText(upgraded,
          "SELECT failure_category FROM weather_preferences WHERE id=1")),
          "weather failure category must be preserved");
      require("saved".equals(scalarText(upgraded,
          "SELECT failure_detail FROM weather_preferences WHERE id=1")),
          "weather failure detail must be preserved");
      require("Seattle".equals(scalarText(upgraded,
          "SELECT label FROM frame_location WHERE id=1")), "frame location must be preserved");
      require(marker.isFile() && marker.length() == 4, "photo file must be preserved");
      try (FileInputStream input = new FileInputStream(marker)) {
        require(input.read() == 11 && input.read() == 22 && input.read() == 33
            && input.read() == 44, "photo file contents must be preserved");
      } catch (Exception failure) {
        throw new AssertionError("photo file must remain readable", failure);
      }
      require(marker.getAbsolutePath().equals(scalarText(upgraded,
          "SELECT file_uri FROM photos WHERE id='" + MIGRATED_ID + "'")),
          "photo file reference must be preserved");
      database.clearMigratedDeletionPreferences();
    } finally {
      database.close();
    }
    require(!preferences.contains("deleted_photo_ids"), "successful migration cleanup must clear legacy preferences");
  }

  private static void freshInstallImportsLegacyDeletion(Context context) {
    SharedPreferences preferences = context.getSharedPreferences(FRESH_PREFERENCES, Context.MODE_PRIVATE);
    Set<String> ids = new HashSet<>();
    ids.add(MIGRATED_ID);
    ids.add(INVALID_ID);
    require(preferences.edit().putStringSet("deleted_photo_ids", ids).commit(),
        "fresh legacy preferences seed must commit");
    HomeHQDatabase database = new HomeHQDatabase(context);
    SQLiteDatabase created = database.getWritableDatabase();
    try {
      require(created.getVersion() == HomeHQDatabase.VERSION, "fresh install must create current schema");
      require(hasDeletion(created, MIGRATED_ID), "fresh install must retain legacy deletion");
      require(!hasDeletion(created, INVALID_ID), "fresh install must ignore invalid deletion");
    } finally {
      database.close();
    }
  }

  private static boolean hasDeletion(SQLiteDatabase db, String id) {
    try (Cursor row = db.query("photo_deletions", new String[] {"id"}, "id=?",
        new String[] {id}, null, null, null)) {
      return row.moveToFirst();
    }
  }

  private static int photoCount(SQLiteDatabase db, String id) {
    try (Cursor row = db.query("photos", new String[] {"id"}, "id=?",
        new String[] {id}, null, null, null)) {
      return row.getCount();
    }
  }

  private static boolean favourite(SQLiteDatabase db, String id) {
    try (Cursor row = db.query("photos", new String[] {"favourite"}, "id=?",
        new String[] {id}, null, null, null)) {
      return row.moveToFirst() && row.getInt(0) == 1;
    }
  }

  private static String scalarText(SQLiteDatabase db, String sql) {
    try (Cursor row = db.rawQuery(sql, null)) {
      return row.moveToFirst() ? row.getString(0) : null;
    }
  }

  private static long scalarLong(SQLiteDatabase db, String sql) {
    try (Cursor row = db.rawQuery(sql, null)) {
      return row.moveToFirst() ? row.getLong(0) : -1;
    }
  }

  private static void clearPreferences(Context context, String name) {
    context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit();
  }

  private static void require(boolean condition, String message) {
    if (!condition) throw new AssertionError(message);
  }

  private static final class IsolatedContext extends ContextWrapper {
    private final String databaseName;
    private final String preferencesName;

    IsolatedContext(Context base, String databaseName, String preferencesName) {
      super(base);
      this.databaseName = databaseName;
      this.preferencesName = preferencesName;
    }

    @Override public Context getApplicationContext() {
      return this;
    }

    @Override public java.io.File getDatabasePath(String name) {
      return super.getDatabasePath("homehq.db".equals(name) ? databaseName : name);
    }

    @Override public SQLiteDatabase openOrCreateDatabase(String name, int mode,
        SQLiteDatabase.CursorFactory factory) {
      String isolatedName = "homehq.db".equals(name) ? databaseName : name;
      return getBaseContext().openOrCreateDatabase(isolatedName, mode, factory);
    }

    @Override public SharedPreferences getSharedPreferences(String name, int mode) {
      return getBaseContext().getSharedPreferences(
          "photo-library".equals(name) ? preferencesName : name, mode);
    }
  }
}
