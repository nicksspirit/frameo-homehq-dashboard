package com.amoah.homehq;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

final class HomeHQDatabase extends SQLiteOpenHelper {
  static final int VERSION = 2;
  static final String FAHRENHEIT = "fahrenheit";
  static final String CELSIUS = "celsius";

  HomeHQDatabase(Context context) {
    super(context.getApplicationContext(), "homehq.db", null, VERSION);
  }

  @Override public void onCreate(SQLiteDatabase db) {
    createPhotos(db);
    createWeather(db);
  }

  @Override public void onOpen(SQLiteDatabase db) {
    super.onOpen(db);
    createPhotos(db);
    createWeather(db);
  }

  @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
    if (oldVersion < 1) createPhotos(db);
    if (oldVersion < 2) createWeather(db);
    if (newVersion > VERSION) throw new IllegalStateException("Unsupported database migration");
  }

  private static void createPhotos(SQLiteDatabase db) {
    db.execSQL("CREATE TABLE IF NOT EXISTS photos (id TEXT PRIMARY KEY, filename TEXT NOT NULL, "
        + "file_uri TEXT NOT NULL, mime_type TEXT NOT NULL, size_bytes INTEGER NOT NULL, "
        + "width INTEGER NOT NULL, height INTEGER NOT NULL, captured_date TEXT, "
        + "imported_at INTEGER NOT NULL, favourite INTEGER NOT NULL DEFAULT 0, "
        + "location TEXT, caption TEXT)");
  }

  private static void createWeather(SQLiteDatabase db) {
    db.execSQL("CREATE TABLE IF NOT EXISTS weather_preferences ("
        + "id INTEGER PRIMARY KEY CHECK (id = 1), "
        + "temperature_unit TEXT NOT NULL CHECK (temperature_unit IN ('fahrenheit', 'celsius')), "
        + "last_success_at INTEGER NOT NULL DEFAULT 0, "
        + "last_attempt_at INTEGER NOT NULL DEFAULT 0, "
        + "failure_category TEXT, failure_detail TEXT, failure_at INTEGER NOT NULL DEFAULT 0)");
    db.execSQL("INSERT OR IGNORE INTO weather_preferences "
        + "(id, temperature_unit, last_success_at, last_attempt_at, failure_at) "
        + "VALUES (1, 'fahrenheit', 0, 0, 0)");
    db.execSQL("CREATE TABLE IF NOT EXISTS frame_location ("
        + "id INTEGER PRIMARY KEY CHECK (id = 1), "
        + "source TEXT NOT NULL CHECK (source IN ('automatic', 'manual')), "
        + "label TEXT NOT NULL, latitude REAL NOT NULL, longitude REAL NOT NULL, "
        + "timezone TEXT NOT NULL, updated_at INTEGER NOT NULL)");
  }
}
