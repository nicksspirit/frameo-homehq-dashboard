package com.amoah.homehq.photos;

import com.amoah.homehq.weather.WeatherPolicy;

public final class FeaturePolicyTest {
  private static final String PHOTO_ID =
      "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

  public static void main(String[] arguments) {
    validatesPhotoIdsAndDeletionSeeding();
    enforcesFavouriteLimitWithoutBlockingRemoval();
    validatesPhotoUploadLimits();
    schedulesWeatherRefreshFromExplicitInputs();
    boundsWeatherConnectionRetries();
  }

  private static void validatesPhotoIdsAndDeletionSeeding() {
    equal(true, PhotoPolicy.isValidId(PHOTO_ID));
    equal(false, PhotoPolicy.isValidId("../photo"));
    equal(false, PhotoPolicy.shouldImport(true));
    equal(true, PhotoPolicy.shouldImport(false));
  }

  private static void enforcesFavouriteLimitWithoutBlockingRemoval() {
    equal(PhotoPolicy.FavouriteDecision.LIMIT_REACHED,
        PhotoPolicy.favouriteDecision(PHOTO_ID, true, 10, 10));
    equal(PhotoPolicy.FavouriteDecision.APPLY,
        PhotoPolicy.favouriteDecision(PHOTO_ID, false, 10, 10));
  }

  private static void validatesPhotoUploadLimits() {
    equal(false, PhotoUploadPolicy.acceptsBatchSize(0));
    equal(true, PhotoUploadPolicy.acceptsBatchSize(10));
    equal(false, PhotoUploadPolicy.acceptsBatchSize(11));
    equal(false, PhotoUploadPolicy.acceptsImageBytes(0));
    equal(true, PhotoUploadPolicy.acceptsImageBytes(20L * 1024 * 1024));
    equal(false, PhotoUploadPolicy.acceptsImageBytes(20L * 1024 * 1024 + 1));
    equal(true, PhotoUploadPolicy.supportsImageMime("image/jpeg"));
    equal(true, PhotoUploadPolicy.supportsImageMime("image/png"));
    equal(false, PhotoUploadPolicy.supportsImageMime("image/heic"));
  }

  private static void schedulesWeatherRefreshFromExplicitInputs() {
    WeatherPolicy.RefreshInput dueInput = refreshInput(true, false, false,
        1000, 1000, false, false);
    WeatherPolicy.RefreshInput deferredInput = refreshInput(true, false, false,
        1001, 1000, false, false);
    WeatherPolicy.RefreshInput manualInput = refreshInput(true, false, true,
        1001, 1000, false, false);

    WeatherPolicy.RefreshPlan due = WeatherPolicy.planRefresh(dueInput);
    WeatherPolicy.RefreshPlan deferred = WeatherPolicy.planRefresh(deferredInput);
    WeatherPolicy.RefreshPlan manual = WeatherPolicy.planRefresh(manualInput);

    equal(WeatherPolicy.Action.FETCH, due.action());
    equal(WeatherPolicy.Reason.NOT_DUE, deferred.reason());
    equal(WeatherPolicy.Action.FETCH, manual.action());
  }

  private static void boundsWeatherConnectionRetries() {
    long normalInterval = 1_800_000;
    equal(normalInterval, WeatherPolicy.connectionRetryDelay(0, normalInterval));
    equal(15_000L, WeatherPolicy.connectionRetryDelay(1, normalInterval));
    equal(60_000L, WeatherPolicy.connectionRetryDelay(2, normalInterval));
    equal(180_000L, WeatherPolicy.connectionRetryDelay(3, normalInterval));
    equal(normalInterval, WeatherPolicy.connectionRetryDelay(4, normalInterval));
    equal(normalInterval, WeatherPolicy.connectionRetryDelay(5, normalInterval));
  }

  private static WeatherPolicy.RefreshInput refreshInput(boolean active, boolean loading,
      boolean manual, long nextRefreshAt, long now, boolean requesting, boolean updatingLocation) {
    return new WeatherPolicy.RefreshInput(active, loading, manual, nextRefreshAt, now,
        requesting, updatingLocation);
  }

  private static void equal(Object expected, Object actual) {
    if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + " but got " + actual);
  }
}
