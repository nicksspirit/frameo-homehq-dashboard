package com.amoah.homehq.settings;

import com.amoah.homehq.core.Result;

public final class SettingsPolicy {
  public enum Action { CALENDAR, BRIGHTNESS, RELOAD, TIME, WIFI, ANDROID, LAUNCHER }
  public enum Error { UNAVAILABLE, INVALID_BRIGHTNESS, UNKNOWN_ACTION }

  public static final class Plan {
    public final Action action;
    public final int brightness;

    private Plan(Action action, int brightness) {
      this.action = action;
      this.brightness = brightness;
    }
  }

  private SettingsPolicy() { }

  public static Result<Plan, Error> plan(String action, String level) {
    if (action == null) return Result.err(Error.UNAVAILABLE);
    Action selected;
    switch (action) {
      case "calendar": selected = Action.CALENDAR; break;
      case "brightness":
        if (level == null || !level.matches("[0-9]{1,3}")) return Result.err(Error.INVALID_BRIGHTNESS);
        int brightness = Integer.parseInt(level);
        if (brightness > 100) return Result.err(Error.INVALID_BRIGHTNESS);
        return Result.ok(new Plan(Action.BRIGHTNESS, brightness));
      case "reload": selected = Action.RELOAD; break;
      case "time": selected = Action.TIME; break;
      case "wifi": selected = Action.WIFI; break;
      case "android": selected = Action.ANDROID; break;
      case "launcher": selected = Action.LAUNCHER; break;
      default: return Result.err(Error.UNKNOWN_ACTION);
    }
    return Result.ok(new Plan(selected, 0));
  }
}
