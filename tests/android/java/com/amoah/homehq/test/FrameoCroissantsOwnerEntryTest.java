package com.amoah.homehq.test;

import android.test.ActivityInstrumentationTestCase2;
import android.webkit.WebView;

import com.amoah.homehq.MainActivity;
import com.amoah.homehq.shopping.ShoppingRepository;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

public final class FrameoCroissantsOwnerEntryTest
    extends ActivityInstrumentationTestCase2<MainActivity> {
  private static final long PAGE_TIMEOUT_MS = 30000;
  private static final long SCRIPT_TIMEOUT_MS = 45000;

  public FrameoCroissantsOwnerEntryTest() {
    super(MainActivity.class);
  }

  public void testExistingCroissantsEntryBeforeRestart() throws Exception {
    verifyExistingEntry("before-restart");
  }

  public void testExistingCroissantsEntryAfterRestart() throws Exception {
    verifyExistingEntry("after-restart");
  }

  private void verifyExistingEntry(String phase) throws Exception {
    WebView web = awaitBundledWebView();
    runScript(web, "(window.__homehqCroissantsVerification='', 'ready')");
    runAsyncScript(web, verificationScript(phase));
    long deadline = android.os.SystemClock.elapsedRealtime() + SCRIPT_TIMEOUT_MS;
    String report = "";
    String lastStage = "script-start";
    while (report.isEmpty() && android.os.SystemClock.elapsedRealtime() < deadline) {
      String candidate = runScript(web, "window.__homehqCroissantsVerification||''");
      if (!candidate.isEmpty()) {
        JSONObject progress = new JSONObject(candidate);
        lastStage = progress.optString("stage", lastStage);
        if (progress.optBoolean("finished")) report = candidate;
      }
      if (report.isEmpty()) Thread.sleep(100);
    }
    assertTrue("Croissants verification timed out at stage " + lastStage, !report.isEmpty());
    JSONObject result = new JSONObject(report);
    assertTrue("Croissants verification failed at stage " + result.optString("stage")
        + ": " + result.optString("error"), result.optBoolean("complete"));
    String itemId = result.getString("itemId");
    String storeId = result.getString("storeId");
    assertDatabaseEntry(itemId, storeId);
    assertTrue("Croissants/Whole Foods UI verification failed at stage " + result.optString("stage"),
        result.optBoolean("visible"));
    assertTrue("HomeHQ did not return to Today at stage " + result.optString("stage"),
        result.optBoolean("returnedToToday"));
  }

  private WebView awaitBundledWebView() throws Exception {
    MainActivity activity = getActivity();
    long deadline = android.os.SystemClock.elapsedRealtime() + PAGE_TIMEOUT_MS;
    while (android.os.SystemClock.elapsedRealtime() < deadline) {
      WebView web = findWebView(activity.getWindow().getDecorView());
      if (web != null && "http://127.0.0.1:8765".equals(runScript(web, "location.origin"))) {
        return web;
      }
      Thread.sleep(100);
    }
    fail("Bundled HomeHQ dashboard did not become ready");
    return null;
  }

  private void assertDatabaseEntry(String itemId, String storeId) throws Exception {
    try (ShoppingRepository repository = new ShoppingRepository(getInstrumentation().getTargetContext())) {
      JSONObject snapshot = new JSONObject(repository.read());
      JSONObject store = findById(snapshot.getJSONArray("stores"), storeId);
      JSONObject item = findById(snapshot.getJSONArray("items"), itemId);
      assertNotNull("Whole Foods Store was not persisted in SQLite", store);
      assertNotNull("Croissants item was not persisted in SQLite", item);
      assertEquals("Croissants points to a different Store in SQLite", storeId, item.getString("storeId"));
      assertEquals("Unexpected Whole Foods Store name in SQLite", "Whole Foods", store.getString("name"));
      assertEquals("Unexpected Croissants name in SQLite", "Croissants", item.getString("name"));
    }
  }

  private static String verificationScript(String phase) {
    return """
        (async function(){
          const phase=%s;
          const origin='http://127.0.0.1:8765';
          const publish=value=>window.__homehqCroissantsVerification=JSON.stringify({...value,phase});
          let stage='wait-session';
          const setStage=value=>{stage=value;publish({finished:false,complete:false,stage});};
          const bounded=async(operation,label)=>{
            let timer;
            try{return await Promise.race([operation,new Promise((resolve,reject)=>{timer=setTimeout(()=>reject(new Error(label+' timed out')),10000);})]);}
            finally{clearTimeout(timer);}
          };
          const waitFor=async(check,label)=>bounded((async()=>{
            while(!check())await new Promise(resolve=>setTimeout(resolve,50));
            return true;
          })(),label);
          let itemId='',storeId='',visible=false,returnedToToday=false;
          try{
            setStage('wait-session');
            await waitFor(()=>typeof window.homeHQCalendarSession==='string'&&window.homeHQCalendarSession.length>0,'session-ready');
            setStage('read-shopping-api');
            const response=await bounded(fetch(origin+'/api/shopping',{cache:'no-store',headers:{'X-Home-HQ-Session':window.homeHQCalendarSession}}),'shopping-api');
            if(!response.ok)throw new Error('shopping-api-http-'+response.status);
            const snapshot=await bounded(response.json(),'shopping-json');
            setStage('find-croissants');
            const matches=snapshot.items.filter(item=>String(item.name||'').trim().toLowerCase()==='croissants');
            if(matches.length!==1)throw new Error('expected-one-active-croissants-item;found-'+matches.length);
            const item=matches[0];
            const stores=snapshot.stores.filter(store=>String(store.name||'').trim().toLowerCase()==='whole foods');
            if(stores.length!==1)throw new Error('expected-one-whole-foods-store;found-'+stores.length);
            const store=stores[0];
            itemId=item.id;
            storeId=store.id;
            if(item.storeId!==store.id)throw new Error('croissants-is-not-assigned-to-whole-foods');
            setStage('open-shopping');
            document.querySelector('#rail [data-go="shopping"]')?.click();
            await waitFor(()=>!document.querySelector('#view-shopping')?.hidden,'shopping-page-visible');
            setStage('verify-shopping-row');
            visible=await waitFor(()=>[...document.querySelectorAll('#view-shopping [data-item-id]')]
              .some(row=>row.dataset.itemId===itemId&&row.textContent.includes(store.name)),'croissants-row-visible');
            setStage('return-today');
            document.querySelector('#rail [data-go="home"]')?.click();
            returnedToToday=await waitFor(()=>!document.querySelector('#view-home')?.hidden,'today-visible');
            publish({finished:true,complete:true,stage,itemId,storeId,visible,returnedToToday});
          }catch(error){
            publish({finished:true,complete:false,stage,itemId,storeId,visible,returnedToToday,error:String(error&&error.message||error)});
          }
        })()
        """.replace("%s", JSONObject.quote(phase));
  }

  private static JSONObject findById(JSONArray values, String id) throws Exception {
    for (int index = 0; index < values.length(); index++) {
      JSONObject value = values.optJSONObject(index);
      if (value != null && id.equals(value.optString("id"))) return value;
    }
    return null;
  }

  private static WebView findWebView(android.view.View view) {
    if (view instanceof WebView) return (WebView) view;
    if (!(view instanceof android.view.ViewGroup)) return null;
    android.view.ViewGroup group = (android.view.ViewGroup) view;
    for (int index = 0; index < group.getChildCount(); index++) {
      WebView result = findWebView(group.getChildAt(index));
      if (result != null) return result;
    }
    return null;
  }

  private static String runScript(WebView web, String script) throws Exception {
    AtomicReference<String> value = new AtomicReference<>();
    CountDownLatch completed = new CountDownLatch(1);
    web.post(() -> web.evaluateJavascript(script, result -> {
      value.set(result);
      completed.countDown();
    }));
    assertTrue("WebView script did not finish before timeout",
        completed.await(SCRIPT_TIMEOUT_MS, TimeUnit.MILLISECONDS));
    Object parsed = new JSONTokener(value.get()).nextValue();
    assertTrue("WebView script returned no string", parsed instanceof String);
    return (String) parsed;
  }

  private static void runAsyncScript(WebView web, String script) throws Exception {
    CountDownLatch evaluated = new CountDownLatch(1);
    web.post(() -> web.evaluateJavascript(script, ignored -> evaluated.countDown()));
    assertTrue("WebView did not start Croissants verification",
        evaluated.await(SCRIPT_TIMEOUT_MS, TimeUnit.MILLISECONDS));
  }
}
