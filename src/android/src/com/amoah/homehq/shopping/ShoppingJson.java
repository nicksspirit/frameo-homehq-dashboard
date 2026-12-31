package com.amoah.homehq.shopping;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class ShoppingJson {
  private ShoppingJson() { }

  static String serialize(ShoppingPolicy.Snapshot snapshot) throws JSONException {
    JSONArray items = new JSONArray();
    for (ShoppingPolicy.Item item : snapshot.items()) items.put(item(item));

    JSONArray recyclable = new JSONArray();
    for (ShoppingPolicy.CatalogItem item : snapshot.recyclable()) {
      recyclable.put(new JSONObject().put("id", item.id()).put("name", item.name())
          .put("category", item.category()));
    }

    JSONArray stores = new JSONArray();
    for (ShoppingPolicy.Store store : snapshot.stores()) {
      stores.put(new JSONObject().put("id", store.id()).put("name", store.name()));
    }

    JSONArray usuals = new JSONArray();
    for (ShoppingPolicy.Usual usual : snapshot.usuals()) {
      usuals.put(new JSONObject().put("id", usual.id()).put("name", usual.name())
          .put("category", usual.category()).put("preferredStoreId", nullable(usual.preferredStoreId())));
    }

    return new JSONObject().put("items", items).put("recyclable", recyclable)
        .put("stores", stores).put("usuals", usuals).toString();
  }

  private static JSONObject item(ShoppingPolicy.Item item) throws JSONException {
    return new JSONObject().put("id", item.id()).put("name", item.name())
        .put("category", item.category()).put("quantity", item.quantity())
        .put("storeId", nullable(item.storeId()));
  }

  private static Object nullable(String value) {
    return value == null ? JSONObject.NULL : value;
  }
}
