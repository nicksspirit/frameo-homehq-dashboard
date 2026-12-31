package com.amoah.homehq.json;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Iterator;
import java.util.NoSuchElementException;

public final class JsonObjects {
  private JsonObjects() { }

  public static Iterable<JSONObject> iterObjects(final JSONArray array, final int limit) {
    final int end = Math.min(array.length(), limit);
    return new Iterable<JSONObject>() {
      @Override public Iterator<JSONObject> iterator() {
        return new Iterator<JSONObject>() {
          private int index = 0;

          @Override public boolean hasNext() {
            return index < end;
          }

          @Override public JSONObject next() {
            if (!hasNext()) throw new NoSuchElementException();

            return array.optJSONObject(index++);
          }
        };
      }
    };
  }
}
