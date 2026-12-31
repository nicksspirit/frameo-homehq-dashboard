package com.amoah.homehq.calendar;

import android.content.Context;
import android.content.res.AssetManager;
import android.util.AtomicFile;
import android.util.Log;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.Objects;

public final class CalendarRepository implements AutoCloseable {
  private static final long CHECK_INTERVAL = 30_000;
  private static final long DAY = 86_400_000L;
  private static final String CHECK_FAILED = "Calendar check failed. Check Wi-Fi and the public link.";

  public interface Result {
    void complete(String error);
  }

  private final AtomicFile storage;
  private final AtomicFile checkStorage;
  private final AssetManager assets;
  private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
  private final AtomicBoolean started = new AtomicBoolean(false);
  private ScheduledFuture<?> scheduled;
  private Feed feed;
  private long revision;
  private long lastChecked;
  private long dueAt;
  private long sourceRetryAt;
  private int failureCount;
  private int generation;
  private boolean active;
  private boolean loading = true;
  private boolean checking;
  private boolean replacing;
  private boolean closed;
  private String error;

  public CalendarRepository(Context context) {
    Context application = Objects.requireNonNull(context, "context").getApplicationContext();
    assets = application.getAssets();
    storage = new AtomicFile(new File(application.getFilesDir(), "calendar.json"));
    checkStorage = new AtomicFile(new File(application.getFilesDir(), "calendar-check.json"));
  }

  public void start() {
    if (!started.compareAndSet(false, true)) throw new IllegalStateException("Calendar already started");
    worker.execute(this::restore);
  }

  public synchronized void active(boolean value) {
    active = value;
    schedule();
  }

  public synchronized boolean configured() {
    return feed != null;
  }

  public synchronized void refresh(boolean manual, boolean reconnected) {
    if (closed || !active || feed == null || loading || checking || replacing) return;
    long now = System.currentTimeMillis();
    if (now < sourceRetryAt || (!manual && !reconnected && now < dueAt)) return;
    checking = true;
    schedule();
    Feed previous = feed;
    int operation = generation;
    worker.execute(() -> check(previous, operation, now));
  }

  public synchronized void replace(String link, Result callback) {
    final URI source;
    try {
      source = CalendarSource.subscription(link);
    } catch (IOException invalid) {
      callback.complete(invalid.getMessage());
      return;
    }
    if (closed || loading || replacing) {
      callback.complete("Calendar is busy. Try again in a moment.");
      return;
    }
    replacing = true;
    checking = false;
    int operation = ++generation;
    long nextRevision = revision + 1;
    schedule();
    worker.execute(() -> {
      String problem = "Could not load that calendar. Check Wi-Fi and make sure Public Calendar is on.";
      try {
        CalendarSource.Response response = CalendarSource.fetch(source, null, null);
        CalendarEvents model = new CalendarEvents(response.text);
        verifyPreview(model);
        long now = System.currentTimeMillis();
        Feed replacement = new Feed(source, response.text, model, response.etag, response.lastModified);
        if (!current(operation)) return;
        save(replacement, nextRevision, now);
        synchronized (this) {
          if (closed || generation != operation) return;
          feed = replacement;
          revision = nextRevision;
          success(now, now);
          problem = null;
        }
      } catch (IOException | JSONException | RuntimeException invalid) {
        // A failed replacement leaves the active source and its last valid snapshot in place.
      } finally {
        synchronized (this) {
          if (generation == operation) {
            replacing = false;
            schedule();
          }
        }
        callback.complete(problem);
      }
    });
  }

  public synchronized void remove(Result callback) {
    if (closed || loading) {
      callback.complete("Calendar is busy. Try again in a moment.");
      return;
    }
    int operation = ++generation;
    long nextRevision = revision + 1;
    replacing = true;
    checking = false;
    schedule();
    worker.execute(() -> {
      String problem = null;
      try {
        if (!current(operation)) return;
        save(null, nextRevision, 0);
        synchronized (this) {
          if (closed || generation != operation) return;
          feed = null;
          revision = nextRevision;
          lastChecked = dueAt = sourceRetryAt = 0;
          failureCount = 0;
          error = null;
        }
      } catch (IOException | JSONException failure) {
        problem = "Could not remove the calendar. Try again.";
      } finally {
        synchronized (this) {
          if (generation == operation) {
            replacing = false;
            schedule();
          }
        }
        callback.complete(problem);
      }
    });
  }

  public JSONObject read(Map<String, String> query) throws JSONException, IOException {
    Feed source;
    JSONObject data;
    long capturedRevision;
    synchronized (this) {
      data = state();
      source = feed;
      capturedRevision = revision;
      if (source == null || source.events == null || Long.toString(revision).equals(query.get("revision"))) return data;
    }
    String from = query.get("from");
    String until = query.get("until");
    String preview = query.get("preview");
    if (from == null || until == null || preview == null) return data;
    long start = date(from);
    long end = date(until);
    long previewStart = date(preview);
    long previewEnd = date(query.get("previewEnd"));
    if (end <= start || end - start > 44 * DAY || previewEnd <= previewStart
        || previewEnd - previewStart > 4 * DAY) throw new IOException("Invalid calendar date range");
    try {
      JSONArray projection = source.project(start, end, previewStart, previewEnd);
      synchronized (this) {
        if (capturedRevision != revision) return state();
        return state().put("events", projection);
      }
    } catch (IOException | RuntimeException failure) {
      return data.put("rangeError", "This calendar period could not be displayed.");
    }
  }

  public synchronized JSONObject state() throws JSONException {
    boolean hasSnapshot = feed != null && feed.events != null;
    return new JSONObject().put("revision", revision).put("configured", feed != null)
        .put("hasSnapshot", hasSnapshot)
        .put("loading", loading || replacing || (feed != null && !hasSnapshot && error == null))
        .put("checking", checking).put("lastChecked", lastChecked)
        .put("dueAt", dueAt).put("error", error == null ? JSONObject.NULL : error);
  }

  private void restore() {
    try (FileInputStream input = storage.openRead()) {
      JSONObject saved = new JSONObject(CalendarSource.readText(input, CalendarSource.MAX_FEED_BYTES * 6));
      Feed restored = null;
      if (saved.has("source")) {
        String text = nullable(saved, "text");
        restored = new Feed(CalendarSource.subscription(saved.getString("source")), text,
            text == null ? null : new CalendarEvents(text), nullable(saved, "etag"), nullable(saved, "lastModified"));
      }
      long restoredRevision = saved.optLong("revision");
      long restoredCheck = saved.optLong("lastChecked");
      if (restored != null) {
        try (FileInputStream inputCheck = checkStorage.openRead()) {
          JSONObject checkpoint = new JSONObject(CalendarSource.readText(inputCheck, 1024));
          if (restoredRevision == checkpoint.optLong("revision")) {
            restoredCheck = Math.max(restoredCheck, checkpoint.optLong("lastChecked"));
          }
        } catch (IOException | JSONException ignored) {
          // The snapshot carries a successful check time of its own.
        }
      }
      synchronized (this) {
        feed = restored;
        lastChecked = restoredCheck;
        revision = restoredRevision;
      }
    } catch (FileNotFoundException absent) {
      provision();
    } catch (IOException | JSONException | RuntimeException invalid) {
      synchronized (this) {
        error = "The saved calendar could not be loaded. Set the source again.";
      }
    } finally {
      synchronized (this) {
        loading = false;
        schedule();
      }
    }
  }

  private void provision() {
    try (InputStream input = assets.open("provisioning/calendar-url")) {
      URI source = CalendarSource.subscription(CalendarSource.readText(input, 8192));
      Feed initial = new Feed(source, null, null, null, null);
      save(initial, 1, 0);
      synchronized (this) {
        feed = initial;
        revision = 1;
      }
    } catch (FileNotFoundException absent) {
      // Builds without a calendar seed use the owner's source control.
    } catch (IOException | JSONException | RuntimeException invalid) {
      synchronized (this) {
        error = "The initial calendar could not be set up. Set the source again.";
      }
    }
  }

  private void check(Feed previous, int operation, long started) {
    try {
      CalendarSource.Response response = CalendarSource.fetch(previous.source, previous.etag, previous.lastModified);
      boolean unchanged = response.text == null || response.text.equals(previous.text);
      String text = unchanged ? previous.text : response.text;
      CalendarEvents events = unchanged ? previous.events : new CalendarEvents(text);
      if (!unchanged) verifyPreview(events);
      long now = System.currentTimeMillis();
      String etag = response.text == null && response.etag == null ? previous.etag : response.etag;
      String modified = response.text == null && response.lastModified == null
          ? previous.lastModified : response.lastModified;
      Feed updated = new Feed(previous.source, text, events, etag, modified);
      long currentRevision;
      synchronized (this) {
        if (closed || generation != operation) return;
        currentRevision = unchanged ? revision : revision + 1;
      }
      if (unchanged && java.util.Objects.equals(previous.etag, etag)
          && java.util.Objects.equals(previous.lastModified, modified)) {
        write(checkStorage, new JSONObject().put("revision", currentRevision).put("lastChecked", now));
      } else {
        save(updated, currentRevision, now);
      }
      synchronized (this) {
        if (closed || generation != operation) return;
        feed = updated;
        revision = currentRevision;
        success(now, started);
      }
    } catch (IOException | JSONException | RuntimeException failure) {
      synchronized (this) {
        if (closed || generation != operation) return;
        failureCount++;
        long now = System.currentTimeMillis();
        CalendarSource.Unavailable upstream = failure instanceof CalendarSource.Unavailable
            ? (CalendarSource.Unavailable) failure : null;
        sourceRetryAt = upstream == null ? 0 : upstream.retryAt;
        long wait = failureCount == 1 ? 60_000 : failureCount == 2 ? 120_000 : 300_000;
        dueAt = Math.max(now + wait, sourceRetryAt);
        error = CHECK_FAILED;
        if (failureCount == 1) {
          String reason = upstream == null ? failure.getClass().getSimpleName() : "HTTP " + upstream.status;
          Log.w("HomeHQ", "Calendar check failed: " + reason);
        }
      }
    } finally {
      synchronized (this) {
        if (generation == operation) {
          checking = false;
          schedule();
        }
      }
    }
  }

  private void success(long now, long started) {
    lastChecked = now;
    dueAt = started + CHECK_INTERVAL;
    sourceRetryAt = 0;
    failureCount = 0;
    error = null;
  }

  private synchronized boolean current(int operation) {
    return !closed && generation == operation;
  }

  private void schedule() {
    if (scheduled != null) scheduled.cancel(false);
    scheduled = null;
    if (!closed && active && feed != null && !loading && !checking && !replacing) {
      long delay = Math.max(0, Math.max(dueAt, sourceRetryAt) - System.currentTimeMillis());
      scheduled = worker.schedule(() -> {
        synchronized (this) {
          refresh(false, false);
          if (!checking) schedule();
        }
      }, delay, TimeUnit.MILLISECONDS);
    }
  }

  private void save(Feed source, long currentRevision, long checked) throws IOException, JSONException {
    JSONObject saved = new JSONObject().put("revision", currentRevision).put("lastChecked", checked);
    if (source != null) saved.put("source", source.source.toString()).put("text", source.text)
        .put("etag", source.etag).put("lastModified", source.lastModified);
    write(storage, saved);
  }

  private static void write(AtomicFile store, JSONObject data) throws IOException {
    byte[] bytes = data.toString().getBytes(StandardCharsets.UTF_8);
    FileOutputStream output = store.startWrite();
    try {
      output.write(bytes);
      store.finishWrite(output);
    } catch (IOException failure) {
      store.failWrite(output);
      throw failure;
    }
  }

  private static void verifyPreview(CalendarEvents events) throws IOException, JSONException {
    long now = System.currentTimeMillis();
    events.project(now - DAY, now + 3 * DAY);
  }

  private static String nullable(JSONObject object, String key) {
    return object.isNull(key) ? null : object.optString(key, null);
  }

  private static long date(String text) throws IOException {
    if (text == null || !text.matches("\\d{4}-\\d{2}-\\d{2}")) throw new IOException("Invalid date");
    SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
    format.setLenient(false);
    format.setTimeZone(TimeZone.getDefault());
    try {
      Date parsed = format.parse(text);
      return parsed.getTime();
    } catch (ParseException failure) {
      throw new IOException("Invalid date");
    }
  }

  @Override
  public synchronized void close() {
    closed = true;
    schedule();
    worker.shutdownNow();
  }

  private static final class Feed {
    final URI source;
    final String text;
    final CalendarEvents events;
    final String etag;
    final String lastModified;

    Feed(URI source, String text, CalendarEvents events, String etag, String lastModified) {
      this.source = source;
      this.text = text;
      this.events = events;
      this.etag = etag;
      this.lastModified = lastModified;
    }

    synchronized JSONArray project(long from, long until, long preview, long previewEnd)
        throws JSONException, IOException {
      if (from <= previewEnd && preview <= until) {
        return events.project(Math.min(from, preview), Math.max(until, previewEnd));
      }
      JSONArray result = events.project(preview, previewEnd);
      JSONArray selected = events.project(from, until);
      Map<String, JSONObject> merged = new LinkedHashMap<>();
      for (JSONArray range : new JSONArray[] {result, selected}) {
        for (int i = 0; i < range.length(); i++) {
          JSONObject item = range.getJSONObject(i);
          merged.put(item.getString("id"), item);
        }
      }
      return new JSONArray(merged.values());
    }
  }
}
