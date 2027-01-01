package com.amoah.homehq.db;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.Collections;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public final class HomeHQDatabase extends SQLiteOpenHelper {
  public static final int VERSION = 8;
  public static final String FAHRENHEIT = "fahrenheit";
  public static final String CELSIUS = "celsius";
  private static final String DELETED_KEY = "deleted_photo_ids";
  private static final String CANONICAL_LOWER_UUID =
      "[0-9a-f][0-9a-f][0-9a-f][0-9a-f][0-9a-f][0-9a-f][0-9a-f][0-9a-f]"
      + "-[0-9a-f][0-9a-f][0-9a-f][0-9a-f]"
      + "-[0-9a-f][0-9a-f][0-9a-f][0-9a-f]"
      + "-[0-9a-f][0-9a-f][0-9a-f][0-9a-f]"
      + "-[0-9a-f][0-9a-f][0-9a-f][0-9a-f][0-9a-f][0-9a-f][0-9a-f][0-9a-f]"
      + "[0-9a-f][0-9a-f][0-9a-f][0-9a-f]";
  private final Context context;

  public HomeHQDatabase(Context context) {
    super(Objects.requireNonNull(context, "context").getApplicationContext(), "homehq.db", null, VERSION);
    this.context = context.getApplicationContext();
  }

  @Override public void onCreate(SQLiteDatabase db) {
    createPhotos(db);
    createWeather(db);
    createDeletedPhotos(db);
    createTodoTasks(db);
    createShopping(db);
    seedShoppingUsuals(db);
    migrateDeletedPhotoPreferences(db);
  }

  @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
    if (oldVersion < 1) createPhotos(db);
    if (oldVersion < 2) createWeather(db);
    if (oldVersion < 3) {
      createDeletedPhotos(db);
      migrateDeletedPhotoPreferences(db);
    }
    if (oldVersion < 4) createTodoTasks(db);
    if (oldVersion < 5) createShopping(db);
    if (oldVersion < 6) seedShoppingUsuals(db);
    if (oldVersion < 7) repairSyntheticShoppingRows(db);
    if (oldVersion >= 1 && oldVersion < 8) db.execSQL("ALTER TABLE photos ADD COLUMN source TEXT NOT NULL DEFAULT 'provisioned'");
    if (newVersion > VERSION) throw new IllegalStateException("Unsupported database migration");
  }

  public void clearMigratedDeletionPreferences() {
    SharedPreferences preferences = context.getSharedPreferences("photo-library", Context.MODE_PRIVATE);
    if (preferences.contains(DELETED_KEY)) preferences.edit().remove(DELETED_KEY).commit();
  }

  private static void createPhotos(SQLiteDatabase db) {
    db.execSQL("CREATE TABLE IF NOT EXISTS photos (id TEXT PRIMARY KEY, filename TEXT NOT NULL, "
        + "file_uri TEXT NOT NULL, mime_type TEXT NOT NULL, size_bytes INTEGER NOT NULL, "
        + "width INTEGER NOT NULL, height INTEGER NOT NULL, captured_date TEXT, "
        + "imported_at INTEGER NOT NULL, favourite INTEGER NOT NULL DEFAULT 0, "
        + "location TEXT, caption TEXT, source TEXT NOT NULL DEFAULT 'provisioned')");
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

  private static void createDeletedPhotos(SQLiteDatabase db) {
    db.execSQL("CREATE TABLE IF NOT EXISTS photo_deletions (id TEXT PRIMARY KEY NOT NULL)");
  }

  private static void createTodoTasks(SQLiteDatabase db) {
    db.execSQL("CREATE TABLE IF NOT EXISTS todo_tasks ("
        + "id TEXT PRIMARY KEY NOT NULL, title TEXT NOT NULL, assigned_date TEXT NOT NULL, "
        + "created_date TEXT NOT NULL, created_at INTEGER NOT NULL, completed_date TEXT, "
        + "completed_at INTEGER, CHECK ((completed_date IS NULL) = (completed_at IS NULL)))");
    db.execSQL("CREATE INDEX IF NOT EXISTS todo_tasks_assigned_date ON todo_tasks(assigned_date)");
    db.execSQL("CREATE INDEX IF NOT EXISTS todo_tasks_completed_date ON todo_tasks(completed_date)");
  }

  private static void createShopping(SQLiteDatabase db) {
    db.execSQL("CREATE TABLE IF NOT EXISTS shopping_stores ("
        + "id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL COLLATE NOCASE UNIQUE)");
    db.execSQL("CREATE TABLE IF NOT EXISTS shopping_catalog ("
        + "id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL COLLATE NOCASE, "
        + "category TEXT NOT NULL COLLATE NOCASE, UNIQUE(name, category))");
    db.execSQL("CREATE TABLE IF NOT EXISTS shopping_items ("
        + "catalog_id TEXT PRIMARY KEY NOT NULL REFERENCES shopping_catalog(id) ON DELETE CASCADE, "
        + "quantity INTEGER NOT NULL CHECK (quantity > 0), "
        + "store_id TEXT REFERENCES shopping_stores(id) ON DELETE SET NULL)");
    db.execSQL("CREATE TABLE IF NOT EXISTS shopping_usuals ("
        + "id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL COLLATE NOCASE, "
        + "category TEXT NOT NULL COLLATE NOCASE, "
        + "preferred_store_id TEXT REFERENCES shopping_stores(id) ON DELETE SET NULL, "
        + "UNIQUE(name, category))");
  }

  private static void seedShoppingUsuals(SQLiteDatabase db) {
    seedUsual(db, "Milk 2%", "Dairy & Eggs");
    seedUsual(db, "Eggs", "Dairy & Eggs");
    seedUsual(db, "Bananas", "Produce");
    seedUsual(db, "Bread", "Bakery");
    seedUsual(db, "Apples", "Produce");
    seedUsual(db, "Coffee beans", "Pantry");
    seedUsual(db, "Greek yogurt", "Dairy & Eggs");
    seedUsual(db, "Cheddar", "Dairy & Eggs");
    seedUsual(db, "Butter", "Dairy & Eggs");
    seedUsual(db, "Baby spinach", "Produce");
    seedUsual(db, "Chicken thighs", "Meat & Fish");
    seedUsual(db, "Paper towels", "Household");
  }

  private static void seedUsual(SQLiteDatabase db, String name, String category) {
    try (Cursor existing = db.query("shopping_usuals", new String[] {"id"}, "name=? COLLATE NOCASE",
        new String[] {name}, null, null, null)) {
      if (existing.moveToFirst()) return;
    }
    ContentValues values = new ContentValues();
    values.put("id", "seed-usual-" + UUID.nameUUIDFromBytes((name + "\n" + category).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    values.put("name", name);
    values.put("category", category);
    db.insertWithOnConflict("shopping_usuals", null, values, SQLiteDatabase.CONFLICT_IGNORE);
  }

  private static void repairSyntheticShoppingRows(SQLiteDatabase db) {
    String syntheticCatalog = "c.name COLLATE BINARY = c.category COLLATE BINARY "
        + "AND c.name GLOB '" + CANONICAL_LOWER_UUID + "' "
        + "AND c.category GLOB '" + CANONICAL_LOWER_UUID + "' "
        + "AND NOT EXISTS (SELECT 1 FROM shopping_usuals u "
        + "WHERE u.name = c.name COLLATE NOCASE "
        + "AND u.category = c.category COLLATE NOCASE)";
    db.execSQL("DELETE FROM shopping_items WHERE quantity = 1 AND catalog_id IN ("
        + "SELECT c.id FROM shopping_catalog c WHERE " + syntheticCatalog + ")");
    db.execSQL("DELETE FROM shopping_catalog WHERE id IN ("
        + "SELECT c.id FROM shopping_catalog c WHERE " + syntheticCatalog
        + " AND NOT EXISTS (SELECT 1 FROM shopping_items i WHERE i.catalog_id = c.id))");
  }

  private void migrateDeletedPhotoPreferences(SQLiteDatabase db) {
    Set<String> ids = context.getSharedPreferences("photo-library", Context.MODE_PRIVATE)
        .getStringSet(DELETED_KEY, Collections.<String>emptySet());
    if (ids == null) return;
    for (String id : ids) {
      if (id == null || !id.matches("[a-f0-9]{64}")) continue;
      ContentValues values = new ContentValues();
      values.put("id", id);
      db.insertWithOnConflict("photo_deletions", null, values, SQLiteDatabase.CONFLICT_IGNORE);
    }
  }
}
