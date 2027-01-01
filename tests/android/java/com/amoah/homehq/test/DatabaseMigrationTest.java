package com.amoah.homehq.test;

import android.content.ContentValues;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.test.AndroidTestCase;

import com.amoah.homehq.db.HomeHQDatabase;
import com.amoah.homehq.photos.PhotoPolicy;
import com.amoah.homehq.photos.PhotoRepository;
import com.amoah.homehq.weather.WeatherRepository;
import com.amoah.homehq.todo.TodoRepository;
import com.amoah.homehq.shopping.ShoppingRepository;
import com.amoah.homehq.todo.TodoFailure;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.HashSet;
import java.util.Set;

public final class DatabaseMigrationTest extends AndroidTestCase {
  private static final String V2_DATABASE = "homehq-migration-v2-test.db";
  private static final String FRESH_DATABASE = "homehq-migration-fresh-test.db";
  private static final String V7_ROLLBACK_DATABASE = "homehq-migration-v7-rollback-test.db";
  private static final String V2_PREFERENCES = "homehq-migration-v2-test";
  private static final String FRESH_PREFERENCES = "homehq-migration-fresh-test";
  private static final String V7_ROLLBACK_PREFERENCES = "homehq-migration-v7-rollback-test";
  private static final String MIGRATED_ID =
      "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
  private static final String INVALID_ID = "../invalid-photo-id";
  private Context v2;
  private Context fresh;
  private File marker;

  @Override protected void setUp() throws Exception {
    super.setUp();
    Context context = getContext();
    v2 = new IsolatedContext(context, V2_DATABASE, V2_PREFERENCES);
    fresh = new IsolatedContext(context, FRESH_DATABASE, FRESH_PREFERENCES);
    resetContext(v2, V2_DATABASE, V2_PREFERENCES);
    resetContext(fresh, FRESH_DATABASE, FRESH_PREFERENCES);
    marker = new File(context.getFilesDir(), "migration-test-preserved-photo.bin");
  }

  @Override protected void tearDown() throws Exception {
    resetContext(v2, V2_DATABASE, V2_PREFERENCES);
    resetContext(fresh, FRESH_DATABASE, FRESH_PREFERENCES);
    if (marker != null) marker.delete();
    super.tearDown();
  }

  public void testSeededV2UpgradeRollbackRetryAndFreshInstall() throws Exception {
    seedV2Database(marker);
    SharedPreferences preferences = preferences(v2, V2_PREFERENCES);
    seedLegacyDeletionIds(preferences);
    expectInterruptedUpgrade(preferences);
    retryUpgrade(preferences);
    freshInstallImportsLegacyDeletion();
  }

  public void testPhotoDeleteWinsOverDelayedProvisioning() throws Exception {
    Context context = getContext();
    context.deleteDatabase("homehq.db");
    PhotoRepository repository = new PhotoRepository(context);
    Thread importWorker = null;
    try {
      repository.start();
      awaitPhotoIdle(repository);
      SQLiteDatabase db = context.openOrCreateDatabase("homehq.db", Context.MODE_PRIVATE, null);
      try {
        ContentValues photo = photoValues(MIGRATED_ID);
        db.insertOrThrow("photos", null, photo);
      } finally {
        db.close();
      }

      synchronized (repository) {
        importWorker = startImport(repository, context, MIGRATED_ID);
        awaitBlockedImport();
        repository.delete(MIGRATED_ID);
      }

      importWorker.join(5000);
      assertFalse("provision worker must stop after delete", importWorker.isAlive());
      SQLiteDatabase verify = context.openOrCreateDatabase("homehq.db", Context.MODE_PRIVATE, null);
      try {
        assertEquals("delete must remove the photo row", 0, photoCount(verify, MIGRATED_ID));
        assertTrue("delete must keep the deletion tombstone", hasDeletion(verify, MIGRATED_ID));
      } finally {
        verify.close();
      }
    } finally {
      repository.close();
      context.deleteDatabase("homehq.db");
    }
  }

  public void testTemperatureUnitCannotPersistAfterShutdown() throws Exception {
    Context context = getContext();
    context.deleteDatabase("homehq.db");
    WeatherRepository repository = new WeatherRepository(context);
    try {
      repository.start();
      awaitNotChecking(repository, "weather restore");
      repository.active(true);

      AtomicBoolean callbackRan = new AtomicBoolean(false);
      Thread worker = new Thread(
          () -> repository.setTemperatureUnit("celsius", result -> callbackRan.set(true)),
          "temperature-unit-test");
      synchronized (repository) {
        worker.start();
        awaitBlockedUnitSave();
        repository.close();
      }

      worker.join(5000);
      assertFalse("unit save worker must stop after shutdown", worker.isAlive());
      assertTrue("shutdown must report the cancelled unit operation", callbackRan.get());
      SQLiteDatabase db = context.openOrCreateDatabase("homehq.db", Context.MODE_PRIVATE, null);
      try {
        assertEquals("temperature unit must not change after shutdown", "fahrenheit",
            scalarText(db, "SELECT temperature_unit FROM weather_preferences WHERE id=1"));
      } finally {
        db.close();
      }
    } finally {
      repository.close();
      context.deleteDatabase("homehq.db");
    }
  }

  public void testManualLocationSelectionCannotPersistAfterShutdown() throws Exception {
    Context context = getContext();
    context.deleteDatabase("homehq.db");
    WeatherRepository repository = new WeatherRepository(context);
    Thread blockedSelection = null;
    try {
      repository.start();
      awaitNotChecking(repository, "weather restore");
      addManualPlace(repository);

      long deadline = android.os.SystemClock.elapsedRealtime() + 5000;
      while (blockedSelection == null && android.os.SystemClock.elapsedRealtime() < deadline) {
        AtomicBoolean callbackWasSynchronous = new AtomicBoolean(false);
        synchronized (repository) {
          repository.selectPlace("manual-test-place",
              result -> callbackWasSynchronous.set(true));
          if (!callbackWasSynchronous.get()) {
            blockedSelection = awaitBlockedSelection();
            repository.close();
          }
        }
        if (callbackWasSynchronous.get()) awaitNotChecking(repository, "weather refresh");
      }

      assertNotNull("manual selection worker must reach the save gate", blockedSelection);
      blockedSelection.join(5000);
      assertFalse("manual selection worker must stop after repository close", blockedSelection.isAlive());
      SQLiteDatabase db = context.openOrCreateDatabase("homehq.db", Context.MODE_PRIVATE, null);
      try {
        assertEquals("manual place must not persist after shutdown", 0,
            scalarLong(db, "SELECT COUNT(*) FROM frame_location WHERE id=1"));
      } finally {
        db.close();
      }
    } finally {
      repository.close();
      context.deleteDatabase("homehq.db");
    }
  }

  public void testTodoRepositoryPersistsCarryOverCompletionExpiryAndHardDeletes() throws Exception {
    long[] trustedNow = {1772236800000L};
    TodoRepository repository = new TodoRepository(fresh, () -> trustedNow[0]);
    String completedId;
    String expiringId;
    try {
      JSONObject created = new JSONObject(repository.add("Croissants", "2026-01-30", "2026-01-30", 1769750000000L));
      completedId = created.getJSONObject("task").getString("id");
      expiringId = new JSONObject(repository.add("Flowers", "2026-01-30", "2026-01-30", 1769750000001L))
          .getJSONObject("task").getString("id");
      String activeId = new JSONObject(repository.add("Temporary", "2026-02-02", "2026-02-02", 1770000000000L))
          .getJSONObject("task").getString("id");

      JSONObject carryOver = new JSONObject(repository.list("2026-02-02", "2026-02-02"));
      JSONArray active = carryOver.getJSONArray("active");
      assertEquals("old and current tasks must appear in the selected checklist", 3, active.length());
      assertTrue("carried tasks must be overdue", active.getJSONObject(0).getBoolean("overdue"));
      assertEquals("overdue age must count elapsed days", 3, active.getJSONObject(0).getInt("overdueDays"));
      assertTrue("active task must be permanently deletable", repository.delete(activeId).contains("true"));

      repository.complete(completedId, "2026-02-02", 1770000000000L);
      repository.complete(expiringId, "2026-02-02", 1770000000001L);
      JSONObject historical = new JSONObject(repository.list("2026-01-31", "2026-02-28"));
      assertTrue("historical checklist must show current completion state",
          historical.getJSONArray("active").length() == 0);
      assertEquals("completed task must remain through completion month", 2,
          historical.getJSONArray("completed").length());
      JSONObject futureClientDate = new JSONObject(repository.list("2026-03-01", "2026-03-01"));
      assertEquals("future client date may hide completed tasks", 0,
          futureClientDate.getJSONArray("completed").length());
      repository.delete(completedId);
      assertEquals("completed task must be permanently deletable", 1,
          new JSONObject(repository.list("2026-01-31", "2026-02-28")).getJSONArray("completed").length());

      trustedNow[0] = 1772323200000L;
      assertTrue("cross-month completion must expire after month end",
          new JSONObject(repository.list("2026-02-02", "2026-02-28")).getJSONArray("completed").length() == 0);
      try {
        repository.delete(expiringId);
        throw new AssertionError("expired task must already be deleted");
      } catch (TodoFailure expected) {
        assertEquals("expired task delete must report not found", "not_found", expected.code);
      }
    } finally {
      repository.close();
    }

    SQLiteDatabase db = fresh.openOrCreateDatabase(FRESH_DATABASE, Context.MODE_PRIVATE, null);
    try {
      assertEquals("expired completed rows must be removed", 0,
          scalarLong(db, "SELECT COUNT(*) FROM todo_tasks WHERE id='" + expiringId + "'"));
      assertEquals("hard-deleted completed rows must stay absent", 0,
          scalarLong(db, "SELECT COUNT(*) FROM todo_tasks WHERE id='" + completedId + "'"));
    } finally {
      db.close();
    }
  }

  public void testShoppingItemsStoresUsualsAndRecyclableCatalogPersistAcrossRestart() throws Exception {
    ShoppingRepository repository = new ShoppingRepository(fresh);
    String storeId;
    String itemId;
    String usualId;
    try {
      JSONObject withStore = new JSONObject(repository.addStore("Whole Foods"));
      storeId = withStore.getJSONArray("stores").getJSONObject(0).getString("id");
      JSONObject withItem = new JSONObject(repository.addItem("Croissants", "Bakery", "2", storeId));
      itemId = withItem.getJSONArray("items").getJSONObject(0).getString("id");
      usualId = new JSONObject(repository.addUsual("Croissants", "Bakery", storeId))
          .getJSONArray("usuals").getJSONObject(usualIndex(
              new JSONObject(repository.read()), "Croissants")).getString("id");
      JSONObject incremented = new JSONObject(repository.addUsualToList(usualId));
      assertEquals("adding an active usual increments quantity", 3,
          incremented.getJSONArray("items").getJSONObject(0).getInt("quantity"));
      assertEquals("duplicate usual keeps current store", storeId,
          incremented.getJSONArray("items").getJSONObject(0).getString("storeId"));

      repository.renameStore(storeId, "Whole Foods Market");
      JSONObject movedToNoStore = new JSONObject(repository.removeStore(storeId));
      assertTrue("removing a Store preserves item without assignment",
          movedToNoStore.getJSONArray("items").getJSONObject(0).isNull("storeId"));
      assertTrue("removing a Store clears Usual preference without deleting Usual",
          usual(movedToNoStore, "Croissants").isNull("preferredStoreId"));
      repository.setQuantity(itemId, "4");
      JSONObject cleared = new JSONObject(repository.clear());
      assertEquals("clear removes active rows", 0, cleared.getJSONArray("items").length());
      assertEquals("clear retains name and category in recyclable catalog", "Croissants",
          cleared.getJSONArray("recyclable").getJSONObject(0).getString("name"));
      assertEquals("clear preserves category", "Bakery",
          cleared.getJSONArray("recyclable").getJSONObject(0).getString("category"));
    } finally {
      repository.close();
    }

    ShoppingRepository restarted = new ShoppingRepository(fresh);
    try {
      JSONObject afterRestart = new JSONObject(restarted.read());
      assertEquals("recyclable catalog survives restart", "Croissants",
          afterRestart.getJSONArray("recyclable").getJSONObject(0).getString("name"));
      assertEquals("Usual survives restart", usualId,
          usual(afterRestart, "Croissants").getString("id"));
      String catalogId = afterRestart.getJSONArray("recyclable").getJSONObject(0).getString("id");
      JSONObject reactivated = new JSONObject(restarted.addCatalogItem(catalogId, "1", null));
      assertEquals("dropdown selection restores the item", itemId,
          reactivated.getJSONArray("items").getJSONObject(0).getString("id"));
    } finally {
      restarted.close();
    }
  }

  public void testShoppingCheckOffDoesNotReturnToStoreAfterReopen() throws Exception {
    String checkedId;
    String storeId;
    try (ShoppingRepository repository = new ShoppingRepository(fresh)) {
      storeId = new JSONObject(repository.addStore("Check-off test store"))
          .getJSONArray("stores").getJSONObject(0).getString("id");
      JSONArray items = new JSONObject(repository.addItem("Check-off test pears", "Produce", "2", storeId))
          .getJSONArray("items");
      checkedId = items.getJSONObject(0).getString("id");
      repository.addItem("Keep test melon", "Produce", "1", storeId);
      assertEquals(1, new JSONObject(repository.checkOff(checkedId)).getJSONArray("items").length());
    }
    try (ShoppingRepository restarted = new ShoppingRepository(fresh);
         HomeHQDatabase database = new HomeHQDatabase(fresh)) {
      JSONObject snapshot = new JSONObject(restarted.read());
      JSONArray items = snapshot.getJSONArray("items");
      assertEquals(1, items.length());
      assertEquals("Keep test melon", items.getJSONObject(0).getString("name"));
      assertEquals(storeId, items.getJSONObject(0).getString("storeId"));
      assertEquals(0, scalarLong(database.getReadableDatabase(),
          "SELECT COUNT(*) FROM shopping_items WHERE catalog_id='" + checkedId + "'"));
      assertEquals(checkedId, snapshot.getJSONArray("recyclable").getJSONObject(0).getString("id"));
    }
  }

  public void testShoppingUsualSeedPreservesOwnerDataAndRemainsDeleted() throws Exception {
    seedV5ShoppingDatabaseWithCustomUsual();
    ShoppingRepository repository = new ShoppingRepository(fresh);
    try {
      JSONObject upgraded = new JSONObject(repository.read());
      assertEquals("v5 upgrade must seed only missing reusable Usuals alongside owner data",
          13, upgraded.getJSONArray("usuals").length());
      assertEquals("seed must preserve the custom Usual", "existing-croissants",
          usual(upgraded, "Croissants").getString("id"));
      assertEquals("seed must preserve the existing Store",
          "Whole Foods", upgraded.getJSONArray("stores").getJSONObject(0).getString("name"));
      assertEquals("seed must preserve the active item",
          "Croissants", upgraded.getJSONArray("items").getJSONObject(0).getString("name"));
      assertEquals("seed must not replace the owner Store preference", "whole-foods",
          usual(upgraded, "Croissants").getString("preferredStoreId"));
      assertEquals("seed must not duplicate an owner-edited seed by name", "Other",
          usual(upgraded, "Cheddar").getString("category"));
      assertSeedUsuals(upgraded);

      String milkId = usual(upgraded, "Milk 2%").getString("id");
      repository.removeUsual(milkId);
      repository.close();

      ShoppingRepository restarted = new ShoppingRepository(fresh);
      try {
        JSONObject afterRestart = new JSONObject(restarted.read());
        assertEquals("restart must not reseed a removed Usual", -1, usualIndex(afterRestart, "Milk 2%"));
        assertEquals("migration must preserve a custom Usual", "existing-croissants",
            usual(afterRestart, "Croissants").getString("id"));
        assertEquals("restart must keep the remaining seeded and custom Usuals",
            12, afterRestart.getJSONArray("usuals").length());
      } finally {
        restarted.close();
      }
    } finally {
      repository.close();
    }
  }

  public void testVersion7RemovesOnlyOwnerApprovedSyntheticUuidRows() throws Exception {
    seedV6ShoppingRepairDatabase(fresh, FRESH_DATABASE, false);

    HomeHQDatabase database = new HomeHQDatabase(fresh);
    SQLiteDatabase upgraded = database.getWritableDatabase();
    try {
      assertEquals("Shopping repair must finish at the current schema version",
          HomeHQDatabase.VERSION, upgraded.getVersion());
      assertShoppingRepairResult(upgraded);
    } finally {
      database.close();
    }

    HomeHQDatabase restarted = new HomeHQDatabase(fresh);
    SQLiteDatabase reopened = restarted.getWritableDatabase();
    try {
      assertEquals("Reopening a repaired database must keep version 7",
          HomeHQDatabase.VERSION, reopened.getVersion());
      assertShoppingRepairResult(reopened);
    } finally {
      restarted.close();
    }
  }

  public void testVersion7RollbackPreservesAllRowsBeforeRetry() throws Exception {
    Context rollback = new IsolatedContext(
        getContext(), V7_ROLLBACK_DATABASE, V7_ROLLBACK_PREFERENCES);
    resetContext(rollback, V7_ROLLBACK_DATABASE, V7_ROLLBACK_PREFERENCES);
    try {
      seedV6ShoppingRepairDatabase(rollback, V7_ROLLBACK_DATABASE, true);
      HomeHQDatabase database = new HomeHQDatabase(rollback);
      boolean failed = false;
      try {
        database.getWritableDatabase();
      } catch (RuntimeException expected) {
        failed = true;
      } finally {
        database.close();
      }
      assertTrue("A blocked Shopping repair must fail the upgrade transaction", failed);

      SQLiteDatabase rolledBack = rollback.openOrCreateDatabase(
          V7_ROLLBACK_DATABASE, Context.MODE_PRIVATE, null);
      try {
        assertEquals("Failed repair must roll back the version", 6, rolledBack.getVersion());
        assertEquals("Failed repair must retain every synthetic active row", 5,
            scalarLong(rolledBack, "SELECT COUNT(*) FROM shopping_items WHERE catalog_id IN "
                + "('synthetic-1','synthetic-2','synthetic-3','synthetic-4','synthetic-5')"));
        assertEquals("Failed repair must retain every synthetic catalog row", 6,
            syntheticCatalogCount(rolledBack));
        rolledBack.execSQL("DROP TRIGGER block_shopping_repair");
      } finally {
        rolledBack.close();
      }

      HomeHQDatabase retry = new HomeHQDatabase(rollback);
      SQLiteDatabase repaired = retry.getWritableDatabase();
      try {
        assertEquals("Retry must finish the Shopping repair", HomeHQDatabase.VERSION,
            repaired.getVersion());
        assertShoppingRepairResult(repaired);
      } finally {
        retry.close();
      }
    } finally {
      resetContext(rollback, V7_ROLLBACK_DATABASE, V7_ROLLBACK_PREFERENCES);
    }
  }

  private void seedV5ShoppingDatabaseWithCustomUsual() {
    SQLiteDatabase db = fresh.openOrCreateDatabase(FRESH_DATABASE, Context.MODE_PRIVATE, null);
    try {
      db.execSQL("CREATE TABLE shopping_stores (id TEXT PRIMARY KEY NOT NULL, "
          + "name TEXT NOT NULL COLLATE NOCASE UNIQUE)");
      db.execSQL("CREATE TABLE shopping_catalog (id TEXT PRIMARY KEY NOT NULL, "
          + "name TEXT NOT NULL COLLATE NOCASE, category TEXT NOT NULL COLLATE NOCASE, "
          + "UNIQUE(name, category))");
      db.execSQL("CREATE TABLE shopping_items (catalog_id TEXT PRIMARY KEY NOT NULL, "
          + "quantity INTEGER NOT NULL CHECK (quantity > 0), store_id TEXT)");
      db.execSQL("CREATE TABLE shopping_usuals (id TEXT PRIMARY KEY NOT NULL, "
          + "name TEXT NOT NULL COLLATE NOCASE, category TEXT NOT NULL COLLATE NOCASE, "
          + "preferred_store_id TEXT, UNIQUE(name, category))");
      ContentValues store = new ContentValues();
      store.put("id", "whole-foods");
      store.put("name", "Whole Foods");
      assertTrue("v5 Store seed failed", db.insertOrThrow("shopping_stores", null, store) > 0);
      ContentValues catalog = new ContentValues();
      catalog.put("id", "active-croissants");
      catalog.put("name", "Croissants");
      catalog.put("category", "Bakery");
      assertTrue("v5 catalog seed failed", db.insertOrThrow("shopping_catalog", null, catalog) > 0);
      ContentValues item = new ContentValues();
      item.put("catalog_id", "active-croissants");
      item.put("quantity", 2);
      item.put("store_id", "whole-foods");
      assertTrue("v5 active item seed failed", db.insertOrThrow("shopping_items", null, item) > 0);
      ContentValues custom = new ContentValues();
      custom.put("id", "existing-croissants");
      custom.put("name", "Croissants");
      custom.put("category", "Bakery");
      custom.put("preferred_store_id", "whole-foods");
      assertTrue("v5 custom Usual seed failed", db.insertOrThrow("shopping_usuals", null, custom) > 0);
      ContentValues editedSeed = new ContentValues();
      editedSeed.put("id", "owner-cheddar");
      editedSeed.put("name", "Cheddar");
      editedSeed.put("category", "Other");
      assertTrue("v5 edited seed Usual failed", db.insertOrThrow("shopping_usuals", null, editedSeed) > 0);
      db.setVersion(5);
    } finally {
      db.close();
    }
  }

  private static void seedV6ShoppingRepairDatabase(
      Context context, String databaseName, boolean blockRepair) {
    SQLiteDatabase db = context.openOrCreateDatabase(databaseName, Context.MODE_PRIVATE, null);
    try {
      db.execSQL("CREATE TABLE shopping_stores (id TEXT PRIMARY KEY NOT NULL, "
          + "name TEXT NOT NULL COLLATE NOCASE UNIQUE)");
      db.execSQL("CREATE TABLE shopping_catalog (id TEXT PRIMARY KEY NOT NULL, "
          + "name TEXT NOT NULL COLLATE NOCASE, category TEXT NOT NULL COLLATE NOCASE, "
          + "UNIQUE(name, category))");
      db.execSQL("CREATE TABLE shopping_items (catalog_id TEXT PRIMARY KEY NOT NULL, "
          + "quantity INTEGER NOT NULL CHECK (quantity > 0), store_id TEXT)");
      db.execSQL("CREATE TABLE shopping_usuals (id TEXT PRIMARY KEY NOT NULL, "
          + "name TEXT NOT NULL COLLATE NOCASE, category TEXT NOT NULL COLLATE NOCASE, "
          + "preferred_store_id TEXT, UNIQUE(name, category))");

      insertStore(db, "whole-foods", "Whole Foods");
      insertStore(db, "trader-joes", "Trader Joe's");
      insertCatalogItem(db, "croissants", "Croissants", "Bakery", 2, "whole-foods");
      insertCatalogItem(db, "milk", "Milk 2%", "Dairy & Eggs", 1, "trader-joes");
      String[] syntheticIds = {
          "synthetic-1", "synthetic-2", "synthetic-3", "synthetic-4", "synthetic-5"
      };
      String[] syntheticValues = {
          "11111111-1111-4111-8111-111111111111",
          "22222222-2222-4222-8222-222222222222",
          "33333333-3333-4333-8333-333333333333",
          "44444444-4444-4444-8444-444444444444",
          "55555555-5555-4555-8555-555555555555"
      };
      for (int index = 0; index < syntheticIds.length; index++) {
        insertCatalogItem(
            db, syntheticIds[index], syntheticValues[index], syntheticValues[index], 1, null);
      }
      insertCatalog(db, "synthetic-orphan",
          "66666666-6666-4666-8666-666666666666",
          "66666666-6666-4666-8666-666666666666");
      insertCatalogItem(db, "protected-quantity",
          "77777777-7777-4777-8777-777777777777",
          "77777777-7777-4777-8777-777777777777", 2, null);
      insertCatalogItem(db, "usual-uuid",
          "88888888-8888-4888-8888-888888888888",
          "88888888-8888-4888-8888-888888888888", 1, null);
      insertUsual(db, "usual-uuid-record",
          "88888888-8888-4888-8888-888888888888",
          "88888888-8888-4888-8888-888888888888", null);
      insertUsual(db, "croissants-usual", "Croissants", "Bakery", "whole-foods");
      insertUsual(db, "milk-usual", "Milk 2%", "Dairy & Eggs", "trader-joes");

      if (blockRepair) {
        db.execSQL("CREATE TRIGGER block_shopping_repair BEFORE DELETE ON shopping_items "
            + "BEGIN SELECT RAISE(ABORT, 'blocked Shopping repair'); END");
      }
      db.setVersion(6);
    } finally {
      db.close();
    }
  }

  private static void insertStore(SQLiteDatabase db, String id, String name) {
    ContentValues values = new ContentValues();
    values.put("id", id);
    values.put("name", name);
    assertTrue("Store seed failed", db.insertOrThrow("shopping_stores", null, values) > 0);
  }

  private static void insertCatalog(
      SQLiteDatabase db, String id, String name, String category) {
    ContentValues values = new ContentValues();
    values.put("id", id);
    values.put("name", name);
    values.put("category", category);
    assertTrue("Catalog seed failed", db.insertOrThrow("shopping_catalog", null, values) > 0);
  }

  private static void insertCatalogItem(SQLiteDatabase db, String id, String name,
      String category, int quantity, String storeId) {
    insertCatalog(db, id, name, category);
    ContentValues item = new ContentValues();
    item.put("catalog_id", id);
    item.put("quantity", quantity);
    if (storeId == null) item.putNull("store_id");
    else item.put("store_id", storeId);
    assertTrue("Shopping item seed failed", db.insertOrThrow("shopping_items", null, item) > 0);
  }

  private static void insertUsual(SQLiteDatabase db, String id, String name,
      String category, String preferredStoreId) {
    ContentValues values = new ContentValues();
    values.put("id", id);
    values.put("name", name);
    values.put("category", category);
    if (preferredStoreId == null) values.putNull("preferred_store_id");
    else values.put("preferred_store_id", preferredStoreId);
    assertTrue("Usual seed failed", db.insertOrThrow("shopping_usuals", null, values) > 0);
  }

  private static void assertShoppingRepairResult(SQLiteDatabase db) {
    assertEquals("Only the owner-approved synthetic UUID rows may be removed", 0,
        syntheticCatalogCount(db));
    assertEquals("The repair must remove every approved synthetic active row", 0,
        scalarLong(db, "SELECT COUNT(*) FROM shopping_items WHERE catalog_id IN "
            + "('synthetic-1','synthetic-2','synthetic-3','synthetic-4','synthetic-5')"));
    assertEquals("The repair must remove the synthetic orphan catalog row", 0,
        scalarLong(db, "SELECT COUNT(*) FROM shopping_catalog WHERE id='synthetic-orphan'"));
    assertEquals("Croissants must remain active", 1,
        scalarLong(db, "SELECT COUNT(*) FROM shopping_items i JOIN shopping_catalog c "
            + "ON c.id=i.catalog_id WHERE c.name='Croissants' AND c.category='Bakery'"));
    assertEquals("Croissants must retain its Whole Foods Store", "whole-foods",
        scalarText(db, "SELECT i.store_id FROM shopping_items i "
            + "JOIN shopping_catalog c ON c.id=i.catalog_id WHERE c.name='Croissants'"));
    assertEquals("The legitimate UUID Usual and its active item must remain", 1,
        scalarLong(db, "SELECT COUNT(*) FROM shopping_usuals WHERE name="
            + "'88888888-8888-4888-8888-888888888888' AND category="
            + "'88888888-8888-4888-8888-888888888888'"));
    assertEquals("The legitimate UUID item must remain active", 1,
        scalarLong(db, "SELECT COUNT(*) FROM shopping_items WHERE catalog_id='usual-uuid'"));
    assertEquals("A quantity-2 UUID pair must not match the quantity-1 repair",
        1, scalarLong(db, "SELECT COUNT(*) FROM shopping_catalog WHERE id='protected-quantity'"));
    assertEquals("All Stores must remain", 2,
        scalarLong(db, "SELECT COUNT(*) FROM shopping_stores"));
    assertEquals("All Usuals must remain", 3,
        scalarLong(db, "SELECT COUNT(*) FROM shopping_usuals"));
  }

  private static long syntheticCatalogCount(SQLiteDatabase db) {
    return scalarLong(db, "SELECT COUNT(*) FROM shopping_catalog WHERE id IN "
        + "('synthetic-1','synthetic-2','synthetic-3','synthetic-4','synthetic-5',"
        + "'synthetic-orphan')");
  }

  private static int usualIndex(JSONObject snapshot, String name) throws Exception {
    JSONArray usuals = snapshot.getJSONArray("usuals");
    for (int index = 0; index < usuals.length(); index++) {
      if (name.equals(usuals.getJSONObject(index).getString("name"))) return index;
    }
    return -1;
  }

  private static JSONObject usual(JSONObject snapshot, String name) throws Exception {
    return snapshot.getJSONArray("usuals").getJSONObject(usualIndex(snapshot, name));
  }

  private static void assertSeedUsuals(JSONObject snapshot) throws Exception {
    String[][] expected = {
        {"Milk 2%", "Dairy & Eggs"}, {"Eggs", "Dairy & Eggs"}, {"Bananas", "Produce"},
        {"Bread", "Bakery"}, {"Apples", "Produce"}, {"Coffee beans", "Pantry"},
        {"Greek yogurt", "Dairy & Eggs"}, {"Cheddar", "Dairy & Eggs"},
        {"Butter", "Dairy & Eggs"}, {"Baby spinach", "Produce"},
        {"Chicken thighs", "Meat & Fish"}, {"Paper towels", "Household"}
    };
    for (String[] expectedUsual : expected) {
      JSONObject actual = usual(snapshot, expectedUsual[0]);
      if ("Cheddar".equals(expectedUsual[0])) {
        assertEquals("owner-edited seed category must be preserved", "Other", actual.getString("category"));
      } else {
        assertEquals("seed category mismatch for " + expectedUsual[0], expectedUsual[1],
            actual.getString("category"));
      }
      assertTrue("seeded Usual must not have a preferred Store " + expectedUsual[0],
          actual.isNull("preferredStoreId"));
    }
  }

  private static void awaitPhotoIdle(PhotoRepository repository) throws Exception {
    long deadline = android.os.SystemClock.elapsedRealtime() + 5000;
    while (repository.read("token").getBoolean("loading")
        && android.os.SystemClock.elapsedRealtime() < deadline) {
      Thread.yield();
    }
    if (repository.read("token").getBoolean("loading")) throw new AssertionError("photo seed did not finish");
  }

  private static Thread startImport(PhotoRepository repository, Context context, String id)
      throws Exception {
    Method importPhoto = PhotoRepository.class.getDeclaredMethod(
        "importPhoto", SQLiteDatabase.class, String.class, String.class);
    importPhoto.setAccessible(true);
    SQLiteDatabase db = new HomeHQDatabase(context).getWritableDatabase();
    Thread worker = new Thread(() -> {
      try {
        importPhoto.invoke(repository, db, id, "delayed.jpg");
      } catch (Exception failure) {
        throw new AssertionError("delayed import failed", failure);
      } finally {
        db.close();
      }
    }, "photo-import-test");
    worker.start();
    return worker;
  }

  private static void awaitBlockedImport() throws Exception {
    long deadline = android.os.SystemClock.elapsedRealtime() + 5000;
    while (android.os.SystemClock.elapsedRealtime() < deadline) {
      for (Map.Entry<Thread, StackTraceElement[]> entry : Thread.getAllStackTraces().entrySet()) {
        if (entry.getKey().getState() != Thread.State.BLOCKED) continue;
        for (StackTraceElement frame : entry.getValue()) {
          if (frame.getClassName().equals(PhotoRepository.class.getName())
              && frame.getMethodName().equals("importPhoto")) return;
        }
      }
      Thread.yield();
    }
    throw new AssertionError("provision worker did not reach the publish gate");
  }

  private static ContentValues photoValues(String id) {
    ContentValues photo = new ContentValues();
    photo.put("id", id);
    photo.put("filename", "seeded.jpg");
    photo.put("file_uri", "/tmp/seeded.jpg");
    photo.put("mime_type", "image/jpeg");
    photo.put("size_bytes", 1);
    photo.put("width", 1);
    photo.put("height", 1);
    photo.put("imported_at", 101L);
    return photo;
  }

  private static void awaitNotChecking(WeatherRepository repository, String operation)
      throws Exception {
    long deadline = android.os.SystemClock.elapsedRealtime() + 5000;
    while (repository.status().checking && android.os.SystemClock.elapsedRealtime() < deadline) {
      Thread.yield();
    }
    if (repository.status().checking) throw new AssertionError(operation + " did not finish");
  }

  @SuppressWarnings("unchecked")
  private static void addManualPlace(WeatherRepository repository) throws Exception {
    Field searchedPlaces = WeatherRepository.class.getDeclaredField("searchedPlaces");
    searchedPlaces.setAccessible(true);
    Map<String, Object> places = (Map<String, Object>) searchedPlaces.get(repository);
    Class<?> placeType = Class.forName("com.amoah.homehq.weather.LocationRepository$Place");
    Constructor<?> constructor = placeType.getDeclaredConstructor(
        String.class, String.class, double.class, double.class, String.class);
    constructor.setAccessible(true);
    places.put("manual-test-place", constructor.newInstance(
        "manual-test-place", "Test Place", 51.5, -0.12, "Europe/London"));
  }

  private static void awaitBlockedUnitSave() throws Exception {
    long deadline = android.os.SystemClock.elapsedRealtime() + 5000;
    while (android.os.SystemClock.elapsedRealtime() < deadline) {
      for (Map.Entry<Thread, StackTraceElement[]> entry : Thread.getAllStackTraces().entrySet()) {
        Thread thread = entry.getKey();
        if (thread.getState() != Thread.State.BLOCKED) continue;
        for (StackTraceElement frame : entry.getValue()) {
          if (frame.getClassName().equals(WeatherRepository.class.getName())
              && frame.getMethodName().contains("setTemperatureUnit")) return;
        }
      }
      Thread.yield();
    }
    throw new AssertionError("temperature-unit worker did not reach the save gate");
  }

  private static Thread awaitBlockedSelection() throws Exception {
    long deadline = android.os.SystemClock.elapsedRealtime() + 5000;
    while (android.os.SystemClock.elapsedRealtime() < deadline) {
      for (Map.Entry<Thread, StackTraceElement[]> entry : Thread.getAllStackTraces().entrySet()) {
        Thread thread = entry.getKey();
        if (thread.getState() != Thread.State.BLOCKED) continue;
        for (StackTraceElement frame : entry.getValue()) {
          if (frame.getClassName().equals(WeatherRepository.class.getName())
              && frame.getMethodName().startsWith("lambda$selectPlace")) return thread;
        }
      }
      Thread.yield();
    }
    throw new AssertionError("manual selection worker did not reach the save gate");
  }

  private static void resetContext(Context context, String databaseName, String preferencesName) {
    context.deleteDatabase(databaseName);
    context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE).edit().clear().commit();
  }

  private void seedV2Database(File preservedPhoto) throws Exception {
    File parent = preservedPhoto.getParentFile();
    if (!parent.isDirectory() && !parent.mkdirs()) throw new AssertionError("test file directory unavailable");
    try (FileOutputStream output = new FileOutputStream(preservedPhoto)) {
      output.write(new byte[] {11, 22, 33, 44});
      output.getFD().sync();
    }
    SQLiteDatabase db = v2.openOrCreateDatabase(V2_DATABASE, Context.MODE_PRIVATE, null);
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
      photo.put("file_uri", preservedPhoto.getAbsolutePath());
      photo.put("mime_type", "application/octet-stream");
      photo.put("size_bytes", 4);
      photo.put("width", 1);
      photo.put("height", 1);
      photo.put("captured_date", "2026-12-30");
      photo.put("imported_at", 101L);
      photo.put("favourite", 1);
      photo.put("location", "Kitchen");
      photo.put("caption", "Keep this photo");
      assertTrue("v2 photo seed failed", db.insertOrThrow("photos", null, photo) > 0);
      db.execSQL("INSERT INTO weather_preferences VALUES (1, 'celsius', 201, 202, "
          + "'weather_unavailable', 'saved', 203)");
      db.execSQL("INSERT INTO frame_location VALUES (1, 'manual', 'Seattle', 47.6, -122.3, "
          + "'America/Los_Angeles', 204)");
      db.execSQL("CREATE TABLE photo_deletions (wrong_column TEXT)");
      db.setVersion(2);
    } finally {
      db.close();
    }
  }

  private static void seedLegacyDeletionIds(SharedPreferences preferences) {
    Set<String> ids = new HashSet<>();
    ids.add(MIGRATED_ID);
    ids.add(INVALID_ID);
    assertTrue("legacy preferences seed must commit",
        preferences.edit().putStringSet("deleted_photo_ids", ids).commit());
  }

  private void expectInterruptedUpgrade(SharedPreferences preferences) {
    HomeHQDatabase database = new HomeHQDatabase(v2);
    boolean interrupted = false;
    try {
      database.getWritableDatabase();
    } catch (RuntimeException expected) {
      interrupted = true;
    } finally {
      database.close();
    }
    assertTrue("broken deletion table must interrupt migration", interrupted);
    SQLiteDatabase rolledBack = v2.openOrCreateDatabase(V2_DATABASE, Context.MODE_PRIVATE, null);
    try {
      assertEquals("failed migration must roll back database version", 2, rolledBack.getVersion());
      assertPreservedRows(rolledBack, marker);
    } finally {
      rolledBack.close();
    }
    assertTrue("failed migration must retain legacy preferences",
        preferences.contains("deleted_photo_ids"));
  }

  private void retryUpgrade(SharedPreferences preferences) {
    SQLiteDatabase repair = v2.openOrCreateDatabase(V2_DATABASE, Context.MODE_PRIVATE, null);
    repair.execSQL("DROP TABLE photo_deletions");
    repair.close();

    HomeHQDatabase database = new HomeHQDatabase(v2);
    SQLiteDatabase upgraded = database.getWritableDatabase();
    try {
      assertEquals("retry must finish the current schema", HomeHQDatabase.VERSION, upgraded.getVersion());
      assertTodoTable(upgraded);
      assertTrue("valid legacy deletion must migrate", hasDeletion(upgraded, MIGRATED_ID));
      assertFalse("invalid legacy deletion must be ignored", hasDeletion(upgraded, INVALID_ID));
      assertFalse("reseed must not import a deleted photo",
          PhotoPolicy.shouldImport(hasDeletion(upgraded, MIGRATED_ID)));
      assertEquals("existing photo row must be preserved", 1, photoCount(upgraded, MIGRATED_ID));
      assertTrue("photo favourite must be preserved", favourite(upgraded, MIGRATED_ID));
      assertPreservedRows(upgraded, marker);
      ContentValues todo = new ContentValues();
      todo.put("id", "migration-todo");
      todo.put("title", "Preserve migrated household data");
      todo.put("assigned_date", "2026-12-30");
      todo.put("created_date", "2026-12-30");
      todo.put("created_at", 205L);
      assertTrue("To-do insert after migration must succeed", upgraded.insertOrThrow("todo_tasks", null, todo) > 0);
      database.clearMigratedDeletionPreferences();
    } finally {
      database.close();
    }
    assertFalse("successful migration cleanup must clear legacy preferences",
        preferences.contains("deleted_photo_ids"));

    HomeHQDatabase reopenedDatabase = new HomeHQDatabase(v2);
    SQLiteDatabase reopened = reopenedDatabase.getWritableDatabase();
    try {
      assertTrue("deletion must survive database restart", hasDeletion(reopened, MIGRATED_ID));
      assertPreservedRows(reopened, marker);
      assertEquals("To-do row must survive database restart", 1,
          scalarLong(reopened, "SELECT COUNT(*) FROM todo_tasks WHERE id='migration-todo'"));
    } finally {
      reopenedDatabase.close();
    }
  }

  private void freshInstallImportsLegacyDeletion() {
    SharedPreferences preferences = preferences(fresh, FRESH_PREFERENCES);
    seedLegacyDeletionIds(preferences);
    HomeHQDatabase database = new HomeHQDatabase(fresh);
    SQLiteDatabase created = database.getWritableDatabase();
    try {
      assertEquals("fresh install must create current schema",
          HomeHQDatabase.VERSION, created.getVersion());
      assertTodoTable(created);
      assertTrue("fresh install must retain legacy deletion", hasDeletion(created, MIGRATED_ID));
      assertFalse("fresh install must ignore invalid deletion", hasDeletion(created, INVALID_ID));
    } finally {
      database.close();
    }
  }

  private static void assertTodoTable(SQLiteDatabase db) {
    assertEquals("migration must create a fresh To-do table", 0,
        scalarLong(db, "SELECT COUNT(*) FROM todo_tasks"));
  }

  private static void assertPreservedRows(SQLiteDatabase db, File photoFile) {
    try {
      assertEquals("photo filename must be preserved",
          "preserved.bin", scalarText(db, "SELECT filename FROM photos WHERE id='" + MIGRATED_ID + "'"));
      assertEquals("photo MIME type must be preserved",
          "application/octet-stream", scalarText(db, "SELECT mime_type FROM photos WHERE id='" + MIGRATED_ID + "'"));
      assertEquals("photo size must be preserved",
          4L, scalarLong(db, "SELECT size_bytes FROM photos WHERE id='" + MIGRATED_ID + "'"));
      assertEquals("photo width must be preserved",
          1L, scalarLong(db, "SELECT width FROM photos WHERE id='" + MIGRATED_ID + "'"));
      assertEquals("photo height must be preserved",
          1L, scalarLong(db, "SELECT height FROM photos WHERE id='" + MIGRATED_ID + "'"));
      assertEquals("photo captured date must be preserved",
          "2026-12-30", scalarText(db, "SELECT captured_date FROM photos WHERE id='" + MIGRATED_ID + "'"));
      assertEquals("photo import time must be preserved",
          101L, scalarLong(db, "SELECT imported_at FROM photos WHERE id='" + MIGRATED_ID + "'"));
      assertEquals("photo location must be preserved",
          "Kitchen", scalarText(db, "SELECT location FROM photos WHERE id='" + MIGRATED_ID + "'"));
      assertEquals("photo caption must be preserved",
          "Keep this photo", scalarText(db, "SELECT caption FROM photos WHERE id='" + MIGRATED_ID + "'"));
      assertTrue("photo favourite must be preserved", favourite(db, MIGRATED_ID));
      assertEquals("weather Temperature Unit must be preserved",
          "celsius", scalarText(db, "SELECT temperature_unit FROM weather_preferences WHERE id=1"));
      assertEquals("weather success time must be preserved",
          201L, scalarLong(db, "SELECT last_success_at FROM weather_preferences WHERE id=1"));
      assertEquals("weather attempt time must be preserved",
          202L, scalarLong(db, "SELECT last_attempt_at FROM weather_preferences WHERE id=1"));
      assertEquals("weather failure category must be preserved",
          "weather_unavailable", scalarText(db, "SELECT failure_category FROM weather_preferences WHERE id=1"));
      assertEquals("weather failure detail must be preserved",
          "saved", scalarText(db, "SELECT failure_detail FROM weather_preferences WHERE id=1"));
      assertEquals("weather failure time must be preserved",
          203L, scalarLong(db, "SELECT failure_at FROM weather_preferences WHERE id=1"));
      assertEquals("Frame Location source must be preserved",
          "manual", scalarText(db, "SELECT source FROM frame_location WHERE id=1"));
      assertEquals("Frame Location label must be preserved",
          "Seattle", scalarText(db, "SELECT label FROM frame_location WHERE id=1"));
      assertEquals("Frame Location latitude must be preserved",
          47.6, scalarDouble(db, "SELECT latitude FROM frame_location WHERE id=1"), 0.000001);
      assertEquals("Frame Location longitude must be preserved",
          -122.3, scalarDouble(db, "SELECT longitude FROM frame_location WHERE id=1"), 0.000001);
      assertEquals("Frame Location timezone must be preserved",
          "America/Los_Angeles", scalarText(db, "SELECT timezone FROM frame_location WHERE id=1"));
      assertEquals("Frame Location update time must be preserved",
          204L, scalarLong(db, "SELECT updated_at FROM frame_location WHERE id=1"));
    } finally {
      assertTrue("photo file must be preserved", photoFile.isFile() && photoFile.length() == 4);
      try (FileInputStream input = new FileInputStream(photoFile)) {
        assertEquals("photo file byte 1 must be preserved", 11, input.read());
        assertEquals("photo file byte 2 must be preserved", 22, input.read());
        assertEquals("photo file byte 3 must be preserved", 33, input.read());
        assertEquals("photo file byte 4 must be preserved", 44, input.read());
      } catch (Exception failure) {
        throw new AssertionError("photo file must remain readable", failure);
      }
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

  private static double scalarDouble(SQLiteDatabase db, String sql) {
    try (Cursor row = db.rawQuery(sql, null)) {
      return row.moveToFirst() ? row.getDouble(0) : Double.NaN;
    }
  }

  private static SharedPreferences preferences(Context context, String name) {
    return context.getSharedPreferences(name, Context.MODE_PRIVATE);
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

    @Override public File getDatabasePath(String name) {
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
