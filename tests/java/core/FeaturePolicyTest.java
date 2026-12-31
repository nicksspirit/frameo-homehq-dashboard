package com.amoah.homehq.photos;

import com.amoah.homehq.weather.WeatherPolicy;

public final class FeaturePolicyTest {
  private static final String PHOTO_ID =
      "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

  public static void main(String[] arguments) {
    validatesPhotoIdsAndDeletionSeeding();
    enforcesFavouriteLimitWithoutBlockingRemoval();
    schedulesWeatherRefreshFromExplicitInputs();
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

  private static void schedulesWeatherRefreshFromExplicitInputs() {
    WeatherPolicy.RefreshPlan due = WeatherPolicy.planRefresh(true, false, false,
        1000, 1000, false, false);
    WeatherPolicy.RefreshPlan deferred = WeatherPolicy.planRefresh(true, false, false,
        1001, 1000, false, false);
    WeatherPolicy.RefreshPlan manual = WeatherPolicy.planRefresh(true, false, true,
        1001, 1000, false, false);

    equal(WeatherPolicy.Action.FETCH, due.action());
    equal(WeatherPolicy.Reason.NOT_DUE, deferred.reason());
    equal(WeatherPolicy.Action.FETCH, manual.action());
  }

  private static void equal(Object expected, Object actual) {
    if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + " but got " + actual);
  }
}
