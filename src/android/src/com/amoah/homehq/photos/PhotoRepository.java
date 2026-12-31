package com.amoah.homehq.photos;

import com.amoah.homehq.calendar.CalendarSource;
import com.amoah.homehq.json.JsonObjects;
import com.amoah.homehq.db.HomeHQDatabase;

import android.content.ContentValues;
import android.content.Context;
import android.content.res.AssetManager;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

public final class PhotoRepository implements AutoCloseable {
  private static final int MAX_PHOTOS = 50;
  private static final int MAX_FAVOURITES = 10;
  private static final long MAX_BYTES = 20L * 1024 * 1024;
  private final AssetManager assets;
  private final File directory;
  private final HomeHQDatabase database;
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private final AtomicBoolean started = new AtomicBoolean(false);
  private final AtomicBoolean closed = new AtomicBoolean(false);
  private volatile boolean loading = true;
  private volatile String error;

  public PhotoRepository(Context context) {
    Context application = Objects.requireNonNull(context, "context").getApplicationContext();
    assets = application.getAssets();
    directory = new File(application.getFilesDir(), "photos");
    database = new HomeHQDatabase(application);
  }

  public synchronized void start() {
    if (closed.get()) throw new IllegalStateException("Photo repository is closed");
    if (!started.compareAndSet(false, true)) throw new IllegalStateException("Photo repository already started");
    worker.execute(this::seed);
  }

  private void seed() {
    try {
      SQLiteDatabase db = database.getWritableDatabase();
      database.clearMigratedDeletionPreferences();
      if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Photo storage unavailable");
      try (InputStream input = assets.open("photos/manifest.json")) {
        JSONArray manifest = new JSONArray(CalendarSource.readText(input, 64 * 1024));
        for (JSONObject photo : JsonObjects.iterObjects(manifest, manifest.length())) {
          if (photo == null) throw new JSONException("Photo manifest entry is not an object");
          try {
            importPhoto(db, photo.getString("id"), photo.getString("name"));
          } catch (IOException | RuntimeException failure) {
            error = "Some photos could not be imported.";
            Log.w("HomeHQ", "Photo import failed");
          }
        }
      }
    } catch (IOException | JSONException | RuntimeException failure) {
      error = "Photo library could not be opened.";
      Log.w("HomeHQ", "Photo library initialization failed");
    } finally {
      loading = false;
    }
  }

  private synchronized void importPhoto(SQLiteDatabase db, String id, String name) throws IOException {
    if (!PhotoPolicy.isValidId(id)) throw new IOException("Invalid photo ID");
    if (!PhotoPolicy.shouldImport(isDeleted(db, id))) return;
    File original = file(id, "original");
    File display = file(id, "display.jpg");
    File thumbnail = file(id, "thumb.jpg");
    if (exists(db, id) && original.isFile() && display.isFile() && thumbnail.isFile()) return;
    if (!exists(db, id) && DatabaseUtils.queryNumEntries(db, "photos") >= MAX_PHOTOS)
      throw new IOException("Photo library full");

    File staged = file(id, "stage");
    try {
      try (InputStream input = assets.open("photos/" + id);
           FileOutputStream output = new FileOutputStream(staged)) {
        byte[] buffer = new byte[8192];
        long size = 0;
        for (int count; (count = input.read(buffer)) != -1;) {
          size += count;
          if (size > MAX_BYTES) throw new IOException("Photo too large");
          output.write(buffer, 0, count);
        }
        output.getFD().sync();
      }
      BitmapFactory.Options bounds = new BitmapFactory.Options();
      bounds.inJustDecodeBounds = true;
      BitmapFactory.decodeFile(staged.getPath(), bounds);
      if (bounds.outWidth <= 0 || bounds.outHeight <= 0
          || !("image/jpeg".equals(bounds.outMimeType) || "image/png".equals(bounds.outMimeType)))
        throw new IOException("Invalid photo");

      int orientation = ExifInterface.ORIENTATION_NORMAL;
      String captured = null;
      if ("image/jpeg".equals(bounds.outMimeType)) {
        try {
          ExifInterface exif = new ExifInterface(staged.getPath());
          orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
          String date = exif.getAttribute("DateTimeOriginal");
          if (date != null && date.matches("[0-9]{4}:[0-9]{2}:[0-9]{2} .*"))
            captured = date.substring(0, 10).replace(':', '-');
        } catch (IOException ignored) {
          // A photo without readable EXIF still belongs in the library.
        }
      }
      writePreview(staged, display, bounds, orientation, 1600);
      writePreview(staged, thumbnail, bounds, orientation, 320);

      ContentValues values = new ContentValues();
      values.put("id", id);
      values.put("filename", name);
      values.put("file_uri", android.net.Uri.fromFile(original).toString());
      values.put("mime_type", bounds.outMimeType);
      values.put("size_bytes", staged.length());
      boolean rotated = orientation >= 5 && orientation <= 8;
      values.put("width", rotated ? bounds.outHeight : bounds.outWidth);
      values.put("height", rotated ? bounds.outWidth : bounds.outHeight);
      values.put("captured_date", captured);
      values.put("imported_at", System.currentTimeMillis());
      db.beginTransaction();
      try {
        if (!staged.renameTo(original)) throw new IOException("Could not save original");
        if (exists(db, id)) {
          values.remove("imported_at");
          db.update("photos", values, "id=?", new String[]{id});
        } else {
          db.insertOrThrow("photos", null, values);
        }
        db.setTransactionSuccessful();
      } finally {
        db.endTransaction();
      }
    } finally {
      staged.delete();
    }
  }

  private static void writePreview(File source, File target, BitmapFactory.Options bounds,
      int orientation, int maxSize) throws IOException {
    BitmapFactory.Options options = new BitmapFactory.Options();
    options.inSampleSize = 1;
    int longest = Math.max(bounds.outWidth, bounds.outHeight);
    while (longest / options.inSampleSize > maxSize * 2) options.inSampleSize *= 2;
    Bitmap decoded = BitmapFactory.decodeFile(source.getPath(), options);
    if (decoded == null) throw new IOException("Could not decode photo");
    Bitmap rotated = decoded;
    Bitmap scaled = decoded;
    File temporary = new File(target.getPath() + ".tmp");
    try {
      Matrix matrix = new Matrix();
      switch (orientation) {
        case 2: matrix.setScale(-1, 1); break;
        case 3: matrix.setRotate(180); break;
        case 4: matrix.setScale(1, -1); break;
        case 5: matrix.setRotate(90); matrix.postScale(-1, 1); break;
        case 6: matrix.setRotate(90); break;
        case 7: matrix.setRotate(-90); matrix.postScale(-1, 1); break;
        case 8: matrix.setRotate(-90); break;
        default: break;
      }
      rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.getWidth(), decoded.getHeight(), matrix, true);
      float scale = Math.min(1f, (float) maxSize / Math.max(rotated.getWidth(), rotated.getHeight()));
      scaled = Bitmap.createScaledBitmap(rotated, Math.max(1, Math.round(rotated.getWidth() * scale)),
          Math.max(1, Math.round(rotated.getHeight() * scale)), true);
      try (FileOutputStream output = new FileOutputStream(temporary)) {
        if (!scaled.compress(Bitmap.CompressFormat.JPEG, 88, output))
          throw new IOException("Could not save photo preview");
        output.getFD().sync();
      }
      if (!temporary.renameTo(target)) throw new IOException("Could not publish photo preview");
    } finally {
      temporary.delete();
      if (scaled != rotated && scaled != decoded) scaled.recycle();
      if (rotated != decoded) rotated.recycle();
      decoded.recycle();
    }
  }

  public JSONObject read(String imageToken) throws JSONException {
    JSONArray photos = new JSONArray();
    SQLiteDatabase db = database.getReadableDatabase();
    try (Cursor rows = db.query("photos", null, null, null, null, null, "imported_at DESC, id")) {
      while (rows.moveToNext()) {
        String id = rows.getString(rows.getColumnIndexOrThrow("id"));
        String path = "/photo/" + id + "/";
        photos.put(new JSONObject()
            .put("id", id)
            .put("url", path + "display.jpg?key=" + imageToken)
            .put("thumbnailUrl", path + "thumb.jpg?key=" + imageToken)
            .put("date", nullable(rows, "captured_date"))
            .put("place", nullable(rows, "location"))
            .put("title", nullable(rows, "caption"))
            .put("width", rows.getInt(rows.getColumnIndexOrThrow("width")))
            .put("height", rows.getInt(rows.getColumnIndexOrThrow("height")))
            .put("fav", rows.getInt(rows.getColumnIndexOrThrow("favourite")) != 0));
      }
    }
    return new JSONObject().put("photos", photos).put("loading", loading)
        .put("error", error == null ? JSONObject.NULL : error);
  }

  public synchronized void favourite(String id, boolean favourite) throws IOException {
    SQLiteDatabase db = database.getWritableDatabase();
    if (!PhotoPolicy.isValidId(id) || !exists(db, id)) throw new IOException("Photo no longer exists.");
    db.beginTransaction();
    try {
      int otherFavourites = (int) DatabaseUtils.queryNumEntries(db, "photos",
          "favourite=1 AND id<>?", new String[]{id});
      PhotoPolicy.FavouriteDecision decision = PhotoPolicy.favouriteDecision(id, favourite,
          otherFavourites, MAX_FAVOURITES);
      if (decision == PhotoPolicy.FavouriteDecision.LIMIT_REACHED) {
        throw new IOException("You can select up to 10 favourites.");
      }
      ContentValues values = new ContentValues();
      values.put("favourite", favourite ? 1 : 0);
      db.update("photos", values, "id=?", new String[]{id});
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
  }

  public synchronized void delete(String id) throws IOException {
    SQLiteDatabase db = database.getWritableDatabase();
    if (!PhotoPolicy.isValidId(id) || !exists(db, id)) throw new IOException("Photo no longer exists.");
    db.beginTransaction();
    try {
      if (db.delete("photos", "id=?", new String[]{id}) != 1) throw new IOException("Could not delete photo.");
      ContentValues deletion = new ContentValues();
      deletion.put("id", id);
      db.insertWithOnConflict("photo_deletions", null, deletion, SQLiteDatabase.CONFLICT_REPLACE);
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
    file(id, "original").delete();
    file(id, "display.jpg").delete();
    file(id, "thumb.jpg").delete();
  }

  public File image(String id, String variant) {
    if (!PhotoPolicy.isValidId(id) || !("display.jpg".equals(variant) || "thumb.jpg".equals(variant))
        || !exists(database.getReadableDatabase(), id)) return null;
    File result = file(id, variant);
    return result.isFile() ? result : null;
  }

  private File file(String id, String variant) {
    return new File(directory, id + "." + variant);
  }

  private static boolean exists(SQLiteDatabase db, String id) {
    return DatabaseUtils.queryNumEntries(db, "photos", "id=?", new String[]{id}) != 0;
  }

  private static boolean isDeleted(SQLiteDatabase db, String id) {
    try (Cursor row = db.query("photo_deletions", new String[]{"id"}, "id=?", new String[]{id},
        null, null, null, "1")) {
      return row.moveToFirst();
    }
  }

  private static String nullable(Cursor row, String column) {
    return row.getString(row.getColumnIndexOrThrow(column));
  }

  @Override public synchronized void close() {
    if (!closed.compareAndSet(false, true)) return;
    if (started.get()) {
      worker.execute(database::close);
      worker.shutdown();
    } else {
      database.close();
      worker.shutdown();
    }
  }
}
