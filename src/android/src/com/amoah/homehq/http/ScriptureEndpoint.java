package com.amoah.homehq.http;

import com.amoah.homehq.core.Result;
import com.amoah.homehq.scripture.ScripturePolicy;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TimeZone;

final class ScriptureEndpoint {
  private static final String ASSET = "scripture/passages.v1.json";
  private static final int MAX_BYTES = 8 * 1024 * 1024;

  private final DashboardServer.Assets assets;
  private ScripturePolicy.Collection collection;

  ScriptureEndpoint(DashboardServer.Assets assets) {
    this.assets = Objects.requireNonNull(assets, "assets");
  }

  DashboardApiDispatcher.Response page(Map<String, String> query) throws JSONException {
    for (String key : query.keySet()) {
      if (!"offset".equals(key) && !"limit".equals(key)) return error(false);
    }

    Result<ScripturePolicy.Collection, ScripturePolicy.Error> loaded = collection();
    if (!loaded.isOk()) return error(true);

    Result<ScripturePolicy.Page, ScripturePolicy.Error> page =
        ScripturePolicy.page(loaded.value, query.get("offset"), query.get("limit"));
    if (!page.isOk()) return error(false);

    JSONArray passages = new JSONArray();
    for (ScripturePolicy.Passage passage : page.value.passages()) passages.put(passageJson(passage));

    JSONObject body = new JSONObject().put("collectionVersion", loaded.value.version())
        .put("total", loaded.value.passages().size()).put("offset", page.value.offset())
        .put("limit", page.value.limit()).put("nextOffset",
            page.value.nextOffset() == null ? JSONObject.NULL : page.value.nextOffset())
        .put("passages", passages);
    return new DashboardApiDispatcher.Response("200 OK", body.toString());
  }

  DashboardApiDispatcher.Response weekly(Map<String, String> query) throws JSONException {
    if (!query.isEmpty()) return error(false);

    Result<ScripturePolicy.Collection, ScripturePolicy.Error> loaded = collection();
    if (!loaded.isOk()) return error(true);

    ScripturePolicy.Weekly selection =
        ScripturePolicy.weekly(loaded.value, System.currentTimeMillis(), TimeZone.getDefault());
    JSONObject body = new JSONObject().put("collectionVersion", loaded.value.version())
        .put("weekStart", selection.weekStart()).put("passage", passageJson(selection.passage()));
    return new DashboardApiDispatcher.Response("200 OK", body.toString());
  }

  private synchronized Result<ScripturePolicy.Collection, ScripturePolicy.Error> collection() {
    if (collection != null) return Result.ok(collection);

    try (InputStream input = assets.open(ASSET)) {
      ByteArrayOutputStream bytes = new ByteArrayOutputStream();
      byte[] buffer = new byte[8192];
      for (int count; (count = input.read(buffer)) != -1;) {
        if (count > MAX_BYTES - bytes.size()) return Result.err(ScripturePolicy.Error.INVALID_COLLECTION);
        bytes.write(buffer, 0, count);
      }

      String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes.toByteArray())).toString();
      JSONTokener tokens = new JSONTokener(text);
      Object root = tokens.nextValue();
      if (!(root instanceof JSONObject) || tokens.nextClean() != 0) {
        return Result.err(ScripturePolicy.Error.INVALID_COLLECTION);
      }

      JSONObject document = (JSONObject) root;
      Object schema = document.opt("schemaVersion");
      Object version = document.opt("collectionVersion");
      Object entries = document.opt("passages");
      if (document.length() != 3 || !(schema instanceof Integer) || !(version instanceof String)
          || !(entries instanceof JSONArray)) {
        return Result.err(ScripturePolicy.Error.INVALID_COLLECTION);
      }

      JSONArray array = (JSONArray) entries;
      if (array.length() > 10000) return Result.err(ScripturePolicy.Error.INVALID_COLLECTION);

      List<ScripturePolicy.Passage> passages = new ArrayList<>();
      for (int index = 0; index < array.length(); index++) {
        Object entry = array.opt(index);
        if (!(entry instanceof JSONObject)) return Result.err(ScripturePolicy.Error.INVALID_COLLECTION);
        JSONObject passage = (JSONObject) entry;
        if (passage.length() != 4 || !(passage.opt("id") instanceof String) || !(passage.opt("reference") instanceof String)
            || !(passage.opt("translation") instanceof String) || !(passage.opt("text") instanceof String)) {
          return Result.err(ScripturePolicy.Error.INVALID_COLLECTION);
        }

        passages.add(new ScripturePolicy.Passage(passage.getString("id"), passage.getString("reference"),
            passage.getString("translation"), passage.getString("text")));
      }

      Result<ScripturePolicy.Collection, ScripturePolicy.Error> validated =
          ScripturePolicy.validateCollection((Integer) schema, (String) version, passages);
      if (validated.isOk()) collection = validated.value;
      return validated;
    } catch (IOException | JSONException failure) {
      return Result.err(ScripturePolicy.Error.INVALID_COLLECTION);
    }
  }

  private static JSONObject passageJson(ScripturePolicy.Passage passage) throws JSONException {
    return new JSONObject().put("id", passage.id()).put("reference", passage.reference())
        .put("translation", passage.translation()).put("text", passage.text());
  }

  private static DashboardApiDispatcher.Response error(boolean unavailable) throws JSONException {
    JSONObject details = new JSONObject().put("code", unavailable ? "scripture_unavailable" : "invalid_query")
        .put("message", unavailable ? "The Scripture collection is unavailable." : "The query parameters are invalid.");
    return new DashboardApiDispatcher.Response(unavailable ? "500 Internal Server Error" : "400 Bad Request",
        new JSONObject().put("error", details).toString());
  }
}
