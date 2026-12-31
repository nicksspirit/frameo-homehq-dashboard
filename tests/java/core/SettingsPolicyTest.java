package com.amoah.homehq.settings;

import com.amoah.homehq.core.Result;

public final class SettingsPolicyTest {
  public static void main(String[] arguments) {
    recognizesSupportedActions();
    acceptsBrightnessWithinRange();
    rejectsInvalidBrightness();
    rejectsUnknownAction();
  }

  private static void recognizesSupportedActions() {
    equal(SettingsPolicy.Action.CALENDAR, SettingsPolicy.plan("calendar", null).value.action());
    equal(SettingsPolicy.Action.RELOAD, SettingsPolicy.plan("reload", null).value.action());
    equal(SettingsPolicy.Action.TIME, SettingsPolicy.plan("time", null).value.action());
    equal(SettingsPolicy.Action.WIFI, SettingsPolicy.plan("wifi", null).value.action());
    equal(SettingsPolicy.Action.ANDROID, SettingsPolicy.plan("android", null).value.action());
    equal(SettingsPolicy.Action.LAUNCHER, SettingsPolicy.plan("launcher", null).value.action());
  }

  private static void acceptsBrightnessWithinRange() {
    Result<SettingsPolicy.Plan, SettingsPolicy.Error> zero = SettingsPolicy.plan("brightness", "0");
    Result<SettingsPolicy.Plan, SettingsPolicy.Error> full = SettingsPolicy.plan("brightness", "100");

    equal(0, zero.value.brightness());
    equal(100, full.value.brightness());
  }

  private static void rejectsInvalidBrightness() {
    Result<SettingsPolicy.Plan, SettingsPolicy.Error> result = SettingsPolicy.plan("brightness", "101");

    equal(SettingsPolicy.Error.INVALID_BRIGHTNESS, result.error);
  }

  private static void rejectsUnknownAction() {
    Result<SettingsPolicy.Plan, SettingsPolicy.Error> result = SettingsPolicy.plan("unknown", null);

    equal(SettingsPolicy.Error.UNKNOWN_ACTION, result.error);
  }

  private static void equal(Object expected, Object actual) {
    if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + " but got " + actual);
  }
}
