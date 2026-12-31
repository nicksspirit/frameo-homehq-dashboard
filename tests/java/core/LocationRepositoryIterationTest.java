package com.amoah.homehq.weather;

import com.amoah.homehq.json.JsonObjects;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;

public final class LocationRepositoryIterationTest {
  public static void main(String[] arguments) throws Exception {
    iteratorTraversesNullScalarAndObjectSlotsUpToLimit();
    iteratorInstancesHaveIndependentPositions();
    iteratorRejectsNextAfterExhaustion();
    photoManifestTraversalKeepsUnboundedSlotSemantics();
    decoderPreservesSearchSlotLimitOrderAndPlaceDefaults();
    decoderRejectsInvalidCoordinatesInsideTheLimit();
    decoderRetainsPlacesDecodedBeforeInvalidCoordinate();
  }

  private static void iteratorTraversesNullScalarAndObjectSlotsUpToLimit() throws Exception {
    JSONArray slots = new JSONArray("[null,7,{\"name\":\"valid\"},{\"name\":\"excluded\"}]");
    List<JSONObject> items = collect(JsonObjects.iterObjects(slots, 3));

    equal(3, items.size(), "limit includes every array slot");
    equal(null, items.get(0), "JSON null slot");
    equal(null, items.get(1), "scalar slot");
    equal("valid", items.get(2).getString("name"), "object slot");
  }

  private static void iteratorInstancesHaveIndependentPositions() throws Exception {
    JSONArray slots = new JSONArray("[{\"name\":\"first\"},{\"name\":\"second\"}]");
    Iterable<JSONObject> iterable = JsonObjects.iterObjects(slots, 2);
    Iterator<JSONObject> first = iterable.iterator();
    Iterator<JSONObject> second = iterable.iterator();

    equal("first", first.next().getString("name"), "first iterator starts at zero");
    equal("first", second.next().getString("name"), "second iterator starts independently");
    equal("second", first.next().getString("name"), "first iterator retains its position");
  }

  private static void iteratorRejectsNextAfterExhaustion() throws Exception {
    Iterator<JSONObject> empty = JsonObjects.iterObjects(new JSONArray(), 8).iterator();
    assertNoSuchElement(empty);

    Iterator<JSONObject> one = JsonObjects.iterObjects(
        new JSONArray().put(new JSONObject().put("name", "only")), 8).iterator();
    one.next();
    assertNoSuchElement(one);
  }

  private static void photoManifestTraversalKeepsUnboundedSlotSemantics() throws Exception {
    JSONArray manifest = new JSONArray()
        .put(new JSONObject().put("id", "first"))
        .put(JSONObject.NULL)
        .put(new JSONObject().put("id", "third"));

    List<String> ids = new ArrayList<>();
    for (JSONObject photo : JsonObjects.iterObjects(manifest, manifest.length())) {
      if (photo != null) ids.add(photo.getString("id"));
    }

    equal(2, ids.size(), "photo manifest keeps every slot in the traversal");
    equal("first", ids.get(0), "photo manifest first object");
    equal("third", ids.get(1), "photo manifest object after a null slot");
  }

  private static void decoderPreservesSearchSlotLimitOrderAndPlaceDefaults() throws Exception {
    JSONArray results = new JSONArray()
        .put(JSONObject.NULL)
        .put(7)
        .put(new JSONObject().put("name", "missing coordinates"))
        .put(place("first", "First", 10.0, 20.0, "Europe/Oslo"))
        .put(place(null, "Second", 11.0, 21.0, null))
        .put(new JSONObject().put("name", "latitude only").put("latitude", 12.0))
        .put(place("third", "Third", 13.0, 23.0, "Europe/Paris"))
        .put(place("fourth", "Fourth", 14.0, 24.0, "Europe/London"))
        .put(place("excluded", "Excluded", 15.0, 25.0, "UTC"));

    List<LocationRepository.Place> places = LocationRepository.readPlaces(results, 8);

    equal(4, places.size(), "valid place count");
    equal("first", places.get(0).id, "first place order");
    equal("First, Norway", places.get(0).label, "first place label");
    equal(10.0, places.get(0).latitude, "first place latitude");
    equal(20.0, places.get(0).longitude, "first place longitude");
    equal("Europe/Oslo", places.get(0).timezone, "explicit timezone");
    equal("geocoder:11.00000,21.00000", places.get(1).id, "coordinate ID fallback");
    equal("", places.get(1).timezone, "null timezone becomes empty");
    equal("third", places.get(2).id, "place before cap");
    equal("fourth", places.get(3).id, "last place in cap");
  }

  private static void decoderRejectsInvalidCoordinatesInsideTheLimit() throws Exception {
    JSONArray results = new JSONArray()
        .put(place("valid", "Valid", 1.0, 2.0, "UTC"))
        .put(new JSONObject().put("latitude", "not-a-number").put("longitude", 2.0));

    try {
      LocationRepository.readPlaces(results, 8);
      throw new AssertionError("invalid coordinate should fail decoding");
    } catch (org.json.JSONException expected) {
      equal(true, expected.getMessage().contains("not-a-number"), "invalid coordinate error");
    }
  }

  private static void decoderRetainsPlacesDecodedBeforeInvalidCoordinate() throws Exception {
    JSONArray results = new JSONArray()
        .put(place("valid", "Valid", 1.0, 2.0, "UTC"))
        .put(new JSONObject().put("latitude", "not-a-number").put("longitude", 2.0));
    List<LocationRepository.Place> places = new ArrayList<>();

    try {
      LocationRepository.readPlaces(results, 8, places);
      throw new AssertionError("invalid coordinate should fail decoding");
    } catch (org.json.JSONException expected) {
      equal(1, places.size(), "partial place count");
      equal("valid", places.get(0).id, "partial place before invalid coordinate");
    }
  }

  private static JSONObject place(
      String id, String name, double latitude, double longitude, String timezone) throws Exception {
    JSONObject place = new JSONObject()
        .put("name", name)
        .put("country", "Norway")
        .put("latitude", latitude)
        .put("longitude", longitude);
    if (timezone != null) place.put("timezone", timezone);
    if (id != null) place.put("id", id);
    return place;
  }

  private static List<JSONObject> collect(Iterable<JSONObject> iterable) {
    List<JSONObject> items = new ArrayList<>();
    for (JSONObject item : iterable) items.add(item);
    return items;
  }

  private static void assertNoSuchElement(Iterator<JSONObject> iterator) {
    try {
      iterator.next();
      throw new AssertionError("next() should reject exhaustion");
    } catch (NoSuchElementException expected) {
    }
  }

  private static void equal(Object expected, Object actual, String label) {
    if (expected == null ? actual != null : !expected.equals(actual)) {
      throw new AssertionError(label + " expected " + expected + " but got " + actual);
    }
  }
}
