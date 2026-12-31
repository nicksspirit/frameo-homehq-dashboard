package com.amoah.homehq.core;

public final class WebViewPolicy {
  public enum Navigation { PASS_THROUGH, OPEN_CALENDAR_SOURCE, OPEN_CONTROLS, BLOCK }

  private WebViewPolicy() { }

  public static Navigation classifyNavigation(String url, boolean mainFrame, boolean hasGesture,
      boolean bundledPage) {
    if (!"homehq://calendar-source".equals(url) && !"homehq://settings".equals(url)) {
      return Navigation.PASS_THROUGH;
    }
    if (!mainFrame || !hasGesture || !bundledPage) return Navigation.BLOCK;
    return "homehq://calendar-source".equals(url)
        ? Navigation.OPEN_CALENDAR_SOURCE : Navigation.OPEN_CONTROLS;
  }

  public static boolean isMainFrameServerFailure(boolean mainFrame, int statusCode) {
    return mainFrame && statusCode >= 500 && statusCode < 600;
  }

  public static boolean isCurrentPage(String activeUrl, String callbackUrl) {
    return activeUrl != null && activeUrl.equals(callbackUrl);
  }

  public static boolean isSubresourceCertificateFailure(String mainUrl, String failingUrl) {
    return mainUrl != null && !mainUrl.equals(failingUrl);
  }

  public static boolean shouldHideOffline(boolean pageFailed, boolean retryPending) {
    return !pageFailed && !retryPending;
  }

  public static boolean shouldShowOffline(boolean pageFailed, boolean retryPending) {
    return pageFailed || retryPending;
  }

  public static boolean shouldRequestHomeAfterReturn(boolean returnPending, boolean bundledPage) {
    return returnPending && bundledPage;
  }
}
