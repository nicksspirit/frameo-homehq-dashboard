package com.amoah.homehq.test;

import android.test.ActivityInstrumentationTestCase2;
import android.test.InstrumentationTestRunner;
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

  public FrameoAuthenticatedWebViewTest() {
    super(MainActivity.class);
  }

  public void testAuthenticatedRoutesAndKeyedPhotosInsideBundledWebView() throws Exception {
    String expectedSchemaSha = ((InstrumentationTestRunner) getInstrumentation())
        .getArguments().getString("schema-sha256");
    assertNotNull("Expected OpenAPI digest was not supplied", expectedSchemaSha);
    assertTrue("Expected OpenAPI digest is invalid", expectedSchemaSha.matches("[0-9a-f]{64}"));

    MainActivity activity = getActivity();
    WebView web = awaitBundledWebView(activity);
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
    assertStatus(result, "photos", 200);
    assertStatus(result, "brightness", 200);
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
        + "const photosResponse=await get('/api/photos');"
        + "const brightness=await get('/api/settings/brightness');"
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
        + "window.__homehqFrameoVerification=JSON.stringify({weather:weather.status,calendar:calendar.status,photos:photosResponse.status,"
        + "brightness:brightness.status,openapi:schemaResponse.status,schemaMatches:schemaSha===" + expected + ","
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
