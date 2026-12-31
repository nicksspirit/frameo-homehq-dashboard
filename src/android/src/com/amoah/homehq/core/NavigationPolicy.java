package com.amoah.homehq.core;

public final class NavigationPolicy {
  public enum Rebind {
    NONE,
    LIST_SERVICE,
    ENABLE_ACCESSIBILITY,
    REBIND_LISTED_SERVICE
  }

  private NavigationPolicy() { }

  public static Rebind planRebind(boolean listed, boolean accessibilityEnabled, boolean connected) {
    if (!listed) return Rebind.LIST_SERVICE;
    if (!accessibilityEnabled) return Rebind.ENABLE_ACCESSIBILITY;
    if (!connected) return Rebind.REBIND_LISTED_SERVICE;
    return Rebind.NONE;
  }

  public static boolean containsService(String entries, String packageName, String className) {
    String fullName = packageName + "/" + className;
    String shortName = packageName + "/." + className.substring(className.lastIndexOf('.') + 1);
    if (entries == null) return false;
    for (String entry : entries.split(":")) {
      if (fullName.equals(entry) || shortName.equals(entry)) return true;
    }
    return false;
  }

  public static String withoutService(String entries, String packageName, String className) {
    if (entries == null) return "";
    String fullName = packageName + "/" + className;
    String shortName = packageName + "/." + className.substring(className.lastIndexOf('.') + 1);
    StringBuilder remaining = new StringBuilder();
    for (String entry : entries.split(":")) {
      if (entry.isEmpty() || fullName.equals(entry) || shortName.equals(entry)) continue;
      if (remaining.length() > 0) remaining.append(':');
      remaining.append(entry);
    }
    return remaining.toString();
  }

  public static String withService(String entries, String packageName, String className) {
    String others = withoutService(entries, packageName, className);
    String service = packageName + "/" + className;
    return others.isEmpty() ? service : others + ":" + service;
  }
}
