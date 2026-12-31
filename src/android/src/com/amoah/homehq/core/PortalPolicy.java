package com.amoah.homehq.core;

public final class PortalPolicy {
  public enum Probe { ONLINE, PORTAL, FAILED }
  public enum Action { NONE, OPEN_PORTAL, UPDATE_SIGN_IN, RETURN_TO_DASHBOARD, RELOAD_PORTAL, CHECK_AGAIN }

  public static final class Plan {
    public final Action action;
    public final boolean portalFound;
    public final boolean dismissPortal;

    private Plan(Action action, boolean portalFound, boolean dismissPortal) {
      this.action = action;
      this.portalFound = portalFound;
      this.dismissPortal = dismissPortal;
    }
  }

  private PortalPolicy() { }

  public static Probe classifyResponse(int statusCode, long contentLength) {
    if (statusCode == 204 || (statusCode == 200 && contentLength == 0)) return Probe.ONLINE;
    if (statusCode >= 200 && statusCode < 400) return Probe.PORTAL;
    return Probe.FAILED;
  }

  public static Plan plan(boolean resumed, boolean portalMode, boolean wifiConnected,
      boolean portalDismissed, boolean portalFailed, boolean offlineVisible,
      Probe probe, long elapsedInPortalMs, long giveUpAfterMs) {
    if (!resumed) return new Plan(Action.NONE, false, false);
    if (portalMode) {
      if (probe == Probe.ONLINE || !wifiConnected) {
        return new Plan(Action.RETURN_TO_DASHBOARD, false, false);
      }
      if (elapsedInPortalMs >= giveUpAfterMs) {
        return new Plan(Action.RETURN_TO_DASHBOARD, false, true);
      }
      if (portalFailed && probe == Probe.PORTAL) return new Plan(Action.RELOAD_PORTAL, true, false);
      return new Plan(Action.CHECK_AGAIN, true, false);
    }
    if (probe != Probe.PORTAL) return new Plan(Action.NONE, false, false);
    if (!offlineVisible) return new Plan(Action.NONE, true, false);
    return new Plan(portalDismissed ? Action.UPDATE_SIGN_IN : Action.OPEN_PORTAL, true, false);
  }
}
