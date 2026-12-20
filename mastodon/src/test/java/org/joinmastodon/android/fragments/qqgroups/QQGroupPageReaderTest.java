package org.joinmastodon.android.fragments.qqgroups;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.util.Log;
import android.view.View;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.widget.FrameLayout;

import androidx.webkit.Navigation;
import androidx.webkit.NavigationListener;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import com.google.gson.Gson;

import org.joinmastodon.android.CompatibilityTestApplication;
import org.joinmastodon.android.api.requests.qqgroups.QQGroupRequest;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.RealObject;
import org.robolectric.shadows.ShadowLog;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.shadows.ShadowWebView;

import java.lang.reflect.InvocationHandler;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=28,application=CompatibilityTestApplication.class,shadows={QQGroupPageReaderTest.LayoutWebView.class,
		QQGroupPageReaderTest.Features.class,QQGroupPageReaderTest.HistoryCallbacks.class})
@LooperMode(LooperMode.Mode.PAUSED)
public class QQGroupPageReaderTest{
	private static boolean supportsHistory;
	private static NavigationListener navigationListener;

	@Implements(WebViewFeature.class) public static class Features{
		@Implementation public static boolean isFeatureSupported(String name){
			return supportsHistory && WebViewFeature.NAVIGATION_LISTENER.equals(name);
		}
	}

	@Implements(WebViewCompat.class) public static class HistoryCallbacks{
		@Implementation public static void addNavigationListener(WebView view,NavigationListener listener){
			assertNull(navigationListener);
			navigationListener=listener;
		}
		@Implementation public static void removeNavigationListener(WebView view,NavigationListener listener){
			assertSame(navigationListener,listener);
			navigationListener=null;
		}
	}

	private static InvocationHandler page(){
		return new InvocationHandler(){
			private Object peer;
			@Override public Object invoke(Object proxy,java.lang.reflect.Method method,Object[] args) throws Exception{
				assertEquals("getOrCreatePeer",method.getName());
				if(peer==null) peer=((Callable<?>)args[0]).call();
				return peer;
			}
		};
	}

	private static Navigation navigation(InvocationHandler page,String url,boolean sameDocument){
		return Navigation.forInvocationHandler((proxy,method,args)->switch(method.getName()){
			case "getOrCreatePeer" -> ((Callable<?>)args[0]).call();
			case "getUrl" -> url;
			case "getPage" -> page;
			case "isSameDocument" -> sameDocument;
			case "didCommit" -> true;
			case "didCommitErrorPage" -> false;
			default -> throw new AssertionError(method.getName());
		});
	}

	@Implements(WebView.class)
	public static class LayoutWebView extends ShadowWebView{
		@RealObject private WebView view;
		private int loads,visualRequests;
		private boolean failVisual;
		private String seenUrl;
		private WebView.VisualStateCallback visual;

		void changeLocation(String url){ seenUrl=url; }
		int navigationCount(){ return loads; }

		@Implementation @Override protected String getUrl(){ return seenUrl==null ? super.getUrl() : seenUrl; }

		@Implementation protected void postVisualStateCallback(long id,WebView.VisualStateCallback callback){
			visualRequests++;
			if(failVisual) throw new IllegalStateException("Synthetic unavailable visual commit");
			visual=callback;
		}

		@Implementation protected boolean setFrame(int left,int top,int right,int bottom){
			ReflectionHelpers.setField(view,"mLeft",left);
			ReflectionHelpers.setField(view,"mTop",top);
			ReflectionHelpers.setField(view,"mRight",right);
			ReflectionHelpers.setField(view,"mBottom",bottom);
			return true;
		}

		@Implementation @Override protected void loadUrl(String url){
			loads++;
			super.loadUrl(url);
		}
	}
	private static final String URL="https://qun.qq.com/universal-share/share?authKey=FixtureAuth&busi_data=FixtureBusi&data=FixtureData&tempid=h5_group_info";
	private static final String BODY="""
			{"state":"ready","name":"Synthetic group","group_number":"12345678","member_count":0}
			""";
	private ActivityController<Activity> activity;
	private FrameLayout host;
	private View surface;
	private QQGroupPageReader reader;
	private Listener listener;

	@Before public void mount(){
		supportsHistory=false;
		navigationListener=null;
		activity=Robolectric.buildActivity(Activity.class).setup().visible();
		host=new FrameLayout(activity.get());
		surface=new View(activity.get());
		surface.setBackgroundColor(Color.WHITE);
		host.addView(surface,new FrameLayout.LayoutParams(-1,-1));
		activity.get().setContentView(host);
		layout();
		listener=new Listener();
		reader=new QQGroupPageReader(host,invite(),listener,new QQGroupReadDiagnostic());
	}

	@After public void cleanUp(){
		ShadowLog.setLoggable(QQGroupReadDiagnostic.TAG,Log.INFO);
		reader.close();
		activity.pause().stop().destroy();
	}

	@Test public void webViewUsesOneNormalUrlWithoutHeadersAndRemainsBelowNativeSurface(){
		ShadowLog.setLoggable(QQGroupReadDiagnostic.TAG,Log.INFO);
		WebView web=open();
		ShadowWebView observed=shadowOf(web);
		assertEquals(URL,observed.getLastLoadedUrl());
		assertNull(observed.getLastAdditionalHttpHeaders());
		assertNull(observed.getLastLoadDataWithBaseURL());
		assertEquals(Color.WHITE,((ColorDrawable)surface.getBackground()).getColor());
		assertTrue(web.isAttachedToWindow());
		assertEquals(View.VISIBLE,web.getVisibility());
		assertTrue(web.getSettings().getJavaScriptEnabled());
		assertFalse(web.getSettings().getAllowFileAccess());
		assertFalse(web.getSettings().getAllowContentAccess());
		assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS,web.getImportantForAccessibility());
		assertNull(observed.getLastEvaluatedJavascriptCallback());

		commit(web);
		assertTrue(observed.getLastEvaluatedJavascript().contains(org.json.JSONObject.quote(URL)));
		assertTrue(observed.getLastEvaluatedJavascript().contains("const diagnostic = false;"));
		for(int i=0;i<22 && !listener.settled;i++){
			observed.getLastEvaluatedJavascriptCallback().onReceiveValue(BODY);
			ShadowLooper.idleMainLooper(350,TimeUnit.MILLISECONDS);
		}
		assertTrue("settled="+listener.settled+", deliveries="+listener.deliveries+", failures="+listener.failures
				+", observed="+listener.data+", uptime="+android.os.SystemClock.uptimeMillis(),listener.settled);
		assertEquals(Integer.valueOf(0),listener.data.memberCount());
		assertEquals(0,listener.failures);
		assertEquals(1,((LayoutWebView)observed).loads);
		assertEquals(URL,observed.getLastLoadedUrl());
		assertSame(surface,host.getChildAt(0));
		assertEquals(1,host.getChildCount());
		assertTrue(observed.wasDestroyCalled());
		assertTrue(diagnostics().isEmpty());
	}

	private static void poll(WebView web,String value){
		var observed=shadowOf(web);
		assertFalse(observed.wasDestroyCalled());
		observed.getLastEvaluatedJavascriptCallback().onReceiveValue(value);
		ShadowLooper.idleMainLooper(350,TimeUnit.MILLISECONDS);
	}

	@Test public void placeholderBeforeFinishAndLateDataSettleOnOneNavigation(){
		ShadowLog.setLoggable(QQGroupReadDiagnostic.TAG,Log.DEBUG);
		WebView web=open();
		var observed=shadowOf(web);
		var client=observed.getWebViewClient();
		client.onPageStarted(web,URL,null);
		client.onPageCommitVisible(web,URL);
		ShadowLooper.idleMainLooper();
		for(int i=0;i<12;i++) poll(web,"{\"state\":\"loading\",\"diagnostic\":\"number_pending\"}");
		assertEquals(0,listener.deliveries);
		for(int i=0;i<18;i++) poll(web,BODY);
		assertFalse(listener.settled);
		client.onPageFinished(web,URL);
		for(int i=0;i<8;i++) poll(web,BODY);
		assertFalse(listener.settled);
		String complete=BODY.replace(":0}",":24}");
		for(int i=0;i<13 && !listener.settled;i++) poll(web,complete);
		assertTrue(listener.settled);
		assertEquals(Integer.valueOf(24),listener.data.memberCount());
		assertEquals(1,((LayoutWebView)observed).loads);
		assertEquals(0,listener.failures);
		var trace=checkedTrace();
		assertEquals(1,trace.stream().filter(s->s.endsWith("phase=dom_waiting reason=number_pending")).count());
		assertTrue(trace.stream().anyMatch(s->s.endsWith("phase=document_finished")));
	}

	@Test public void transientMissingIdentityRevokesPartialResultAndRestartsQuietWindowWithoutDiagnostics(){
		ShadowLog.setLoggable(QQGroupReadDiagnostic.TAG,Log.INFO);
		WebView web=open();
		commit(web);
		for(int i=0;i<16;i++) poll(web,BODY);
		assertNotNull(listener.data);
		poll(web,"{\"state\":\"loading\"}");
		assertEquals(1,listener.resets);
		assertNull(listener.data);
		for(int i=0;i<12;i++) poll(web,BODY);
		assertFalse(listener.settled);
		String fresh=BODY.replace("Synthetic group","Updated group");
		for(int i=0;i<9 && !listener.settled;i++) poll(web,fresh);
		assertTrue(listener.settled);
		assertEquals("Updated group",listener.data.name());
		assertEquals(1,((LayoutWebView)shadowOf(web)).loads);
		assertEquals(0,listener.failures);
		assertTrue(diagnostics().isEmpty());
	}

	@Test public void deadlineCannotSettleTheLastGoodSnapshotWhileIdentityIsMissing(){
		ShadowLog.setLoggable(QQGroupReadDiagnostic.TAG,Log.DEBUG);
		WebView web=open();
		commit(web);
		for(int i=0;i<51;i++) poll(web,"{\"state\":\"loading\"}");
		for(int i=0;i<5;i++) poll(web,BODY);
		poll(web,"{\"state\":\"loading\",\"diagnostic\":\"number_missing\"}");
		ShadowLooper.idleMainLooper(2,TimeUnit.SECONDS);
		assertEquals(1,listener.resets);
		assertNull(listener.data);
		assertFalse(listener.settled);
		assertEquals(1,listener.failures);
		assertTrue(checkedTrace().stream().anyMatch(s->s.endsWith("phase=read_deadline reason=number_missing")));
		assertTrue(shadowOf(web).wasDestroyCalled());
	}

	@Test public void newSingleSampleNearDeadlineDoesNotCountAsStable(){
		WebView web=open();
		commit(web);
		for(int i=0;i<55;i++) poll(web,"{\"state\":\"loading\"}");
		poll(web,BODY);
		ShadowLooper.idleMainLooper(1,TimeUnit.SECONDS);
		assertEquals(1,listener.deliveries);
		assertFalse(listener.settled);
		assertEquals(1,listener.failures);
	}

	@Test public void mismatchAfterRemountIsTerminalEvenBeforePageFinish(){
		WebView web=open();
		var client=shadowOf(web).getWebViewClient();
		client.onPageStarted(web,URL,null);
		client.onPageCommitVisible(web,URL);
		ShadowLooper.idleMainLooper();
		poll(web,BODY);
		poll(web,"{\"state\":\"loading\"}");
		poll(web,BODY.replace("12345678","87654321"));
		assertTrue(shadowOf(web).wasDestroyCalled());
		assertEquals(1,listener.failures);
		assertFalse(listener.verification);
		assertFalse(listener.settled);
		assertNull(listener.data);
	}

	private static final String WITH_AVATAR="""
			{"state":"ready","name":"Synthetic group","group_number":"12345678",
			 "avatar_url":"https://p.qlogo.cn/gh/12345678/640/",
			 "avatar_rect":{"x":20,"y":70,"width":64,"height":64,"viewportWidth":390}}
			""";

	@Test public void optionalVisualCommitErrorDoesNotRejectTheGroup(){
		WebView web=open();
		var observed=(LayoutWebView)shadowOf(web);
		observed.failVisual=true;
		commit(web);
		for(int i=0;i<22 && !listener.settled;i++) poll(web,WITH_AVATAR);
		assertEquals(1,observed.visualRequests);
		assertEquals(0,listener.failures);
		assertTrue(listener.settled);
		assertEquals("Synthetic group",listener.data.name());
	}

	@Test public void lateVisualCommitCannotRestoreCropsFromBeforeARemount(){
		WebView web=open();
		var observed=(LayoutWebView)shadowOf(web);
		commit(web);
		poll(web,WITH_AVATAR);
		var old=observed.visual;
		assertNotNull(old);
		poll(web,"{\"state\":\"loading\"}");
		poll(web,WITH_AVATAR);
		assertNotSame(old,observed.visual);
		old.onComplete(0);
		poll(web,WITH_AVATAR);
		assertEquals(0,(int)ReflectionHelpers.getField(reader,"draws"));
		assertEquals(2,observed.visualRequests);
		observed.visual.onComplete(0);
		poll(web,WITH_AVATAR);
		assertEquals(1,(int)ReflectionHelpers.getField(reader,"draws"));
	}

	@Test public void closingReaderRejectsTheOutstandingJavascriptResult(){
		WebView web=open();
		var observed=shadowOf(web);
		commit(web);
		var stale=observed.getLastEvaluatedJavascriptCallback();
		reader.close();
		stale.onReceiveValue(BODY);
		ShadowLooper.idleMainLooper(21,TimeUnit.SECONDS);
		assertNull(listener.data);
		assertEquals(0,listener.failures);
		assertTrue(observed.wasDestroyCalled());
	}

	@Test public void challengeTerminatesTheVisitWithoutAnotherLoadOrASettledResult(){
		WebView web=open();
		var observed=shadowOf(web);
		commit(web);
		observed.getLastEvaluatedJavascriptCallback().onReceiveValue("{\"state\":\"blocked\"}");
		ShadowLooper.idleMainLooper(21,TimeUnit.SECONDS);
		assertNull(listener.data);
		assertTrue(listener.verification);
		assertEquals(1,listener.failures);
		assertTrue(observed.wasDestroyCalled());
		assertSame(surface,host.getChildAt(0));
	}

	@Test public void diagnosticsIdentifyDomFailureWithoutLoggingPageFields(){
		ShadowLog.setLoggable(QQGroupReadDiagnostic.TAG,Log.DEBUG);
		WebView web=open();
		var observed=shadowOf(web);
		commit(web);
		assertTrue(observed.getLastEvaluatedJavascript().contains("const diagnostic = true;"));
		observed.getLastEvaluatedJavascriptCallback().onReceiveValue("{\"state\":\"unavailable\",\"diagnostic\":\"number_format\",\"name\":\"PrivateFixture\",\"group_number\":\"12345678\"}");
		assertEquals(1,listener.failures);
		assertFalse(listener.verification);
		var logs=checkedTrace();
		assertTrue(logs.stream().anyMatch(s->s.endsWith("phase=document_committed")));
		assertTrue(logs.stream().anyMatch(s->s.endsWith("phase=dom_sampling")));
		assertTrue(logs.get(logs.size()-1).endsWith("phase=dom_rejected reason=number_format"));
	}

	@Test public void unknownPageDiagnosticIsNeverCopiedToLogcat(){
		ShadowLog.setLoggable(QQGroupReadDiagnostic.TAG,Log.DEBUG);
		WebView web=open();
		commit(web);
		shadowOf(web).getLastEvaluatedJavascriptCallback().onReceiveValue("{\"state\":\"unavailable\",\"diagnostic\":\"PrivateFixture\\nphase=dom_ready\"}");
		assertTrue(checkedTrace().stream().anyMatch(s->s.endsWith("phase=dom_rejected reason=unknown")));
		assertEquals(1,listener.failures);
	}

	private static final String WAITING="{\"state\":\"loading\",\"diagnostic\":\"name_missing\"}";
	private static final String REORDERED=URL.replace("authKey=FixtureAuth&busi_data=FixtureBusi","busi_data=FixtureBusi&authKey=FixtureAuth");

	private WebView waitingForTitle(){
		ShadowLog.setLoggable(QQGroupReadDiagnostic.TAG,Log.DEBUG);
		WebView web=open();
		commit(web);
		shadowOf(web).getLastEvaluatedJavascriptCallback().onReceiveValue(WAITING);
		assertFalse(listener.settled);
		assertEquals(0,listener.failures);
		return web;
	}

	private void finishWithCurrentTitle(WebView web){
		String fresh=BODY.replace("Synthetic group","Fresh name");
		for(int i=0;i<22 && !listener.settled;i++) poll(web,fresh);
		assertTrue(listener.settled);
		assertEquals(0,listener.failures);
		assertEquals(1,((LayoutWebView)shadowOf(web)).loads);
		assertEquals("Fresh name",listener.data.name());
		assertTrue(shadowOf(web).wasDestroyCalled());
	}

	@Test public void anchorWhileWaitingForNameResamplesWithoutChangingTheSignedDestination(){
		WebView web=waitingForTitle();
		var observed=(LayoutWebView)shadowOf(web);
		observed.seenUrl=URL+"#fixture";
		ShadowLooper.idleMainLooper(350,TimeUnit.MILLISECONDS);
		assertTrue(observed.getLastEvaluatedJavascript().contains(org.json.JSONObject.quote(observed.seenUrl)));
		finishWithCurrentTitle(web);
		assertTrue(checkedTrace().stream().anyMatch(s->s.endsWith("phase=anchor_changed")));
	}

	@Test public void historyChangeDuringEvaluationDropsTheOldReplyAndImages(){
		WebView web=open();
		commit(web);
		var observed=(LayoutWebView)shadowOf(web);
		poll(web,WITH_AVATAR);
		var stale=observed.getLastEvaluatedJavascriptCallback();
		observed.seenUrl=REORDERED;
		stale.onReceiveValue(BODY);
		ShadowLooper.idleMainLooper();
		assertEquals(1,listener.resets);
		assertNull(listener.data);
		assertNotSame(stale,observed.getLastEvaluatedJavascriptCallback());
		assertTrue(observed.getLastEvaluatedJavascript().contains(org.json.JSONObject.quote(REORDERED)));
		stale.onReceiveValue(BODY);
		assertNull(listener.data);
		finishWithCurrentTitle(web);
	}

	@Test public void scriptReportsLocationRaceBeforeNativeUrlCatchesUp(){
		WebView web=open();
		commit(web);
		poll(web,BODY);
		var observed=(LayoutWebView)shadowOf(web);
		observed.getLastEvaluatedJavascriptCallback().onReceiveValue("{\"state\":\"location_changed\"}");
		assertNull(listener.data);
		observed.seenUrl=URL+"#section";
		ShadowLooper.idleMainLooper(350,TimeUnit.MILLISECONDS);
		finishWithCurrentTitle(web);
	}

	@Test public void detachedWebViewMustReattachToItsHostBeforeAnyResult(){
		WebView web=waitingForTitle();
		ShadowLooper.idleMainLooper(350,TimeUnit.MILLISECONDS);
		poll(web,BODY);
		var stale=shadowOf(web).getLastEvaluatedJavascriptCallback();
		host.removeView(web);
		stale.onReceiveValue(BODY);
		ShadowLooper.idleMainLooper(700,TimeUnit.MILLISECONDS);
		assertNull(listener.data);
		assertFalse(shadowOf(web).wasDestroyCalled());
		host.addView(web,0,new FrameLayout.LayoutParams(-1,-1));
		layout();
		ShadowLooper.idleMainLooper();
		assertNotSame(stale,shadowOf(web).getLastEvaluatedJavascriptCallback());
		finishWithCurrentTitle(web);
		assertTrue(checkedTrace().stream().anyMatch(s->s.endsWith("phase=view_detached")));
	}

	@Test public void permanentDetachmentDoesNotSettleAndKeepsNoPartialResult(){
		WebView web=open();
		commit(web);
		poll(web,BODY);
		host.removeView(web);
		ShadowLooper.idleMainLooper(2,TimeUnit.SECONDS);
		assertNull(listener.data);
		assertEquals(1,listener.failures);
		assertFalse(listener.settled);
		assertTrue(shadowOf(web).wasDestroyCalled());
	}

	@Test public void cancelsAutomaticQQHandoffAndReloadWithoutAbortingTheCurrentPage(){
		WebView web=waitingForTitle();
		var client=shadowOf(web).getWebViewClient();
		for(String url:List.of("mqqapi://card/show_pslcard?uin=PrivateFixture","mqq://fixture",URL,REORDERED,URL+"#section")){
			assertTrue(client.shouldOverrideUrlLoading(web,request(true,url,false)));
			assertFalse(shadowOf(web).wasDestroyCalled());
		}
		assertNull(shadowOf(activity.get()).getNextStartedActivity());
		ShadowLooper.idleMainLooper(350,TimeUnit.MILLISECONDS);
		finishWithCurrentTitle(web);
		assertTrue(checkedTrace().stream().anyMatch(s->s.endsWith("phase=qq_app_blocked")));
	}

	@Test public void automaticHandoffDoesNotTreatAPendingTargetAsTheCommittedAddress(){
		WebView web=waitingForTitle();
		var observed=(LayoutWebView)shadowOf(web);
		String handoff="mqqapi://card/show_pslcard?uin=PrivateFixture";
		observed.changeLocation(handoff);
		assertTrue(observed.getWebViewClient().shouldOverrideUrlLoading(web,request(true,handoff,false)));
		observed.changeLocation(URL);
		ShadowLooper.idleMainLooper();
		finishWithCurrentTitle(web);
		assertTrue(checkedTrace().stream().anyMatch(s->s.endsWith("phase=qq_app_blocked")));
	}

	@Test public void repeatedStartRequiresFreshCommitAndNewStableSamples(){
		WebView web=waitingForTitle();
		ShadowLooper.idleMainLooper(350,TimeUnit.MILLISECONDS);
		poll(web,BODY);
		var observed=shadowOf(web);
		var client=observed.getWebViewClient();
		var stale=observed.getLastEvaluatedJavascriptCallback();
		client.onPageStarted(web,URL,null);
		stale.onReceiveValue(BODY);
		ShadowLooper.idleMainLooper(2,TimeUnit.SECONDS);
		assertNull(listener.data);
		assertSame(stale,observed.getLastEvaluatedJavascriptCallback());
		client.onPageCommitVisible(web,URL);
		client.onPageFinished(web,URL);
		ShadowLooper.idleMainLooper();
		assertNotSame(stale,observed.getLastEvaluatedJavascriptCallback());
		finishWithCurrentTitle(web);
	}

	@Test public void changedInviteCannotBeResampledOrUsedToJoin(){
		WebView web=waitingForTitle();
		((LayoutWebView)shadowOf(web)).seenUrl=URL.replace("FixtureBusi","OtherFixture");
		ShadowLooper.idleMainLooper(350,TimeUnit.MILLISECONDS);
		assertEquals(1,listener.failures);
		assertTrue(shadowOf(web).wasDestroyCalled());
		assertNull(listener.data);
		assertTrue(checkedTrace().stream().anyMatch(s->s.endsWith("phase=invite_changed")));
	}

	@Test public void samePageHistoryConfirmationCanFollowTheNativeUrlChange(){
		supportsHistory=true;
		WebView web=waitingForTitle();
		var observed=(LayoutWebView)shadowOf(web);
		var page=page();
		assertNotNull(navigationListener);
		navigationListener.onNavigationCompleted(navigation(page,URL,false));
		observed.seenUrl=URL.substring(0,URL.indexOf('?'));
		var old=observed.getLastEvaluatedJavascriptCallback();
		ShadowLooper.idleMainLooper(350,TimeUnit.MILLISECONDS);
		assertSame(old,observed.getLastEvaluatedJavascriptCallback());
		assertEquals(0,listener.failures);
		navigationListener.onNavigationCompleted(navigation(page,observed.seenUrl,true));
		ShadowLooper.idleMainLooper();
		assertNotSame(old,observed.getLastEvaluatedJavascriptCallback());
		assertFalse(observed.getLastEvaluatedJavascript().contains("FixtureAuth"));
		finishWithCurrentTitle(web);
		assertNull(navigationListener);
		assertTrue(checkedTrace().stream().anyMatch(s->s.endsWith("phase=history_cleaned")));
	}

	@Test public void sameDocumentCallbackBeforeGetUrlMustNotReviveTheOldPage(){
		supportsHistory=true;
		WebView web=waitingForTitle();
		var observed=(LayoutWebView)shadowOf(web);
		var page=page();
		navigationListener.onNavigationCompleted(navigation(page,URL,false));
		ShadowLooper.idleMainLooper(350,TimeUnit.MILLISECONDS);
		poll(web,BODY);
		var stale=observed.getLastEvaluatedJavascriptCallback();
		String cleaned=URL.substring(0,URL.indexOf('?'));
		navigationListener.onNavigationCompleted(navigation(page,cleaned,true));
		ShadowLooper.idleMainLooper(350,TimeUnit.MILLISECONDS);
		stale.onReceiveValue(BODY);
		assertNull(listener.data);
		assertSame(stale,observed.getLastEvaluatedJavascriptCallback());
		observed.seenUrl=cleaned;
		ShadowLooper.idleMainLooper(350,TimeUnit.MILLISECONDS);
		finishWithCurrentTitle(web);
	}

	@Test public void previousHistoryConfirmationCannotBeReplayed(){
		supportsHistory=true;
		WebView web=waitingForTitle();
		var observed=(LayoutWebView)shadowOf(web);
		var page=page();
		navigationListener.onNavigationCompleted(navigation(page,URL,false));
		String cleaned=URL.substring(0,URL.indexOf('?'));
		observed.seenUrl=cleaned;
		navigationListener.onNavigationCompleted(navigation(page,cleaned,true));
		ShadowLooper.idleMainLooper();
		poll(web,BODY);
		observed.seenUrl=URL;
		navigationListener.onNavigationCompleted(navigation(page,URL,true));
		ShadowLooper.idleMainLooper();
		observed.seenUrl=cleaned;
		observed.getLastEvaluatedJavascriptCallback().onReceiveValue(BODY);
		ShadowLooper.idleMainLooper(2,TimeUnit.SECONDS);
		assertEquals(1,listener.failures);
		assertFalse(listener.settled);
		assertNull(listener.data);
	}

	@Test public void shortLinkPinsTheFirstExplicitRedirectAndDoesNotNavigateAgain(){
		reader.close();
		String shortUrl="https://qm.qq.com/q/SyntheticEntry";
		reader=new QQGroupPageReader(host,invite(shortUrl),listener,new QQGroupReadDiagnostic());
		WebView web=open();
		var observed=(LayoutWebView)shadowOf(web);
		var client=observed.getWebViewClient();
		client.onPageStarted(web,shortUrl,null);
		assertFalse(client.shouldOverrideUrlLoading(web,request(true,URL,true)));
		observed.seenUrl=URL;
		client.onPageStarted(web,URL,null);
		client.onPageFinished(web,URL);
		ShadowLooper.idleMainLooper();
		poll(web,WAITING);
		observed.seenUrl=URL+"#details";
		observed.getLastEvaluatedJavascriptCallback().onReceiveValue(BODY);
		ShadowLooper.idleMainLooper();
		finishWithCurrentTitle(web);
		assertEquals(shortUrl,observed.getLastLoadedUrl());
	}

	@Test public void shortLinkRejectsASecondLongLinkEvenBeforeFirstCommit(){
		reader.close();
		reader=new QQGroupPageReader(host,invite("https://qm.qq.com/q/SyntheticEntry"),listener,new QQGroupReadDiagnostic());
		WebView web=open();
		var client=shadowOf(web).getWebViewClient();
		assertFalse(client.shouldOverrideUrlLoading(web,request(true,URL,true)));
		assertTrue(client.shouldOverrideUrlLoading(web,request(true,URL.replace("FixtureData","Other"),true)));
		assertEquals(1,listener.failures);
		assertNull(listener.data);
	}

	@Test public void closedReaderCannotBeRestartedByPendingLocationEvents(){
		supportsHistory=true;
		WebView web=waitingForTitle();
		var page=page();
		var old=navigationListener;
		old.onNavigationCompleted(navigation(page,URL,false));
		host.removeView(web);
		reader.close();
		old.onNavigationCompleted(navigation(page,URL+"#fixture",true));
		ShadowLooper.idleMainLooper(21,TimeUnit.SECONDS);
		assertEquals(0,listener.failures);
		assertNull(listener.data);
		assertNull(navigationListener);
	}

	@Test public void cleanedUrlRequiresPositiveDocumentProofEvenIfThePathMatches(){
		WebView web=waitingForTitle();
		((LayoutWebView)shadowOf(web)).seenUrl=URL.substring(0,URL.indexOf('?'));
		ShadowLooper.idleMainLooper(2,TimeUnit.SECONDS);
		assertEquals(1,listener.failures);
		assertNull(listener.data);
		assertTrue(checkedTrace().stream().anyMatch(s->s.endsWith("phase=history_unconfirmed")));
	}

	@Test public void changingThePageObjectInvalidatesEvenAnIdenticalUrl(){
		supportsHistory=true;
		WebView web=waitingForTitle();
		navigationListener.onNavigationCompleted(navigation(page(),URL,false));
		navigationListener.onNavigationCompleted(navigation(page(),URL,false));
		assertEquals(1,listener.failures);
		assertNull(navigationListener);
		assertTrue(shadowOf(web).wasDestroyCalled());
		assertTrue(checkedTrace().stream().anyMatch(s->s.endsWith("phase=document_replaced")));
	}

	@Test public void changedSignatureIsRejectedEvenWithSameDocumentNotification(){
		supportsHistory=true;
		WebView web=waitingForTitle();
		var page=page();
		navigationListener.onNavigationCompleted(navigation(page,URL,false));
		navigationListener.onNavigationCompleted(navigation(page,URL.replace("FixtureAuth","other"),true));
		assertEquals(1,listener.failures);
		assertTrue(shadowOf(web).wasDestroyCalled());
		assertTrue(checkedTrace().stream().anyMatch(s->s.endsWith("phase=invite_changed")));
	}

	@Test public void verificationAfterHistoryChangeStopsImmediatelyWithoutReusingEarlierData(){
		WebView web=waitingForTitle();
		ShadowLooper.idleMainLooper(350,TimeUnit.MILLISECONDS);
		poll(web,BODY);
		var observed=(LayoutWebView)shadowOf(web);
		observed.seenUrl=URL+"#details";
		observed.getLastEvaluatedJavascriptCallback().onReceiveValue(BODY);
		ShadowLooper.idleMainLooper();
		poll(web,"{\"state\":\"blocked\",\"diagnostic\":\"verification_control\"}");
		assertEquals(1,listener.failures);
		assertTrue(listener.verification);
		assertNull(listener.data);
		assertFalse(listener.settled);
	}

	@Test public void externalPageIsStillRejectedAfterACommit(){
		WebView web=waitingForTitle();
		assertTrue(shadowOf(web).getWebViewClient().shouldOverrideUrlLoading(web,request(true)));
		assertTrue(shadowOf(web).wasDestroyCalled());
		assertEquals(1,listener.failures);
		assertTrue(checkedTrace().stream().anyMatch(s->s.endsWith("phase=external_rejected")));
	}

	@Test public void navigationRejectionAndHttpFailureHaveDistinctCodes(){
		ShadowLog.setLoggable(QQGroupReadDiagnostic.TAG,Log.DEBUG);
		WebView web=open();
		var client=shadowOf(web).getWebViewClient();
		client.onReceivedHttpError(web,request(false),new WebResourceResponse("text/plain","UTF-8",404,"PrivateFixture",Map.of(),null));
		assertEquals(0,listener.failures);
		client.onReceivedHttpError(web,request(true),new WebResourceResponse("text/plain","UTF-8",503,"PrivateFixture",Map.of(),null));
		assertEquals(1,listener.failures);
		assertTrue(checkedTrace().stream().anyMatch(s->s.endsWith("phase=page_http_error http=503")));

		reader=new QQGroupPageReader(host,invite(),listener,new QQGroupReadDiagnostic());
		web=open();
		assertTrue(shadowOf(web).getWebViewClient().shouldOverrideUrlLoading(web,request(true)));
		assertEquals(2,listener.failures);
		assertTrue(checkedTrace().stream().anyMatch(s->s.endsWith("phase=navigation_rejected")));
	}

	private static WebResourceRequest request(boolean main){
		return request(main,"https://example.invalid/PrivateFixture?secret=FixtureAuth",false);
	}

	private static WebResourceRequest request(boolean main,String url,boolean redirect){
		return new WebResourceRequest(){
			@Override public Uri getUrl(){ return Uri.parse(url); }
			@Override public boolean isForMainFrame(){ return main; }
			@Override public boolean isRedirect(){ return redirect; }
			@Override public boolean hasGesture(){ return false; }
			@Override public String getMethod(){ return "GET"; }
			@Override public Map<String,String> getRequestHeaders(){ return Map.of("X-Fixture","PrivateFixture"); }
		};
	}

	private static List<ShadowLog.LogItem> diagnostics(){ return ShadowLog.getLogsForTag(QQGroupReadDiagnostic.TAG); }

	private static List<String> checkedTrace(){
		var logs=diagnostics();
		assertFalse(logs.isEmpty());
		for(var line:logs){
			assertNull(line.throwable);
			assertTrue(line.msg.matches("read=[0-9]+ elapsed_ms=[0-9]+ phase=[a-z_]+(?: reason=[a-z_]+| http=[0-9]+| code=-?[0-9]+)?"));
		}
		return logs.stream().map(line->line.msg).collect(java.util.stream.Collectors.toList());
	}

	private WebView open(){
		reader.start();
		ShadowLooper.idleMainLooper(150,TimeUnit.MILLISECONDS);
		layout();
		ShadowLooper.idleMainLooper();
		assertEquals("attached="+host.isAttachedToWindow()+", failures="+listener.failures,2,host.getChildCount());
		assertSame(surface,host.getChildAt(1));
		var web=(WebView)host.getChildAt(0);
		// Robolectric does not lay out the added WebView when the window has no rendered frame.
		web.layout(0,0,390,640);
		ShadowLooper.idleMainLooper(50,TimeUnit.MILLISECONDS);
		assertTrue(web.isAttachedToWindow());
		assertTrue("Reader viewport is " + web.getWidth() + "×" + web.getHeight(),web.getWidth()>0 && web.getHeight()>0);
		assertNotNull("Navigation must start after the first viewport layout",shadowOf(web).getLastLoadedUrl());
		return web;
	}

	private void commit(WebView web){
		var client=shadowOf(web).getWebViewClient();
		client.onPageStarted(web,URL,null);
		client.onPageCommitVisible(web,URL);
		client.onPageFinished(web,URL);
		ShadowLooper.idleMainLooper();
	}

	private void layout(){
		host.forceLayout();
		host.measure(View.MeasureSpec.makeMeasureSpec(390,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(640,View.MeasureSpec.EXACTLY));
		host.layout(0,0,390,640);
	}

	private static QQGroupRequest.Invite invite(){ return invite(URL); }

	private static QQGroupRequest.Invite invite(String share){
		return new Gson().fromJson("""
				{"id":"76f30a81-1785-4e0d-b385-facdbbe7ca99","group_number":"12345678","share_url":"%s",
				 "link_revision":1,"observation_ticket":null}
				""".formatted(share),QQGroupRequest.Invite.class);
	}

	private static final class Listener implements QQGroupDetailFragment.PageListener{
		QQGroupRendered data;
		int failures,deliveries,resets;
		boolean settled,verification;
		@Override public boolean active(){ return true; }
		@Override public void onIdentityLost(){ resets++; data=null; }
		@Override public void onPage(QQGroupRendered data,String resolved,Drawable avatar,Drawable cover,Drawable qr,boolean settled){
			assertEquals(URL,resolved);
			assertFalse(this.settled);
			deliveries++;
			this.data=data;
			this.settled=settled;
		}
		@Override public void onFailure(boolean verification){ failures++; this.verification=verification; }
	}
}
