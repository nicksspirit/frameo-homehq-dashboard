package com.amoah.homehq.photos;

import com.amoah.homehq.calendar.CalendarSource;
import com.amoah.homehq.json.JsonObjects;
import com.amoah.homehq.db.HomeHQDatabase;

import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.AssetManager;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.os.Environment;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

public final class PhotoRepository implements AutoCloseable {
  @FunctionalInterface public interface IoAction { void run() throws IOException; }
  @FunctionalInterface public interface UploadCommit { void publish(IoAction action) throws IOException; }

  private static final class PreparedPhoto {
    final File input;
    final String id;
    final String filename;
    final String mime;
    final String captured;
    final int width;
    final int height;
    final File display;
    final File thumbnail;

    PreparedPhoto(File input, String id, String filename, String mime, String captured,
        int width, int height, File display, File thumbnail) {
      this.input = input;
      this.id = id;
      this.filename = filename;
      this.mime = mime;
      this.captured = captured;
      this.width = width;
      this.height = height;
      this.display = display;
      this.thumbnail = thumbnail;
    }
  }

  private static final int MAX_PHOTOS = 50;
  private static final int MAX_FAVOURITES = 10;
  private static final long MAX_BYTES = 20L * 1024 * 1024;
  private static final long MAX_PIXELS = 60000000L;
  private static final SecureRandom RANDOM = new SecureRandom();
  private final Context context;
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
    this.context = application;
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
      recoverUploads(db);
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
    while (longest / options.inSampleSize > maxSize * 2
        || (long) bounds.outWidth * bounds.outHeight / options.inSampleSize / options.inSampleSize > 4000000L)
      options.inSampleSize *= 2;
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

  public synchronized List<String> upload(List<File> staged, long receivedAt, UploadCommit commit)
      throws IOException {
    if (closed.get() || loading) throw new PhotoUploadFailure(503, -1, "The photo library is not ready.");
    if (staged == null || staged.isEmpty() || staged.size() > 10)
      throw new PhotoUploadFailure(400, -1, "Select one to 10 photos.");
    Objects.requireNonNull(commit, "commit");
    if (context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED)
      throw new PhotoUploadFailure(403, -1, "Allow Pictures storage access on the frame before uploading.");
    if (!Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState()))
      throw new PhotoUploadFailure(503, -1, "Shared Pictures storage is unavailable.");

    SQLiteDatabase db = database.getWritableDatabase();
    if (DatabaseUtils.queryNumEntries(db, "photos") + staged.size() > MAX_PHOTOS)
      throw new PhotoUploadFailure(409, -1, "The Gallery has space for fewer photos. Remove photos and try again.");

    File work = new File(directory, "upload-work");
    File journal = new File(directory, "upload-journal");
    if ((!work.isDirectory() && !work.mkdirs()) || (!journal.isDirectory() && !journal.mkdirs()))
      throw new IOException("Photo storage unavailable.");
    List<PreparedPhoto> prepared = new ArrayList<>();
    List<String> names = new ArrayList<>();
    try {
      for (int index = 0; index < staged.size(); index++) {
        PreparedPhoto photo = prepareUpload(staged.get(index), receivedAt, work, index);
        prepared.add(photo);
        names.add(photo.filename);
      }
      publishUploads(db, prepared, journal, receivedAt, commit);
      return names;
    } finally {
      clearWork(work);
    }
  }

  private PreparedPhoto prepareUpload(File input, long receivedAt, File work, int index) throws IOException {
    if (input == null || !input.isFile() || input.length() <= 0 || input.length() > MAX_BYTES)
      throw new PhotoUploadFailure(400, index, "Each photo must be at most 20 MiB.");
    BitmapFactory.Options bounds = new BitmapFactory.Options();
    bounds.inJustDecodeBounds = true;
    BitmapFactory.decodeFile(input.getPath(), bounds);
    if (!("image/jpeg".equals(bounds.outMimeType) || "image/png".equals(bounds.outMimeType)))
      throw new PhotoUploadFailure(415, index, "Use a JPEG or PNG photo. HEIC files are not supported.");
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || bounds.outWidth > 30000 || bounds.outHeight > 30000
        || (long) bounds.outWidth * bounds.outHeight > MAX_PIXELS)
      throw new PhotoUploadFailure(400, index, "The photo dimensions are too large or invalid.");
    if (!hasImageEnd(input, bounds.outMimeType))
      throw new PhotoUploadFailure(400, index, "The photo is incomplete. Choose another photo.");
    int orientation = ExifInterface.ORIENTATION_NORMAL;
    String captured = null;
    try {
      ExifInterface exif = new ExifInterface(input.getPath());
      orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
      String date = exif.getAttribute("DateTimeOriginal");
      if (date != null && date.matches("[0-9]{4}:[0-9]{2}:[0-9]{2} .*"))
        captured = date.substring(0, 10).replace(':', '-');
    } catch (IOException ignored) {
    }
    String id = newPhotoId();
    String timestamp = new SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(new Date(receivedAt));
    String filename = "HomeHQ-" + timestamp + "-" + id + ("image/jpeg".equals(bounds.outMimeType) ? ".jpg" : ".png");
    File display = new File(work, id + ".display.jpg");
    File thumbnail = new File(work, id + ".thumb.jpg");
    try {
      writePreview(input, display, bounds, orientation, 1600);
      writePreview(input, thumbnail, bounds, orientation, 320);
    } catch (OutOfMemoryError failure) {
      throw new PhotoUploadFailure(400, index, "The photo is too large to decode safely.");
    } catch (IOException failure) {
      throw new PhotoUploadFailure(400, index, "The photo could not be decoded. Choose another photo.");
    }
    boolean rotated = orientation >= 5 && orientation <= 8;
    return new PreparedPhoto(input, id, filename, bounds.outMimeType, captured,
        rotated ? bounds.outHeight : bounds.outWidth, rotated ? bounds.outWidth : bounds.outHeight,
        display, thumbnail);
  }

  private static boolean hasImageEnd(File file, String mime) {
    if ("image/png".equals(mime)) {
      try (RandomAccessFile input = new RandomAccessFile(file, "r")) {
        input.seek(8);
        while (input.getFilePointer() + 12 <= input.length()) {
          long length = input.readInt() & 0xffffffffL;
          int type = input.readInt();
          long end = input.getFilePointer() + length + 4;
          if (end > input.length()) return false;
          if (type == 0x49454e44) return length == 0;
          input.seek(end);
        }
      } catch (IOException failure) {
        return false;
      }
      return false;
    }
    try (DataInputStream input = new DataInputStream(new BufferedInputStream(new FileInputStream(file)))) {
      if (input.readUnsignedShort() != 0xffd8) return false;
      while (true) {
        if (input.readUnsignedByte() != 0xff) return false;
        int marker;
        do { marker = input.readUnsignedByte(); } while (marker == 0xff);
        if (marker == 0xd9) return false;
        int length = input.readUnsignedShort();
        if (length < 2 || input.skipBytes(length - 2) != length - 2) return false;
        if (marker == 0xda) break;
      }
      int previous = -1;
      for (int current; (current = input.read()) != -1;) {
        if (previous == 0xff && current == 0xd9) return true;
        previous = current;
      }
    } catch (IOException failure) {
      return false;
    }
    return false;
  }

  private void publishUploads(SQLiteDatabase db, List<PreparedPhoto> photos, File journal, long receivedAt,
      UploadCommit commit) throws IOException {
    File shared = sharedUploads();
    if (!shared.isDirectory() && !shared.mkdirs()) throw new IOException("Shared Pictures storage is unavailable.");
    List<PreparedPhoto> started = new ArrayList<>();
    db.beginTransaction();
    try {
      if (DatabaseUtils.queryNumEntries(db, "photos") + photos.size() > MAX_PHOTOS)
        throw new PhotoUploadFailure(409, -1, "The Gallery is full. Remove photos and try again.");
      int index = 0;
      for (PreparedPhoto photo : photos) {
        File record = new File(journal, photo.id + ".pending");
        try (FileOutputStream output = new FileOutputStream(record)) {
          output.write(photo.filename.getBytes(StandardCharsets.UTF_8));
          output.getFD().sync();
        }
        File original = new File(shared, photo.filename);
        if (!original.createNewFile()) {
          record.delete();
          throw new IOException("Could not create the shared photo file.");
        }
        started.add(photo);
        try (FileInputStream input = new FileInputStream(photo.input);
             FileOutputStream output = new FileOutputStream(original)) {
          byte[] buffer = new byte[8192];
          for (int count; (count = input.read(buffer)) != -1;) output.write(buffer, 0, count);
          output.getFD().sync();
        }
        if (!photo.display.renameTo(file(photo.id, "display.jpg"))
            || !photo.thumbnail.renameTo(file(photo.id, "thumb.jpg")))
          throw new IOException("Could not publish photo previews.");
        ContentValues values = new ContentValues();
        values.put("id", photo.id);
        values.put("filename", photo.filename);
        values.put("file_uri", android.net.Uri.fromFile(original).toString());
        values.put("mime_type", photo.mime);
        values.put("size_bytes", photo.input.length());
        values.put("width", photo.width);
        values.put("height", photo.height);
        values.put("captured_date", photo.captured);
        values.put("imported_at", receivedAt - index++);
        values.put("source", "upload");
        db.insertOrThrow("photos", null, values);
      }
      commit.publish(() -> {
        db.setTransactionSuccessful();
        db.endTransaction();
      });
    } finally {
      try {
        if (db.inTransaction()) db.endTransaction();
      } finally {
        for (PreparedPhoto photo : started) {
          boolean cleaned = exists(db, photo.id);
          if (!cleaned) cleaned = removeUploadFiles(photo.id, photo.filename);
          if (cleaned) new File(journal, photo.id + ".pending").delete();
        }
      }
    }
  }

  private static String newPhotoId() {
    byte[] bytes = new byte[32];
    RANDOM.nextBytes(bytes);
    StringBuilder id = new StringBuilder(64);
    for (byte value : bytes) {
      id.append(Character.forDigit((value >> 4) & 15, 16));
      id.append(Character.forDigit(value & 15, 16));
    }
    return id.toString();
  }

  private static File sharedUploads() {
    return new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "HomeHQ Uploads");
  }

  private boolean removeUploadFiles(String id, String filename) {
    if (!validUploadName(id, filename)) return false;
    if (!Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState())) return false;
    boolean original = deleteIfPresent(new File(sharedUploads(), filename));
    boolean display = deleteIfPresent(file(id, "display.jpg"));
    boolean thumbnail = deleteIfPresent(file(id, "thumb.jpg"));
    return original && display && thumbnail;
  }

  private static boolean deleteIfPresent(File file) {
    return !file.exists() || file.delete();
  }

  private static boolean validUploadName(String id, String filename) {
    return PhotoPolicy.isValidId(id) && filename != null
        && filename.matches("HomeHQ-[0-9]{8}-[0-9]{6}-[0-9]{3}-" + id + "\\.(jpg|png)");
  }

  private void recoverUploads(SQLiteDatabase db) {
    File journal = new File(directory, "upload-journal");
    File[] records = journal.listFiles();
    if (records != null) for (File record : records) {
      String name = record.getName();
      boolean deleting = name.endsWith(".deleting");
      if (!deleting && !name.endsWith(".pending")) continue;
      String id = name.substring(0, name.length() - (deleting ? 9 : 8));
      if (!PhotoPolicy.isValidId(id)) continue;
      try (FileInputStream input = new FileInputStream(record)) {
        byte[] bytes = new byte[256];
        int count = input.read(bytes);
        if (count <= 0) {
          record.delete();
          continue;
        }
        String filename = new String(bytes, 0, count, StandardCharsets.UTF_8);
        if (!validUploadName(id, filename)) {
          record.delete();
          continue;
        }
        if (deleting) {
          if (!recoverDeletion(db, id, filename)) continue;
        } else if (!exists(db, id) && !removeUploadFiles(id, filename)) continue;
      } catch (IOException failure) {
        Log.w("HomeHQ", "Could not recover a photo upload");
        continue;
      }
      record.delete();
    }
    clearWork(new File(directory, "upload-work"));
  }

  private boolean recoverDeletion(SQLiteDatabase db, String id, String filename) {
    if (!validUploadName(id, filename) || !Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState()))
      return false;
    File original = new File(sharedUploads(), filename);
    File backup = new File(sharedUploads(), filename + ".deleting");
    if (exists(db, id)) {
      if (!backup.exists()) return true;
      return !original.exists() && backup.renameTo(original);
    }
    boolean sharedRemoved = deleteIfPresent(backup);
    boolean displayRemoved = deleteIfPresent(file(id, "display.jpg"));
    boolean thumbnailRemoved = deleteIfPresent(file(id, "thumb.jpg"));
    return sharedRemoved && displayRemoved && thumbnailRemoved;
  }

  private void deleteUploaded(SQLiteDatabase db, String id, String filename, String uri) throws IOException {
    if (!validUploadName(id, filename)) throw new IOException("The shared photo reference is invalid.");
    File original = new File(sharedUploads(), filename);
    File backup = new File(sharedUploads(), filename + ".deleting");
    if (!android.net.Uri.fromFile(original).toString().equals(uri))
      throw new IOException("The shared photo reference is invalid.");
    if (!Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState()))
      throw new IOException("Shared Pictures storage is unavailable.");
    File journal = new File(directory, "upload-journal");
    if (!journal.isDirectory() && !journal.mkdirs()) throw new IOException("Photo storage unavailable.");
    File record = new File(journal, id + ".deleting");
    if (!record.createNewFile()) throw new IOException("Photo deletion is awaiting recovery.");
    try {
      try (FileOutputStream output = new FileOutputStream(record)) {
        output.write(filename.getBytes(StandardCharsets.UTF_8));
        output.getFD().sync();
      }
      if (backup.exists() || (original.exists() && !original.renameTo(backup)))
        throw new IOException("Could not remove the photo from shared Pictures.");
      db.beginTransaction();
      try {
        if (db.delete("photos", "id=?", new String[]{id}) != 1) throw new IOException("Photo no longer exists.");
        db.setTransactionSuccessful();
      } finally {
        db.endTransaction();
      }
    } finally {
      if (recoverDeletion(db, id, filename)) record.delete();
    }
    if (record.exists()) throw new IOException("Could not remove all photo files.");
  }

  private static void clearWork(File work) {
    File[] files = work.listFiles();
    if (files != null) for (File file : files) if (file.isFile()) file.delete();
    work.delete();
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
    boolean uploaded;
    String filename;
    String uri;
    try (Cursor row = db.query("photos", new String[]{"source", "filename", "file_uri"}, "id=?",
        new String[]{id}, null, null, null)) {
      if (!row.moveToFirst()) throw new IOException("Photo no longer exists.");
      uploaded = "upload".equals(row.getString(0));
      filename = row.getString(1);
      uri = row.getString(2);
    }
    if (uploaded) {
      deleteUploaded(db, id, filename, uri);
      return;
    }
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
    boolean originalRemoved = deleteIfPresent(file(id, "original"));
    boolean displayRemoved = deleteIfPresent(file(id, "display.jpg"));
    boolean thumbnailRemoved = deleteIfPresent(file(id, "thumb.jpg"));
    if (!originalRemoved || !displayRemoved || !thumbnailRemoved) throw new IOException("Could not remove all photo files.");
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
