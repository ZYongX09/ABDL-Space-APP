package org.joinmastodon.android.fragments.qqgroups;

import android.animation.Animator;
import android.app.AlertDialog;
import android.app.Fragment;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Insets;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.view.DisplayCutout;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;

import org.joinmastodon.android.CompatibilityTestApplication;
import org.joinmastodon.android.GlobalUserPreferences;
import org.joinmastodon.android.MastodonApp;
import org.joinmastodon.android.R;
import org.joinmastodon.android.api.CacheController;
import org.joinmastodon.android.api.MastodonAPIController;
import org.joinmastodon.android.api.MastodonAPIRequest;
import org.joinmastodon.android.api.MastodonErrorResponse;
import org.joinmastodon.android.api.ObjectValidationException;
import org.joinmastodon.android.api.requests.qqgroups.QQGroupRequest;
import org.joinmastodon.android.api.session.AccountSession;
import org.joinmastodon.android.api.session.AccountSessionManager;
import org.joinmastodon.android.api.session.ContentAccessCoordinator;
import org.joinmastodon.android.model.Account;
import org.joinmastodon.android.model.Token;
import org.joinmastodon.android.qqgroups.QQGroupRetirements;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowActivity;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowDrawable;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import me.grishka.appkit.FragmentStackActivity;
import me.grishka.appkit.api.Callback;
import me.grishka.appkit.api.ErrorResponse;
import me.grishka.appkit.utils.V;
import okhttp3.MediaType;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;

import static org.junit.Assert.*;

/** Real fragment, request types and AppKit stack. Neither the API transport nor the QQ reader goes online. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk=28, qualifiers="en-rUS-w393dp-h640dp-mdpi", application=CompatibilityTestApplication.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class QQGroupDetailFragmentTest{
	private static final String SITE="abdl-space.top", BEARER="synthetic-detail-bearer";
	private static final String NUMBER="12345678901234567890", TITLE="Fixture Readers", INTRO="Only synthetic group information.";
	private static final String SHORT_INVITE="https://qm.qq.com/q/SyntheticDetail";
	private static final String INVITE="https://qun.qq.com/universal-share/share?authKey=Fixture%2BB%2FC&busi_data=SyntheticBusi&data=SyntheticData&tempid=h5_group_info";
	private static final String REVISED_INVITE=INVITE.replace("Fixture%2BB%2FC","NewFixtureAuth");
	private static final String TICKET="synthetic-observation-ticket", NEW_TICKET="another-synthetic-ticket";
	private static final String AVATAR="https://p.qlogo.cn/gh/"+NUMBER+"/640/", COVER="https://static-res.qq.com/fixture/cover.png";
	private static final String OTHER_ID="87654321-4321-4321-8765-432187654321";
	private final String groupId=UUID.randomUUID().toString();
	private final List<MastodonAPIRequest<?>> sent=new ArrayList<>();
	private ActivityController<Host> lifecycle;
	private TestDetail fragment;
	private QQGroupDetailView root;
	private AccountSessionManager accounts;
	private AccountSession session;
	private Map<String,AccountSession> sessions, savedSessions;
	private SharedPreferences accountPreferences;
	private String savedActive, savedPreference;
	private Context savedContext;
	private GlobalUserPreferences.ThemePreference savedTheme;
	private boolean savedReduceMotion;
	private float savedFontScale;

	/** Leave the real request's ownership, dispatch and cancellation logic in place. */
	private static final class OfflineController extends MastodonAPIController{
		private final List<MastodonAPIRequest<?>> sent;
		OfflineController(AccountSession session,List<MastodonAPIRequest<?>> sent){ super(session); this.sent=sent; }
		@Override public <T> void submitRequest(MastodonAPIRequest<T> request){ sent.add(request); }
	}

	public static class TestDetail extends QQGroupDetailFragment{
		final List<FakeReader> readers=new ArrayList<>();
		boolean usePageReader;
		@Override Reader createReader(QQGroupRequest.Invite invite,PageListener listener){
			if(usePageReader) return super.createReader(invite,listener);
			var reader=new FakeReader(invite,listener);
			readers.add(reader);
			return reader;
		}
	}

	public static class Host extends FragmentStackActivity{
		// AppKit still pushes/pops and forwards insets; don't depend on animator frame timing.
		@Override protected Animator createFragmentEnterTransition(View previous,View next){ return null; }
		@Override protected Animator createFragmentExitTransition(View previous,View outgoing){ return null; }
	}

	public static class Underlay extends Fragment{
		@Override public View onCreateView(LayoutInflater inflater,ViewGroup container,Bundle state){
			return new View(inflater.getContext());
		}
	}

	private static final class FakeReader implements QQGroupDetailFragment.Reader{
		final QQGroupRequest.Invite invite;
		final QQGroupDetailFragment.PageListener listener;
		int starts, closes;
		FakeReader(QQGroupRequest.Invite invite,QQGroupDetailFragment.PageListener listener){ this.invite=invite; this.listener=listener; }
		@Override public void start(){ starts++; }
		@Override public void close(){ closes++; }

		// A queued callback may get here even after close(). Only the production listener can fence it.
		void page(QQGroupRendered data,String destination,Drawable avatar,Drawable cover,Drawable qr,boolean settled){
			listener.onPage(data,destination,avatar,cover,qr,settled);
		}
		void page(QQGroupRendered data,boolean settled){ page(data,invite.url,null,null,null,settled); }
	}

	@Before public void setup(){
		savedTheme=GlobalUserPreferences.theme;
		savedReduceMotion=GlobalUserPreferences.reduceMotion;
		GlobalUserPreferences.theme=GlobalUserPreferences.ThemePreference.LIGHT;
		GlobalUserPreferences.reduceMotion=true;
		savedContext=MastodonApp.context;
		MastodonApp.context=RuntimeEnvironment.getApplication();
		V.setApplicationContext(MastodonApp.context);
		savedFontScale=MastodonApp.context.getResources().getConfiguration().fontScale;
		accounts=AccountSessionManager.getInstance();
		sessions=ReflectionHelpers.getField(accounts,"sessions");
		savedSessions=new HashMap<>(sessions);
		savedActive=accounts.getLastActiveAccountID();
		accountPreferences=MastodonApp.context.getSharedPreferences("account_manager",Context.MODE_PRIVATE);
		savedPreference=accountPreferences.getString("lastActiveAccount",null);
		session=fixtureAccount("qq-detail-fixture");
		select(session);
	}

	@After public void cleanup(){
		try{
			if(lifecycle!=null) lifecycle.close();
		}finally{
			if(sessions!=null){ sessions.clear(); sessions.putAll(savedSessions); }
			if(accounts!=null) ReflectionHelpers.setField(accounts,"lastActiveAccountID",savedActive);
			if(accountPreferences!=null) accountPreferences.edit().putString("lastActiveAccount",savedPreference).apply();
			GlobalUserPreferences.theme=savedTheme;
			GlobalUserPreferences.reduceMotion=savedReduceMotion;
			RuntimeEnvironment.setFontScale(savedFontScale);
			MastodonApp.context=savedContext;
		}
	}

	@Test public void entryReadsInviteThenNativePartialAndReportsOnlyTheSettledSnapshotOnce() throws IOException{
		mount();
		assertLoading();
		assertTrue(fragment.readers.isEmpty());
		assertEquals(host().getString(R.string.qq_group_publish_reading),view(R.id.qq_group_detail_skeleton).getContentDescription());
		assertEquals(1,sent.size());
		var reader=start(0,INVITE,7,TICKET);
		assertLoading(); // The invite alone supplies no presentation or launch action.
		ClipboardManager clipboard=seedClipboard();
		assertNoNativeAction(clipboard);

		var partial=rendered(reader,"First pass",null,null);
		reader.page(partial,false);
		assertEquals("First pass",text(R.id.qq_group_detail_title));
		assertMembers(null);
		assertTrue(view(R.id.qq_group_detail_pending).isShown());
		assertFalse(view(R.id.qq_group_detail_skeleton).isShown());
		assertJoinUnavailable();
		assertEquals(1,sent.size());

		var fixture=JsonParser.parseString("""
				{"name":"Fixture Readers","group_number":"%s","member_count":17,"description":"Only synthetic group information.",
				 "avatar_url":"%s","cover_url":"%s","level":"LV2","tags":["Reading"],"created_on":"2022-03-04",
				 "distribution":[{"kind":"gender","label":"35%%","text":"女生 共6人"}],"assets":["files"],
				 "qr_url":"https://static-res.qq.com/fixture/qr.png","html":"Not part of the upload"}
				""".formatted(NUMBER,AVATAR,COVER)).getAsJsonObject();
		var complete=QQGroupRendered.parse(fixture,reader.invite,INVITE);
		assertNotNull(complete);
		reader.page(complete,true);
		assertSame(root,fragment.getView());
		assertEquals(1,reader.closes);
		assertFalse(reader.listener.active());
		assertEquals(TITLE,text(R.id.qq_group_detail_title));
		assertEquals(host().getString(R.string.qq_group_number_display,NUMBER),text(R.id.qq_group_detail_number));
		assertEquals(INTRO,text(R.id.qq_group_detail_description));
		assertMembers(17);
		assertFalse(view(R.id.qq_group_detail_pending).isShown());
		for(int id:new int[]{R.id.qq_group_detail_tags,R.id.qq_group_detail_created,R.id.qq_group_detail_distribution,R.id.qq_group_detail_assets})
			assertTrue(view(id).isShown());
		assertTrue(view(R.id.qq_group_detail_apply).isShown());
		assertFalse(view(R.id.qq_group_detail_message).isShown());
		assertEquals(2,sent.size());

		var report=observation(1);
		var expected=JsonParser.parseString("""
				{"name":"Fixture Readers","group_number":"%s","member_count":17,"description":"Only synthetic group information.",
				 "avatar_url":"%s","level":"LV2","tags":["Reading"],"created_on":"2022-03-04",
				 "distribution":[{"kind":"gender","label":"35%%","text":"女生 共6人"}],"assets":["files"],
				 "link_revision":7,"observation_ticket":"%s"}
				""".formatted(NUMBER,AVATAR,TICKET));
		assertEquals(expected,reportBody(report));
		resolve(report,decode(report,receipt(7,"recorded"),QQGroupRequest.Receipt.class,200));
		reader.page(partial,true);
		reader.listener.onFailure(true);
		ShadowLooper.idleMainLooper(25,TimeUnit.SECONDS);
		assertEquals(TITLE,text(R.id.qq_group_detail_title));
		assertFalse(view(R.id.qq_group_detail_message).isShown());
		assertEquals(2,sent.size());
		assertNull(nextLaunch());
	}

	@Test @Config(shadows={QQGroupPageReaderTest.LayoutWebView.class,QQGroupPageReaderTest.Features.class,
			QQGroupPageReaderTest.HistoryCallbacks.class})
	public void deviceReaderWaitsThroughHistoryChangeAndReportsJustTheNewGroupSnapshot() throws IOException{
		mount();
		fragment.usePageReader=true;
		ViewGroup stack=host().findViewById(me.grishka.appkit.R.id.fragment_wrap);
		layout(stack,360,820);
		var request=invite(0);
		resolve(request,decodeInvite(request,INVITE,7,TICKET));
		ShadowLooper.idleMainLooper(150,TimeUnit.MILLISECONDS);
		layout(stack,360,820);
		var web=(WebView)root.getChildAt(0);
		web.layout(0,0,360,820);
		ShadowLooper.idleMainLooper(50,TimeUnit.MILLISECONDS);
		QQGroupPageReaderTest.LayoutWebView page=Shadow.extract(web);
		assertEquals(INVITE,page.getLastLoadedUrl());
		var client=page.getWebViewClient();
		client.onPageStarted(web,INVITE,null);
		client.onPageCommitVisible(web,INVITE);
		client.onPageFinished(web,INVITE);
		ShadowLooper.idleMainLooper();
		page.getLastEvaluatedJavascriptCallback().onReceiveValue("{\"state\":\"loading\",\"diagnostic\":\"name_missing\"}");
		ShadowLooper.idleMainLooper(350,TimeUnit.MILLISECONDS);
		String result="{\"state\":\"ready\",\"name\":\"Fresh title\",\"group_number\":\""+NUMBER+"\",\"member_count\":24}";
		var old=page.getLastEvaluatedJavascriptCallback();
		page.changeLocation(INVITE+"#details");
		old.onReceiveValue(result.replace("Fresh title","Stale title"));
		ShadowLooper.idleMainLooper();
		assertLoading();
		assertEquals(1,sent.size());
		assertNotSame(old,page.getLastEvaluatedJavascriptCallback());
		for(int i=0;i<22 && !page.wasDestroyCalled();i++){
			page.getLastEvaluatedJavascriptCallback().onReceiveValue(result);
			ShadowLooper.idleMainLooper(350,TimeUnit.MILLISECONDS);
		}
		assertTrue(page.wasDestroyCalled());
		assertEquals(1,page.navigationCount());
		old.onReceiveValue(result);
		ShadowLooper.idleMainLooper(21,TimeUnit.SECONDS);
		assertEquals(2,sent.size());
		assertNull(nextLaunch());
		assertEquals("Fresh title",text(R.id.qq_group_detail_title));
		assertMembers(24);
		var body=reportBody(observation(1));
		assertEquals("Fresh title",body.get("name").getAsString());
		assertEquals(24,body.get("member_count").getAsInt());
		assertEquals(NUMBER,body.get("group_number").getAsString());
		assertEquals(7,body.get("link_revision").getAsInt());
		assertFalse(body.toString().contains("#details"));
		view(R.id.qq_group_detail_open).performClick();
		var launch=nextLaunch();
		assertNotNull(launch);
		assertEquals("Fixture+B/C",launch.getData().getQueryParameter("authSig"));
	}

	@Test public void everyReentryGetsItsOwnInviteAndNeverFillsUnknownOrZeroFromPriorData() throws IOException{
		mount();
		var first=start(0,INVITE,1,TICKET);
		var image=new ColorDrawable(0xff318ad2);
		first.page(rendered(first,TITLE,42,INTRO),INVITE,image,image,null,true);
		assertMembers(42);
		assertSame(image,this.<ImageView>view(R.id.qq_group_detail_avatar).getDrawable());
		var firstReport=observation(1);
		resolve(firstReport,decode(firstReport,receipt(1,"superseded"),QQGroupRequest.Receipt.class,200));
		assertMembers(42);

		reopen();
		assertLoading();
		var second=start(2,REVISED_INVITE,2,NEW_TICKET);
		assertNotSame(first,second);
		second.page(rendered(second,"第二次 · Readers",null,null),true);
		assertEquals("第二次 · Readers",text(R.id.qq_group_detail_title));
		assertMembers(null);
		assertFalse(view(R.id.qq_group_detail_description).isShown());
		assertFalse(view(R.id.qq_group_detail_cover).isShown());
		assertNotSame(image,this.<ImageView>view(R.id.qq_group_detail_avatar).getDrawable());
		var unknown=reportBody(observation(3));
		for(String key:List.of("member_count","description","avatar_url")) assertTrue(key,unknown.get(key).isJsonNull());
		assertEquals(NEW_TICKET,unknown.get("observation_ticket").getAsString());

		reopen();
		assertLoading();
		var third=start(4,REVISED_INVITE,2,TICKET);
		third.page(rendered(third,TITLE,0,null),true);
		assertMembers(0);
		assertEquals(0,reportBody(observation(5)).get("member_count").getAsInt());
		assertEquals(6,sent.size());
	}

	@Test public void serverReadOnlyInviteStillRendersAndNeverReports() throws IOException{
		session.token.scope="read";
		mount();
		var reader=start(0,INVITE,1,null);
		assertFalse(reader.invite.canReport());
		reader.page(rendered(reader,TITLE,5,INTRO),true);
		assertMembers(5);
		assertTrue(view(R.id.qq_group_detail_apply).isEnabled());
		assertEquals(1,reader.closes);
		assertEquals(1,sent.size());
	}

	@Test public void inviteServiceFailureDoesNotStartReaderOrAutomaticallyRetry() throws IOException{
		mount();
		failRequest(invite(0),503,"qq_group_unavailable");
		ShadowLooper.idleMainLooper(25,TimeUnit.SECONDS);
		assertNotice(R.string.qq_group_detail_unavailable,true);
		assertTrue(fragment.readers.isEmpty());
		assertFalse(QQGroupRetirements.isRemoved(groupId));
		assertEquals(1,sent.size());
	}

	@Test public void diagnosticsDifferentiateInviteRejectionConflictAndSupersededObservation() throws IOException{
		String tag=QQGroupReadDiagnostic.TAG;
		org.robolectric.shadows.ShadowLog.setLoggable(tag,android.util.Log.DEBUG);
		try{
			mount();
			failRequest(invite(0),200,"invalid");
			retry();
			var reader=start(1,INVITE,1,TICKET);
			reader.page(rendered(reader,TITLE,8,INTRO),true);
			failRequest(observation(2),409,"qq_group_version_conflict");
			retry();
			var second=start(3,REVISED_INVITE,2,NEW_TICKET);
			second.page(rendered(second,TITLE,9,null),true);
			var post=observation(4);
			resolve(post,decode(post,receipt(2,"superseded"),QQGroupRequest.Receipt.class,200));
			var trace=new ArrayList<String>();
			for(var line:org.robolectric.shadows.ShadowLog.getLogsForTag(tag)){
				assertNull(line.throwable);
				assertTrue(line.msg.matches("read=[0-9]+ elapsed_ms=[0-9]+ phase=[a-z_]+(?: http=[0-9]+)?"));
				trace.add(line.msg.substring(line.msg.indexOf("phase=")+6));
			}
			assertTrue(trace.contains("invite_invalid http=200"));
			assertTrue(trace.contains("observation_conflict http=409"));
			assertTrue(trace.contains("observation_superseded"));
			assertFalse(trace.contains("observation_recorded"));
			assertMembers(9);
		}finally{
			org.robolectric.shadows.ShadowLog.setLoggable(tag,android.util.Log.INFO);
		}
	}

	@Test public void invalidSuccessfulInviteResponseIsNotReportedAsAWebViewFailure() throws IOException{
		mount();
		failRequest(invite(0),200,"fixture_invalid");
		assertNotice(R.string.qq_group_detail_invalid_invite,true);
		assertTrue(fragment.readers.isEmpty());
		assertEquals(1,sent.size());
	}

	@Test public void identityRemountClearsTextPicturesAndActionsAndReportsOnlyFreshData() throws IOException{
		mount();
		var reader=start(0,INVITE,1,TICKET);
		var image=new ColorDrawable(0xff318ad2);
		reader.page(rendered(reader,"First pass",91,INTRO),INVITE,image,image,null,false);
		assertMembers(91);
		reader.listener.onIdentityLost();
		assertLoading();
		assertNoNativeAction(seedClipboard());
		assertNull(this.<ImageView>view(R.id.qq_group_detail_avatar).getDrawable());
		assertNull(this.<ImageView>view(R.id.qq_group_detail_cover).getDrawable());
		assertEquals(0,reader.closes);
		assertEquals(1,sent.size());
		reader.page(rendered(reader,TITLE,null,null),true);
		reader.listener.onIdentityLost();
		assertMembers(null);
		assertEquals(TITLE,text(R.id.qq_group_detail_title));
		assertEquals(2,sent.size());
		var body=reportBody(observation(1));
		assertEquals(TITLE,body.get("name").getAsString());
		assertTrue(body.get("member_count").isJsonNull());
		assertTrue(body.get("description").isJsonNull());
		assertEquals(1,reader.closes);
	}

	@Test public void readerFailureAfterPartialClearsTheViewAndCannotSettleDuringRetry() throws IOException{
		mount();
		var old=start(0,INVITE,1,TICKET);
		var partial=rendered(old,TITLE,8,INTRO);
		old.page(partial,false);
		old.listener.onFailure(false);
		assertNotice(R.string.qq_group_detail_device_read_failed,true);
		assertEquals(1,old.closes);
		assertEquals(1,sent.size());

		retry();
		var current=start(1,REVISED_INVITE,2,NEW_TICKET);
		old.page(partial,true);
		old.listener.onFailure(true);
		assertLoading();
		assertEquals(2,sent.size());
		current.page(rendered(current,"Retry readers",7,INTRO),true);
		assertMembers(7);
		assertEquals(3,sent.size());
		assertFalse(QQGroupRetirements.isRemoved(groupId));
	}

	@Test public void securityChallengeStopsReadingWithoutReportRetirementOrNativeLaunch() throws IOException{
		mount();
		var reader=start(0,INVITE,1,TICKET);
		var partial=rendered(reader,TITLE,8,INTRO);
		reader.page(partial,false);
		reader.listener.onFailure(true);
		reader.page(partial,true);
		ShadowLooper.idleMainLooper(25,TimeUnit.SECONDS);
		assertNotice(R.string.qq_group_detail_verification_required,true);
		assertNoNativeAction(seedClipboard());
		assertEquals(1,reader.closes);
		assertEquals(1,sent.size());
		assertFalse(QQGroupRetirements.isRemoved(groupId));
	}

	@Test public void aSettledReaderCallbackCannotChangeTheApprovedDestination() throws IOException{
		mount();
		var reader=start(0,SHORT_INVITE,1,TICKET);
		var data=rendered(reader,TITLE,8,INTRO,INVITE);
		reader.page(data,INVITE,null,null,null,false);
		assertMembers(8);
		reader.listener.onIdentityLost();
		assertLoading();
		reader.page(data,INVITE.replace("SyntheticBusi","ChangedBusi"),null,null,null,true);
		assertNotice(R.string.qq_group_detail_device_read_failed,true);
		assertNoNativeAction(seedClipboard());
		assertEquals(1,sent.size());
		assertFalse(QQGroupRetirements.isRemoved(groupId));
	}

	@Test public void leavingCancelsTheInviteAndCannotCreateAReaderFromItsLateCallback() throws IOException{
		mount();
		var request=invite(0);
		var old=fragment;
		reopen();
		assertCanceled(request);
		callback(request).onSuccess(decodeInvite(request,INVITE,1,TICKET));
		assertTrue(old.readers.isEmpty());
		assertTrue(fragment.readers.isEmpty());
		assertLoading();
		assertEquals(2,sent.size());
	}

	@Test public void stoppingAfterPartialClosesReaderAndDoesNotReportOrReloadOnReturn() throws IOException{
		mount();
		var reader=start(0,INVITE,1,TICKET);
		var partial=rendered(reader,TITLE,8,INTRO);
		reader.page(partial,false);
		lifecycle.pause().stop();
		reader.page(partial,true);
		lifecycle.restart().start().resume();
		ShadowLooper.idleMainLooper();
		assertNotice(R.string.qq_group_detail_interrupted,true);
		assertEquals(1,reader.closes);
		assertEquals(1,sent.size());
	}

	@Test public void accountSwitchClearsThePartialViewAndIgnoresLateSettlement() throws IOException{
		mount();
		var reader=start(0,INVITE,1,TICKET);
		var partial=rendered(reader,TITLE,91,INTRO);
		reader.page(partial,false);
		assertMembers(91);
		ClipboardManager clipboard=seedClipboard();
		var other=fixtureAccount("qq-detail-other-fixture");
		select(other);
		reader.page(partial,true); // Race the queued account preference notification.
		ShadowLooper.idleMainLooper();
		assertIdentityCleared();
		assertNoNativeAction(clipboard);
		assertEquals(1,reader.closes);
		assertEquals(1,sent.size());
	}

	@Test public void confirmedContentGateClosesTheReaderBeforeLateDataCanBeReported() throws IOException{
		// Do not open the unrelated disk cache just to propagate the real content-access decision.
		ReflectionHelpers.setField(session,"cacheController",new CacheController(session.getID()){
			@Override public void invalidateContentAccess(){}
		});
		mount();
		var reader=start(0,INVITE,1,TICKET);
		var partial=rendered(reader,TITLE,91,INTRO);
		reader.page(partial,false);
		session.getContentAccessCoordinator().capture().receiveHeader("v1:baby_verification_required");
		ShadowLooper.idleMainLooper();
		reader.page(partial,true);
		assertEquals(1,reader.closes);
		assertIdentityCleared();
		assertNoNativeAction(seedClipboard());
		assertEquals(1,sent.size());
	}

	@Test public void scopeChangeCancelsThePendingReportAndRejectsItsLateRetirement() throws IOException{
		mount();
		var reader=start(0,INVITE,1,TICKET);
		reader.page(rendered(reader,TITLE,7,INTRO),true);
		var report=observation(1);
		lifecycle.pause();
		session.token.scope="read";
		lifecycle.resume();
		ShadowLooper.idleMainLooper();
		assertCanceled(report);
		callback(report).onError(report.deserializeError(errorBody("qq_group_removed"),410));
		assertIdentityCleared();
		assertNoNativeAction(seedClipboard());
		assertFalse(QQGroupRetirements.isRemoved(groupId));
		assertEquals(2,sent.size());
	}

	@Test public void onlyTypedInvite410RetiresAndBlocksLateDataAndFutureEntries() throws IOException{
		mount();
		failRequest(invite(0),410,"gone");
		assertNotice(R.string.qq_group_detail_unavailable,true);
		assertFalse(QQGroupRetirements.isRemoved(groupId));
		retry();
		var request=invite(1);
		failRequest(request,410,"qq_group_removed");
		assertNotice(R.string.qq_group_detail_removed,false);
		assertTrue(view(R.id.qq_group_detail_removed_icon).isShown());
		assertTrue(QQGroupRetirements.isRemoved(groupId));
		callback(request).onSuccess(decodeInvite(request,INVITE,1,TICKET));
		assertNoNativeAction(seedClipboard());
		assertTrue(fragment.readers.isEmpty());
		reopen();
		assertNotice(R.string.qq_group_detail_removed,false);
		assertEquals(2,sent.size());
	}

	@Test public void typedReport410ClearsAlreadyRenderedIdentityAndActions() throws IOException{
		mount();
		var reader=start(0,INVITE,1,TICKET);
		reader.page(rendered(reader,TITLE,8,INTRO),true);
		failRequest(observation(1),410,"qq_group_removed");
		assertNotice(R.string.qq_group_detail_removed,false);
		assertTrue(QQGroupRetirements.isRemoved(groupId));
		assertNoNativeAction(seedClipboard());
	}

	@Test public void typedObservationConflictRequiresUserRetryAndTheNewInviteRevision() throws IOException{
		mount();
		var old=start(0,INVITE,1,TICKET);
		var oldData=rendered(old,TITLE,99,INTRO);
		old.page(oldData,true);
		var firstReport=observation(1);
		failRequest(firstReport,409,"qq_group_version_conflict");
		ShadowLooper.idleMainLooper(25,TimeUnit.SECONDS);
		assertNotice(R.string.qq_group_detail_invite_changed,true);
		assertFalse(QQGroupRetirements.isRemoved(groupId));
		assertEquals(2,sent.size());
		assertNoNativeAction(seedClipboard());

		retry();
		var current=start(2,REVISED_INVITE,2,NEW_TICKET);
		old.page(oldData,true);
		callback(firstReport).onError(firstReport.deserializeError(errorBody("qq_group_removed"),410));
		assertLoading();
		current.page(rendered(current,"Updated readers",2,null),true);
		assertMembers(2);
		var body=reportBody(observation(3));
		assertEquals(2,body.get("link_revision").getAsLong());
		assertEquals(NEW_TICKET,body.get("observation_ticket").getAsString());
		assertEquals(4,sent.size());
	}

	@Test public void observation503DoesNotClearRenderedDataOrReplayThePost() throws IOException{
		assertNonTerminalReportFailure(503,"qq_group_unavailable");
	}

	@Test public void expiredObservationTicketDoesNotClearRenderedDataOrReplayThePost() throws IOException{
		assertNonTerminalReportFailure(403,"qq_group_observation_ticket_invalid");
	}

	@Test public void nativeCopyAndBothLaunchButtonsUseOnlyTheVerifiedShortInviteDestination() throws IOException{
		mount();
		var reader=start(0,SHORT_INVITE,1,null);
		var data=rendered(reader,TITLE,6,INTRO,INVITE);
		reader.page(data,INVITE,null,null,null,false);
		assertJoinUnavailable();
		reader.page(data,INVITE,null,null,null,true);
		assertNull("The page must never launch QQ by itself",nextLaunch());
		ClipboardManager clipboard=seedClipboard();
		assertTrue(view(R.id.qq_group_detail_copy).performClick());
		assertEquals(NUMBER,clipboard.getPrimaryClip().getItemAt(0).getText().toString());
		assertNull(nextLaunch());

		for(int id:new int[]{R.id.qq_group_detail_open,R.id.qq_group_detail_apply}){
			assertTrue(view(id) instanceof Button);
			assertTrue(view(id).isShown());
			assertTrue(view(id).isEnabled());
			assertTrue(view(id).performClick());
			Intent intent=nextLaunch();
			assertNotNull(intent);
			assertEquals(Intent.ACTION_VIEW,intent.getAction());
			assertTrue(intent.hasCategory(Intent.CATEGORY_BROWSABLE));
			assertEquals("com.tencent.mobileqq",intent.getPackage());
			assertEquals("mqqapi://card/show_pslcard?src_type=app&version=1&uin="+NUMBER
					+"&card_type=group&wSourceSubID=1028&authSig=Fixture%2BB%2FC",intent.getDataString());
			assertNull(nextLaunch());
		}
	}

	@Test public void deliveredQrIsOnlyAvailableAfterSettlementAndClosesWithThePage() throws IOException{
		mount();
		var reader=start(0,INVITE,1,null);
		var data=rendered(reader,TITLE,6,INTRO);
		var crop=new ColorDrawable(0xff151719); // Stand-in for a crop already accepted by the reader.
		ImageButton qr=view(R.id.qq_group_detail_qr);
		reader.page(data,INVITE,null,null,crop,false);
		assertFalse(qr.isShown());
		assertFalse(qr.isEnabled());
		qr.performClick();
		assertNull(ShadowAlertDialog.getLatestAlertDialog());
		reader.page(data,INVITE,null,null,crop,true);
		assertTrue(qr.isShown());
		assertTrue(qr.isEnabled());
		assertTrue(qr.performClick());
		AlertDialog preview=ShadowAlertDialog.getLatestAlertDialog();
		assertNotNull(preview);
		assertTrue(preview.isShowing());
		assertNotEquals(0,preview.getWindow().getAttributes().flags&WindowManager.LayoutParams.FLAG_SECURE);
		var matching=new ArrayList<View>();
		preview.getWindow().getDecorView().findViewsWithText(matching,host().getString(R.string.qq_group_detail_qr),View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
		assertEquals(1,matching.size());
		ImageView image=(ImageView)matching.get(0);
		assertImage(image,crop,0xff151719);
		leave();
		assertFalse(preview.isShowing());
		assertNull(image.getDrawable());
		assertNull(nextLaunch());
	}

	@Test public void resumeAndConfigurationRethemeInPlaceWithoutTintingCropsOrRefetching() throws IOException{
		mount();
		var reader=start(0,INVITE,1,null);
		var avatarCrop=new ColorDrawable(0xff318ad2);
		var coverCrop=new ColorDrawable(0xff5f7c34);
		reader.page(rendered(reader,TITLE,4,INTRO),INVITE,avatarCrop,coverCrop,null,true);
		ImageView avatar=view(R.id.qq_group_detail_avatar), cover=view(R.id.qq_group_detail_cover), brand=view(R.id.qq_group_detail_brand);
		TextView title=view(R.id.qq_group_detail_title), open=view(R.id.qq_group_detail_open), apply=view(R.id.qq_group_detail_apply);
		View toolbar=view(R.id.qq_group_detail_toolbar);
		int lightSurface=surfaceColor(toolbar), lightInk=title.getCurrentTextColor(), lightCover=surfaceColor(cover);
		assertTrue(ColorUtils.calculateLuminance(lightSurface)>.5);
		assertTrue(fragment.wantsLightStatusBar());
		assertButtonColors(open,apply);
		assertBrand(brand,R.drawable.qq_group_logo);

		lifecycle.pause();
		GlobalUserPreferences.theme=GlobalUserPreferences.ThemePreference.DARK;
		lifecycle.resume();
		assertSame(root,fragment.getView());
		assertSame(title,root.findViewById(R.id.qq_group_detail_title));
		assertTrue(ColorUtils.calculateLuminance(surfaceColor(toolbar))<.5);
		assertFalse(fragment.wantsLightStatusBar());
		assertFalse(fragment.wantsLightNavigationBar());
		assertNotEquals(lightInk,title.getCurrentTextColor());
		assertNotEquals(lightCover,surfaceColor(cover));
		assertButtonColors(open,apply);
		assertBrand(brand,R.drawable.qq_group_detail_logo_dark);
		assertImage(avatar,avatarCrop,0xff318ad2);
		assertImage(cover,coverCrop,0xff5f7c34);

		GlobalUserPreferences.theme=GlobalUserPreferences.ThemePreference.LIGHT;
		host().onConfigurationChanged(new Configuration(host().getResources().getConfiguration()));
		ShadowLooper.idleMainLooper();
		assertSame(root,fragment.getView());
		assertEquals(lightSurface,surfaceColor(toolbar));
		assertEquals(lightInk,title.getCurrentTextColor());
		assertImage(avatar,avatarCrop,0xff318ad2);
		assertImage(cover,coverCrop,0xff5f7c34);
		assertEquals(TITLE,title.getText().toString());
		assertEquals(1,fragment.readers.size());
		assertEquals(1,sent.size());
	}

	@Test
	@Config(sdk=35,qualifiers="en-rUS-w320dp-h568dp-mdpi")
	@GraphicsMode(GraphicsMode.Mode.NATIVE)
	public void appKitInsetsKeepNativeControlsSafeAndLargeTextFullyReachable() throws IOException{
		RuntimeEnvironment.setFontScale(1.8f);
		mount();
		assertEquals(1.8f,root.getResources().getConfiguration().fontScale,.001f);
		var reader=start(0,INVITE,1,null);
		String intro="Synthetic group notes for this layout fixture. ".repeat(18).strip();
		reader.page(rendered(reader,"A synthetic reading club with a longer title",10,intro),true);
		ViewGroup stack=host().findViewById(me.grishka.appkit.R.id.fragment_wrap);
		assertNotNull(stack);
		WindowInsets insets=new WindowInsets.Builder()
				.setInsets(WindowInsets.Type.statusBars(),Insets.of(0,24,0,0))
				.setVisible(WindowInsets.Type.statusBars(),true)
				.setInsets(WindowInsets.Type.navigationBars(),Insets.of(12,0,18,28))
				.setVisible(WindowInsets.Type.navigationBars(),true)
				.setDisplayCutout(new DisplayCutout(new Rect(0,32,0,0),List.of(new Rect(130,0,190,32))))
				.build();
		// Deliver the original insets through AppKit. Test actual geometry, not which container owns padding.
		for(int i=0;i<2;i++){
			stack.dispatchApplyWindowInsets(insets);
			layout(stack,V.dp(320),V.dp(568));
			Rect toolbar=bounds(view(R.id.qq_group_detail_toolbar));
			Rect footer=bounds(view(R.id.qq_group_detail_footer));
			assertEquals(32,toolbar.top);
			assertEquals(root.getHeight()-28,footer.bottom);
			assertEquals(12,toolbar.left);
			assertEquals(root.getWidth()-18,toolbar.right);
			assertEquals(toolbar.left,footer.left);
			assertEquals(toolbar.right,footer.right);
		}
		ScrollView scroll=view(R.id.qq_group_detail_scroll);
		Rect toolbar=bounds(view(R.id.qq_group_detail_toolbar)), footer=bounds(view(R.id.qq_group_detail_footer)), viewport=bounds(scroll);
		assertEquals(toolbar.bottom,viewport.top);
		assertEquals(footer.top,viewport.bottom);
		assertTrue(viewport.height()>0);
		assertTrue(view(R.id.qq_group_detail_back) instanceof ImageButton);
		assertTrue(bounds(view(R.id.qq_group_detail_back)).right<=bounds(view(R.id.qq_group_detail_brand_divider)).left);
		assertTrue(bounds(view(R.id.qq_group_detail_brand_divider)).right<=bounds(view(R.id.qq_group_detail_brand)).left);
		assertTrue(bounds(view(R.id.qq_group_detail_brand)).right<=bounds(view(R.id.qq_group_detail_open)).left);
		for(int id:new int[]{R.id.qq_group_detail_back,R.id.qq_group_detail_open,R.id.qq_group_detail_apply,R.id.qq_group_detail_copy}){
			View control=view(id);
			Rect button=bounds(control);
			String label=host().getResources().getResourceEntryName(id)+" "+button;
			Rect area=id==R.id.qq_group_detail_apply ? footer : id==R.id.qq_group_detail_copy ? viewport : toolbar;
			assertTrue(label,control.isShown() && control.isEnabled() && control.isClickable());
			assertTrue(label,button.width()>=V.dp(48));
			assertTrue(label,button.height()>=V.dp(48));
			assertTrue(label+" inside "+area,area.contains(button));
		}
		TextView number=view(R.id.qq_group_detail_number), description=view(R.id.qq_group_detail_description);
		assertTrue("The full number wraps in the narrow column",number.getLineCount()>1);
		assertFullyLaidOut(view(R.id.qq_group_detail_title));
		assertFullyLaidOut(number);
		assertFullyLaidOut(description);
		assertEquals(intro,description.getText().toString());
		assertTrue(scroll.canScrollVertically(1));
		scroll.scrollTo(0,scroll.getChildAt(0).getHeight());
		assertTrue(scroll.getScrollY()>0);
		assertFalse(scroll.canScrollVertically(1));
		assertTrue(bounds(description).bottom<=viewport.bottom);
		assertEquals(footer,bounds(view(R.id.qq_group_detail_footer)));
		assertEquals(toolbar,bounds(view(R.id.qq_group_detail_toolbar)));
	}

	@Test public void inviteResponseAcceptsOnlyTheBoundLocatorAndExplicitOptionalTicket() throws IOException{
		var request=QQGroupRequest.invite(groupId);
		String valid=inviteJson(INVITE,1,TICKET);
		assertEquals(INVITE,decodeInvite(request,INVITE,1,TICKET).url);
		for(String url:List.of(INVITE+"&",INVITE.replace("&data=","&&data="))){
			assertEquals(url,decodeInvite(request,url,1,TICKET).url);
			assertTrue(QQGroupPageReader.isDestination(url,url));
			assertFalse(QQGroupPageReader.isDestination(url,INVITE));
		}
		assertFalse(decodeInvite(request,SHORT_INVITE,1,null).canReport());
		for(String invalid:List.of(valid.replace("\"group_number\":\""+NUMBER+"\"","\"group_number\":"+NUMBER),
				valid.replace(NUMBER,"012345"),valid.replace("qun.qq.com","example.invalid"),valid.replace("authKey=","extra="),
				valid.replace("\"link_revision\":1","\"link_revision\":0"),valid.replace("\"link_revision\":1","\"link_revision\":\"1\""),
				valid.replace("\"link_revision\":1","\"link_revision\":1.0"),valid.replace("\"link_revision\":1","\"link_revision\":9007199254740992"),
				valid.replace("\"link_revision\":1","\"link_revision\":1,\"link_revision\":2"),
				valid.replace(",\"observation_ticket\":\""+TICKET+"\"",""),valid.replace(TICKET,"white space"),valid.replace(TICKET,"A".repeat(513)),
				valid.replace("\"observation_ticket\":\""+TICKET+"\"","\"observation_ticket\":false"),
				valid.replace("\"link_revision\":1","\"link_revision\":1,\"name\":\"Untrusted fallback\""))){
			assertThrows(JsonSyntaxException.class,()->decode(request,invalid,QQGroupRequest.Invite.class,200));
		}
		assertThrows(ObjectValidationException.class,()->decode(request,"null",QQGroupRequest.Invite.class,200));
		assertThrows(ObjectValidationException.class,()->decode(request,valid.replace(groupId,OTHER_ID),QQGroupRequest.Invite.class,200));
		assertThrows(ObjectValidationException.class,()->decode(request,valid,QQGroupRequest.Invite.class,201));
		assertThrows(IllegalArgumentException.class,()->QQGroupRequest.invite("../other"));
		assertThrows(UnsupportedOperationException.class,()->request.execNoAuth("example.invalid"));
		assertThrows(UnsupportedOperationException.class,()->request.exec("example.invalid",session.token));
	}

	@Test public void observationFactoryRejectsExtraFieldsAndReceiptsMustMatchRequestIdentityAndRevision() throws IOException{
		var inviteRequest=QQGroupRequest.invite(groupId);
		var invite=decodeInvite(inviteRequest,INVITE,19,TICKET);
		var readOnly=decodeInvite(inviteRequest,INVITE,19,null);
		var data=new JsonObject();
		data.addProperty("name",TITLE);
		assertThrows(IllegalArgumentException.class,()->QQGroupRequest.observe(readOnly,data));
		assertThrows(IllegalArgumentException.class,()->QQGroupRequest.observe(invite,new JsonObject()));
		for(String key:List.of("share_url","html","cover_url","qr_url","group_number","link_revision","observation_ticket")){
			var extra=data.deepCopy();
			extra.addProperty(key,"untrusted extra field");
			assertThrows(IllegalArgumentException.class,()->QQGroupRequest.observe(invite,extra));
		}
		var oversized=data.deepCopy();
		oversized.addProperty("description","X".repeat(12*1024));
		assertThrows(IOException.class,()->QQGroupRequest.observe(invite,oversized));
		var request=QQGroupRequest.observe(invite,data);
		data.addProperty("name","changed after request creation");
		assertEquals(TITLE,reportBody(request).get("name").getAsString());
		assertTrue(decode(request,receipt(19,"recorded"),QQGroupRequest.Receipt.class,200).wasRecorded());
		assertFalse(decode(request,receipt(19,"superseded"),QQGroupRequest.Receipt.class,200).wasRecorded());
		for(String invalid:List.of(receipt(18,"recorded"),receipt(19,"other"),receipt(19,"recorded").replace(groupId,OTHER_ID)))
			assertThrows(ObjectValidationException.class,()->decode(request,invalid,QQGroupRequest.Receipt.class,200));
		for(String invalid:List.of("{}",receipt(19,"recorded").replace(":19",":\"19\""),
				receipt(19,"recorded").replace(":19",":19,\"link_revision\":19"),receipt(19,"recorded").replace(":19",":19,\"name\":\"extra\"")))
			assertThrows(JsonSyntaxException.class,()->decode(request,invalid,QQGroupRequest.Receipt.class,200));
		assertThrows(ObjectValidationException.class,()->decode(request,receipt(19,"recorded"),QQGroupRequest.Receipt.class,201));
		assertNull(request.deserializeError(errorBody("qq_group_removed"),409));
		assertNull(request.deserializeError(errorBody("qq_group_version_conflict"),410));
		assertNull(request.deserializeError(errorBody("qq_group_observation_ticket_invalid"),401));
		assertTrue(QQGroupRequest.isVersionConflict(request.deserializeError(errorBody("qq_group_version_conflict"),409)));
	}

	private AccountSession fixtureAccount(String id){
		var result=ReflectionHelpers.callConstructor(AccountSession.class);
		result.domain=SITE;
		result.self=new Account();
		result.self.id=id;
		result.token=new Token();
		result.token.accessToken=BEARER;
		result.token.scope="read write";
		sessions.put(result.getID(),result);
		ReflectionHelpers.setField(result,"contentAccessCoordinator",new ContentAccessCoordinator(result,(account,reply)->{
			throw new AssertionError("The fixture does not make a policy request");
		},Runnable::run));
		ReflectionHelpers.setField(result,"apiController",new OfflineController(result,sent));
		return result;
	}

	private void select(AccountSession selected){
		// Use the normal selection signal without starting app-wide login, discovery or worker hooks.
		ReflectionHelpers.setField(accounts,"lastActiveAccountID",selected.getID());
		accountPreferences.edit().putString("lastActiveAccount",selected.getID()).apply();
	}

	private void mount(){
		lifecycle=Robolectric.buildActivity(Host.class);
		host().setTheme(R.style.Theme_Mastodon_Light);
		lifecycle.setup();
		host().showFragment(new Underlay());
		ShadowLooper.idleMainLooper();
		attachDetail();
	}

	private void leave(){
		assertTrue(view(R.id.qq_group_detail_back).performClick());
		ShadowLooper.idleMainLooper();
		assertNull("The real stack removes the view",fragment.getView());
	}

	private void reopen(){ leave(); attachDetail(); }

	private void attachDetail(){
		fragment=new TestDetail();
		Bundle args=new Bundle();
		args.putString("account",session.getID());
		args.putString("groupID",groupId);
		fragment.setArguments(args);
		host().showFragment(fragment);
		root=(QQGroupDetailView)fragment.getView();
		assertNotNull(root);
		root.getViewTreeObserver().dispatchOnPreDraw();
		ShadowLooper.idleMainLooper();
		assertTrue("AppKit must resume the native fragment",fragment.isResumed());
		assertNotNull("Native actions require the attached AppKit window",root.getWindowToken());
	}

	private FragmentStackActivity host(){ return lifecycle.get(); }
	private Intent nextLaunch(){ return Shadow.<ShadowActivity>extract(host()).getNextStartedActivity(); }

	private QQGroupRequest<QQGroupRequest.Invite> invite(int index) throws IOException{
		var request=this.<QQGroupRequest.Invite>request(index,"GET","invite");
		assertNull(request.getRequestBody());
		return request;
	}

	private QQGroupRequest<QQGroupRequest.Receipt> observation(int index){ return request(index,"POST","observations"); }

	@SuppressWarnings("unchecked")
	private <T> QQGroupRequest<T> request(int index,String method,String route){
		assertTrue("Missing "+method+" "+route,sent.size()>index);
		var request=sent.get(index);
		assertTrue(request instanceof QQGroupRequest<?>);
		assertEquals(method,request.getMethod());
		assertEquals("https://"+SITE+"/api/v1/qq-groups/"+groupId+"/"+route,request.getURL().toString());
		assertTrue(request.isSensitiveRequest());
		assertEquals(12*1024,request.responseByteLimit());
		assertFalse((Boolean)ReflectionHelpers.getField(request,"cacheable"));
		assertSame(session,ReflectionHelpers.getField(request,"account"));
		return (QQGroupRequest<T>)request;
	}

	private FakeReader start(int index,String url,long revision,String ticket) throws IOException{
		int count=fragment.readers.size();
		var request=invite(index);
		resolve(request,decodeInvite(request,url,revision,ticket));
		assertEquals(count+1,fragment.readers.size());
		var reader=fragment.readers.get(count);
		assertEquals(url,reader.invite.url);
		assertEquals(NUMBER,reader.invite.number);
		assertEquals(revision,reader.invite.revision);
		assertEquals(1,reader.starts);
		assertTrue(reader.listener.active());
		return reader;
	}

	private static QQGroupRendered rendered(FakeReader reader,String name,Integer count,String description){
		return rendered(reader,name,count,description,reader.invite.url);
	}

	private static QQGroupRendered rendered(FakeReader reader,String name,Integer count,String description,String destination){
		var dom=new JsonObject();
		dom.addProperty("group_number",NUMBER);
		dom.addProperty("name",name);
		dom.addProperty("member_count",count);
		dom.addProperty("description",description);
		var result=QQGroupRendered.parse(dom,reader.invite,destination);
		assertNotNull(result);
		return result;
	}

	private String inviteJson(String url,long revision,String ticket){
		var body=new JsonObject();
		body.addProperty("id",groupId);
		body.addProperty("group_number",NUMBER);
		body.addProperty("share_url",url);
		body.addProperty("link_revision",revision);
		body.addProperty("observation_ticket",ticket);
		return body.toString();
	}

	private QQGroupRequest.Invite decodeInvite(QQGroupRequest<QQGroupRequest.Invite> request,String url,long revision,String ticket) throws IOException{
		return decode(request,inviteJson(url,revision,ticket),QQGroupRequest.Invite.class,200);
	}

	private String receipt(long revision,String state){
		return "{\"id\":\""+groupId+"\",\"link_revision\":"+revision+",\"sync\":\""+state+"\"}";
	}

	private static <T> T decode(QQGroupRequest<T> request,String json,Class<T> type,int status) throws IOException{
		var result=MastodonAPIController.gson.fromJson(json,type);
		try(var response=new Response.Builder().request(new Request.Builder().url("https://example.invalid/fixture").build())
				.protocol(Protocol.HTTP_1_1).code(status).message("fixture").body(ResponseBody.create(MediaType.get("application/json"),json)).build()){
			request.validateAndPostprocessResponse(result,response);
		}
		return result;
	}

	private static JsonObject reportBody(QQGroupRequest<QQGroupRequest.Receipt> request) throws IOException{
		var body=request.getRequestBody();
		assertNotNull(body);
		assertEquals("application/json",body.contentType().toString());
		assertTrue(body.isOneShot());
		try(var bytes=new Buffer()){
			body.writeTo(bytes);
			assertEquals(body.contentLength(),bytes.size());
			assertTrue(bytes.size()<=12*1024);
			String json=bytes.readUtf8();
			for(String secret:List.of("Fixture%2BB%2FC","SyntheticBusi","SyntheticData",SHORT_INVITE,BEARER,COVER)) assertFalse(json.contains(secret));
			return JsonParser.parseString(json).getAsJsonObject();
		}
	}

	private static <T> void resolve(QQGroupRequest<T> request,T result){
		ReflectionHelpers.callInstanceMethod(MastodonAPIRequest.class,request,"dispatchSuccess",ClassParameter.from(Object.class,result));
		ShadowLooper.idleMainLooper();
	}

	private static JsonObject errorBody(String code){
		var body=new JsonObject();
		body.addProperty("code",code);
		return body;
	}

	private static void failRequest(QQGroupRequest<?> request,int status,String code){
		var typed=request.deserializeError(errorBody(code),status);
		ErrorResponse error=typed==null ? new MastodonErrorResponse("fixture",status,null) : typed;
		ReflectionHelpers.callInstanceMethod(MastodonAPIRequest.class,request,"dispatchError",ClassParameter.from(ErrorResponse.class,error));
		ShadowLooper.idleMainLooper();
	}

	private static <T> Callback<T> callback(QQGroupRequest<T> request){ return ReflectionHelpers.getField(request,"callback"); }
	private static void assertCanceled(QQGroupRequest<?> request){ assertTrue((Boolean)ReflectionHelpers.getField(request,"canceled")); }

	private void assertNonTerminalReportFailure(int status,String code) throws IOException{
		mount();
		var reader=start(0,INVITE,1,TICKET);
		reader.page(rendered(reader,TITLE,8,INTRO),true);
		var report=observation(1);
		if(status==403) assertNotNull("Ticket rejection is distinct from losing account access",report.deserializeError(errorBody(code),status));
		failRequest(report,status,code);
		ShadowLooper.idleMainLooper(25,TimeUnit.SECONDS);
		assertSame(root,fragment.getView());
		assertEquals(TITLE,text(R.id.qq_group_detail_title));
		assertMembers(8);
		assertTrue(view(R.id.qq_group_detail_apply).isEnabled());
		assertFalse(view(R.id.qq_group_detail_message).isShown());
		assertFalse(QQGroupRetirements.isRemoved(groupId));
		assertEquals(2,sent.size());
	}

	private ClipboardManager seedClipboard(){
		ClipboardManager clipboard=host().getSystemService(ClipboardManager.class);
		clipboard.setPrimaryClip(ClipData.newPlainText("fixture","unchanged"));
		return clipboard;
	}

	private void assertNoNativeAction(ClipboardManager clipboard){
		// performClick reaches retained listeners even when their controls are hidden.
		view(R.id.qq_group_detail_copy).performClick();
		assertJoinUnavailable();
		assertEquals("unchanged",clipboard.getPrimaryClip().getItemAt(0).getText().toString());
	}

	private void assertJoinUnavailable(){
		for(int id:new int[]{R.id.qq_group_detail_open,R.id.qq_group_detail_apply}){
			assertFalse(view(id).isShown());
			assertFalse(view(id).isEnabled());
			view(id).performClick();
		}
		assertNull(nextLaunch());
	}

	private <T extends View> T view(int id){
		T found=root.findViewById(id);
		assertNotNull(root.getResources().getResourceEntryName(id),found);
		return found;
	}

	private String text(int id){ return this.<TextView>view(id).getText().toString(); }

	private void retry(){ assertTrue(view(R.id.qq_group_detail_retry).performClick()); assertLoading(); }

	private void assertLoading(){
		assertTrue(view(R.id.qq_group_detail_skeleton).isShown());
		assertFalse(view(R.id.qq_group_detail_retry).isShown());
		assertIdentityCleared();
	}

	private void assertNotice(int message,boolean canRetry){
		assertFalse(view(R.id.qq_group_detail_skeleton).isShown());
		assertTrue(view(R.id.qq_group_detail_message).isShown());
		assertEquals(host().getString(message),text(R.id.qq_group_detail_message));
		assertEquals(canRetry,view(R.id.qq_group_detail_retry).isShown());
		assertEquals(canRetry,view(R.id.qq_group_detail_retry).isEnabled());
		assertIdentityCleared();
	}

	private void assertIdentityCleared(){
		for(int id:new int[]{R.id.qq_group_detail_title,R.id.qq_group_detail_number,R.id.qq_group_detail_count,R.id.qq_group_detail_description})
			assertEquals("",text(id));
		for(int id:new int[]{R.id.qq_group_detail_copy,R.id.qq_group_detail_open,R.id.qq_group_detail_apply,R.id.qq_group_detail_qr}){
			assertFalse(view(id).isShown());
			assertFalse(view(id).isEnabled());
		}
	}

	private void assertMembers(Integer count){
		assertEquals(count==null ? host().getString(R.string.qq_group_detail_count_unknown)
				: host().getString(R.string.qq_group_detail_members,count),text(R.id.qq_group_detail_count));
	}

	private static int surfaceColor(View view){ return ((ColorDrawable)view.getBackground()).getColor(); }

	private static int buttonFill(TextView button){
		Drawable fill=((RippleDrawable)button.getBackground()).getDrawable(0);
		if(fill instanceof InsetDrawable inset) fill=inset.getDrawable();
		return ((GradientDrawable)fill).getColor().getDefaultColor();
	}

	private static void assertButtonColors(TextView open,TextView apply){
		assertEquals(buttonFill(open),buttonFill(apply));
		assertEquals(open.getCurrentTextColor(),apply.getCurrentTextColor());
		assertTrue(ColorUtils.calculateContrast(apply.getCurrentTextColor(),buttonFill(apply))>=4.5);
	}

	private static void assertBrand(ImageView brand,int resource){
		assertEquals(resource,Shadow.<ShadowDrawable>extract(brand.getDrawable()).getCreatedFromResId());
		assertNull(brand.getImageTintList());
		assertNull(brand.getColorFilter());
	}

	private static void assertImage(ImageView image,ColorDrawable drawable,int color){
		assertSame(drawable,image.getDrawable());
		assertNull(image.getImageTintList());
		assertNull(image.getColorFilter());
		assertNull(drawable.getColorFilter());
		assertEquals(color,drawable.getColor());
	}

	private void layout(ViewGroup stack,int width,int height){
		stack.forceLayout();
		root.forceLayout();
		stack.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),
				View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY));
		stack.layout(0,0,width,height);
	}

	private Rect bounds(View view){
		Rect rect=new Rect(0,0,view.getWidth(),view.getHeight());
		root.offsetDescendantRectToMyCoords(view,rect);
		return rect;
	}

	private static void assertFullyLaidOut(TextView text){
		var layout=text.getLayout();
		assertNotNull(layout);
		int last=layout.getLineCount()-1, width=text.getWidth()-text.getCompoundPaddingLeft()-text.getCompoundPaddingRight();
		assertTrue(last>=0);
		assertEquals(text.length(),layout.getLineEnd(last));
		for(int i=0;i<=last;i++){
			assertEquals(0,layout.getEllipsisCount(i));
			assertTrue("Line "+i+" of "+text.getText()+" exceeds "+width,layout.getLineLeft(i)>=-.5f && layout.getLineRight(i)<=width+.5f);
		}
		assertTrue(layout.getLineBottom(last)<=text.getHeight()-text.getCompoundPaddingTop()-text.getCompoundPaddingBottom());
	}
}
