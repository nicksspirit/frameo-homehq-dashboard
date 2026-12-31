package com.amoah.homehq.core;

public final class NavigationPolicy {
  private NavigationPolicy() { }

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
}
