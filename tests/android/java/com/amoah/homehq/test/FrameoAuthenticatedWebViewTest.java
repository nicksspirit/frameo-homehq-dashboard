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

    android.util.Log.i("HomeHQShoppingRead", "status=" + integer(result, "shopping")
        + ";contentType=" + result.optString("shoppingContentType")
        + ";bodyChars=" + integer(result, "shoppingBodyChars")
        + ";json=" + bool(result, "shoppingJson")
        + ";keys=" + result.optString("shoppingKeys")
        + ";itemsArray=" + bool(result, "shoppingItemsArray")
        + ";storesArray=" + bool(result, "shoppingStoresArray")
        + ";itemCount=" + integer(result, "shoppingItemCount")
        + ";storeCount=" + integer(result, "shoppingStoreCount")
        + ";croissants=" + bool(result, "shoppingCroissantsActive")
        + ";wholeFoods=" + bool(result, "shoppingWholeFoodsStore")
        + ";errorCode=" + result.optString("shoppingErrorCode"));

    assertStatus(result, "weather", 200);
    assertStatus(result, "calendar", 200);
    assertStatus(result, "shopping", 200);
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

  public void testTodoDeleteRemovesSyntheticTaskInsideBundledWebView() throws Exception {
    MainActivity activity = getActivity();
    WebView web = awaitBundledWebView(activity);
    String suffix = Long.toString(android.os.SystemClock.elapsedRealtime());
    String title = "HomeHQ verification " + suffix;
    runScript(web, "(window.__homehqTodoDeleteVerification='', 'ready')");
    runAsyncScript(web, todoDeleteScript(title));
    long deadline = android.os.SystemClock.elapsedRealtime() + SCRIPT_TIMEOUT_MS;
    String report = "";
    while (report.length() == 0 && android.os.SystemClock.elapsedRealtime() < deadline) {
      report = runScript(web, "window.__homehqTodoDeleteVerification||''");
      if (report.length() == 0) Thread.sleep(100);
    }
    assertTrue("To-do verification did not finish before timeout", report.length() > 0);
    JSONObject result;
    try {
      result = new JSONObject(report);
    } catch (org.json.JSONException malformedReport) {
      fail("To-do verification returned malformed data");
      return;
    }

    assertStatus(result, "add", 200);
    assertStatus(result, "delete", 200);
    assertTrue("To-do delete confirmation was not visible", bool(result, "confirmationVisible"));
    assertTrue("To-do synthetic task remained after delete", bool(result, "removed"));
    assertTrue("To-do cleanup did not remove the synthetic task", bool(result, "cleanup"));
    assertTrue("HomeHQ did not return to Today after To-do verification", bool(result, "returnedToToday"));
  }

  public void testCroissantsWholeFoodsEntryPersistsThroughShoppingView() throws Exception {
    WebView web = awaitBundledWebView(getActivity());
    String runId = Long.toString(android.os.SystemClock.elapsedRealtime());
    runAsyncScript(web, croissantsVerificationScript(runId));
    long deadline = android.os.SystemClock.elapsedRealtime() + SCRIPT_TIMEOUT_MS;
    String report = "";
    while (report.length() == 0 && android.os.SystemClock.elapsedRealtime() < deadline) {
      String candidate = runScript(web, "window.__homehqCroissantsVerification||''");
      if (!candidate.isEmpty()) {
        JSONObject envelope = new JSONObject(candidate);
        if (runId.equals(envelope.optString("runId"))) report = candidate;
      }
      if (report.isEmpty()) Thread.sleep(100);
    }
    assertTrue("Croissants verification did not finish", report.length() > 0);
    JSONObject result;
    try {
      result = new JSONObject(report);
    } catch (org.json.JSONException malformedReport) {
      fail("Croissants verification returned malformed data");
      return;
    }
    assertTrue("Croissants flow failed at " + result.optString("stage") + ": "
        + result.optString("reason") + "; " + result.optString("errorName") + ": "
        + result.optString("errorMessage") + "\n" + result.optString("errorStack"),
        bool(result, "readOk"));
    android.util.Log.i("HomeHQCroissantsCheck", "stage=" + result.optString("stage")
        + ";storeFound=" + bool(result, "storeFound")
        + ";itemFound=" + bool(result, "itemFound")
        + ";storeMatch=" + bool(result, "storeMatch")
        + ";uiMatch=" + bool(result, "uiMatch")
        + ";returnedToToday=" + bool(result, "returnedToToday"));
    assertTrue("Croissants Store stage: " + result.optString("stage"), bool(result, "storeFound"));
    assertTrue("Croissants item missing from Shopping API", bool(result, "itemFound"));
    assertTrue("Croissants is not assigned to Whole Foods", bool(result, "storeMatch"));
    assertTrue("Croissants Whole Foods Store missing in Shopping UI", bool(result, "uiMatch"));
    assertTrue("HomeHQ did not return to Today after Croissants verification", bool(result, "returnedToToday"));
  }

  public void testShoppingSnapshotReadDiagnosticIsReadOnly() throws Exception {
    WebView web = awaitBundledWebView(getActivity());
    String runId = Long.toString(android.os.SystemClock.elapsedRealtime());
    runAsyncScript(web, shoppingSnapshotReadDiagnosticScript(runId));
    long deadline = android.os.SystemClock.elapsedRealtime() + SCRIPT_TIMEOUT_MS;
    String report = "";
    while (report.isEmpty() && android.os.SystemClock.elapsedRealtime() < deadline) {
      String candidate = runScript(web, "window.__homehqShoppingReadDiagnostic||''");
      if (!candidate.isEmpty()) {
        JSONObject envelope = new JSONObject(candidate);
        if (runId.equals(envelope.optString("runId"))) report = candidate;
      }
      if (report.isEmpty()) Thread.sleep(100);
    }
    assertTrue("Shopping read diagnostic did not finish", !report.isEmpty());
    JSONObject result = new JSONObject(report);
    android.util.Log.i("HomeHQShoppingRead", "diagnosticStage=" + result.optString("stage")
        + ";ok=" + result.optBoolean("ok")
        + ";status=" + result.optInt("status", -1)
        + ";contentType=" + result.optString("contentType")
        + ";bodyChars=" + result.optInt("bodyChars", -1)
        + ";keys=" + result.optString("keys")
        + ";itemCount=" + result.optInt("itemCount", -1)
        + ";storeCount=" + result.optInt("storeCount", -1)
        + ";wholeFoods=" + result.optBoolean("wholeFoods")
        + ";croissants=" + result.optBoolean("croissants")
        + ";croissantsStoreMatch=" + result.optBoolean("croissantsStoreMatch")
        + ";errorName=" + result.optString("errorName")
        + ";errorMessage=" + result.optString("errorMessage")
        + ";errorStack=" + result.optString("errorStack"));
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

  private static String todoDeleteScript(String title) {
    String encodedTitle = JSONObject.quote(title);
    return """
        (async function(){
          const origin='http://127.0.0.1:8765';
          const token=window.homeHQCalendarSession;
          const auth={'X-Home-HQ-Session':token};
          const today=new Date().toLocaleDateString('en-CA');
          const now=Date.now();
          const query=values=>new URLSearchParams(values).toString();
          const request=async(path,values={})=>fetch(origin+path+'?'+query(values),{method:'POST',cache:'no-store',headers:auth});
          const add=await request('/api/todo',{title:%s,date:today,createdDate:today,createdAt:String(now)});
          const added=await add.json();
          const id=added.task&&added.task.id;
          let confirmationVisible=false;
          let removed=false;
          let cleanup=false;
          const wait=async check=>{const deadline=Date.now()+8000;while(Date.now()<deadline){if(check())return true;await new Promise(r=>setTimeout(r,50));}return false;};
          if(id){
            document.querySelector('#rail [data-go="tasks"]').click();
            await wait(()=>document.querySelector('#view-tasks [data-task-id="'+id+'"]'));
            const row=document.querySelector('#view-tasks [data-task-id="'+id+'"]');
            const deleteButton=row&&[...row.querySelectorAll('button')].find(button=>button.textContent.trim()==='Delete');
            if(deleteButton)deleteButton.click();
            confirmationVisible=await wait(()=>row&&row.querySelector('[role=group]'));
            const confirm=row&&[...row.querySelectorAll('button')].find(button=>button.textContent.trim()==='Delete task');
            if(confirm)confirm.click();
            await wait(()=>!document.querySelector('#view-tasks [data-task-id="'+id+'"]'));
            removed=!document.querySelector('#view-tasks [data-task-id="'+id+'"]');
            if(!removed){
              const cleanupResponse=await request('/api/todo/delete',{id});
              cleanup=cleanupResponse.status===200;
            }else{
              const check=await fetch(origin+'/api/todo?'+query({date:today,today}),{cache:'no-store',headers:auth});
              const body=await check.json();
              cleanup=![...(body.active||[]),...(body.completed||[])].some(task=>task.id===id);
            }
          }
          document.querySelector('#rail [data-go="home"]').click();
          const returnedToToday=await wait(()=>!document.querySelector('#view-home').hidden);
          window.__homehqTodoDeleteVerification=JSON.stringify({add:add.status,delete:removed?200:0,confirmationVisible,removed,cleanup,returnedToToday});
        })()
        """.replace("%s", encodedTitle);
  }

  private static String croissantsVerificationScript(String runId) {
    return """
        (async function(){
          const runId=%s;
          const publish=result=>window.__homehqCroissantsVerification=JSON.stringify({...result,runId});
          const origin='http://127.0.0.1:8765';
          const headers={'X-Home-HQ-Session':window.homeHQCalendarSession};
          const read=async()=>{const response=await fetch(origin+'/api/shopping',{cache:'no-store',headers});if(!response.ok)throw new Error('shopping-http-'+response.status);const body=await response.json();if(!body||typeof body!=='object'||!Array.isArray(body.stores)||!Array.isArray(body.items))throw new Error('shopping-invalid-shape');return body;};
          const wait=async check=>{const deadline=Date.now()+10000;while(Date.now()<deadline){if(check())return true;await new Promise(resolve=>setTimeout(resolve,50));}return false;};
          const clickText=(root,text)=>[...document.querySelectorAll(root+' button')].find(button=>button.textContent.trim().startsWith(text))?.click();
          const isCroissants=item=>String(item?.name||'').trim().toLowerCase()==='croissants';
          const isWholeFoods=store=>/whole foods/i.test(String(store?.name||''));
          const setInput=(input,value)=>{Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set.call(input,value);input.dispatchEvent(new Event('input',{bubbles:true}));};
          const setSelect=(select,value)=>{Object.getOwnPropertyDescriptor(HTMLSelectElement.prototype,'value').set.call(select,value);select.dispatchEvent(new Event('change',{bubbles:true}));};
          let stage='read-snapshot';
          try{
            let snapshot=await read();
            stage='match-current-shopping-rows';
            let store=snapshot.stores.find(isWholeFoods);
            let existing=snapshot.items.find(isCroissants);
            const previousQuantity=existing?.quantity||1;
            stage='remove-test-created-malformed-store';
            for(const malformed of snapshot.stores.filter(candidate=>String(candidate?.name||'').trim()==='Whole+Foods')){
              const removed=await fetch(origin+'/api/shopping/stores/remove?id='+encodeURIComponent(malformed.id),{method:'POST',cache:'no-store',headers});
              if(!removed.ok)throw new Error('Malformed test Store cleanup returned HTTP '+removed.status);
              snapshot=await removed.json();
            }
            store=snapshot.stores.find(isWholeFoods);
            existing=snapshot.items.find(isCroissants);
            if(existing&&existing.storeId&&(!store||existing.storeId!==store.id)){
              publish({readOk:true,storeFound:!!store,itemFound:true,storeMatch:false,uiMatch:false,returnedToToday:false,stage:'store-conflict'});return;
            }
            stage='open-shopping';
            document.querySelector('#rail [data-go="shopping"]').click();
            await wait(()=>!document.querySelector('#view-shopping').hidden);
            if(!store){
              stage='open-store-manager';
              clickText('#view-shopping','Manage Stores');
              await wait(()=>document.querySelector('#floating-dialog')?.open&&document.querySelector('#new-store'));
              stage='enable-store-submit';
              setInput(document.querySelector('#new-store'),'Whole Foods');
              const addStoreButton=document.querySelector('#floating-dialog form button[type="submit"]');
              if(!await wait(()=>addStoreButton&&!addStoreButton.disabled))throw new Error('Whole Foods Store add control stayed disabled');
              stage='submit-store';
              addStoreButton.click();
              stage='wait-for-store';
              for(let attempt=0;attempt<100;attempt++){
                snapshot=await read();store=snapshot.stores.find(isWholeFoods);
                if(store)break;await new Promise(resolve=>setTimeout(resolve,100));
              }
              if(!store)throw new Error('Whole Foods Store was not saved');
              stage='close-store-manager';
              clickText('#floating-dialog','Done');
              await wait(()=>!document.querySelector('#floating-dialog')?.open);
            }
            stage='wait-for-store-control';
            const storeSelect=document.querySelector('#view-shopping select[aria-label="Store"]');
            if(!await wait(()=>[...storeSelect.options].some(option=>option.value===store.id)))throw new Error('Whole Foods Store did not appear in Shopping controls');
            if(existing&&existing.storeId===null){
              stage='reassign-unassigned-croissants';
              const currentRow=[...document.querySelectorAll('#view-shopping [data-item-id]')]
                .find(row=>row.textContent.toLowerCase().includes('croissants'));
              if(!currentRow)throw new Error('Existing Croissants item is not visible');
              currentRow.querySelector('[data-check]')?.click();
              if(!await wait(()=>![...document.querySelectorAll('#view-shopping [data-item-id]')]
                  .some(row=>row.textContent.toLowerCase().includes('croissants'))))throw new Error('Existing Croissants item did not clear');
              for(let attempt=0;attempt<100;attempt++){
                snapshot=await read();existing=snapshot.items.find(isCroissants);
                if(!existing)break;await new Promise(resolve=>setTimeout(resolve,100));
              }
            }
            if(!existing){
              stage='add-croissants-through-ui';
              setInput(document.querySelector('#shopping-entry'),'Croissants');
              setSelect(document.querySelector('#view-shopping select[aria-label="Category"]'),'Bakery');
              setSelect(storeSelect,store.id);
              const hasSuggestion=await wait(()=>[...document.querySelectorAll('#view-shopping [aria-label="Recyclable items"] button')]
                .some(button=>button.textContent.trim().startsWith('Croissants')));
              if(hasSuggestion)clickText('#view-shopping [aria-label="Recyclable items"]','Croissants');
              else{
                const addItemButton=document.querySelector('#view-shopping form button[type="submit"]');
                if(!await wait(()=>addItemButton&&!addItemButton.disabled))throw new Error('Croissants add control stayed disabled');
                addItemButton.click();
              }
              for(let attempt=0;attempt<100;attempt++){
                snapshot=await read();existing=snapshot.items.find(isCroissants);
                if(existing)break;await new Promise(resolve=>setTimeout(resolve,100));
              }
              for(let amount=1;amount<previousQuantity&&existing;amount++){
                await wait(()=>[...document.querySelectorAll('#view-shopping [data-item-id]')]
                  .some(candidate=>candidate.textContent.toLowerCase().includes('croissants')));
                const row=[...document.querySelectorAll('#view-shopping [data-item-id]')]
                  .find(candidate=>candidate.textContent.toLowerCase().includes('croissants'));
                row?.querySelector('.quantity button:last-child')?.click();
                for(let attempt=0;attempt<100;attempt++){
                  snapshot=await read();existing=snapshot.items.find(isCroissants);
                  if(existing?.quantity===amount+1)break;await new Promise(resolve=>setTimeout(resolve,100));
                }
              }
            }
            snapshot=await read();
            stage='verify-api-and-ui';
            store=snapshot.stores.find(isWholeFoods);
            existing=snapshot.items.find(isCroissants);
            const storeFound=!!store;
            const itemFound=!!existing;
            const storeMatch=!!existing&&!!store&&existing.storeId===store.id;
            const itemVisible=await wait(()=>[...document.querySelectorAll('#view-shopping [data-item-id]')]
              .some(row=>row.textContent.toLowerCase().includes('croissants')));
            const row=[...document.querySelectorAll('#view-shopping [data-item-id]')]
              .find(candidate=>candidate.textContent.toLowerCase().includes('croissants'));
            const uiMatch=itemVisible&&!!store&&row.textContent.includes(store.name);
            document.querySelector('#rail [data-go="home"]').click();
            const returnedToToday=await wait(()=>!document.querySelector('#view-home').hidden);
            publish({readOk:true,storeFound,itemFound,storeMatch,uiMatch,returnedToToday,stage:'complete'});
          }catch(error){const message=String(error&&error.message||error);const reason=/^shopping-(http-[0-9]+|invalid-shape)$/.test(message)?message:stage==='read-snapshot'&&error?.name==='SyntaxError'?'shopping-json-error':'ui-flow-failed';const safe=value=>String(value||'').split(String(window.homeHQCalendarSession||'')).join('[SESSION]').replace(/https?:\\/\\/[^\\s\\"'<>)]*/g,'[URL]').slice(0,600);publish({readOk:reason==='ui-flow-failed',storeFound:false,itemFound:false,storeMatch:false,uiMatch:false,returnedToToday:false,stage,reason,errorName:String(error&&error.name||'Error'),errorMessage:safe(message),errorStack:safe(error&&error.stack||'').split('\\n').slice(0,5).join('\\n')});}
        })()
        """.replace("%s", JSONObject.quote(runId));
  }

  private static String shoppingSnapshotReadDiagnosticScript(String runId) {
    return """
        (async function(){
          const runId=%s;
          const publish=result=>window.__homehqShoppingReadDiagnostic=JSON.stringify({...result,runId});
          const token=window.homeHQCalendarSession;
          const sanitize=value=>{const text=String(value||'');const safe=typeof token==='string'&&token?text.split(token).join('[SESSION]'):text;
            return safe.replace(/https?:\\/\\/[^\\s\\"'<>)]*/g,'[URL]').slice(0,600);};
          let stage='session-token';
          let status=-1;
          let contentType='';
          let bodyChars=0;
          let errorName='';
          let errorMessage='';
          let errorStack='';
          try{
            if(typeof token!=='string'||token.length===0)throw new Error('session-token-missing');
            stage='fetch-request';
            const response=await fetch('http://127.0.0.1:8765/api/shopping',{cache:'no-store',headers:{'X-Home-HQ-Session':token}});
            stage='response-metadata';
            status=response.status;
            contentType=response.headers.get('Content-Type')||'';
            stage='response-json';
            const body=await response.json();
            bodyChars=JSON.stringify(body).length;
            stage='snapshot-shape';
            if(!body||typeof body!=='object'||!Array.isArray(body.stores)||!Array.isArray(body.items))throw new Error('shopping-invalid-shape');
            stage='match-current-rows';
            const store=body.stores.find(candidate=>/whole foods/i.test(String(candidate&&candidate.name||'')));
            const item=body.items.find(candidate=>String(candidate&&candidate.name||'').trim().toLowerCase()==='croissants');
            publish({ok:true,stage,status,contentType,bodyChars,keys:body&&typeof body==='object'?Object.keys(body).join(','):'',
              itemsArray:Array.isArray(body&&body.items),storesArray:Array.isArray(body&&body.stores),
              itemCount:body.items.length,storeCount:body.stores.length,wholeFoods:!!store,croissants:!!item,
              croissantsStoreMatch:!!item&&!!store&&item.storeId===store.id});
          }catch(error){
            errorName=String(error&&error.name||'Error');
            errorMessage=sanitize(error&&error.message||error);
            errorStack=sanitize(error&&error.stack||'').split('\\n').slice(0,5).join('\\n');
            publish({ok:false,stage,status,contentType,bodyChars,errorName,errorMessage,errorStack});
          }
        })()
        """.replace("%s", JSONObject.quote(runId));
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
        + "shoppingCroissantsActive:Array.isArray(shoppingBody&&shoppingBody.items)&&shoppingBody.items.some(item=>String(item&&item.name||'').trim().toLowerCase()==='croissants'),"
        + "shoppingWholeFoodsStore:Array.isArray(shoppingBody&&shoppingBody.stores)&&shoppingBody.stores.some(store=>/whole foods/i.test(String(store&&store.name||''))),"
        + "shoppingErrorCode:shoppingBody&&typeof shoppingBody.error==='string'?shoppingBody.error:'',shoppingFetchError,photos:photosResponse.status,"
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
