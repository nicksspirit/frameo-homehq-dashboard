package com.amoah.homehq.test;

import android.test.ActivityInstrumentationTestCase2;
import android.test.InstrumentationTestRunner;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.view.inputmethod.InputMethodManager;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.webkit.WebView;
import android.view.View;
import android.view.ViewGroup;

import com.amoah.homehq.MainActivity;

import org.json.JSONObject;
import org.json.JSONTokener;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

public final class FrameoAuthenticatedWebViewTest
    extends ActivityInstrumentationTestCase2<MainActivity> {
  private static final long PAGE_TIMEOUT_MS = 30000;
  private static final long SCRIPT_TIMEOUT_MS = 30000;
  private static final String MAIN_URL = "http://127.0.0.1:8765/";
  private static final String DAY_ONLY_SCHEDULE =
      "{\"delay\":2,\"unit\":\"minutes\",\"ambient\":\"23:59\",\"night\":\"00:00\"}";

  public FrameoAuthenticatedWebViewTest() {
    super(MainActivity.class);
  }

  public void testAuthenticatedRoutesAndKeyedPhotosInsideBundledWebView() throws Exception {
    android.os.Bundle arguments = ((InstrumentationTestRunner) getInstrumentation()).getArguments();
    String expectedSchemaSha = arguments.getString("schema-sha256");
    String phase = arguments.getString("phase", "full");
    assertNotNull("Expected OpenAPI digest was not supplied", expectedSchemaSha);
    assertTrue("Expected OpenAPI digest is invalid", expectedSchemaSha.matches("[0-9a-f]{64}"));

    MainActivity activity = getActivity();
    WebView web = awaitBundledWebView(activity);
    if (!"shopping-only".equals(phase)) {
      runAsyncScript(web, verificationScript(expectedSchemaSha));
      long deadline = android.os.SystemClock.elapsedRealtime() + SCRIPT_TIMEOUT_MS;
      String report = "";
      while (report.length() == 0 && android.os.SystemClock.elapsedRealtime() < deadline) {
        report = runScript(web, "window.__homehqFrameoVerification||''");
        if (report.length() == 0) Thread.sleep(100);
      }
      assertTrue("WebView verification did not finish before timeout", report.length() > 0);
      JSONObject result;
      try {
        result = new JSONObject(report);
      } catch (org.json.JSONException malformedReport) {
        fail("WebView returned malformed verification data");
        return;
      }

      assertStatus(result, "weather", 200);
      assertStatus(result, "calendar", 200);
      assertStatus(result, "shopping", 200);
      assertStatus(result, "photos", 200);
      assertStatus(result, "brightness", 200);
      android.util.Log.i("HomeHQSettingsVerification",
          "readOnlyBrightness=" + integer(result, "brightnessValue"));
      assertStatus(result, "openapi", 200);
      assertStatus(result, "missingSession", 403);
      assertStatus(result, "wrongSession", 403);
      assertTrue("Photo API returned no image to verify", integer(result, "photoCount") > 0);
      assertImage(result, "display");
      assertImage(result, "thumbnail");
      assertImage(result, "encodedKey");
      assertStatus(result, "doubleEncodedKey", 403);
      assertStatus(result, "wrongImageKey", 403);
      assertStatus(result, "missingImageKey", 403);
      assertStatus(result, "sessionAsImageKey", 403);
      assertTrue("Served OpenAPI does not match the committed artifact", bool(result, "schemaMatches"));
    }
    String session = runScript(web, "window.homeHQCalendarSession||''");
    assertTrue("HomeHQ session was not available for the fixture page", !session.isEmpty());
    verifyIsolatedShoppingFixtureAndBehavior(web, session);
  }

  private void verifyIsolatedShoppingFixtureAndBehavior(WebView web, String session) throws Exception {
    runScript(web, "document.querySelector('#rail [data-go=home]')?.click(); 'ready'");
    waitForPage(web, "!document.querySelector('#view-home').hidden", "HomeHQ Today");
    runAsyncScript(web, shoppingDeviceVerificationScript(session));
    String report = waitForReport(web, "window.__homehqShoppingDeviceResult||''");
    assertTrue("Dedicated Shopping verification did not finish", !report.isEmpty());
    JSONObject result = new JSONObject(report);
    android.util.Log.i("HomeHQShoppingSynthetic", "stage=" + result.optString("stage")
        + ";emptyFixture=" + bool(result, "emptyFixture")
        + ";undo=" + bool(result, "undoPassed")
        + ";hiddenTimer=" + bool(result, "hiddenTimerPassed")
        + ";storeQuickAdds=" + bool(result, "storeQuickAddsPassed")
        + ";fixtureOnly=" + bool(result, "fixtureOnly"));
    assertTrue("Shopping device flow failed at " + result.optString("stage")
        + ": " + result.optString("error"), bool(result, "completed"));
    assertTrue("Shopping test did not start with an empty isolated fixture", bool(result, "emptyFixture"));
    assertTrue("Shopping Undo did not restore the isolated item", bool(result, "undoPassed"));
    assertTrue("Hidden Shopping timer did not pause and resume", bool(result, "hiddenTimerPassed"));
    assertTrue("Usual quick adds did not use or request a Store", bool(result, "storeQuickAddsPassed"));
    assertTrue("Shopping request escaped the in-memory fixture", bool(result, "fixtureOnly"));
    assertTrue("HomeHQ did not remain on Today after Shopping verification",
        Boolean.parseBoolean(runScript(web, "String(!document.querySelector('#view-home').hidden)")));
    assertTrue("Shopping fixture did not restore the page fetch function",
        "function".equals(runScript(web, "typeof window.fetch")));
    assertTrue("Shopping fixture left its result in the page",
        "string".equals(runScript(web, "typeof window.__homehqShoppingDeviceResult")));
    reloadDashboard(web);
  }

  public void testSettingsTouchScrollAndBrightnessSliderRestoreOriginalValue() throws Exception {
    MainActivity activity = launchFreshActivity();
    WebView web = awaitBundledWebView(activity);
    openSettings(web, "Brightness gesture check");
    int originalBrightness = readBrightnessUi(web);
    assertTrue("HomeHQ brightness must be a manual value before the gesture check", originalBrightness > 0);
    android.util.Log.i("HomeHQSettingsVerification", "capturedBrightness=" + originalBrightness);
    try {
      JSONObject dimensions = new JSONObject(runScript(web,
          "JSON.stringify({height:document.querySelector('#view-settings').clientHeight,"
              + "content:document.querySelector('#view-settings').scrollHeight,"
              + "overflow:getComputedStyle(document.querySelector('#view-settings')).overflowY})"));
      assertEquals("Settings must use a vertical scroll container", "auto", dimensions.getString("overflow"));
      assertTrue("Settings must have content that can scroll",
          dimensions.getInt("content") > dimensions.getInt("height"));

      int[] location = new int[2];
      web.getLocationOnScreen(location);
      JSONObject viewport = new JSONObject(runScript(web,
          "JSON.stringify({width:innerWidth,height:innerHeight})"));
      float scaleX = (float) web.getWidth() / viewport.getInt("width");
      float scaleY = (float) web.getHeight() / viewport.getInt("height");
      float x = location[0] + web.getWidth() - 20;
      swipe(web, x, location[1] + web.getHeight() * .82f, x, location[1] + web.getHeight() * .28f);
      waitForPage(web, "document.querySelector('#view-settings').scrollTop > 40", "Settings scrolled down");
      swipe(web, x, location[1] + web.getHeight() * .28f, x, location[1] + web.getHeight() * .82f);
      waitForPage(web, "document.querySelector('#view-settings').scrollTop === 0", "Settings scrolled up");

      JSONObject slider = new JSONObject(runScript(web,
          "JSON.stringify((()=>{const input=document.querySelector('[data-testid=brightness-slider]');"
              + "const rect=input.getBoundingClientRect();return {x:rect.x,y:rect.y+rect.height/2,width:rect.width,"
              + "value:Number(input.value),enabled:!input.disabled};})())"));
      assertTrue("Brightness slider must be enabled", slider.getBoolean("enabled"));
      int sliderValue = slider.getInt("value");
      int targetBrightness = sliderValue > 60 ? 30 : 80;
      float startX = location[0] + (float) slider.getDouble("x") * scaleX
          + (float) slider.getDouble("width") * scaleX * ((sliderValue - 5f) / 95f);
      float targetX = location[0] + (float) slider.getDouble("x") * scaleX
          + (float) slider.getDouble("width") * scaleX * ((targetBrightness - 5f) / 95f);
      float sliderY = location[1] + (float) slider.getDouble("y") * scaleY;
      swipe(web, startX, sliderY, targetX, sliderY);
      int changedBrightness = waitForBrightnessUiChange(web, originalBrightness);
      android.util.Log.i("HomeHQSettingsVerification", "gestureBrightness=" + changedBrightness);
    } finally {
      try {
        restoreBrightness(web, originalBrightness);
        waitForBrightnessUi(web, originalBrightness);
        android.util.Log.i("HomeHQSettingsVerification", "restoredBrightness=" + originalBrightness);
      } finally {
        runScript(web, "document.querySelector('#rail [data-go=home]')?.click(); 'returned'");
      }
    }
  }

  public void testAmbientWakeWaitsForFullIdleDelay() throws Exception {
    MainActivity activity = launchFreshActivity();
    WebView web = awaitBundledWebView(activity);
    String originalSchedule = readSchedule(web);
    String stage = "set-short-ambient-schedule";
    try {
      setTemporaryAmbientWakeSchedule(web);
      waitForPage(web, "document.querySelector('#ambient')", "Ambient at the original idle deadline");

      stage = "wake-to-today";
      tapElementCenter(web, "#ambient");
      waitForPage(web, "document.querySelector('#stage').dataset.mode === 'day' "
          + "&& !document.querySelector('#view-home').hidden", "Today after the Ambient wake tap");
      Thread.sleep(2500);
      assertEquals("Ambient re-entered before a full idle period elapsed", "day",
          runScript(web, "document.querySelector('#stage').dataset.mode"));

      stage = "full-idle-period";
      waitForPage(web, "document.querySelector('#ambient')", "Ambient after a full new idle period");
      android.util.Log.i("HomeHQAmbientWake", "complete=true;idleReset=true;fullDelay=true");
    } finally {
      android.util.Log.i("HomeHQAmbientWake", "stage=" + stage + ";cleanup=start");
      showTodayAndRestoreSchedule(web, originalSchedule);
      android.util.Log.i("HomeHQAmbientWake", "stage=" + stage + ";cleanup=complete");
    }
  }

  public void testRemainingFrameoScenarios() throws Exception {
    MainActivity activity = launchFreshActivity();
    WebView web = awaitBundledWebView(activity);
    String originalSchedule = readSchedule(web);
    String stage = "scheduled-night";
    try {
      setTemporaryNightSchedule(web);
      waitForPage(web, "document.querySelector('#night')", "scheduled Night display");
      tapElementCenter(web, "#night");
      waitForPage(web, "document.querySelector('#stage').dataset.mode === 'nightdash'",
          "Night dashboard after a physical wake tap");
      Thread.sleep(21000);
      waitForPage(web, "document.querySelector('#night')", "Night display after the 20 second dashboard timeout");
      stage = "clock-gestures";
      longPressElement(web, "#railClock", 900);
      waitForPage(web, "document.querySelector('#stage').dataset.mode === 'nightdash'",
          "Night dashboard after the rail clock long press");
      longPressElement(web, "#railClock", 900);
      waitForPage(web, "document.querySelector('#stage').dataset.mode === 'day'",
          "Day mode after the second rail clock long press");
      doubleTapElement(web, "#view-home [data-testid=today-clock]");
      waitForPage(web, "document.querySelector('#ambient')", "Ambient display after the Today clock double tap");
      tapElementCenter(web, "#ambient");
      waitForPage(web, "document.querySelector('#stage').dataset.mode === 'day' "
          + "&& !document.querySelector('#view-home').hidden", "Today after the Ambient wake tap");

      stage = "extended-navigation";
      for (int cycle = 0; cycle < 3; cycle++) {
        for (String page : new String[] {"calendar", "tasks", "shopping", "photos", "settings", "home"}) {
          runScript(web, "document.querySelector('#rail [data-go=" + page + "]')?.click(); 'selected'");
          waitForPage(web, "!document.querySelector('#view-" + page + "').hidden",
              page + " during extended navigation cycle " + (cycle + 1));
        }
      }

      stage = "background-resume";
      MainActivity backgroundActivity = activity;
      getInstrumentation().runOnMainSync(() -> backgroundActivity.moveTaskToBack(true));
      Thread.sleep(1500);
      assertFalse("HomeHQ remained foreground during the background check", backgroundActivity.hasWindowFocus());
      activity = resumeActivity();
      web = awaitBundledWebView(activity);
      waitForPage(web, "!document.querySelector('#view-home').hidden", "Today after background resume");

      stage = "launcher-exit";
      runScript(web, "document.querySelector('#rail [data-go=settings]')?.click(); 'settings'");
      waitForPage(web, "!document.querySelector('#view-settings').hidden", "Settings before launcher exit");
      runScript(web, "[...document.querySelectorAll('#view-settings button')]"
          + ".find(button => button.textContent.includes('Open frame launcher'))?.click(); 'launcher'");
      waitForExternalApp(activity, 10000);
      activity = resumeActivity();
      web = awaitBundledWebView(activity);
      waitForPage(web, "!document.querySelector('#view-home').hidden", "Today after launcher return");

      stage = "reload";
      reloadDashboard(web);

      stage = "physical-layout";
      assertPhysicalPageLayout(web);

      stage = "keyboard-layout";
      assertKeyboardSafeShoppingForm(activity, web);
      runScript(web, "document.querySelector('#rail [data-go=home]')?.click(); 'today'");
      waitForPage(web, "!document.querySelector('#view-home').hidden", "Today after the scenario suite");
      assertEquals("Device scenario changed the saved display schedule", originalSchedule, readSchedule(web));
      android.util.Log.i("HomeHQFinalScenarios", "complete=true;lastStage=complete");
    } finally {
      android.util.Log.i("HomeHQFinalScenarios", "stage=" + stage + ";cleanup=start");
      showTodayAndRestoreSchedule(web, originalSchedule);
      android.util.Log.i("HomeHQFinalScenarios", "stage=" + stage + ";cleanup=complete");
    }
  }

  private String readSchedule(WebView web) throws Exception {
    return runScript(web, "localStorage.getItem('homehq-display-schedule')||''");
  }

  private void setTemporaryNightSchedule(WebView web) throws Exception {
    String oldTimeOrigin = runScript(web, "String(performance.timeOrigin)");
    runScript(web, "JSON.stringify((()=>{"
        + "const now=new Date();const current=now.getHours()*60+now.getMinutes();"
        + "const ambient=(current+20)%1440;const night=(current+10)%1440;"
        + "const format=value=>String(Math.floor(value/60)).padStart(2,'0')"
        + "+':'+String(value%60).padStart(2,'0');"
        + "const schedule={delay:1,unit:'seconds',ambient:format(ambient),night:format(night)};"
        + "localStorage.setItem('homehq-display-schedule',JSON.stringify(schedule));"
        + "location.replace('" + MAIN_URL + "');return schedule;})())");
    waitForDashboardPage(web, oldTimeOrigin);
  }

  private void setTemporaryAmbientWakeSchedule(WebView web) throws Exception {
    String oldTimeOrigin = runScript(web, "String(performance.timeOrigin)");
    runScript(web, "JSON.stringify((()=>{"
        + "const now=new Date();const current=now.getHours()*60+now.getMinutes();"
        + "const ambient=(current+1430)%1440;const night=(current+10)%1440;"
        + "const format=value=>String(Math.floor(value/60)).padStart(2,'0')"
        + "+':'+String(value%60).padStart(2,'0');"
        + "const schedule={delay:4,unit:'seconds',ambient:format(ambient),night:format(night)};"
        + "localStorage.setItem('homehq-display-schedule',JSON.stringify(schedule));"
        + "location.replace('" + MAIN_URL + "');return schedule;})())");
    waitForDashboardPage(web, oldTimeOrigin);
  }

  private void restoreSchedule(WebView web, String originalSchedule) throws Exception {
    String oldTimeOrigin = runScript(web, "String(performance.timeOrigin)");
    storeSchedule(web, originalSchedule);
    runScript(web, "location.replace('" + MAIN_URL + "'); 'restoring'");
    waitForDashboardPage(web, oldTimeOrigin);
  }

  private void storeSchedule(WebView web, String schedule) throws Exception {
    runScript(web, "((" + JSONObject.quote(schedule) + ")===''"
        + "?localStorage.removeItem('homehq-display-schedule')"
        + ":localStorage.setItem('homehq-display-schedule'," + JSONObject.quote(schedule) + ")); 'stored'");
  }

  private void showTodayAndRestoreSchedule(WebView web, String originalSchedule) throws Exception {
    restoreSchedule(web, DAY_ONLY_SCHEDULE);
    runScript(web, "document.querySelector('#rail [data-go=home]')?.click(); 'today'");
    waitForPage(web, "document.querySelector('#stage').dataset.mode === 'day' "
        + "&& !document.querySelector('#view-home').hidden", "Today after cleanup");
    assertEquals("Cleanup did not leave HomeHQ in Day mode", "day",
        runScript(web, "document.querySelector('#stage').dataset.mode"));
    storeSchedule(web, originalSchedule);
    assertEquals("Cleanup did not restore the exact display schedule", originalSchedule, readSchedule(web));
  }

  private void waitForDashboardPage(WebView web, String oldTimeOrigin) throws Exception {
    waitForPage(web, "performance.timeOrigin > " + oldTimeOrigin + " "
        + "&& location.origin === 'http://127.0.0.1:8765' "
        + "&& document.readyState === 'complete' "
        + "&& typeof window.homeHQCalendarSession === 'string' "
        + "&& window.homeHQCalendarSession.length > 0 "
        + "&& document.querySelector('#stage') "
        + "&& document.querySelector('#view-home') "
        + "&& !document.querySelector('#view-home').hidden",
        "authenticated Today dashboard");
  }

  private void assertPhysicalPageLayout(WebView web) throws Exception {
    for (String page : new String[] {"home", "calendar", "tasks", "shopping", "photos", "settings"}) {
      runScript(web, "document.querySelector('#rail [data-go=" + page + "]')?.click(); 'selected'");
      waitForPage(web, "!document.querySelector('#view-" + page + "').hidden", page + " physical layout");
      JSONObject metrics = new JSONObject(runScript(web,
          "JSON.stringify((()=>{const view=document.querySelector('#view-" + page + "');"
              + "return {innerWidth,innerHeight,clientWidth:view.clientWidth,scrollWidth:view.scrollWidth,"
              + "bodyScrollWidth:document.documentElement.scrollWidth,railRight:document.querySelector('#rail').getBoundingClientRect().right,"
              + "contentLeft:view.getBoundingClientRect().left};})())"));
      assertTrue(page + " must keep the physical viewport width", metrics.getInt("innerWidth") >= 1200);
      assertTrue(page + " has horizontal page overflow", metrics.getInt("scrollWidth") <= metrics.getInt("clientWidth") + 1);
      assertTrue(page + " causes horizontal document overflow", metrics.getInt("bodyScrollWidth") <= metrics.getInt("innerWidth") + 1);
      assertTrue(page + " content overlaps the navigation rail",
          metrics.getDouble("contentLeft") >= metrics.getDouble("railRight") - 1);
    }
  }

  private void assertKeyboardSafeShoppingForm(MainActivity activity, WebView web) throws Exception {
    runScript(web, "document.querySelector('#rail [data-go=shopping]')?.click(); 'shopping'");
    waitForPage(web, "!document.querySelector('#view-shopping').hidden", "Shopping before keyboard check");
    tapElementCenter(web, "#shopping-entry");
    waitForPage(web, "window.visualViewport && window.visualViewport.height < window.innerHeight - 80",
        "the Android keyboard reducing the visual viewport");
    JSONObject metrics = new JSONObject(runScript(web,
        "JSON.stringify((()=>{const input=document.querySelector('#shopping-entry');"
            + "const button=document.querySelector('#view-shopping form button[type=submit]');"
            + "const inputRect=input.getBoundingClientRect();const buttonRect=button.getBoundingClientRect();"
            + "return {viewportTop:visualViewport.offsetTop,viewportBottom:visualViewport.offsetTop+visualViewport.height,"
            + "inputTop:inputRect.top,inputBottom:inputRect.bottom,buttonTop:buttonRect.top,buttonBottom:buttonRect.bottom,"
            + "inputHeight:inputRect.height,buttonHeight:buttonRect.height,focused:document.activeElement===input};})())"));
    assertTrue("Shopping input did not receive physical focus", metrics.getBoolean("focused"));
    assertTrue("Shopping input is hidden above the keyboard",
        metrics.getDouble("inputTop") >= metrics.getDouble("viewportTop")
            && metrics.getDouble("inputBottom") <= metrics.getDouble("viewportBottom"));
    assertTrue("Shopping add action is hidden above the keyboard",
        metrics.getDouble("buttonTop") >= metrics.getDouble("viewportTop")
            && metrics.getDouble("buttonBottom") <= metrics.getDouble("viewportBottom"));
    assertTrue("Shopping input lost its touch target", metrics.getDouble("inputHeight") >= 44);
    assertTrue("Shopping add action lost its touch target", metrics.getDouble("buttonHeight") >= 44);
    InputMethodManager keyboard = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
    getInstrumentation().runOnMainSync(() -> keyboard.hideSoftInputFromWindow(web.getWindowToken(), 0));
    waitForPage(web, "visualViewport.height >= innerHeight - 1", "the keyboard to close");
  }

  private MainActivity resumeActivity() throws Exception {
    Intent intent = new Intent(getInstrumentation().getTargetContext(), MainActivity.class);
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
    return (MainActivity) getInstrumentation().startActivitySync(intent);
  }

  private void waitForExternalApp(MainActivity activity, long timeoutMs) throws Exception {
    UiAutomation automation = getInstrumentation().getUiAutomation();
    long deadline = SystemClock.elapsedRealtime() + timeoutMs;
    String packageName = activity.getPackageName();
    while (SystemClock.elapsedRealtime() < deadline) {
      android.view.accessibility.AccessibilityNodeInfo root = automation.getRootInActiveWindow();
      String active = root == null ? "" : root.getPackageName().toString();
      if (!active.isEmpty() && !packageName.equals(active)) return;
      Thread.sleep(100);
    }
    fail("Frameo launcher did not open from the production Settings action");
  }

  private void longPressElement(WebView web, String selector, long durationMs) throws Exception {
    float[] point = elementCenter(web, selector);
    long downTime = SystemClock.uptimeMillis();
    sendPointer(downTime, downTime, MotionEvent.ACTION_DOWN, point[0], point[1]);
    Thread.sleep(durationMs);
    sendPointer(downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, point[0], point[1]);
  }

  private void doubleTapElement(WebView web, String selector) throws Exception {
    float[] point = elementCenter(web, selector);
    for (int tap = 0; tap < 2; tap++) {
      long downTime = SystemClock.uptimeMillis();
      sendPointer(downTime, downTime, MotionEvent.ACTION_DOWN, point[0], point[1]);
      sendPointer(downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, point[0], point[1]);
      Thread.sleep(90);
    }
  }

  private void tapElementCenter(WebView web, String selector) throws Exception {
    float[] point = elementCenter(web, selector);
    long downTime = SystemClock.uptimeMillis();
    sendPointer(downTime, downTime, MotionEvent.ACTION_DOWN, point[0], point[1]);
    sendPointer(downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, point[0], point[1]);
  }

  private float[] elementCenter(WebView web, String selector) throws Exception {
    JSONObject rect = new JSONObject(runScript(web, "JSON.stringify((()=>{"
        + "const node=document.querySelector(" + JSONObject.quote(selector) + ");"
        + "if(!node)return null;const value=node.getBoundingClientRect();"
        + "return {x:value.x+value.width/2,y:value.y+value.height/2};})())"));
    int[] location = new int[2];
    web.getLocationOnScreen(location);
    JSONObject viewport = new JSONObject(runScript(web,
        "JSON.stringify({width:innerWidth,height:innerHeight})"));
    float scaleX = (float) web.getWidth() / viewport.getInt("width");
    float scaleY = (float) web.getHeight() / viewport.getInt("height");
    return new float[] {
        location[0] + (float) rect.getDouble("x") * scaleX,
        location[1] + (float) rect.getDouble("y") * scaleY,
    };
  }

  private MainActivity launchFreshActivity() throws Exception {
    MainActivity current = getActivity();
    getInstrumentation().runOnMainSync(current::finish);
    long deadline = SystemClock.elapsedRealtime() + PAGE_TIMEOUT_MS;
    while (!current.isDestroyed() && SystemClock.elapsedRealtime() < deadline) Thread.sleep(100);
    assertTrue("Previous MainActivity did not finish before the brightness test", current.isDestroyed());
    return (MainActivity) getInstrumentation().startActivitySync(
        new Intent(getInstrumentation().getTargetContext(), MainActivity.class));
  }

  private void reloadDashboard(WebView web) throws Exception {
    String oldTimeOrigin = runScript(web, "String(performance.timeOrigin)");
    runScript(web, "location.replace('" + MAIN_URL + "'); 'reloading'");
    waitForPage(web, "performance.timeOrigin > " + oldTimeOrigin + " "
        + "&& location.href.startsWith('" + MAIN_URL + "') "
        + "&& document.readyState === 'complete' "
        + "&& typeof window.homeHQCalendarSession === 'string' "
        + "&& window.homeHQCalendarSession.length > 0 "
        + "&& document.querySelector('#view-home') "
        + "&& !document.querySelector('#view-home').hidden "
        + "&& typeof window.fetch === 'function'",
        "a clean Today dashboard after Shopping verification");
  }

  private void openSettings(WebView web, String description) throws Exception {
    runScript(web, "document.querySelector('#rail [data-go=settings]').click(); 'opened'");
    waitForPage(web, "!document.querySelector('#view-settings').hidden", description);
    waitForPage(web, "document.querySelector('#homehq-brightness:enabled')", description + ": brightness ready");
  }

  private int readBrightnessUi(WebView web) throws Exception {
    JSONObject state = brightnessUiState(web);
    String output = state.getString("output");
    java.util.regex.Matcher value = java.util.regex.Pattern.compile("^(\\d+)%$").matcher(output);
    assertTrue("Brightness control must show a manual percentage: " + output, value.matches());
    return Integer.parseInt(value.group(1));
  }

  private JSONObject brightnessUiState(WebView web) throws Exception {
    return new JSONObject(runScript(web,
        "JSON.stringify((()=>{const input=document.querySelector('[data-testid=brightness-slider]');"
            + "const field=document.querySelector('[data-testid=brightness-field]');return {"
            + "value:Number(input&&input.value),enabled:!!input&&!input.disabled,"
            + "busy:field&&field.getAttribute('aria-busy')==='true',"
            + "output:document.querySelector('[data-testid=brightness-output]')?.textContent||'',"
            + "error:field?.querySelector('[role=alert]')?.textContent||''};})())"));
  }

  private int waitForBrightnessUiChange(WebView web, int original) throws Exception {
    long deadline = android.os.SystemClock.elapsedRealtime() + SCRIPT_TIMEOUT_MS;
    String lastState = "";
    while (android.os.SystemClock.elapsedRealtime() < deadline) {
      JSONObject state = brightnessUiState(web);
      lastState = state.toString();
      String error = state.optString("error", "");
      if (!error.isEmpty()) throw new AssertionError("Brightness save failed: " + error);
      if (state.optBoolean("enabled") && !state.optBoolean("busy") && state.optInt("value", -1) != original) {
        return state.optInt("value");
      }
      Thread.sleep(100);
    }
    throw new AssertionError("Brightness slider did not persist a changed value: " + lastState);
  }

  private void waitForBrightnessUi(WebView web, int expected) throws Exception {
    long deadline = android.os.SystemClock.elapsedRealtime() + SCRIPT_TIMEOUT_MS;
    String lastState = "";
    while (android.os.SystemClock.elapsedRealtime() < deadline) {
      JSONObject state = brightnessUiState(web);
      lastState = state.toString();
      String error = state.optString("error", "");
      if (!error.isEmpty()) throw new AssertionError("Brightness restore failed: " + error);
      if (state.optBoolean("enabled") && !state.optBoolean("busy")
          && state.optInt("value", -1) == expected
          && (expected + "%").equals(state.optString("output", ""))) {
        return;
      }
      Thread.sleep(100);
    }
    throw new AssertionError("Brightness was not restored to " + expected + ": " + lastState);
  }

  private void restoreBrightness(WebView web, int level) throws Exception {
    if (level == 0) {
      runScript(web, "[...document.querySelectorAll('#view-settings button')]"
          + ".find(button=>button.textContent.includes('Use system brightness'))?.click(); 'restore'");
      return;
    }
    JSONObject slider = new JSONObject(runScript(web,
        "JSON.stringify((()=>{const input=document.querySelector('[data-testid=brightness-slider]');"
            + "const rect=input.getBoundingClientRect();return {x:rect.x,y:rect.y+rect.height/2,width:rect.width,"
            + "value:Number(input.value)};})())"));
    int[] location = new int[2];
    web.getLocationOnScreen(location);
    JSONObject viewport = new JSONObject(runScript(web,
        "JSON.stringify({width:innerWidth,height:innerHeight})"));
    float scaleX = (float) web.getWidth() / viewport.getInt("width");
    float scaleY = (float) web.getHeight() / viewport.getInt("height");
    float sliderX = location[0] + (float) slider.getDouble("x") * scaleX;
    float sliderWidth = (float) slider.getDouble("width") * scaleX;
    float currentX = sliderX + sliderWidth * ((slider.getInt("value") - 5f) / 95f);
    float targetX = sliderX + sliderWidth * ((level - 5f) / 95f);
    float sliderY = location[1] + (float) slider.getDouble("y") * scaleY;
    swipe(web, currentX, sliderY, targetX, sliderY);
    runScript(web, "document.querySelector('[data-testid=brightness-slider]').focus(); 'focused'");
    int displayed = Integer.parseInt(runScript(web,
        "String(document.querySelector('[data-testid=brightness-slider]').value)"));
    for (int attempt = 0; displayed != level && attempt < 100; attempt++) {
      getInstrumentation().sendKeyDownUpSync(displayed < level ? KeyEvent.KEYCODE_DPAD_RIGHT : KeyEvent.KEYCODE_DPAD_LEFT);
      Thread.sleep(30);
      displayed = Integer.parseInt(runScript(web,
          "String(document.querySelector('[data-testid=brightness-slider]').value)"));
    }
    if (displayed != level) throw new AssertionError("Brightness slider UI did not select " + level);
  }

  private void swipe(WebView web, float startX, float startY, float endX, float endY) {
    long downTime = android.os.SystemClock.uptimeMillis();
    sendPointer(downTime, downTime, MotionEvent.ACTION_DOWN, startX, startY);
    for (int step = 1; step <= 8; step++) {
      float progress = step / 8f;
      sendPointer(downTime, android.os.SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE,
          startX + (endX - startX) * progress, startY + (endY - startY) * progress);
    }
    sendPointer(downTime, android.os.SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, endX, endY);
  }

  private void sendPointer(long downTime, long eventTime, int action, float x, float y) {
    MotionEvent event = MotionEvent.obtain(downTime, eventTime, action, x, y, 0);
    try {
      getInstrumentation().sendPointerSync(event);
    } finally {
      event.recycle();
    }
  }

  private static void assertStatus(JSONObject result, String name, int expected) throws Exception {
    assertEquals(name + " returned an unexpected status", expected, integer(result, name));
  }

  private static void assertImage(JSONObject result, String name) throws Exception {
    assertStatus(result, name, 200);
    assertTrue(name + " did not return JPEG bytes", bool(result, name + "Jpeg"));
  }

  private static int integer(JSONObject result, String name) {
    try {
      return result.getInt(name);
    } catch (org.json.JSONException missingStatus) {
      fail(name + " result field was missing or invalid");
      return -1;
    }
  }

  private static boolean bool(JSONObject result, String name) {
    try {
      return result.getBoolean(name);
    } catch (org.json.JSONException missingResult) {
      fail(name + " result field was missing or invalid");
      return false;
    }
  }

  private WebView awaitBundledWebView(MainActivity activity) throws Exception {
    long deadline = android.os.SystemClock.elapsedRealtime() + PAGE_TIMEOUT_MS;
    WebView web = findWebView(activity.getWindow().getDecorView());
    assertNotNull("HomeHQ WebView was not created", web);
    while (android.os.SystemClock.elapsedRealtime() < deadline) {
      String state = runScript(web,
          "JSON.stringify({origin:location.origin,ready:typeof window.homeHQCalendarSession==='string' "
              + "&& window.homeHQCalendarSession.length>0})");
      JSONObject page;
      try {
        page = new JSONObject(state);
      } catch (org.json.JSONException malformedState) {
        fail("Bundled dashboard readiness check returned malformed data");
        return web;
      }
      if ("http://127.0.0.1:8765".equals(page.optString("origin")) && page.optBoolean("ready")) {
        return web;
      }
      Thread.sleep(250);
    }
    fail("Bundled dashboard did not become ready before timeout");
    return web;
  }

  private static WebView findWebView(View view) {
    if (view instanceof WebView) return (WebView) view;
    if (!(view instanceof ViewGroup)) return null;
    ViewGroup group = (ViewGroup) view;
    for (int index = 0; index < group.getChildCount(); index++) {
      WebView found = findWebView(group.getChildAt(index));
      if (found != null) return found;
    }
    return null;
  }

  private static String runScript(WebView web, String script) throws Exception {
    CountDownLatch completed = new CountDownLatch(1);
    AtomicReference<String> value = new AtomicReference<>();
    web.post(() -> web.evaluateJavascript(script, result -> {
      value.set(result);
      completed.countDown();
    }));
    assertTrue("WebView script did not finish before timeout",
        completed.await(SCRIPT_TIMEOUT_MS, TimeUnit.MILLISECONDS));
    Object parsed = new JSONTokener(value.get()).nextValue();
    assertTrue("WebView script returned no result", parsed instanceof String);
    return (String) parsed;
  }

  private static void runAsyncScript(WebView web, String script) throws Exception {
    CountDownLatch evaluated = new CountDownLatch(1);
    web.post(() -> web.evaluateJavascript(script, ignored -> evaluated.countDown()));
    assertTrue("WebView did not start the verification script",
        evaluated.await(SCRIPT_TIMEOUT_MS, TimeUnit.MILLISECONDS));
  }

  private void waitForPage(WebView web, String condition, String description) throws Exception {
    long deadline = android.os.SystemClock.elapsedRealtime() + PAGE_TIMEOUT_MS;
    while (android.os.SystemClock.elapsedRealtime() < deadline) {
      if ("true".equals(runScript(web, "String(!!(" + condition + "))"))) return;
      Thread.sleep(100);
    }
    fail("Verification WebView did not reach " + description);
  }

  private String waitForReport(WebView web, String expression) throws Exception {
    long deadline = android.os.SystemClock.elapsedRealtime() + SCRIPT_TIMEOUT_MS;
    while (android.os.SystemClock.elapsedRealtime() < deadline) {
      String report = runScript(web, expression);
      if (!report.isEmpty()) return report;
      Thread.sleep(100);
    }
    return "";
  }

  private static String shoppingDeviceVerificationScript(String session) {
    return """
        (async function(){
          const origin='http://127.0.0.1:8765';
          const token=__SESSION__;
          const publish=value=>window.__homehqShoppingDeviceResult=JSON.stringify(value);
          const originalFetch=window.fetch;
          const nativeFetch=originalFetch.bind(window);
          const wait=async(check,label,timeout=8000)=>{
            const deadline=Date.now()+timeout;
            while(Date.now()<deadline){if(check())return true;await new Promise(resolve=>setTimeout(resolve,40));}
            throw new Error(label);
          };
          const setInput=(input,value)=>{
            Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set.call(input,value);
            input.dispatchEvent(new Event('input',{bubbles:true}));
          };
          const setSelect=(select,value)=>{
            Object.getOwnPropertyDescriptor(HTMLSelectElement.prototype,'value').set.call(select,value);
            select.dispatchEvent(new Event('change',{bubbles:true}));
          };
          let stage='install-isolated-fixture';
          let emptyFixture=false;
          let hiddenTimerPassed=false;
          let undoPassed=false;
          let storeQuickAddsPassed=false;
          let failure='';
          let failedAt='';
          const fixture={items:[],recyclable:[],stores:[],usuals:[]};
          const calls=[];
          const response=body=>new Response(JSON.stringify(body),{status:200,headers:{'Content-Type':'application/json; charset=utf-8'}});
          const fixtureFetch=(input,init={})=>{
            const requestUrl=new URL(typeof input==='string'?input:input.url,location.href);
            if(requestUrl.origin!==origin||!requestUrl.pathname.startsWith('/api/shopping'))return nativeFetch(input,init);
            const method=(init.method||(input instanceof Request?input.method:'GET')).toUpperCase();
            const path=requestUrl.pathname;
            const params=requestUrl.searchParams;
            calls.push({method,path,search:requestUrl.search});
            if(method==='GET'&&path==='/api/shopping')return Promise.resolve(response(fixture));
            if(method==='POST'&&path==='/api/shopping/items'){
              const item={id:'frameo-verification-item',name:params.get('name'),category:params.get('category'),
                quantity:Number(params.get('quantity')||1),storeId:params.get('storeId')||null};
              fixture.items=[item];
              fixture.recyclable=[];
              return Promise.resolve(response(fixture));
            }
            if(method==='POST'&&path==='/api/shopping/items/check'){
              const [item]=fixture.items.splice(0,1);
              if(item)fixture.recyclable=[{id:item.id,name:item.name,category:item.category}];
              return Promise.resolve(response(fixture));
            }
            if(method==='POST'&&path==='/api/shopping/items/catalog'){
              const [item]=fixture.recyclable.splice(0,1);
              if(item)fixture.items=[{...item,quantity:Number(params.get('quantity')||1),storeId:params.get('storeId')||null}];
              return Promise.resolve(response(fixture));
            }
            return Promise.resolve(new Response('',{status:404}));
          };
          try{
            window.fetch=fixtureFetch;
            window.homeHQCalendarSession=token;
            window.dispatchEvent(new Event('homehq-calendar-ready'));
            await wait(()=>document.querySelector('#rail [data-go="shopping"]')
              &&document.querySelector('#view-home')&&!document.querySelector('#view-home').hidden,'dashboard-shell-not-ready');
            stage='verify-empty-fixture';
            await wait(()=>calls.some(call=>call.method==='GET'&&call.path==='/api/shopping'),
              'isolated-shopping-read-did-not-use-fixture');
            emptyFixture=fixture.items.length===0&&fixture.recyclable.length===0&&fixture.stores.length===0&&fixture.usuals.length===0;
            if(!emptyFixture)throw new Error('fixture-was-not-empty');
            fixture.stores=[{id:'store-freshco',name:'FreshCo'},{id:'store-whole-foods',name:'Whole Foods'}];
            fixture.usuals=[
              {id:'usual-preferred',name:'Fixture preferred',category:'Bakery',preferredStoreId:'store-freshco'},
              {id:'usual-selected',name:'Fixture selected',category:'Produce',preferredStoreId:null},
              {id:'usual-choice',name:'Fixture choice',category:'Pantry',preferredStoreId:null}
            ];
            const shoppingReadsBeforeSeed=calls.filter(call=>call.method==='GET'&&call.path==='/api/shopping').length;
            document.querySelector('#rail [data-go="calendar"]').click();
            await wait(()=>!document.querySelector('#view-calendar').hidden,'calendar-page-did-not-open-for-fixture-refresh');
            document.querySelector('#rail [data-go="home"]').click();
            await wait(()=>calls.filter(call=>call.method==='GET'&&call.path==='/api/shopping').length>shoppingReadsBeforeSeed,
              'seeded-usual-fixture-was-not-loaded');
            document.querySelector('#rail [data-go="shopping"]').click();
            await wait(()=>document.querySelector('#view-shopping')&&!document.querySelector('#view-shopping').hidden,'shopping-page-did-not-open');
            await wait(()=>document.querySelector('#view-shopping').textContent.includes('Your shopping list is clear'),'empty-state-not-visible');
            stage='verify-usual-store-routing';
            const clickUsual=name=>{
              const button=[...document.querySelectorAll('#view-shopping [aria-labelledby="usuals-title"] button')]
                .find(item=>item.textContent.includes(name));
              if(!button)throw new Error('usual-not-visible-'+name);
              button.click();
            };
            clickUsual('Fixture preferred');
            await wait(()=>fixture.items.some(item=>item.name==='Fixture preferred'&&item.storeId==='store-freshco'),
              'preferred-store-was-not-used');
            const wholeFoods=[...document.querySelectorAll('#view-shopping [aria-label="Filter by store"] button')]
              .find(button=>button.textContent.includes('Whole Foods'));
            if(!wholeFoods)throw new Error('selected-store-filter-missing');
            wholeFoods.click();
            await wait(()=>wholeFoods.getAttribute('aria-pressed')==='true','whole-foods-filter-did-not-activate');
            clickUsual('Fixture selected');
            await wait(()=>fixture.items.some(item=>item.name==='Fixture selected'&&item.storeId==='store-whole-foods'),
              'selected-store-was-not-used');
            const allStores=[...document.querySelectorAll('#view-shopping [aria-label="Filter by store"] button')]
              .find(button=>button.textContent.trim().startsWith('All'));
            allStores.click();
            await wait(()=>allStores.getAttribute('aria-pressed')==='true','all-stores-filter-did-not-activate');
            const postsBeforePrompt=calls.filter(call=>call.method==='POST').length;
            clickUsual('Fixture choice');
            await wait(()=>document.querySelector('#usual-quick-add-store'),'store-choice-was-not-requested');
            if(calls.filter(call=>call.method==='POST').length!==postsBeforePrompt)throw new Error('usual-added-without-store-selection');
            setSelect(document.querySelector('#usual-quick-add-store'),'store-freshco');
            const addToStore=[...document.querySelectorAll('#view-shopping button')]
              .find(button=>button.textContent.trim()==='Add to Store');
            await wait(()=>addToStore&&!addToStore.disabled,'store-choice-did-not-enable-add');
            addToStore.click();
            await wait(()=>fixture.items.some(item=>item.name==='Fixture choice'&&item.storeId==='store-freshco'),
              'prompt-selected-store-was-not-used');
            storeQuickAddsPassed=true;
            fixture.items=[];
            fixture.stores=[];
            fixture.usuals=[];
            const input=document.querySelector('#shopping-entry');
            const category=document.querySelector('#view-shopping select[aria-label="Category"]');
            if(!input||!category)throw new Error('shopping-entry-form-missing');
            stage='add-isolated-item';
            setInput(input,'Frameo verification item');
            setSelect(category,'Bakery');
            const addButton=document.querySelector('#view-shopping form button[type="submit"]');
            if(!addButton)throw new Error('shopping-add-button-missing');
            await wait(()=>!addButton.disabled,'shopping-add-button-disabled');
            addButton.click();
            await wait(()=>fixture.items.some(item=>item.id==='frameo-verification-item'),'isolated-item-not-added');
            await wait(()=>document.querySelector('#view-shopping [data-item-id="frameo-verification-item"]'),
              'isolated-item-not-rendered');
            const row=document.querySelector('#view-shopping [data-item-id="frameo-verification-item"]');
            stage='pause-pending-check-off';
            row.querySelector('[data-check]').click();
            document.querySelector('#rail [data-go="calendar"]').click();
            await wait(()=>document.querySelector('#view-calendar')&&!document.querySelector('#view-calendar').hidden,'calendar-page-did-not-open');
            await new Promise(resolve=>setTimeout(resolve,1450));
            hiddenTimerPassed=fixture.items.length===1&&!calls.some(call=>call.method==='POST'&&call.path==='/api/shopping/items/check');
            if(!hiddenTimerPassed)throw new Error('check-off-fired-while-shopping-was-hidden');
            stage='resume-check-off-and-undo';
            document.querySelector('#rail [data-go="shopping"]').click();
            await wait(()=>calls.some(call=>call.method==='POST'&&call.path==='/api/shopping/items/check'),'check-off-did-not-resume',5000);
            await wait(()=>fixture.items.length===0&&fixture.recyclable.length===1,'check-off-did-not-update-fixture');
            await wait(()=>[...document.querySelectorAll('#stage button')]
              .some(button=>button.textContent.trim()==='Undo'),'undo-control-not-visible');
            const undo=[...document.querySelectorAll('#stage button')].find(button=>button.textContent.trim()==='Undo');
            undo.click();
            await wait(()=>fixture.items.length===1&&fixture.recyclable.length===0,'undo-did-not-restore-item');
            undoPassed=calls.some(call=>call.method==='POST'&&call.path==='/api/shopping/items/catalog');
            if(!undoPassed)throw new Error('undo-request-was-not-observed');
          }catch(error){
            failure=String(error&&error.message||error);
            failedAt=stage;
          }
          stage='return-today';
          try{
            document.querySelector('#rail [data-go="home"]')?.click();
            await wait(()=>document.querySelector('#view-home')&&!document.querySelector('#view-home').hidden,'today-page-did-not-return');
          }catch(error){if(!failure)failure=String(error&&error.message||error);}
          const fixtureOnly=calls.every(call=>call.path.startsWith('/api/shopping'));
          if(!fixtureOnly&&!failure)failure='shopping-request-escaped-fixture';
          window.fetch=originalFetch;
          publish({completed:!failure,stage:failedAt||stage,emptyFixture,hiddenTimerPassed,undoPassed,
            storeQuickAddsPassed,fixtureOnly,error:failure});
        })()
        """.replace("__SESSION__", org.json.JSONObject.quote(session));
  }

  private static String verificationScript(String expectedSchemaSha) {
    String expected = JSONObject.quote(expectedSchemaSha);
    return "(async function(){"
        + "const origin='http://127.0.0.1:8765';"
        + "const token=window.homeHQCalendarSession;"
        + "const auth={'X-Home-HQ-Session':token};"
        + "const get=async(path,headers=auth)=>fetch(origin+path,{cache:'no-store',headers});"
        + "const status=async(path,headers=auth)=>(await get(path,headers)).status;"
        + "const weather=await get('/api/weather');"
        + "const calendar=await get('/api/calendar');"
        + "let shoppingStatus=0,shoppingContentType='',shoppingText='',shoppingBody=null,shoppingJson=false,shoppingFetchError='';"
        + "try{const shoppingResponse=await get('/api/shopping');shoppingStatus=shoppingResponse.status;shoppingContentType=shoppingResponse.headers.get('Content-Type')||'';"
        + "shoppingText=await shoppingResponse.text();try{shoppingBody=JSON.parse(shoppingText);shoppingJson=true;}catch(ignored){}}catch(error){shoppingFetchError=error&&error.name||'Error';}"
        + "const photosResponse=await get('/api/photos');"
        + "const brightness=await get('/api/settings/brightness');"
        + "const brightnessBody=await brightness.json();"
        + "const schemaResponse=await get('/openapi.json');"
        + "const schemaBytes=await schemaResponse.arrayBuffer();"
        + "const digest=await crypto.subtle.digest('SHA-256',schemaBytes);"
        + "const schemaSha=Array.from(new Uint8Array(digest)).map(x=>x.toString(16).padStart(2,'0')).join('');"
        + "const photoBody=await photosResponse.json();"
        + "const photo=(photoBody.photos||[])[0];"
        + "const loadImage=async url=>{const response=await fetch(new URL(url,origin),{cache:'no-store'});"
        + "const type=response.headers.get('Content-Type')||'';const bytes=await response.arrayBuffer();"
        + "return {status:response.status,jpeg:type.toLowerCase().startsWith('image/jpeg')&&bytes.byteLength>0};};"
        + "const image=async url=>{const parsed=new URL(url,origin);const key=parsed.searchParams.get('key');"
        + "const path=parsed.pathname;const first=key[0];const escape='%'+first.charCodeAt(0).toString(16).padStart(2,'0');"
        + "const encoded=path+'?key='+escape+key.slice(1);const doubled=path+'?key=%25'+escape.slice(1)+key.slice(1);"
        + "const [raw,encodedKey,doubleEncodedKey,wrongImageKey,missingImageKey,sessionAsImageKey]="
        + "await Promise.all([loadImage(url),loadImage(encoded),status(doubled),status(path+'?key='+key+'x'),"
        + "status(path),status(path+'?key='+encodeURIComponent(token))]);"
        + "return {raw,encodedKey,doubleEncodedKey,wrongImageKey,missingImageKey,sessionAsImageKey};};"
        + "const imageResults=photo?await image(photo.url):{};"
        + "const thumbResults=photo?await loadImage(photo.thumbnailUrl):{status:0,jpeg:false};"
        + "const unauthenticated=await status('/api/weather',{});"
        + "const wrongSession=await status('/api/weather',{'X-Home-HQ-Session':token+'wrong'});"
        + "window.__homehqFrameoVerification=JSON.stringify({weather:weather.status,calendar:calendar.status,shopping:shoppingStatus,"
        + "shoppingContentType,shoppingBodyChars:shoppingText.length,shoppingJson,shoppingKeys:shoppingBody&&typeof shoppingBody==='object'?Object.keys(shoppingBody).join(','):'',"
        + "shoppingItemsArray:Array.isArray(shoppingBody&&shoppingBody.items),shoppingStoresArray:Array.isArray(shoppingBody&&shoppingBody.stores),"
        + "shoppingItemCount:Array.isArray(shoppingBody&&shoppingBody.items)?shoppingBody.items.length:-1,"
        + "shoppingStoreCount:Array.isArray(shoppingBody&&shoppingBody.stores)?shoppingBody.stores.length:-1,"
        + "shoppingErrorCode:shoppingBody&&typeof shoppingBody.error==='string'?shoppingBody.error:'',shoppingFetchError,photos:photosResponse.status,"
        + "brightness:brightness.status,brightnessValue:brightnessBody.brightness,"
        + "openapi:schemaResponse.status,schemaMatches:schemaSha===" + expected + ","
        + "photoCount:(photoBody.photos||[]).length,display:imageResults.raw?imageResults.raw.status:0,"
        + "displayJpeg:!!(imageResults.raw&&imageResults.raw.jpeg),thumbnail:thumbResults.status,"
        + "thumbnailJpeg:thumbResults.jpeg,encodedKey:imageResults.encodedKey?imageResults.encodedKey.status:0,"
        + "encodedKeyJpeg:!!(imageResults.encodedKey&&imageResults.encodedKey.jpeg),"
        + "doubleEncodedKey:imageResults.doubleEncodedKey||0,"
        + "wrongImageKey:imageResults.wrongImageKey||0,"
        + "missingImageKey:imageResults.missingImageKey||0,"
        + "sessionAsImageKey:imageResults.sessionAsImageKey||0,"
        + "missingSession:unauthenticated,wrongSession});"
        + "})()";
  }
}
