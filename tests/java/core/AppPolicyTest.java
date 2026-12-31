package com.amoah.homehq.core;

public final class AppPolicyTest {
  public static void main(String[] arguments) {
    acceptsOnlyWebSchemes();
    recognizesTheCanonicalBundledOrigin();
    redactsCredentialsAndRequestDataFromLogs();
    filtersOnlyTheHomeHQNavigationService();
    plansNavigationServiceRecovery();
    classifiesCaptivePortalResponses();
    returnsToDashboardWhenPortalBecomesOnline();
    classifiesWebViewNavigationAndFailures();
  }

  private static void acceptsOnlyWebSchemes() {
    equal(true, DashboardUrlPolicy.isWebUrl("https://example.test/dashboard").value);
    equal(false, DashboardUrlPolicy.isWebUrl("file:///private/index.html").value);
  }

  private static void recognizesTheCanonicalBundledOrigin() {
    equal(true, DashboardUrlPolicy.isBundledUrl("http://127.0.0.1:8765/app", "127.0.0.1:8765").value);
    equal(false, DashboardUrlPolicy.isBundledUrl("http://127.0.0.1:9000/app", "127.0.0.1:8765").value);
  }

  private static void redactsCredentialsAndRequestDataFromLogs() {
    String safe = DashboardUrlPolicy.safeLogValue(
        "https://user:secret@example.test/path?token=private#fragment").value;

    equal("https://example.test/path (query, fragment or user info not logged)", safe);
  }

  private static void filtersOnlyTheHomeHQNavigationService() {
    String services = "vendor/.Accessibility:com.amoah.homehq/.NavigationService:other/.Reader";

    equal(true, NavigationPolicy.containsService(services, "com.amoah.homehq",
        "com.amoah.homehq.NavigationService"));
    equal("vendor/.Accessibility:other/.Reader", NavigationPolicy.withoutService(services,
        "com.amoah.homehq", "com.amoah.homehq.NavigationService"));
    equal("vendor/.Accessibility:other/.Reader:com.amoah.homehq/com.amoah.homehq.NavigationService",
        NavigationPolicy.withService("vendor/.Accessibility:com.amoah.homehq/.NavigationService:other/.Reader",
            "com.amoah.homehq", "com.amoah.homehq.NavigationService"));
  }

  private static void plansNavigationServiceRecovery() {
    equal(NavigationPolicy.Rebind.LIST_SERVICE,
        NavigationPolicy.planRebind(false, false, false));
    equal(NavigationPolicy.Rebind.ENABLE_ACCESSIBILITY,
        NavigationPolicy.planRebind(true, false, false));
    equal(NavigationPolicy.Rebind.REBIND_LISTED_SERVICE,
        NavigationPolicy.planRebind(true, true, false));
    equal(NavigationPolicy.Rebind.NONE,
        NavigationPolicy.planRebind(true, true, true));
  }

  private static void classifiesCaptivePortalResponses() {
    equal(PortalPolicy.Probe.ONLINE, PortalPolicy.classifyResponse(204, -1));
    equal(PortalPolicy.Probe.ONLINE, PortalPolicy.classifyResponse(200, 0));
    equal(PortalPolicy.Probe.PORTAL, PortalPolicy.classifyResponse(302, -1));
    equal(PortalPolicy.Probe.FAILED, PortalPolicy.classifyResponse(503, -1));
  }

  private static void returnsToDashboardWhenPortalBecomesOnline() {
    PortalPolicy.Plan plan = PortalPolicy.plan(true, true, true, false, false, false,
        PortalPolicy.Probe.ONLINE, 1000, 10_000);

    equal(PortalPolicy.Action.RETURN_TO_DASHBOARD, plan.action());
  }

  private static void classifiesWebViewNavigationAndFailures() {
    equal(WebViewPolicy.Navigation.OPEN_CALENDAR_SOURCE, WebViewPolicy.classifyNavigation(
        "homehq://calendar-source", true, true, true));
    equal(WebViewPolicy.Navigation.BLOCK, WebViewPolicy.classifyNavigation(
        "homehq://settings", true, false, true));
    equal(WebViewPolicy.Navigation.PASS_THROUGH, WebViewPolicy.classifyNavigation(
        "https://example.test", true, true, true));
    equal(true, WebViewPolicy.isMainFrameServerFailure(true, 503));
    equal(false, WebViewPolicy.isMainFrameServerFailure(false, 503));
    equal(true, WebViewPolicy.isCurrentPage("https://frame.test/", "https://frame.test/"));
    equal(false, WebViewPolicy.isCurrentPage("https://frame.test/new", "https://frame.test/old"));
    equal(false, WebViewPolicy.isCurrentPage("https://frame.test/", "https://frame.test/image.png"));
    equal(true, WebViewPolicy.isSubresourceCertificateFailure(
        "https://frame.test/", "https://frame.test/image.png"));
    equal(true, WebViewPolicy.shouldHideOffline(false, false));
    equal(false, WebViewPolicy.shouldHideOffline(true, false));
    equal(true, WebViewPolicy.shouldShowOffline(false, true));
    equal(false, WebViewPolicy.shouldShowOffline(false, false));
    equal(true, WebViewPolicy.shouldRequestHomeAfterReturn(true, true));
    equal(false, WebViewPolicy.shouldRequestHomeAfterReturn(false, true));
    equal(false, WebViewPolicy.shouldRequestHomeAfterReturn(true, false));
    PortalPolicy.Plan timeout = PortalPolicy.plan(true, true, true, false, false, false,
        PortalPolicy.Probe.FAILED, 10_000, 10_000);
    equal(PortalPolicy.Action.RETURN_TO_DASHBOARD, timeout.action());
    equal(true, timeout.dismissPortal());
  }

  private static void equal(Object expected, Object actual) {
    if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + " but got " + actual);
  }
}
