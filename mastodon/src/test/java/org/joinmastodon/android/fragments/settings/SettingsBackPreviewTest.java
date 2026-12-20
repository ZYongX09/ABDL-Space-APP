package org.joinmastodon.android.fragments.settings;

import android.animation.Animator;
import android.app.Fragment;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Bundle;
import android.view.View;
import android.widget.FrameLayout;
import android.window.BackEvent;
import android.window.OnBackAnimationCallback;

import org.joinmastodon.android.ActivityBackTestSupport;
import org.joinmastodon.android.CompatibilityTestApplication;
import org.joinmastodon.android.GlobalUserPreferences;
import org.joinmastodon.android.MainActivity;
import org.joinmastodon.android.MastodonApp;
import org.joinmastodon.android.R;
import org.joinmastodon.android.api.MastodonAPIRequest;
import org.joinmastodon.android.api.session.AccountSession;
import org.joinmastodon.android.api.session.AccountSessionManager;
import org.joinmastodon.android.api.session.ContentAccessCoordinator;
import org.joinmastodon.android.fragments.auth.LoginEmailFragment;
import org.joinmastodon.android.fragments.sponsors.SponsorCenterFragment;
import org.joinmastodon.android.model.Account;
import org.joinmastodon.android.model.ContentAccess;
import org.joinmastodon.android.model.Instance;
import org.joinmastodon.android.model.InstanceV1;
import org.joinmastodon.android.model.Token;
import org.joinmastodon.android.security.AppSecurity;
import org.joinmastodon.android.updater.GithubSelfUpdater;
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
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.LooperMode;
import org.robolectric.annotation.RealObject;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.util.ReflectionHelpers;

import java.util.HashSet;
import java.util.Map;

import me.grishka.appkit.utils.V;

import static org.junit.Assert.*;

/** Real settings views, navigation and preview permission in a MainActivity window, without startup or HTTP. */
@SuppressWarnings("deprecation")
@RunWith(RobolectricTestRunner.class)
@Config(sdk=35, application=CompatibilityTestApplication.class, qualifiers="en-w480dp-h960dp-mdpi",
		shadows={SettingsBackPreviewTest.OfflineRequests.class, SettingsBackPreviewTest.OfflineUpdates.class, SettingsBackPreviewTest.TestLock.class})
@LooperMode(LooperMode.Mode.PAUSED)
public class SettingsBackPreviewTest{
	private static final String CHOICE="usePredictiveBackAnimation";
	private AccountSession session, previousSession;
	private Instance previousInstance;
	private String previousActive;
	private Map<String,AccountSession> sessions;
	private Map<String,Instance> instances;
	private ContentAccessCoordinator coordinator;
	private ContentAccessCoordinator.Result pending;
	private ActivityController<Host> lifecycle;
	private Host host;
	private boolean oldReduceMotion;
	private Boolean savedChoice;

	@Before public void setup() throws Exception{
		MastodonApp.context=RuntimeEnvironment.getApplication();
		V.setApplicationContext(MastodonApp.context);
		TestLock.locked=false;
		var prefs=GlobalUserPreferences.getPrefs();
		savedChoice=prefs.contains(CHOICE) ? prefs.getBoolean(CHOICE,true) : null;
		oldReduceMotion=GlobalUserPreferences.reduceMotion;
		GlobalUserPreferences.load();
		GlobalUserPreferences.reduceMotion=false;
		GlobalUserPreferences.setPredictiveBackAnimationEnabled(true);
		var constructor=AccountSession.class.getDeclaredConstructor();
		constructor.setAccessible(true);
		session=constructor.newInstance();
		session.domain="api.abdl-space.top";
		session.self=new Account();
		session.self.id="settings-preview-local";
		session.self.username=session.self.acct="offline";
		session.token=new Token();
		session.token.accessToken="test-token";
		var manager=AccountSessionManager.getInstance();
		previousActive=manager.getLastActiveAccountID();
		sessions=ReflectionHelpers.getField(manager,"sessions");
		instances=ReflectionHelpers.getField(manager,"instances");
		previousSession=sessions.put(session.getID(),session);
		InstanceV1 instance=new InstanceV1();
		instance.uri=instance.normalizedUri=session.domain;
		instance.version="4.3.0";
		previousInstance=instances.put(session.domain,instance);
		ReflectionHelpers.setField(manager,"lastActiveAccountID",session.getID());
		coordinator=new ContentAccessCoordinator(session,(id,result)->{ pending=result; return ()->{}; },Runnable::run);
		ReflectionHelpers.setField(session,"contentAccessCoordinator",coordinator);
		ActivityBackTestSupport.enablePlatformBack(Host.class);
	}

	@After public void cleanUp(){
		TestLock.locked=false;
		if(lifecycle!=null) lifecycle.close();
		if(sessions!=null){
			session.deactivateNBW();
			if(previousSession==null) sessions.remove(session.getID()); else sessions.put(session.getID(),previousSession);
			if(previousInstance==null) instances.remove(session.domain); else instances.put(session.domain,previousInstance);
			ReflectionHelpers.setField(AccountSessionManager.getInstance(),"lastActiveAccountID",previousActive);
		}
		GlobalUserPreferences.reduceMotion=oldReduceMotion;
		GlobalUserPreferences.setPredictiveBackAnimationEnabled(savedChoice==null || savedChoice);
		if(savedChoice==null) GlobalUserPreferences.getPrefs().edit().remove(CHOICE).apply();
	}

	@Test @GraphicsMode(GraphicsMode.Mode.NATIVE) public void displaySwipeRevealsActualSettingsParentPixelsWithoutShowingTheFragment(){
		openContentAccess();
		SettingsMainFragment parent=launchSettings();
		Bitmap expected=host.render();
		try{
			SettingsDisplayFragment display=openDisplay(parent);
			FrameLayout outgoing=(FrameLayout)display.getView().getParent();
			var back=back();
			back.onBackStarted(new BackEvent(0,100,0,BackEvent.EDGE_LEFT));
			back.onBackProgressed(new BackEvent(0,900,.8f,BackEvent.EDGE_LEFT));
			assertEquals(.92f,outgoing.getScaleX(),.001f);
			assertTrue(parent.isHidden());
			assertTrue(display.isVisible());
			int top=(int)(outgoing.getTop()+outgoing.getTranslationY()+outgoing.getPivotY()*(1f-outgoing.getScaleY()));
			assertTrue(top>20);
			new Canvas(expected).drawColor(Color.argb(64,0,0,0));
			Bitmap current=host.render();
			try{
				var colors=new HashSet<Integer>();
				for(int y=2;y<top-2;y+=2){
					for(int x=8;x<expected.getWidth()-8;x+=2){
						int pixel=expected.getPixel(x,y);
						colors.add(pixel);
						assertEquals("Unscaled parent pixel at "+x+","+y,pixel,current.getPixel(x,y));
					}
				}
				assertTrue("The revealed region includes actual settings content, not just its background",colors.size()>3);
			}finally{ current.recycle(); }
			back.onBackCancelled();
			assertTrue(parent.isHidden());
			assertTrue(display.isVisible());
			assertEquals(1f,outgoing.getScaleX(),.001f);
		}finally{ expected.recycle(); }
	}

	@Test public void realSettingsPermissionStopsOnPolicyAccountOrLockChange(){
		openContentAccess();
		SettingsMainFragment parent=launchSettings();
		SettingsDisplayFragment display=openDisplay(parent);
		FrameLayout outgoing=(FrameLayout)display.getView().getParent();
		var back=back();
		for(Runnable retire:new Runnable[]{coordinator::refresh, ()->session.token.accessToken="changed-token", ()->TestLock.locked=true}){
			back.onBackStarted(new BackEvent(0,300,0,BackEvent.EDGE_LEFT));
			back.onBackProgressed(new BackEvent(0,300,.6f,BackEvent.EDGE_LEFT));
			assertTrue(outgoing.getScaleX()<1f);
			retire.run();
			host.drawBarrier();
			assertEquals(1f,outgoing.getScaleX(),.001f);
			back.onBackInvoked();
			assertSame(display,host.getTopmostFragment());
			assertTrue(parent.isHidden());
			session.token.accessToken="test-token";
			TestLock.locked=false;
			openContentAccess();
		}
		// A mismatched account argument never captures pixels, even with a fresh current lease.
		display.getArguments().putString("account","another-local-account");
		back.onBackStarted(new BackEvent(0,300,0,BackEvent.EDGE_LEFT));
		back.onBackProgressed(new BackEvent(0,300,.6f,BackEvent.EDGE_LEFT));
		assertEquals(1f,outgoing.getScaleX(),.001f);
		back.onBackInvoked();
		assertSame(parent,host.getTopmostFragment());
	}

	@Test public void allowsOnlyObservedSettingsEdges(){
		var main=new SettingsMainFragment();
		var account=new SettingsAccountFragment();
		var filters=new SettingsFiltersFragment();
		var edit=new EditFilterFragment();
		assertTrue(SettingsBackPreview.allows(new SettingsDisplayFragment(),main));
		assertTrue(SettingsBackPreview.allows(account,main));
		assertTrue(SettingsBackPreview.allows(new SettingsBehaviorFragment(),main));
		assertTrue(SettingsBackPreview.allows(new OpenSourceLicensesFragment(),main));
		for(Fragment child:new Fragment[]{new SettingsPrivacyFragment(),new SettingsNotificationsFragment(),new SettingsPostingDefaultsFragment(),
				new SettingsTranslationFragment(),filters,new SettingsServerFragment(),new SponsorCenterFragment()}){
			assertTrue(SettingsBackPreview.allows(child,account));
			assertFalse(SettingsBackPreview.allows(child,main));
		}
		assertTrue(SettingsBackPreview.allows(edit,filters));
		assertTrue(SettingsBackPreview.allows(new FilterWordsFragment(),edit));
		assertTrue(SettingsBackPreview.allows(new FilterContextFragment(),edit));
		assertFalse(SettingsBackPreview.allows(new FilterWordsFragment(),filters));
		assertFalse(SettingsBackPreview.allows(new LoginEmailFragment(),main));
		assertFalse(SettingsBackPreview.allows(new SettingsDebugFragment(),main));
		assertFalse(SettingsBackPreview.allows(new SettingsServerRulesFragment(),account));
		assertFalse(SettingsBackPreview.allows(main,main));
		assertFalse(SettingsBackPreview.allows(main,account));
	}

	private SettingsMainFragment launchSettings(){
		lifecycle=Robolectric.buildActivity(Host.class);
		host=lifecycle.get();
		lifecycle.create();
		SettingsMainFragment parent=new SettingsMainFragment();
		Bundle args=new Bundle();
		args.putString("account",session.getID());
		parent.setArguments(args);
		host.showFragment(parent);
		lifecycle.start().resume().visible();
		ActivityBackTestSupport.useSoftwareWindow(host.contentView());
		layout();
		assertSame(parent,host.getTopmostFragment());
		return parent;
	}

	private SettingsDisplayFragment openDisplay(SettingsMainFragment parent){
		for(int i=0;i<parent.itemsAdapter.getItemCount();i++){
			var item=parent.itemsAdapter.getItem(i);
			if(item.titleRes!=R.string.settings_display) continue;
			item.performClick(); // Uses the actual SettingsMain -> Display Nav.go route.
			layout();
			return (SettingsDisplayFragment)host.getTopmostFragment();
		}
		throw new AssertionError("The Display row is missing");
	}

	private void layout(){
		View decor=host.getWindow().getDecorView();
		for(int i=0;i<2;i++){
			decor.measure(View.MeasureSpec.makeMeasureSpec(480,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(960,View.MeasureSpec.EXACTLY));
			decor.layout(0,0,480,960);
			host.drawBarrier();
			ShadowLooper.idleMainLooper();
		}
	}

	private void openContentAccess(){
		coordinator.refresh();
		ContentAccess access=new ContentAccess();
		access.schemaVersion=1;
		access.state=ContentAccess.State.OPEN;
		access.actionPath=ContentAccess.ACTION_PATH;
		access.message="";
		pending.success(access);
		assertTrue(coordinator.isOpen());
	}

	private OnBackAnimationCallback back(){
		var result=ActivityBackTestSupport.registeredAppCallback(host);
		assertTrue(result instanceof OnBackAnimationCallback);
		return (OnBackAnimationCallback)result;
	}

	public static class Host extends MainActivity{
		View contentView(){ return content; }
		@Override protected Animator createFragmentEnterTransition(View previous,View next){ return null; }
		@Override protected Animator createFragmentExitTransition(View previous,View outgoing){
			return outgoing.getScaleX()<1f ? super.createFragmentExitTransition(previous,outgoing) : null;
		}
		void drawBarrier(){ content.getViewTreeObserver().dispatchOnPreDraw(); }
		Bitmap render(){
			assertFalse("Pixel fixture must use a software window",content.isHardwareAccelerated());
			Bitmap result=Bitmap.createBitmap(content.getWidth(),content.getHeight(),Bitmap.Config.ARGB_8888);
			content.draw(new Canvas(result));
			return result;
		}
	}

	@Implements(MastodonAPIRequest.class) public static class OfflineRequests{
		@RealObject MastodonAPIRequest<?> request;
		@Implementation public MastodonAPIRequest<?> exec(String account){ return request; }
		@Implementation public MastodonAPIRequest<?> execNoAuth(String domain){ return request; }
		@Implementation public void cancel(){}
	}

	@Implements(GithubSelfUpdater.class) public static class OfflineUpdates{
		@Implementation public static boolean isSupported(){ return false; }
	}

	@Implements(AppSecurity.class) public static class TestLock{
		static boolean locked;
		@Implementation public static boolean isLocked(){ return locked; }
		@Implementation public static void runAfterUnlock(android.app.Activity activity,Runnable ignored){}
	}
}
