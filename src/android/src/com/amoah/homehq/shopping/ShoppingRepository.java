package com.amoah.homehq.shopping;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import com.amoah.homehq.db.HomeHQDatabase;
import com.amoah.homehq.core.Result;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public final class ShoppingRepository implements AutoCloseable {
  private final HomeHQDatabase database;
  private boolean closed;

  public ShoppingRepository(Context context) {
    database = new HomeHQDatabase(Objects.requireNonNull(context, "context").getApplicationContext());
  }

  public synchronized String read() throws JSONException {
    ensureOpen();
    SQLiteDatabase db = database.getReadableDatabase();
    return ShoppingJson.serialize(snapshot(db));
  }

  public synchronized String addItem(String name, String category, String quantity, String storeId)
      throws JSONException {
    ensureOpen();
    ShoppingPolicy.Entry entry = entry(name, category, parseQuantity(quantity), cleanOptional(storeId));
    SQLiteDatabase db = database.getWritableDatabase();
    transaction(db, () -> {
      validateStore(db, entry.storeId());
      String catalogId = catalogId(db, entry.name(), entry.category());
      if (catalogId == null) {
        catalogId = UUID.randomUUID().toString();
        insertCatalog(db, catalogId, entry.name(), entry.category());
      }
      addToActiveList(db, catalogId, entry.quantity(), entry.storeId());
    });
    return ShoppingJson.serialize(snapshot(db));
  }

  public synchronized String addCatalogItem(String id, String quantity, String storeId) throws JSONException {
    ensureOpen();
    validId(id);
    int amount = parseQuantity(quantity);
    SQLiteDatabase db = database.getWritableDatabase();
    transaction(db, () -> {
      validateStore(db, storeId);
      if (!catalogExists(db, id)) throw missing();
      addToActiveList(db, id, amount, cleanOptional(storeId));
    });
    return ShoppingJson.serialize(snapshot(db));
  }

  public synchronized String setQuantity(String id, String quantity) throws JSONException {
    ensureOpen();
    validId(id);
    int value = parseQuantity(quantity);
    SQLiteDatabase db = database.getWritableDatabase();
    ContentValues values = new ContentValues();
    values.put("quantity", value);
    if (db.update("shopping_items", values, "catalog_id=?", new String[] {id}) == 0) throw missing();
    return ShoppingJson.serialize(snapshot(db));
  }

  public synchronized String checkOff(String id) throws JSONException {
    ensureOpen();
    validId(id);
    SQLiteDatabase db = database.getWritableDatabase();
    if (db.delete("shopping_items", "catalog_id=?", new String[] {id}) == 0) throw missing();
    return ShoppingJson.serialize(snapshot(db));
  }

  public synchronized String clear() throws JSONException {
    ensureOpen();
    SQLiteDatabase db = database.getWritableDatabase();
    db.delete("shopping_items", null, null);
    return ShoppingJson.serialize(snapshot(db));
  }

  public synchronized String addStore(String name) throws JSONException {
    ensureOpen();
    String cleanName = validName(name);
    SQLiteDatabase db = database.getWritableDatabase();
    ContentValues values = new ContentValues();
    values.put("id", UUID.randomUUID().toString());
    values.put("name", cleanName);
    try {
      db.insertOrThrow("shopping_stores", null, values);
    } catch (android.database.sqlite.SQLiteConstraintException duplicate) {
      throw conflict("store_exists");
    }
    return ShoppingJson.serialize(snapshot(db));
  }

  public synchronized String renameStore(String id, String name) throws JSONException {
    ensureOpen();
    validId(id);
    String cleanName = validName(name);
    SQLiteDatabase db = database.getWritableDatabase();
    ContentValues values = new ContentValues();
    values.put("name", cleanName);
    try {
      if (db.update("shopping_stores", values, "id=?", new String[] {id}) == 0) throw missing();
    } catch (android.database.sqlite.SQLiteConstraintException duplicate) {
      throw conflict("store_exists");
    }
    return ShoppingJson.serialize(snapshot(db));
  }

  public synchronized String removeStore(String id) throws JSONException {
    ensureOpen();
    validId(id);
    SQLiteDatabase db = database.getWritableDatabase();
    transaction(db, () -> {
      if (!storeExists(db, id)) throw missing();
      ContentValues unassigned = new ContentValues();
      unassigned.putNull("store_id");
      db.update("shopping_items", unassigned, "store_id=?", new String[] {id});
      ContentValues noPreferredStore = new ContentValues();
      noPreferredStore.putNull("preferred_store_id");
      db.update("shopping_usuals", noPreferredStore, "preferred_store_id=?", new String[] {id});
      db.delete("shopping_stores", "id=?", new String[] {id});
    });
    return ShoppingJson.serialize(snapshot(db));
  }

  public synchronized String addUsual(String name, String category, String preferredStoreId) throws JSONException {
    ensureOpen();
    String cleanName = validName(name);
    String cleanCategory = validCategory(category);
    String cleanStoreId = cleanOptional(preferredStoreId);
    SQLiteDatabase db = database.getWritableDatabase();
    transaction(db, () -> {
      validateStore(db, cleanStoreId);
      ContentValues values = new ContentValues();
      values.put("id", UUID.randomUUID().toString());
      values.put("name", cleanName);
      values.put("category", cleanCategory);
      putNullable(values, "preferred_store_id", cleanStoreId);
      try {
        db.insertOrThrow("shopping_usuals", null, values);
      } catch (android.database.sqlite.SQLiteConstraintException duplicate) {
        throw conflict("usual_exists");
      }
    });
    return ShoppingJson.serialize(snapshot(db));
  }

  public synchronized String updateUsual(String id, String name, String category, String preferredStoreId)
      throws JSONException {
    ensureOpen();
    Result<ShoppingPolicy.UsualUpdate, ShoppingPolicy.Error> validated =
        ShoppingPolicy.validateUsualUpdate(id, name, category, cleanOptional(preferredStoreId));
    if (!validated.isOk()) throw invalid(validated.error);
    ShoppingPolicy.UsualUpdate update = validated.value;
    String cleanName = update.name();
    String cleanCategory = update.category();
    String cleanStoreId = update.preferredStoreId();
    SQLiteDatabase db = database.getWritableDatabase();
    validateStore(db, cleanStoreId);
    ContentValues values = new ContentValues();
    values.put("name", cleanName);
    values.put("category", cleanCategory);
    putNullable(values, "preferred_store_id", cleanStoreId);
    try {
      if (db.update("shopping_usuals", values, "id=?", new String[] {id}) == 0) throw missing();
    } catch (android.database.sqlite.SQLiteConstraintException duplicate) {
      throw conflict("usual_exists");
    }
    return ShoppingJson.serialize(snapshot(db));
  }

  public synchronized String removeUsual(String id) throws JSONException {
    ensureOpen();
    validId(id);
    SQLiteDatabase db = database.getWritableDatabase();
    if (db.delete("shopping_usuals", "id=?", new String[] {id}) == 0) throw missing();
    return ShoppingJson.serialize(snapshot(db));
  }

  public synchronized String addUsualToList(String id) throws JSONException {
    ensureOpen();
    validId(id);
    SQLiteDatabase db = database.getWritableDatabase();
    transaction(db, () -> {
      ShoppingPolicy.Usual usual = findUsual(db, id);
      if (usual == null) throw missing();
      addNamedItem(db, usual.name(), usual.category(), 1, usual.preferredStoreId());
    });
    return ShoppingJson.serialize(snapshot(db));
  }

  @Override public synchronized void close() {
    if (closed) return;
    closed = true;
    database.close();
  }

  private ShoppingPolicy.Snapshot snapshot(SQLiteDatabase db) {
    List<ShoppingPolicy.Item> items = new ArrayList<>();
    List<ShoppingPolicy.CatalogItem> recyclable = new ArrayList<>();
    try (Cursor cursor = db.rawQuery("SELECT c.id,c.name,c.category,i.quantity,i.store_id "
        + "FROM shopping_catalog c JOIN shopping_items i ON i.catalog_id=c.id "
        + "ORDER BY c.category COLLATE NOCASE,c.name COLLATE NOCASE,c.id", null)) {
      while (cursor.moveToNext()) items.add(new ShoppingPolicy.Item(cursor.getString(0), cursor.getString(1),
          cursor.getString(2), cursor.getInt(3), cursor.isNull(4) ? null : cursor.getString(4)));
    }
    try (Cursor cursor = db.rawQuery("SELECT c.id,c.name,c.category FROM shopping_catalog c "
        + "LEFT JOIN shopping_items i ON i.catalog_id=c.id WHERE i.catalog_id IS NULL "
        + "ORDER BY c.category COLLATE NOCASE,c.name COLLATE NOCASE,c.id", null)) {
      while (cursor.moveToNext()) recyclable.add(new ShoppingPolicy.CatalogItem(
          cursor.getString(0), cursor.getString(1), cursor.getString(2)));
    }
    List<ShoppingPolicy.Store> stores = new ArrayList<>();
    try (Cursor cursor = db.query("shopping_stores", new String[] {"id", "name"}, null, null, null, null,
        "name COLLATE NOCASE,id")) {
      while (cursor.moveToNext()) stores.add(new ShoppingPolicy.Store(cursor.getString(0), cursor.getString(1)));
    }
    List<ShoppingPolicy.Usual> usuals = new ArrayList<>();
    try (Cursor cursor = db.query("shopping_usuals", new String[] {"id", "name", "category", "preferred_store_id"},
        null, null, null, null, "name COLLATE NOCASE,id")) {
      while (cursor.moveToNext()) usuals.add(new ShoppingPolicy.Usual(cursor.getString(0), cursor.getString(1),
          cursor.getString(2), cursor.isNull(3) ? null : cursor.getString(3)));
    }
    return new ShoppingPolicy.Snapshot(items, recyclable, stores, usuals);
  }

  private void addNamedItem(SQLiteDatabase db, String name, String category, int quantity, String storeId) {
    String id = catalogId(db, name, category);
    if (id == null) {
      id = UUID.randomUUID().toString();
      insertCatalog(db, id, name, category);
    }
    addToActiveList(db, id, quantity, storeId);
  }

  private static void addToActiveList(SQLiteDatabase db, String id, int amount, String preferredStoreId) {
    Integer currentQuantity = null;
    String currentStoreId = null;
    try (Cursor cursor = db.query("shopping_items", new String[] {"quantity", "store_id"}, "catalog_id=?",
        new String[] {id}, null, null, null)) {
      if (cursor.moveToFirst()) {
        currentQuantity = cursor.getInt(0);
        currentStoreId = cursor.isNull(1) ? null : cursor.getString(1);
      }
    }
    com.amoah.homehq.core.Result<ShoppingPolicy.AddItemPlan, ShoppingPolicy.Error> planned =
        ShoppingPolicy.planAddItem(currentQuantity, amount, currentStoreId, preferredStoreId);
    if (!planned.isOk()) throw invalid(planned.error);
    ContentValues values = new ContentValues();
    values.put("catalog_id", id);
    values.put("quantity", planned.value.quantity());
    putNullable(values, "store_id", planned.value.storeId());
    if (currentQuantity == null) db.insertOrThrow("shopping_items", null, values);
    else db.update("shopping_items", values, "catalog_id=?", new String[] {id});
  }

  private static String catalogId(SQLiteDatabase db, String name, String category) {
    try (Cursor cursor = db.query("shopping_catalog", new String[] {"id"}, "name=? AND category=?",
        new String[] {name, category}, null, null, null)) {
      return cursor.moveToFirst() ? cursor.getString(0) : null;
    }
  }

  private static ShoppingPolicy.Usual findUsual(SQLiteDatabase db, String id) {
    try (Cursor cursor = db.query("shopping_usuals", new String[] {"id", "name", "category", "preferred_store_id"},
        "id=?", new String[] {id}, null, null, null)) {
      if (!cursor.moveToFirst()) return null;
      return new ShoppingPolicy.Usual(cursor.getString(0), cursor.getString(1), cursor.getString(2),
          cursor.isNull(3) ? null : cursor.getString(3));
    }
  }

  private static void insertCatalog(SQLiteDatabase db, String id, String name, String category) {
    ContentValues values = new ContentValues();
    values.put("id", id);
    values.put("name", name);
    values.put("category", category);
    db.insertOrThrow("shopping_catalog", null, values);
  }

  private static void validateStore(SQLiteDatabase db, String id) {
    String cleanId = cleanOptional(id);
    if (cleanId != null && !storeExists(db, cleanId)) throw new ShoppingFailure(404, "store_not_found");
  }

  private static boolean storeExists(SQLiteDatabase db, String id) {
    try (Cursor cursor = db.rawQuery("SELECT 1 FROM shopping_stores WHERE id=?", new String[] {id})) {
      return cursor.moveToFirst();
    }
  }

  private static boolean catalogExists(SQLiteDatabase db, String id) {
    try (Cursor cursor = db.rawQuery("SELECT 1 FROM shopping_catalog WHERE id=?", new String[] {id})) {
      return cursor.moveToFirst();
    }
  }

  private static ShoppingPolicy.Entry entry(String name, String category, int quantity, String storeId) {
    var result = ShoppingPolicy.validateEntry(name, category, quantity, storeId);
    if (!result.isOk()) throw invalid(result.error);
    return result.value;
  }

  private static String validName(String name) {
    var result = ShoppingPolicy.validateName(name);
    if (!result.isOk()) throw invalid(result.error);
    return result.value;
  }

  private static String validCategory(String category) {
    var result = ShoppingPolicy.validateCategory(category);
    if (!result.isOk()) throw invalid(result.error);
    return result.value;
  }

  private static void validId(String id) {
    if (!ShoppingPolicy.validateId(id).isOk()) throw new ShoppingFailure(400, "invalid_id");
  }

  private static int parseQuantity(String quantity) {
    if (quantity == null || !quantity.matches("[0-9]{1,3}")) throw new ShoppingFailure(400, "invalid_quantity");
    try {
      int parsed = Integer.parseInt(quantity);
      if (parsed < 1 || parsed > 999) throw new NumberFormatException("out of range");
      return parsed;
    } catch (NumberFormatException invalid) {
      throw new ShoppingFailure(400, "invalid_quantity");
    }
  }

  private static String cleanOptional(String value) {
    return value == null || value.trim().isEmpty() ? null : value.trim();
  }

  private static void putNullable(ContentValues values, String key, String value) {
    if (value == null) values.putNull(key); else values.put(key, value);
  }

  private static ShoppingFailure invalid(ShoppingPolicy.Error error) {
    return new ShoppingFailure(400, error.name().toLowerCase(java.util.Locale.ROOT));
  }

  private static ShoppingFailure missing() { return new ShoppingFailure(404, "not_found"); }
  private static ShoppingFailure conflict(String code) { return new ShoppingFailure(409, code); }

  private static void transaction(SQLiteDatabase db, Runnable action) {
    db.beginTransaction();
    try {
      action.run();
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
  }

  private void ensureOpen() {
    if (closed) throw new IllegalStateException("Shopping repository is closed");
  }
}
