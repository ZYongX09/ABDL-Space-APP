package org.joinmastodon.android.ui.map;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.location.Location;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.widget.FrameLayout;

import org.joinmastodon.android.CompatibilityTestApplication;
import org.joinmastodon.android.MastodonApp;
import org.joinmastodon.android.R;
import org.joinmastodon.android.api.MastodonAPIRequest;
import org.joinmastodon.android.api.MastodonErrorResponse;
import org.joinmastodon.android.api.requests.map.MapRequest;
import org.joinmastodon.android.api.session.AccountSession;
import org.joinmastodon.android.api.session.AccountSessionManager;
import org.joinmastodon.android.fragments.discover.FriendMapFragment;
import org.joinmastodon.android.model.Account;
import org.joinmastodon.android.model.Token;
import org.joinmastodon.android.model.map.MapModels;
import org.joinmastodon.android.model.map.MapSync;
import com.google.gson.JsonObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.RealObject;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.util.ReflectionHelpers;

import java.lang.reflect.Field;
import java.util.concurrent.TimeUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import me.grishka.appkit.api.Callback;
import me.grishka.appkit.utils.V;

import static org.junit.Assert.*;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowActivity;
import org.robolectric.shadows.ShadowApplication;
import org.robolectric.shadows.ShadowLocationManager;

/** Runs the real fragment, overlay, permission and location code; only SDK creation and API transport are replaced. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk={26,31,35}, qualifiers="mdpi", application=CompatibilityTestApplication.class,
        shadows={FriendMapFragmentBehaviorTest.ApiExecution.class,FriendMapFragmentBehaviorTest.Providers.class,FriendMapFragmentBehaviorTest.Permissions.class})
public class FriendMapFragmentBehaviorTest{
    private Activity activity;
    private FriendMapFragment fragment;
    private Map<String,AccountSession> sessions;
    private String accountId;
    private MapModels.Settings settings;
    private final List<View> sources=new ArrayList<>();
    private final List<Bitmap> snapshots=new ArrayList<>();

    @Before @SuppressWarnings("unchecked") public void setup() throws Exception{
        Context context=RuntimeEnvironment.getApplication(); MastodonApp.context=context; V.setApplicationContext(context);
        context.getSharedPreferences("map_permissions",Context.MODE_PRIVATE).edit().clear().commit();
        ((ShadowApplication)Shadow.extract(context)).denyPermissions(Manifest.permission.ACCESS_COARSE_LOCATION,Manifest.permission.ACCESS_FINE_LOCATION);
        ApiExecution.requests.clear(); Providers.current=null; Permissions.requests.clear();
        var constructor=AccountSession.class.getDeclaredConstructor(); constructor.setAccessible(true);
        AccountSession session=constructor.newInstance(); session.domain="map-offline.example.test";
        session.self=new Account(); session.self.id="map-test"; session.token=new Token(); session.token.accessToken="map-fixture-only"; accountId=session.getID();
        ReflectionHelpers.setField(AccountSessionManager.getInstance(),"lastActiveAccountID",accountId);
        sessions=ReflectionHelpers.getField(AccountSessionManager.getInstance(),"sessions"); sessions.put(accountId,session);
        activity=Robolectric.buildActivity(Activity.class).setup().get(); activity.setTheme(R.style.Theme_Mastodon_Dark);
        FrameLayout root=new FrameLayout(activity); root.setId(12345); activity.setContentView(root);
        fragment=FriendMapFragment.newInstance(accountId); fragment.getArguments().putBoolean("__is_tab",true);
        activity.getFragmentManager().beginTransaction().add(12345,fragment).commit(); activity.getFragmentManager().executePendingTransactions();
        fragment.setMapBackdropListener((source,snapshot)->{ sources.add(source); snapshots.add(snapshot); });
        fragment.setTabVisible(true);
        settings=new MapModels.Settings(); settings.consent=new MapModels.Consent(); settings.consent.version=MapModels.CONSENT_VERSION;
        settings.visibility="public"; settings.precisionLevel="city"; settings.locationMode="device"; settings.settingsVersion=7;
    }
    @After public void cleanup(){
        if(fragment!=null) fragment.onDestroyView();
        if(sessions!=null) sessions.remove(accountId);
        ReflectionHelpers.setField(AccountSessionManager.getInstance(),"lastActiveAccountID",null);
        ApiExecution.requests.clear(); Providers.current=null;
    }
    private void accepted(){ settings.consent.accepted=true; settings.consent.acceptedVersion=MapModels.CONSENT_VERSION; }
    private MastodonAPIRequest<?> last(){ return ApiExecution.requests.get(ApiExecution.requests.size()-1); }
    private static Field field(Class<?> type,String name) throws Exception{
        while(type!=null){ try{ Field field=type.getDeclaredField(name); field.setAccessible(true); return field; }catch(NoSuchFieldException ignored){ type=type.getSuperclass(); } }
        throw new NoSuchFieldException(name);
    }
    @SuppressWarnings("unchecked") private void reply(MastodonAPIRequest<?> request,Object value) throws Exception{
        ((Callback<Object>)field(request.getClass(),"callback").get(request)).onSuccess(value);
    }
    @SuppressWarnings("unchecked") private Map<String,Object> body(MastodonAPIRequest<?> request) throws Exception{
        return (Map<String,Object>)field(MastodonAPIRequest.class,"requestBody").get(request);
    }
    private void grantLocation(){
        ((ShadowApplication)Shadow.extract(RuntimeEnvironment.getApplication())).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION);
        LocationManager manager=(LocationManager)activity.getSystemService(Context.LOCATION_SERVICE);
        ((ShadowLocationManager)Shadow.extract(manager)).setProviderEnabled(LocationManager.NETWORK_PROVIDER,true);
        Location location=new Location(LocationManager.NETWORK_PROVIDER); location.setLatitude(31.25); location.setLongitude(121.5);
        location.setElapsedRealtimeNanos(Math.max(1,SystemClock.elapsedRealtimeNanos()));
        ((ShadowLocationManager)Shadow.extract(manager)).setLastKnownLocation(LocationManager.NETWORK_PROVIDER,location);
    }
    private long presenceWrites(){ return ApiExecution.requests.stream().filter(r->r.getMethod().equals("PUT") && r.getURL().getPath().endsWith("/presence")).count(); }
    private FriendMapOverlay overlay(){ return ReflectionHelpers.getField(fragment,"overlay"); }
    private MapModels.Access access(){ return ReflectionHelpers.getField(fragment,"access"); }
    private void readyWithStop() throws Exception{
        accepted(); settings.babyVerified=true; settings.visibilityConfirmed=true; settings.anonymous=true;
        settings.capabilities=new MapModels.Capabilities(); settings.capabilities.canStopService=true;
        reply(last(),settings);
    }
    private MapModels.Settings stoppedSettings(){
        MapModels.Settings result=new MapModels.Settings(); result.consent=new MapModels.Consent(); result.consent.version=MapModels.CONSENT_VERSION;
        result.visibility="hidden"; result.precisionLevel="city"; result.locationMode="device"; result.settingsVersion=8;
        result.babyVerified=true; result.anonymous=true; result.capabilities=new MapModels.Capabilities(); result.capabilities.canStopService=true;
        return result;
    }
    private AlertDialog stopDialog(){ return ReflectionHelpers.getField(fragment,"stopServiceDialog"); }
    private MastodonAPIRequest<?> confirmStop(){
        fragment.stopService(); AlertDialog dialog=stopDialog(); assertNotNull(dialog); assertTrue(dialog.isShowing());
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick(); ShadowLooper.idleMainLooper(); return last();
    }
    @SuppressWarnings("unchecked") private void fail(MastodonAPIRequest<?> request,int status) throws Exception{
        ((Callback<Object>)field(request.getClass(),"callback").get(request)).onError(new MastodonErrorResponse("stop failed",status,null));
    }
    private MapModels.Settings expirySettings(boolean confirmed){
        MapModels.Settings result=new MapModels.Settings(); result.consent=new MapModels.Consent(); result.consent.version=MapModels.CONSENT_VERSION;
        result.consent.accepted=true; result.consent.acceptedVersion=MapModels.CONSENT_VERSION;
        result.visibility="hidden"; result.precisionLevel="city"; result.locationMode="device"; result.settingsVersion=8;
        result.babyVerified=true; result.visibilityConfirmed=confirmed; result.capabilities=new MapModels.Capabilities();
        return result;
    }

    @Test public void strictGateOrderRequiresExplicitChoiceBeforePermissionAndHiddenCentersLocally() throws Exception{
        reply(last(),settings);
        assertNull(Providers.current); assertNull(((ShadowActivity)Shadow.extract(activity)).getLastRequestedPermission()); assertEquals(1,ApiExecution.requests.size());
        fragment.refresh(); accepted(); reply(last(),settings);
        assertNotNull(Providers.current); assertNull(((ShadowActivity)Shadow.extract(activity)).getLastRequestedPermission());
        assertEquals(2,ApiExecution.requests.size());
        fragment.refresh(); settings.babyVerified=true; reply(last(),settings);
        FriendMapOverlay overlay=ReflectionHelpers.getField(fragment,"overlay");
        assertEquals(MapSheetState.Page.VISIBILITY,overlay.state().page()); assertNull(((ShadowActivity)Shadow.extract(activity)).getLastRequestedPermission());
        assertEquals(3,ApiExecution.requests.size());
        settings.capabilities=new MapModels.Capabilities(); settings.capabilities.canChooseVisibility=true;
        fragment.confirmVisibility("hidden");
        assertEquals("hidden",body(last()).get("visibility")); assertEquals(Boolean.TRUE,body(last()).get("visibility_confirmed"));
        settings.visibility="hidden"; settings.visibilityConfirmed=true; reply(last(),settings);
        assertEquals(1,Permissions.requests.size());
        assertArrayEquals(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION,Manifest.permission.ACCESS_FINE_LOCATION},Permissions.requests.get(0));
        grantLocation(); fragment.onRequestPermissionsResult(7041,new String[]{Manifest.permission.ACCESS_COARSE_LOCATION},new int[]{0});
        ShadowLooper.idleMainLooper();
        assertNotNull(Providers.current.camera); assertEquals(31.25,Providers.current.camera.centerLat(),0.0001);
        assertEquals(121.5,Providers.current.camera.centerLng(),0.0001); assertEquals(0,presenceWrites());
    }
    @Test public void publicDeviceFixUploadsOnlyAfterGatesAndUsesSettingsRevision() throws Exception{
        grantLocation(); accepted(); settings.babyVerified=true; settings.visibilityConfirmed=true; reply(last(),settings);
        MapModels.Presence empty=new MapModels.Presence(); reply(last(),empty); ShadowLooper.idleMainLooper();
        assertEquals(1,presenceWrites()); Map<String,Object> upload=body(last());
        assertEquals(31.25,(Double)upload.get("latitude"),0.0001); assertEquals(121.5,(Double)upload.get("longitude"),0.0001);
        assertEquals(7L,upload.get("settings_version")); assertFalse(upload.containsKey("visibility"));
    }
    @Test public void pinnedOrExistingPresenceStillCentersLocallyWithoutAutomaticReplacement() throws Exception{
        for(boolean existing:new boolean[]{false,true}){
            grantLocation(); accepted(); settings.babyVerified=true; settings.visibilityConfirmed=true; settings.locationMode="pinned";
            if(existing) fragment.refresh();
            reply(last(),settings);
            if(existing){
                assertFalse("Refreshing must not request another location fix",last().getURL().getPath().endsWith("/presence/me"));
            }else reply(last(),new MapModels.Presence());
            ShadowLooper.idleMainLooper();
            assertEquals(0,presenceWrites()); assertEquals(31.25,Providers.current.camera.centerLat(),0.0001);
        }
    }
    @Test public void existingDevicePresenceIsNotAutomaticallyOverwrittenByBrowsingFix() throws Exception{
        grantLocation(); accepted(); settings.babyVerified=true; settings.visibilityConfirmed=true; reply(last(),settings);
        MapModels.Presence presence=new MapModels.Presence(); presence.active=true; presence.point=new MapModels.Point(); presence.point.lat=40; presence.point.lng=116;
        reply(last(),presence); ShadowLooper.idleMainLooper();
        assertEquals(0,presenceWrites()); assertEquals(31.25,Providers.current.camera.centerLat(),0.0001);
    }
    @Test public void hidingCancelsPendingLocationAndLifecycleNeverWritesServerPrivacy() throws Exception{
        grantLocation(); accepted(); settings.babyVerified=true; settings.visibilityConfirmed=true; reply(last(),settings);
        reply(last(),new MapModels.Presence());
        fragment.stopAppearance(); settings.visibility="hidden"; reply(last(),settings);
        ShadowLooper.idleMainLooper(); assertEquals(0,presenceWrites());
        int requests=ApiExecution.requests.size(); fragment.setTabVisible(false); fragment.onDestroyView();
        assertEquals(requests,ApiExecution.requests.size());
    }
    @Test public void everyExplicitVisibilityWriteConfirmsAndWithdrawalBypassesExpiredEntitlements() throws Exception{
        accepted(); settings.babyVerified=true; settings.visibilityConfirmed=true; settings.visibility="friends"; reply(last(),settings);
        fragment.visibility("public");
        assertEquals(Boolean.TRUE,body(last()).get("visibility_confirmed")); assertEquals(7L,body(last()).get("settings_version"));
        settings.babyVerified=false; settings.visibility="friends"; reply(last(),settings);
        fragment.stopAppearance();
        assertEquals("hidden",body(last()).get("visibility")); assertFalse(body(last()).containsKey("settings_version"));
        assertFalse(body(last()).containsKey("visibility_confirmed")); assertEquals(0,presenceWrites());
    }
    @Test public void providerFailureStillAllowsWithdrawalWithoutConsentOrSponsorUpgrade() throws Exception{
        accepted(); settings.babyVerified=true; settings.visibilityConfirmed=true; settings.visibility="public"; reply(last(),settings);
        ReflectionHelpers.setField(fragment,"access",MapModels.Access.ERROR);
        FriendMapOverlay overlay=ReflectionHelpers.getField(fragment,"overlay"); overlay.showErrorGate("SDK failure");
        fragment.stopAppearance();
        assertEquals("hidden",body(last()).get("visibility")); assertFalse(body(last()).containsKey("visibility_confirmed"));
        assertFalse(body(last()).containsKey("settings_version")); assertEquals(0,presenceWrites());
    }
    @Test public void existingPrivacyCanBeExplicitlyRetainedWithoutCapabilityAndRestrictedClicksOnlyShowSheet() throws Exception{
        accepted(); settings.babyVerified=true; settings.visibility="friends"; reply(last(),settings);
        int count=ApiExecution.requests.size(); fragment.confirmVisibility("hidden");
        Object sheet=ReflectionHelpers.getField(fragment,"sponsorSheet"); assertNotNull(sheet);
        fragment.confirmVisibility("hidden"); assertSame(sheet,ReflectionHelpers.getField(fragment,"sponsorSheet"));
        assertEquals(count,ApiExecution.requests.size()); assertNull(((ShadowActivity)Shadow.extract(activity)).getLastRequestedPermission());
        ((android.app.Dialog)sheet).dismiss(); fragment.confirmVisibility("friends");
        assertEquals("friends",body(last()).get("visibility")); assertEquals(Boolean.TRUE,body(last()).get("visibility_confirmed"));
        assertEquals(0,presenceWrites());
    }
    @Test public void expiredPinnedFriendsCanBeRetainedWhileReturningToDeviceWithoutPublicIntermediateState() throws Exception{
        accepted(); settings.babyVerified=true; settings.visibility="friends"; settings.locationMode="pinned";
        settings.canChooseLocation=false; reply(last(),settings);
        fragment.confirmVisibility("friends");
        assertEquals("friends",body(last()).get("visibility"));
        assertEquals(Boolean.TRUE,body(last()).get("visibility_confirmed"));
        assertEquals("device",body(last()).get("location_mode"));
        assertEquals(7L,body(last()).get("settings_version")); assertEquals(0,presenceWrites());
    }
    @Test public void cityPrecisionRequiresCapabilityAndExistingCityMayBeRetained() throws Exception{
        accepted(); settings.babyVerified=true; settings.visibilityConfirmed=true; settings.visibility="public"; settings.precisionLevel="5km"; reply(last(),settings);
        int count=ApiExecution.requests.size(); fragment.precision("city");
        assertNotNull(ReflectionHelpers.getField(fragment,"sponsorSheet")); assertEquals(count,ApiExecution.requests.size());
        ((android.app.Dialog)ReflectionHelpers.getField(fragment,"sponsorSheet")).dismiss();
        fragment.refresh(); settings.precisionLevel="city"; reply(last(),settings); fragment.precision("city");
        assertEquals("city",body(last()).get("precision_level")); assertEquals(7L,body(last()).get("settings_version"));
        assertEquals(0,presenceWrites());
    }
    @Test public void stopRequestUsesExactEndpointEmptyBodyAndSensitiveTransport() throws Exception{
        MapRequest<MapModels.Settings> request=MapRequest.stopService();
        assertEquals("POST",request.getMethod()); assertEquals("/api/v1/map/service/stop",request.getURL().getPath());
        assertTrue(body(request).isEmpty()); assertTrue(request.isSensitiveRequest());
        assertEquals(MapModels.Settings.class,field(MastodonAPIRequest.class,"respClass").get(request));
    }
    @Test public void stopRequiresM3ConfirmationCancelDoesNotWriteAndHidingDismissesIt() throws Exception{
        readyWithStop(); int count=ApiExecution.requests.size(); fragment.stopService();
        AlertDialog first=stopDialog(); assertNotNull(first); assertTrue(first.isShowing());
        assertEquals(activity.getString(R.string.map_ui_stop_service),first.getButton(AlertDialog.BUTTON_POSITIVE).getText().toString());
        android.widget.TextView message=first.findViewById(android.R.id.message);
        assertNotNull(message); assertEquals(activity.getString(R.string.map_ui_stop_service_confirm),message.getText().toString());
        fragment.stopService(); assertSame(first,stopDialog()); assertEquals(count,ApiExecution.requests.size());
        first.getButton(AlertDialog.BUTTON_NEGATIVE).performClick(); ShadowLooper.idleMainLooper();
        assertNull(stopDialog()); assertEquals(count,ApiExecution.requests.size()); assertEquals(MapModels.Access.READY,access());
        assertTrue(settings.consent.accepted); fragment.stopService(); AlertDialog second=stopDialog(); assertNotNull(second);
        fragment.setTabVisible(false); assertFalse(second.isShowing()); assertNull(stopDialog());
        second.getButton(AlertDialog.BUTTON_POSITIVE).performClick(); assertEquals(count,ApiExecution.requests.size());
        assertTrue(settings.consent.accepted);
    }
    @Test public void successfulStopCancelsEveryOldWorkItemAndReentersConsentWithNoSdk() throws Exception{
        grantLocation(); readyWithStop(); RecordingProvider provider=Providers.current;
        MapModels.Point oldPoint=new MapModels.Point(); oldPoint.lat=40; oldPoint.lng=116;
        ReflectionHelpers.setField(fragment,"self",oldPoint); provider.showFuzzArea(oldPoint);
        ((List<MapModels.Point>)ReflectionHelpers.getField(fragment,"visiblePoints")).add(oldPoint); overlay().setPoints(List.of(oldPoint));
        provider.setCamera(new MapProvider.CameraState(30,120,32,122,31,121,11,null)); fragment.onCameraIdle(provider.camera);
        ShadowLooper.idleMainLooper(450,TimeUnit.MILLISECONDS);
        Consumer<Bitmap> lateSnapshot=provider.snapshot; assertNotNull(lateSnapshot);
        MastodonAPIRequest<?> lateViewport=last(); assertTrue(lateViewport.getURL().getPath().endsWith("/presence"));
        MastodonAPIRequest<?> completedPresence=ApiExecution.requests.stream().filter(r->r.getURL().getPath().endsWith("/presence/me")).findFirst().orElseThrow();
        int generation=ReflectionHelpers.getField(fragment,"generation");
        fragment.stopService(); AlertDialog dialog=stopDialog(); assertNotNull(dialog);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        // AlertDialog queues its listener; enqueue the cached fix after that accepted stop intent.
        assertEquals(generation,(int)ReflectionHelpers.getField(fragment,"generation"));
        reply(completedPresence,new MapModels.Presence());
        assertNull("A delivered readSelf response is no longer an in-flight request",ReflectionHelpers.getField(fragment,"presenceRequest"));
        assertNotNull(ReflectionHelpers.getField(fragment,"locationRequest"));
        // Keep a separate read genuinely in flight: completed requests cannot be cancelled retroactively.
        ReflectionHelpers.callInstanceMethod(fragment,"readSelf"); MastodonAPIRequest<?> pendingPresence=last();
        assertNotSame(completedPresence,pendingPresence); assertSame(pendingPresence,ReflectionHelpers.getField(fragment,"presenceRequest"));
        assertFalse((Boolean)field(MastodonAPIRequest.class,"canceled").get(pendingPresence));
        ReflectionHelpers.setField(fragment,"providerState",new Bundle());
        assertEquals(0,presenceWrites());
        ShadowLooper.idleMainLooper(); MastodonAPIRequest<?> request=last();
        assertEquals("/api/v1/map/service/stop",request.getURL().getPath()); assertEquals(MapModels.Access.LOADING,access());
        assertTrue((Integer)ReflectionHelpers.getField(fragment,"generation")>generation);
        assertNull(ReflectionHelpers.getField(fragment,"locationRequest")); assertTrue((Boolean)field(MastodonAPIRequest.class,"canceled").get(lateViewport));
        assertTrue((Boolean)field(MastodonAPIRequest.class,"canceled").get(pendingPresence));
        assertNull(ReflectionHelpers.getField(fragment,"self")); assertNull(provider.fuzz); assertTrue(provider.rendered.isEmpty());
        assertNull(sources.get(sources.size()-1)); assertNull(snapshots.get(snapshots.size()-1));
        assertFalse((Boolean)ReflectionHelpers.getField(fragment,"snapshotBusy")); assertTrue(provider.pauses>0);
        MapModels.Settings result=stoppedSettings(); reply(request,result); ShadowLooper.idleMainLooper();
        assertSame(result,ReflectionHelpers.getField(fragment,"settings")); assertEquals(MapModels.Access.CONSENT,access());
        assertEquals(MapSheetState.Page.CONSENT,overlay().state().page()); assertTrue(overlay().state().consentRequired());
        assertFalse(overlay().canSubmitConsent()); assertNull(ReflectionHelpers.getField(fragment,"provider")); assertTrue(provider.destroyed);
        assertEquals(0,overlay().mapHost().getChildCount()); assertNull(ReflectionHelpers.getField(fragment,"providerState"));
        assertNull(ReflectionHelpers.getField(fragment,"lastCamera")); assertFalse(result.consent.accepted); assertTrue(result.anonymous);
        int count=ApiExecution.requests.size(),events=sources.size();
        lateSnapshot.accept(Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888));
        MapModels.PresenceList oldList=new MapModels.PresenceList(); oldList.points=List.of(oldPoint); reply(lateViewport,oldList);
        reply(completedPresence,new MapModels.Presence()); reply(pendingPresence,new MapModels.Presence());
        ShadowLooper.idleMainLooper(1,TimeUnit.SECONDS);
        assertEquals(count,ApiExecution.requests.size()); assertEquals(events,sources.size()); assertEquals(0,presenceWrites());
        assertTrue(((List<?>)ReflectionHelpers.getField(fragment,"visiblePoints")).isEmpty()); assertNull(fragment.getMapSampleView());
    }
    @Test public void networkFailureAndUnsupportedStopNeverChangeConsentOrFallbackToHide() throws Exception{
        for(int status:new int[]{-1,404,405,500,501}){
            fragment.refresh(); readyWithStop(); RecordingProvider provider=Providers.current; MastodonAPIRequest<?> request=confirmStop();
            int count=ApiExecution.requests.size(); fail(request,status);
            assertEquals(count,ApiExecution.requests.size()); assertSame(settings,ReflectionHelpers.getField(fragment,"settings"));
            assertTrue(settings.consent.accepted); assertEquals("public",settings.visibility); assertTrue(settings.visibilityConfirmed);
            assertEquals(MapModels.Access.ERROR,access()); assertFalse(provider.destroyed); assertFalse(overlay().state().consentRequired());
            assertEquals(0,presenceWrites());
        }
    }
    @Test public void hideOnlyStaleOrMalformedSuccessCannotClaimAFullStop() throws Exception{
        for(String invalid:new String[]{"consent","visibility","confirmed","active","point","capability","revision","version"}){
            fragment.refresh(); readyWithStop(); MastodonAPIRequest<?> request=confirmStop(); MapModels.Settings result=stoppedSettings();
            switch(invalid){
                case "consent" -> { result.consent.accepted=true; result.consent.acceptedVersion=MapModels.CONSENT_VERSION; }
                case "visibility" -> result.visibility="public";
                case "confirmed" -> result.visibilityConfirmed=true;
                case "active" -> result.active=true;
                case "point" -> result.point=new MapModels.Point();
                case "capability" -> result.capabilities=null;
                case "revision" -> result.settingsVersion=7;
                case "version" -> result.consent.version="map-presence-v1";
            }
            int count=ApiExecution.requests.size(); reply(request,result);
            assertEquals(invalid,MapModels.Access.ERROR,access()); assertEquals(count,ApiExecution.requests.size());
            assertSame(settings,ReflectionHelpers.getField(fragment,"settings")); assertTrue(settings.consent.accepted); assertEquals("public",settings.visibility);
        }
    }
    @Test public void missingStopCapabilityNeverSendsAStopOrChangesLegacyWithdrawal() throws Exception{
        accepted(); settings.babyVerified=true; settings.visibilityConfirmed=true; reply(last(),settings);
        int count=ApiExecution.requests.size(); fragment.stopService(); assertNull(stopDialog()); assertEquals(count,ApiExecution.requests.size());
        fragment.stopAppearance(); assertEquals("PUT",last().getMethod()); assertEquals("/api/v1/map/settings",last().getURL().getPath());
        assertEquals(Map.of("visibility","hidden"),body(last())); assertTrue(settings.consent.accepted);
    }
    @Test public void lateStopResponseAfterLeavingIsIgnoredUntilAnAuthoritativeReload() throws Exception{
        readyWithStop(); MastodonAPIRequest<?> request=confirmStop(); fragment.setTabVisible(false); int count=ApiExecution.requests.size();
        reply(request,stoppedSettings()); assertEquals(count,ApiExecution.requests.size()); assertTrue(settings.consent.accepted); assertEquals(MapModels.Access.LOADING,access());
        fragment.setTabVisible(true); assertEquals("GET",last().getMethod()); assertEquals("/api/v1/map/settings",last().getURL().getPath());
        reply(last(),stoppedSettings()); assertEquals(MapModels.Access.CONSENT,access()); assertNull(ReflectionHelpers.getField(fragment,"provider"));
    }
    @Test public void removingAnonymousToggleNeverForcesFalseInAnySettingsWrite() throws Exception{
        readyWithStop(); fragment.visibility("public"); assertFalse(body(last()).containsKey("anonymous"));
        settings.settingsVersion=8; reply(last(),settings); fragment.precision("5km"); assertFalse(body(last()).containsKey("anonymous"));
        settings.settingsVersion=9; reply(last(),settings); fragment.useDeviceLocation(); assertFalse(body(last()).containsKey("anonymous"));
        settings.settingsVersion=10; reply(last(),settings); MastodonAPIRequest<?> stop=confirmStop(); assertTrue(body(stop).isEmpty());
        assertTrue(settings.anonymous); assertEquals(0,presenceWrites());
    }
    @Test public void onShownReloadsPreviouslyHiddenSettingsAndServerExpiryRequiresVisibilityAgain() throws Exception{
        accepted(); settings.babyVerified=true; settings.visibilityConfirmed=true; settings.visibility="hidden"; reply(last(),settings);
        RecordingProvider previous=Providers.current; MapModels.Point old=new MapModels.Point();
        ((List<MapModels.Point>)ReflectionHelpers.getField(fragment,"visiblePoints")).add(old); providerRender(previous,List.of(old));
        int count=ApiExecution.requests.size(); ReflectionHelpers.callInstanceMethod(fragment,"onShown");
        assertEquals(count+1,ApiExecution.requests.size()); assertEquals("GET",last().getMethod()); assertEquals("/api/v1/map/settings",last().getURL().getPath());
        MapModels.Settings expired=expirySettings(false); reply(last(),expired);
        assertEquals(MapModels.Access.VISIBILITY,access()); assertEquals(MapSheetState.Page.VISIBILITY,overlay().state().page());
        assertSame(expired,ReflectionHelpers.getField(fragment,"settings")); assertEquals(8,expired.settingsVersion); assertTrue(expired.consent.accepted);
        assertTrue(previous.destroyed); assertTrue(previous.rendered.isEmpty()); assertTrue(((List<?>)ReflectionHelpers.getField(fragment,"visiblePoints")).isEmpty());
        assertNotSame(previous,Providers.current); assertEquals(35,Providers.current.camera.centerLat(),0.0001); assertEquals(105,Providers.current.camera.centerLng(),0.0001);
        assertTrue(Permissions.requests.isEmpty()); assertEquals(0,presenceWrites());
    }
    @Test public void capabilityLossAloneDoesNotInventAnExpiryOrResetConsent() throws Exception{
        readyWithStop(); ReflectionHelpers.callInstanceMethod(fragment,"onShown"); MapModels.Settings retained=expirySettings(true); reply(last(),retained);
        assertEquals(MapModels.Access.READY,access()); assertTrue(retained.visibilityConfirmed); assertTrue(retained.consent.accepted); assertEquals("hidden",retained.visibility);
        assertEquals(MapModels.Access.READY,MapModels.accessFor(retained)); assertFalse(MapModels.canStopService(retained));
    }
    @Test public void inflightSettingsRefreshAdoptsExpiryRevisionAndRejectsOldViewportPoints() throws Exception{
        readyWithStop(); RecordingProvider previous=Providers.current;
        previous.setCamera(new MapProvider.CameraState(30,120,32,122,31,121,11,null)); fragment.onCameraIdle(previous.camera);
        ShadowLooper.idleMainLooper(450,TimeUnit.MILLISECONDS);
        MastodonAPIRequest<?> viewport=last(); assertEquals("/api/v1/map/presence",viewport.getURL().getPath());
        fragment.refresh(); MastodonAPIRequest<?> refresh=last(); MapModels.Settings expired=expirySettings(false); reply(refresh,expired);
        MapModels.PresenceList old=new MapModels.PresenceList(); old.points=List.of(new MapModels.Point()); reply(viewport,old);
        assertEquals(MapModels.Access.VISIBILITY,access()); assertEquals(8,((MapModels.Settings)ReflectionHelpers.getField(fragment,"settings")).settingsVersion);
        assertTrue(previous.destroyed); assertTrue(((List<?>)ReflectionHelpers.getField(fragment,"visiblePoints")).isEmpty()); assertNull(ReflectionHelpers.getField(fragment,"self"));
        assertTrue(Permissions.requests.isEmpty()); assertEquals(0,presenceWrites());
    }
    private void providerRender(RecordingProvider provider,List<MapModels.Point> points){ provider.render(points); overlay().setPoints(points); }

    @Test public void sdkBackdropReplaysProviderMapIdentityAndInvalidatesOnExitAndLateCallback() throws Exception{
        assertNull(sources.get(0)); assertNull(snapshots.get(0));
        accepted(); settings.babyVerified=true; settings.visibilityConfirmed=true; reply(last(),settings);
        RecordingProvider provider=Providers.current;
        assertSame(provider.map,sources.get(sources.size()-1)); assertNotSame(provider.getView(),sources.get(sources.size()-1));
        ShadowLooper.idleMainLooper(350,TimeUnit.MILLISECONDS); assertNotNull(provider.snapshot);
        Bitmap bitmap=Bitmap.createBitmap(16,16,Bitmap.Config.ARGB_8888); provider.snapshot.accept(bitmap); ShadowLooper.idleMainLooper();
        assertSame(bitmap,snapshots.get(snapshots.size()-1));
        List<Bitmap> replay=new ArrayList<>(); fragment.setMapBackdropListener((source,snapshot)->{ assertSame(provider.map,source); replay.add(snapshot); });
        assertEquals(1,replay.size()); assertSame(bitmap,replay.get(0));
        fragment.setMapBackdropListener((source,snapshot)->{ sources.add(source); snapshots.add(snapshot); });
        FriendMapOverlay overlay=ReflectionHelpers.getField(fragment,"overlay");
        assertTrue((Boolean)ReflectionHelpers.getField(overlay,"hasSnapshot"));
        fragment.onCameraMove(); assertSame(provider.map,sources.get(sources.size()-1)); assertSame(bitmap,snapshots.get(snapshots.size()-1));
        assertTrue("Moving the camera must preserve panel glass as well as navigation glass",(Boolean)ReflectionHelpers.getField(overlay,"hasSnapshot"));
        fragment.setTabVisible(false); assertNull(sources.get(sources.size()-1)); assertNull(snapshots.get(snapshots.size()-1));
        assertFalse((Boolean)ReflectionHelpers.getField(overlay,"hasSnapshot"));
        int events=sources.size(); provider.snapshot.accept(bitmap); ShadowLooper.idleMainLooper(); assertEquals(events,sources.size());
        fragment.onDestroyView(); assertNull(sources.get(sources.size()-1)); assertNull(snapshots.get(snapshots.size()-1));
    }
    @Test public void cameraMoveKeepsLastSnapshotUntilTheProviderCanPublishAnother() throws Exception{
        accepted(); settings.babyVerified=true; settings.visibilityConfirmed=true; reply(last(),settings);
        RecordingProvider provider=Providers.current;
        ShadowLooper.idleMainLooper(350,TimeUnit.MILLISECONDS); Bitmap first=Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888); provider.snapshot.accept(first); ShadowLooper.idleMainLooper();
        fragment.onCameraMove(); assertSame(first,snapshots.get(snapshots.size()-1));
        fragment.onCameraIdle(provider.getCamera());
        assertSame(first,snapshots.get(snapshots.size()-1));
    }
    @Test public void cameraMotionCancelsDebounceAndRejectsAReadbackFromThePreviousIdle() throws Exception{
        accepted(); settings.babyVerified=true; settings.visibilityConfirmed=true; reply(last(),settings);
        RecordingProvider provider=Providers.current;
        fragment.onCameraMove();
        ReflectionHelpers.callInstanceMethod(fragment,"queryCurrentViewport");
        ShadowLooper.idleMainLooper(350,TimeUnit.MILLISECONDS);
        assertNull(provider.snapshot);

        fragment.onCameraIdle(provider.getCamera());
        ShadowLooper.idleMainLooper(350,TimeUnit.MILLISECONDS);
        Consumer<Bitmap> stale=provider.snapshot;
        assertNotNull(stale);
        fragment.onCameraMove();
        stale.accept(Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888)); ShadowLooper.idleMainLooper(350,TimeUnit.MILLISECONDS);
        assertNull(snapshots.get(snapshots.size()-1));
        assertSame(stale,provider.snapshot);

        fragment.onCameraIdle(provider.getCamera());
        ShadowLooper.idleMainLooper(350,TimeUnit.MILLISECONDS);
        assertNotSame(stale,provider.snapshot);
        Bitmap next=Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888);
        provider.snapshot.accept(next); ShadowLooper.idleMainLooper();
        assertSame(next,snapshots.get(snapshots.size()-1));
    }
    @Test public void aChangedSampleViewIsBoundBeforePublishingAndRejectsOldSnapshot() throws Exception{
        accepted(); settings.babyVerified=true; settings.visibilityConfirmed=true; reply(last(),settings);
        RecordingProvider provider=Providers.current;
        ShadowLooper.idleMainLooper(350,TimeUnit.MILLISECONDS);
        Consumer<Bitmap> old=provider.snapshot;
        assertNotNull(old);
        View replacement=new View(activity);
        provider.host.removeView(provider.map); provider.host.addView(replacement); provider.map=replacement;
        old.accept(Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888)); ShadowLooper.idleMainLooper();
        assertSame(replacement,sources.get(sources.size()-1));
        assertSame(replacement,ReflectionHelpers.getField(overlay(),"sampleSource"));
        assertNull(snapshots.get(snapshots.size()-1));
    }
    @Test public void snapshotTimeoutRejectsLateBitmapAndPreservesPublishedSnapshot() throws Exception{
        accepted(); settings.babyVerified=true; settings.visibilityConfirmed=true; reply(last(),settings);
        ShadowLooper.idleMainLooper(350,TimeUnit.MILLISECONDS); Consumer<Bitmap> late=Providers.current.snapshot;
        Bitmap first=Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888); late.accept(first); ShadowLooper.idleMainLooper();
        fragment.onCameraIdle(Providers.current.getCamera()); ShadowLooper.idleMainLooper(350,TimeUnit.MILLISECONDS); late=Providers.current.snapshot;
        ShadowLooper.idleMainLooper(2600,TimeUnit.MILLISECONDS);
        assertNotNull(snapshots.get(snapshots.size()-1));
        int events=sources.size(); late.accept(Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888)); ShadowLooper.idleMainLooper(); assertEquals(events,sources.size());
    }
    private static final MapProvider.CameraState LOCAL=new MapProvider.CameraState(31.211,121.501,31.212,121.502,31.2115,121.5015,14,null);
    private JsonObject syncBody(MastodonAPIRequest<?> call) throws Exception{
        assertEquals("POST",call.getMethod());assertEquals("/api/v1/map/sync",call.getURL().getPath());
        assertTrue(call.isSensitiveRequest());
        return (JsonObject)field(MastodonAPIRequest.class,"requestBody").get(call);
    }
    private MapSync.Reply syncReply(MastodonAPIRequest<?> call,String state,int count,long valid) throws Exception{
        JsonObject data=syncBody(call);MapSync.Reply out=new MapSync.Reply();
        out.settingsVersion=7;out.validForMs=valid;out.tiles=new ArrayList<>();
        MapSync.Tile tile=null;
        for(var ref:data.getAsJsonArray("tiles")){
            MapSync.Tile item=new MapSync.Tile();item.state=state;item.key=ref.getAsJsonObject().get("key").getAsString();
            item.token="opaque";item.complete=true;item.points=new ArrayList<>();out.tiles.add(item);
            String[] parts=item.key.split("/");double span=180.0/(1<<Integer.parseInt(parts[0]));
            if(Integer.parseInt(parts[1])==(int)((LOCAL.centerLng()+180)/span) && Integer.parseInt(parts[2])==(int)((LOCAL.centerLat()+90)/span)) tile=item;
        }
        assertNotNull(tile);
        for(int i=0;i<count;i++){
            MapModels.Point p=new MapModels.Point();p.id=String.valueOf(i+1);p.lat=LOCAL.centerLat();p.lng=LOCAL.centerLng();p.precisionLevel="1km";
            p.account=new MapModels.Account();p.account.id=p.id;p.account.username="synthetic"+p.id;tile.points.add(p);
        }
        return out;
    }
    private MastodonAPIRequest<?> beginSync() throws Exception{ return beginSync(false); }
    private MastodonAPIRequest<?> beginSync(boolean enhanced) throws Exception{
        accepted(); settings.visibility="hidden";settings.babyVerified=true; settings.visibilityConfirmed=true;
        settings.capabilities=new MapModels.Capabilities();settings.capabilities.canStopService=true;settings.capabilities.mapSync=1;
        if(enhanced) settings.capabilities.mapFeatures=1;
        reply(last(),settings);
        assertEquals(1,ApiExecution.requests.size());
        Providers.current.setCamera(LOCAL);fragment.onCameraIdle(LOCAL);
        ShadowLooper.idleMainLooper(1700,TimeUnit.MILLISECONDS);
        assertEquals("open",syncBody(last()).get("intent").getAsString());
        return last();
    }
    private MapModels.Group overview(long ttl) throws Exception{ return overview(ttl,5000); }
    private MapModels.Group overview(long ttl,int count) throws Exception{
        var call=beginSync(true);var reply=syncReply(call,"overview",0,ttl);
        var first=reply.tiles.get(0);MapModels.Group group=new MapModels.Group();
        group.key=first.key;group.lat=LOCAL.centerLat();group.lng=LOCAL.centerLng();group.count=count;group.exact=true;
        first.groups=List.of(group);reply(call,reply);
        assertTrue(Providers.current.rendered.isEmpty());
        assertEquals(count,((MapProvider.Overview)ReflectionHelpers.getField(overlay(),"overview")).people());
        return group;
    }
    @Test public void overviewIsLocalUntilOpenedAndPrivatePagesDoNotPolluteTheMap() throws Exception{
        var group=overview(60_000,7);int before=ApiExecution.requests.size();
        for(int i=0;i<12;i++){
            fragment.onCameraMove(); fragment.onCameraIdle(LOCAL);ShadowLooper.idleMainLooper(500,TimeUnit.MILLISECONDS);
        }
        assertEquals(before,ApiExecution.requests.size());fragment.onOverviewClick(group);
        var call=last();assertEquals("members",syncBody(call).get("intent").getAsString());
        var page=syncReply(call,"replace",5,30_000);page.tiles.get(0).nextCursor="next";page.tiles.get(0).complete=false;
        reply(call,page);assertNotNull(ReflectionHelpers.getField(overlay(),"memberPage"));
        var person=page.tiles.get(0).points.get(0);assertTrue(fragment.canInteract(person));
        fragment.focus(person);assertEquals(LOCAL,Providers.current.getCamera());
        fragment.overviewPage(true);var second=last();assertEquals("next",syncBody(second).get("cursor").getAsString());
        fragment.overviewPage(true);assertSame(second,last());
        var next=syncReply(second,"replace",2,10_000);
        for(var point:next.tiles.get(0).points) point.id=point.account.id="1"+point.id;
        reply(second,next);assertFalse(fragment.canInteract(person));assertTrue(fragment.canInteract(next.tiles.get(0).points.get(0)));
        assertTrue(Providers.current.rendered.isEmpty());assertEquals(0,presenceWrites());
        fragment.overviewPage(false);assertEquals("members",syncBody(last()).get("intent").getAsString());
        var late=last();fragment.closeOverviewPage();reply(late,page);
        assertNull(ReflectionHelpers.getField(overlay(),"memberPage"));assertNull(ReflectionHelpers.getField(fragment,"members"));
    }
    @Test public void emptyAreaExpiresWithoutPollingOrStillReportingZero() throws Exception{
        var open=beginSync(true); reply(open,syncReply(open,"replace",0,10_000));
        assertTrue((Boolean)ReflectionHelpers.getField(overlay(),"complete"));
        ShadowLooper.idleMainLooper(12,TimeUnit.SECONDS);
        assertSame(open,last()); assertFalse((Boolean)ReflectionHelpers.getField(overlay(),"complete"));
        assertFalse((Boolean)ReflectionHelpers.getField(overlay(),"loading"));
        fragment.refresh(); assertEquals("refresh",syncBody(last()).get("intent").getAsString());
    }
    @Test public void steadyPageProgressCanExceedThirtySecondsButNeverTheFirstLease() throws Exception{
        var call=beginSync(true);
        for(int n=0;n<8;n++){
            ShadowLooper.idleMainLooper(4,TimeUnit.SECONDS);
            assertFalse((Boolean)field(MastodonAPIRequest.class,"canceled").get(call));
            var result=syncReply(call,"replace",1,60_000); var block=result.tiles.get(0);
            block.points.get(0).account.id=block.points.get(0).id=String.valueOf(n+1);
            if(n<7){ block.complete=false; block.nextCursor="page"+n; }
            else block.snapshotToken="complete_snapshot";
            reply(call,result);call=last();
            if(n<7) assertTrue(Providers.current.rendered.isEmpty());
        }
        assertEquals(8,Providers.current.rendered.size());
        ShadowLooper.idleMainLooper(30,TimeUnit.SECONDS);
        assertTrue(Providers.current.rendered.isEmpty());
    }
    @Test public void memberPageRejectsRepeatedIdsAcrossWindows() throws Exception{
        var group=overview(60_000,4); fragment.onOverviewClick(group);
        var page=syncReply(last(),"replace",2,30_000);page.tiles.get(0).nextCursor="next";page.tiles.get(0).complete=false;
        reply(last(),page); fragment.overviewPage(true); reply(last(),syncReply(last(),"replace",2,30_000));
        assertNull(ReflectionHelpers.getField(fragment,"members")); assertNull(ReflectionHelpers.getField(overlay(),"memberPage"));
        assertEquals("open",syncBody(last()).get("intent").getAsString());
    }
    @Test public void memberPageRejectsAnAccumulatedCountAboveTheAuthorizedGroup() throws Exception{
        var group=overview(60_000,3); fragment.onOverviewClick(group);
        var page=syncReply(last(),"replace",2,30_000);page.tiles.get(0).nextCursor="next";page.tiles.get(0).complete=false;
        reply(last(),page); fragment.overviewPage(true); var second=syncReply(last(),"replace",2,30_000);
        for(var p:second.tiles.get(0).points) p.id=p.account.id="4"+p.id;
        reply(last(),second); assertNull(ReflectionHelpers.getField(fragment,"members"));
        assertEquals("open",syncBody(last()).get("intent").getAsString());
    }
    @Test public void aLongRunOfEmptyMemberWindowsCanContinueOnDemand() throws Exception{
        var group=overview(60_000,1); fragment.onOverviewClick(group);
        for(int n=0;n<5;n++){
            var page=syncReply(last(),"replace",0,30_000);page.tiles.get(0).nextCursor="skip"+n;page.tiles.get(0).complete=false;
            reply(last(),page);
        }
        var stopped=last(); assertNotNull(ReflectionHelpers.getField(overlay(),"memberPage"));
        fragment.overviewPage(true); assertNotSame(stopped,last());
        assertEquals("skip4",syncBody(last()).get("cursor").getAsString());
        var result=syncReply(last(),"replace",1,30_000);reply(last(),result);
        assertTrue(fragment.canInteract(result.tiles.get(0).points.get(0)));assertEquals(0,presenceWrites());
    }
    @Test public void renewalInvalidatesGroupAndInFlightMemberBodyWhileStationary() throws Exception{
        var group=overview(10_000);fragment.onOverviewClick(group);var members=last();
        ShadowLooper.idleMainLooper(8_200,TimeUnit.MILLISECONDS);var check=last();
        assertEquals("check",syncBody(check).get("intent").getAsString());reply(check,syncReply(check,"invalidate",0,10_000));
        assertTrue((Boolean)field(MastodonAPIRequest.class,"canceled").get(members));
        reply(members,syncReply(members,"replace",1,20_000));assertNull(ReflectionHelpers.getField(overlay(),"memberPage"));
        var current=last();fragment.onOverviewClick(group);assertSame(current,last());assertEquals("open",syncBody(current).get("intent").getAsString());
    }
    @Test public void coarseReadsTimeOutAndDelayedResultsDoNotResurrectTheList() throws Exception{
        var old=beginSync(true);ShadowLooper.idleMainLooper(31,TimeUnit.SECONDS);
        assertTrue((Boolean)field(MastodonAPIRequest.class,"canceled").get(old));
        fragment.refresh();var current=last();assertNotSame(old,current);
        reply(old,syncReply(old,"replace",4,60_000));assertTrue(Providers.current.rendered.isEmpty());
        reply(current,syncReply(current,"replace",2,60_000));assertEquals(2,Providers.current.rendered.size());
        assertTrue(Permissions.requests.size()<=1);assertEquals(0,presenceWrites());
    }
    @Test public void manualPatchRetainsPeersAndRefreshNeverRequestsALocation() throws Exception{
        var first=beginSync(true);var snapshot=syncReply(first,"replace",64,60_000);reply(first,snapshot);
        var retained=snapshot.tiles.get(0).points.get(1);int permissions=Permissions.requests.size();
        fragment.refresh();var patch=syncReply(last(),"patch",1,60_000);patch.tiles.get(0).token="newversion";
        patch.tiles.get(0).points.get(0).account.displayName="changed";reply(last(),patch);
        assertEquals(64,Providers.current.rendered.size());assertSame(retained,Providers.current.rendered.get(1));
        assertEquals("changed",Providers.current.rendered.get(0).account.displayName);
        assertEquals(permissions,Permissions.requests.size());assertEquals(0,presenceWrites());
    }
    @Test public void memoryPressureCancelsAPageAndCannotRestoreAStaleDetail() throws Exception{
        var group=overview(60_000);fragment.onOverviewClick(group);var call=last();
        fragment.onLowMemory();reply(call,syncReply(call,"replace",5,60_000));
        assertNull(ReflectionHelpers.getField(overlay(),"memberPage"));assertTrue(Providers.current.rendered.isEmpty());
        assertEquals(0,presenceWrites());
    }
    @Test public void coldFailureAllowsOnlyAnExplicitRetractionWithoutASnapshot() throws Exception{
        fail(last(),503);assertEquals(MapModels.Access.ERROR,access());assertNull(Providers.current);
        fragment.stopAppearance();assertEquals("PUT",last().getMethod());assertEquals(Map.of("visibility","hidden"),body(last()));
        assertTrue(((MapRequest<?>)last()).isSafetyWithdrawal());assertEquals(0,presenceWrites());
        settings.visibility="hidden";reply(last(),settings);assertEquals(MapModels.Access.CONSENT,access());
    }
    @Test public void narrowingOrKeepingVisibilityDoesNotReplaceExistingPosition() throws Exception{
        grantLocation();accepted();settings.babyVerified=true;settings.visibilityConfirmed=true;settings.active=true;
        settings.point=new MapModels.Point();settings.point.lat=30;settings.point.lng=110;
        settings.capabilities=new MapModels.Capabilities();settings.capabilities.mapSync=1;settings.capabilities.canChooseVisibility=true;
        reply(last(),settings);ShadowLooper.idleMainLooper();assertEquals(0,presenceWrites());
        fragment.visibility("friends");var change=last();settings.visibility="friends";settings.settingsVersion++;
        reply(change,settings);ShadowLooper.idleMainLooper();assertEquals(0,presenceWrites());
        fragment.visibility("friends");settings.settingsVersion++;reply(last(),settings);ShadowLooper.idleMainLooper();assertEquals(0,presenceWrites());
    }
    @Test public void identityChangeDuringPinRequiresAuthoritativeSettingsNotLegacyViewport() throws Exception{
        var call=beginSync(true);reply(call,syncReply(call,"replace",3,60_000));
        settings.visibility="public";settings.canChooseLocation=true;fragment.beginPin();
        sessions.get(accountId).invalidateMapVisibility();assertEquals("/api/v1/map/settings",last().getURL().getPath());
        fragment.onCameraIdle(LOCAL);ShadowLooper.idleMainLooper(500,TimeUnit.MILLISECONDS);
        assertEquals("/api/v1/map/settings",last().getURL().getPath());assertTrue(Providers.current.rendered.isEmpty());
        assertFalse(ApiExecution.requests.stream().anyMatch(c->c.getURL().getPath().endsWith("/presence")));
    }
    @Test public void twentyCoveredCameraMovesAndFiveTabsIssueNoAdditionalRequests() throws Exception{
        MastodonAPIRequest<?> call=beginSync();reply(call,syncReply(call,"replace",137,60_000));
        assertEquals(137,Providers.current.rendered.size());int before=ApiExecution.requests.size();
        for(int i=0;i<20;i++){
            fragment.onCameraMove();fragment.onCameraIdle(LOCAL);ShadowLooper.idleMainLooper(450,TimeUnit.MILLISECONDS);
        }
        for(int i=0;i<5;i++){
            fragment.setTabVisible(false);assertTrue(Providers.current.rendered.isEmpty());
            assertNull(sources.get(sources.size()-1));fragment.setTabVisible(true);
            ShadowLooper.idleMainLooper(450,TimeUnit.MILLISECONDS);assertEquals(137,Providers.current.rendered.size());
        }
        assertEquals(before,ApiExecution.requests.size());assertEquals(0,presenceWrites());
        Bundle saved=new Bundle();fragment.onSaveInstanceState(saved);assertFalse(saved.containsKey("map_sdk_state"));
    }
    @Test public void manualRefreshCoalescesAndOnlyPublishesCompleteReplacement() throws Exception{
        MastodonAPIRequest<?> call=beginSync();reply(call,syncReply(call,"replace",1,60_000));
        grantLocation();int before=ApiExecution.requests.size();fragment.refresh();fragment.refresh();
        assertEquals(before+1,ApiExecution.requests.size());assertEquals("refresh",syncBody(last()).get("intent").getAsString());
        assertEquals(1,Providers.current.rendered.size());assertEquals(0,presenceWrites());
        reply(last(),syncReply(last(),"unchanged",0,60_000));assertEquals(1,Providers.current.rendered.size());
        fragment.refresh();MapSync.Reply page=syncReply(last(),"replace",200,60_000);
        page.tiles.get(0).complete=false;page.tiles.get(0).nextCursor="next";reply(last(),page);
        assertEquals("page",syncBody(last()).get("intent").getAsString());assertTrue(Providers.current.rendered.isEmpty());
        MapSync.Reply rest=syncReply(last(),"replace",101,60_000);
        for(MapModels.Point p:rest.tiles.get(0).points) p.id=p.account.id=String.valueOf(200+Integer.parseInt(p.id));
        reply(last(),rest);assertEquals(301,Providers.current.rendered.size());assertEquals(0,presenceWrites());
        assertEquals(LOCAL,Providers.current.camera);
    }
    @Test public void revokedDetailsAndLateChecksCannotReappearAfterExpiryOrLeaving() throws Exception{
        var call=beginSync();MapSync.Reply data=syncReply(call,"replace",1,10_000);reply(call,data);
        MapModels.Point old=data.tiles.get(0).points.get(0);fragment.onMarkerClick(old);
        assertEquals(MapSheetState.Page.PERSON,overlay().state().page());assertSame(old,Providers.current.fuzz);
        ShadowLooper.idleMainLooper(8200,TimeUnit.MILLISECONDS);
        var check=last();assertEquals("check",syncBody(check).get("intent").getAsString());
        fail(check,503);assertEquals(1,Providers.current.rendered.size());
        ShadowLooper.idleMainLooper(2000,TimeUnit.MILLISECONDS);
        assertTrue(Providers.current.rendered.isEmpty());assertNull(Providers.current.fuzz);
        assertNotEquals(MapSheetState.Page.PERSON,overlay().state().page());
        fragment.onMarkerClick(old);assertNotEquals(MapSheetState.Page.PERSON,overlay().state().page());
        fragment.refresh();var retry=last();fragment.setTabVisible(false);
        reply(retry,syncReply(retry,"replace",1,60_000));assertTrue(Providers.current.rendered.isEmpty());
        assertEquals(0,presenceWrites());
    }
    @Test public void invalidationClearsBeforeReloadAndNeverFallsBackToLegacy() throws Exception{
        var call=beginSync();reply(call,syncReply(call,"replace",1,10_000));
        ShadowLooper.idleMainLooper(8200,TimeUnit.MILLISECONDS);var check=last();
        reply(check,syncReply(check,"invalidate",0,10_000));assertTrue(Providers.current.rendered.isEmpty());
        assertEquals("open",syncBody(last()).get("intent").getAsString());
        fail(last(),500);ShadowLooper.idleMainLooper(1,TimeUnit.SECONDS);
        assertFalse(ApiExecution.requests.stream().anyMatch(c->c.getURL().getPath().endsWith("/presence")));
        assertEquals(0,presenceWrites());
    }
    @Test public void switchingAwayDuringAPageClearsAndRejectsItsLateReply() throws Exception{
        var call=beginSync();MapSync.Reply page=syncReply(call,"replace",1,60_000);
        page.tiles.get(0).complete=false;page.tiles.get(0).nextCursor="page2";reply(call,page);
        var old=last();assertTrue(Providers.current.rendered.isEmpty());
        sessions.get(accountId).deactivateContentAccess();reply(old,syncReply(old,"replace",0,60_000));
        assertTrue(Providers.current.rendered.isEmpty());assertNull(fragment.getMapSampleView());
        assertTrue((Boolean)field(MastodonAPIRequest.class,"canceled").get(old));
    }
    @Test public void visibilityMutationWhileHiddenDoesNotReuseTheOldSnapshot() throws Exception{
        var call=beginSync();reply(call,syncReply(call,"replace",1,60_000));
        fragment.setTabVisible(false);sessions.get(accountId).invalidateMapVisibility();fragment.setTabVisible(true);
        assertEquals("/api/v1/map/settings",last().getURL().getPath());assertTrue(Providers.current.rendered.isEmpty());
    }
    @Test public void anExistingPinnedPointIsNotOverwrittenOnFirstEntry() throws Exception{
        grantLocation();accepted();settings.babyVerified=true;settings.visibilityConfirmed=true;settings.locationMode="pinned";
        reply(last(),settings);MapModels.Presence presence=new MapModels.Presence();presence.active=true;
        presence.point=new MapModels.Point();presence.point.lat=40;presence.point.lng=116;reply(last(),presence);
        ShadowLooper.idleMainLooper();assertEquals(0,presenceWrites());assertEquals(31.25,Providers.current.camera.centerLat(),0.0001);
    }
    @Test public void firstDragRejectsLateAutomaticLocationAndDoesNotRecenterOrPublish() throws Exception{
        grantLocation();accepted();settings.babyVerified=true;settings.visibilityConfirmed=true;
        settings.capabilities=new MapModels.Capabilities();settings.capabilities.mapSync=1;reply(last(),settings);
        fragment.onMapGesture();Providers.current.setCamera(LOCAL);fragment.onCameraIdle(LOCAL);
        ShadowLooper.idleMainLooper(500,TimeUnit.MILLISECONDS);assertEquals(LOCAL,Providers.current.camera);
        assertEquals(0,presenceWrites());assertEquals("open",syncBody(last()).get("intent").getAsString());
    }
    @Test public void locateOnlyCentersAndExplicitActionCanPublish() throws Exception{
        grantLocation();accepted();settings.babyVerified=true;settings.visibilityConfirmed=true;reply(last(),settings);
        MapModels.Presence presence=new MapModels.Presence();presence.active=true;presence.point=new MapModels.Point();reply(last(),presence);
        ShadowLooper.idleMainLooper();fragment.locate();ShadowLooper.idleMainLooper();assertEquals(0,presenceWrites());
        fragment.publishLocation();ShadowLooper.idleMainLooper();assertEquals(1,presenceWrites());
    }
    @Test public void legacyLimitMeansPartialNotExactlyOneHundred() throws Exception{
        accepted();settings.babyVerified=true;settings.visibilityConfirmed=true;reply(last(),settings);
        Providers.current.setCamera(LOCAL);fragment.onCameraIdle(LOCAL);ShadowLooper.idleMainLooper(450,TimeUnit.MILLISECONDS);
        MapModels.PresenceList result=new MapModels.PresenceList();result.clusters=List.of();result.points=new ArrayList<>();
        for(int i=1;i<=100;i++){
            MapModels.Point p=new MapModels.Point();p.id=""+i;p.lat=LOCAL.centerLat();p.lng=LOCAL.centerLng();p.anonymous=true;p.precisionLevel="1km";result.points.add(p);
        }
        reply(last(),result);assertEquals(100,Providers.current.rendered.size());assertFalse((Boolean)ReflectionHelpers.getField(overlay(),"complete"));
    }
    @Implements(android.app.Fragment.class) public static class Permissions{
        static final List<String[]> requests=new ArrayList<>();
        @Implementation public void requestPermissions(String[] permissions,int requestCode){
            assertEquals(7041,requestCode); requests.add(permissions.clone());
        }
    }
    @Implements(MastodonAPIRequest.class) public static class ApiExecution{
        static final List<MastodonAPIRequest<?>> requests=new ArrayList<>();
        @RealObject MastodonAPIRequest<?> request;
        @Implementation public MastodonAPIRequest<?> exec(String accountId){ requests.add(request); return request; }
    }
    @Implements(MapProviderRegistry.class) public static class Providers{
        static RecordingProvider current;
        @Implementation public static List<String> available(){ return List.of("baidu"); }
        @Implementation public static MapProvider create(Context context,String id){ return current=new RecordingProvider(context); }
    }
    private static final class RecordingProvider implements MapProvider{
        final FrameLayout host; View map; CameraState camera; Consumer<Bitmap> snapshot;
        final List<MapModels.Point> rendered=new ArrayList<>(); MapModels.Point fuzz; boolean destroyed; int pauses;
        RecordingProvider(Context context){ host=new FrameLayout(context); map=new View(context); host.addView(map); }
        public View getView(){ return host; } public View getSampleSource(){ return map; }
        public void initialize(Listener listener){ listener.onMapReady(); }
        public void setCamera(CameraState value){ camera=value; } public CameraState getCamera(){ return camera; }
        public void render(List<MapModels.Point> points){ rendered.clear(); rendered.addAll(points); }
        public void clear(){ rendered.clear(); } public void destroy(){ destroyed=true; rendered.clear(); fuzz=null; }
        public void showFuzzArea(MapModels.Point point){ fuzz=point; } public void onPause(){ pauses++; }
        public void requestSnapshot(Consumer<Bitmap> callback){ snapshot=callback; }
    }
}
